package com.reel.core.data.home

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.reel.core.database.ReelDatabase
import com.reel.core.model.*
import com.reel.core.source.adapter.CmsJsonAdapter
import com.reel.core.source.adapter.SiteHomeResult
import com.reel.core.source.adapter.VodAdapter
import com.reel.core.source.aggregate.SourceAggregator
import com.reel.core.source.probe.PlayabilityProbe
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
class HealthCheckBenchmarkTest {

    private lateinit var db: ReelDatabase
    private lateinit var server: MockWebServer

    @Before
    fun setUp() {
        db = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext(),
            ReelDatabase::class.java
        ).allowMainThreadQueries().build()
        server = MockWebServer()
        server.start()
    }

    @After
    fun tearDown() {
        db.close()
        server.shutdown()
    }

    @Test
    fun benchmark_stepByStepComparison() = runBlocking {
        if (System.getProperty("runBenchmark") != "true") return@runBlocking

        // Controlled 40-film x 4-source fixture:
        // site_fast (50ms index + 50ms seg + /share/ HTML), site_ok (100ms + 100ms + /share/),
        // site_dead (404 120ms + /share/), site_slow (3200ms stalled -> triggers 3s TTFB timeout!)
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val p = request.path.orEmpty()
                return when {
                    p.startsWith("/fast/") && p.endsWith(".m3u8") ->
                        MockResponse().setHeadersDelay(50, TimeUnit.MILLISECONDS).setBody("#EXTM3U\n#EXTINF:6.0,\nseg0.ts\n")
                    p.startsWith("/fast/") && p.endsWith(".ts") ->
                        MockResponse().setResponseCode(206).setHeadersDelay(50, TimeUnit.MILLISECONDS).setBody("A".repeat(2048))
                    p.startsWith("/ok/") && p.endsWith(".m3u8") ->
                        MockResponse().setHeadersDelay(100, TimeUnit.MILLISECONDS).setBody("#EXTM3U\n#EXTINF:6.0,\nseg0.ts\n")
                    p.startsWith("/ok/") && p.endsWith(".ts") ->
                        MockResponse().setResponseCode(206).setHeadersDelay(100, TimeUnit.MILLISECONDS).setBody("B".repeat(2048))
                    p.startsWith("/dead/") ->
                        MockResponse().setResponseCode(404).setHeadersDelay(120, TimeUnit.MILLISECONDS).setHeader("Content-Type", "text/html").setBody("<html>404</html>")
                    p.startsWith("/slow/") ->
                        MockResponse().setHeadersDelay(3200, TimeUnit.MILLISECONDS).setBody("#EXTM3U\n#EXTINF:6.0,\nseg0.ts\n")
                    p.contains("/share/") ->
                        MockResponse().setHeadersDelay(150, TimeUnit.MILLISECONDS).setHeader("Content-Type", "text/html").setBody("<html>share</html>")
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }

        val sites = listOf(
            SiteConfig("site_fast", "快源", 1, "https://fast"),
            SiteConfig("site_ok", "稳源", 1, "https://ok"),
            SiteConfig("site_dead", "死源", 1, "https://dead"),
            SiteConfig("site_slow", "慢源", 1, "https://slow")
        )
        val adapter = object : VodAdapter {
            override fun supports(site: SiteConfig) = true
            override suspend fun fetchHome(site: SiteConfig): SiteHomeResult {
                val prefix = site.key.removePrefix("site_")
                val items = (1..40).map { i ->
                    MediaItem(
                        id = "${site.key}:$i",
                        title = "测试剧集$i",
                        year = 2025,
                        kind = MediaKind.SERIES,
                        region = "中国大陆",
                        rawCategory = "国产剧",
                        sourceHits = (10000 - i * 100).toLong(),
                        remarks = "更新至12集",
                        routes = listOf(
                            PlayRoute(
                                site.key, "${site.name} · m3u8", "$i", "m3u8", routeType = RouteType.DIRECT,
                                episodes = listOf(
                                    Episode(1, "第1集", server.url("/$prefix/$i/ep1.m3u8").toString()),
                                    Episode(2, "第2集", server.url("/$prefix/$i/ep2.m3u8").toString()),
                                    Episode(3, "第3集", server.url("/$prefix/$i/ep3.m3u8").toString())
                                )
                            ),
                            PlayRoute(
                                site.key, "${site.name} · share", "$i", "share", routeType = RouteType.PARSE,
                                episodes = listOf(Episode(1, "第1集", server.url("/$prefix/share/$i").toString(), parseFlag = true))
                            )
                        )
                    )
                }
                return SiteHomeResult(emptyList(), items)
            }
            override suspend fun fetchCategory(site: SiteConfig, typeId: String, page: Int) = emptyList<MediaItem>()
            override suspend fun fetchDetail(site: SiteConfig, vodId: String): MediaItem? = null
            override suspend fun search(site: SiteConfig, keyword: String) = emptyList<MediaItem>()
        }

        val client = OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .build()
        val sourceAgg = SourceAggregator(listOf(adapter), client)
        val homeAgg = HomeAggregator(sourceAgg, db.aggregatedHomeDao(), db.playabilityDao())
        val scheduler = HealthCheckScheduler(db.aggregatedHomeDao(), db.playabilityDao(), PlayabilityProbe(client), homeAgg)

        homeAgg.aggregateFromSites(sites, pagesPerSite = 1)

        val stages = listOf(
            "0.Baseline(未优化)" to HealthCheckOptions(
                globalConcurrency = 6, perSiteConcurrency = 6,
                enableSitePreProbe = false, skipNonDirectRoutes = false,
                useTightTimeouts = false, singleRequestTimeoutMs = 8_000L,
                stopOnFirstPass = false, prioritizeTop30 = false
            ),
            "1.+源级探活+预筛(/share/跳过)" to HealthCheckOptions(
                globalConcurrency = 6, perSiteConcurrency = 6,
                enableSitePreProbe = true, skipNonDirectRoutes = true,
                useTightTimeouts = false, singleRequestTimeoutMs = 8_000L,
                stopOnFirstPass = false, prioritizeTop30 = false
            ),
            "2.+收紧超时(2s/3s/5s)+64KB TTFB" to HealthCheckOptions(
                globalConcurrency = 6, perSiteConcurrency = 6,
                enableSitePreProbe = true, skipNonDirectRoutes = true,
                useTightTimeouts = true, singleRequestTimeoutMs = 5_000L,
                stopOnFirstPass = false, prioritizeTop30 = false
            ),
            "3.+成功即停+前30优先队列" to HealthCheckOptions(
                globalConcurrency = 6, perSiteConcurrency = 6,
                enableSitePreProbe = true, skipNonDirectRoutes = true,
                useTightTimeouts = true, singleRequestTimeoutMs = 5_000L,
                stopOnFirstPass = true, prioritizeTop30 = true
            ),
            "4.+并发调参(全局12,单源<=3)" to HealthCheckOptions(
                globalConcurrency = 12, perSiteConcurrency = 3,
                enableSitePreProbe = true, skipNonDirectRoutes = true,
                useTightTimeouts = true, singleRequestTimeoutMs = 5_000L,
                stopOnFirstPass = true, prioritizeTop30 = true
            )
        )

        val sb = StringBuilder()
        sb.appendLine("=== CONTROLLED BENCHMARK (40部 x 4源: 快源+稳源+死源+慢源, 含/share/) ===")
        for ((name, opt) in stages) {
            // Reset playability_records & site liveness cache before each pass
            db.openHelper.writableDatabase.execSQL("DELETE FROM playability_records")
            scheduler.clearSiteLivenessCache()
            val r = scheduler.runIncrementalCheck(candidateLimit = 40, options = opt)
            val p = r.profile
            sb.appendLine(
                "$name | fullWall=${p.totalWallTimeMs}ms | top30Wall=${p.top30WallTimeMs}ms | reqs=${p.totalHttpRequests}(m3u8=${p.m3u8IndexRequests},seg=${p.segmentRequests}) | avgFilm=${p.avgFilmMs}ms | maxFilm=${p.maxFilmMs}ms | skipDead=${p.skippedDeadSitePairs} | skipShare=${p.skippedNonDirectRoutes} | defer=${p.deferredBackfillPairs} | eligible=${r.hotListEligibleCount}"
            )
        }

        // Real fixture (量子 + 非凡): Baseline vs Final Optimized
        val realDb = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext(),
            ReelDatabase::class.java
        ).allowMainThreadQueries().build()
        try {
            val realClient = OkHttpClient.Builder()
                .connectTimeout(8, TimeUnit.SECONDS)
                .readTimeout(12, TimeUnit.SECONDS)
                .followRedirects(true)
                .followSslRedirects(true)
                .build()
            val cms = CmsJsonAdapter(realClient)
            val rSourceAgg = SourceAggregator(listOf(cms), realClient)
            val rHomeAgg = HomeAggregator(rSourceAgg, realDb.aggregatedHomeDao(), realDb.playabilityDao())
            val rSched = HealthCheckScheduler(realDb.aggregatedHomeDao(), realDb.playabilityDao(), PlayabilityProbe(realClient), rHomeAgg)
            val lz = SiteConfig("liangzi", "量子资源", 1, "https://cj.lziapi.com/api.php/provide/vod/")
            val ff = SiteConfig("feifan", "非凡资源", 1, "https://cj.ffzyapi.com/api.php/provide/vod/")
            rHomeAgg.aggregateFromSites(listOf(lz, ff), perSiteTimeoutMs = 15_000L, pagesPerSite = 1)

            sb.appendLine()
            sb.appendLine("=== REAL FIXTURE (量子 + 非凡, Top 30) ===")
            val realOpt = rSched.runIncrementalCheck(candidateLimit = 30, options = stages.last().second)
            val rp = realOpt.profile
            sb.appendLine(
                "Optimized(全部6项) | fullWall=${rp.totalWallTimeMs}ms | top30Wall=${rp.top30WallTimeMs}ms | reqs=${rp.totalHttpRequests}(m3u8=${rp.m3u8IndexRequests},seg=${rp.segmentRequests}) | avgFilm=${rp.avgFilmMs}ms | maxFilm=${rp.maxFilmMs}ms | skipDead=${rp.skippedDeadSitePairs} | skipShare=${rp.skippedNonDirectRoutes} | eligible=${realOpt.hotListEligibleCount}"
            )
        } finally {
            realDb.close()
        }

        val text = sb.toString()
        File("build/benchmark_comparison.txt").writeText(text, Charsets.UTF_8)
        println(text)
    }
}
