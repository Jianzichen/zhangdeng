package com.reel.core.player

import android.content.Context
import android.media.audiofx.LoudnessEnhancer
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem as Media3Item
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.audio.AudioCapabilities
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import okhttp3.OkHttpClient

class ReelPlayerController(
    private val context: Context,
    private val okHttpClient: OkHttpClient
) {
    private var _exoPlayer: ExoPlayer? = null
    private var loudnessEnhancer: LoudnessEnhancer? = null
    private var activeAudioOptions: PlayerAudioOptions? = null

    val exoPlayer: ExoPlayer
        get() = _exoPlayer ?: createPlayer(emptyMap(), null).also { _exoPlayer = it }

    @OptIn(UnstableApi::class)
    private fun createPlayer(
        headers: Map<String, String>,
        audioOptions: PlayerAudioOptions?
    ): ExoPlayer {
        val uaEntry = headers.entries.firstOrNull { it.key.equals("User-Agent", ignoreCase = true) }
        val otherHeaders = headers.filterKeys { !it.equals("User-Agent", ignoreCase = true) }
        val dataSourceFactory = OkHttpDataSource.Factory(okHttpClient)
            .apply {
                uaEntry?.value?.takeIf(String::isNotBlank)?.let { setUserAgent(it) }
                if (otherHeaders.isNotEmpty()) setDefaultRequestProperties(otherHeaders)
            }

        // Preserve exact existing phone behavior when audioOptions == null
        if (audioOptions == null) {
            return ExoPlayer.Builder(context)
                .setMediaSourceFactory(DefaultMediaSourceFactory(dataSourceFactory))
                .build()
        }

        val audioAttributes = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
            .build()

        val renderersFactory = object : DefaultRenderersFactory(context) {
            override fun buildAudioSink(
                context: Context,
                enableFloatOutput: Boolean,
                enableAudioTrackPlaybackParams: Boolean
            ): AudioSink {
                val builder = DefaultAudioSink.Builder(context)
                    .setEnableFloatOutput(enableFloatOutput)
                    .setEnableAudioTrackPlaybackParams(enableAudioTrackPlaybackParams)
                if (!audioOptions.passthroughEnabled) {
                    builder.setAudioCapabilities(AudioCapabilities.DEFAULT_AUDIO_CAPABILITIES)
                }
                return builder.build()
            }
        }.setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_ON)

        return ExoPlayer.Builder(context, renderersFactory)
            .setMediaSourceFactory(DefaultMediaSourceFactory(dataSourceFactory))
            .setAudioAttributes(audioAttributes, true)
            .build()
    }

    fun configureAudioOptions(options: PlayerAudioOptions?) {
        activeAudioOptions = options
    }

    @OptIn(UnstableApi::class)
    fun play(
        request: MediaRequest,
        startPositionMs: Long = 0L,
        onReady: ((firstFrameMs: Long) -> Unit)? = null,
        onError: ((PlaybackException) -> Unit)? = null
    ): ExoPlayer {
        val audioOptions = activeAudioOptions
        releaseLoudnessEnhancer()
        _exoPlayer?.release()
        val player = createPlayer(request.headers, audioOptions)
        _exoPlayer = player
        var retriedAsHls = false
        var reportedReady = false
        val startMs = android.os.SystemClock.elapsedRealtime()

        player.addListener(object : Player.Listener {
            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == Player.STATE_READY && !reportedReady) {
                    reportedReady = true
                    if (audioOptions?.voiceEnhanceEnabled == true) {
                        setVoiceEnhance(true)
                    }
                    val elapsed = (android.os.SystemClock.elapsedRealtime() - startMs).coerceAtLeast(1L)
                    onReady?.invoke(elapsed)
                }
            }

            override fun onPlayerError(error: PlaybackException) {
                // Auto-retry as HLS once when CDN omits .m3u8 extension from URL
                val isContainerError = error.errorCode == PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED ||
                    error.errorCode == PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED
                if (!retriedAsHls && isContainerError) {
                    retriedAsHls = true
                    val hlsItem = Media3Item.Builder()
                        .setUri(request.cleanUrl)
                        .setMimeType(MimeTypes.APPLICATION_M3U8)
                        .build()
                    player.setMediaItem(hlsItem)
                    if (startPositionMs > 0L) player.seekTo(startPositionMs)
                    player.playWhenReady = true
                    player.prepare()
                    return
                }
                onError?.invoke(error)
            }
        })

        val itemBuilder = Media3Item.Builder().setUri(request.cleanUrl)
        if (request.cleanUrl.contains("m3u8", ignoreCase = true)) {
            itemBuilder.setMimeType(MimeTypes.APPLICATION_M3U8)
        }
        player.setMediaItem(itemBuilder.build())
        if (startPositionMs > 0L) player.seekTo(startPositionMs)
        player.playWhenReady = true
        player.prepare()
        return player
    }

    fun setSpeed(speed: Float) {
        _exoPlayer?.setPlaybackSpeed(speed)
    }

    fun togglePlayPause(): Boolean {
        val p = _exoPlayer ?: return false
        if (p.isPlaying) p.pause() else p.play()
        return p.isPlaying
    }

    fun seekTo(positionMs: Long) {
        _exoPlayer?.seekTo(positionMs.coerceAtLeast(0L))
    }

    fun currentPositionMs(): Long = _exoPlayer?.currentPosition ?: 0L
    fun durationMs(): Long = _exoPlayer?.duration?.coerceAtLeast(0L) ?: 0L

    fun isCurrentStreamLive(): Boolean {
        val p = _exoPlayer ?: return false
        return isLiveStream(
            isCurrentMediaItemLive = p.isCurrentMediaItemLive,
            isCurrentMediaItemDynamic = p.isCurrentMediaItemDynamic,
            playbackState = p.playbackState,
            durationMs = p.duration
        )
    }

    @OptIn(UnstableApi::class)
    fun setVoiceEnhance(enabled: Boolean) {
        val p = _exoPlayer ?: return
        if (!enabled) {
            releaseLoudnessEnhancer()
            return
        }
        val sessionId = p.audioSessionId
        if (sessionId == C.AUDIO_SESSION_ID_UNSET || sessionId == 0) return
        runCatching {
            releaseLoudnessEnhancer()
            loudnessEnhancer = LoudnessEnhancer(sessionId).apply {
                setTargetGain(450) // +4.5 dB dialogue lift
                this.enabled = true
            }
        }
    }

    fun getAudioTracks(): List<AudioTrackInfo> {
        val p = _exoPlayer ?: return emptyList()
        val passthrough = activeAudioOptions?.passthroughEnabled == true
        val result = mutableListOf<AudioTrackInfo>()
        p.currentTracks.groups.forEachIndexed { groupIdx, group ->
            if (group.type != C.TRACK_TYPE_AUDIO) return@forEachIndexed
            for (trackIdx in 0 until group.length) {
                val format = group.getTrackFormat(trackIdx)
                val badge = TvAudioCapabilities.formatAudioBadge(
                    mimeType = format.sampleMimeType,
                    channelCount = format.channelCount,
                    passthrough = passthrough
                )
                val lang = format.language?.takeIf { it.isNotBlank() && it != "und" }
                val label = listOfNotNull(format.label?.takeIf(String::isNotBlank), lang)
                    .joinToString(" · ")
                    .ifBlank { "音轨 ${result.size + 1}" }
                result += AudioTrackInfo(
                    groupIndex = groupIdx,
                    trackIndex = trackIdx,
                    label = label,
                    codecBadge = badge,
                    channels = format.channelCount.coerceAtLeast(0),
                    isSelected = group.isTrackSelected(trackIdx),
                    isPassthroughActive = passthrough && TvAudioCapabilities.isSurroundOrPassthroughCodec(format.sampleMimeType)
                )
            }
        }
        return result
    }

    fun selectAudioTrack(groupIndex: Int, trackIndex: Int) {
        val p = _exoPlayer ?: return
        val group = p.currentTracks.groups.getOrNull(groupIndex) ?: return
        if (trackIndex !in 0 until group.length) return
        p.trackSelectionParameters = p.trackSelectionParameters
            .buildUpon()
            .setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup, listOf(trackIndex)))
            .build()
    }

    fun currentAudioBadge(): String {
        val selected = getAudioTracks().firstOrNull { it.isSelected }
        return selected?.codecBadge.orEmpty()
    }

    private fun releaseLoudnessEnhancer() {
        runCatching { loudnessEnhancer?.release() }
        loudnessEnhancer = null
    }

    fun release() {
        releaseLoudnessEnhancer()
        _exoPlayer?.release()
        _exoPlayer = null
        activeAudioOptions = null
    }

    companion object {
        fun isLiveStream(
            isCurrentMediaItemLive: Boolean,
            isCurrentMediaItemDynamic: Boolean,
            playbackState: Int,
            durationMs: Long
        ): Boolean {
            if (playbackState != Player.STATE_READY) return false
            return isCurrentMediaItemLive ||
                isCurrentMediaItemDynamic ||
                durationMs == androidx.media3.common.C.TIME_UNSET ||
                durationMs <= 0L
        }

        @OptIn(UnstableApi::class)
        fun formatPlaybackError(err: PlaybackException): String {
            val httpErr = generateSequence(err as Throwable) { it.cause }
                .filterIsInstance<androidx.media3.datasource.HttpDataSource.InvalidResponseCodeException>()
                .firstOrNull()
            return if (httpErr != null) {
                val host = httpErr.dataSpec.uri.host.orEmpty()
                "HTTP ${httpErr.responseCode}${if (host.isNotBlank()) " · $host" else ""}"
            } else {
                err.errorCodeName
            }
        }
    }
}
