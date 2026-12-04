package com.reel.core.player

/**
 * Pure state machine for per-series intro/outro skipping without seek loops.
 */
class SkipIntroOutroPolicy(
    private val introSeconds: Int = 0,
    private val outroSeconds: Int = 0
) {
    private var introSkipped = false
    private var outroTriggered = false

    fun reset() {
        introSkipped = false
        outroTriggered = false
    }

    /** Returns target seek position in ms if intro should be skipped now, else null. */
    fun checkIntroSkip(positionMs: Long): Long? {
        if (introSkipped || introSeconds <= 0) return null
        val targetMs = introSeconds * 1000L
        return if (positionMs in 0L until (targetMs - 1000L)) {
            introSkipped = true
            targetMs
        } else null
    }

    /** Returns true once when playback enters the configured outro window. */
    fun checkOutroReached(positionMs: Long, durationMs: Long): Boolean {
        if (outroTriggered || outroSeconds <= 0 || durationMs <= 0L) return false
        val triggerMs = durationMs - outroSeconds * 1000L
        if (triggerMs > 0 && positionMs >= triggerMs) {
            outroTriggered = true
            return true
        }
        return false
    }
}
