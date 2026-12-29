package com.reel.phone.ui.home

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin

/**
 * Zero-asset cinema PCM sound synthesizer for the Blind-Box film-reel draw:
 * - 3 warm subtle woody mechanical projector-reel ticks (ascending pitch tension as reel slows)
 * - 1 warm golden major-9th bell/harp reveal chime on lock-in
 * Respects device silent ringer mode and releases all tracks safely on dispose.
 */
class BlindBoxSoundEffects(context: Context) {

    private val audioManager: AudioManager? =
        runCatching { context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager }.getOrNull()

    private val tickTracks: List<AudioTrack?> = listOf(
        createStaticTrack(synthesizeTick(freqHz = 420.0, durationMs = 24, gain = 0.22)),
        createStaticTrack(synthesizeTick(freqHz = 560.0, durationMs = 24, gain = 0.24)),
        createStaticTrack(synthesizeTick(freqHz = 720.0, durationMs = 26, gain = 0.26))
    )

    private val revealTrack: AudioTrack? = createStaticTrack(synthesizeRevealChime())

    @Volatile
    private var released = false

    fun playTick(progressFraction: Float) {
        if (released || isSilentMode()) return
        val idx = when {
            progressFraction < 0.45f -> 0
            progressFraction < 0.8f -> 1
            else -> 2
        }
        replayTrack(tickTracks.getOrNull(idx))
    }

    fun playRevealChime() {
        if (released || isSilentMode()) return
        replayTrack(revealTrack)
    }

    fun release() {
        released = true
        tickTracks.forEach { t ->
            runCatching {
                t?.stop()
                t?.release()
            }
        }
        runCatching {
            revealTrack?.stop()
            revealTrack?.release()
        }
    }

    private fun isSilentMode(): Boolean =
        runCatching {
            audioManager?.ringerMode?.let {
                it == AudioManager.RINGER_MODE_SILENT || it == AudioManager.RINGER_MODE_VIBRATE
            } == true
        }.getOrDefault(false)

    private fun replayTrack(track: AudioTrack?) {
        if (released || track == null || track.state != AudioTrack.STATE_INITIALIZED) return
        runCatching {
            if (track.playState != AudioTrack.PLAYSTATE_STOPPED) {
                track.stop()
            }
            track.reloadStaticData()
            track.play()
        }
    }

    private fun createStaticTrack(samples: ShortArray): AudioTrack? = runCatching {
        val byteCount = samples.size * 2
        val attrs = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()
        val format = AudioFormat.Builder()
            .setSampleRate(SAMPLE_RATE)
            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
            .build()
        AudioTrack.Builder()
            .setAudioAttributes(attrs)
            .setAudioFormat(format)
            .setBufferSizeInBytes(byteCount)
            .setTransferMode(AudioTrack.MODE_STATIC)
            .build()
            .apply {
                write(samples, 0, samples.size)
            }
    }.getOrNull()

    private fun synthesizeTick(freqHz: Double, durationMs: Int, gain: Double): ShortArray {
        val count = (SAMPLE_RATE * durationMs) / 1000
        val out = ShortArray(count)
        for (i in 0 until count) {
            val t = i.toDouble() / SAMPLE_RATE
            val env = exp(-t * 170.0)
            // Fundamental + soft woody 2nd harmonic
            val wave = sin(2.0 * PI * freqHz * t) * 0.72 + sin(2.0 * PI * freqHz * 1.9 * t) * 0.28
            out[i] = (wave * env * gain * Short.MAX_VALUE).toInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
        }
        return out
    }

    private fun synthesizeRevealChime(): ShortArray {
        val durationMs = 520
        val count = (SAMPLE_RATE * durationMs) / 1000
        val out = ShortArray(count)
        // Warm golden C major 9 chord
        val freqs = doubleArrayOf(523.25, 659.25, 783.99, 1174.66)
        val amps = doubleArrayOf(0.32, 0.25, 0.22, 0.16)
        for (i in 0 until count) {
            val t = i.toDouble() / SAMPLE_RATE
            val attack = (t / 0.012).coerceIn(0.0, 1.0)
            val decay = exp(-t * 5.2)
            var sum = 0.0
            for (k in freqs.indices) {
                val staggerStart = k * 0.028
                if (t >= staggerStart) {
                    val localT = t - staggerStart
                    val localEnv = (localT / 0.010).coerceIn(0.0, 1.0) * exp(-localT * 5.4)
                    sum += sin(2.0 * PI * freqs[k] * localT) * amps[k] * localEnv
                }
            }
            val v = sum * attack * decay * 0.75 + sum * 0.25
            out[i] = (v * Short.MAX_VALUE * 0.55).toInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
        }
        return out
    }

    companion object {
        private const val SAMPLE_RATE = 44100
    }
}
