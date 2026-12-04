package com.reel.core.metadata

import com.reel.core.model.*
import com.reel.core.source.adapter.SiteHomeResult
import com.reel.core.source.aggregate.SourceAggregator
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeoutOrNull
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class HomeFeedGenerator @Inject constructor(
    private val tmdbClient: TmdbClient,
    private val sourceAggregator: SourceAggregator
) {
    /**
     * Source-first Home feed: loads hero, recent arrivals, and category shelves directly from
     * the user's active source site (falling back to the next working site if the first is empty).
     * TMDB is strictly optional and only enriches the hero backdrop/synopsis when configured.
     */
    suspend fun loadHome(
        date: LocalDate,
        candidateSites: List<SiteConfig>,
        tmdbBaseUrl: String = "",
        tmdbImageBaseUrl: String = "",
        tmdbApiKey: String = ""
    ): HomeFeed = coroutineScope {
        val dateLabel = date.format(DateTimeFormatter.ofPattern("M 月 d 日"))
        if (candidateSites.isEmpty()) {
            return@coroutineScope HomeFeed(
                dateLabel = dateLabel,
                todayFilm = null,
                statusNote = "本应用不内置任何资源。先导入一个影视仓 / TVBox 配置源，即可开始看片与直播。"
            )
        }

        // Try active site first; if it returns empty, try up to 4 fallback sites so Home isn't blank
        var usedSite: SiteConfig = candidateSites.first()
        var homeResult = SiteHomeResult(emptyList(), emptyList())
        for (site in candidateSites.take(5)) {
            val adapter = sourceAggregator.adapterFor(site) ?: continue
            val res = withTimeoutOrNull(8_000L) {
                runCatching { adapter.fetchHome(site) }.getOrNull()
            }
            if (res != null && (res.items.isNotEmpty() || res.categories.isNotEmpty())) {
                usedSite = site
                homeResult = res
                break
            }
        }

        val adapter = sourceAggregator.adapterFor(usedSite)
        // Concurrently load top 4 categories for editorial shelves (e.g. 电影 / 连续剧 / 综艺 / 动漫)
        val shelves = if (adapter != null && homeResult.categories.isNotEmpty()) {
            homeResult.categories.take(4).map { cat ->
                async(Dispatchers.IO) {
                    val items = withTimeoutOrNull(6_000L) {
                        runCatching { adapter.fetchCategory(usedSite, cat.id, 1) }.getOrDefault(emptyList())
                    }.orEmpty().take(12)
                    if (items.isNotEmpty()) HomeCategoryShelf(cat.id, cat.name, items) else null
                }
            }.awaitAll().filterNotNull()
        } else {
            emptyList()
        }

        val allArrivals = homeResult.items.ifEmpty { shelves.firstOrNull()?.items.orEmpty() }
        val rawHero = allArrivals.firstOrNull { !it.posterUrl.isNullOrBlank() } ?: allArrivals.firstOrNull()

        // Optional TMDB backdrop enrichment for the Hero film (never blocks or breaks Home)
        var tmdbOk = false
        val heroFilm = if (rawHero != null && tmdbApiKey.isNotBlank() && tmdbBaseUrl.isNotBlank()) {
            val cleaned = TitleCleaner.clean(rawHero.title)
            val hit = withTimeoutOrNull(4_000L) {
                runCatching {
                    tmdbClient.searchMulti(tmdbBaseUrl, tmdbImageBaseUrl, tmdbApiKey, cleaned.title, rawHero.year ?: cleaned.year)
                        .firstOrNull()
                }.getOrNull()
            }
            if (hit != null) {
                tmdbOk = true
                rawHero.copy(
                    tmdbId = hit.tmdbId ?: rawHero.tmdbId,
                    originalTitle = rawHero.originalTitle.ifBlank { hit.originalTitle },
                    year = rawHero.year ?: hit.year,
                    backdropUrl = hit.backdropUrl ?: rawHero.backdropUrl,
                    posterUrl = rawHero.posterUrl ?: hit.posterUrl,
                    tagline = rawHero.tagline.ifBlank { hit.tagline },
                    synopsis = rawHero.synopsis.ifBlank { hit.synopsis },
                    externalRatings = rawHero.externalRatings.copy(tmdb = hit.externalRatings.tmdb)
                )
            } else rawHero
        } else rawHero

        HomeFeed(
            dateLabel = dateLabel,
            activeSiteName = usedSite.name,
            activeSiteKey = usedSite.key,
            todayFilm = heroFilm,
            newArrivals = allArrivals.take(15),
            categoryShelves = shelves,
            tmdbAvailable = tmdbOk,
            statusNote = if (heroFilm == null && shelves.isEmpty()) {
                "当前站点「${usedSite.name}」暂未返回片单，请点右上角切换其他首页站点。"
            } else null
        )
    }
}
