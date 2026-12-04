package com.reel.core.source.adapter

import com.reel.core.model.Episode
import com.reel.core.model.PlayRoute

object PlayUrlParser {
    private val DIRECT_MEDIA_EXTENSIONS = listOf(".m3u8", ".mp4", ".flv", ".mkv", ".mpd", ".webm", ".ts")

    fun parseRoutes(
        siteKey: String,
        siteName: String,
        vodId: String,
        playFrom: String,
        playUrl: String,
        latencyMs: Int? = null
    ): List<PlayRoute> {
        if (playUrl.isBlank()) return emptyList()
        val flags = playFrom.split("$$$").map { it.trim() }
        val urlGroups = playUrl.split("$$$")
        return urlGroups.mapIndexedNotNull { groupIdx, groupRaw ->
            val episodes = groupRaw.split("#")
                .mapNotNull { entry ->
                    val trimmed = entry.trim()
                    if (trimmed.isBlank()) return@mapNotNull null
                    val parts = trimmed.split("$", limit = 2)
                    val epName = if (parts.size == 2) parts[0].trim() else "正片"
                    val epUrl = if (parts.size == 2) parts[1].trim() else parts[0].trim()
                    if (epUrl.isBlank()) return@mapNotNull null
                    epName to epUrl
                }
                .mapIndexed { epIdx, (name, url) ->
                    val isDirect = DIRECT_MEDIA_EXTENSIONS.any { url.contains(it, ignoreCase = true) }
                    Episode(
                        index = epIdx + 1,
                        name = name.ifBlank { "第 ${epIdx + 1} 集" },
                        playUrl = url,
                        parseFlag = !isDirect
                    )
                }
            if (episodes.isEmpty()) return@mapIndexedNotNull null
            val flag = flags.getOrNull(groupIdx).orEmpty().ifBlank { "线路 ${groupIdx + 1}" }
            val classification = CloudDriveClassifier.classify(episodes.first().playUrl, flag, siteName)
            PlayRoute(
                siteKey = siteKey,
                siteName = if (urlGroups.size > 1) "$siteName · $flag" else siteName,
                vodId = vodId,
                flag = flag,
                latencyMs = latencyMs,
                episodes = episodes,
                routeType = classification.type,
                cloudProvider = classification.cloudProvider,
                cloudDisplayName = classification.cloudDisplayName
            )
        }
    }
}
