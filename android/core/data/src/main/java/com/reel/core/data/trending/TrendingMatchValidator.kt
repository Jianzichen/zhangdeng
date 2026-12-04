package com.reel.core.data.trending

import com.reel.core.data.home.ContentClassifier
import com.reel.core.data.home.EntryClassificationInput
import com.reel.core.model.ContentKind
import com.reel.core.model.MediaItem
import com.reel.core.model.MergedTrendingItem
import com.reel.core.model.RouteType
import com.reel.core.model.SiteConfig
import com.reel.core.model.TrendingKind
import com.reel.core.model.TrendingYearProvenance

data class CandidateSourceItem(
    val site: SiteConfig,
    val item: MediaItem
)

data class ValidationOutcome(
    val accepted: List<CandidateSourceItem>,
    val rejectedReasons: List<String>,
    val resolvedYear: Int?,
    val resolvedYearProvenance: TrendingYearProvenance
) {
    val primaryRejectReason: String
        get() = rejectedReasons.firstOrNull().orEmpty()
}

/**
 * Enforces the 4 hard verification gates from Appendix §4:
 *   Gate 1 (Title Gate): exact normalized cleaned title; rejects commentary/trailers/extras.
 *   Gate 2 (Type Gate): TV -> ContentKind.TV only; MOVIE -> ContentKind.MOVIE only.
 *   Gate 3 (Year Gate): strict year match (platform year -> TMDB exact year -> unique candidate year).
 *   Gate 4 (Playability Gate): must have at least one non-cloud DIRECT route (probe verified by caller).
 */
object TrendingMatchValidator {

    private val EXCLUDED_CONTENT_REGEX = Regex(
        "(电影解说|解说版?|预告片?|先导片?|花絮|彩蛋|特辑|幕后|片花|reaction|trailer|teaser)",
        RegexOption.IGNORE_CASE
    )

    fun isTitleGatePassed(trendingCleanTitle: String, candidateRawTitle: String): Pair<Boolean, String> {
        if (EXCLUDED_CONTENT_REGEX.containsMatchIn(candidateRawTitle)) {
            return false to "片名门拦截: 含排除词($candidateRawTitle)"
        }
        val targetNorm = TrendingMergePolicy.normalizeTitle(trendingCleanTitle)
        val candCleaned = TrendingMergePolicy.cleanTrendingTitle(candidateRawTitle)
        val candNorm = TrendingMergePolicy.normalizeTitle(candCleaned)
        if (candNorm == targetNorm) {
            return true to ""
        }
        // Handle trailing year suffix on source title (e.g. 《醉梦2026》 -> 《醉梦》)
        val (candStripped, _) = TrendingMergePolicy.stripTrailingYear(candCleaned)
        val candStrippedNorm = TrendingMergePolicy.normalizeTitle(candStripped)
        if (candStrippedNorm == targetNorm) {
            return true to ""
        }
        // Also handle trailing year on trending title if source stripped it (e.g. 《千王1991》 vs 《千王》 with year=1991)
        val (targetStripped, targetTrailingYr) = TrendingMergePolicy.stripTrailingYear(trendingCleanTitle)
        if (targetTrailingYr != null && candNorm == TrendingMergePolicy.normalizeTitle(targetStripped)) {
            return true to ""
        }
        return false to "片名门拦截: 归一化不一致('$candCleaned' != '$trendingCleanTitle')"
    }

    fun isTypeGatePassed(trendingKind: TrendingKind, candidate: CandidateSourceItem): Pair<Boolean, String> {
        val siteProfile = ContentClassifier.deriveSiteVertical(candidate.site)
        val cls = ContentClassifier.classifyFilm(
            tmdbId = candidate.item.tmdbId,
            tmdbMediaKind = candidate.item.kind.takeIf { candidate.item.tmdbId != null },
            entries = listOf(
                EntryClassificationInput(
                    siteKey = candidate.site.key,
                    rawCategory = candidate.item.rawCategory,
                    siteProfile = siteProfile
                )
            )
        )
        val expected = when (trendingKind) {
            TrendingKind.TV -> ContentKind.TV
            TrendingKind.MOVIE -> ContentKind.MOVIE
            TrendingKind.ANIME -> ContentKind.ANIME
            TrendingKind.KIDS -> ContentKind.KIDS
        }
        val effectiveKind = if (cls.kind != ContentKind.UNKNOWN) {
            cls.kind
        } else {
            // Type 3 Jar detailContent frequently omits type_name on general sites;
            // only when ContentClassifier returns UNKNOWN, infer structurally from episode count & remarks.
            val maxEps = candidate.item.routes.maxOfOrNull { it.episodes.size } ?: 0
            val rem = candidate.item.remarks
            val looksSeries = maxEps >= 2 ||
                Regex("(第\\d+集|更新至|全\\d+集|连载|期)").containsMatchIn(rem)
            val siteOrCat = "${candidate.site.name} ${candidate.item.rawCategory}"
            when {
                trendingKind == TrendingKind.KIDS && (looksSeries || siteOrCat.contains("少儿") || siteOrCat.contains("儿童") || siteOrCat.contains("动漫") || siteOrCat.contains("动画")) -> ContentKind.KIDS
                trendingKind == TrendingKind.ANIME && (looksSeries || siteOrCat.contains("动漫") || siteOrCat.contains("动画")) -> ContentKind.ANIME
                looksSeries -> ContentKind.TV
                maxEps == 1 -> ContentKind.MOVIE
                else -> ContentKind.UNKNOWN
            }
        }
        // CMS sites (量子/非凡) classify kids cartoons (e.g. 汪汪队/小猪佩奇/熊出没) under 动漫/动画片; allow ANIME for KIDS.
        val typeOk = effectiveKind == expected ||
            (trendingKind == TrendingKind.KIDS && effectiveKind == ContentKind.ANIME)
        return if (typeOk) {
            true to ""
        } else {
            false to "类型门拦截: 期望${expected.name}, 候选为${effectiveKind.name}(${candidate.item.rawCategory.ifBlank { candidate.site.name }})"
        }
    }

    fun extractCandidateYear(item: MediaItem): Int? {
        if (item.year != null && item.year in 1900..2100) return item.year
        val (_, trailingYr) = TrendingMergePolicy.stripTrailingYear(
            TrendingMergePolicy.cleanTrendingTitle(item.title)
        )
        return trailingYr
    }

    /**
     * Evaluates Gates 1–4 (structural DIRECT route check; network PlayabilityProbe runs after).
     */
    fun validateCandidates(
        trending: MergedTrendingItem,
        candidates: List<CandidateSourceItem>,
        tmdbResolvedYear: Int? = null
    ): ValidationOutcome {
        val rejected = mutableListOf<String>()
        val passedTitleAndType = mutableListOf<CandidateSourceItem>()

        for (cand in candidates) {
            val (titleOk, titleReason) = isTitleGatePassed(trending.cleanTitle, cand.item.title)
            if (!titleOk) {
                rejected += "${cand.site.name}: $titleReason"
                continue
            }
            val (typeOk, typeReason) = isTypeGatePassed(trending.kind, cand)
            if (!typeOk) {
                rejected += "${cand.site.name}: $typeReason"
                continue
            }
            passedTitleAndType += cand
        }

        if (passedTitleAndType.isEmpty()) {
            return ValidationOutcome(
                accepted = emptyList(),
                rejectedReasons = rejected,
                resolvedYear = trending.year ?: tmdbResolvedYear,
                resolvedYearProvenance = when {
                    trending.year != null -> trending.yearProvenance
                    tmdbResolvedYear != null -> TrendingYearProvenance.TMDB_EXACT
                    else -> TrendingYearProvenance.NONE
                }
            )
        }

        // Gate 3: Year Gate
        val (effectiveYear, provenance) = when {
            trending.year != null -> trending.year to trending.yearProvenance
            tmdbResolvedYear != null -> tmdbResolvedYear to TrendingYearProvenance.TMDB_EXACT
            else -> null to TrendingYearProvenance.NONE
        }

        val passedYear = mutableListOf<CandidateSourceItem>()
        var finalYear = effectiveYear
        var finalProvenance = provenance

        if (effectiveYear != null) {
            for (cand in passedTitleAndType) {
                val candYear = extractCandidateYear(cand.item)
                if (candYear != null && candYear == effectiveYear) {
                    passedYear += cand
                } else {
                    rejected += "${cand.site.name}: 年份门拦截: 期望$effectiveYear, 候选为${candYear ?: "无年份"}(《${cand.item.title}》)"
                }
            }
        } else {
            // Neither trending list nor TMDB provided a year -> accept ONLY if unique/consistent year across candidates
            val distinctYears = passedTitleAndType.mapNotNull { extractCandidateYear(it.item) }.distinct()
            when {
                distinctYears.size == 1 -> {
                    finalYear = distinctYears.first()
                    finalProvenance = TrendingYearProvenance.UNIQUE_CANDIDATE
                    passedYear += passedTitleAndType
                }
                distinctYears.isEmpty() && passedTitleAndType.size == 1 -> {
                    finalProvenance = TrendingYearProvenance.UNIQUE_CANDIDATE
                    passedYear += passedTitleAndType
                }
                else -> {
                    rejected += "年份门拦截: 无年份依据且多候选年份冲突(${distinctYears.joinToString("/")})"
                }
            }
        }

        // Gate 4 (structural): CMS requires DIRECT route; Type 3 Jar allows non-cloud routes pending playerContent resolution
        val passedDirect = mutableListOf<CandidateSourceItem>()
        for (cand in passedYear) {
            val hasPlayableCandidateRoute = if (cand.site.isJarSpider()) {
                cand.item.routes.any { it.routeType != RouteType.CLOUD_DRIVE && it.episodes.isNotEmpty() }
            } else {
                cand.item.routes.any { it.routeType == RouteType.DIRECT && it.episodes.isNotEmpty() }
            }
            if (hasPlayableCandidateRoute) {
                passedDirect += cand
            } else {
                rejected += "${cand.site.name}: 可播门拦截: 无可用直链线路(仅网盘或空集数)"
            }
        }

        return ValidationOutcome(
            accepted = passedDirect,
            rejectedReasons = rejected,
            resolvedYear = finalYear,
            resolvedYearProvenance = finalProvenance
        )
    }
}
