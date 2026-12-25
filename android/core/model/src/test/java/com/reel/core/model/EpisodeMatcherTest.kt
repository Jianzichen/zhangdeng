package com.reel.core.model

import org.junit.Assert.assertEquals
import org.junit.Test

class EpisodeMatcherTest {

    private val eps = listOf(
        Episode(index = 1, name = "第01集", playUrl = "https://example.com/1.m3u8"),
        Episode(index = 2, name = "第02集", playUrl = "https://example.com/2.m3u8"),
        Episode(index = 3, name = "第03集", playUrl = "https://example.com/3.m3u8")
    )

    @Test
    fun resolveResumeIndex_prefersExactNameOverIndex() {
        // Provider Episode.index is 1-based while WatchHistory.episodeIndex is 0-based
        assertEquals(2, EpisodeMatcher.resolveResumeIndex(eps, "第03集", 1))
        assertEquals(1, EpisodeMatcher.resolveResumeIndex(eps, "第02集", 0))
    }

    @Test
    fun resolveResumeIndex_fallsBackToZeroBasedIndexWhenNameBlankOrMissing() {
        assertEquals(1, EpisodeMatcher.resolveResumeIndex(eps, "", 1))
        assertEquals(2, EpisodeMatcher.resolveResumeIndex(eps, "不存在的集数", 2))
        assertEquals(0, EpisodeMatcher.resolveResumeIndex(eps, null, null))
        assertEquals(0, EpisodeMatcher.resolveResumeIndex(eps, "", 99))
        assertEquals(-1, EpisodeMatcher.resolveResumeIndex(emptyList(), "第01集", 0))
    }

    @Test
    fun indexOfEpisode_mapsOneBasedEpisodeToZeroBasedIndex() {
        assertEquals(0, EpisodeMatcher.indexOfEpisode(eps, eps[0]))
        assertEquals(1, EpisodeMatcher.indexOfEpisode(eps, eps[1]))
        assertEquals(2, EpisodeMatcher.indexOfEpisode(eps, eps[2]))
    }
}
