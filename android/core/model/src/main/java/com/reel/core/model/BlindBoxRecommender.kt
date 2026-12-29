package com.reel.core.model

import java.util.Locale
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.min
import kotlin.random.Random

object BlindBoxMoods {
    const val SMART = "猜你喜欢"
    const val COMFORT_SHOW = "下饭神剧"
    const val SUSPENSE = "高分悬疑"
    const val COMEDY = "轻松喜剧"
    const val HIGH_SCORE_MOVIE = "高分电影"
    const val ANIME = "热门动漫"
    const val RANDOM = "随机盲盒"

    val ALL: List<String> = listOf(
        SMART,
        COMFORT_SHOW,
        SUSPENSE,
        COMEDY,
        HIGH_SCORE_MOVIE,
        ANIME,
        RANDOM
    )
}

data class TasteSignal(
    val mediaId: String,
    val title: String,
    val kind: MediaKind? = null,
    val rawCategory: String = "",
    val unifiedCategory: String = "",
    val region: String = "",
    val year: Int? = null,
    val genres: List<String> = emptyList(),
    val director: String = "",
    val cast: List<String> = emptyList(),
    val synopsis: String = "",
    val weight: Double = 1.0
)

data class BlindBoxCandidate(
    val media: MediaItem,
    val unifiedCategory: String = "",
    val contentKind: String = "UNKNOWN",
    val playableSourceCount: Int = 1,
    val rankScore: Double = 0.0,
    val hotScore: Double = 0.0,
    val tmdbRating: Double? = null
)

data class BlindBoxDrawResult(
    val picked: MediaItem,
    val mood: String,
    val reasonTag: String,
    val matchedTraits: List<String> = emptyList(),
    val reelPreview: List<MediaItem> = emptyList(),
    val isPersonalized: Boolean = false
)

/**
 * Pure, deterministic smart taste-based blind-box recommender.
 * Combines weighted user taste profiling (history, watchlist, diary ratings, custom lists)
 * with mood filtering, unwatched novelty demotion, anti-repeat exclusion, and
 * temperature-scaled top-K softmax sampling.
 */
object BlindBoxRecommender {

    private val COMFORT_CATEGORIES = setOf("国产剧", "综艺")
    private val COMFORT_THEMES = setOf("治愈日常", "喜剧搞笑", "家庭伦理", "职场都市")
    private val SUSPENSE_THEMES = setOf("悬疑推理", "犯罪刑侦", "恐怖惊悚")
    private val SUSPENSE_REGEX = Regex("悬疑|罪|谜|案|探|谍")
    private val COMEDY_THEMES = setOf("喜剧搞笑", "爱情甜宠", "治愈日常")
    private val COMEDY_REGEX = Regex("喜|笑|甜|趣|乐")
    private val ANIME_THEMES = setOf("动画番剧", "少儿亲子")

    private data class TasteProfile(
        val hasPositiveTaste: Boolean,
        val themeWeights: Map<String, Double>,
        val maxThemeWeight: Double,
        val kindWeights: Map<MediaKind, Double>,
        val maxKindWeight: Double,
        val regionWeights: Map<String, Double>,
        val maxRegionWeight: Double,
        val directorWeights: Map<String, Double>,
        val actorWeights: Map<String, Double>,
        val preferredYearCenter: Double?
    )

    private data class ScoredCandidate(
        val candidate: BlindBoxCandidate,
        val score: Double,
        val bestTheme: String?,
        val bestThemeContribution: Double,
        val matchedDirectorOrActor: String?,
        val matchedKindLabel: String?,
        val matchedTraits: List<String>,
        val effectiveRating: Double?
    )

    fun draw(
        candidates: List<BlindBoxCandidate>,
        mood: String = BlindBoxMoods.SMART,
        tasteSignals: List<TasteSignal> = emptyList(),
        watchedMediaIds: Set<String> = emptySet(),
        watchedTitleRoots: Set<String> = emptySet(),
        excludedIds: Set<String> = emptySet(),
        random: Random = Random.Default
    ): BlindBoxDrawResult? {
        val basePool = candidates
            .filter { it.playableSourceCount > 0 && !it.media.isShortDrama }
            .distinctBy { it.media.id }
        if (basePool.isEmpty()) return null

        val candidateTags = basePool.associateBy(
            keySelector = { it.media.id },
            valueTransform = { cand ->
                SimilarMediaRanker.extractThemeTags(
                    title = cand.media.title,
                    rawCategory = cand.media.rawCategory,
                    unifiedCategory = cand.unifiedCategory,
                    genres = cand.media.genres,
                    synopsis = cand.media.synopsis,
                    kind = cand.media.kind
                )
            }
        )

        val moodFiltered = filterByMood(basePool, mood, candidateTags)
        val moodPool = moodFiltered.ifEmpty { basePool }
        val nonExcluded = if (excludedIds.isNotEmpty()) {
            moodPool.filter { it.media.id !in excludedIds }
        } else {
            moodPool
        }
        val workingPool = nonExcluded.ifEmpty { moodPool }

        val profile = buildTasteProfile(tasteSignals)
        val maxRankPrior = workingPool.maxOfOrNull { it.rankScore.coerceAtLeast(it.hotScore) }
            ?.takeIf { it > 0.0 } ?: 1.0

        val tasteMultiplier = when (mood) {
            BlindBoxMoods.SMART -> 1.0
            BlindBoxMoods.RANDOM -> 0.2
            else -> 0.55
        }

        val scored = workingPool.map { cand ->
            val media = cand.media
            val tags = candidateTags[media.id].orEmpty()
            var tasteScore = 0.0
            var bestTheme: String? = null
            var bestThemeContribution = 0.0
            var matchedDirectorOrActor: String? = null
            var matchedKindLabel: String? = null
            val traits = mutableListOf<String>()

            if (tasteSignals.isNotEmpty()) {
                for (tag in tags) {
                    val w = profile.themeWeights[tag] ?: continue
                    val norm = (w / profile.maxThemeWeight).coerceIn(-1.0, 1.0)
                    val contrib = if (norm >= 0.0) {
                        norm * 24.0
                    } else {
                        norm * 22.0
                    }
                    tasteScore += contrib
                    if (norm > 0.0 && contrib > bestThemeContribution) {
                        bestThemeContribution = contrib
                        bestTheme = tag
                    }
                }
                // Cap positive theme contribution at +48, negative floor at -22
                val rawThemeCapped = tasteScore.coerceIn(-22.0, 48.0)
                tasteScore = rawThemeCapped
                if (bestTheme != null) {
                    traits.add(bestTheme)
                }

                val kindWeight = profile.kindWeights[media.kind] ?: 0.0
                if (kindWeight != 0.0) {
                    val kindNorm = (kindWeight / profile.maxKindWeight).coerceIn(-1.0, 1.0)
                    val kindContrib = if (kindNorm >= 0.0) kindNorm * 18.0 else kindNorm * 12.0
                    tasteScore += kindContrib
                    if (kindNorm >= 0.25) {
                        matchedKindLabel = media.kind.label
                        traits.add(media.kind.label)
                    }
                }

                val regionPrefix = media.region.trim().take(2)
                if (regionPrefix.isNotEmpty()) {
                    val regWeight = profile.regionWeights[regionPrefix] ?: 0.0
                    if (regWeight != 0.0) {
                        val regNorm = (regWeight / profile.maxRegionWeight).coerceIn(-1.0, 1.0)
                        tasteScore += if (regNorm >= 0.0) regNorm * 10.0 else regNorm * 6.0
                        if (regNorm >= 0.35) traits.add(regionPrefix)
                    }
                }

                val yearCenter = profile.preferredYearCenter
                if (yearCenter != null && media.year != null) {
                    val diff = (media.year - yearCenter) / 10.0
                    tasteScore += 6.0 * exp(-(diff * diff))
                }

                val directorKey = media.director.trim().lowercase()
                if (directorKey.length >= 2 && (profile.directorWeights[directorKey] ?: 0.0) > 0.0) {
                    tasteScore += 16.0
                    matchedDirectorOrActor = media.director.trim()
                    traits.add("导演:${media.director.trim()}")
                }

                if (matchedDirectorOrActor == null) {
                    for (actor in media.cast.take(5)) {
                        val actorKey = actor.trim().lowercase()
                        if (actorKey.length >= 2 && (profile.actorWeights[actorKey] ?: 0.0) > 0.0) {
                            tasteScore += 10.0
                            matchedDirectorOrActor = actor.trim()
                            traits.add("主演:${actor.trim()}")
                            break
                        }
                    }
                }
            }

            var totalScore = tasteScore * tasteMultiplier

            // Quality & playability prior
            val effectiveRating = media.primaryScore() ?: cand.tmdbRating
            if (effectiveRating != null) {
                totalScore += (effectiveRating - 5.5).coerceIn(0.0, 4.0) * 5.0
            }

            val rawRank = cand.rankScore.coerceAtLeast(cand.hotScore).coerceAtLeast(0.0)
            totalScore += (rawRank / maxRankPrior).coerceIn(0.0, 1.0) * 12.0
            totalScore += min(cand.playableSourceCount, 5) * 1.5
            if (!media.posterUrl.isNullOrBlank()) {
                totalScore += 8.0
            }

            // Unwatched novelty demotion
            val root = SimilarMediaRanker.extractFranchiseRoot(media.title)
            val isWatched = media.id in watchedMediaIds || (root.length >= 2 && root in watchedTitleRoots)
            if (isWatched) {
                totalScore -= 40.0
            }

            ScoredCandidate(
                candidate = cand,
                score = totalScore,
                bestTheme = if (bestThemeContribution > 1.5) bestTheme else null,
                bestThemeContribution = bestThemeContribution,
                matchedDirectorOrActor = matchedDirectorOrActor,
                matchedKindLabel = matchedKindLabel,
                matchedTraits = traits.distinct(),
                effectiveRating = effectiveRating
            )
        }.sortedByDescending { it.score }

        val topK = if (mood == BlindBoxMoods.RANDOM) {
            scored.take(min(scored.size, 40))
        } else {
            scored.take(min(scored.size, 18))
        }

        val picked = sampleSoftmax(topK, mood, random)
        val (reasonTag, isPersonalized) = buildReason(picked, mood, profile.hasPositiveTaste)
        val reelPreview = buildReelPreview(moodPool, picked.candidate.media, random)

        return BlindBoxDrawResult(
            picked = picked.candidate.media,
            mood = mood,
            reasonTag = reasonTag,
            matchedTraits = picked.matchedTraits,
            reelPreview = reelPreview,
            isPersonalized = isPersonalized
        )
    }

    private fun filterByMood(
        pool: List<BlindBoxCandidate>,
        mood: String,
        candidateTags: Map<String, Set<String>>
    ): List<BlindBoxCandidate> = when (mood) {
        BlindBoxMoods.SMART, BlindBoxMoods.RANDOM -> pool
        BlindBoxMoods.COMFORT_SHOW -> pool.filter { cand ->
            val tags = candidateTags[cand.media.id].orEmpty()
            cand.unifiedCategory in COMFORT_CATEGORIES || tags.any { it in COMFORT_THEMES }
        }
        BlindBoxMoods.SUSPENSE -> pool.filter { cand ->
            val tags = candidateTags[cand.media.id].orEmpty()
            val text = "${cand.media.title} ${cand.media.synopsis} ${cand.unifiedCategory}"
            tags.any { it in SUSPENSE_THEMES } || SUSPENSE_REGEX.containsMatchIn(text)
        }
        BlindBoxMoods.COMEDY -> pool.filter { cand ->
            val tags = candidateTags[cand.media.id].orEmpty()
            val text = "${cand.media.title} ${cand.media.synopsis} ${cand.unifiedCategory}"
            tags.any { it in COMEDY_THEMES } || COMEDY_REGEX.containsMatchIn(text)
        }
        BlindBoxMoods.HIGH_SCORE_MOVIE -> pool.filter { cand ->
            cand.media.kind == MediaKind.MOVIE || cand.unifiedCategory == "国产电影"
        }
        BlindBoxMoods.ANIME -> pool.filter { cand ->
            val tags = candidateTags[cand.media.id].orEmpty()
            cand.media.kind == MediaKind.ANIME ||
                cand.unifiedCategory == "动漫" ||
                tags.any { it in ANIME_THEMES }
        }
        else -> pool
    }

    private fun buildTasteProfile(signals: List<TasteSignal>): TasteProfile {
        val themeWeights = mutableMapOf<String, Double>()
        val kindWeights = mutableMapOf<MediaKind, Double>()
        val regionWeights = mutableMapOf<String, Double>()
        val directorWeights = mutableMapOf<String, Double>()
        val actorWeights = mutableMapOf<String, Double>()
        var weightedYearSum = 0.0
        var positiveYearWeight = 0.0
        var hasPositive = false

        for (sig in signals) {
            if (sig.weight == 0.0) continue
            if (sig.weight > 0.0) hasPositive = true

            val tags = SimilarMediaRanker.extractThemeTags(
                title = sig.title,
                rawCategory = sig.rawCategory,
                unifiedCategory = sig.unifiedCategory,
                genres = sig.genres,
                synopsis = sig.synopsis,
                kind = sig.kind ?: MediaKind.SERIES
            )
            for (tag in tags) {
                // Avoid letting the default fallback MediaKind.SERIES pollute "动画番剧"/"纪录自然"
                themeWeights[tag] = (themeWeights[tag] ?: 0.0) + sig.weight
            }

            if (sig.kind != null) {
                kindWeights[sig.kind] = (kindWeights[sig.kind] ?: 0.0) + sig.weight
            }

            val regionPrefix = sig.region.trim().take(2)
            if (regionPrefix.isNotEmpty()) {
                regionWeights[regionPrefix] = (regionWeights[regionPrefix] ?: 0.0) + sig.weight
            }

            val directorKey = sig.director.trim().lowercase()
            if (directorKey.length >= 2) {
                directorWeights[directorKey] = (directorWeights[directorKey] ?: 0.0) + sig.weight
            }

            for (actor in sig.cast.take(5)) {
                val actorKey = actor.trim().lowercase()
                if (actorKey.length >= 2) {
                    actorWeights[actorKey] = (actorWeights[actorKey] ?: 0.0) + sig.weight
                }
            }

            if (sig.year != null && sig.weight > 0.0) {
                weightedYearSum += sig.year * sig.weight
                positiveYearWeight += sig.weight
            }
        }

        return TasteProfile(
            hasPositiveTaste = hasPositive,
            themeWeights = themeWeights,
            maxThemeWeight = themeWeights.values.maxOfOrNull { abs(it) }?.coerceAtLeast(1.0) ?: 1.0,
            kindWeights = kindWeights,
            maxKindWeight = kindWeights.values.maxOfOrNull { abs(it) }?.coerceAtLeast(1.0) ?: 1.0,
            regionWeights = regionWeights,
            maxRegionWeight = regionWeights.values.maxOfOrNull { abs(it) }?.coerceAtLeast(1.0) ?: 1.0,
            directorWeights = directorWeights,
            actorWeights = actorWeights,
            preferredYearCenter = if (positiveYearWeight > 0.0) weightedYearSum / positiveYearWeight else null
        )
    }

    private fun sampleSoftmax(
        topK: List<ScoredCandidate>,
        mood: String,
        random: Random
    ): ScoredCandidate {
        if (topK.size == 1) return topK.first()
        val temperature = when (mood) {
            BlindBoxMoods.RANDOM -> 45.0
            BlindBoxMoods.SMART -> 10.0
            else -> 12.0
        }
        val maxScore = topK.maxOf { it.score }
        val weights = DoubleArray(topK.size) { idx ->
            exp(((topK[idx].score - maxScore) / temperature).coerceAtLeast(-20.0))
        }
        val sum = weights.sum()
        if (sum <= 0.0) return topK.first()
        var target = random.nextDouble() * sum
        for (idx in topK.indices) {
            target -= weights[idx]
            if (target <= 0.0) return topK[idx]
        }
        return topK.last()
    }

    private fun buildReason(
        picked: ScoredCandidate,
        mood: String,
        hasTaste: Boolean
    ): Pair<String, Boolean> {
        val rating = picked.effectiveRating
        val scoreSuffix = if (rating != null && rating >= 7.5) {
            " · ${String.format(Locale.US, "%.1f", rating)}分"
        } else {
            ""
        }
        return when {
            hasTaste && picked.bestTheme != null && mood != BlindBoxMoods.RANDOM ->
                "贴合你常看的${picked.bestTheme}${scoreSuffix}" to true
            hasTaste && picked.matchedDirectorOrActor != null ->
                "匹配你偏好的主创阵容${scoreSuffix}" to true
            hasTaste && picked.matchedKindLabel != null && mood == BlindBoxMoods.SMART ->
                "按你的${picked.matchedKindLabel}口味精选${scoreSuffix}" to true
            rating != null && rating >= 7.8 ->
                "口碑高分佳作${scoreSuffix}" to false
            mood != BlindBoxMoods.RANDOM && mood != BlindBoxMoods.SMART ->
                "${mood}精选推荐" to false
            else ->
                "掌灯热播盲盒精选" to false
        }
    }

    private fun buildReelPreview(
        moodPool: List<BlindBoxCandidate>,
        picked: MediaItem,
        random: Random
    ): List<MediaItem> {
        val others = moodPool
            .asSequence()
            .map { it.media }
            .filter { it.id != picked.id }
            .distinctBy { it.id }
            .toList()
        val withPosters = others.filter { !it.posterUrl.isNullOrBlank() }.shuffled(random)
        val withoutPosters = others.filter { it.posterUrl.isNullOrBlank() }.shuffled(random)
        val filler = (withPosters + withoutPosters).take(7)
        return filler + picked
    }
}
