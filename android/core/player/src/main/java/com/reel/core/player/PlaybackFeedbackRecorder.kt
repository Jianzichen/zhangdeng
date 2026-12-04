package com.reel.core.player

/**
 * Feedback write-back contract from :core:player to :core:database (Appendix §3).
 */
interface PlaybackFeedbackRecorder {
    suspend fun onPlaybackSucceeded(mediaKey: String, siteKey: String, firstFrameMs: Long)
    suspend fun onPlaybackFailed(mediaKey: String, siteKey: String, reason: String)
}
