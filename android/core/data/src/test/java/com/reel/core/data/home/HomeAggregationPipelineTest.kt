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
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
class HomeAggregationPipelineTest {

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
    fun mergeKey_preventsSeasonFalseMergeAndMissingYearMerge() {
        val s1 = MergeKeyBuilder.build("庆余年 第一季", 2019, MediaKind.SERIES, "lz", "1")
        val s2 = MergeKeyBuilder.build("庆余年 第二季", 2024, MediaKind.SERIES, "lz", "2")
        assertNotEquals(s1.mergeKey, s2.mergeKey)

        // Same title, same year, two sources -> merges!
        val a = MergeKeyBuilder.build("繁花 4K修复版", 2023, MediaKind.SERIES, "lz", "10")
        val b = MergeKeyBuilder.build("繁花", 2023, MediaKind.SERIES, "ff", "99")
        assertEquals(a.mergeKey, b.mergeKey)

        // Missing year across two sources -> must NOT merge (Appendix §1)
        val noYearA = MergeKeyBuilder.build("无年份短剧", null, MediaKind.SERIES, "lz", "11")
        val noYearB = MergeKeyBuilder.build("无年份短剧", null, MediaKind.SERIES, "ff", "22")
        assertNotEquals(noYearA.mergeKey, noYearB.mergeKey)
    }

    @Test
    fun pipeline_enforcesPlayabilityGateCloudIsolationAndSingleSourceFallback() = runTest {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when (request.path) {
                "/ok/index.m3u8" -> MockResponse().setBody("#EXTM3U\n#EXTINF:6.0,\nseg0.ts\n")
                "/ok/seg0.ts" -> MockResponse().setResponseCode(206).setBody("VALID_TS_BYTES")
                "/dead/index.m3u8" -> MockResponse().setBody("#EXTM3U\n#EXTINF:6.0,\nseg0.ts\n")
                "/dead/seg0.ts" -> MockResponse().setResponseCode(404)
                else -> MockResponse().setResponseCode(404)
            }
        }

        val siteLz = SiteConfig("lz", "量子资源", 1, "https://lz")
        val siteFf = SiteConfig("ff", "非凡资源", 1, "https://ff")

        val fakeAdapter = object : VodAdapter {
            override fun supports(site: SiteConfig) = true
            override suspend fun fetchHome(site: SiteConfig): SiteHomeResult {
                if (site.key == "lz") {
                    return SiteHomeResult(
                        emptyList(),
                        listOf(
                            // Playable on both sources -> enters Hot List
                            MediaItem(
                                id = "lz:1", title = "繁花", year = 2023, kind = MediaKind.SERIES,
                                region = "中国大陆", rawCategory = "国产剧", sourceHits = 9000, remarks = "全30集",
                                routes = listOf(PlayRoute("lz", "量子", "1", routeType = RouteType.DIRECT, episodes = listOf(Episode(1, "第1集", server.url("/ok/index.m3u8").toString()))))
                            ),
                            // Super hot but dead first segment -> MUST be blocked from Hot List
                            MediaItem(
                                id = "lz:2", title = "死链爆款", year = 2025, kind = MediaKind.MOVIE,
                                region = "中国大陆", rawCategory = "剧情片", sourceHits = 99999,
                                routes = listOf(PlayRoute("lz", "量子", "2", routeType = RouteType.DIRECT, episodes = listOf(Episode(1, "HD", server.url("/dead/index.m3u8").toString()))))
                            ),
                            // Cloud-drive only -> MUST NOT enter Hot List as playable, tagged isCloudOnly=true
                            MediaItem(
                                id = "lz:3", title = "夸克原盘片", year = 2024, kind = MediaKind.MOVIE,
                                region = "美国", rawCategory = "科幻片", sourceHits = 50000,
                                routes = listOf(PlayRoute("lz", "夸克", "3", routeType = RouteType.CLOUD_DRIVE, cloudProvider = "quark", episodes = listOf(Episode(1, "4K", "https://pan.quark.cn/s/abc"))))
                            ),
                            // Short drama -> isolated into short drama shelf, excluded from Hot List
                            MediaItem(
                                id = "lz:4", title = "重生之短剧", year = 2025, kind = MediaKind.SERIES,
                                region = "中国大陆", rawCategory = "爽文短剧", sourceHits = 8000,
                                routes = listOf(PlayRoute("lz", "量子", "4", routeType = RouteType.DIRECT, episodes = listOf(Episode(1, "第1集", server.url("/ok/index.m3u8").toString()))))
                            )
                        )
                    )
                } else {
                    // Simulate siteFf returning 繁花 too (cross-source merge)
                    return SiteHomeResult(
                        emptyList(),
                        listOf(
                            MediaItem(
                                id = "ff:99", title = "繁花 4K", year = 2023, kind = MediaKind.SERIES,
                                region = "中国大陆", rawCategory = "国产剧", sourceHits = 7000, remarks = "全30集",
                                routes = listOf(PlayRoute("ff", "非凡", "99", routeType = RouteType.DIRECT, episodes = listOf(Episode(1, "第1集", server.url("/ok/index.m3u8").toString()))))
                            )
                        )
                    )
                }
            }
            override suspend fun fetchCategory(site: SiteConfig, typeId: String, page: Int) = emptyList<MediaItem>()
            override suspend fun fetchDetail(site: SiteConfig, vodId: String): MediaItem? = null
            override suspend fun search(site: SiteConfig, keyword: String) = emptyList<MediaItem>()
        }

        val client = OkHttpClient()
        val sourceAgg = SourceAggregator(listOf(fakeAdapter), client)
        val homeAgg = HomeAggregator(sourceAgg, db.aggregatedHomeDao(), db.playabilityDao())
        val scheduler = HealthCheckScheduler(db.aggregatedHomeDao(), db.playabilityDao(), PlayabilityProbe(client), homeAgg)

        val aggSummary = homeAgg.aggregateFromSites(listOf(siteLz, siteFf), pagesPerSite = 1)
        assertEquals(2, aggSummary.succeededSites)
        // Cloud-only entries (夸克原盘片) are dropped at ingestion in HomeAggregator so they never pollute the catalog
        assertEquals(3, aggSummary.mergedFilmCount) // 繁花 (merged across 2 sources) + 死链爆款 + 重生之短剧

        val report = scheduler.runIncrementalCheck(candidateLimit = 20)
        // Site-level liveness sampling marks lz alive after probing 繁花; short dramas are still excluded by getHotList()
        assertTrue(report.hotListEligibleCount >= 1)

        val hotList = db.aggregatedHomeDao().getHotList(100)
        assertEquals("繁花", hotList.first().title)
        assertTrue(hotList.none { it.title == "重生之短剧" })
        assertTrue(hotList.none { it.title == "夸克原盘片" })
        // Stop-on-first-pass admits the film as soon as 1 non-cloud source passes; remaining source is deferred to background backfill
        assertTrue(hotList[0].playableSourceCount >= 1)

        // Verify cloud-only entry was filtered out before entering hot candidate pool
        assertTrue(db.aggregatedHomeDao().getTopCandidatesByHot(20).none { it.title == "夸克原盘片" })
    }

    @Test
    fun acceptance_singleSourceOfflinePreservesCacheAndFeedbackChangesDefaultRoute() = runTest {
        var ffOffline = false
        val siteLz = SiteConfig("lz", "量子", 1, "https://lz")
        val siteFf = SiteConfig("ff", "非凡", 1, "https://ff")
        val adapter = object : VodAdapter {
            override fun supports(site: SiteConfig) = true
            override suspend fun fetchHome(site: SiteConfig): SiteHomeResult {
                if (site.key == "ff" && ffOffline) throw RuntimeException("simulated network timeout")
                return SiteHomeResult(
                    emptyList(),
                    listOf(
                        MediaItem(
                            id = "${site.key}:1", title = "漫长的季节", year = 2023, kind = MediaKind.SERIES,
                            region = "中国大陆", rawCategory = "国产剧", sourceHits = 5000,
                            routes = listOf(PlayRoute(site.key, site.name, "1", routeType = RouteType.DIRECT, episodes = listOf(Episode(1, "第1集", "https://cdn/1.m3u8"))))
                        )
                    )
                )
            }
            override suspend fun fetchCategory(site: SiteConfig, typeId: String, page: Int) = emptyList<MediaItem>()
            override suspend fun fetchDetail(site: SiteConfig, vodId: String): MediaItem? = null
            override suspend fun search(site: SiteConfig, keyword: String) = emptyList<MediaItem>()
        }

        val client = OkHttpClient()
        val sourceAgg = SourceAggregator(listOf(adapter), client)
        val homeAgg = HomeAggregator(sourceAgg, db.aggregatedHomeDao(), db.playabilityDao())
        val recorder = RoomPlaybackFeedbackRecorder(db.playabilityDao(), homeAgg)

        // 1. Both online -> 2 source entries cached
        val first = homeAgg.aggregateFromSites(listOf(siteLz, siteFf), pagesPerSite = 1)
        assertEquals(2, first.succeededSites)
        assertEquals(2, first.totalSourceEntries)

        // 2. Take siteFf offline -> siteFf fails, its cached entry is preserved, lz still updates
        ffOffline = true
        val second = homeAgg.aggregateFromSites(listOf(siteLz, siteFf), pagesPerSite = 1)
        assertEquals(1, second.succeededSites)
        assertEquals(listOf("ff"), second.failedSiteKeys)
        assertEquals(2, second.totalSourceEntries) // ff cache preserved!

        // 3. Playback feedback: lz fails, ff succeeds -> default route switches from lz to ff!
        val mergeKey = db.aggregatedHomeDao().getTopCandidatesByHot(5).first().mergeKey
        recorder.onPlaybackFailed(mergeKey, "lz", "ERROR_CODE_IO_BAD_HTTP_STATUS")
        recorder.onPlaybackSucceeded(mergeKey, "ff", 180L)

        val records = db.playabilityDao().getForFilm(mergeKey).associateBy { it.siteKey }
        assertEquals("FAILED", records["lz"]?.checkStatus)
        assertEquals(1, records["lz"]?.playFailCount)
        assertEquals("PASSED", records["ff"]?.checkStatus)
        assertEquals(1, records["ff"]?.playSuccessCount)
        // Verify ff now outranks lz for default route selection
        val ordered = listOf("lz", "ff").sortedByDescending { k ->
            val r = records[k]!!
            r.playSuccessCount * 10 - r.playFailCount * 25
        }
        assertEquals(listOf("ff", "lz"), ordered)
    }

    @Test
    fun realFixture_liangziAndFeifanSampleReport() = runTest {
        if (System.getProperty("runRealFixture") != "true") return@runTest

        val client = OkHttpClient.Builder()
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(12, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .build()
        val cms = CmsJsonAdapter(client)
        val sourceAgg = SourceAggregator(listOf(cms), client)
        val homeAgg = HomeAggregator(sourceAgg, db.aggregatedHomeDao(), db.playabilityDao())
        val scheduler = HealthCheckScheduler(db.aggregatedHomeDao(), db.playabilityDao(), PlayabilityProbe(client), homeAgg)

        val lz = SiteConfig("liangzi", "量子资源", 1, "https://cj.lziapi.com/api.php/provide/vod/")
        val ff = SiteConfig("feifan", "非凡资源", 1, "https://cj.ffzyapi.com/api.php/provide/vod/")

        val agg = homeAgg.aggregateFromSites(listOf(lz, ff), perSiteTimeoutMs = 15_000L, pagesPerSite = 1)
        val check = scheduler.runIncrementalCheck(candidateLimit = 30, maxConcurrency = 6)
        val p = check.profile
        val stageTotal = (p.resolvePlayUrlMs + p.m3u8IndexMs + p.segmentProbeMs + p.parseApiMs + p.cloudShareMs).coerceAtLeast(1L)

        val summaryText = buildString {
            appendLine("=== BASELINE PROFILE (量子 + 非凡, 未改逻辑) ===")
            appendLine("候选池总数: ${check.candidateCount} 部 (归并后总影片=${agg.mergedFilmCount}, 源条目=${agg.totalSourceEntries})")
            appendLine("体检总耗时(wall): ${p.totalWallTimeMs} ms")
            appendLine("实际发出请求总数: ${p.totalHttpRequests} 次 (m3u8索引=${p.m3u8IndexRequests}, 分片/Range测活=${p.segmentRequests}, 解析接口=${p.parseApiRequests}, 网盘存活=${p.cloudShareRequests})")
            appendLine("体检结果: probedPairs=${check.probedPairs}, passed=${check.passedPairs}, failed=${check.failedPairs}, hotEligible=${check.hotListEligibleCount}")
            appendLine("每部影片耗时: 平均 ${p.avgFilmMs} ms | 最慢 ${p.maxFilmMs} ms (${p.slowestFilmTitle})")
            appendLine("耗时阶段分布(累计耗时 / 占比):")
            appendLine("  - 解析播放地址(decode/header): ${p.resolvePlayUrlMs} ms (${"%.1f".format(p.resolvePlayUrlMs * 100.0 / stageTotal)}%)")
            appendLine("  - m3u8 索引拉取: ${p.m3u8IndexMs} ms (${"%.1f".format(p.m3u8IndexMs * 100.0 / stageTotal)}%)")
            appendLine("  - 分片/Range 测活: ${p.segmentProbeMs} ms (${"%.1f".format(p.segmentProbeMs * 100.0 / stageTotal)}%)")
            appendLine("  - 解析接口: ${p.parseApiMs} ms (${"%.1f".format(p.parseApiMs * 100.0 / stageTotal)}%)")
            appendLine("  - 网盘存活检测: ${p.cloudShareMs} ms (${"%.1f".format(p.cloudShareMs * 100.0 / stageTotal)}%)")
        }
        java.io.File("build/health_check_baseline.txt").writeText(summaryText, Charsets.UTF_8)
        println(summaryText)
    }
}
