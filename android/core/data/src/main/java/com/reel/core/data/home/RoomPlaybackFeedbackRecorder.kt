package com.reel.core.data.home

import com.reel.core.database.dao.PlayabilityDao
import com.reel.core.database.entity.PlayabilityRecordEntity
import com.reel.core.model.PlayabilityStatus
import com.reel.core.player.PlaybackFeedbackRecorder
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class RoomPlaybackFeedbackRecorder @Inject constructor(
    private val playabilityDao: PlayabilityDao,
    private val homeAggregator: HomeAggregator
) : PlaybackFeedbackRecorder {

    override suspend fun onPlaybackSucceeded(mediaKey: String, siteKey: String, firstFrameMs: Long) {
        if (mediaKey.isBlank() || siteKey.isBlank()) return
        val now = System.currentTimeMillis()
        val existing = playabilityDao.get(mediaKey, siteKey)
        playabilityDao.upsert(
            PlayabilityRecordEntity(
                mergeKey = mediaKey,
                siteKey = siteKey,
                lastCheckedAt = now,
                checkStatus = PlayabilityStatus.PASSED.name,
                latencyMs = firstFrameMs.toInt(),
                playSuccessCount = (existing?.playSuccessCount ?: 0) + 1,
                playFailCount = existing?.playFailCount ?: 0,
                lastFailAt = existing?.lastFailAt ?: 0L
            )
        )
        runCatching { homeAggregator.rebuildAggregatedFilmsFromCache(now) }
    }

    override suspend fun onPlaybackFailed(mediaKey: String, siteKey: String, reason: String) {
        if (mediaKey.isBlank() || siteKey.isBlank()) return
        val now = System.currentTimeMillis()
        val existing = playabilityDao.get(mediaKey, siteKey)
        playabilityDao.upsert(
            PlayabilityRecordEntity(
                mergeKey = mediaKey,
                siteKey = siteKey,
                lastCheckedAt = existing?.lastCheckedAt ?: now,
                checkStatus = PlayabilityStatus.FAILED.name,
                latencyMs = existing?.latencyMs,
                playSuccessCount = existing?.playSuccessCount ?: 0,
                playFailCount = (existing?.playFailCount ?: 0) + 1,
                lastFailAt = now
            )
        )
        runCatching { homeAggregator.rebuildAggregatedFilmsFromCache(now) }
    }
}
