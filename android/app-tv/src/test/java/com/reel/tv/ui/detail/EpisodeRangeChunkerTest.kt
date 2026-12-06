package com.reel.tv.ui.detail

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class EpisodeRangeChunkerTest {

    @Test
    fun chunk_splitsEpisodeIndicesCorrectly() {
        assertTrue(EpisodeRangeChunker.chunk(0).isEmpty())
        assertEquals(listOf(0..11), EpisodeRangeChunker.chunk(12, 20))
        assertEquals(listOf(0..19, 20..39, 40..45), EpisodeRangeChunker.chunk(46, 20))
        assertEquals("1-20", EpisodeRangeChunker.formatLabel(0..19))
        assertEquals("41-46", EpisodeRangeChunker.formatLabel(40..45))
    }
}
