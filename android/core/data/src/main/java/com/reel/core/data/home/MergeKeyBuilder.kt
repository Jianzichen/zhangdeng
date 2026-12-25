package com.reel.core.data.home

import com.reel.core.metadata.TitleCleaner
import com.reel.core.model.MediaKind

data class MergeKeyResult(
    val mergeKey: String,
    val cleanedTitle: String,
    val effectiveYear: Int?,
    val season: Int?
)

/**
 * Reuses :core:metadata's TitleCleaner directly (no duplicate cleaning logic).
 * Enforces Appendix §1:
 * - Key = cleanedTitle + year + type(tv/movie) + season
 * - When year is missing, appends siteKey:vodId so missing-year entries NEVER false-merge across sources.
 * - Distinct seasons (e.g. 第1季 vs 第2季) never merge into the same card.
 */
object MergeKeyBuilder {

    fun build(
        rawTitle: String,
        sourceYear: Int?,
        kind: MediaKind,
        siteKey: String,
        vodId: String
    ): MergeKeyResult {
        val cleaned = TitleCleaner.clean(rawTitle)
        val effectiveYear = sourceYear?.takeIf { it in 1900..2100 } ?: cleaned.year
        val typeBucket = if (kind == MediaKind.MOVIE) "movie" else "tv"
        val seasonPart = cleaned.season?.let { "s$it" } ?: "s0"
        val normTitle = cleaned.title
            .lowercase()
            .replace(Regex("[\\s\\p{Punct}·：，。！？、《》【】（）]+"), "")
        val editionPart = if (cleaned.edition.isNotBlank()) "|ed:${cleaned.edition.lowercase()}" else ""

        val mergeKey = if (effectiveYear != null) {
            "$normTitle|$effectiveYear|$typeBucket|$seasonPart$editionPart"
        } else {
            // Appendix §1 hard rule: when year is missing, prefer duplicate cards over false merges
            "$normTitle|noyear|$typeBucket|$seasonPart$editionPart|$siteKey:$vodId"
        }

        return MergeKeyResult(
            mergeKey = mergeKey,
            cleanedTitle = cleaned.title,
            effectiveYear = effectiveYear,
            season = cleaned.season
        )
    }
}
