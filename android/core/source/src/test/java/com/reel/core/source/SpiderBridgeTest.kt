package com.reel.core.source

import com.reel.core.model.SiteConfig
import com.reel.core.source.spider.SpiderBridge
import org.junit.Assert.*
import org.junit.Test

class SpiderBridgeTest {

    @Test
    fun validateJarUrl_stripsMd5ResolvesRelativeAndRejectsUnsafeSchemes() {
        assertEquals("https://a.com/spider.jar", SpiderBridge.validateJarUrl("https://a.com/spider.jar;md5;abcdef"))
        assertEquals("https://a.com/dir/fan.jar", SpiderBridge.validateJarUrl("./fan.jar;md5;123", "https://a.com/dir/config.json"))
        assertNull(SpiderBridge.validateJarUrl("javascript:alert(1)"))
        assertNull(SpiderBridge.validateJarUrl(""))
    }

    @Test
    fun parseSpiderVodJson_createsStubRouteForSearchResultsWithoutPlayUrl() {
        val site = SiteConfig("csp", "爬虫站", 3, "csp_Demo")
        val raw = """{"list":[{"vod_id":"9","vod_name":"繁花"}]}"""
        val items = SpiderBridge.parseSpiderVodJson(site, raw)
        assertEquals(1, items.size)
        assertEquals("繁花", items[0].title)
        assertEquals(1, items[0].routes.size)
        assertEquals("9", items[0].routes[0].vodId)
        assertTrue(items[0].routes[0].episodes.isEmpty())
    }

    @Test
    fun parseJarSpec_extractsUrlAndValidMd5() {
        val spec = SpiderBridge.parseJarSpec(
            "http://oss4liview.moji.com/thd_file/2026/11/27/0213f017ffc1b0ffc289883771ca2c5a.jpg;md5;231915407140da7d4319728bf4266174"
        )
        assertNotNull(spec)
        assertEquals("http://oss4liview.moji.com/thd_file/2026/11/27/0213f017ffc1b0ffc289883771ca2c5a.jpg", spec!!.url)
        assertEquals("231915407140da7d4319728bf4266174", spec.expectedMd5)
    }

    @Test
    fun parsePlayerContentJson_extractsUrlAndHeaders() {
        val raw = """{"parse":0,"url":"https://cdn/video.m3u8","header":{"Referer":"https://ref.example","User-Agent":"UA"}}"""
        val res = SpiderBridge.parsePlayerContentJson(raw, "fallback")
        assertEquals("https://cdn/video.m3u8", res.url)
        assertEquals("https://ref.example", res.headers["Referer"])
        assertFalse(res.needParse)

        val jxRaw = """{"parse":0,"jx":1,"url":"https://v.qq.com/x/cover/abc.html"}"""
        val jxRes = SpiderBridge.parsePlayerContentJson(jxRaw, "fallback")
        assertTrue(jxRes.needParse)
    }

    @Test
    fun siteConfig_distinguishesJarAndJsSpidersCorrectly() {
        val jarSite = SiteConfig("wex", "瓜子", 3, "csp_WexAiGuaZiGuard")
        assertTrue(jarSite.isJarSpider())
        assertFalse(jarSite.isJsSpider())
        assertTrue(jarSite.isSupportedInM2())
        assertEquals("Jar", jarSite.supportStatusLabel())

        val jsSite = SiteConfig("drpy", "JS站", 3, "https://example.com/drpy_libs/drpy2.min.js", ext = "https://example.com/demo.js")
        assertTrue(jsSite.isJsSpider())
        assertFalse(jsSite.isJarSpider())
        assertFalse(jsSite.isSupportedInM2())
        assertEquals("JS 源，暂不支持", jsSite.supportStatusLabel())
    }

    @Test
    fun parseSpiderVodJson_keepsType3OpaquePlayUrlsAsDirectUntilPlayerContent() {
        val site = SiteConfig("wex", "瓜子", 3, "csp_WexAiGuaZiGuard")
        val raw = """{"list":[{"vod_id":"1","vod_name":"测试片","vod_play_from":"线路1${'$'}${'$'}${'$'}夸克网盘","vod_play_url":"第1集${'$'}vod_d_id=1&vurl=2${'$'}${'$'}${'$'}第1集${'$'}https://pan.quark.cn/s/abc"}]}"""
        val items = SpiderBridge.parseSpiderVodJson(site, raw)
        assertEquals(1, items.size)
        assertEquals(2, items[0].routes.size)
        assertEquals(com.reel.core.model.RouteType.DIRECT, items[0].routes[0].routeType)
        assertEquals(com.reel.core.model.RouteType.CLOUD_DRIVE, items[0].routes[1].routeType)
    }

    @Test
    fun localProxyDetection_matches127001ProxyUrls() {
        assertTrue(com.reel.core.source.spider.JarSpiderLoader.isLocalProxyUrl("http://127.0.0.1:9978/proxy?do=wex"))
        assertFalse(com.reel.core.source.spider.JarSpiderLoader.isLocalProxyUrl("https://cdn.example.com/index.m3u8"))
    }
}
