package com.reel.core.model

import kotlinx.serialization.Serializable

@Serializable
enum class TrendingPlatform(val label: String) {
    IQIYI("爱奇艺"),
    TENCENT("腾讯"),
    YOUKU("优酷")
}

@Serializable
enum class TrendingKind(val label: String) {
    TV("热播剧集"),
    MOVIE("热播电影"),
    ANIME("热播动漫"),
    KIDS("少儿专区")
}

@Serializable
enum class TrendingMatchStatus {
    PENDING,
    MATCHED,
    UNMATCHED,
    REJECTED
}

@Serializable
enum class TrendingYearProvenance(val label: String) {
    PLATFORM_SELF("榜单自带年份"),
    MERGED_INHERITED("合并继承年份"),
    TMDB_EXACT("TMDB精确匹配年份"),
    UNIQUE_CANDIDATE("无年份唯一候选接受"),
    NONE("无年份")
}

@Serializable
data class TrendingPlatformRank(
    val platform: TrendingPlatform,
    val rank: Int,
    val rawTitle: String,
    val year: Int? = null
)

@Serializable
data class RawTrendingEntry(
    val platform: TrendingPlatform,
    val kind: TrendingKind,
    val rank: Int,
    val rawTitle: String,
    val year: Int? = null,
    val posterUrl: String? = null,
    val meta: String = ""
)

@Serializable
data class FrozenTrendingSnapshot(
    val snapshotId: String,
    val fetchedAt: Long,
    val entries: List<RawTrendingEntry>
)

data class MergedTrendingItem(
    val dedupKey: String,
    val kind: TrendingKind,
    val cleanTitle: String,
    val normTitle: String,
    val year: Int?,
    val yearProvenance: TrendingYearProvenance,
    val trendScore: Int,
    val platformCount: Int,
    val bestRank: Int,
    val platforms: List<TrendingPlatformRank>,
    val badgeText: String
)

data class TrendingCardItem(
    val media: MediaItem,
    val badgeText: String,
    val trendScore: Int = 0,
    val platformCount: Int = 0,
    val bestRank: Int = 0
)
