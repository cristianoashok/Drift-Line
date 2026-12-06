package com.steadfast.app.vpn

import java.net.Inet4Address
import java.nio.ByteBuffer

data class ParsedDnsPacket(
    val srcIp: ByteArray,
    val dstIp: ByteArray,
    val srcPort: Int,
    val dstPort: Int,
    val dnsPayload: ByteArray,
    val queryDomain: String,
    val queryType: Int
)

/**
 * Minimal IPv4 + UDP + DNS packet parser and response builder for SteadfastVpnService.
 */
object DnsPacketHelper {

    fun parseIpv4UdpDns(packet: ByteArray, length: Int): ParsedDnsPacket? {
        if (length < 28) return null
        val version = (packet[0].toInt() ushr 4) and 0x0F
        if (version != 4) return null
        val ihlBytes = (packet[0].toInt() and 0x0F) * 4
        if (ihlBytes < 20 || length < ihlBytes + 8) return null

        val protocol = packet[9].toInt() and 0xFF
        if (protocol != 17) return null // UDP only

        val srcIp = packet.copyOfRange(12, 16)
        val dstIp = packet.copyOfRange(16, 20)
        val srcPort = ((packet[ihlBytes].toInt() and 0xFF) shl 8) or (packet[ihlBytes + 1].toInt() and 0xFF)
        val dstPort = ((packet[ihlBytes + 2].toInt() and 0xFF) shl 8) or (packet[ihlBytes + 3].toInt() and 0xFF)
        if (dstPort != 53) return null

        val udpStart = ihlBytes
        val udpLen = ((packet[udpStart + 4].toInt() and 0xFF) shl 8) or (packet[udpStart + 5].toInt() and 0xFF)
        val dnsStart = udpStart + 8
        val dnsLen = minOf(udpLen - 8, length - dnsStart)
        if (dnsLen < 12) return null

        val dnsPayload = packet.copyOfRange(dnsStart, dnsStart + dnsLen)
        val (domain, qtype) = parseQuestion(dnsPayload) ?: return null

        return ParsedDnsPacket(
            srcIp = srcIp,
            dstIp = dstIp,
            srcPort = srcPort,
            dstPort = dstPort,
            dnsPayload = dnsPayload,
            queryDomain = domain,
            queryType = qtype
        )
    }

    private fun parseQuestion(dns: ByteArray): Pair<String, Int>? {
        val qdCount = ((dns[4].toInt() and 0xFF) shl 8) or (dns[5].toInt() and 0xFF)
        if (qdCount < 1) return null
        var idx = 12
        val labels = mutableListOf<String>()
        while (idx < dns.size) {
            val len = dns[idx].toInt() and 0xFF
            idx++
            if (len == 0) break
            if ((len and 0xC0) != 0 || idx + len > dns.size) return null
            labels += String(dns, idx, len, Charsets.US_ASCII)
            idx += len
        }
        if (idx + 4 > dns.size || labels.isEmpty()) return null
        val qtype = ((dns[idx].toInt() and 0xFF) shl 8) or (dns[idx + 1].toInt() and 0xFF)
        return labels.joinToString(".").lowercase() to qtype
    }

    fun buildNxDomainResponse(req: ParsedDnsPacket): ByteArray {
        val dns = req.dnsPayload.copyOf()
        // QR=1, AA=1, RD=copied, RA=1, RCODE=3 (NXDOMAIN)
        dns[2] = ((dns[2].toInt() and 0x01) or 0x84).toByte()
        dns[3] = 0x83.toByte()
        // ANCOUNT=0, NSCOUNT=0, ARCOUNT=0
        dns[6] = 0; dns[7] = 0
        dns[8] = 0; dns[9] = 0
        dns[10] = 0; dns[11] = 0
        return wrapIpv4Udp(req.dstIp, req.srcIp, req.dstPort, req.srcPort, dns)
    }

    fun buildARecordResponse(req: ParsedDnsPacket, ipv4Address: String): ByteArray {
        val addrBytes = Inet4Address.getByName(ipv4Address).address
        val questionEnd = findQuestionEnd(req.dnsPayload) ?: return buildNxDomainResponse(req)
        val dns = ByteArray(questionEnd + 16)
        System.arraycopy(req.dnsPayload, 0, dns, 0, questionEnd)

        dns[2] = ((dns[2].toInt() and 0x01) or 0x84).toByte()
        dns[3] = 0x80.toByte()
        dns[6] = 0; dns[7] = 1 // ANCOUNT = 1
        dns[8] = 0; dns[9] = 0
        dns[10] = 0; dns[11] = 0

        val buf = ByteBuffer.wrap(dns, questionEnd, 16)
        buf.putShort(0xC00C.toShort()) // pointer to question name at offset 12
        buf.putShort(1) // TYPE A
        buf.putShort(1) // CLASS IN
        buf.putInt(60) // TTL 60s
        buf.putShort(4) // RDLENGTH 4
        buf.put(addrBytes)

        return wrapIpv4Udp(req.dstIp, req.srcIp, req.dstPort, req.srcPort, dns)
    }

    fun wrapDnsReply(req: ParsedDnsPacket, dnsReply: ByteArray): ByteArray =
        wrapIpv4Udp(req.dstIp, req.srcIp, req.dstPort, req.srcPort, dnsReply)

    private fun findQuestionEnd(dns: ByteArray): Int? {
        var idx = 12
        while (idx < dns.size) {
            val len = dns[idx].toInt() and 0xFF
            idx++
            if (len == 0) break
            if ((len and 0xC0) != 0 || idx + len > dns.size) return null
            idx += len
        }
        return if (idx + 4 <= dns.size) idx + 4 else null
    }

    private fun wrapIpv4Udp(
        srcIp: ByteArray,
        dstIp: ByteArray,
        srcPort: Int,
        dstPort: Int,
        payload: ByteArray
    ): ByteArray {
        val udpLen = 8 + payload.size
        val totalLen = 20 + udpLen
        val out = ByteArray(totalLen)

        // IPv4 Header
        out[0] = 0x45
        out[1] = 0x00
        out[2] = ((totalLen ushr 8) and 0xFF).toByte()
        out[3] = (totalLen and 0xFF).toByte()
        out[4] = 0; out[5] = 1
        out[6] = 0x40; out[7] = 0 // DF
        out[8] = 64 // TTL
        out[9] = 17 // UDP
        System.arraycopy(srcIp, 0, out, 12, 4)
        System.arraycopy(dstIp, 0, out, 16, 4)

        val ipChecksum = ipv4Checksum(out, 20)
        out[10] = ((ipChecksum ushr 8) and 0xFF).toByte()
        out[11] = (ipChecksum and 0xFF).toByte()

        // UDP Header
        out[20] = ((srcPort ushr 8) and 0xFF).toByte()
        out[21] = (srcPort and 0xFF).toByte()
        out[22] = ((dstPort ushr 8) and 0xFF).toByte()
        out[23] = (dstPort and 0xFF).toByte()
        out[24] = ((udpLen ushr 8) and 0xFF).toByte()
        out[25] = (udpLen and 0xFF).toByte()
        out[26] = 0; out[27] = 0 // checksum optional for IPv4 UDP
        System.arraycopy(payload, 0, out, 28, payload.size)

        return out
    }

    private fun ipv4Checksum(header: ByteArray, len: Int): Int {
        var sum = 0L
        var i = 0
        while (i < len) {
            if (i == 10) {
                i += 2
                continue
            }
            val word = ((header[i].toInt() and 0xFF) shl 8) or (header[i + 1].toInt() and 0xFF)
            sum += word
            i += 2
        }
        while ((sum ushr 16) != 0L) {
            sum = (sum and 0xFFFF) + (sum ushr 16)
        }
        return (sum.inv() and 0xFFFF).toInt()
    }
}
