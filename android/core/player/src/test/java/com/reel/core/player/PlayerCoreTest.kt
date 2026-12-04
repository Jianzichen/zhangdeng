package com.reel.core.player

import com.reel.core.player.dlna.DlnaCaster
import org.junit.Assert.*
import org.junit.Test

class PlayerCoreTest {

    @Test
    fun headerExtractor_parsesInlineHeadersAndMergesRouteHeaders() {
        val req = HeaderExtractor.extract(
            "https://cdn.example/a.m3u8|Referer=https://ref.com&User-Agent=CustomUA",
            routeHeaders = mapOf("Origin" to "https://ref.com")
        )
        assertEquals("https://cdn.example/a.m3u8", req.cleanUrl)
        assertEquals("https://ref.com", req.headers["Referer"])
        assertEquals("CustomUA", req.headers["User-Agent"])
        assertEquals("https://ref.com", req.headers["Origin"])
    }

    @Test
    fun skipPolicy_skipsIntroOnceWithoutLoop() {
        val policy = SkipIntroOutroPolicy(introSeconds = 92, outroSeconds = 120)
        assertEquals(92_000L, policy.checkIntroSkip(5_000L))
        // User manually seeks back into intro -> must not loop
        assertNull(policy.checkIntroSkip(10_000L))
        assertFalse(policy.checkOutroReached(1_000_000L, 2_700_000L))
        assertTrue(policy.checkOutroReached(2_600_000L, 2_700_000L))
        assertFalse(policy.checkOutroReached(2_610_000L, 2_700_000L))
    }

    @Test
    fun dlnaCaster_parsesSsdpLocationAndEscapesSoapXml() {
        val ssdp = "HTTP/1.1 200 OK\r\nST: urn:schemas-upnp-org:service:AVTransport:1\r\nLOCATION: http://192.168.1.23:49152/desc.xml\r\n"
        assertEquals("http://192.168.1.23:49152/desc.xml", DlnaCaster.parseLocationHeader(ssdp))
        val xml = DlnaCaster.buildSetAvTransportUriSoap("https://cdn/v.m3u8?a=1&b=2", "花样年华 & \"4K\"")
        assertTrue(xml.contains("https://cdn/v.m3u8?a=1&amp;b=2"))
        assertFalse(xml.contains("?a=1&b=2"))
    }

    @Test
    fun isLiveStream_distinguishesLiveSlidingWindowFromNormalVod() {
        val ready = androidx.media3.common.Player.STATE_READY
        val buffering = androidx.media3.common.Player.STATE_BUFFERING
        val unset = androidx.media3.common.C.TIME_UNSET

        // Live & sliding-window sports streams -> true
        assertTrue(ReelPlayerController.isLiveStream(true, false, ready, 60_000L))
        assertTrue(ReelPlayerController.isLiveStream(false, true, ready, 18_000L))
        assertTrue(ReelPlayerController.isLiveStream(false, false, ready, unset))

        // Normal VOD buffering (duration not yet known) & ready VOD -> false
        assertFalse(ReelPlayerController.isLiveStream(false, false, buffering, unset))
        assertFalse(ReelPlayerController.isLiveStream(true, true, buffering, unset))
        assertFalse(ReelPlayerController.isLiveStream(true, true, androidx.media3.common.Player.STATE_IDLE, unset))
        assertFalse(ReelPlayerController.isLiveStream(false, false, ready, 5_400_000L))
    }
}
