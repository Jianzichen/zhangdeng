package com.reel.core.source.adapter

import com.reel.core.model.CategoryItem
import com.reel.core.model.MediaItem
import com.reel.core.model.SiteConfig

data class SiteHomeResult(
    val categories: List<CategoryItem>,
    val items: List<MediaItem>
)

data class ResolvedPlayUrl(
    val url: String,
    val headers: Map<String, String> = emptyMap(),
    val needParse: Boolean = false
)

interface VodAdapter {
    fun supports(site: SiteConfig): Boolean
    suspend fun fetchHome(site: SiteConfig): SiteHomeResult
    suspend fun fetchCategory(site: SiteConfig, typeId: String, page: Int = 1): List<MediaItem>
    suspend fun fetchDetail(site: SiteConfig, vodId: String): MediaItem?
    suspend fun search(site: SiteConfig, keyword: String): List<MediaItem>
    suspend fun resolvePlayUrl(site: SiteConfig, flag: String, rawUrl: String): ResolvedPlayUrl =
        ResolvedPlayUrl(url = rawUrl)
}
