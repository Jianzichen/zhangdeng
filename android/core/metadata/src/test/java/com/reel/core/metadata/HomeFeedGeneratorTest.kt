package com.reel.core.metadata

import com.reel.core.model.CategoryItem
import com.reel.core.model.MediaItem
import com.reel.core.model.SiteConfig
import com.reel.core.source.adapter.SiteHomeResult
import com.reel.core.source.adapter.VodAdapter
import com.reel.core.source.aggregate.SourceAggregator
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate

class HomeFeedGeneratorTest {

    @Test
    fun loadHome_worksWithoutTmdbAndFallsBackToNextWorkingSite() = runTest {
        val emptySite = SiteConfig(key = "empty", name = "空站点", type = 1, api = "https://empty")
        val goodSite = SiteConfig(key = "ok", name = "直连热播站", type = 1, api = "https://ok")

        val fakeAdapter = object : VodAdapter {
            override fun supports(site: SiteConfig) = true
            override suspend fun fetchHome(site: SiteConfig): SiteHomeResult {
                if (site.key == "empty") return SiteHomeResult(emptyList(), emptyList())
                return SiteHomeResult(
                    categories = listOf(CategoryItem("1", "国产剧"), CategoryItem("2", "院线电影")),
                    items = listOf(MediaItem(id = "ok:1", title = "繁花", posterUrl = "https://img/fh.jpg"))
                )
            }
            override suspend fun fetchCategory(site: SiteConfig, typeId: String, page: Int): List<MediaItem> =
                listOf(MediaItem(id = "ok:c$typeId", title = "分类影片$typeId"))
            override suspend fun fetchDetail(site: SiteConfig, vodId: String): MediaItem? = null
            override suspend fun search(site: SiteConfig, keyword: String) = emptyList<MediaItem>()
        }

        val client = OkHttpClient()
        val gen = HomeFeedGenerator(TmdbClient(client), SourceAggregator(listOf(fakeAdapter), client))

        val feed = gen.loadHome(
            date = LocalDate.of(2026, 12, 1),
            candidateSites = listOf(emptySite, goodSite),
            tmdbApiKey = "" // Zero TMDB key!
        )

        assertEquals("直连热播站", feed.activeSiteName)
        assertEquals("繁花", feed.todayFilm?.title)
        assertEquals(1, feed.newArrivals.size)
        assertEquals(2, feed.categoryShelves.size)
        assertEquals("国产剧", feed.categoryShelves[0].title)
    }
}
