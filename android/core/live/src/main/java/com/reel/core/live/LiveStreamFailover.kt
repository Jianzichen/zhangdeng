package com.reel.core.live

import com.reel.core.model.LiveChannel

class LiveStreamFailover(private val channel: LiveChannel) {
    private var currentIndex = 0

    fun currentStream(): String? = channel.streams.getOrNull(currentIndex)

    fun currentStreamNumber(): Int = currentIndex + 1

    fun totalStreams(): Int = channel.streams.size

    /** Advances to next backup stream on playback failure. Returns null if all streams failed. */
    fun nextBackup(): String? {
        currentIndex++
        return channel.streams.getOrNull(currentIndex)
    }
}
