package com.reel.core.player

import android.content.Context
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.audio.AudioCapabilities

data class PlayerAudioOptions(
    val passthroughEnabled: Boolean = true,
    val voiceEnhanceEnabled: Boolean = false,
    val nightModeEnabled: Boolean = false
)

data class SubtitleTrackInfo(
    val groupIndex: Int,
    val trackIndex: Int,
    val label: String,
    val language: String,
    val isSelected: Boolean
)

data class AudioTrackInfo(
    val groupIndex: Int,
    val trackIndex: Int,
    val label: String,
    val codecBadge: String,
    val channels: Int,
    val isSelected: Boolean,
    val isPassthroughActive: Boolean
)

object TvAudioCapabilities {

    fun formatAudioBadge(
        mimeType: String?,
        channelCount: Int,
        passthrough: Boolean
    ): String {
        val channelText = when {
            channelCount >= 8 -> "7.1"
            channelCount >= 6 -> "5.1"
            channelCount == 2 -> "2.0"
            channelCount == 1 -> "1.0"
            else -> ""
        }
        val codec = when (mimeType?.lowercase()) {
            MimeTypes.AUDIO_E_AC3_JOC -> "Dolby Atmos"
            MimeTypes.AUDIO_E_AC3 -> "DD+"
            MimeTypes.AUDIO_AC3 -> "Dolby"
            MimeTypes.AUDIO_DTS, MimeTypes.AUDIO_DTS_HD, MimeTypes.AUDIO_DTS_X -> "DTS"
            MimeTypes.AUDIO_TRUEHD -> "TrueHD"
            MimeTypes.AUDIO_AAC -> "AAC"
            MimeTypes.AUDIO_FLAC -> "FLAC"
            MimeTypes.AUDIO_OPUS -> "Opus"
            else -> "音频"
        }
        val base = if (codec == "Dolby Atmos" || channelText.isBlank()) codec else "$codec $channelText"
        return if (passthrough && isSurroundOrPassthroughCodec(mimeType)) "$base · 源码直通" else base
    }

    fun isSurroundOrPassthroughCodec(mimeType: String?): Boolean {
        return when (mimeType?.lowercase()) {
            MimeTypes.AUDIO_AC3,
            MimeTypes.AUDIO_E_AC3,
            MimeTypes.AUDIO_E_AC3_JOC,
            MimeTypes.AUDIO_DTS,
            MimeTypes.AUDIO_DTS_HD,
            MimeTypes.AUDIO_DTS_X,
            MimeTypes.AUDIO_TRUEHD -> true
            else -> false
        }
    }

    @OptIn(UnstableApi::class)
    fun describeDeviceCapabilities(context: Context): String {
        val attrs = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
            .build()
        val caps = runCatching {
            AudioCapabilities.getCapabilities(context, attrs, null)
        }.getOrNull() ?: return "PCM 立体声"

        val supported = buildList {
            if (caps.supportsEncoding(C.ENCODING_E_AC3_JOC)) add("Dolby Atmos")
            if (caps.supportsEncoding(C.ENCODING_E_AC3)) add("DD+ (E-AC-3)")
            if (caps.supportsEncoding(C.ENCODING_AC3)) add("Dolby (AC-3)")
            if (caps.supportsEncoding(C.ENCODING_DTS) || caps.supportsEncoding(C.ENCODING_DTS_HD)) add("DTS")
            if (caps.supportsEncoding(C.ENCODING_DOLBY_TRUEHD)) add("TrueHD")
        }
        return if (supported.isEmpty()) {
            "PCM 立体声（最大 ${caps.maxChannelCount} 声道）"
        } else {
            supported.joinToString(" / ") + "（最大 ${caps.maxChannelCount} 声道）"
        }
    }
}
