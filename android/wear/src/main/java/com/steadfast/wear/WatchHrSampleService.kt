package com.steadfast.wear

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import androidx.core.content.ContextCompat
import com.google.android.gms.wearable.PutDataMapRequest
import com.google.android.gms.wearable.Wearable
import com.steadfast.core.WearSyncContract
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Short-lived Foreground Health Service on Galaxy Watch 7 so Wear OS 5 does not freeze
 * the process before the optical heart-rate sensor locks on while the screen is asleep.
 */
class WatchHrSampleService : Service(), SensorEventListener {

    private var sensorManager: SensorManager? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private val finished = AtomicBoolean(false)
    private val handler = Handler(Looper.getMainLooper())
    private var sourceNodeId: String? = null

    private val timeoutRunnable = Runnable {
        if (finished.compareAndSet(false, true)) {
            sourceNodeId?.let { sendAck(it, "fg_timeout_20s_no_hr") }
            cleanupAndStop()
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        sourceNodeId = intent?.getStringExtra(EXTRA_NODE_ID)
        startForeground(NOTIFICATION_ID, buildNotification())
        WatchHealthStore(this).publishToPhone(this)

        if (ContextCompat.checkSelfPermission(this, Manifest.permission.BODY_SENSORS) != PackageManager.PERMISSION_GRANTED) {
            sourceNodeId?.let { sendAck(it, "fg_err_no_body_sensors") }
            cleanupAndStop()
            return START_NOT_STICKY
        }

        if (!isRunning.compareAndSet(false, true)) {
            return START_NOT_STICKY
        }

        finished.set(false)
        val pm = getSystemService(PowerManager::class.java)
        wakeLock = pm?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "SteadfastWear::HrSample")?.apply {
            acquire(22_000L)
        }

        val sm = getSystemService(SensorManager::class.java)
        sensorManager = sm
        val hrSensor = sm?.getDefaultSensor(Sensor.TYPE_HEART_RATE)
        val stepSensor = sm?.getDefaultSensor(Sensor.TYPE_STEP_COUNTER)
        val lightSensor = sm?.getDefaultSensor(Sensor.TYPE_LIGHT)
        val pressureSensor = sm?.getDefaultSensor(Sensor.TYPE_PRESSURE)
        if (sm == null || hrSensor == null) {
            sourceNodeId?.let { sendAck(it, "fg_err_no_hr_sensor") }
            cleanupAndStop()
            return START_NOT_STICKY
        }

        if (stepSensor != null &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.ACTIVITY_RECOGNITION) == PackageManager.PERMISSION_GRANTED
        ) {
            runCatching { sm.registerListener(this, stepSensor, SensorManager.SENSOR_DELAY_NORMAL) }
        }
        lightSensor?.let { runCatching { sm.registerListener(this, it, SensorManager.SENSOR_DELAY_NORMAL) } }
        pressureSensor?.let { runCatching { sm.registerListener(this, it, SensorManager.SENSOR_DELAY_NORMAL) } }

        val ok = runCatching {
            sm.registerListener(this, hrSensor, SensorManager.SENSOR_DELAY_FASTEST)
        }.getOrDefault(false)

        if (!ok) {
            sourceNodeId?.let { sendAck(it, "fg_register_false") }
            cleanupAndStop()
            return START_NOT_STICKY
        }

        sourceNodeId?.let { sendAck(it, "fg_sampling_started") }
        handler.postDelayed(timeoutRunnable, 20_000L)
        return START_NOT_STICKY
    }

    override fun onSensorChanged(event: SensorEvent?) {
        if (event == null) return
        if (event.sensor.type == Sensor.TYPE_STEP_COUNTER) {
            val bootSteps = event.values.firstOrNull()?.toLong() ?: -1L
            if (bootSteps >= 0L) {
                val store = WatchHealthStore(this)
                store.recordHardwareBootSteps(bootSteps)
                store.publishToPhone(this)
            }
            return
        }
        if (event.sensor.type == Sensor.TYPE_LIGHT) {
            val lux = event.values.firstOrNull()?.toDouble() ?: -1.0
            if (lux >= 0.0) WatchHealthStore(this).recordLightSample(lux)
            return
        }
        if (event.sensor.type == Sensor.TYPE_PRESSURE) {
            val hpa = event.values.firstOrNull()?.toDouble() ?: 0.0
            if (hpa > 0.0) WatchHealthStore(this).recordBarometerSample(hpa, isMoving = false)
            return
        }
        if (event.sensor.type != Sensor.TYPE_HEART_RATE) return
        val bpm = event.values.firstOrNull()?.toDouble() ?: 0.0
        if (bpm > 25.0 && finished.compareAndSet(false, true)) {
            val store = WatchHealthStore(this)
            store.recordHeartRateSample(bpm, false)
            store.publishToPhone(this)
            val req = PutDataMapRequest.create(WearSyncContract.PATH_WATCH_SIGNAL).apply {
                dataMap.putLong(WearSyncContract.KEY_TIMESTAMP_MS, System.currentTimeMillis())
                dataMap.putDouble(WearSyncContract.KEY_HEART_RATE, bpm)
                dataMap.putBoolean(WearSyncContract.KEY_IS_MOVING, false)
            }.asPutDataRequest().setUrgent()
            Wearable.getDataClient(applicationContext).putDataItem(req)
            sourceNodeId?.let { sendAck(it, "fg_sampled_hr=${bpm.toInt()}") }
            cleanupAndStop()
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit

    override fun onDestroy() {
        handler.removeCallbacks(timeoutRunnable)
        runCatching { sensorManager?.unregisterListener(this) }
        runCatching { if (wakeLock?.isHeld == true) wakeLock?.release() }
        isRunning.set(false)
        super.onDestroy()
    }

    private fun cleanupAndStop() {
        handler.removeCallbacks(timeoutRunnable)
        runCatching { sensorManager?.unregisterListener(this) }
        runCatching { if (wakeLock?.isHeld == true) wakeLock?.release() }
        isRunning.set(false)
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun sendAck(nodeId: String, text: String) {
        Wearable.getMessageClient(applicationContext)
            .sendMessage(nodeId, WearSyncContract.PATH_PING_ACK, text.toByteArray(Charsets.UTF_8))
    }

    private fun buildNotification(): Notification {
        val nm = getSystemService(NotificationManager::class.java)
        val ch = NotificationChannel(CHANNEL_ID, "Steadfast Watch HR", NotificationManager.IMPORTANCE_LOW)
        nm.createNotificationChannel(ch)
        return Notification.Builder(this, CHANNEL_ID)
            .setContentTitle("Steadfast Watch")
            .setContentText("Reading live heart rate...")
            .setSmallIcon(android.R.drawable.ic_menu_compass)
            .build()
    }

    companion object {
        const val EXTRA_NODE_ID = "node_id"
        private const val CHANNEL_ID = "steadfast_watch_hr"
        private const val NOTIFICATION_ID = 3001
        private val isRunning = AtomicBoolean(false)
    }
}
