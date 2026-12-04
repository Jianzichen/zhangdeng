package com.reel.core.source

import com.reel.core.model.Episode
import com.reel.core.model.MediaItem
import com.reel.core.model.PlayRoute
import com.reel.core.model.SiteConfig
import com.reel.core.source.adapter.SiteHomeResult
import com.reel.core.source.adapter.VodAdapter
import com.reel.core.source.aggregate.SourceAggregator
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Test

class SourceAggregatorTest {

    @Test
    fun searchAll_mergesSameTitleAndIgnoresTimeoutSite() = runTest {
        val fastSite = SiteConfig(key = "fast", name = "量子", type = 1, api = "https://fast", latencyMs = 180)
        val slowSite = SiteConfig(key = "slow", name = "超时站", type = 1, api = "https://slow", latencyMs = 900)
        val secondSite = SiteConfig(key = "b", name = "非凡", type = 1, api = "https://b", latencyMs = 240)

        val fakeAdapter = object : VodAdapter {
            override fun supports(site: SiteConfig) = true
            override suspend fun fetchHome(site: SiteConfig) = SiteHomeResult(emptyList(), emptyList())
            override suspend fun fetchCategory(site: SiteConfig, typeId: String, page: Int) = emptyList<MediaItem>()
            override suspend fun fetchDetail(site: SiteConfig, vodId: String): MediaItem? = null
            override suspend fun search(site: SiteConfig, keyword: String): List<MediaItem> {
                if (site.key == "slow") delay(10_000)
                return listOf(
                    MediaItem(
                        id = "${site.key}:1",
                        title = if (site.key == "fast") "花样年华 4K修复版" else "花样年华",
                        year = 2000,
                        routes = listOf(PlayRoute(site.key, site.name, "1", latencyMs = site.latencyMs, episodes = listOf(Episode(1, "正片", "https://x/1.m3u8"))))
                    )
                )
            }
        }

        val aggregator = SourceAggregator(listOf(fakeAdapter), OkHttpClient())
        val results = aggregator.searchAll(listOf(fastSite, slowSite, secondSite), "花样年华", perSiteTimeoutMs = 300L)
        assertEquals(1, results.size)
        assertEquals(2, results[0].routes.size)
        assertEquals("量子", results[0].routes[0].siteName)
    }
}
