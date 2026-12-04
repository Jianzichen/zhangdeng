package com.reel.core.model

import kotlinx.serialization.Serializable

@Serializable
data class LiveChannel(
    val id: String,
    val number: Int,
    val name: String,
    val group: String,
    val streams: List<String>,
    val logoUrl: String? = null
)

@Serializable
data class EpgProgram(
    val channelName: String,
    val title: String,
    val startEpochMs: Long,
    val endEpochMs: Long
) {
    fun progressAt(nowEpochMs: Long): Float {
        val total = (endEpochMs - startEpochMs).coerceAtLeast(1L)
        return ((nowEpochMs - startEpochMs).toFloat() / total.toFloat()).coerceIn(0f, 1f)
    }
}

data class ChannelEpg(
    val channelName: String,
    val current: EpgProgram?,
    val next: EpgProgram?,
    val allToday: List<EpgProgram> = emptyList()
)
