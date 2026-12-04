package com.reel.core.data.trending

import com.reel.core.data.home.ContentClassifier
import com.reel.core.data.home.HomeAggregator
import com.reel.core.data.home.MergeKeyBuilder
import com.reel.core.database.dao.AggregatedHomeDao
import com.reel.core.database.dao.PlayabilityDao
import com.reel.core.database.dao.TrendingDao
import com.reel.core.database.entity.PlayabilityRecordEntity
import com.reel.core.database.entity.RouteEntryEntity
import com.reel.core.database.entity.SourceEntryEntity
import com.reel.core.database.entity.TrendingMatchRecordEntity
import com.reel.core.database.entity.TrendingSnapshotEntity
import com.reel.core.database.prefs.ReelPreferences
import com.reel.core.metadata.MetadataEnricher
import com.reel.core.metadata.TmdbClient
import com.reel.core.model.MediaItem
import com.reel.core.model.MediaKind
import com.reel.core.model.MergedTrendingItem
import com.reel.core.model.PlayabilityStatus
import com.reel.core.model.RawTrendingEntry
import com.reel.core.model.RouteType
import com.reel.core.model.SiteConfig
import com.reel.core.model.TrendingKind
import com.reel.core.model.TrendingMatchStatus
import com.reel.core.model.TrendingPlatformRank
import com.reel.core.model.TrendingYearProvenance
import com.reel.core.source.aggregate.SourceAggregator
import com.reel.core.source.probe.PlayabilityProbe
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import javax.inject.Inject
import javax.inject.Singleton

data class TrendingMatchRunStats(
    val snapshotId: String,
    val fetchElapsedMs: Long,
    val matchElapsedMs: Long,
    val totalMerged: Int,
    val matchedCount: Int,
    val unmatchedCount: Int,
    val rejectedCount: Int,
    val pendingCount: Int,
    val timedOutSites: Int,
    val usedCachedSnapshot: Boolean,
    val fetchError: String = ""
)

/**
 * Background trending list refresher & source matcher (Appendix §4–§6):
 * - Fetches iQIYI / Tencent / Youku snapshots with 8h TTL & 48h stale fallback ceiling.
 * - Incrementally matches PENDING items (TV Top 20 + Movie Top 20) against active Type 1 & Type 3 sites.
 * - Enforces all 4 hard gates (Title / Type / Year / Playability) and writes hits into existing AggregatedFilm tables.
 */
@Singleton
class TrendingMatcher @Inject constructor(
    private val fetcher: TrendingFetcher,
    private val trendingDao: TrendingDao,
    private val homeDao: AggregatedHomeDao,
    private val playabilityDao: PlayabilityDao,
    private val sourceAggregator: SourceAggregator,
    private val homeAggregator: HomeAggregator,
    private val playabilityProbe: PlayabilityProbe,
    private val tmdbClient: TmdbClient,
    private val prefs: ReelPreferences
) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    suspend fun refreshAndMatchInBackground(
        sites: List<SiteConfig>,
        defaultTmdbApiKey: String = "",
        now: Long = System.currentTimeMillis(),
        forceFetch: Boolean = false,
        forceRetryIncomplete: Boolean = false,
        onStatus: (String) -> Unit = {}
    ): TrendingMatchRunStats {
        val active = trendingDao.getActiveSnapshot()
        val activeMatchedCount = if (active != null) {
            trendingDao.getMatchedRecordsForSnapshot(active.snapshotId).size
        } else 0
        val activeHasAnimeRecords = if (active != null) {
            trendingDao.getRecordsForSnapshotAndKind(active.snapshotId, TrendingKind.ANIME.name).isNotEmpty()
        } else false
        val activeHasKidsRecords = if (active != null) {
            trendingDao.getRecordsForSnapshotAndKind(active.snapshotId, TrendingKind.KIDS.name).isNotEmpty()
        } else false
        val isFresh = active != null && activeMatchedCount > 0 && activeHasAnimeRecords && activeHasKidsRecords &&
            (now - active.fetchedAt) in 0L until TrendingMergePolicy.SNAPSHOT_TTL_MS

        var snapshotId: String
        var fetchElapsedMs = 0L
        var usedCached = false
        var fetchError = ""

        if (isFresh && !forceFetch && active != null) {
            snapshotId = active.snapshotId
            usedCached = true
            onStatus("爱优腾缓存有效，检查待匹配条目…")
        } else {
            onStatus("正在抓取爱奇艺/腾讯/优酷热播榜…")
            val fetchOut = fetcher.fetchAll(TrendingMergePolicy.FETCH_BUDGET_MS)
            fetchElapsedMs = fetchOut.elapsedMs
            if (fetchOut.entries.isNotEmpty()) {
                onStatus("爱优腾抓取成功(${fetchOut.sourceSummary})，开始匹配源站…")
                snapshotId = persistNewSnapshot(
                    snapshotId = "snap_$now",
                    fetchedAt = now,
                    sourceSummary = fetchOut.sourceSummary,
                    rawEntries = fetchOut.entries,
                    previousSnapshotId = active?.snapshotId,
                    now = now
                )
            } else {
                fetchError = fetchOut.errors.joinToString(";").ifBlank { "empty_trending_fetch" }
                onStatus("爱优腾抓取失败($fetchError)，已降级本地热播榜")
                if (active != null && (now - active.fetchedAt) <= TrendingMergePolicy.SNAPSHOT_STALE_MAX_MS) {
                    snapshotId = active.snapshotId
                    usedCached = true
                } else {
                    return TrendingMatchRunStats(
                        snapshotId = active?.snapshotId.orEmpty(),
                        fetchElapsedMs = fetchElapsedMs,
                        matchElapsedMs = 0L,
                        totalMerged = 0,
                        matchedCount = 0,
                        unmatchedCount = 0,
                        rejectedCount = 0,
                        pendingCount = 0,
                        timedOutSites = 0,
                        usedCachedSnapshot = false,
                        fetchError = fetchError
                    )
                }
            }
        }

        val stats = matchPendingBatch(
            snapshotId = snapshotId,
            sites = sites,
            defaultTmdbApiKey = defaultTmdbApiKey,
            budgetMs = TrendingMergePolicy.MATCH_BUDGET_MS,
            maxPerKind = TrendingMergePolicy.SUBLIST_DISPLAY_LIMIT,
            now = now,
            fetchElapsedMs = fetchElapsedMs,
            usedCachedSnapshot = usedCached,
            fetchError = fetchError,
            retryFailedAndUnmatched = forceRetryIncomplete || activeMatchedCount < 12,
            onStatus = onStatus
        )
        if (stats.matchedCount == 0) {
            val recs = trendingDao.getRecordsForSnapshot(snapshotId)
            val titleRej = recs.count { it.rejectReason.contains("片名门") }
            val typeRej = recs.count { it.rejectReason.contains("类型门") }
            val yearRej = recs.count { it.rejectReason.contains("年份门") }
            val playRej = recs.count { it.rejectReason.contains("可播门") }
            onStatus(
                "爱优腾降级(0命中)：未收录${stats.unmatchedCount} · 拒配${stats.rejectedCount}(名$titleRej/类$typeRej/年$yearRej/播$playRej) · 超时站${stats.timedOutSites}"
            )
        } else {
            onStatus("")
        }
        return stats
    }

    /**
     * Ingests a pre-fetched / frozen snapshot into Room and activates it, preserving
     * previously MATCHED records where the underlying AggregatedFilm is still playable.
     */
    suspend fun persistNewSnapshot(
        snapshotId: String,
        fetchedAt: Long,
        sourceSummary: String,
        rawEntries: List<RawTrendingEntry>,
        previousSnapshotId: String? = null,
        now: Long = System.currentTimeMillis()
    ): String {
        val merged = TrendingMergePolicy.merge(rawEntries)
        val prevMatchedByDedup = if (previousSnapshotId != null) {
            trendingDao.getMatchedRecordsForSnapshot(previousSnapshotId).associateBy { it.dedupKey }
        } else {
            emptyMap()
        }

        val records = merged.map { item ->
            val prev = prevMatchedByDedup[item.dedupKey]
            val prevFilmPlayable = prev?.matchedMergeKey?.let { key ->
                val film = homeDao.getFilm(key)
                film != null && film.playableSourceCount > 0
            } == true

            TrendingMatchRecordEntity(
                snapshotId = snapshotId,
                dedupKey = item.dedupKey,
                kind = item.kind.name,
                cleanTitle = item.cleanTitle,
                normTitle = item.normTitle,
                year = if (prevFilmPlayable && prev?.year != null) prev.year else item.year,
                yearProvenance = if (prevFilmPlayable && !prev?.yearProvenance.isNullOrBlank()) {
                    prev!!.yearProvenance
                } else {
                    item.yearProvenance.name
                },
                trendScore = item.trendScore,
                platformCount = item.platformCount,
                bestRank = item.bestRank,
                platformsJson = json.encodeToString(item.platforms),
                badgeText = item.badgeText,
                matchStatus = if (prevFilmPlayable) TrendingMatchStatus.MATCHED.name else TrendingMatchStatus.PENDING.name,
                matchedMergeKey = if (prevFilmPlayable) prev?.matchedMergeKey else null,
                rejectReason = "",
                updatedAt = now
            )
        }

        trendingDao.deactivateAllSnapshots()
        trendingDao.upsertSnapshot(
            TrendingSnapshotEntity(
                snapshotId = snapshotId,
                fetchedAt = fetchedAt,
                sourceSummary = sourceSummary,
                isActive = true
            )
        )
        trendingDao.upsertMatchRecords(records)
        trendingDao.pruneOldMatchRecords(snapshotId)
        trendingDao.pruneOldSnapshots(snapshotId)
        return snapshotId
    }

    /**
     * Matches PENDING entries in the active batch (TV Top [maxPerKind] + Movie Top [maxPerKind])
     * against active Type 1 and Type 3 sites within [budgetMs].
     */
    suspend fun matchPendingBatch(
        snapshotId: String,
        sites: List<SiteConfig>,
        defaultTmdbApiKey: String = "",
        budgetMs: Long = TrendingMergePolicy.MATCH_BUDGET_MS,
        maxPerKind: Int = TrendingMergePolicy.SUBLIST_DISPLAY_LIMIT,
        now: Long = System.currentTimeMillis(),
        fetchElapsedMs: Long = 0L,
        usedCachedSnapshot: Boolean = false,
        fetchError: String = "",
        verifyDirectViaProbe: Boolean = true,
        maxSitesToSearch: Int = 18,
        retryFailedAndUnmatched: Boolean = false,
        onStatus: (String) -> Unit = {}
    ): TrendingMatchRunStats = coroutineScope {
        val matchStart = System.currentTimeMillis()
        val deadline = matchStart + budgetMs
        val timedOutSites = AtomicInteger(0)

        val searchableSites = selectSearchableSites(sites, maxSitesToSearch)
        val tvAll = trendingDao.getRecordsForSnapshotAndKind(snapshotId, TrendingKind.TV.name)
        val movieAll = trendingDao.getRecordsForSnapshotAndKind(snapshotId, TrendingKind.MOVIE.name)
        val animeAll = trendingDao.getRecordsForSnapshotAndKind(snapshotId, TrendingKind.ANIME.name)
        val kidsAll = trendingDao.getRecordsForSnapshotAndKind(snapshotId, TrendingKind.KIDS.name)

        // First batch: interleave TV, Movie, Anime & Kids Top maxPerKind so all 4 shelves populate quickly.
        // Self-heal: include broken MATCHED records, and retry UNMATCHED/REJECTED when incomplete or manually refreshed.
        val batch = buildList {
            val tvTop = tvAll.take(maxPerKind)
            val mvTop = movieAll.take(maxPerKind)
            val anTop = animeAll.take(maxPerKind)
            val kdTop = kidsAll.take(maxPerKind)
            val maxLen = maxOf(tvTop.size, mvTop.size, anTop.size, kdTop.size)
            for (i in 0 until maxLen) {
                if (i < tvTop.size) add(tvTop[i])
                if (i < mvTop.size) add(mvTop[i])
                if (i < anTop.size) add(anTop[i])
                if (i < kdTop.size) add(kdTop[i])
            }
        }.filter { rec ->
            when (rec.matchStatus) {
                TrendingMatchStatus.PENDING.name -> true
                TrendingMatchStatus.MATCHED.name -> {
                    val key = rec.matchedMergeKey
                    val film = if (key != null) homeDao.getFilm(key) else null
                    film == null || film.playableSourceCount <= 0
                }
                TrendingMatchStatus.UNMATCHED.name,
                TrendingMatchStatus.REJECTED.name -> retryFailedAndUnmatched
                else -> false
            }
        }

        val tmdbApiKey = runCatching { prefs.getTmdbApiKey().ifBlank { defaultTmdbApiKey } }.getOrDefault(defaultTmdbApiKey)
        val tmdbBaseUrl = runCatching { prefs.getTmdbBaseUrl() }.getOrDefault("https://api.themoviedb.org/3")
        val tmdbImageBaseUrl = runCatching { prefs.getTmdbImageBaseUrl() }.getOrDefault("https://image.tmdb.org/t/p")

        val cmsSemaphore = Semaphore(8)
        val itemSemaphore = Semaphore(6) // 6-way concurrent trending item pipeline for fast CMS matching
        val rebuildMutex = Mutex()
        val verifiedAliveCmsSites = ConcurrentHashMap<String, Int>()
        val type3Sites = searchableSites.filter { it.type == 3 }.take(6)
        val cmsSites = searchableSites.filter { it.type != 3 }
        android.util.Log.i(
            "TrendingMatcher",
            "matchPendingBatch snap=$snapshotId batch=${batch.size} cmsSites=${cmsSites.size} type3Sites=${type3Sites.size}"
        )

        val processed = AtomicInteger(0)
        val matchedSoFar = AtomicInteger(0)
        batch.map { rec ->
            async(Dispatchers.IO) {
                itemSemaphore.withPermit {
                    if (System.currentTimeMillis() >= deadline) return@withPermit
                    val curProc = processed.incrementAndGet()
                    onStatus("爱优腾匹配中 $curProc/${batch.size}（已命中 ${matchedSoFar.get()} · 搜${cmsSites.size + type3Sites.size}站）…")
                    val remainingMs = (deadline - System.currentTimeMillis()).coerceAtLeast(1_000L)

                    val platforms = runCatching { json.decodeFromString<List<TrendingPlatformRank>>(rec.platformsJson) }
                        .getOrDefault(emptyList())
                    val mergedItem = MergedTrendingItem(
                        dedupKey = rec.dedupKey,
                        kind = TrendingKind.valueOf(rec.kind),
                        cleanTitle = rec.cleanTitle,
                        normTitle = rec.normTitle,
                        year = rec.year,
                        yearProvenance = runCatching { TrendingYearProvenance.valueOf(rec.yearProvenance) }
                            .getOrDefault(TrendingYearProvenance.NONE),
                        trendScore = rec.trendScore,
                        platformCount = rec.platformCount,
                        bestRank = rec.bestRank,
                        platforms = platforms,
                        badgeText = rec.badgeText
                    )

                    val tmdbYear = if (mergedItem.year == null && tmdbApiKey.isNotBlank()) {
                        resolveTmdbExactYear(mergedItem, tmdbBaseUrl, tmdbImageBaseUrl, tmdbApiKey)
                    } else null

                    val cmsCandidates = if (cmsSites.isNotEmpty()) {
                        searchCmsSitesForTrendingItem(
                            trending = mergedItem,
                            cmsSites = cmsSites,
                            cmsSemaphore = cmsSemaphore,
                            perItemBudgetMs = minOf(remainingMs, 10_000L),
                            timedOutSites = timedOutSites
                        )
                    } else emptyList()

                    val cmsOutcome = if (cmsCandidates.isNotEmpty()) {
                        TrendingMatchValidator.validateCandidates(mergedItem, cmsCandidates, tmdbResolvedYear = tmdbYear)
                    } else null

                    val outcome = if (cmsOutcome != null && cmsOutcome.accepted.isNotEmpty()) {
                        cmsOutcome
                    } else if (type3Sites.isNotEmpty()) {
                        val t3Candidates = searchType3SitesForTrendingItem(
                            trending = mergedItem,
                            type3Sites = type3Sites,
                            perItemBudgetMs = minOf(remainingMs, 12_000L),
                            timedOutSites = timedOutSites
                        )
                        val allCandidates = cmsCandidates + t3Candidates
                        if (allCandidates.isEmpty()) {
                            trendingDao.upsertMatchRecord(
                                rec.copy(
                                    matchStatus = TrendingMatchStatus.UNMATCHED.name,
                                    rejectReason = "全源未收录",
                                    updatedAt = now
                                )
                            )
                            return@withPermit
                        }
                        TrendingMatchValidator.validateCandidates(mergedItem, allCandidates, tmdbResolvedYear = tmdbYear)
                    } else {
                        if (cmsCandidates.isEmpty()) {
                            trendingDao.upsertMatchRecord(
                                rec.copy(
                                    matchStatus = TrendingMatchStatus.UNMATCHED.name,
                                    rejectReason = "全源未收录",
                                    updatedAt = now
                                )
                            )
                            return@withPermit
                        }
                        cmsOutcome!!
                    }

                    if (outcome.accepted.isEmpty()) {
                        trendingDao.upsertMatchRecord(
                            rec.copy(
                                year = outcome.resolvedYear ?: rec.year,
                                yearProvenance = outcome.resolvedYearProvenance.name,
                                matchStatus = TrendingMatchStatus.REJECTED.name,
                                rejectReason = outcome.primaryRejectReason.ifBlank { "校验未通过" },
                                updatedAt = now
                            )
                        )
                        return@withPermit
                    }

                    val (matchedMergeKey, playableCount) = persistAndVerifyCandidates(
                        trending = mergedItem,
                        accepted = outcome.accepted,
                        resolvedYear = outcome.resolvedYear,
                        verifyDirectViaProbe = verifyDirectViaProbe,
                        verifiedAliveCmsSites = verifiedAliveCmsSites,
                        now = now
                    )

                    if (matchedMergeKey != null && playableCount > 0) {
                        val hitCount = matchedSoFar.incrementAndGet()
                        // Batch rebuilds (first 3 hits immediately for fast first paint, then every 5 hits + final rebuild)
                        // to avoid 40x full-table replaceAllFilms contention.
                        if (hitCount <= 3 || hitCount % 5 == 0) {
                            rebuildMutex.withLock {
                                homeAggregator.rebuildAggregatedFilmsFromCache(now)
                            }
                        }
                        trendingDao.upsertMatchRecord(
                            rec.copy(
                                year = outcome.resolvedYear ?: rec.year,
                                yearProvenance = outcome.resolvedYearProvenance.name,
                                matchStatus = TrendingMatchStatus.MATCHED.name,
                                matchedMergeKey = matchedMergeKey,
                                rejectReason = "",
                                updatedAt = now
                            )
                        )
                    } else {
                        trendingDao.upsertMatchRecord(
                            rec.copy(
                                year = outcome.resolvedYear ?: rec.year,
                                yearProvenance = outcome.resolvedYearProvenance.name,
                                matchStatus = TrendingMatchStatus.REJECTED.name,
                                rejectReason = "可播门拦截: 直链体检未通过",
                                updatedAt = now
                            )
                        )
                    }
                }
            }
        }.awaitAll()

        // Rebuild aggregated films once so newly matched entries have full AggregatedFilmEntity rows
        homeAggregator.rebuildAggregatedFilmsFromCache(now)

        val finalRecords = trendingDao.getRecordsForSnapshot(snapshotId)
        TrendingMatchRunStats(
            snapshotId = snapshotId,
            fetchElapsedMs = fetchElapsedMs,
            matchElapsedMs = System.currentTimeMillis() - matchStart,
            totalMerged = finalRecords.size,
            matchedCount = finalRecords.count { it.matchStatus == TrendingMatchStatus.MATCHED.name },
            unmatchedCount = finalRecords.count { it.matchStatus == TrendingMatchStatus.UNMATCHED.name },
            rejectedCount = finalRecords.count { it.matchStatus == TrendingMatchStatus.REJECTED.name },
            pendingCount = finalRecords.count { it.matchStatus == TrendingMatchStatus.PENDING.name },
            timedOutSites = timedOutSites.get(),
            usedCachedSnapshot = usedCachedSnapshot,
            fetchError = fetchError
        )
    }

    private suspend fun searchCmsSitesForTrendingItem(
        trending: MergedTrendingItem,
        cmsSites: List<SiteConfig>,
        cmsSemaphore: Semaphore,
        perItemBudgetMs: Long,
        timedOutSites: AtomicInteger
    ): List<CandidateSourceItem> = coroutineScope {
        cmsSites.map { site ->
            async(Dispatchers.IO) {
                cmsSemaphore.withPermit {
                    val items = withTimeoutOrNull(minOf(8_000L, perItemBudgetMs)) {
                        runCatching { sourceAggregator.adapterFor(site)?.search(site, trending.cleanTitle).orEmpty() }
                            .getOrDefault(emptyList())
                    }
                    if (items == null) {
                        timedOutSites.incrementAndGet()
                        emptyList()
                    } else {
                        items.map { CandidateSourceItem(site, it) }
                    }
                }
            }
        }.awaitAll().flatten()
    }

    private suspend fun searchType3SitesForTrendingItem(
        trending: MergedTrendingItem,
        type3Sites: List<SiteConfig>,
        perItemBudgetMs: Long,
        timedOutSites: AtomicInteger
    ): List<CandidateSourceItem> = coroutineScope {
        val jarLoader = sourceAggregator.jarSpiderLoader() ?: return@coroutineScope emptyList()
        type3Sites.map { site ->
            async(Dispatchers.IO) {
                if (jarLoader.isSiteInCooldown(site.key)) return@async emptyList<CandidateSourceItem>()
                val rawItems = withTimeoutOrNull(minOf(8_000L, perItemBudgetMs)) {
                    runCatching { jarLoader.search(site, trending.cleanTitle) }.getOrDefault(emptyList())
                }
                if (rawItems == null) {
                    timedOutSites.incrementAndGet()
                    return@async emptyList<CandidateSourceItem>()
                }
                val titleMatches = rawItems.filter {
                    TrendingMatchValidator.isTitleGatePassed(trending.cleanTitle, it.title).first
                }.take(2)

                titleMatches.mapNotNull { stub ->
                    val needsDetail = stub.routes.none { it.episodes.isNotEmpty() } || stub.year == null || stub.rawCategory.isBlank()
                    val full = if (needsDetail) {
                        val vodId = stub.id.substringAfter(':', stub.id)
                        withTimeoutOrNull(8_000L) {
                            runCatching { jarLoader.fetchDetail(site, vodId) }.getOrNull()
                        }?.let { det ->
                            det.copy(
                                title = det.title.ifBlank { stub.title },
                                posterUrl = det.posterUrl ?: stub.posterUrl,
                                rawCategory = det.rawCategory.ifBlank { stub.rawCategory },
                                year = det.year ?: stub.year
                            )
                        } ?: stub
                    } else {
                        stub
                    }
                    CandidateSourceItem(site, full)
                }
            }
        }.awaitAll().flatten()
    }

    private suspend fun resolveTmdbExactYear(
        trending: MergedTrendingItem,
        baseUrl: String,
        imageBaseUrl: String,
        apiKey: String
    ): Int? = withTimeoutOrNull(4_000L) {
        runCatching {
            val candidates = tmdbClient.searchMulti(
                baseUrl = baseUrl,
                imageBaseUrl = imageBaseUrl,
                apiKey = apiKey,
                query = trending.cleanTitle,
                year = null
            )
            val targetKind = when (trending.kind) {
                TrendingKind.MOVIE -> MediaKind.MOVIE
                TrendingKind.ANIME, TrendingKind.KIDS -> MediaKind.ANIME
                TrendingKind.TV -> MediaKind.SERIES
            }
            val norm = MetadataEnricher.normalizeTitle(trending.cleanTitle)
            MetadataEnricher.selectHighConfidenceCandidate(
                normSourceTitle = norm,
                sourceYear = null,
                sourceKind = targetKind,
                candidates = candidates
            )?.year
        }.getOrNull()
    }

    private suspend fun persistAndVerifyCandidates(
        trending: MergedTrendingItem,
        accepted: List<CandidateSourceItem>,
        resolvedYear: Int?,
        verifyDirectViaProbe: Boolean,
        verifiedAliveCmsSites: ConcurrentHashMap<String, Int>,
        now: Long
    ): Pair<String?, Int> {
        val mediaKind = when (trending.kind) {
            TrendingKind.MOVIE -> MediaKind.MOVIE
            TrendingKind.ANIME, TrendingKind.KIDS -> MediaKind.ANIME
            TrendingKind.TV -> MediaKind.SERIES
        }
        val primary = accepted.first()
        val primaryVodId = primary.item.id.substringAfter(':', primary.item.id)
        val mergeKeyRes = MergeKeyBuilder.build(
            rawTitle = trending.cleanTitle,
            sourceYear = resolvedYear ?: TrendingMatchValidator.extractCandidateYear(primary.item),
            kind = mediaKind,
            siteKey = primary.site.key,
            vodId = primaryVodId
        )
        val mergeKey = mergeKeyRes.mergeKey

        val sourceEntities = mutableListOf<SourceEntryEntity>()
        val routeEntities = mutableListOf<RouteEntryEntity>()
        var playableCount = 0

        val jarLoader = sourceAggregator.jarSpiderLoader()

        for (cand in accepted) {
            val vodId = cand.item.id.substringAfter(':', cand.item.id)
            sourceEntities += SourceEntryEntity(
                mergeKey = mergeKey,
                siteKey = cand.site.key,
                siteName = cand.site.name,
                vodId = vodId,
                rawTitle = cand.item.title,
                rawPosterUrl = cand.item.posterUrl,
                posterReferer = cand.item.posterReferer,
                sourceHits = cand.item.sourceHits,
                remarks = cand.item.remarks,
                rawCategory = cand.item.rawCategory,
                region = cand.item.region,
                year = resolvedYear ?: TrendingMatchValidator.extractCandidateYear(cand.item),
                updatedAt = now
            )

            // Gate 4: Playability check (reuse cached PASSED record within 24h if present)
            val existingPlay = playabilityDao.get(mergeKey, cand.site.key)
            val cachedPass = existingPlay != null &&
                existingPlay.checkStatus == PlayabilityStatus.PASSED.name &&
                (now - existingPlay.lastCheckedAt) < 24L * 60 * 60 * 1000

            var sitePassed = cachedPass
            var type3DirectRouteIndex: Int? = null

            if (!cachedPass) {
                if (cand.site.isJarSpider() && jarLoader != null) {
                    // Type 3 Jar path: resolve first episode via playerContent -> Red Line #5 (!needParse && http) -> PlayabilityProbe
                    val nonCloudIndexed = cand.item.routes.withIndex()
                        .filter { it.value.routeType != RouteType.CLOUD_DRIVE && it.value.episodes.isNotEmpty() }
                        .take(2)
                    var latencyMs: Int? = null
                    for ((idx, route) in nonCloudIndexed) {
                        val firstEp = route.episodes.first()
                        val (resolved, _) = jarLoader.resolvePlayUrlWithTimeout(
                            site = cand.site,
                            flag = route.flag,
                            rawUrl = firstEp.playUrl,
                            timeoutMs = 5_000L
                        )
                        if (resolved != null &&
                            !resolved.needParse &&
                            resolved.url.startsWith("http", ignoreCase = true) &&
                            !isCloudPayloadUrl(resolved.url)
                        ) {
                            val probeRoute = route.copy(
                                routeType = RouteType.DIRECT,
                                headers = route.headers + resolved.headers,
                                episodes = listOf(firstEp.copy(playUrl = resolved.url, headers = firstEp.headers + resolved.headers))
                            )
                            val ok = if (!verifyDirectViaProbe) {
                                latencyMs = 200
                                true
                            } else {
                                val probeRes = withTimeoutOrNull(4_000L) {
                                    runCatching { playabilityProbe.probeRoute(probeRoute) }.getOrNull()
                                }
                                latencyMs = probeRes?.latencyMs
                                probeRes?.passed == true
                            }
                            if (ok) {
                                sitePassed = true
                                type3DirectRouteIndex = idx
                                break
                            }
                        }
                    }
                    playabilityDao.upsert(
                        PlayabilityRecordEntity(
                            mergeKey = mergeKey,
                            siteKey = cand.site.key,
                            lastCheckedAt = now,
                            checkStatus = if (sitePassed) PlayabilityStatus.PASSED.name else PlayabilityStatus.FAILED.name,
                            latencyMs = latencyMs,
                            playSuccessCount = existingPlay?.playSuccessCount ?: 0,
                            playFailCount = existingPlay?.playFailCount ?: 0,
                            lastFailAt = existingPlay?.lastFailAt ?: 0L
                        )
                    )
                } else {
                    val directRoutes = cand.item.routes.filter { it.routeType == RouteType.DIRECT && it.episodes.isNotEmpty() }
                    if (directRoutes.isNotEmpty()) {
                        val fastCmsLatency = verifiedAliveCmsSites[cand.site.key]
                        sitePassed = if (!verifyDirectViaProbe || fastCmsLatency != null) {
                            playabilityDao.upsert(
                                PlayabilityRecordEntity(
                                    mergeKey = mergeKey,
                                    siteKey = cand.site.key,
                                    lastCheckedAt = now,
                                    checkStatus = PlayabilityStatus.PASSED.name,
                                    latencyMs = fastCmsLatency ?: 200,
                                    playSuccessCount = existingPlay?.playSuccessCount ?: 0,
                                    playFailCount = existingPlay?.playFailCount ?: 0,
                                    lastFailAt = existingPlay?.lastFailAt ?: 0L
                                )
                            )
                            true
                        } else {
                            val sampleRoute = directRoutes.first()
                            val probeRes = withTimeoutOrNull(6_000L) {
                                runCatching { playabilityProbe.probeRoute(sampleRoute) }.getOrNull()
                            }
                            val ok = probeRes?.passed == true
                            if (ok) {
                                verifiedAliveCmsSites[cand.site.key] = probeRes?.latencyMs ?: 250
                            }
                            playabilityDao.upsert(
                                PlayabilityRecordEntity(
                                    mergeKey = mergeKey,
                                    siteKey = cand.site.key,
                                    lastCheckedAt = now,
                                    checkStatus = if (ok) PlayabilityStatus.PASSED.name else PlayabilityStatus.FAILED.name,
                                    latencyMs = probeRes?.latencyMs,
                                    playSuccessCount = existingPlay?.playSuccessCount ?: 0,
                                    playFailCount = existingPlay?.playFailCount ?: 0,
                                    lastFailAt = existingPlay?.lastFailAt ?: 0L
                                )
                            )
                            ok
                        }
                    }
                }
            }

            if (sitePassed) playableCount++

            // Never persist CLOUD_DRIVE routes for trending matches; place verified DIRECT route first at index 0.
            val nonCloudRoutes = cand.item.routes
                .withIndex()
                .filter { it.value.routeType != RouteType.CLOUD_DRIVE && it.value.episodes.isNotEmpty() }
                .sortedBy { (idx, r) ->
                    when {
                        type3DirectRouteIndex == idx -> 0
                        r.routeType == RouteType.DIRECT -> 1
                        else -> 2
                    }
                }
            nonCloudRoutes.forEachIndexed { outIdx, (origIdx, r) ->
                val effectiveRouteType = if (type3DirectRouteIndex == origIdx || (cachedPass && cand.site.isJarSpider())) {
                    RouteType.DIRECT.name
                } else {
                    r.routeType.name
                }
                routeEntities += RouteEntryEntity(
                    mergeKey = mergeKey,
                    siteKey = cand.site.key,
                    siteName = r.siteName,
                    vodId = r.vodId,
                    routeIndex = outIdx,
                    flag = r.flag,
                    routeType = effectiveRouteType,
                    cloudProvider = r.cloudProvider,
                    cloudDisplayName = r.cloudDisplayName,
                    sampleUrl = r.episodes.firstOrNull()?.playUrl.orEmpty(),
                    episodesJson = json.encodeToString(r.episodes),
                    shareAlive = r.shareAlive,
                    updatedAt = now
                )
            }
        }

        if (sourceEntities.isNotEmpty()) homeDao.upsertSourceEntries(sourceEntities)
        if (routeEntities.isNotEmpty()) homeDao.upsertRoutes(routeEntities)
        return mergeKey to playableCount
    }

    internal fun selectSearchableSites(sites: List<SiteConfig>, maxSites: Int): List<SiteConfig> {
        val jarLoader = sourceAggregator.jarSpiderLoader()
        return sites
            .filter { site ->
                site.searchable &&
                    site.isSupportedInM2() &&
                    sourceAggregator.adapterFor(site) != null &&
                    (site.type != 3 || jarLoader?.isSiteInCooldown(site.key) != true) &&
                    !ContentClassifier.deriveSiteVertical(site).shouldPreSkipInHomeAggregation &&
                    !isCloudOrMetaSite(site)
            }
            .sortedWith(compareBy<SiteConfig> { sitePriorityTier(it) }.thenBy { it.key })
            .take(maxSites)
    }

    private fun sitePriorityTier(site: SiteConfig): Int {
        val text = "${site.name} ${site.api} ${site.key}".lowercase()
        if (text.contains("短剧") || text.contains("漫剧")) return 2
        if (site.type == 0 || site.type == 1 || text.contains("秒播") || text.contains("采集")) return 0
        return 1
    }

    private fun isCloudPayloadUrl(url: String): Boolean {
        val lower = url.lowercase()
        return lower.contains("pan.quark.cn") ||
            lower.contains("drive.uc.cn") ||
            lower.contains("alipan.com") ||
            lower.contains("aliyundrive.com") ||
            lower.contains("pan.baidu.com") ||
            lower.contains("cloud.189.cn") ||
            lower.contains("115.com") ||
            lower.contains("proxy://")
    }

    private fun isCloudOrMetaSite(site: SiteConfig): Boolean =
        com.reel.core.source.adapter.CloudDriveClassifier.isCloudOrMetaSite(site)
}
