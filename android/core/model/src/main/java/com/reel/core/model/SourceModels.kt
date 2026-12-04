package com.reel.core.model

import kotlinx.serialization.Serializable

@Serializable
data class SiteConfig(
    val key: String,
    val name: String,
    val type: Int,
    val api: String,
    val searchable: Boolean = true,
    val quickSearch: Boolean = true,
    val filterable: Boolean = true,
    val ext: String = "",
    val jar: String = "",
    val latencyMs: Int? = null,
    val configId: String = ""
) {
    fun isJsSpider(): Boolean = type == 3 && (
        api.endsWith(".js", ignoreCase = true) ||
            ext.endsWith(".js", ignoreCase = true) ||
            api.contains("drpy", ignoreCase = true)
        )

    fun isJarSpider(): Boolean = type == 3 && !isJsSpider() && api.startsWith("csp_")

    fun isSupportedInM2(): Boolean = type == 0 || type == 1 || isJarSpider()

    fun typeLabel(): String = when (type) {
        0 -> "XML"
        1 -> "JSON"
        3 -> if (isJsSpider()) "JS" else "Jar"
        else -> "Type $type"
    }

    fun supportStatusLabel(): String = when {
        type == 0 || type == 1 -> typeLabel()
        isJarSpider() -> "Jar"
        isJsSpider() -> "JS 源，暂不支持"
        else -> "${typeLabel()} · 暂不支持"
    }
}

@Serializable
data class ParseConfig(
    val name: String,
    val url: String,
    val type: Int = 0
)

@Serializable
data class LiveSourceConfig(
    val name: String,
    val url: String,
    val epgUrl: String = ""
)

@Serializable
data class SourceConfig(
    val id: String,
    val name: String,
    val url: String,
    val spiderJar: String = "",
    val sites: List<SiteConfig> = emptyList(),
    val parses: List<ParseConfig> = emptyList(),
    val lives: List<LiveSourceConfig> = emptyList(),
    val isActive: Boolean = false,
    val updatedAt: Long = 0L
) {
    fun supportedSites(): List<SiteConfig> = sites.filter { it.isSupportedInM2() }
    fun unsupportedSiteCount(): Int = sites.count { !it.isSupportedInM2() }
}

@Serializable
data class RepoEntry(
    val name: String,
    val url: String
)

sealed interface ParsedConfig {
    data class SingleRepo(val config: SourceConfig) : ParsedConfig
    data class MultiRepo(val repos: List<RepoEntry>) : ParsedConfig
}

data class CategoryItem(
    val id: String,
    val name: String
)

data class AggregatedVod(
    val normalizedTitle: String,
    val title: String,
    val year: Int?,
    val posterUrl: String?,
    val kind: MediaKind,
    val remarks: String,
    val routes: List<PlayRoute>
)

enum class SiteScanCategory(val label: String) {
    OK("正常"),
    JS_UNSUPPORTED("JS 源，暂不支持"),
    UNSUPPORTED_TYPE("暂不支持类型"),
    TIMEOUT("超时"),
    MISSING_HOST_API("宿主 API 缺失"),
    INIT_FAILED("初始化失败"),
    EMPTY_HOME("首页无数据"),
    LOCAL_PROXY("依赖本地代理"),
    DEAD_UPSTREAM("源站不可达"),
    UNKNOWN_ERROR("运行异常")
}

data class SiteScanResult(
    val siteKey: String,
    val siteName: String,
    val siteType: Int,
    val api: String,
    val category: SiteScanCategory,
    val latencyMs: Int? = null,
    val itemCount: Int = 0,
    val detail: String = ""
)

data class SiteScanProgress(
    val running: Boolean = false,
    val cancelled: Boolean = false,
    val total: Int = 0,
    val completed: Int = 0,
    val succeeded: Int = 0,
    val failed: Int = 0,
    val skippedJs: Int = 0,
    val currentSiteName: String = "",
    val results: Map<String, SiteScanResult> = emptyMap()
) {
    fun failureTopCategories(): List<Pair<SiteScanCategory, Int>> =
        results.values
            .filter { it.category != SiteScanCategory.OK && it.category != SiteScanCategory.JS_UNSUPPORTED }
            .groupingBy { it.category }
            .eachCount()
            .entries
            .sortedByDescending { it.value }
            .map { it.key to it.value }
}
