package com.reel.core.metadata

import com.reel.core.database.entity.TmdbCacheEntity
import com.reel.core.model.ExternalRatings
import com.reel.core.model.MediaItem
import com.reel.core.model.MediaKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MetadataEnricherTest {

    @Test
    fun `rejects same-name different-year movie (prevents wrong poster swap)`() {
        val cleaned = TitleCleaner.clean("重生 (2024) 1080P")
        val normTitle = MetadataEnricher.normalizeTitle(cleaned.title)

        // TMDB returns 2020 TV series "重生" and 2016 movie "重生之门" — neither matches 2024 exact year
        val candidates = listOf(
            MediaItem(
                id = "tmdb:1001",
                tmdbId = 1001,
                title = "重生",
                year = 2020,
                kind = MediaKind.SERIES,
                posterUrl = "https://image.tmdb.org/t/p/w500/wrong_2020.jpg"
            ),
            MediaItem(
                id = "tmdb:1002",
                tmdbId = 1002,
                title = "重生之门",
                year = 2024,
                kind = MediaKind.MOVIE,
                posterUrl = "https://image.tmdb.org/t/p/w500/wrong_subtitle.jpg"
            )
        )

        val selected = MetadataEnricher.selectHighConfidenceCandidate(
            normSourceTitle = normTitle,
            sourceYear = 2024,
            sourceKind = MediaKind.MOVIE,
            candidates = candidates
        )
        assertNull("Same-name wrong-year or fuzzy-title candidates must be rejected", selected)
    }

    @Test
    fun `accepts exact title + exact year candidate even when not first in TMDB list`() {
        val cleaned = TitleCleaner.clean("重生 2024 HD")
        val normTitle = MetadataEnricher.normalizeTitle(cleaned.title)

        val candidates = listOf(
            MediaItem(
                id = "tmdb:1001",
                tmdbId = 1001,
                title = "重生",
                year = 2020,
                kind = MediaKind.SERIES,
                posterUrl = "https://image.tmdb.org/t/p/w500/wrong_2020.jpg"
            ),
            MediaItem(
                id = "tmdb:2024",
                tmdbId = 2024,
                title = "重生",
                year = 2024,
                kind = MediaKind.MOVIE,
                posterUrl = "https://image.tmdb.org/t/p/w500/right_2024.jpg",
                externalRatings = ExternalRatings(tmdb = 7.4)
            )
        )

        val selected = MetadataEnricher.selectHighConfidenceCandidate(
            normSourceTitle = normTitle,
            sourceYear = cleaned.year,
            sourceKind = MediaKind.MOVIE,
            candidates = candidates
        )
        assertEquals(2024, selected?.tmdbId)
        assertEquals("https://image.tmdb.org/t/p/w500/right_2024.jpg", selected?.posterUrl)
    }

    @Test
    fun `when source has no year, requires exact title AND compatible media kind`() {
        val normTitle = MetadataEnricher.normalizeTitle("无间道")

        val movieOnlyCandidates = listOf(
            MediaItem(
                id = "tmdb:10775",
                tmdbId = 10775,
                title = "无间道",
                year = 2002,
                kind = MediaKind.MOVIE,
                posterUrl = "https://image.tmdb.org/t/p/w500/movie_2002.jpg"
            )
        )

        // Source is a TV series without year -> must reject MOVIE candidate
        val rejectedForSeries = MetadataEnricher.selectHighConfidenceCandidate(
            normSourceTitle = normTitle,
            sourceYear = null,
            sourceKind = MediaKind.SERIES,
            candidates = movieOnlyCandidates
        )
        assertNull("SERIES without year must not match MOVIE candidate", rejectedForSeries)

        // Source is a MOVIE without year -> accepts exact MOVIE candidate
        val acceptedForMovie = MetadataEnricher.selectHighConfidenceCandidate(
            normSourceTitle = normTitle,
            sourceYear = null,
            sourceKind = MediaKind.MOVIE,
            candidates = movieOnlyCandidates
        )
        assertEquals(10775, acceptedForMovie?.tmdbId)
    }

    @Test
    fun `cacheKey isolates by MediaKind and validates stale cache entries`() {
        val norm = MetadataEnricher.normalizeTitle("无间道")
        val movieKey = MetadataEnricher.buildCacheKey(norm, null, MediaKind.MOVIE)
        val seriesKey = MetadataEnricher.buildCacheKey(norm, null, MediaKind.SERIES)
        assertTrue(movieKey != seriesKey)

        val dirtyCache = TmdbCacheEntity(
            cacheKey = movieKey,
            tmdbId = 999,
            title = "无间道3：终极无间",
            originalTitle = "Infernal Affairs III",
            year = 2003,
            posterUrl = "https://image.tmdb.org/t/p/w500/dirty.jpg",
            backdropUrl = null,
            synopsis = "",
            rating = 7.5,
            genresCsv = "",
            cachedAt = System.currentTimeMillis()
        )
        assertFalse(MetadataEnricher.isCachedMatchValid(norm, 2002, dirtyCache))
        assertFalse(MetadataEnricher.isCachedMatchValid(norm, null, dirtyCache))
    }
}
