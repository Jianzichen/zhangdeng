package com.reel.core.source.aggregate

import com.reel.core.model.*
import com.reel.core.source.adapter.ResolvedPlayUrl
import com.reel.core.source.adapter.VodAdapter
import com.reel.core.source.spider.JarSpiderLoader
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class SourceAggregator @Inject constructor(
    private val adapters: List<@JvmSuppressWildcards VodAdapter>,
    private val client: OkHttpClient
) {
    // Measured EMA search latency & consecutive failure streak so fastest search sites always run first.
    private val searchLatencyMs = ConcurrentHashMap<String, Long>()
    private val searchFailStreak = ConcurrentHashMap<String, Int>()

    fun adapterFor(site: SiteConfig): VodAdapter? = adapters.firstOrNull { it.supports(site) }

    fun jarSpiderLoader(): JarSpiderLoader? = adapters.filterIsInstance<JarSpiderLoader>().firstOrNull()

    fun configureDefaultJar(jarSpec: String, configUrl: String, configId: String = "default") {
        adapters.filterIsInstance<JarSpiderLoader>().forEach {
            it.configureDefaultJar(jarSpec, configUrl, configId)
        }
    }

    private fun pickSearchCandidates(sites: List<SiteConfig>, limit: Int): List<SiteConfig> {
        val jarLoader = jarSpiderLoader()
        return sites
            .filter { site ->
                site.searchable &&
                    adapterFor(site) != null &&
                    !com.reel.core.source.adapter.CloudDriveClassifier.isCloudOrMetaSite(site) &&
                    (site.type != 3 || jarLoader?.isSiteInCooldown(site.key) != true)
            }
            .sortedWith(
                compareBy<SiteConfig> { (searchFailStreak[it.key] ?: 0).coerceAtMost(3) }
                    .thenBy { if (it.type == 0 || it.type == 1) 0 else 1 }
                    .thenBy { searchLatencyMs[it.key] ?: 1_200L }
            )
            .take(limit)
    }

    private suspend fun searchSingleSiteTimed(
        site: SiteConfig,
        keyword: String,
        perSiteTimeoutMs: Long
    ): List<MediaItem> {
        val startedAt = System.currentTimeMillis()
        val result = withTimeoutOrNull(perSiteTimeoutMs) {
            runCatching { adapterFor(site)?.search(site, keyword) }.getOrNull()
        }
        val elapsed = (System.currentTimeMillis() - startedAt).coerceAtLeast(50L)
        if (result == null) {
            searchFailStreak.compute(site.key) { _, prev -> ((prev ?: 0) + 1).coerceAtMost(5) }
            searchLatencyMs[site.key] = ((searchLatencyMs[site.key] ?: 1_500L) + 2_000L).coerceAtMost(8_000L)
            return emptyList()
        }
        searchFailStreak[site.key] = 0
        searchLatencyMs.compute(site.key) { _, prev ->
            if (prev == null) elapsed else (prev * 2 + elapsed) / 3
        }
        // Guard against broken CMS/Spider search endpoints that ignore `wd` and dump their homepage list
        val kwNorm = normalizeSearchText(keyword)
        if (kwNorm.isNotEmpty() && result.size >= 6) {
            val anyRelevant = result.any { item -> isLooselyRelevant(item.title, kwNorm) }
            if (!anyRelevant) return emptyList()
        }
        return result
    }

    private fun normalizeSearchText(s: String): String =
        s.lowercase().replace(Regex("[\\s·・:：\\-—_《》【】\\[\\]()（）!！?？,，.。]"), "")

    private fun isLooselyRelevant(title: String, kwNorm: String): Boolean {
        val tNorm = normalizeSearchText(title)
        if (tNorm.isEmpty() || kwNorm.isEmpty()) return false
        if (tNorm.contains(kwNorm) || kwNorm.contains(tNorm)) return true
        val kwChars = kwNorm.toSet()
        val hit = kwChars.count { it in tNorm }
        return hit * 10 >= kwChars.size * 6 // >= 60% unique chars match
    }

    suspend fun searchAll(
        sites: List<SiteConfig>,
        keyword: String,
        maxConcurrency: Int = 14,
        perSiteTimeoutMs: Long = 3_500L,
        overallTimeoutMs: Long = 4_500L
    ): List<AggregatedVod> = coroutineScope {
        val semaphore = Semaphore(maxConcurrency.coerceIn(4, 16))
        val candidates = pickSearchCandidates(sites, limit = 20)
        val deadline = System.currentTimeMillis() + overallTimeoutMs

        val rawItems = candidates.map { site ->
            async(Dispatchers.IO) {
                semaphore.withPermit {
                    val remain = deadline - System.currentTimeMillis()
                    if (remain < 300L) return@withPermit emptyList()
                    searchSingleSiteTimed(site, keyword, remain.coerceAtMost(perSiteTimeoutMs))
                }
            }
        }.awaitAll().flatten()

        mergeByNormalizedTitle(rawItems)
    }

    /**
     * Progressive streaming search: emits merged results as soon as the fastest sites respond,
     * with a strict overall deadline so search never hangs on slow/dead sources.
     */
    fun searchAllStreaming(
        sites: List<SiteConfig>,
        keyword: String,
        maxConcurrency: Int = 14,
        perSiteTimeoutMs: Long = 3_500L,
        overallTimeoutMs: Long = 4_000L
    ): Flow<List<AggregatedVod>> = channelFlow {
        val candidates = pickSearchCandidates(sites, limit = 18)
        if (candidates.isEmpty()) return@channelFlow

        val semaphore = Semaphore(maxConcurrency.coerceIn(4, 16))
        val accMutex = Mutex()
        val accumulated = mutableListOf<MediaItem>()
        var lastEmitAt = 0L
        var emittedCount = 0
        val deadline = System.currentTimeMillis() + overallTimeoutMs

        withTimeoutOrNull(overallTimeoutMs) {
            coroutineScope {
                candidates.forEach { site ->
                    launch(Dispatchers.IO) {
                        semaphore.withPermit {
                            val remain = deadline - System.currentTimeMillis()
                            if (remain < 300L) return@withPermit
                            val items = searchSingleSiteTimed(site, keyword, remain.coerceAtMost(perSiteTimeoutMs))
                            if (items.isEmpty()) return@withPermit
                            val snapshot = accMutex.withLock {
                                accumulated.addAll(items)
                                val now = System.currentTimeMillis()
                                val shouldEmit = emittedCount == 0 || (now - lastEmitAt >= 150L)
                                if (shouldEmit) {
                                    lastEmitAt = now
                                    emittedCount++
                                    mergeByNormalizedTitle(accumulated.toList())
                                } else null
                            }
                            if (snapshot != null) {
                                trySend(snapshot)
                            }
                        }
                    }
                }
            }
        }

        val finalMerged = accMutex.withLock {
            if (accumulated.isEmpty()) emptyList() else mergeByNormalizedTitle(accumulated.toList())
        }
        if (finalMerged.isNotEmpty()) {
            send(finalMerged)
        }
    }

    /**
     * Expands stub routes (from Spider/CMS search results that lack episodes) by calling fetchDetail().
     */
    suspend fun hydrateRoutes(
        sites: List<SiteConfig>,
        routes: List<PlayRoute>,
        perRouteTimeoutMs: Long = 6_000L
    ): List<PlayRoute> = coroutineScope {
        val siteMap = sites.associateBy { it.key }
        val semaphore = Semaphore(4)
        val prioritized = routes
            .filterNot { com.reel.core.source.adapter.CloudDriveClassifier.isCloudRoute(it) }
            .sortedBy { if (it.episodes.isNotEmpty()) 0 else 1 }
        prioritized.take(10).map { route ->
            async(Dispatchers.IO) {
                if (route.episodes.isNotEmpty()) return@async listOf(route)
                val site = siteMap[route.siteKey] ?: return@async emptyList()
                val adapter = adapterFor(site) ?: return@async emptyList()
                semaphore.withPermit {
                    withTimeoutOrNull(perRouteTimeoutMs) {
                        runCatching {
                            adapter.fetchDetail(site, route.vodId)?.routes.orEmpty()
                                .filter { it.episodes.isNotEmpty() && !com.reel.core.source.adapter.CloudDriveClassifier.isCloudRoute(it) }
                        }.getOrDefault(emptyList())
                    }.orEmpty()
                }
            }
        }.awaitAll().flatten()
            .filterNot { com.reel.core.source.adapter.CloudDriveClassifier.isCloudRoute(it) }
            .sortedWith(
                compareBy<PlayRoute> { it.routeType != RouteType.DIRECT }
                    .thenBy { it.latencyMs ?: Int.MAX_VALUE }
            )
    }

    private fun isCloudDriveRoute(route: PlayRoute): Boolean {
        val sampleUrl = route.episodes.firstOrNull()?.playUrl.orEmpty()
        return isCloudDriveHint("${route.siteName} ${route.flag} $sampleUrl")
    }

    private fun isCloudDriveHint(text: String): Boolean {
        val lower = text.lowercase()
        return CLOUD_DRIVE_KEYWORDS.any { lower.contains(it) }
    }

    companion object {
        private val CLOUD_DRIVE_KEYWORDS = listOf(
            "夸克", "quark", "阿里", "ali", "优汐", "uc", "115", "天翼", "百度", "网盘", "玩偶", "wogg", "云盘", "eyjhijoicxvhcm"
        )
    }

    suspend fun resolvePlayUrl(
        site: SiteConfig?,
        flag: String,
        rawUrl: String,
        parses: List<ParseConfig> = emptyList()
    ): ResolvedPlayUrl {
        if (site == null) return ResolvedPlayUrl(url = rawUrl)
        val adapter = adapterFor(site) ?: return ResolvedPlayUrl(url = rawUrl)
        val first = runCatching {
            withTimeoutOrNull(8_000L) { adapter.resolvePlayUrl(site, flag, rawUrl) }
                ?: ResolvedPlayUrl(url = rawUrl)
        }.getOrDefault(ResolvedPlayUrl(url = rawUrl))

        // Red Line #5: Do NOT invoke config parses for Type 3 spiders; keep existing CMS path untouched.
        if (site.type != 3 && first.needParse && first.url.startsWith("http", ignoreCase = true) && parses.isNotEmpty()) {
            val jsonParses = parses.filter { it.type == 1 && it.url.startsWith("http", ignoreCase = true) }.take(4)
            for (p in jsonParses) {
                val parsed = tryJsonParse(p.url, first.url)
                if (parsed != null) return parsed
            }
        }
        return first
    }

    private suspend fun tryJsonParse(parseBaseUrl: String, videoUrl: String): ResolvedPlayUrl? =
        withContext(Dispatchers.IO) {
            withTimeoutOrNull(5_000L) {
                runCatching {
                    val encoded = java.net.URLEncoder.encode(videoUrl, "UTF-8")
                    val req = Request.Builder()
                        .url(parseBaseUrl + encoded)
                        .header("User-Agent", "Mozilla/5.0 Reel/0.1")
                        .build()
                    client.newCall(req).execute().use { resp ->
                        if (!resp.isSuccessful) return@runCatching null
                        val body = resp.body?.string().orEmpty()
                        val res = com.reel.core.source.spider.SpiderBridge.parsePlayerContentJson(body, "")
                        if (res.url.startsWith("http", ignoreCase = true)) res.copy(needParse = false) else null
                    }
                }.getOrNull()
            }
        }

    suspend fun pingSites(sites: List<SiteConfig>, timeoutMs: Long = 3_000L): Map<String, Int?> = coroutineScope {
        val semaphore = Semaphore(6)
        sites.map { site ->
            async(Dispatchers.IO) {
                semaphore.withPermit {
                    val ms = if (site.type == 3 && site.api.startsWith("csp_")) {
                        // Jar spider sites don't have an HTTP API URL to HEAD; mark as ready
                        0
                    } else {
                        withTimeoutOrNull(timeoutMs) {
                            val start = System.currentTimeMillis()
                            runCatching {
                                val req = Request.Builder().url(site.api).head().build()
                                client.newCall(req).execute().use { resp ->
                                    if (resp.code in 200..499) (System.currentTimeMillis() - start).toInt() else null
                                }
                            }.getOrNull()
                        }
                    }
                    site.key to ms
                }
            }
        }.awaitAll().toMap()
    }

    fun mergeByNormalizedTitle(items: List<MediaItem>): List<AggregatedVod> {
        val grouped = linkedMapOf<String, MutableList<MediaItem>>()
        for (item in items) {
            val norm = normalizeKey(item.title)
            val key = if (item.year != null) "$norm|${item.year}" else norm
            grouped.getOrPut(key) { mutableListOf() }.add(item)
        }
        return grouped.values.map { list ->
            val primary = list.first()
            val routes = list.flatMap { it.routes }
                .sortedBy { it.latencyMs ?: Int.MAX_VALUE }
            AggregatedVod(
                normalizedTitle = normalizeKey(primary.title),
                title = primary.title,
                year = list.firstNotNullOfOrNull { it.year },
                posterUrl = list.firstNotNullOfOrNull { it.posterUrl },
                kind = primary.kind,
                remarks = primary.remarks,
                routes = routes
            )
        }.sortedByDescending { it.routes.size }
    }

    fun normalizeKey(raw: String): String =
        raw.lowercase()
            .replace(Regex("(\\s|4k|1080p|720p|hd|bd|蓝光|修复版|中字|国语|粤语|更新至\\d+|全\\d+集|完结)"), "")
            .replace(Regex("[\\p{Punct}（）【】《》·：]"), "")
            .trim()
}
