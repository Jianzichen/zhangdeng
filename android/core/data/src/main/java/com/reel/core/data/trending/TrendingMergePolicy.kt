package com.reel.core.data.trending

import com.reel.core.model.MergedTrendingItem
import com.reel.core.model.RawTrendingEntry
import com.reel.core.model.TrendingKind
import com.reel.core.model.TrendingPlatform
import com.reel.core.model.TrendingPlatformRank
import com.reel.core.model.TrendingYearProvenance
import java.util.Locale

/**
 * Single constant table & deterministic merge policy for iQIYI / Tencent / Youku trending lists
 * (Appendix §3, §5, §7).
 */
object TrendingMergePolicy {
    const val PER_PLATFORM_LIMIT = 15
    const val RANK_SCORE_BASE = 16 // rank 1 -> 15 pts, rank 15 -> 1 pt
    const val SUBLIST_DISPLAY_LIMIT = 20

    const val SNAPSHOT_TTL_MS = 8L * 60 * 60 * 1000       // 8 hours valid TTL
    const val SNAPSHOT_STALE_MAX_MS = 48L * 60 * 60 * 1000 // 48 hours stale fallback ceiling
    const val FETCH_BUDGET_MS = 5_000L
    const val MATCH_BUDGET_MS = 60_000L

    private val VERSION_BRACKET_REGEX = Regex(
        "[\\[（(【][^\\]）)】]*(?:粤语|普通话|国语|英语|高光|特别|纯享|加长|未删减|独播|TV版|电影版|配音|双语|4K|HD|蓝光)[^\\]）)】]*[\\]）)】]",
        RegexOption.IGNORE_CASE
    )
    private val VERSION_SUFFIX_REGEX = Regex(
        "\\s+(?:TV版|高光版|特别版|纯享版|加长版|电影版|粤语版|普通话版|国语版|未删减版)$",
        RegexOption.IGNORE_CASE
    )
    private val TRAILING_YEAR_REGEX = Regex("[\\s(\\[（【]*(19\\d{2}|20\\d{2})[)\\]）】\\s]*$")
    private val PUNCT_AND_SPACE_REGEX = Regex("[\\p{P}\\p{S}\\s\\u3000]+")

    /**
     * Cleans edition/language suffixes (e.g. `玫瑰战争[粤语版]` -> `玫瑰战争`) while preserving
     * meaningful title numbers like `千王1991`, `731`, `寻找1999的月老`.
     */
    fun cleanTrendingTitle(rawTitle: String): String {
        var t = rawTitle.trim()
        t = t.replace(VERSION_BRACKET_REGEX, "")
        t = t.replace(VERSION_SUFFIX_REGEX, "")
        t = t.replace(Regex("[\\s\\u3000]+"), " ").trim()
        return t.ifBlank { rawTitle.trim() }
    }

    /**
     * Strips an optional trailing year (e.g. `醉梦2026` -> `醉梦`, `千王1991` -> `千王`) for
     * secondary title matching without breaking mid-title years like `寻找1999的月老`.
     */
    fun stripTrailingYear(cleanedTitle: String): Pair<String, Int?> {
        val m = TRAILING_YEAR_REGEX.find(cleanedTitle) ?: return cleanedTitle to null
        val yr = m.groupValues.getOrNull(1)?.toIntOrNull()
        val stripped = cleanedTitle.removeRange(m.range).trim()
        return if (stripped.isNotBlank()) stripped to yr else cleanedTitle to yr
    }

    fun normalizeTitle(title: String): String =
        cleanTrendingTitle(title).lowercase(Locale.ROOT).replace(PUNCT_AND_SPACE_REGEX, "")

    fun dedupKey(kind: TrendingKind, normTitle: String): String = "${kind.name}|$normTitle"

    fun buildBadgeText(platforms: List<TrendingPlatformRank>): String {
        val distinct = platforms.distinctBy { it.platform }
        return when {
            distinct.size >= 3 -> "三平台热播"
            distinct.size == 2 -> "双平台热播"
            distinct.size == 1 -> {
                val p = distinct.first()
                "${p.platform.label} #${p.rank}"
            }
            else -> "热播"
        }
    }

    /**
     * Merges raw entries from iQIYI / Tencent / Youku into deterministic, deduplicated
     * TV and MOVIE lists ordered by:
     *   trendScore DESC -> platformCount DESC -> bestRank ASC -> cleanTitle ASC
     */
    fun merge(entries: List<RawTrendingEntry>): List<MergedTrendingItem> {
        val filtered = entries
            .filter { it.rawTitle.isNotBlank() && it.rank in 1..PER_PLATFORM_LIMIT }
            .groupBy { entry ->
                val clean = cleanTrendingTitle(entry.rawTitle)
                dedupKey(entry.kind, normalizeTitle(clean))
            }

        val merged = filtered.map { (key, group) ->
            val kind = group.first().kind
            // Within the same platform (e.g. 玫瑰战争[粤语版] #7 & [普通话版] #8), keep best rank only
            val perPlatformBest = group
                .groupBy { it.platform }
                .values
                .map { samePlatform -> samePlatform.minBy { it.rank } }
                .sortedWith(compareBy<RawTrendingEntry> { it.rank }.thenBy { it.platform.ordinal })

            val platformRanks = perPlatformBest.map {
                TrendingPlatformRank(
                    platform = it.platform,
                    rank = it.rank,
                    rawTitle = it.rawTitle,
                    year = it.year
                )
            }
            val score = perPlatformBest.sumOf { (RANK_SCORE_BASE - it.rank).coerceAtLeast(1) }
            val bestRank = perPlatformBest.minOf { it.rank }
            val cleanTitle = cleanTrendingTitle(perPlatformBest.first().rawTitle)
            val normTitle = normalizeTitle(cleanTitle)

            // Resolve year + provenance
            val iqiyiYear = perPlatformBest.firstOrNull { it.platform == TrendingPlatform.IQIYI }?.year
            val tencentYear = perPlatformBest.firstOrNull { it.platform == TrendingPlatform.TENCENT }?.year
            val youkuYear = perPlatformBest.firstOrNull { it.platform == TrendingPlatform.YOUKU }?.year
            val resolvedYear = iqiyiYear ?: tencentYear ?: youkuYear
            val hasYouku = perPlatformBest.any { it.platform == TrendingPlatform.YOUKU }
            val hasIqiyiOrTencentYear = (iqiyiYear != null || tencentYear != null)
            val provenance = when {
                resolvedYear == null -> TrendingYearProvenance.NONE
                hasYouku && youkuYear == null && hasIqiyiOrTencentYear -> TrendingYearProvenance.MERGED_INHERITED
                else -> TrendingYearProvenance.PLATFORM_SELF
            }

            MergedTrendingItem(
                dedupKey = key,
                kind = kind,
                cleanTitle = cleanTitle,
                normTitle = normTitle,
                year = resolvedYear,
                yearProvenance = provenance,
                trendScore = score,
                platformCount = perPlatformBest.size,
                bestRank = bestRank,
                platforms = platformRanks,
                badgeText = buildBadgeText(platformRanks)
            )
        }

        return merged.sortedWith(
            compareBy<MergedTrendingItem> { it.kind.ordinal }
                .thenByDescending { it.trendScore }
                .thenByDescending { it.platformCount }
                .thenBy { it.bestRank }
                .thenBy { it.cleanTitle }
        )
    }
}
