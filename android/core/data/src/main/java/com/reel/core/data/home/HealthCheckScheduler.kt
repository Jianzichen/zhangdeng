package com.reel.core.data.home

import com.reel.core.database.dao.AggregatedHomeDao
import com.reel.core.database.dao.PlayabilityDao
import com.reel.core.database.entity.AggregatedFilmEntity
import com.reel.core.database.entity.PlayabilityRecordEntity
import com.reel.core.database.entity.RouteEntryEntity
import com.reel.core.model.*
import com.reel.core.source.adapter.CloudDriveClassifier
import com.reel.core.source.aggregate.SourceAggregator
import com.reel.core.source.probe.PlayabilityProbe
import com.reel.core.source.probe.ProbeMetricsCollector
import com.reel.core.source.spider.JarSpiderLoader
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import javax.inject.Inject
import javax.inject.Singleton

data class HealthCheckOptions(
    val globalConcurrency: Int = 12,
    val perSiteConcurrency: Int = 3,
    val enableSitePreProbe: Boolean = true,
    val skipNonDirectRoutes: Boolean = true,
    val useTightTimeouts: Boolean = true,
    val singleRequestTimeoutMs: Long = 5_000L,
    val stopOnFirstPass: Boolean = true,
    val prioritizeTop30: Boolean = true,
    val overallDeadlineMs: Long = 20_000L,
    val firstBatchThreshold: Int = 6,
    val cmsSiteFastPass: Boolean = true
)

data class HealthCheckProfile(
    val totalWallTimeMs: Long = 0L,
    val top30WallTimeMs: Long = 0L,
    val timeToFirstBatchMs: Long = 0L,
    val totalHttpRequests: Int = 0,
    val m3u8IndexRequests: Int = 0,
    val segmentRequests: Int = 0,
    val parseApiRequests: Int = 0,
    val cloudShareRequests: Int = 0,
    val probedEpisodeCount: Int = 0,
    val skippedDeadSitePairs: Int = 0,
    val skippedNonDirectRoutes: Int = 0,
    val deferredBackfillPairs: Int = 0,
    val pendingRecheckFilms: Int = 0,
    val hitDeadline: Boolean = false,
    val avgFilmMs: Long = 0L,
    val maxFilmMs: Long = 0L,
    val slowestFilmTitle: String = "",
    val resolvePlayUrlMs: Long = 0L,
    val m3u8IndexMs: Long = 0L,
    val segmentProbeMs: Long = 0L,
    val parseApiMs: Long = 0L,
    val cloudShareMs: Long = 0L
)

data class HealthCheckReport(
    val candidateCount: Int,
    val probedPairs: Int,
    val skippedFreshPairs: Int,
    val passedPairs: Int,
    val failedPairs: Int,
    val cloudOnlyFilms: Int,
    val hotListEligibleCount: Int,
    val pendingRecheckCount: Int = 0,
    val profile: HealthCheckProfile = HealthCheckProfile()
)

private data class SiteLivenessEntry(
    val alive: Boolean,
    val checkedAt: Long,
    val latencyMs: Int? = null
)

/**
 * Optimized incremental playability health checker (Appendix §3 & §4):
 * 1. Global concurrency 8-16 (default 12), per-site concurrency <= 3.
 * 2. Route pre-filtering: skips non-direct HTML share pages (RouteType.PARSE) without wasting HTTP calls.
 * 3. Site-level pre-probe with short TTL (15m): skips entire unreachable sites in batch.
 * 4. Tight timeouts (connect 2s / TTFB 3s / total 5s) + m3u8 first-segment 64KB Range TTFB.
 * 5. Stop-on-first-pass per film (ordered by historical site success rate); remaining sites deferred.
 * 6. Priority queue: Top 30 Hot-List candidates probed first, then remaining candidates.
 */
@Singleton
class HealthCheckScheduler @Inject constructor(
    private val homeDao: AggregatedHomeDao,
    private val playabilityDao: PlayabilityDao,
    private val probe: PlayabilityProbe,
    private val homeAggregator: HomeAggregator,
    private val sourceAggregator: SourceAggregator?
) {
    constructor(
        homeDao: AggregatedHomeDao,
        playabilityDao: PlayabilityDao,
        probe: PlayabilityProbe,
        homeAggregator: HomeAggregator
    ) : this(homeDao, playabilityDao, probe, homeAggregator, null)

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val siteLivenessCache = ConcurrentHashMap<String, SiteLivenessEntry>()

    fun clearSiteLivenessCache() {
        siteLivenessCache.clear()
    }

    suspend fun runIncrementalCheck(
        candidateLimit: Int = 250,
        maxConcurrency: Int = 12,
        ttlMs: Long = DEFAULT_TTL_MS,
        now: Long = System.currentTimeMillis(),
        options: HealthCheckOptions = HealthCheckOptions(globalConcurrency = maxConcurrency),
        sites: List<SiteConfig> = emptyList(),
        onFirstBatchReady: (() -> Unit)? = null
    ): HealthCheckReport = coroutineScope {
        val wallStart = System.currentTimeMillis()
        val deadlineAt = if (options.overallDeadlineMs > 0L) wallStart + options.overallDeadlineMs else Long.MAX_VALUE
        val metrics = ProbeMetricsCollector()
        val filmDurations = Collections.synchronizedList(mutableListOf<Pair<String, Long>>())
        val siteByKey = sites.associateBy { it.key }
        val jarLoader = sourceAggregator?.jarSpiderLoader()

        val rawCandidates = homeDao.getTopCandidatesByHot(candidateLimit)
        val routesByFilm = rawCandidates.associate { it.mergeKey to homeDao.getRoutesForFilm(it.mergeKey) }
        // Round-robin interleave candidates across sites so Top-30 tier1 probes all sites in parallel
        // instead of stalling on 30 films from a single site (critical for multi-site Type 3 configs).
        val candidates = interleaveBySite(rawCandidates, routesByFilm)

        // Historical site success rates + fresh TTL lookup map
        val allRecords = playabilityDao.getAll()
        val recordByPair = allRecords.associateBy { it.mergeKey to it.siteKey }
        val siteSuccessRates = computeSiteSuccessRates(allRecords)

        fun isPairFresh(mergeKey: String, siteKey: String): Boolean {
            val rec = recordByPair[mergeKey to siteKey] ?: return false
            return rec.checkStatus != PlayabilityStatus.UNCHECKED.name && (now - rec.lastCheckedAt) < ttlMs
        }

        val globalSem = Semaphore(options.globalConcurrency)
        val perSiteSems = ConcurrentHashMap<String, Semaphore>()
        fun siteSem(siteKey: String): Semaphore =
            perSiteSems.computeIfAbsent(siteKey) { Semaphore(options.perSiteConcurrency) }
        val type3SiteSems = ConcurrentHashMap<String, Semaphore>()
        fun type3SiteSem(siteKey: String): Semaphore =
            type3SiteSems.computeIfAbsent(siteKey) { Semaphore(1) }

        // Step A1: Site-level pre-probe ONLY for sites that have at least 1 stale/unchecked candidate (respects Room TTL!)
        val deadSites = ConcurrentHashMap.newKeySet<String>()
        val aliveCmsSites = ConcurrentHashMap<String, Int>()
        if (options.enableSitePreProbe) {
            val samplesBySite = linkedMapOf<String, MutableList<RouteEntryEntity>>()
            for (film in candidates) {
                val filmRoutes = routesByFilm[film.mergeKey].orEmpty()
                val alreadyPassedFresh = options.stopOnFirstPass && filmRoutes.any { r ->
                    r.routeType != RouteType.CLOUD_DRIVE.name &&
                        isPairFresh(film.mergeKey, r.siteKey) &&
                        recordByPair[film.mergeKey to r.siteKey]?.checkStatus == PlayabilityStatus.PASSED.name
                }
                if (alreadyPassedFresh) continue
                for (r in filmRoutes) {
                    val isType3Site = siteByKey[r.siteKey]?.type == 3
                    if (!isType3Site && r.routeType == RouteType.DIRECT.name && !isPairFresh(film.mergeKey, r.siteKey)) {
                        val list = samplesBySite.getOrPut(r.siteKey) { mutableListOf() }
                        if (list.size < 2 && list.none { it.mergeKey == r.mergeKey }) {
                            list.add(r)
                        }
                    }
                }
            }
            samplesBySite.map { (siteKey, samples) ->
                async(Dispatchers.IO) {
                    val cached = siteLivenessCache[siteKey]
                    if (cached != null && (now - cached.checkedAt) < SITE_PROBE_TTL_MS) {
                        if (!cached.alive) deadSites.add(siteKey)
                        else aliveCmsSites[siteKey] = cached.latencyMs ?: 250
                        return@async
                    }
                    val (alive, sampleLatency) = globalSem.withPermit {
                        siteSem(siteKey).withPermit {
                            val first = probe.probeRoute(
                                decodeRoute(samples[0], metrics),
                                timeoutMs = options.singleRequestTimeoutMs,
                                useTightTimeouts = options.useTightTimeouts,
                                metrics = metrics
                            )
                            if (first.passed) {
                                true to first.latencyMs
                            } else if (first.reason.endsWith("_404") && samples.size > 1) {
                                val second = probe.probeRoute(
                                    decodeRoute(samples[1], metrics),
                                    timeoutMs = options.singleRequestTimeoutMs,
                                    useTightTimeouts = options.useTightTimeouts,
                                    metrics = metrics
                                )
                                second.passed to second.latencyMs
                            } else {
                                false to null
                            }
                        }
                    }
                    siteLivenessCache[siteKey] = SiteLivenessEntry(alive, now, sampleLatency)
                    if (!alive) deadSites.add(siteKey)
                    else aliveCmsSites[siteKey] = sampleLatency ?: 250
                }
            }.awaitAll()
        }

        val probedPairs = AtomicInteger(0)
        val skippedFresh = AtomicInteger(0)
        val passed = AtomicInteger(0)
        val failed = AtomicInteger(0)
        val cloudOnly = AtomicInteger(0)
        val deferredBackfill = AtomicInteger(0)
        val probedEpisodes = AtomicInteger(0)
        val pendingRecheck = AtomicInteger(0)
        val completedFilms = AtomicInteger(0)
        val passedFilms = AtomicInteger(0)
        val firstBatchSignaled = AtomicBoolean(false)
        val timeToFirstBatchMs = AtomicLong(0L)
        val hitDeadline = AtomicBoolean(false)

        fun signalFirstBatchIfReady(force: Boolean = false) {
            if (firstBatchSignaled.get()) return
            val ready = force ||
                passedFilms.get() >= options.firstBatchThreshold ||
                completedFilms.get() >= (options.firstBatchThreshold * 2)
            if (ready && firstBatchSignaled.compareAndSet(false, true)) {
                timeToFirstBatchMs.set(System.currentTimeMillis() - wallStart)
                onFirstBatchReady?.invoke()
            }
        }

        suspend fun processFilm(film: AggregatedFilmEntity) {
            if (System.currentTimeMillis() >= deadlineAt) {
                hitDeadline.set(true)
                pendingRecheck.incrementAndGet()
                return
            }
            val filmStart = System.currentTimeMillis()
            val routes = routesByFilm[film.mergeKey].orEmpty()
            val bySite = routes.groupBy { it.siteKey }
            val nonCloudSites = routes.filter { it.routeType != RouteType.CLOUD_DRIVE.name }.map { it.siteKey }.toSet()
            if (routes.isNotEmpty() && nonCloudSites.isEmpty()) {
                cloudOnly.incrementAndGet()
            }

            // Order sites by historical success rate descending
            val orderedSiteKeys = bySite.keys.sortedByDescending { siteSuccessRates[it] ?: 0.5 }
            var filmPassed = false
            var filmUpdated = false
            var filmTimedOut = false

            for (siteKey in orderedSiteKeys) {
                if (System.currentTimeMillis() >= deadlineAt) {
                    hitDeadline.set(true)
                    filmTimedOut = true
                    break
                }
                val siteRoutes = bySite[siteKey].orEmpty()

                // Stop-on-first-pass: film already passed Hot-List gate; defer remaining sites to low-priority backfill
                if (options.stopOnFirstPass && filmPassed) {
                    deferredBackfill.incrementAndGet()
                    continue
                }

                val existing = playabilityDao.get(film.mergeKey, siteKey)
                val effectiveTtl = if (existing?.checkStatus == PlayabilityStatus.FAILED.name) {
                    minOf(ttlMs, FAILED_TTL_MS)
                } else {
                    ttlMs
                }
                val isFresh = existing != null &&
                    existing.checkStatus != PlayabilityStatus.UNCHECKED.name &&
                    (now - existing.lastCheckedAt) < effectiveTtl
                if (isFresh) {
                    skippedFresh.incrementAndGet()
                    if (existing!!.checkStatus == PlayabilityStatus.PASSED.name && siteKey in nonCloudSites) {
                        filmPassed = true
                    }
                    continue
                }

                // Site-level pre-probe short-circuit: skip unreachable site without issuing HTTP requests
                if (options.enableSitePreProbe && siteKey in deadSites) {
                    metrics.skippedDeadSitePairs.incrementAndGet()
                    playabilityDao.upsert(
                        PlayabilityRecordEntity(
                            mergeKey = film.mergeKey,
                            siteKey = siteKey,
                            lastCheckedAt = now,
                            checkStatus = PlayabilityStatus.FAILED.name,
                            latencyMs = null,
                            playSuccessCount = existing?.playSuccessCount ?: 0,
                            playFailCount = existing?.playFailCount ?: 0,
                            lastFailAt = existing?.lastFailAt ?: 0L
                        )
                    )
                    probedPairs.incrementAndGet()
                    failed.incrementAndGet()
                    filmUpdated = true
                    continue
                }

                // Route type pre-filter: separate CLOUD_DRIVE, DIRECT, and PARSE (non-direct HTML share pages)
                val nonCloudRoutes = siteRoutes.filter { it.routeType != RouteType.CLOUD_DRIVE.name }
                if (nonCloudRoutes.isEmpty()) {
                    val updatedRoutes = siteRoutes.map { r ->
                        val alive = globalSem.withPermit {
                            siteSem(siteKey).withPermit { probe.probeCloudShareAlive(r.sampleUrl, metrics) }
                        }
                        r.copy(shareAlive = alive, updatedAt = now)
                    }
                    homeDao.upsertRoutes(updatedRoutes)
                    continue
                }

                // Type 3 Jar site path: on-demand detailContent -> playerContent -> Red Line #5 classify -> PlayabilityProbe.
                // Spider resolution time counts toward per-site budget; over-budget marks pendingRecheck (NEVER FAILED).
                val type3Site = siteByKey[siteKey]?.takeIf { it.isJarSpider() }
                if (type3Site != null && jarLoader != null) {
                    if (jarLoader.isSiteInCooldown(siteKey)) {
                        metrics.skippedDeadSitePairs.incrementAndGet()
                        continue
                    }
                    val t3Outcome = type3SiteSem(siteKey).withPermit {
                        globalSem.withPermit {
                            if (System.currentTimeMillis() >= deadlineAt) {
                                hitDeadline.set(true)
                                filmTimedOut = true
                                Triple(false, null as Int?, true)
                            } else {
                                probeType3SiteForFilm(
                                    film = film,
                                    site = type3Site,
                                    siteRoutes = nonCloudRoutes,
                                    jarLoader = jarLoader,
                                    deadlineAt = deadlineAt,
                                    options = options,
                                    metrics = metrics,
                                    now = now,
                                    probedEpisodes = probedEpisodes
                                )
                            }
                        }
                    }
                    val (t3Passed, t3Latency, t3TimedOut) = t3Outcome
                    if (t3TimedOut || filmTimedOut) {
                        filmTimedOut = true
                        break
                    }
                    playabilityDao.upsert(
                        PlayabilityRecordEntity(
                            mergeKey = film.mergeKey,
                            siteKey = siteKey,
                            lastCheckedAt = now,
                            checkStatus = if (t3Passed) PlayabilityStatus.PASSED.name else PlayabilityStatus.FAILED.name,
                            latencyMs = t3Latency,
                            playSuccessCount = existing?.playSuccessCount ?: 0,
                            playFailCount = existing?.playFailCount ?: 0,
                            lastFailAt = existing?.lastFailAt ?: 0L
                        )
                    )
                    probedPairs.incrementAndGet()
                    filmUpdated = true
                    if (t3Passed) {
                        passed.incrementAndGet()
                        filmPassed = true
                    } else {
                        failed.incrementAndGet()
                    }
                    continue
                }

                val routesToProbe = if (options.skipNonDirectRoutes) {
                    val directs = nonCloudRoutes.filter { it.routeType == RouteType.DIRECT.name }
                    val skipped = nonCloudRoutes.size - directs.size
                    if (skipped > 0) metrics.skippedNonDirectRoutes.addAndGet(skipped)
                    directs.take(1) // Primary direct route only
                } else {
                    nonCloudRoutes.sortedBy { if (it.routeType == RouteType.DIRECT.name) 0 else 1 }.take(2)
                }

                val (isPass, bestLatency) = if (routesToProbe.isEmpty()) {
                    false to null
                } else if (options.cmsSiteFastPass && aliveCmsSites.containsKey(siteKey)) {
                    // CMS site-level fast-pass: site pre-probe already proved this CMS host serves live m3u8+segments;
                    // individual playback failures still auto-switch routes & record local failure override.
                    true to aliveCmsSites[siteKey]
                } else {
                    globalSem.withPermit {
                        if (System.currentTimeMillis() >= deadlineAt) {
                            hitDeadline.set(true)
                            filmTimedOut = true
                            false to null
                        } else {
                            siteSem(siteKey).withPermit {
                                var resultPassed = false
                                var latency: Int? = null
                                for (r in routesToProbe) {
                                    val playRoute = decodeRoute(r, metrics)
                                    val epTargets = if (playRoute.episodes.size <= 1) playRoute.episodes.size else 2
                                    probedEpisodes.addAndGet(epTargets)
                                    val res = probe.probeRoute(
                                        playRoute,
                                        timeoutMs = options.singleRequestTimeoutMs,
                                        useTightTimeouts = options.useTightTimeouts,
                                        metrics = metrics
                                    )
                                    if (res.passed) {
                                        resultPassed = true
                                        latency = res.latencyMs
                                        break
                                    }
                                }
                                resultPassed to latency
                            }
                        }
                    }
                }

                if (filmTimedOut) break

                playabilityDao.upsert(
                    PlayabilityRecordEntity(
                        mergeKey = film.mergeKey,
                        siteKey = siteKey,
                        lastCheckedAt = now,
                        checkStatus = if (isPass) PlayabilityStatus.PASSED.name else PlayabilityStatus.FAILED.name,
                        latencyMs = bestLatency,
                        playSuccessCount = existing?.playSuccessCount ?: 0,
                        playFailCount = existing?.playFailCount ?: 0,
                        lastFailAt = existing?.lastFailAt ?: 0L
                    )
                )
                probedPairs.incrementAndGet()
                filmUpdated = true
                if (isPass) {
                    passed.incrementAndGet()
                    filmPassed = true
                } else {
                    failed.incrementAndGet()
                }
            }

            if (filmTimedOut && !filmPassed) {
                pendingRecheck.incrementAndGet()
            } else {
                // Incremental Room write-back per film so Home UI Flow updates live item by item
                if (filmUpdated) {
                    homeAggregator.refreshSingleFilmPlayability(film.mergeKey, now)
                }
                completedFilms.incrementAndGet()
                if (filmPassed) passedFilms.incrementAndGet()
                signalFirstBatchIfReady()
            }
            filmDurations.add(film.title to (System.currentTimeMillis() - filmStart))
        }

        // Priority Queue: Top 30 Hot-List candidates execute FIRST, then remaining candidates, capped by overallDeadlineMs
        val top30WallMs = AtomicLong(0L)
        if (options.prioritizeTop30 && candidates.size > 30) {
            val tier1 = candidates.take(30)
            val tier2 = candidates.drop(30)
            tier1.map { film -> async(Dispatchers.IO) { processFilm(film) } }.awaitAll()
            top30WallMs.set(System.currentTimeMillis() - wallStart)
            signalFirstBatchIfReady(force = true)

            if (System.currentTimeMillis() < deadlineAt) {
                tier2.map { film -> async(Dispatchers.IO) { processFilm(film) } }.awaitAll()
            } else {
                hitDeadline.set(true)
                pendingRecheck.addAndGet(tier2.size)
            }
        } else {
            val top30Target = minOf(30, candidates.size)
            val top30Done = AtomicInteger(0)
            candidates.mapIndexed { idx, film ->
                async(Dispatchers.IO) {
                    processFilm(film)
                    if (idx < top30Target && top30Done.incrementAndGet() == top30Target) {
                        top30WallMs.compareAndSet(0L, System.currentTimeMillis() - wallStart)
                    }
                }
            }.awaitAll()
            signalFirstBatchIfReady(force = true)
        }

        // Count any films still untouched when deadline cancelled coroutines in flight
        val accounted = completedFilms.get() + pendingRecheck.get()
        if (accounted < candidates.size) {
            pendingRecheck.addAndGet(candidates.size - accounted)
        }

        val eligible = homeDao.getHotList(100).size
        val wallElapsed = System.currentTimeMillis() - wallStart
        val avgFilm = if (filmDurations.isNotEmpty()) filmDurations.map { it.second }.average().toLong() else 0L
        val slowest = filmDurations.maxByOrNull { it.second }

        HealthCheckReport(
            candidateCount = candidates.size,
            probedPairs = probedPairs.get(),
            skippedFreshPairs = skippedFresh.get(),
            passedPairs = passed.get(),
            failedPairs = failed.get(),
            cloudOnlyFilms = cloudOnly.get(),
            hotListEligibleCount = eligible,
            pendingRecheckCount = pendingRecheck.get(),
            profile = HealthCheckProfile(
                totalWallTimeMs = wallElapsed,
                top30WallTimeMs = top30WallMs.get().takeIf { it > 0L } ?: wallElapsed,
                timeToFirstBatchMs = timeToFirstBatchMs.get().takeIf { it > 0L } ?: wallElapsed,
                totalHttpRequests = metrics.totalRequests(),
                m3u8IndexRequests = metrics.m3u8IndexRequests.get(),
                segmentRequests = metrics.segmentRequests.get(),
                parseApiRequests = metrics.parseApiRequests.get(),
                cloudShareRequests = metrics.cloudShareRequests.get(),
                probedEpisodeCount = probedEpisodes.get(),
                skippedDeadSitePairs = metrics.skippedDeadSitePairs.get(),
                skippedNonDirectRoutes = metrics.skippedNonDirectRoutes.get(),
                deferredBackfillPairs = deferredBackfill.get(),
                pendingRecheckFilms = pendingRecheck.get(),
                hitDeadline = hitDeadline.get(),
                avgFilmMs = avgFilm,
                maxFilmMs = slowest?.second ?: 0L,
                slowestFilmTitle = slowest?.first.orEmpty(),
                resolvePlayUrlMs = metrics.resolvePlayUrlMs.get(),
                m3u8IndexMs = metrics.m3u8IndexMs.get(),
                segmentProbeMs = metrics.segmentProbeMs.get(),
                parseApiMs = metrics.parseApiMs.get(),
                cloudShareMs = metrics.cloudShareMs.get()
            )
        )
    }

    private suspend fun probeType3SiteForFilm(
        film: AggregatedFilmEntity,
        site: SiteConfig,
        siteRoutes: List<RouteEntryEntity>,
        jarLoader: JarSpiderLoader,
        deadlineAt: Long,
        options: HealthCheckOptions,
        metrics: ProbeMetricsCollector,
        now: Long,
        probedEpisodes: AtomicInteger
    ): Triple<Boolean, Int?, Boolean> {
        val siteBudgetCap = maxOf(options.singleRequestTimeoutMs, JarSpiderLoader.DEFAULT_CALL_TIMEOUT_MS)
        fun remainingBudget(): Long = (deadlineAt - System.currentTimeMillis()).coerceAtMost(siteBudgetCap)

        if (remainingBudget() < 1_000L) return Triple(false, null, true)

        val primaryEntity = siteRoutes.firstOrNull { it.routeType == RouteType.DIRECT.name } ?: siteRoutes.first()
        var candidateRoutes = listOf(decodeRoute(primaryEntity, metrics))

        // Step 1: Hydrate detailContent if home list only had stub route without episodes
        if (candidateRoutes.first().episodes.isEmpty()) {
            val detailBudget = remainingBudget()
            if (detailBudget < 1_000L) return Triple(false, null, true)
            val (detailItem, timedOut) = jarLoader.fetchDetailWithTimeout(site, candidateRoutes.first().vodId, detailBudget)
            if (timedOut) return Triple(false, null, true)
            val hydratedRoutes = detailItem?.routes.orEmpty().filter { it.episodes.isNotEmpty() }
            if (hydratedRoutes.isEmpty()) return Triple(false, null, false)

            // Persist hydrated routes so DetailScreen / PlayerActivity reuse them
            val entities = hydratedRoutes.mapIndexed { idx, r ->
                RouteEntryEntity(
                    mergeKey = film.mergeKey,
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
                    updatedAt = now
                )
            }
            homeDao.upsertRoutes(entities)
            candidateRoutes = hydratedRoutes.filter { it.routeType != RouteType.CLOUD_DRIVE }.take(2)
            if (candidateRoutes.isEmpty()) return Triple(false, null, false)
        }

        // Step 2: Try up to 2 non-cloud routes; for each route, sample first + middle episode (same rule as CMS)
        for (playRoute in candidateRoutes) {
            val targets = probe.selectProbeEpisodes(playRoute.episodes)
            if (targets.isEmpty()) continue

            var totalTtfb = 0
            var ttfbCount = 0
            var routePassed = true
            for (ep in targets) {
                val epBudget = remainingBudget()
                if (epBudget < 1_000L) return Triple(false, null, true)

                val resolveStart = System.currentTimeMillis()
                val (resolved, timedOut) = jarLoader.resolvePlayUrlWithTimeout(site, playRoute.flag, ep.playUrl, epBudget)
                metrics.resolvePlayUrlMs.addAndGet(System.currentTimeMillis() - resolveStart)
                if (timedOut) return Triple(false, null, true)
                if (resolved == null || resolved.url.isBlank()) {
                    routePassed = false
                    break
                }

                // Red Line #5 & local proxy isolation
                val cls = CloudDriveClassifier.classify(resolved.url, playRoute.flag, site.name)
                if (JarSpiderLoader.isLocalProxyUrl(resolved.url) ||
                    (resolved.needParse && cls.type != RouteType.DIRECT)
                ) {
                    homeDao.upsertRoutes(listOf(primaryEntity.copy(routeType = RouteType.PARSE.name, updatedAt = now)))
                    routePassed = false
                    break
                }
                if (cls.type == RouteType.CLOUD_DRIVE) {
                    homeDao.upsertRoutes(
                        listOf(
                            primaryEntity.copy(
                                routeType = RouteType.CLOUD_DRIVE.name,
                                cloudProvider = cls.cloudProvider,
                                cloudDisplayName = cls.cloudDisplayName,
                                updatedAt = now
                            )
                        )
                    )
                    routePassed = false
                    break
                }

                // Direct playable URL -> run PlayabilityProbe
                val probeBudget = remainingBudget()
                if (probeBudget < 1_000L) return Triple(false, null, true)
                probedEpisodes.incrementAndGet()
                val probeRes = withTimeoutOrNull(probeBudget) {
                    probe.probeSingleUrl(
                        rawUrl = resolved.url,
                        extraHeaders = playRoute.headers + ep.headers + resolved.headers,
                        useTightTimeouts = options.useTightTimeouts,
                        metrics = metrics
                    )
                } ?: return Triple(false, null, true)

                if (!probeRes.passed) {
                    routePassed = false
                    break
                }
                probeRes.latencyMs?.let { totalTtfb += it; ttfbCount++ }
            }

            if (routePassed) {
                val avgLatency = if (ttfbCount > 0) totalTtfb / ttfbCount else null
                return Triple(true, avgLatency, false)
            }
        }

        return Triple(false, null, false)
    }

    private fun decodeRoute(r: RouteEntryEntity, metrics: ProbeMetricsCollector): PlayRoute {
        val decodeStart = System.currentTimeMillis()
        val episodes = runCatching {
            json.decodeFromString<List<Episode>>(r.episodesJson)
        }.getOrDefault(emptyList())
        metrics.resolvePlayUrlMs.addAndGet(System.currentTimeMillis() - decodeStart)
        return PlayRoute(
            siteKey = r.siteKey,
            siteName = r.siteName,
            vodId = r.vodId,
            flag = r.flag,
            episodes = episodes,
            routeType = runCatching { RouteType.valueOf(r.routeType) }.getOrDefault(RouteType.DIRECT)
        )
    }

    private fun interleaveBySite(
        candidates: List<AggregatedFilmEntity>,
        routesByFilm: Map<String, List<RouteEntryEntity>>
    ): List<AggregatedFilmEntity> {
        if (candidates.size <= 1) return candidates
        val buckets = linkedMapOf<String, ArrayDeque<AggregatedFilmEntity>>()
        for (film in candidates) {
            val primarySite = routesByFilm[film.mergeKey]
                ?.firstOrNull { it.routeType == RouteType.DIRECT.name }?.siteKey
                ?: routesByFilm[film.mergeKey]?.firstOrNull()?.siteKey
                ?: "_none"
            buckets.getOrPut(primarySite) { ArrayDeque() }.addLast(film)
        }
        if (buckets.size <= 1) return candidates
        val out = ArrayList<AggregatedFilmEntity>(candidates.size)
        while (out.size < candidates.size) {
            var progressed = false
            for (q in buckets.values) {
                if (q.isNotEmpty()) {
                    out.add(q.removeFirst())
                    progressed = true
                }
            }
            if (!progressed) break
        }
        return out
    }

    private fun computeSiteSuccessRates(records: List<PlayabilityRecordEntity>): Map<String, Double> {
        return records.groupBy { it.siteKey }.mapValues { (_, list) ->
            val playTotal = list.sumOf { it.playSuccessCount + it.playFailCount }
            if (playTotal > 0) {
                list.sumOf { it.playSuccessCount }.toDouble() / playTotal.toDouble()
            } else {
                val passed = list.count { it.checkStatus == PlayabilityStatus.PASSED.name }
                if (list.isNotEmpty()) passed.toDouble() / list.size.toDouble() else 0.5
            }
        }
    }

    companion object {
        const val DEFAULT_TTL_MS = 36L * 60 * 60 * 1000
        const val FAILED_TTL_MS = 10L * 60 * 1000
        const val SITE_PROBE_TTL_MS = 15L * 60 * 1000
    }
}
