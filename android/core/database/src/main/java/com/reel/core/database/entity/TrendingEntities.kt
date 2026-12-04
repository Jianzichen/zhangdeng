package com.reel.core.database.entity

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "trending_snapshots",
    indices = [Index("isActive"), Index("fetchedAt")]
)
data class TrendingSnapshotEntity(
    @PrimaryKey val snapshotId: String,
    val fetchedAt: Long,
    val sourceSummary: String,
    val isActive: Boolean
)

@Entity(
    tableName = "trending_match_records",
    primaryKeys = ["snapshotId", "dedupKey"],
    indices = [
        Index(value = ["snapshotId", "kind", "trendScore"]),
        Index("matchedMergeKey")
    ]
)
data class TrendingMatchRecordEntity(
    val snapshotId: String,
    val dedupKey: String,
    val kind: String, // TV / MOVIE
    val cleanTitle: String,
    val normTitle: String,
    val year: Int?,
    val yearProvenance: String = "", // PLATFORM_SELF / MERGED_INHERITED / TMDB_EXACT / UNIQUE_CANDIDATE / NONE
    val trendScore: Int,
    val platformCount: Int,
    val bestRank: Int,
    val platformsJson: String,
    val badgeText: String,
    val matchStatus: String, // PENDING / MATCHED / UNMATCHED / REJECTED
    val matchedMergeKey: String?,
    val rejectReason: String = "",
    val updatedAt: Long
)
