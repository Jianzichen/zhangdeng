package com.reel.core.database.entity

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(tableName = "watch_history")
data class WatchHistoryEntity(
    @PrimaryKey val mediaId: String,
    val title: String,
    val posterUrl: String?,
    val backdropUrl: String?,
    val siteKey: String,
    val siteName: String,
    val vodId: String,
    val episodeIndex: Int?,
    val episodeName: String,
    val positionMs: Long,
    val durationMs: Long,
    val updatedAt: Long,
    val routeFlag: String = "",
    val rawPlayUrl: String = ""
)

@Entity(tableName = "skip_config")
data class SkipConfigEntity(
    @PrimaryKey val mediaKey: String,
    val introSeconds: Int,
    val outroSeconds: Int
)

@Entity(tableName = "diary_entries", indices = [Index("mediaId"), Index("watchedDate")])
data class DiaryEntryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val mediaId: String,
    val title: String,
    val year: Int?,
    val posterUrl: String?,
    val watchedDate: String,
    val rating: Float,
    val note: String,
    val runtimeMinutes: Int = 110,
    val createdAt: Long
)

@Entity(tableName = "watchlist")
data class WatchlistEntity(
    @PrimaryKey val mediaId: String,
    val title: String,
    val year: Int?,
    val posterUrl: String?,
    val addedAt: Long,
    val kind: String = "SERIES",
    val lastKnownRemarks: String = "",
    val latestRemarks: String = "",
    val hasUpdate: Boolean = false
)

@Entity(tableName = "custom_lists")
data class CustomListEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val name: String,
    val createdAt: Long
)

@Entity(
    tableName = "custom_list_items",
    primaryKeys = ["listId", "mediaId"]
)
data class CustomListItemEntity(
    val listId: Long,
    val mediaId: String,
    val title: String,
    val posterUrl: String?,
    val addedAt: Long
)

@Entity(tableName = "tmdb_cache")
data class TmdbCacheEntity(
    @PrimaryKey val cacheKey: String,
    val tmdbId: Int,
    val title: String,
    val originalTitle: String,
    val year: Int?,
    val posterUrl: String?,
    val backdropUrl: String?,
    val synopsis: String,
    val rating: Double?,
    val genresCsv: String,
    val cachedAt: Long
)

@Entity(tableName = "source_configs")
data class SourceConfigEntity(
    @PrimaryKey val id: String,
    val name: String,
    val url: String,
    val rawJson: String,
    val siteCount: Int,
    val liveCount: Int,
    val isActive: Boolean,
    val updatedAt: Long
)

@Entity(tableName = "live_sources")
data class LiveSourceEntity(
    @PrimaryKey val id: String,
    val name: String,
    val urlOrFilePath: String,
    val epgUrl: String = "",
    val isLocalFile: Boolean = false,
    val updatedAt: Long
)
