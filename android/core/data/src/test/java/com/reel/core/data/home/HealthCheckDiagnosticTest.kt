package com.reel.core.data.home

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.reel.core.database.ReelDatabase
import com.reel.core.model.Episode
import com.reel.core.model.PlayRoute
import com.reel.core.model.RouteType
import com.reel.core.model.SiteConfig
import com.reel.core.source.adapter.CmsJsonAdapter
import com.reel.core.source.aggregate.SourceAggregator
import com.reel.core.source.probe.PlayabilityProbe
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
class HealthCheckDiagnosticTest {

    private lateinit var db: ReelDatabase
    private val json = Json { ignoreUnknownKeys = true }

    @Before
    fun setUp() {
        db = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext(),
            ReelDatabase::class.java
        ).allowMainThreadQueries().build()
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun diagnose_realTop50Failures() = runBlocking {
        if (System.getProperty("runRealFixture") != "true") return@runBlocking

        val realClient = OkHttpClient.Builder()
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(10, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .build()

        val realSites = listOf(
            SiteConfig("lziapi", "量子资源", 1, "https://cj.lziapi.com/api.php/provide/vod/"),
            SiteConfig("ffzyapi", "非凡资源", 1, "https://cj.ffzyapi.com/api.php/provide/vod/")
        )
        val sourceAgg = SourceAggregator(listOf(CmsJsonAdapter(realClient)), realClient)
        val homeAgg = HomeAggregator(sourceAgg, db.aggregatedHomeDao(), db.playabilityDao())
        val probe = PlayabilityProbe(realClient)

        val aggSummary = homeAgg.aggregateFromSites(realSites, perSiteTimeoutMs = 15_000L, pagesPerSite = 2)
        val candidates = db.aggregatedHomeDao().getTopCandidatesByHot(50)

        val sb = StringBuilder()
        sb.appendLine("AGG_SUMMARY: sites=${aggSummary.succeededSites}/${aggSummary.totalSites}, merged=${aggSummary.mergedFilmCount}, topCandidates=${candidates.size}")

        data class Row(
            val idx: Int,
            val site: String,
            val title: String,
            val url: String,
            val passed: Boolean,
            val stage: String,
            val httpCode: String,
            val elapsedMs: Long,
            val reason: String
        )

        val rows = mutableListOf<Row>()
        val failedSamples = mutableListOf<Triple<String, String, String>>() // site, title, url

        candidates.forEachIndexed { i, film ->
            val routes = db.aggregatedHomeDao().getRoutesForFilm(film.mergeKey)
            val directRoutes = routes.filter { it.routeType == RouteType.DIRECT.name }
            if (directRoutes.isEmpty()) {
                rows.add(Row(i + 1, routes.firstOrNull()?.siteKey ?: "none", film.title, "", false, "提取地址", "-", 0L, "无DIRECT直链(仅${routes.map { it.routeType }.distinct()})"))
                return@forEachIndexed
            }
            // Test the primary direct route of each site for this film
            val primary = directRoutes.first()
            val eps = runCatching { json.decodeFromString<List<Episode>>(primary.episodesJson) }.getOrDefault(emptyList())
            val firstUrl = eps.firstOrNull()?.playUrl.orEmpty()
            val route = PlayRoute(
                siteKey = primary.siteKey,
                siteName = primary.siteName,
                vodId = primary.vodId,
                flag = primary.flag,
                episodes = eps,
                routeType = RouteType.DIRECT
            )
            val t0 = System.currentTimeMillis()
            val res = probe.probeRoute(route, timeoutMs = 5_000L, useTightTimeouts = true)
            val dt = System.currentTimeMillis() - t0
            val reason = res.reason
            val stage = when {
                res.passed -> "通过"
                reason.contains("非 HTTP") || reason.contains("无剧集") -> "提取地址"
                reason.contains("首分片") -> "拉分片"
                reason.contains("m3u8") || reason.contains("索引") -> "拉索引"
                reason.contains("超时") -> "超时(未区分)"
                else -> "拉索引/分片"
            }
            val codeMatch = Regex("HTTP\\s+(\\d{3})").find(reason)?.groupValues?.get(1) ?: "-"
            rows.add(Row(i + 1, primary.siteKey, film.title, firstUrl, res.passed, stage, codeMatch, dt, reason))
            if (!res.passed && firstUrl.startsWith("http") && failedSamples.size < 12) {
                failedSamples.add(Triple(primary.siteKey, film.title, firstUrl))
            }
        }

        // Breakdown table
        sb.appendLine("\n=== BREAKDOWN BY (site, stage, httpCode, reasonType) ===")
        val grouped = rows.groupBy {
            val exc = when {
                it.passed -> "OK"
                it.httpCode != "-" -> "HTTP_${it.httpCode}"
                it.reason.contains("Timeout") || it.reason.contains("超时") -> "Timeout"
                it.reason.contains("Exception") -> Regex("([A-Za-z]+Exception)").find(it.reason)?.groupValues?.get(1) ?: it.reason
                else -> it.reason.take(30)
            }
            "${it.site} | ${it.stage} | HTTP=${it.httpCode} | $exc"
        }
        grouped.entries.sortedByDescending { it.value.size }.forEach { (k, list) ->
            val avg = list.map { it.elapsedMs }.average().toLong()
            val max = list.maxOf { it.elapsedMs }
            sb.appendLine("$k => count=${list.size}, avg=${avg}ms, max=${max}ms")
        }

        sb.appendLine("\n=== PER-FILM DETAIL (TOP 50) ===")
        rows.forEach { r ->
            sb.appendLine("#${r.idx} [${r.site}] ${r.title} | pass=${r.passed} | stage=${r.stage} | http=${r.httpCode} | ${r.elapsedMs}ms | reason=${r.reason} | url=${r.url}")
        }

        // Deep inspect 10 failed URLs: check redirect, m3u8 body, segment URL resolution
        sb.appendLine("\n=== DEEP INSPECT 10 FAILED URLS ===")
        val ua = "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/126.0 Mobile Safari/537.36"
        failedSamples.take(10).forEachIndexed { idx, (site, title, url) ->
            sb.appendLine("\n--- Sample ${idx + 1}: [$site] $title ---")
            sb.appendLine("ORIG_URL: $url")
            val t0 = System.currentTimeMillis()
            runCatching {
                val req = Request.Builder().url(url).header("User-Agent", ua).build()
                realClient.newCall(req).execute().use { resp ->
                    val dt = System.currentTimeMillis() - t0
                    val finalUrl = resp.request.url.toString()
                    val body = resp.body?.string().orEmpty()
                    sb.appendLine("INDEX_GET: code=${resp.code}, ${dt}ms, contentType=${resp.header("Content-Type")}, redirected=${finalUrl != url}")
                    sb.appendLine("FINAL_URL: $finalUrl")
                    sb.appendLine("BODY_HEAD:\n${body.lines().take(12).joinToString("\n")}")
                    if (resp.isSuccessful && body.contains("#EXTM3U")) {
                        val firstLine = body.lineSequence().map { it.trim() }.firstOrNull { it.isNotBlank() && !it.startsWith("#") }
                        if (firstLine != null) {
                            val resolvedByOrig = okhttp3.HttpUrl.run { url.toHttpUrlOrNull()?.resolve(firstLine)?.toString() }
                            val resolvedByFinal = resp.request.url.resolve(firstLine)?.toString()
                            sb.appendLine("FIRST_ENTRY: $firstLine")
                            sb.appendLine("RESOLVED_BY_ORIG : $resolvedByOrig")
                            sb.appendLine("RESOLVED_BY_FINAL: $resolvedByFinal")
                        }
                    }
                }
            }.onFailure { e ->
                sb.appendLine("INDEX_GET_ERR: ${e.javaClass.simpleName}: ${e.message}")
            }
        }

        val outFile = File("build/diag_top50.txt")
        outFile.parentFile?.mkdirs()
        outFile.writeText(sb.toString())
        val urlsFile = File("build/diag_10_urls.txt")
        urlsFile.writeText(failedSamples.take(10).joinToString("\n") { "${it.first}\t${it.second}\t${it.third}" })
        println("DIAG_WRITTEN: ${outFile.absolutePath} (${rows.size} rows, pass=${rows.count { it.passed }})")
    }

    @Test
    fun verify_realFixtureWallClock() = runBlocking {
        if (System.getProperty("runRealFixture") != "true") return@runBlocking

        val realClient = OkHttpClient.Builder()
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(10, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .build()

        val realSites = listOf(
            SiteConfig("lziapi", "量子资源", 1, "https://cj.lziapi.com/api.php/provide/vod/"),
            SiteConfig("ffzyapi", "非凡资源", 1, "https://cj.ffzyapi.com/api.php/provide/vod/")
        )
        val sourceAgg = SourceAggregator(listOf(CmsJsonAdapter(realClient)), realClient)
        val homeAgg = HomeAggregator(sourceAgg, db.aggregatedHomeDao(), db.playabilityDao())
        val scheduler = HealthCheckScheduler(db.aggregatedHomeDao(), db.playabilityDao(), PlayabilityProbe(realClient), homeAgg)

        val aggSummary = homeAgg.aggregateFromSites(realSites, perSiteTimeoutMs = 15_000L, pagesPerSite = 2)
        val report = scheduler.runIncrementalCheck(
            candidateLimit = 50,
            maxConcurrency = 12,
            options = HealthCheckOptions(
                globalConcurrency = 12,
                perSiteConcurrency = 3,
                enableSitePreProbe = true,
                skipNonDirectRoutes = true,
                useTightTimeouts = true,
                stopOnFirstPass = true,
                prioritizeTop30 = true
            )
        )
        val p = report.profile
        val line = buildString {
            appendLine("=== REAL FIXTURE WALL-CLOCK (量子 + 非凡, 全部 6 项优化 + 3 处 Bug 修复后) ===")
            appendLine("merged=${aggSummary.mergedFilmCount}, candidates=${report.candidateCount}, passedPairs=${report.passedPairs}, failedPairs=${report.failedPairs}, hotListEligible=${report.hotListEligibleCount}")
            appendLine("fullWall=${p.totalWallTimeMs}ms | top30Wall=${p.top30WallTimeMs}ms | reqs=${p.totalHttpRequests}(m3u8=${p.m3u8IndexRequests},seg=${p.segmentRequests}) | avgFilm=${p.avgFilmMs}ms | maxFilm=${p.maxFilmMs}ms(${p.slowestFilmTitle})")
            appendLine("skipDead=${p.skippedDeadSitePairs} | skipShare=${p.skippedNonDirectRoutes} | defer=${p.deferredBackfillPairs}")
        }
        File("build/real_wallclock.txt").writeText(line)
        println(line)
    }

    @Test
    fun verify_twoConsecutiveRefreshesTtlAndDeadline() = runBlocking {
        if (System.getProperty("runRealFixture") != "true") return@runBlocking

        val realClient = OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .build()

        val realSites = listOf(
            SiteConfig("lziapi", "量子资源", 1, "https://cj.lziapi.com/api.php/provide/vod/"),
            SiteConfig("ffzyapi", "非凡资源", 1, "https://cj.ffzyapi.com/api.php/provide/vod/")
        )
        val sourceAgg = SourceAggregator(listOf(CmsJsonAdapter(realClient)), realClient)
        val homeAgg = HomeAggregator(sourceAgg, db.aggregatedHomeDao(), db.playabilityDao())
        val scheduler = HealthCheckScheduler(db.aggregatedHomeDao(), db.playabilityDao(), PlayabilityProbe(realClient), homeAgg)

        val prodOpts = HealthCheckOptions(
            globalConcurrency = 12,
            perSiteConcurrency = 3,
            enableSitePreProbe = true,
            skipNonDirectRoutes = true,
            useTightTimeouts = true,
            singleRequestTimeoutMs = 5_000L,
            stopOnFirstPass = true,
            prioritizeTop30 = true,
            overallDeadlineMs = 20_000L,
            firstBatchThreshold = 6
        )

        // --- Refresh #1 (Production path: pagesPerSite=1, candidateLimit=250) ---
        val t1Agg0 = System.currentTimeMillis()
        val agg1 = homeAgg.aggregateFromSites(realSites, perSiteTimeoutMs = 8_000L, pagesPerSite = 1, overallTimeoutMs = 12_000L)
        val agg1Ms = System.currentTimeMillis() - t1Agg0
        var firstBatchCalled1 = false
        val r1 = scheduler.runIncrementalCheck(
            candidateLimit = 250,
            maxConcurrency = 12,
            options = prodOpts,
            onFirstBatchReady = { firstBatchCalled1 = true }
        )

        // --- Refresh #2 (Consecutive refresh on same persistent Room DB, clear in-memory site cache to prove Room TTL alone works!) ---
        scheduler.clearSiteLivenessCache()
        val t2Agg0 = System.currentTimeMillis()
        val agg2 = homeAgg.aggregateFromSites(realSites, perSiteTimeoutMs = 8_000L, pagesPerSite = 1, overallTimeoutMs = 12_000L)
        val agg2Ms = System.currentTimeMillis() - t2Agg0
        var firstBatchCalled2 = false
        val r2 = scheduler.runIncrementalCheck(
            candidateLimit = 250,
            maxConcurrency = 12,
            options = prodOpts,
            onFirstBatchReady = { firstBatchCalled2 = true }
        )

        val out = buildString {
            appendLine("=== PRODUCTION REFRESH PATH: 2 CONSECUTIVE REFRESHES (量子 + 非凡) ===")
            appendLine("Refresh #1: agg=${agg1Ms}ms, films=${agg1.mergedFilmCount}, sourceEntries=${agg1.totalSourceEntries}, candidates=${r1.candidateCount}, probedPairs=${r1.probedPairs}, probedEpisodes=${r1.profile.probedEpisodeCount}, httpReqs=${r1.profile.totalHttpRequests}(m3u8=${r1.profile.m3u8IndexRequests},seg=${r1.profile.segmentRequests}), passed=${r1.passedPairs}, failed=${r1.failedPairs}, hotEligible=${r1.hotListEligibleCount}, pendingRecheck=${r1.pendingRecheckCount}, hitDeadline=${r1.profile.hitDeadline}, spinnerStopAt=${r1.profile.timeToFirstBatchMs}ms(cb=$firstBatchCalled1), totalCheckWall=${r1.profile.totalWallTimeMs}ms")
            appendLine("Refresh #2: agg=${agg2Ms}ms, films=${agg2.mergedFilmCount}, sourceEntries=${agg2.totalSourceEntries}, candidates=${r2.candidateCount}, skippedFresh=${r2.skippedFreshPairs}, probedPairs=${r2.probedPairs}, probedEpisodes=${r2.profile.probedEpisodeCount}, httpReqs=${r2.profile.totalHttpRequests}(m3u8=${r2.profile.m3u8IndexRequests},seg=${r2.profile.segmentRequests}), passed=${r2.passedPairs}, failed=${r2.failedPairs}, hotEligible=${r2.hotListEligibleCount}, pendingRecheck=${r2.pendingRecheckCount}, spinnerStopAt=${r2.profile.timeToFirstBatchMs}ms(cb=$firstBatchCalled2), totalCheckWall=${r2.profile.totalWallTimeMs}ms")
        }
        File("build/refresh_ttl_verification.txt").writeText(out)
        println(out)
    }

    @Test
    fun acceptance_appendixSection6_top20Sample() = runBlocking {
        if (System.getProperty("runRealFixture") != "true") return@runBlocking

        val realClient = OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .build()

        val realSites = listOf(
            SiteConfig("lziapi", "量子资源", 1, "https://cj.lziapi.com/api.php/provide/vod/"),
            SiteConfig("ffzyapi", "非凡资源", 1, "https://cj.ffzyapi.com/api.php/provide/vod/")
        )
        val sourceAgg = SourceAggregator(listOf(CmsJsonAdapter(realClient)), realClient)
        val homeAgg = HomeAggregator(sourceAgg, db.aggregatedHomeDao(), db.playabilityDao())
        val probe = PlayabilityProbe(realClient)
        val scheduler = HealthCheckScheduler(db.aggregatedHomeDao(), db.playabilityDao(), probe, homeAgg)

        // Aggregate 2 pages per site so Hot List has >= 20 real playable films from 量子 while 非凡 is skipped as abnormal 403 source
        val agg = homeAgg.aggregateFromSites(realSites, perSiteTimeoutMs = 15_000L, pagesPerSite = 2, overallTimeoutMs = 20_000L)
        val report = scheduler.runIncrementalCheck(
            candidateLimit = 60,
            maxConcurrency = 12,
            options = HealthCheckOptions(
                globalConcurrency = 12,
                perSiteConcurrency = 3,
                enableSitePreProbe = true,
                skipNonDirectRoutes = true,
                useTightTimeouts = true,
                singleRequestTimeoutMs = 5_000L,
                stopOnFirstPass = true,
                prioritizeTop30 = true,
                overallDeadlineMs = 40_000L,
                firstBatchThreshold = 6
            )
        )

        val hotList = db.aggregatedHomeDao().getHotList(100)
        val top20 = hotList.take(20)
        val shortDramas = db.aggregatedHomeDao().getTopCandidatesByHot(100).filter { it.isShortDrama }
        val sb = StringBuilder()
        sb.appendLine("=== APPENDIX §6 ACCEPTANCE: 量子(主) + 非凡(异常403跳过) ===")
        sb.appendLine("AGG: sites=${agg.succeededSites}/${agg.totalSites}, merged=${agg.mergedFilmCount}, sourceEntries=${agg.totalSourceEntries}")
        sb.appendLine("CHECK: candidates=${report.candidateCount}, passed=${report.passedPairs}, failed=${report.failedPairs}, skipDead=${report.profile.skippedDeadSitePairs}, hotListTotal=${hotList.size}, shortDramaIsolated=${shortDramas.size}, wall=${report.profile.totalWallTimeMs}ms")
        sb.appendLine("\n=== TOP 20 HOT LIST LIVE SPOT-CHECK ===")

        var livePass = 0
        top20.forEachIndexed { idx, film ->
            val routes = db.aggregatedHomeDao().getRoutesForFilm(film.mergeKey)
            val direct = routes.firstOrNull { it.routeType == RouteType.DIRECT.name && it.siteKey == "lziapi" }
                ?: routes.firstOrNull { it.routeType == RouteType.DIRECT.name }
            val eps = direct?.let { runCatching { json.decodeFromString<List<Episode>>(it.episodesJson) }.getOrDefault(emptyList()) }.orEmpty()
            val playRoute = direct?.let {
                PlayRoute(it.siteKey, it.siteName, it.vodId, it.flag, episodes = eps, routeType = RouteType.DIRECT)
            }
            val liveRes = if (playRoute != null) probe.probeRoute(playRoute, timeoutMs = 5_000L, useTightTimeouts = true) else null
            if (liveRes?.passed == true) livePass++
            val host = runCatching { java.net.URI(eps.firstOrNull()?.playUrl.orEmpty()).host }.getOrDefault("-")
            sb.appendLine("#${idx + 1} | ${film.title} | cat=${film.unifiedCategory} | year=${film.year ?: "-"} | eps=${eps.size} | host=$host | livePass=${liveRes?.passed} | ttfb=${liveRes?.latencyMs ?: -1}ms | reason=${liveRes?.reason ?: "no_route"} | poster=${!film.posterUrl.isNullOrBlank()}")
        }
        sb.appendLine("\nTOP20_SUMMARY: sampled=${top20.size}, livePlayable=$livePass/${top20.size}")

        File("build/appendix_s6_top20.txt").writeText(sb.toString())
        println(sb.toString())
    }
}
