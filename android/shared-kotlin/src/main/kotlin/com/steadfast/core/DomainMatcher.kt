package com.steadfast.core

import java.io.BufferedReader
import java.io.InputStream
import java.io.InputStreamReader
import java.util.zip.GZIPInputStream

/**
 * Suffix-based domain matcher and SafeSearch rewrite registry.
 */
class DomainMatcher(initialBlockedDomains: Iterable<String> = emptyList()) {

    private val blocked: HashSet<String> = HashSet()

    init {
        addAll(initialBlockedDomains)
    }

    fun addDomain(domain: String) {
        val norm = normalize(domain)
        if (norm.isNotEmpty()) {
            blocked.add(norm)
        }
    }

    fun addAll(domains: Iterable<String>) {
        for (d in domains) {
            addDomain(d)
        }
    }

    val size: Int get() = blocked.size

    fun isBlocked(host: String): Boolean {
        val norm = normalize(host)
        if (norm.isEmpty()) return false
        if (blocked.contains(norm)) return true

        var idx = norm.indexOf('.')
        while (idx != -1) {
            val suffix = norm.substring(idx + 1)
            if (blocked.contains(suffix)) return true
            idx = norm.indexOf('.', idx + 1)
        }
        return false
    }

    /**
     * Returns SafeSearch forced IPv4 address if the host should be pinned to SafeSearch,
     * or null for normal upstream resolution.
     */
    fun safeSearchIpv4Override(host: String, enforceYoutubeRestricted: Boolean): String? {
        val norm = normalize(host)
        return when {
            norm == "www.google.com" || norm == "google.com" -> GOOGLE_SAFESEARCH_IP
            norm == "www.bing.com" || norm == "bing.com" -> BING_STRICT_IP
            norm == "duckduckgo.com" || norm == "www.duckduckgo.com" -> DUCKDUCKGO_SAFE_IP
            enforceYoutubeRestricted && norm in YOUTUBE_HOSTS -> YOUTUBE_RESTRICT_IP
            else -> null
        }
    }

    companion object {
        const val CLOUDFLARE_FAMILY_PRIMARY = "1.1.1.3"
        const val CLOUDFLARE_FAMILY_SECONDARY = "1.0.0.3"
        const val GOOGLE_SAFESEARCH_IP = "216.239.38.120"
        const val BING_STRICT_IP = "204.79.197.220"
        const val DUCKDUCKGO_SAFE_IP = "52.142.124.215"
        const val YOUTUBE_RESTRICT_IP = "216.239.38.120"

        private val YOUTUBE_HOSTS = setOf(
            "www.youtube.com",
            "m.youtube.com",
            "youtubei.googleapis.com",
            "youtube.googleapis.com",
            "www.youtube-nocookie.com"
        )

        fun normalize(host: String): String {
            return host.trim().trimEnd('.').lowercase()
        }

        /**
         * Reads a blocklist that may be gzipped or plain text. Android's asset packager
         * can strip or decompress ".gz" assets, so never assume which one we get.
         */
        fun fromStream(stream: InputStream): DomainMatcher {
            val buffered = java.io.BufferedInputStream(stream)
            buffered.mark(2)
            val b0 = buffered.read()
            val b1 = buffered.read()
            buffered.reset()
            val isGzip = b0 == 0x1f && b1 == 0x8b
            return fromTextStream(if (isGzip) GZIPInputStream(buffered) else buffered)
        }

        fun fromGzipStream(stream: InputStream): DomainMatcher = fromTextStream(GZIPInputStream(stream))

        private fun fromTextStream(text: InputStream): DomainMatcher {
            val domains = mutableListOf<String>()
            text.use { gz ->
                BufferedReader(InputStreamReader(gz, Charsets.UTF_8)).useLines { lines ->
                    lines.forEach { line ->
                        val trimmed = line.trim()
                        if (trimmed.isNotEmpty() && !trimmed.startsWith("#")) {
                            domains.add(trimmed)
                        }
                    }
                }
            }
            return DomainMatcher(domains)
        }
    }
}
