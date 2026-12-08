package com.steadfast.app.vpn

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.net.VpnService
import android.os.Build
import android.os.ParcelFileDescriptor
import com.steadfast.app.MainActivity
import com.steadfast.app.data.SteadfastPrefs
import com.steadfast.app.logging.SteadfastLogger
import com.steadfast.core.DomainMatcher
import java.io.FileInputStream
import java.io.FileOutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Local DNS-only VPN filter implementing shared/SPEC.md:
 * - Intercepts DNS queries routed to virtual DNS 10.0.0.1
 * - Blocks adult + DoH bypass + custom domains locally with NXDOMAIN
 * - Enforces SafeSearch & optional YouTube Restricted Mode
 * - Forwards allowed queries strictly to Cloudflare Family (1.1.1.3 / 1.0.0.3), never ISP DNS
 */
class SteadfastVpnService : VpnService() {

    private var tunInterface: ParcelFileDescriptor? = null
    private val running = AtomicBoolean(false)
    private var workerExecutor: ExecutorService? = null
    private lateinit var prefs: SteadfastPrefs
    @Volatile
    private var matcher: DomainMatcher = DomainMatcher()

    override fun onCreate() {
        super.onCreate()
        SteadfastLogger.init(this)
        prefs = SteadfastPrefs(this)
        reloadMatcher()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                val sm = prefs.loadUnlockStateMachine()
                val allowed = sm.canLoosen(prefs.currentClockSample(), prefs.currentRiskHigh)
                prefs.saveUnlockStateMachine(sm)
                if (allowed) {
                    prefs.vpnEnabledDesired = false
                    stopVpn()
                }
            }
            ACTION_RELOAD_RULES -> reloadMatcher()
            else -> {
                prefs.vpnEnabledDesired = true
                startForeground(NOTIFICATION_ID, buildNotification())
                startVpn()
            }
        }
        return START_STICKY
    }

    override fun onRevoke() {
        stopVpn()
        super.onRevoke()
    }

    override fun onDestroy() {
        stopVpn()
        super.onDestroy()
    }

    private fun reloadMatcher() {
        var loaded: DomainMatcher? = null
        for (name in BLOCKLIST_ASSET_NAMES) {
            loaded = runCatching { assets.open(name).use { DomainMatcher.fromStream(it) } }
                .onFailure { err -> SteadfastLogger.w("VPN", "Blocklist asset '$name' not usable: ${err.javaClass.simpleName}") }
                .getOrNull()
            if (loaded != null) {
                SteadfastLogger.i("VPN", "Blocklist loaded from asset '$name'")
                break
            }
        }
        if (loaded == null) {
            val present = runCatching { assets.list("")?.joinToString() }.getOrNull()
            SteadfastLogger.e("VPN", "No blocklist asset found. Assets in APK: [$present]")
        }
        val finalMatcher = loaded ?: DomainMatcher()
        finalMatcher.addAll(prefs.getCustomBlockedDomains())
        matcher = finalMatcher
        SteadfastLogger.i("VPN", "Loaded ${finalMatcher.size} blocked domains")
    }

    private fun startVpn() {
        if (running.getAndSet(true)) return

        val builder = Builder()
            .setSession("Steadfast DNS Shield")
            .addAddress("10.0.0.2", 32)
            .addDnsServer("10.0.0.1")
            .addRoute("10.0.0.1", 32)
            .setMtu(1500)

        runCatching { builder.addDisallowedApplication(packageName) }

        tunInterface = builder.establish()
        if (tunInterface == null) {
            SteadfastLogger.e("VPN", "builder.establish() returned null (VPN permission missing or revoked)")
            running.set(false)
            return
        }
        SteadfastLogger.i("VPN", "VPN interface established (DNS 10.0.0.1 -> Cloudflare Family 1.1.1.3)")

        val executor = Executors.newFixedThreadPool(4)
        workerExecutor = executor
        executor.execute { runPacketLoop() }
    }

    private fun runPacketLoop() {
        val fd = tunInterface ?: return
        val input = FileInputStream(fd.fileDescriptor)
        val output = FileOutputStream(fd.fileDescriptor)
        val buffer = ByteArray(32767)
        val executor = workerExecutor ?: return

        while (running.get()) {
            val length = runCatching { input.read(buffer) }.getOrDefault(-1)
            if (length <= 0) {
                if (!running.get()) break
                Thread.sleep(10)
                continue
            }
            val packetCopy = buffer.copyOf(length)
            val parsed = DnsPacketHelper.parseIpv4UdpDns(packetCopy, length) ?: continue

            executor.execute {
                val reply = handleDnsQuery(parsed)
                if (reply != null) {
                    synchronized(output) {
                        runCatching { output.write(reply) }
                    }
                }
            }
        }
    }

    private fun handleDnsQuery(req: ParsedDnsPacket): ByteArray? {
        val host = req.queryDomain
        if (matcher.isBlocked(host)) {
            return DnsPacketHelper.buildNxDomainResponse(req)
        }

        if (req.queryType == 1) { // Type A
            val safeIp = matcher.safeSearchIpv4Override(host, prefs.youtubeRestrictedActive)
            if (safeIp != null) {
                return DnsPacketHelper.buildARecordResponse(req, safeIp)
            }
        }

        val upstreamReply = forwardToCloudflareFamily(req.dnsPayload) ?: return null
        return DnsPacketHelper.wrapDnsReply(req, upstreamReply)
    }

    private fun forwardToCloudflareFamily(dnsQuery: ByteArray): ByteArray? {
        val upstreams = listOf(
            DomainMatcher.CLOUDFLARE_FAMILY_PRIMARY,
            DomainMatcher.CLOUDFLARE_FAMILY_SECONDARY
        )
        for (ip in upstreams) {
            val result = runCatching {
                DatagramSocket().use { socket ->
                    protect(socket)
                    socket.soTimeout = 3000
                    val addr = InetAddress.getByName(ip)
                    socket.send(DatagramPacket(dnsQuery, dnsQuery.size, addr, 53))
                    val recvBuf = ByteArray(4096)
                    val recvPacket = DatagramPacket(recvBuf, recvBuf.size)
                    socket.receive(recvPacket)
                    recvBuf.copyOf(recvPacket.length)
                }
            }.getOrNull()
            if (result != null) return result
        }
        return null // Fail closed — never fall back to unfiltered DNS
    }

    private fun stopVpn() {
        running.set(false)
        workerExecutor?.shutdownNow()
        workerExecutor = null
        runCatching { tunInterface?.close() }
        tunInterface = null
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun buildNotification(): Notification {
        val nm = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val ch = NotificationChannel(
                CHANNEL_ID,
                "Steadfast DNS Shield",
                NotificationManager.IMPORTANCE_LOW
            )
            nm.createNotificationChannel(ch)
        }
        val pi = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE
        )
        return Notification.Builder(this, CHANNEL_ID)
            .setContentTitle("Steadfast Shield Active")
            .setContentText("Cloudflare Family DNS + SafeSearch + 48h Lock active")
            .setSmallIcon(android.R.drawable.ic_lock_lock)
            .setContentIntent(pi)
            .setOngoing(true)
            .build()
    }

    companion object {
        private val BLOCKLIST_ASSET_NAMES = listOf("blocklist.bin", "domains.txt.gz", "domains.txt")
        const val ACTION_START = "com.steadfast.app.vpn.START"
        const val ACTION_STOP = "com.steadfast.app.vpn.STOP"
        const val ACTION_RELOAD_RULES = "com.steadfast.app.vpn.RELOAD"
        private const val CHANNEL_ID = "steadfast_vpn"
        private const val NOTIFICATION_ID = 1001
    }
}
