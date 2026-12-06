package com.reel.core.player

import androidx.media3.common.MimeTypes
import org.junit.Assert.assertEquals
import org.junit.Test

class TvAudioCapabilitiesTest {

    @Test
    fun formatAudioBadge_formatsSurroundAndPassthroughCorrectly() {
        assertEquals(
            "Dolby Atmos · 源码直通",
            TvAudioCapabilities.formatAudioBadge(MimeTypes.AUDIO_E_AC3_JOC, 6, passthrough = true)
        )
        assertEquals(
            "DD+ 5.1 · 源码直通",
            TvAudioCapabilities.formatAudioBadge(MimeTypes.AUDIO_E_AC3, 6, passthrough = true)
        )
        assertEquals(
            "Dolby 5.1",
            TvAudioCapabilities.formatAudioBadge(MimeTypes.AUDIO_AC3, 6, passthrough = false)
        )
        assertEquals(
            "DTS 5.1 · 源码直通",
            TvAudioCapabilities.formatAudioBadge(MimeTypes.AUDIO_DTS, 6, passthrough = true)
        )
        assertEquals(
            "AAC 2.0",
            TvAudioCapabilities.formatAudioBadge(MimeTypes.AUDIO_AAC, 2, passthrough = true)
        )
    }
}
