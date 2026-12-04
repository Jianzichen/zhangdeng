package com.reel.core.model

import org.junit.Assert.assertEquals
import org.junit.Test

class MediaModelsTest {

    @Test
    fun formattedDuration_handlesMovieAndSeries() {
        val movie = MediaItem(id = "mood", title = "花样年华", runtimeMinutes = 98)
        val series = MediaItem(id = "blossoms", title = "繁花", kind = MediaKind.SERIES, totalEpisodes = 30, runtimeMinutes = 45)
        assertEquals("98 分钟", movie.formattedDuration())
        assertEquals("30 集", series.formattedDuration())
    }

    @Test
    fun remainingText_formatsMinutesAndHours() {
        val shortLeft = WatchHistory(
            mediaId = "1", title = "繁花", siteKey = "s", siteName = "量子", vodId = "v",
            positionMs = 22 * 60_000L, durationMs = 45 * 60_000L
        )
        val longLeft = WatchHistory(
            mediaId = "2", title = "沙丘", siteKey = "s", siteName = "量子", vodId = "v",
            positionMs = 94 * 60_000L, durationMs = 166 * 60_000L
        )
        assertEquals("剩 23 分钟", shortLeft.remainingText())
        assertEquals("剩 1 小时 12 分", longLeft.remainingText())
    }
}
