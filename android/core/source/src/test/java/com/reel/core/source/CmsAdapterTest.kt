package com.reel.core.source

import com.reel.core.model.SiteConfig
import com.reel.core.source.adapter.CmsJsonAdapter
import com.reel.core.source.adapter.PlayUrlParser
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Before
import org.junit.Test

class CmsAdapterTest {

    private lateinit var server: MockWebServer
    private lateinit var adapter: CmsJsonAdapter

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        adapter = CmsJsonAdapter(OkHttpClient())
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun playUrlParser_splitsMultiRoutesAndEpisodes() {
        val routes = PlayUrlParser.parseRoutes(
            siteKey = "lz",
            siteName = "量子",
            vodId = "101",
            playFrom = "lzm3u8\$\$\$lzmp4",
            playUrl = "第1集\$https://a/1.m3u8#第2集\$https://a/2.m3u8\$\$\$HD\$https://b/1.mp4"
        )
        assertEquals(2, routes.size)
        assertEquals(2, routes[0].episodes.size)
        assertFalse(routes[0].episodes[0].parseFlag)
        assertEquals("https://a/2.m3u8", routes[0].episodes[1].playUrl)
        assertEquals(1, routes[1].episodes.size)
    }

    @Test
    fun cmsJsonAdapter_searchesAndParsesVodList() = runTest {
        server.enqueue(
            MockResponse().setBody(
                """{"list":[{"vod_id":843,"vod_name":"花样年华","vod_year":"2000","type_name":"剧情片","vod_director":"王家卫","vod_play_from":"m3u8","vod_play_url":"正片${'$'}https://cdn/mood.m3u8"}]}"""
            )
        )
        val site = SiteConfig(key = "lz", name = "量子", type = 1, api = server.url("/api.php/provide/vod/").toString())
        val items = adapter.search(site, "花样年华")
        assertEquals(1, items.size)
        assertEquals("花样年华", items[0].title)
        assertEquals(2000, items[0].year)
        assertEquals(1, items[0].routes.size)
    }
}
