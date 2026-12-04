package com.reel.core.metadata

import com.reel.core.database.dao.TmdbCacheDao
import com.reel.core.database.entity.TmdbCacheEntity
import com.reel.core.database.prefs.ReelPreferences
import com.reel.core.model.ExternalRatings
import com.reel.core.model.MediaItem
import com.reel.core.model.MediaKind
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class MetadataEnricher @Inject constructor(
    private val tmdbClient: TmdbClient,
    private val cacheDao: TmdbCacheDao,
    private val prefs: ReelPreferences
) {
    suspend fun enrich(item: MediaItem, defaultApiKey: String = ""): MediaItem {
        val cleaned = TitleCleaner.clean(item.title)
        val normSourceTitle = normalizeTitle(cleaned.title)
        if (normSourceTitle.isEmpty()) return item

        val sourceYear = item.year ?: cleaned.year
        val cacheKey = buildCacheKey(normSourceTitle, sourceYear, item.kind)
        val now = System.currentTimeMillis()
        val minValid = now - THIRTY_DAYS_MS

        val cached = cacheDao.getValid(cacheKey, minValid)
        if (cached != null) {
            if (isCachedMatchValid(normSourceTitle, sourceYear, cached)) {
                return mergeCached(item, cached)
            }
        }

        val apiKey = prefs.getTmdbApiKey().ifBlank { defaultApiKey }
        if (apiKey.isBlank()) return item

        val candidates = tmdbClient.searchMulti(
            baseUrl = prefs.getTmdbBaseUrl(),
            imageBaseUrl = prefs.getTmdbImageBaseUrl(),
            apiKey = apiKey,
            query = cleaned.title,
            year = sourceYear
        )
        val hit = selectHighConfidenceCandidate(
            normSourceTitle = normSourceTitle,
            sourceYear = sourceYear,
            sourceKind = item.kind,
            candidates = candidates
        ) ?: return item

        val entity = TmdbCacheEntity(
            cacheKey = cacheKey,
            tmdbId = hit.tmdbId ?: 0,
            title = hit.title,
            originalTitle = hit.originalTitle,
            year = hit.year,
            posterUrl = hit.posterUrl,
            backdropUrl = hit.backdropUrl,
            synopsis = hit.synopsis,
            rating = hit.externalRatings.tmdb,
            genresCsv = hit.genres.joinToString(","),
            cachedAt = now
        )
        cacheDao.upsert(entity)
        return mergeCached(item, entity)
    }

    private fun mergeCached(item: MediaItem, c: TmdbCacheEntity): MediaItem = item.copy(
        tmdbId = c.tmdbId.takeIf { it > 0 } ?: item.tmdbId,
        originalTitle = item.originalTitle.ifBlank { c.originalTitle },
        year = item.year ?: c.year,
        posterUrl = c.posterUrl ?: item.posterUrl,
        backdropUrl = c.backdropUrl ?: item.backdropUrl,
        synopsis = item.synopsis.ifBlank { c.synopsis },
        externalRatings = ExternalRatings(
            douban = item.externalRatings.douban,
            doubanVotes = item.externalRatings.doubanVotes,
            imdb = item.externalRatings.imdb,
            tmdb = c.rating ?: item.externalRatings.tmdb
        )
    )

    companion object {
        private const val THIRTY_DAYS_MS = 30L * 24 * 60 * 60 * 1000
        private val PUNCT_AND_SPACE = Regex("[\\p{P}\\p{S}\\s\\u3000]+")

        fun normalizeTitle(raw: String): String =
            raw.trim().lowercase(Locale.ROOT).replace(PUNCT_AND_SPACE, "")

        fun buildCacheKey(normTitle: String, year: Int?, kind: MediaKind): String =
            "$normTitle|${year ?: ""}|${kind.name}"

        fun isKindCompatible(sourceKind: MediaKind, candidateKind: MediaKind): Boolean = when (sourceKind) {
            MediaKind.MOVIE -> candidateKind == MediaKind.MOVIE
            MediaKind.SERIES, MediaKind.ANIME, MediaKind.VARIETY -> candidateKind == MediaKind.SERIES
            MediaKind.DOCUMENTARY -> candidateKind == MediaKind.MOVIE || candidateKind == MediaKind.SERIES
        }

        /**
         * High-confidence match gate (Appendix §5):
         * 1) Normalized cleaned title must match candidate title or originalTitle exactly.
         * 2) If source has a year, candidate year must match exactly; otherwise media kind must match.
         */
        fun isHighConfidenceMatch(
            normSourceTitle: String,
            sourceYear: Int?,
            sourceKind: MediaKind,
            candidate: MediaItem
        ): Boolean {
            if (normSourceTitle.isEmpty()) return false
            val titleExact = normalizeTitle(candidate.title) == normSourceTitle ||
                (candidate.originalTitle.isNotBlank() && normalizeTitle(candidate.originalTitle) == normSourceTitle)
            if (!titleExact) return false

            return if (sourceYear != null) {
                candidate.year != null && candidate.year == sourceYear
            } else {
                isKindCompatible(sourceKind, candidate.kind)
            }
        }

        fun selectHighConfidenceCandidate(
            normSourceTitle: String,
            sourceYear: Int?,
            sourceKind: MediaKind,
            candidates: List<MediaItem>
        ): MediaItem? = candidates.firstOrNull { candidate ->
            isHighConfidenceMatch(normSourceTitle, sourceYear, sourceKind, candidate)
        }

        fun isCachedMatchValid(
            normSourceTitle: String,
            sourceYear: Int?,
            cached: TmdbCacheEntity
        ): Boolean {
            if (normSourceTitle.isEmpty()) return false
            val titleExact = normalizeTitle(cached.title) == normSourceTitle ||
                (cached.originalTitle.isNotBlank() && normalizeTitle(cached.originalTitle) == normSourceTitle)
            if (!titleExact) return false
            if (sourceYear != null && cached.year != sourceYear) return false
            return true
        }
    }
}
