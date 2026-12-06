package com.steadfast.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.GZIPOutputStream

class DomainMatcherTest {

    @Test
    fun matchesExactAndSubdomainsCaseInsensitively() {
        val matcher = DomainMatcher(listOf("xvideos.com", "dns.google"))
        assertTrue(matcher.isBlocked("xvideos.com"))
        assertTrue(matcher.isBlocked("CDN1.XVIDEOS.COM."))
        assertTrue(matcher.isBlocked("dns.google"))
        assertFalse(matcher.isBlocked("notxvideos.com"))
        assertFalse(matcher.isBlocked("google.com"))
    }

    @Test
    fun loadsFromGzipStream() {
        val out = ByteArrayOutputStream()
        GZIPOutputStream(out).use { it.write("example.xxx\n#comment\ncloudflare-dns.com\n".toByteArray()) }
        val matcher = DomainMatcher.fromGzipStream(ByteArrayInputStream(out.toByteArray()))
        assertEquals(2, matcher.size)
        assertTrue(matcher.isBlocked("sub.example.xxx"))
        assertTrue(matcher.isBlocked("cloudflare-dns.com"))
    }

    @Test
    fun safeSearchOverridesRespectYoutubeFlag() {
        val matcher = DomainMatcher()
        assertEquals(DomainMatcher.GOOGLE_SAFESEARCH_IP, matcher.safeSearchIpv4Override("www.google.com", enforceYoutubeRestricted = false))
        assertNull(matcher.safeSearchIpv4Override("www.youtube.com", enforceYoutubeRestricted = false))
        assertEquals(DomainMatcher.YOUTUBE_RESTRICT_IP, matcher.safeSearchIpv4Override("www.youtube.com", enforceYoutubeRestricted = true))
    }
}
