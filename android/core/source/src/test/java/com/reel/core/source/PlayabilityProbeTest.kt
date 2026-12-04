package com.reel.core.source

import com.reel.core.model.Episode
import com.reel.core.model.PlayRoute
import com.reel.core.model.RouteType
import com.reel.core.source.adapter.CloudDriveClassifier
import com.reel.core.source.probe.PlayabilityProbe
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

class PlayabilityProbeTest {

    private lateinit var server: MockWebServer
    private lateinit var probe: PlayabilityProbe

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        probe = PlayabilityProbe(OkHttpClient())
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun cloudClassifier_detectsAllMajorCloudProviders() {
        val q = CloudDriveClassifier.classify("https://pan.quark.cn/s/abc123")
        assertEquals(RouteType.CLOUD_DRIVE, q.type)
        assertEquals("quark", q.cloudProvider)

        val uc = CloudDriveClassifier.classify("https://drive.uc.cn/s/xyz")
        assertEquals(RouteType.CLOUD_DRIVE, uc.type)
        assertEquals("uc", uc.cloudProvider)

        val direct = CloudDriveClassifier.classify("https://cdn.example.com/a/index.m3u8")
        assertEquals(RouteType.DIRECT, direct.type)
    }

    @Test
    fun probeRoute_m3u8Index200ButDeadFirstSegmentFails() = runTest {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when (request.path) {
                "/live/index.m3u8" -> MockResponse().setBody("#EXTM3U\n#EXTINF:6.0,\nseg0.ts\n")
                "/live/seg0.ts" -> MockResponse().setResponseCode(404)
                else -> MockResponse().setResponseCode(404)
            }
        }
        val route = PlayRoute(
            siteKey = "lz", siteName = "量子", vodId = "1", routeType = RouteType.DIRECT,
            episodes = listOf(Episode(1, "正片", server.url("/live/index.m3u8").toString()))
        )
        val res = probe.probeRoute(route)
        assertFalse(res.passed)
        assertTrue(res.reason.contains("首分片"))
    }

    @Test
    fun probeRoute_seriesChecksFirstAndMiddleEpisodeAndFailsIfMiddleDead() = runTest {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when (request.path) {
                "/ep1.mp4" -> MockResponse().setResponseCode(206).setBody("FAKE_MP4_BYTES_OK")
                "/ep3.mp4" -> MockResponse().setResponseCode(404)
                else -> MockResponse().setResponseCode(206).setBody("OK")
            }
        }
        val eps = (1..5).map { Episode(it, "第${it}集", server.url("/ep$it.mp4").toString()) }
        val route = PlayRoute("lz", "量子", "2", routeType = RouteType.DIRECT, episodes = eps)
        val res = probe.probeRoute(route)
        assertFalse(res.passed)
        assertTrue(res.reason.contains("第3集"))
    }

    @Test
    fun probeRoute_cloudDriveNeverPassesPlayability() = runTest {
        val route = PlayRoute(
            "qk", "夸克", "3", routeType = RouteType.CLOUD_DRIVE, cloudProvider = "quark",
            episodes = listOf(Episode(1, "正片", "https://pan.quark.cn/s/abc"))
        )
        assertFalse(probe.probeRoute(route).passed)
    }

    @Test
    fun probeCloudShareAlive_detectsExpiredShare() = runTest {
        server.enqueue(MockResponse().setBody("<html><body>该分享已取消或链接已失效</body></html>"))
        assertEquals(false, probe.probeCloudShareAlive(server.url("/s/dead").toString()))
    }

    @Test
    fun probeRoute_resolvesRelativePathsAfterRedirectAndTwoLevelPlaylist() = runTest {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when (request.path) {
                "/entry/index.m3u8" -> MockResponse()
                    .setResponseCode(302)
                    .setHeader("Location", "/cdn-node-9/2026/master.m3u8")
                "/cdn-node-9/2026/master.m3u8" -> MockResponse()
                    .setBody("#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=2000000\n2000k/hls/mixed.m3u8\n")
                "/cdn-node-9/2026/2000k/hls/mixed.m3u8" -> MockResponse()
                    .setBody("#EXTM3U\n#EXTINF:6.0,\nseg000.ts\n")
                "/cdn-node-9/2026/2000k/hls/seg000.ts" -> MockResponse()
                    .setResponseCode(200)
                    .setBody("TS_SEGMENT_OK")
                else -> MockResponse().setResponseCode(404)
            }
        }
        val route = PlayRoute(
            "lz", "量子", "10", routeType = RouteType.DIRECT,
            episodes = listOf(Episode(1, "第1集", server.url("/entry/index.m3u8").toString()))
        )
        val res = probe.probeRoute(route)
        assertTrue("Expected pass after redirect + 2-level m3u8, got: ${res.reason}", res.passed)
    }

    @Test
    fun probeRoute_fallsBackToPlainGetWhenCdnRejectsRangeHeader() = runTest {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when (request.path) {
                "/no-range/index.m3u8" -> MockResponse().setBody("#EXTM3U\n#EXTINF:6.0,\nseg0.ts\n")
                "/no-range/seg0.ts" -> {
                    if (request.getHeader("Range") != null) {
                        MockResponse().setResponseCode(403)
                    } else {
                        MockResponse().setResponseCode(200).setBody("PLAIN_GET_TS_OK")
                    }
                }
                else -> MockResponse().setResponseCode(404)
            }
        }
        val route = PlayRoute(
            "ff", "非凡", "11", routeType = RouteType.DIRECT,
            episodes = listOf(Episode(1, "第1集", server.url("/no-range/index.m3u8").toString()))
        )
        val res = probe.probeRoute(route)
        assertTrue("Expected plain GET fallback to pass, got: ${res.reason}", res.passed)
    }

    @Test
    fun probeRoute_urlDecodesInlineHeadersMatchingPlayerHeaderExtractor() = runTest {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                if (request.getHeader("Referer") != "https://ref.example.com/play?a=1") {
                    return MockResponse().setResponseCode(403)
                }
                return when (request.path) {
                    "/hdr/index.m3u8" -> MockResponse().setBody("#EXTM3U\n#EXTINF:6.0,\nseg0.ts\n")
                    "/hdr/seg0.ts" -> MockResponse().setResponseCode(206).setBody("OK_WITH_REF")
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        val raw = "${server.url("/hdr/index.m3u8")}|Referer=https%3A%2F%2Fref.example.com%2Fplay%3Fa%3D1"
        val route = PlayRoute(
            "lz", "量子", "12", routeType = RouteType.DIRECT,
            episodes = listOf(Episode(1, "第1集", raw))
        )
        val res = probe.probeRoute(route)
        assertTrue("Expected URL-decoded Referer to pass, got: ${res.reason}", res.passed)
    }

    @Test
    fun tvBoxConfigParser_autoWrapsBareCmsApiUrlAsType1Site() {
        val bareJson = """{"code":1,"msg":"数据列表","page":1,"pagecount":10,"class":[{"type_id":1,"type_name":"电影"}],"list":[]}"""
        val parsed = com.reel.core.source.config.TvBoxConfigParser.parse(
            bareJson,
            "https://cj.lziapi.com/api.php/provide/vod/"
        )
        assertTrue(parsed is com.reel.core.model.ParsedConfig.SingleRepo)
        val cfg = (parsed as com.reel.core.model.ParsedConfig.SingleRepo).config
        assertEquals(1, cfg.sites.size)
        assertEquals(1, cfg.sites.first().type)
        assertEquals("https://cj.lziapi.com/api.php/provide/vod/", cfg.sites.first().api)
        assertTrue(cfg.sites.first().isSupportedInM2())
    }
}
