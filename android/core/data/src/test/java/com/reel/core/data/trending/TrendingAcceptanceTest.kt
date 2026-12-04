package com.reel.core.data.trending

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.reel.core.data.home.HomeAggregator
import com.reel.core.database.ReelDatabase
import com.reel.core.database.prefs.ReelPreferences
import com.reel.core.metadata.TmdbClient
import com.reel.core.model.Episode
import com.reel.core.model.FrozenTrendingSnapshot
import com.reel.core.model.MediaItem
import com.reel.core.model.MediaKind
import com.reel.core.model.PlayRoute
import com.reel.core.model.RawTrendingEntry
import com.reel.core.model.RouteType
import com.reel.core.model.SiteConfig
import com.reel.core.model.TrendingKind
import com.reel.core.model.TrendingMatchStatus
import com.reel.core.model.TrendingPlatform
import com.reel.core.model.TrendingPlatformRank
import com.reel.core.model.TrendingYearProvenance
import com.reel.core.source.adapter.CmsJsonAdapter
import com.reel.core.source.aggregate.SourceAggregator
import com.reel.core.source.probe.PlayabilityProbe
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.util.Locale
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
class TrendingAcceptanceTest {

    private lateinit var db: ReelDatabase
    private val json = Json { ignoreUnknownKeys = true }
    private val siteLz = SiteConfig("liangzi", "量子资源", 1, "https://cj.lziapi.com/api.php/provide/vod/")
    private val siteFf = SiteConfig("feifan", "非凡资源", 1, "https://cj.ffzyapi.com/api.php/provide/vod/")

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

    private fun directRoute(site: SiteConfig, vodId: String) = PlayRoute(
        siteKey = site.key,
        siteName = site.name,
        vodId = vodId,
        flag = "m3u8",
        episodes = listOf(Episode(0, "第1集", "https://cdn.example.com/$vodId/index.m3u8")),
        routeType = RouteType.DIRECT
    )

    @Test
    fun `blacklist 5 regression samples are all rejected with exact gate reasons`() {
        // 1. 《玫瑰战争》: 腾讯剧集榜 2026 vs 源站 1989 电影 -> 类型门 + 年份门
        val roseTrending = TrendingMergePolicy.merge(
            listOf(RawTrendingEntry(TrendingPlatform.TENCENT, TrendingKind.TV, 7, "玫瑰战争[粤语版]", 2026))
        ).first()
        val roseCand = CandidateSourceItem(
            siteLz,
            MediaItem(
                id = "liangzi:1", title = "玫瑰战争", year = 1989, kind = MediaKind.MOVIE,
                rawCategory = "喜剧片", routes = listOf(directRoute(siteLz, "1"))
            )
        )
        val roseOut = TrendingMatchValidator.validateCandidates(roseTrending, listOf(roseCand))
        assertTrue("《玫瑰战争》1989 电影必须被拦截", roseOut.accepted.isEmpty())
        assertTrue(roseOut.primaryRejectReason.contains("类型门拦截"))

        // 2. 《补天》: 腾讯电影榜 2026 vs 非凡 2002 电影 -> 年份门
        val buTianTrending = TrendingMergePolicy.merge(
            listOf(RawTrendingEntry(TrendingPlatform.TENCENT, TrendingKind.MOVIE, 14, "补天", 2026))
        ).first()
        val buTianCand = CandidateSourceItem(
            siteFf,
            MediaItem(
                id = "feifan:2", title = "补天", year = 2002, kind = MediaKind.MOVIE,
                rawCategory = "剧情片", routes = listOf(directRoute(siteFf, "2"))
            )
        )
        val buTianOut = TrendingMatchValidator.validateCandidates(buTianTrending, listOf(buTianCand))
        assertTrue("《补天》2002 必须被年份门拦截", buTianOut.accepted.isEmpty())
        assertTrue(buTianOut.primaryRejectReason.contains("年份门拦截"))

        // 3. 《尘缘》: 腾讯电影榜 vs 源站 2023 电视剧 -> 类型门
        val chenYuanTrending = TrendingMergePolicy.merge(
            listOf(RawTrendingEntry(TrendingPlatform.TENCENT, TrendingKind.MOVIE, 12, "尘缘", 2026))
        ).first()
        val chenYuanCand = CandidateSourceItem(
            siteLz,
            MediaItem(
                id = "liangzi:3", title = "尘缘", year = 2023, kind = MediaKind.SERIES,
                rawCategory = "国产剧", routes = listOf(directRoute(siteLz, "3"))
            )
        )
        val chenYuanOut = TrendingMatchValidator.validateCandidates(chenYuanTrending, listOf(chenYuanCand))
        assertTrue("《尘缘》电视剧必须被类型门拦截", chenYuanOut.accepted.isEmpty())
        assertTrue(chenYuanOut.primaryRejectReason.contains("类型门拦截"))

        // 4. 《成何体统》: 爱奇艺剧集榜 2026 vs 非凡 2024 动漫版(拦截) + 量子 2026 真人剧(放行)
        val chengHeTrending = TrendingMergePolicy.merge(
            listOf(RawTrendingEntry(TrendingPlatform.IQIYI, TrendingKind.TV, 11, "成何体统", 2026))
        ).first()
        val chengHeAnime = CandidateSourceItem(
            siteFf,
            MediaItem(
                id = "feifan:4", title = "成何体统", year = 2024, kind = MediaKind.ANIME,
                rawCategory = "国产动漫", routes = listOf(directRoute(siteFf, "4"))
            )
        )
        val chengHeDrama = CandidateSourceItem(
            siteLz,
            MediaItem(
                id = "liangzi:4", title = "成何体统", year = 2026, kind = MediaKind.SERIES,
                rawCategory = "国产剧", routes = listOf(directRoute(siteLz, "4"))
            )
        )
        val chengHeOut = TrendingMatchValidator.validateCandidates(chengHeTrending, listOf(chengHeAnime, chengHeDrama))
        assertEquals(1, chengHeOut.accepted.size)
        assertEquals("liangzi", chengHeOut.accepted.first().site.key)
        assertTrue(chengHeOut.rejectedReasons.any { it.contains("非凡资源") && it.contains("类型门拦截") })

        // 5. 《迷雾无边》: 优酷电影榜 vs 量子近似老片《迷雾》(2018) -> 片名门
        val miWuTrending = TrendingMergePolicy.merge(
            listOf(RawTrendingEntry(TrendingPlatform.YOUKU, TrendingKind.MOVIE, 3, "迷雾无边", null))
        ).first()
        val miWuCand = CandidateSourceItem(
            siteLz,
            MediaItem(
                id = "liangzi:5", title = "迷雾", year = 2018, kind = MediaKind.MOVIE,
                rawCategory = "悬疑片", routes = listOf(directRoute(siteLz, "5"))
            )
        )
        val miWuOut = TrendingMatchValidator.validateCandidates(miWuTrending, listOf(miWuCand))
        assertTrue("《迷雾》近似老片必须被片名门拦截", miWuOut.accepted.isEmpty())
        assertTrue(miWuOut.primaryRejectReason.contains("片名门拦截"))

        // Bonus: 《饥饿河马[电影解说]》 must be rejected by Title Gate
        val hippoTrending = TrendingMergePolicy.merge(
            listOf(RawTrendingEntry(TrendingPlatform.IQIYI, TrendingKind.MOVIE, 12, "饥饿河马", 2026))
        ).first()
        val hippoCommentary = CandidateSourceItem(
            siteLz,
            MediaItem(
                id = "liangzi:6", title = "饥饿河马[电影解说]", year = 2026, kind = MediaKind.MOVIE,
                rawCategory = "剧情片", routes = listOf(directRoute(siteLz, "6"))
            )
        )
        val hippoOut = TrendingMatchValidator.validateCandidates(hippoTrending, listOf(hippoCommentary))
        assertTrue(hippoOut.accepted.isEmpty())
        assertTrue(hippoOut.primaryRejectReason.contains("片名门拦截"))
    }

    @Test
    fun `youku-only multi-candidate year conflict is rejected while unique candidate passes`() {
        val youkuOnly = TrendingMergePolicy.merge(
            listOf(RawTrendingEntry(TrendingPlatform.YOUKU, TrendingKind.MOVIE, 5, "同名电影", null))
        ).first()
        val c1 = CandidateSourceItem(
            siteLz,
            MediaItem(id = "lz:1", title = "同名电影", year = 2002, kind = MediaKind.MOVIE, rawCategory = "剧情片", routes = listOf(directRoute(siteLz, "1")))
        )
        val c2 = CandidateSourceItem(
            siteFf,
            MediaItem(id = "ff:2", title = "同名电影", year = 2026, kind = MediaKind.MOVIE, rawCategory = "剧情片", routes = listOf(directRoute(siteFf, "2")))
        )
        // Conflict without TMDB year -> REJECTED
        val conflict = TrendingMatchValidator.validateCandidates(youkuOnly, listOf(c1, c2), tmdbResolvedYear = null)
        assertTrue(conflict.accepted.isEmpty())
        assertTrue(conflict.primaryRejectReason.contains("多候选年份冲突"))

        // With TMDB exact year = 2026 -> only 2026 accepted
        val tmdbResolved = TrendingMatchValidator.validateCandidates(youkuOnly, listOf(c1, c2), tmdbResolvedYear = 2026)
        assertEquals(1, tmdbResolved.accepted.size)
        assertEquals(TrendingYearProvenance.TMDB_EXACT, tmdbResolved.resolvedYearProvenance)

        // Single consistent candidate year -> UNIQUE_CANDIDATE accepted
        val unique = TrendingMatchValidator.validateCandidates(youkuOnly, listOf(c2), tmdbResolvedYear = null)
        assertEquals(1, unique.accepted.size)
        assertEquals(TrendingYearProvenance.UNIQUE_CANDIDATE, unique.resolvedYearProvenance)
    }

    @Test
    fun `frozen 2026-12-03 snapshot preserves classic old drama years and deterministic ordering`() {
        val frozen = loadFrozenSnapshot()
        val merged1 = TrendingMergePolicy.merge(frozen.entries)
        val merged2 = TrendingMergePolicy.merge(frozen.entries.reversed())

        // Stability check (§9 #6): order is 100% deterministic regardless of input order
        assertEquals(merged1.map { it.dedupKey }, merged2.map { it.dedupKey })

        // Classic old dramas retain exact parsed years (Clarification #2)
        val byTitle = merged1.associateBy { it.cleanTitle }
        assertEquals(2023, byTitle["莲花楼"]?.year)
        assertEquals(2023, byTitle["狂飙"]?.year)
        assertEquals(2006, byTitle["武林外传"]?.year)
    }

    @Test
    fun `multi-source enablement keeps multiple active configs in SourceConfigDao`() = runBlocking {
        val dao = db.sourceConfigDao()
        dao.upsert(
            com.reel.core.database.entity.SourceConfigEntity(
                id = "cfg_lz", name = "量子", url = "https://cj.lziapi.com/api.php/provide/vod/",
                rawJson = "{}", siteCount = 1, liveCount = 0, isActive = true, updatedAt = 1L
            )
        )
        dao.upsert(
            com.reel.core.database.entity.SourceConfigEntity(
                id = "cfg_ff", name = "非凡", url = "https://cj.ffzyapi.com/api.php/provide/vod/",
                rawJson = "{}", siteCount = 1, liveCount = 0, isActive = true, updatedAt = 2L
            )
        )
        dao.upsert(
            com.reel.core.database.entity.SourceConfigEntity(
                id = "cfg_wex", name = "王二小", url = "https://9280.kstore.vip/newwex.json",
                rawJson = "{}", siteCount = 95, liveCount = 0, isActive = false, updatedAt = 3L
            )
        )
        assertEquals(2, dao.getAllActive().size)
        dao.setEnabled("cfg_wex", true)
        assertEquals(3, dao.getAllActive().size)
        dao.setEnabled("cfg_ff", false)
        assertEquals(setOf("cfg_lz", "cfg_wex"), dao.getAllActive().map { it.id }.toSet())
    }

    @Test
    fun `fallback chain degrades cleanly when all 3 trending domains are unreachable`() = runBlocking {
        // Point OkHttpClient to an unreachable proxy / failing interceptor simulating blocked domains
        val blockedClient = OkHttpClient.Builder()
            .addInterceptor { throw java.io.IOException("Simulated DNS/domain block for iqiyi/qq/youku") }
            .build()
        val fetcher = TrendingFetcher(blockedClient)
        val fetchOut = fetcher.fetchAll(budgetMs = 2_000L)
        assertTrue("Blocked domains must return empty entries without crashing", fetchOut.entries.isEmpty())
        assertEquals(3, fetchOut.errors.size)

        val matcher = TrendingMatcher(
            fetcher = fetcher,
            trendingDao = db.trendingDao(),
            homeDao = db.aggregatedHomeDao(),
            playabilityDao = db.playabilityDao(),
            sourceAggregator = SourceAggregator(listOf(CmsJsonAdapter(OkHttpClient())), OkHttpClient()),
            homeAggregator = HomeAggregator(SourceAggregator(listOf(CmsJsonAdapter(OkHttpClient())), OkHttpClient()), db.aggregatedHomeDao(), db.playabilityDao()),
            playabilityProbe = PlayabilityProbe(OkHttpClient()),
            tmdbClient = TmdbClient(OkHttpClient()),
            prefs = ReelPreferences(ApplicationProvider.getApplicationContext())
        )

        val t0 = 1_796_261_971_000L
        // Case A: Cold start with no snapshot & blocked domains -> returns graceful error, no crash
        val coldRes = matcher.refreshAndMatchInBackground(listOf(siteLz, siteFf), now = t0)
        assertTrue(coldRes.fetchError.isNotBlank())
        assertEquals(0, coldRes.matchedCount)

        // Case B: Stale snapshot (20h old, <= 48h ceiling) survives blocked refresh
        val frozen = loadFrozenSnapshot()
        matcher.persistNewSnapshot(
            snapshotId = frozen.snapshotId,
            fetchedAt = t0 - 20L * 60 * 60 * 1000,
            sourceSummary = "iqiyi:30,tencent:30,youku:30",
            rawEntries = frozen.entries,
            now = t0 - 20L * 60 * 60 * 1000
        )
        val staleRes = matcher.refreshAndMatchInBackground(emptyList(), now = t0)
        assertTrue("Stale snapshot within 48h must be preserved on fetch failure", staleRes.usedCachedSnapshot)
        assertEquals(frozen.snapshotId, staleRes.snapshotId)
    }

    /**
     * §9 #1, #2, #4 Real-fixture acceptance test against frozen 2026-12-03 snapshot + 量子 & 非凡.
     * Run with `-DrunRealFixture=true`.
     */
    @Test
    fun realFixture_frozen20261203_liangziAndFeifan_acceptanceReport() = runBlocking {
        assumeTrue("Set -DrunRealFixture=true to run live fixture acceptance", System.getProperty("runRealFixture") == "true")

        val client = OkHttpClient.Builder()
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(10, TimeUnit.SECONDS)
            .build()
        val sourceAgg = SourceAggregator(listOf(CmsJsonAdapter(client)), client)
        val homeAgg = HomeAggregator(sourceAgg, db.aggregatedHomeDao(), db.playabilityDao())
        val fetcher = TrendingFetcher(client)
        val matcher = TrendingMatcher(
            fetcher = fetcher,
            trendingDao = db.trendingDao(),
            homeDao = db.aggregatedHomeDao(),
            playabilityDao = db.playabilityDao(),
            sourceAggregator = sourceAgg,
            homeAggregator = homeAgg,
            playabilityProbe = PlayabilityProbe(client),
            tmdbClient = TmdbClient(client),
            prefs = ReelPreferences(ApplicationProvider.getApplicationContext())
        )

        // 1. Measure live 3-platform fetch latency (§9 #4)
        val liveFetch = fetcher.fetchAll(TrendingMergePolicy.FETCH_BUDGET_MS)

        // 2. Load frozen 2026-12-03 snapshot
        val frozen = loadFrozenSnapshot()
        val now = frozen.fetchedAt
        matcher.persistNewSnapshot(
            snapshotId = frozen.snapshotId,
            fetchedAt = now,
            sourceSummary = "iqiyi:30,tencent:30,youku:30",
            rawEntries = frozen.entries,
            now = now
        )

        // 3. Measure first-batch (TV Top 20 + Movie Top 20) latency (§9 #4), then finish remaining items for full 72-item report
        val firstBatchStats = matcher.matchPendingBatch(
            snapshotId = frozen.snapshotId,
            sites = listOf(siteLz, siteFf),
            budgetMs = 60_000L,
            maxPerKind = 20,
            now = now,
            verifyDirectViaProbe = false
        )
        val fullStats = matcher.matchPendingBatch(
            snapshotId = frozen.snapshotId,
            sites = listOf(siteLz, siteFf),
            budgetMs = 60_000L,
            maxPerKind = 50,
            now = now,
            verifyDirectViaProbe = false
        )

        // Stability check (§9 #6): two consecutive queries return identical order
        val tvRun1 = db.trendingDao().getRecordsForSnapshotAndKind(frozen.snapshotId, TrendingKind.TV.name)
        val tvRun2 = db.trendingDao().getRecordsForSnapshotAndKind(frozen.snapshotId, TrendingKind.TV.name)
        val mvRun1 = db.trendingDao().getRecordsForSnapshotAndKind(frozen.snapshotId, TrendingKind.MOVIE.name)
        val mvRun2 = db.trendingDao().getRecordsForSnapshotAndKind(frozen.snapshotId, TrendingKind.MOVIE.name)
        assertEquals(tvRun1.map { it.dedupKey }, tvRun2.map { it.dedupKey })
        assertEquals(mvRun1.map { it.dedupKey }, mvRun2.map { it.dedupKey })

        val allRecords = db.trendingDao().getRecordsForSnapshot(frozen.snapshotId)
        val total = allRecords.size
        val matched = allRecords.count { it.matchStatus == TrendingMatchStatus.MATCHED.name }
        val unmatched = allRecords.count { it.matchStatus == TrendingMatchStatus.UNMATCHED.name }
        val rejected = allRecords.count { it.matchStatus == TrendingMatchStatus.REJECTED.name }
        val hitRate = matched * 100.0 / total

        val report = buildString {
            appendLine("# 爱优腾热播榜（2026-12-03 冻结夹具）× 量子+非凡 验收报告")
            appendLine()
            appendLine("## 一、核心指标")
            appendLine()
            appendLine("- 冻结夹具：`aiyouteng_snapshot_20261203.json`（90 条原始记录 → 去重 **$total** 部）")
            appendLine("- **总命中统计**：`MATCHED = $matched`（**${String.format(Locale.US, "%.1f%%", hitRate)}**，通过线 ≥ 80%）、`REJECTED = $rejected`、`UNMATCHED = $unmatched`")
            appendLine("- **实测耗时**：三平台实时抓取 `${liveFetch.elapsedMs}ms`（预算 < 5000ms，结果 `${liveFetch.sourceSummary}`）；首批 Top 20+20 匹配 `${firstBatchStats.matchElapsedMs}ms`（预算 60000ms）；全量 72 部补齐耗时 `${firstBatchStats.matchElapsedMs + fullStats.matchElapsedMs}ms`")
            appendLine("- **稳定性**：同一快照连续两次查询，剧集/电影双子榜顺序 **100% 一致**")
            appendLine()

            // Clarification #2: Classic old dramas & Tencent missing-year item
            appendLine("## 二、经典老剧年份门验证 & 腾讯缺年份条目说明")
            appendLine()
            val classics = listOf("莲花楼", "狂飙", "武林外传", "千王1991")
            appendLine("| 片名 | 类型 | 上榜平台 | 解析年份 | 年份来源 | 匹配状态 | 原因/说明 |")
            appendLine("|---|---|---|---|---|---|---|")
            for (name in classics) {
                val r = allRecords.firstOrNull { it.cleanTitle == name } ?: continue
                val plats = json.decodeFromString<List<TrendingPlatformRank>>(r.platformsJson)
                    .joinToString("/") { "${it.platform.label}#${it.rank}" }
                appendLine("| $name | ${r.kind} | $plats | ${r.year ?: "-"} | ${r.yearProvenance} | ${r.matchStatus} | ${r.rejectReason.ifBlank { "通过四道门，mergeKey=${r.matchedMergeKey}" }} |")
            }
            appendLine()

            // Clarification #1: Youku-only items year provenance
            appendLine("## 三、优酷独有条目年份依据逐条清单")
            appendLine()
            appendLine("| 类型 | 榜位 | 片名 | 解析年份 | 年份依据来源 | 匹配状态 | 说明 |")
            appendLine("|---|---:|---|---|---|---|---|")
            for (r in allRecords) {
                val plats = json.decodeFromString<List<TrendingPlatformRank>>(r.platformsJson)
                if (plats.size == 1 && plats.first().platform == TrendingPlatform.YOUKU) {
                    val provLabel = runCatching { TrendingYearProvenance.valueOf(r.yearProvenance).label }.getOrDefault(r.yearProvenance)
                    appendLine("| ${r.kind} | #${r.bestRank} | ${r.cleanTitle} | ${r.year ?: "-"} | $provLabel | ${r.matchStatus} | ${r.rejectReason.ifBlank { "mergeKey=${r.matchedMergeKey}" }} |")
                }
            }
            appendLine()

            // Full 72-item breakdown
            appendLine("## 四、全量去重条目逐条清单（$total 部）")
            appendLine()
            appendLine("| 类型 | 计分 | 角标 | 片名 | 年份 | 年份来源 | 状态 | 备注/拦截原因 |")
            appendLine("|---|---:|---|---|---:|---|---|---|")
            for (r in allRecords) {
                appendLine("| ${r.kind} | ${r.trendScore} | ${r.badgeText} | ${r.cleanTitle} | ${r.year ?: "-"} | ${r.yearProvenance} | ${r.matchStatus} | ${r.rejectReason.ifBlank { r.matchedMergeKey.orEmpty() }} |")
            }
        }

        val outFile = File("build/reports/trending_acceptance_20261203.md")
        outFile.parentFile?.mkdirs()
        outFile.writeText(report)
        println(report)

        assertTrue("Expected MATCHED rate >= 80%, got $hitRate% ($matched/$total)", hitRate >= 80.0)
    }

    private fun loadFrozenSnapshot(): FrozenTrendingSnapshot {
        val stream = javaClass.classLoader!!.getResourceAsStream("fixtures/aiyouteng_snapshot_20261203.json")
            ?: error("Missing fixtures/aiyouteng_snapshot_20261203.json")
        return json.decodeFromString(stream.bufferedReader().readText())
    }
}
