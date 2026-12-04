package com.reel.core.database.entity

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "aggregated_films",
    indices = [
        Index("rankScore"),
        Index("hotScore"),
        Index("unifiedCategory"),
        Index("isShortDrama"),
        Index("contentKind")
    ]
)
data class AggregatedFilmEntity(
    @PrimaryKey val mergeKey: String,
    val title: String,
    val year: Int?,
    val season: Int?,
    val kind: String, // MOVIE / SERIES / VARIETY / ANIME / DOCUMENTARY
    val isShortDrama: Boolean,
    val unifiedCategory: String, // 国产剧 / 国产电影 / 综艺 / 动漫 / 海外影视 / 短剧漫剧
    val region: String,
    val posterUrl: String?,
    val posterReferer: String?,
    val backdropUrl: String?,
    val tmdbId: Int?,
    val tmdbRating: Double?,
    val synopsis: String,
    val latestRemarks: String,
    val isCloudOnly: Boolean,
    val playableSourceCount: Int,
    val hotScore: Double,
    val playConfidence: Double,
    val rankScore: Double,
    val updatedAt: Long,
    val contentKind: String = "UNKNOWN",
    val contentKindSignal: String = "UNKNOWN",
    val contentKindReason: String = "",
    val firstSeenAt: Long = 0L,
    val remarksChangedAt: Long = 0L,
    val scoreBreakdown: String = ""
)

@Entity(
    tableName = "source_entries",
    primaryKeys = ["mergeKey", "siteKey", "vodId"],
    indices = [Index("siteKey"), Index("mergeKey")]
)
data class SourceEntryEntity(
    val mergeKey: String,
    val siteKey: String,
    val siteName: String,
    val vodId: String,
    val rawTitle: String,
    val rawPosterUrl: String?,
    val posterReferer: String?,
    val sourceHits: Long,
    val remarks: String,
    val rawCategory: String,
    val region: String,
    val year: Int?,
    val updatedAt: Long
)

@Entity(
    tableName = "route_entries",
    primaryKeys = ["siteKey", "vodId", "routeIndex"],
    indices = [Index("mergeKey"), Index("routeType")]
)
data class RouteEntryEntity(
    val mergeKey: String,
    val siteKey: String,
    val siteName: String,
    val vodId: String,
    val routeIndex: Int,
    val flag: String,
    val routeType: String, // DIRECT / PARSE / CLOUD_DRIVE
    val cloudProvider: String?,
    val cloudDisplayName: String?,
    val sampleUrl: String,
    val episodesJson: String,
    val shareAlive: Boolean?,
    val updatedAt: Long
)

@Entity(
    tableName = "playability_records",
    primaryKeys = ["mergeKey", "siteKey"],
    indices = [Index("mergeKey"), Index("lastCheckedAt")]
)
data class PlayabilityRecordEntity(
    val mergeKey: String,
    val siteKey: String,
    val lastCheckedAt: Long,
    val checkStatus: String, // UNCHECKED / PASSED / FAILED
    val latencyMs: Int?,
    val playSuccessCount: Int,
    val playFailCount: Int,
    val lastFailAt: Long
)
