package com.reel.core.data.home

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.reel.core.database.ReelDatabase
import com.reel.core.database.entity.AggregatedFilmEntity
import com.reel.core.database.entity.PlayabilityRecordEntity
import com.reel.core.model.ContentKind
import com.reel.core.model.ExternalRatings
import com.reel.core.model.MediaItem
import com.reel.core.model.MediaKind
import com.reel.core.model.PlayabilityStatus
import com.reel.core.model.SiteConfig
import com.reel.core.source.adapter.CmsJsonAdapter
import com.reel.core.source.aggregate.SourceAggregator
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.encodeToString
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
class HotRankingPolicyTest {

    private val dayMs = 24L * 60 * 60 * 1000
    private lateinit var db: ReelDatabase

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
    fun `cold start legacy entries are neutral (no boost or penalty)`() {
        val now = 1_700_000_000_000L
        val b = HotRankingPolicy.computeRankScore(
            baseHotScore = 0.60,
            playConfidence = 1.0,
            playableSourceCount = 1,
            hotListEligible = true,
            firstSeenAt = 0L,
            remarksChangedAt = 0L,
            tmdbId = null,
            tmdbRating = null,
            now = now
        )
        assertEquals(0.0, b.s3UpdateBoost, 1e-9)
        assertEquals(0.0, b.s4FreshBoost, 1e-9)
        assertEquals(1.0, b.timelinessFactor, 1e-9)
        assertEquals(0.0, b.tmdbBonus, 1e-9)
        assertEquals(0.60, b.finalScore, 1e-9)
    }

    @Test
    fun `s3 and s4 decay smoothly and respect individual and combined caps`() {
        val now = 1_700_000_000_000L
        val freshAndUpdated = HotRankingPolicy.computeRankScore(
            baseHotScore = 1.0,
            playConfidence = 1.0,
            playableSourceCount = 1,
            hotListEligible = true,
            firstSeenAt = now,
            remarksChangedAt = now,
            tmdbId = 123,
            tmdbRating = 10.0,
            now = now
        )
        assertEquals(HotRankingPolicy.S3_MAX_BOOST, freshAndUpdated.s3UpdateBoost, 1e-9)
        assertEquals(HotRankingPolicy.S4_MAX_BOOST, freshAndUpdated.s4FreshBoost, 1e-9)
        // Combined S3 (0.25) + S4 (0.18) = 0.43 must be capped at 0.40 -> timelinessFactor = 1.40
        assertEquals(1.40, freshAndUpdated.timelinessFactor, 1e-9)
        assertEquals(HotRankingPolicy.TMDB_MAX_BONUS, freshAndUpdated.tmdbBonus, 1e-9)
        assertEquals(1.46, freshAndUpdated.finalScore, 1e-9)

        // Smooth decay check over 1d, 3d, 7d, 15d
        val d1 = HotRankingPolicy.computeRankScore(1.0, 1.0, 1, true, now - dayMs, now - dayMs, null, null, now)
        val d3 = HotRankingPolicy.computeRankScore(1.0, 1.0, 1, true, now - 3 * dayMs, now - 3 * dayMs, null, null, now)
        val d7 = HotRankingPolicy.computeRankScore(1.0, 1.0, 1, true, now - 7 * dayMs, now - 7 * dayMs, null, null, now)
        val d15 = HotRankingPolicy.computeRankScore(1.0, 1.0, 1, true, now - 15 * dayMs, now - 15 * dayMs, null, null, now)

        assertTrue(freshAndUpdated.timelinessFactor > d1.timelinessFactor)
        assertTrue(d1.timelinessFactor > d3.timelinessFactor)
        assertTrue(d3.timelinessFactor > d7.timelinessFactor)
        assertTrue(d7.timelinessFactor > d15.timelinessFactor)
        // After 14d, S4 must be exactly 0.0
        assertEquals(0.0, d15.s4FreshBoost, 1e-9)
    }

    @Test
    fun `remarks normalization ignores whitespace jitter and triggers only on real changes`() {
        val now = 1_700_000_000_000L
        val prevChanged = now - 5 * dayMs

        // Whitespace / full-width space jitter must NOT update remarksChangedAt
        assertEquals(
            prevChanged,
            HotRankingPolicy.resolveRemarksChangedAt(
                existingRemarks = "更新至 12 集",
                existingRemarksChangedAt = prevChanged,
                newRemarks = "  更新至\u300012\t集  ",
                now = now
            )
        )

        // Genuine episode advance MUST update remarksChangedAt
        assertEquals(
            now,
            HotRankingPolicy.resolveRemarksChangedAt(
                existingRemarks = "更新至 12 集",
                existingRemarksChangedAt = prevChanged,
                newRemarks = "更新至 13 集",
                now = now
            )
        )

        // Cold-start (existing == null) must NOT trigger S3
        assertEquals(
            0L,
            HotRankingPolicy.resolveRemarksChangedAt(
                existingRemarks = null,
                existingRemarksChangedAt = 0L,
                newRemarks = "更新至 13 集",
                now = now
            )
        )
    }

    @Test
    fun `cold single-source fresh item cannot surpass multi-source legacy item`() {
        val now = 1_700_000_000_000L
        val coldSingleSourceFresh = HotRankingPolicy.computeRankScore(
            baseHotScore = 0.35,
            playConfidence = 1.0,
            playableSourceCount = 1,
            hotListEligible = true,
            firstSeenAt = now,
            remarksChangedAt = now,
            tmdbId = null,
            tmdbRating = null,
            now = now
        )
        // 2-source legacy item: base = 0.35 * 1.45 = 0.5075, playable=2 -> conf = 1.15
        val twoSourceLegacy = HotRankingPolicy.computeRankScore(
            baseHotScore = 0.35 * 1.45,
            playConfidence = 1.15,
            playableSourceCount = 2,
            hotListEligible = true,
            firstSeenAt = 0L,
            remarksChangedAt = 0L,
            tmdbId = null,
            tmdbRating = null,
            now = now
        )
        assertTrue(
            "Cold single-source fresh (${coldSingleSourceFresh.finalScore}) must stay below 2-source legacy (${twoSourceLegacy.finalScore})",
            coldSingleSourceFresh.finalScore < twoSourceLegacy.finalScore
        )
    }

    @Test
    fun `high-confidence TMDB writeback syncs poster and scoreBreakdown to Home`() = runBlocking {
        val client = OkHttpClient()
        val aggregator = HomeAggregator(
            sourceAggregator = SourceAggregator(listOf(CmsJsonAdapter(client)), client),
            homeDao = db.aggregatedHomeDao(),
            playabilityDao = db.playabilityDao()
        )
        val now = 1_700_000_000_000L
        val mergeKey = "film:庆余年|2019|s1"
        db.aggregatedHomeDao().upsertFilms(
            listOf(
                AggregatedFilmEntity(
                    mergeKey = mergeKey,
                    title = "庆余年",
                    year = 2019,
                    season = 1,
                    kind = "SERIES",
                    isShortDrama = false,
                    unifiedCategory = "国产剧",
                    region = "中国大陆",
                    posterUrl = "https://source.example/old.jpg",
                    posterReferer = null,
                    backdropUrl = null,
                    tmdbId = null,
                    tmdbRating = null,
                    synopsis = "",
                    latestRemarks = "更新至46集",
                    isCloudOnly = false,
                    playableSourceCount = 2,
                    hotScore = 0.80,
                    playConfidence = 1.15,
                    rankScore = 0.92,
                    updatedAt = now,
                    contentKind = ContentKind.TV.name,
                    contentKindSignal = "ENTRY_CATEGORY",
                    contentKindReason = "国产剧",
                    firstSeenAt = 0L,
                    remarksChangedAt = 0L,
                    scoreBreakdown = ""
                )
            )
        )

        val enriched = MediaItem(
            id = mergeKey,
            tmdbId = 95594,
            title = "庆余年",
            year = 2019,
            kind = MediaKind.SERIES,
            posterUrl = "https://image.tmdb.org/t/p/w500/qyn.jpg",
            backdropUrl = "https://image.tmdb.org/t/p/w1280/qyn_bg.jpg",
            synopsis = "范闲的故事",
            externalRatings = ExternalRatings(tmdb = 8.4)
        )
        aggregator.onTmdbEnriched(mergeKey, enriched, now = now)

        val updated = db.aggregatedHomeDao().getFilm(mergeKey)!!
        assertEquals("https://image.tmdb.org/t/p/w500/qyn.jpg", updated.posterUrl)
        assertEquals(95594, updated.tmdbId)
        assertTrue(updated.rankScore > 0.92)
        assertTrue(updated.scoreBreakdown.contains("tmdb=+0.036"))
    }

    /**
     * Real-fixture Old Top 50 vs New Top 50 comparison report (Appendix §6).
     * Run with `-DrunRealFixture=true` to pull live 量子 + 非凡 catalog, mark all playable,
     * simulate a realistic 2-cycle refresh (legacy catalog vs ongoing/newly-added shows),
     * and write the full comparison report to build/reports/hot_ranking_comparison.md.
     */
    @Test
    fun generate_realFixtureOldVsNewTop50ComparisonReport() = runBlocking {
        assumeTrue("Set -DrunRealFixture=true to run live comparison", System.getProperty("runRealFixture") == "true")

        val client = OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .build()
        val adapter = CmsJsonAdapter(client)
        val sourceAggregator = SourceAggregator(listOf(adapter), client)
        val dao = db.aggregatedHomeDao()
        val playDao = db.playabilityDao()
        val homeAggregator = HomeAggregator(sourceAggregator, dao, playDao)

        val sites = listOf(
            SiteConfig(key = "liangzi", name = "量子资源", type = 1, api = "https://cj.lziapi.com/api.php/provide/vod/"),
            SiteConfig(key = "feifan", name = "非凡资源", type = 1, api = "https://cj.ffzyapi.com/api.php/provide/vod/")
        )

        // Pull real multi-page catalog from 量子 + 非凡 (home + top 4 categories, 2 pages each) so we have >= 80 real eligible films for a full Top 50 comparison
        val t0 = 1_733_100_000_000L // fixed deterministic clock
        val json = kotlinx.serialization.json.Json { ignoreUnknownKeys = true; encodeDefaults = true }
        for (site in sites) {
            val home = adapter.fetchHome(site)
            val collected = linkedMapOf<String, MediaItem>()
            home.items.forEach { collected[it.id] = it }
            home.categories.take(6).forEach { cat ->
                for (page in 1..2) {
                    runCatching { adapter.fetchCategory(site, cat.id, page) }
                        .getOrDefault(emptyList())
                        .forEach { item ->
                            val withCat = if (item.rawCategory.isBlank()) item.copy(rawCategory = cat.name) else item
                            collected.putIfAbsent(withCat.id, withCat)
                        }
                }
            }
            val sourceEntities = mutableListOf<com.reel.core.database.entity.SourceEntryEntity>()
            val routeEntities = mutableListOf<com.reel.core.database.entity.RouteEntryEntity>()
            for (item in collected.values) {
                val vodId = item.id.substringAfter(':', item.id)
                val keyRes = MergeKeyBuilder.build(item.title, item.year, item.kind, site.key, vodId)
                sourceEntities += com.reel.core.database.entity.SourceEntryEntity(
                    mergeKey = keyRes.mergeKey,
                    siteKey = site.key,
                    siteName = site.name,
                    vodId = vodId,
                    rawTitle = item.title,
                    rawPosterUrl = item.posterUrl,
                    posterReferer = item.posterReferer,
                    sourceHits = item.sourceHits,
                    remarks = item.remarks,
                    rawCategory = item.rawCategory,
                    region = item.region,
                    year = keyRes.effectiveYear,
                    updatedAt = t0
                )
                item.routes.forEachIndexed { idx, r ->
                    routeEntities += com.reel.core.database.entity.RouteEntryEntity(
                        mergeKey = keyRes.mergeKey,
                        siteKey = site.key,
                        siteName = r.siteName,
                        vodId = r.vodId,
                        routeIndex = idx,
                        flag = r.flag,
                        routeType = r.routeType.name,
                        cloudProvider = r.cloudProvider,
                        cloudDisplayName = r.cloudDisplayName,
                        sampleUrl = r.episodes.firstOrNull()?.playUrl.orEmpty(),
                        episodesJson = json.encodeToString(r.episodes),
                        shareAlive = r.shareAlive,
                        updatedAt = t0
                    )
                }
            }
            if (sourceEntities.isNotEmpty()) dao.upsertSourceEntries(sourceEntities)
            if (routeEntities.isNotEmpty()) dao.upsertRoutes(routeEntities)
        }

        val mergedFilmCount = homeAggregator.rebuildAggregatedFilmsFromCache(now = t0)
        assertTrue("Expected merged films >= 50, got $mergedFilmCount", mergedFilmCount >= 50)

        // Mark all direct-route sites as playable so we can evaluate pure ranking order across the full eligible pool
        val allEntries = dao.getAllSourceEntries()
        val playRecords = allEntries.map { e ->
            PlayabilityRecordEntity(
                mergeKey = e.mergeKey,
                siteKey = e.siteKey,
                lastCheckedAt = t0,
                checkStatus = PlayabilityStatus.PASSED.name,
                latencyMs = 250,
                playSuccessCount = 0,
                playFailCount = 0,
                lastFailAt = 0L
            )
        }.distinctBy { it.mergeKey to it.siteKey }
        playDao.upsertAll(playRecords)

        // Baseline (Old algorithm: pure hotScore * playConfidence, all films legacy firstSeenAt=0, remarksChangedAt=0)
        val initialFilms = dao.getAllFilmsByHot(500).map { it.copy(firstSeenAt = 0L, remarksChangedAt = 0L) }
        dao.upsertFilms(initialFilms)
        homeAggregator.rebuildAggregatedFilmsFromCache(now = t0)

        val oldList = dao.getHotList(200)
        val oldRankByKey = oldList.withIndex().associate { (idx, f) -> f.mergeKey to (idx + 1) }
        val oldScoreByKey = oldList.associate { it.mergeKey to it.rankScore }

        // Simulate realistic 2nd refresh at t1 = t0 + 1 day:
        // - Ongoing shows (remarks containing 更新/连载/第X集) advance by 1 episode -> genuine S3 remarks change
        // - 20% of catalog (deterministic hash mod 5 == 0, simulating recently added items within 0..5d) carry recent firstSeenAt -> S4
        // - Remaining catalog stays legacy (firstSeenAt = 0L, remarksChangedAt = 0L)
        val t1 = t0 + dayMs
        val ongoingRegex = Regex("(更新|连载|第\\d+集)")
        val simulatedFilms = dao.getAllFilmsByHot(500).map { f ->
            val hash = (f.mergeKey.hashCode() and 0x7fffffff)
            val isOngoing = ongoingRegex.containsMatchIn(f.latestRemarks)
            val isNewlyAdded = (hash % 5 == 0)
            val simFirstSeen = if (isNewlyAdded) t1 - (hash % 6) * dayMs else 0L
            val simRemarksChanged = if (isOngoing) t1 - (hash % 4) * dayMs else 0L
            f.copy(
                firstSeenAt = simFirstSeen,
                remarksChangedAt = simRemarksChanged
            )
        }
        dao.upsertFilms(simulatedFilms)
        homeAggregator.rebuildAggregatedFilmsFromCache(now = t1)

        // Verify consecutive unchanged refresh produces identical ordering (Red Line #3)
        val newList1 = dao.getHotList(200)
        homeAggregator.rebuildAggregatedFilmsFromCache(now = t1)
        val newList2 = dao.getHotList(200)
        assertEquals(
            "Consecutive unchanged refresh must keep exact Hot List order",
            newList1.map { it.mergeKey },
            newList2.map { it.mergeKey }
        )

        val recentCutoff = t1 - 7 * dayMs
        val isRecent7d: (AggregatedFilmEntity) -> Boolean = { f ->
            (f.firstSeenAt > 0L && f.firstSeenAt >= recentCutoff) ||
                (f.remarksChangedAt > 0L && f.remarksChangedAt >= recentCutoff)
        }
        val filmByKeyAfter = newList1.associateBy { it.mergeKey }
        val oldTop20RecentCount = oldList.take(20).count { oldFilm ->
            val after = filmByKeyAfter[oldFilm.mergeKey]
            after != null && isRecent7d(after)
        }
        val newTop20RecentCount = newList1.take(20).count(isRecent7d)

        val entriesByKey = allEntries.groupBy { it.mergeKey }
        val report = buildString {
            appendLine("# 热播榜新旧 Top 50 对照报告（量子 + 非凡实测数据 + 模拟两轮刷新）")
            appendLine()
            appendLine("- 实测源：量子资源 + 非凡资源（总聚合影片数 `$mergedFilmCount`，符合热播榜影视过滤条目 `${newList1.size}`）")
            appendLine("- 稳定排序回归：连续两次无变化刷新顺序 **100% 一致**（`mergeKey` 列表完全相等）")
            appendLine("- **Top 20 时效性计数对比（近 7 天有更新变化或新入库）**：旧算法 Top 20 = **$oldTop20RecentCount** 条，新算法 Top 20 = **$newTop20RecentCount** 条（提升 **+${newTop20RecentCount - oldTop20RecentCount}** 条）")
            appendLine()
            val coldSurgers = newList1.take(20).filter { (oldRankByKey[it.mergeKey] ?: 999) > 50 }
            appendLine("- **防冷门冲榜核查（旧榜 Top 50 之外冲进新榜 Top 20）**：共 **${coldSurgers.size}** 条")
            coldSurgers.forEach { f ->
                val oldR = oldRankByKey[f.mergeKey] ?: -1
                appendLine("  - 《${f.title}》旧名次 #$oldR -> 新名次 #${newList1.indexOf(f) + 1}，明细：`${f.scoreBreakdown}`")
            }
            appendLine()
            appendLine("| 新名次 | 旧名次 | 变化 | 片名 | 类型 | 源数 | 备注 | 旧分 | 新分 | 信号贡献明细 |")
            appendLine("|---:|---:|---:|---|---|---:|---|---:|---:|---|")
            newList1.take(50).forEachIndexed { idx, f ->
                val newRank = idx + 1
                val oldRank = oldRankByKey[f.mergeKey] ?: -1
                val delta = if (oldRank > 0) oldRank - newRank else 0
                val deltaStr = when {
                    delta > 0 -> "+$delta"
                    delta < 0 -> "$delta"
                    else -> "0"
                }
                val siteCount = entriesByKey[f.mergeKey]?.map { it.siteKey }?.distinct()?.size ?: 1
                val oldScore = oldScoreByKey[f.mergeKey] ?: 0.0
                appendLine(
                    String.format(
                        Locale.US,
                        "| %d | %d | %s | %s | %s | %d | %s | %.4f | %.4f | `%s` |",
                        newRank,
                        oldRank,
                        deltaStr,
                        f.title.replace("|", "/"),
                        f.contentKind,
                        siteCount,
                        f.latestRemarks.ifBlank { "-" }.replace("|", "/"),
                        oldScore,
                        f.rankScore,
                        f.scoreBreakdown
                    )
                )
            }
        }

        val outFile = File("build/reports/hot_ranking_comparison.md")
        outFile.parentFile?.mkdirs()
        outFile.writeText(report)
        println(report)

        assertTrue(
            "Expected new Top 20 recent count ($newTop20RecentCount) > old Top 20 recent count ($oldTop20RecentCount)",
            newTop20RecentCount > oldTop20RecentCount
        )
    }
}
