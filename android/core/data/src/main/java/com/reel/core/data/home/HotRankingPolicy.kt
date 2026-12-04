package com.reel.core.data.home

import java.util.Locale
import kotlin.math.exp
import kotlin.math.min

/**
 * Explainable per-item ranking breakdown for Home Hot List (Appendix §2 Red Line #4).
 */
data class HotScoreBreakdown(
    val baseHotScore: Double,
    val playConfidence: Double,
    val s3UpdateBoost: Double,
    val s4FreshBoost: Double,
    val timelinessFactor: Double,
    val tmdbBonus: Double,
    val finalScore: Double,
    val summary: String
)

/**
 * Single source of truth for Home Hot List ranking weights, smooth decay curves, and caps
 * (Appendix §3–§4). Strictly local signals only; never used for Short Drama, Category, or Search.
 */
object HotRankingPolicy {
    private const val DAY_MS = 24.0 * 60.0 * 60.0 * 1000.0

    // S3: Update activity (remarksChangedAt) — smooth exponential decay, capped at +0.25
    const val S3_MAX_BOOST = 0.25
    const val S3_DECAY_DAYS = 4.0

    // S4: Newly added freshness (firstSeenAt) — smooth exponential decay within 14d, capped at +0.18
    const val S4_MAX_BOOST = 0.18
    const val S4_DECAY_DAYS = 3.0
    const val S4_WINDOW_DAYS = 14.0

    // Combined timeliness cap: timelinessFactor in [1.0, 1.40]
    const val TIMELINESS_MAX_BOOST = 0.40

    // S6: Tiny TMDB rating bonus for already-enriched films only, capped at +0.06
    const val TMDB_MAX_BONUS = 0.06
    const val TMDB_RATING_FLOOR = 6.0
    const val TMDB_RATING_SPAN = 4.0

    private val WHITESPACE_REGEX = Regex("[\\s\\u3000]+")

    /**
     * Trims and collapses consecutive whitespace (including full-width spaces) so source-side
     * formatting jitter does not falsely trigger S3 remarks-change detection.
     */
    fun normalizeRemarks(remarks: String): String =
        remarks.trim().replace(WHITESPACE_REGEX, " ")

    /**
     * Preserves `existingFirstSeenAt` (including 0L for pre-v4 migrated legacy rows so they stay neutral).
     * Sets `now` only when a film is newly discovered (`existingFirstSeenAt == null`).
     */
    fun resolveFirstSeenAt(existingFirstSeenAt: Long?, now: Long): Long =
        existingFirstSeenAt ?: now

    /**
     * Updates `remarksChangedAt` to `now` only when an existing film has a genuine normalized
     * change in non-blank remarks. Cold-start/legacy entries remain 0L (neutral).
     */
    fun resolveRemarksChangedAt(
        existingRemarks: String?,
        existingRemarksChangedAt: Long,
        newRemarks: String,
        now: Long
    ): Long {
        if (existingRemarks == null) return existingRemarksChangedAt
        val prevNorm = normalizeRemarks(existingRemarks)
        val nextNorm = normalizeRemarks(newRemarks)
        return if (prevNorm.isNotEmpty() && nextNorm.isNotEmpty() && prevNorm != nextNorm) {
            now
        } else {
            existingRemarksChangedAt
        }
    }

    fun computeRankScore(
        baseHotScore: Double,
        playConfidence: Double,
        playableSourceCount: Int,
        hotListEligible: Boolean,
        firstSeenAt: Long,
        remarksChangedAt: Long,
        tmdbId: Int?,
        tmdbRating: Double?,
        now: Long
    ): HotScoreBreakdown {
        if (playableSourceCount <= 0 || !hotListEligible) {
            return HotScoreBreakdown(
                baseHotScore = baseHotScore,
                playConfidence = playConfidence,
                s3UpdateBoost = 0.0,
                s4FreshBoost = 0.0,
                timelinessFactor = 1.0,
                tmdbBonus = 0.0,
                finalScore = 0.0,
                summary = "ineligible(playable=$playableSourceCount,eligible=$hotListEligible)"
            )
        }

        val s3Days = if (remarksChangedAt > 0L) {
            ((now - remarksChangedAt).coerceAtLeast(0L)).toDouble() / DAY_MS
        } else null
        val s3Boost = if (s3Days != null) {
            S3_MAX_BOOST * exp(-s3Days / S3_DECAY_DAYS)
        } else 0.0

        val s4Days = if (firstSeenAt > 0L) {
            ((now - firstSeenAt).coerceAtLeast(0L)).toDouble() / DAY_MS
        } else null
        val s4Boost = if (s4Days != null && s4Days <= S4_WINDOW_DAYS) {
            S4_MAX_BOOST * exp(-s4Days / S4_DECAY_DAYS)
        } else 0.0

        val combinedBoost = min(TIMELINESS_MAX_BOOST, s3Boost + s4Boost)
        val timelinessFactor = 1.0 + combinedBoost

        val tmdbBonus = if (tmdbId != null && tmdbRating != null) {
            ((tmdbRating - TMDB_RATING_FLOOR) / TMDB_RATING_SPAN).coerceIn(0.0, 1.0) * TMDB_MAX_BONUS
        } else 0.0

        val finalScore = baseHotScore * playConfidence * timelinessFactor + tmdbBonus

        val s3Text = if (s3Days != null) {
            String.format(Locale.US, "+%.3f(%.1fd)", s3Boost, s3Days)
        } else "0(cold)"
        val s4Text = if (s4Days != null) {
            String.format(Locale.US, "+%.3f(%.1fd)", s4Boost, s4Days)
        } else "0(cold)"
        val summary = String.format(
            Locale.US,
            "base=%.3f conf=%.3f s3=%s s4=%s time=x%.3f tmdb=+%.3f => %.4f",
            baseHotScore,
            playConfidence,
            s3Text,
            s4Text,
            timelinessFactor,
            tmdbBonus,
            finalScore
        )

        return HotScoreBreakdown(
            baseHotScore = baseHotScore,
            playConfidence = playConfidence,
            s3UpdateBoost = s3Boost,
            s4FreshBoost = s4Boost,
            timelinessFactor = timelinessFactor,
            tmdbBonus = tmdbBonus,
            finalScore = finalScore,
            summary = summary
        )
    }
}
