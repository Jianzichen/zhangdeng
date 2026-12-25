package com.reel.core.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HeaderExtractorTest {

    @Test
    fun extract_injectsDefaultChromeUserAgentWhenMissing() {
        val req = HeaderExtractor.extract("https://cdn.example.com/v.m3u8")
        assertEquals("https://cdn.example.com/v.m3u8", req.cleanUrl)
        val ua = req.headers.entries.firstOrNull { it.key.equals("User-Agent", ignoreCase = true) }?.value.orEmpty()
        assertTrue(ua.contains("Mozilla/5.0"))
    }

    @Test
    fun extract_parsesInlineHeadersAndStripsPipeSuffix() {
        val raw = "https://cdn.example.com/ep1.m3u8|Referer=https%3A%2F%2Fplayer.example.com%2F&User-Agent=CustomUA%2F1.0"
        val req = HeaderExtractor.extract(raw, routeHeaders = mapOf("referer" to "https://old.example.com/"))
        assertEquals("https://cdn.example.com/ep1.m3u8", req.cleanUrl)
        assertEquals("https://player.example.com/", req.headers["Referer"])
        assertEquals("CustomUA/1.0", req.headers["User-Agent"])
        assertEquals(1, req.headers.keys.count { it.equals("referer", ignoreCase = true) })
        assertEquals(1, req.headers.keys.count { it.equals("user-agent", ignoreCase = true) })
    }
}
