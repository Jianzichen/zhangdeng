package com.reel.core.model

import kotlinx.serialization.Serializable

@Serializable
enum class RouteType {
    DIRECT,
    PARSE,
    CLOUD_DRIVE
}

@Serializable
enum class PlayabilityStatus {
    UNCHECKED,
    PASSED,
    FAILED
}

data class CloudDriveRule(
    val provider: String,
    val displayName: String,
    val hostPatterns: List<String>,
    val keywordPatterns: List<String> = emptyList()
)

data class RouteClassification(
    val type: RouteType,
    val cloudProvider: String? = null,
    val cloudDisplayName: String? = null
)

@Serializable
enum class ContentKind(val label: String, val hotListEligible: Boolean) {
    MOVIE("电影", true),
    TV("电视剧", true),
    ANIME("动漫", true),
    VARIETY("综艺", true),
    DOCUMENTARY("纪录片", true),
    SHORT_DRAMA("短剧/漫剧", false),
    MUSIC("音乐", false),
    SPORTS("体育", false),
    KIDS("少儿", false),
    AUDIO("听书", false),
    LIFESTYLE("生活", false),
    OTHER_NON_VIDEO("其他非影视", false),
    UNKNOWN("未分类", false);

    companion object {
        val HOT_LIST_ELIGIBLE_NAMES: List<String> = entries.filter { it.hotListEligible }.map { it.name }

        fun fromNameOrUnknown(raw: String?): ContentKind =
            entries.firstOrNull { it.name == raw } ?: UNKNOWN
    }
}

@Serializable
enum class ContentKindSignal(val label: String) {
    TMDB("TMDB类型"),
    ITEM_CATEGORY("条目分类"),
    SITE_VERTICAL("站点垂类"),
    UNKNOWN("信号不足")
}

data class HomeFilterStats(
    val totalFilms: Int = 0,
    val eligibleFilms: Int = 0,
    val shortDramaFilms: Int = 0,
    val filteredBreakdown: Map<ContentKind, Int> = emptyMap()
) {
    val filteredNonVideoCount: Int
        get() = filteredBreakdown.entries
            .filter { !it.key.hotListEligible && it.key != ContentKind.SHORT_DRAMA }
            .sumOf { it.value }

    fun summaryText(): String {
        val total = filteredNonVideoCount
        if (total <= 0) return ""
        val music = filteredBreakdown[ContentKind.MUSIC] ?: 0
        val sports = filteredBreakdown[ContentKind.SPORTS] ?: 0
        val kids = filteredBreakdown[ContentKind.KIDS] ?: 0
        val audio = filteredBreakdown[ContentKind.AUDIO] ?: 0
        val other = total - music - sports - kids - audio
        val parts = buildList {
            if (music > 0) add("音乐 $music")
            if (sports > 0) add("体育 $sports")
            if (kids > 0) add("少儿 $kids")
            if (audio > 0) add("听书 $audio")
            if (other > 0) add("其他 $other")
        }
        return if (parts.isNotEmpty()) {
            "已过滤非影视 $total 条（${parts.joinToString(" / ")}）"
        } else {
            "已过滤非影视 $total 条"
        }
    }
}

data class HomeSectionPref(
    val id: String,
    val title: String,
    val enabled: Boolean = true
)

object HomeSectionDefaults {
    val DEFAULT_SECTIONS: List<HomeSectionPref> = listOf(
        HomeSectionPref("hot_dramas", "热播剧集", true),
        HomeSectionPref("hot_movies", "热播电影", true),
        HomeSectionPref("cat_国产剧", "国产剧", true),
        HomeSectionPref("cat_国产电影", "国产电影", true),
        HomeSectionPref("cat_综艺", "综艺", true),
        HomeSectionPref("cat_海外影视", "海外影视", true),
        HomeSectionPref("anime", "动漫专区", true),
        HomeSectionPref("kids", "少儿专区", true),
        HomeSectionPref("global_trending", "全球热门", true)
    )
}

data class HomeSections(
    val hotList: List<MediaItem> = emptyList(),
    val hotDramas: List<TrendingCardItem> = emptyList(),
    val hotMovies: List<TrendingCardItem> = emptyList(),
    val hotAnimes: List<TrendingCardItem> = emptyList(),
    val hotKids: List<TrendingCardItem> = emptyList(),
    val hotListMode: String = "LOCAL_FALLBACK", // TRENDING_FRESH / TRENDING_STALE / LOCAL_FALLBACK
    val hotListFallbackReason: String = "",
    val categoryChannels: List<HomeCategoryShelf> = emptyList(),
    val animeShelf: List<MediaItem> = emptyList(),
    val shortDramaShelf: List<MediaItem> = emptyList(),
    val globalTrending: List<MediaItem> = emptyList(),
    val hasSource: Boolean = false,
    val activeConfigId: String? = null,
    val supportedSiteCount: Int = 0,
    val unsupportedSiteCount: Int = 0,
    val filterStats: HomeFilterStats = HomeFilterStats(),
    val statusNote: String? = null
)
