package com.reel.core.model

import kotlinx.serialization.Serializable

@Serializable
enum class MediaKind(val label: String) {
    MOVIE("电影"),
    SERIES("剧集"),
    VARIETY("综艺"),
    ANIME("动漫"),
    DOCUMENTARY("纪录片")
}

@Serializable
data class ExternalRatings(
    val douban: Double? = null,
    val doubanVotes: String? = null,
    val imdb: Double? = null,
    val tmdb: Double? = null
)

@Serializable
data class RatingDist(
    val fiveStar: Int = 0,
    val fourStar: Int = 0,
    val threeStar: Int = 0,
    val twoStar: Int = 0,
    val oneStar: Int = 0
) {
    fun asList(): List<Int> = listOf(fiveStar, fourStar, threeStar, twoStar, oneStar)
}

@Serializable
data class Episode(
    val index: Int,
    val name: String,
    val playUrl: String,
    val parseFlag: Boolean = false,
    val headers: Map<String, String> = emptyMap()
)

@Serializable
data class PlayRoute(
    val siteKey: String,
    val siteName: String,
    val vodId: String,
    val flag: String = "",
    val qualityTag: String = "",
    val latencyMs: Int? = null,
    val episodes: List<Episode> = emptyList(),
    val headers: Map<String, String> = emptyMap(),
    val routeType: RouteType = RouteType.DIRECT,
    val cloudProvider: String? = null,
    val cloudDisplayName: String? = null,
    val shareAlive: Boolean? = null
)

@Serializable
data class MediaItem(
    val id: String,
    val tmdbId: Int? = null,
    val title: String,
    val originalTitle: String = "",
    val year: Int? = null,
    val kind: MediaKind = MediaKind.MOVIE,
    val region: String = "",
    val director: String = "",
    val runtimeMinutes: Int? = null,
    val totalEpisodes: Int? = null,
    val genres: List<String> = emptyList(),
    val posterUrl: String? = null,
    val backdropUrl: String? = null,
    val tagline: String = "",
    val synopsis: String = "",
    val externalRatings: ExternalRatings = ExternalRatings(),
    val ratingDist: RatingDist? = null,
    val cast: List<String> = emptyList(),
    val routes: List<PlayRoute> = emptyList(),
    val remarks: String = "",
    val sourceHits: Long = 0L,
    val rawCategory: String = "",
    val posterReferer: String? = null,
    val isCloudOnly: Boolean = false,
    val isShortDrama: Boolean = false
) {
    fun formattedDuration(): String = when {
        totalEpisodes != null && totalEpisodes > 0 -> "${totalEpisodes} 集"
        runtimeMinutes != null && runtimeMinutes > 0 -> "${runtimeMinutes} 分钟"
        else -> ""
    }

    fun primaryScore(): Double? = externalRatings.douban ?: externalRatings.tmdb ?: externalRatings.imdb
}

data class EditorialCollection(
    val title: String,
    val note: String,
    val items: List<MediaItem>
)

data class HomeCategoryShelf(
    val id: String,
    val title: String,
    val items: List<MediaItem>
)

data class HomeFeed(
    val dateLabel: String,
    val activeSiteName: String = "",
    val activeSiteKey: String = "",
    val todayFilm: MediaItem?,
    val featuredCollection: EditorialCollection? = null,
    val newArrivals: List<MediaItem> = emptyList(),
    val categoryShelves: List<HomeCategoryShelf> = emptyList(),
    val hiddenGems: List<MediaItem> = emptyList(),
    val tmdbAvailable: Boolean = false,
    val statusNote: String? = null
)
