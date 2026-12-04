package com.reel.core.source.spider

import com.reel.core.model.*
import com.reel.core.source.adapter.PlayUrlParser
import com.reel.core.source.adapter.ResolvedPlayUrl
import kotlinx.serialization.json.*
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.io.File
import java.security.MessageDigest

data class ParsedJarSpec(
    val url: String,
    val expectedMd5: String? = null
)

object SpiderBridge {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    fun parseJarSpec(jarSpec: String, baseConfigUrl: String = ""): ParsedJarSpec? {
        if (jarSpec.isBlank()) return null
        val md5MarkerIdx = jarSpec.indexOf(";md5;", ignoreCase = true)
        val rawUrlPart = if (md5MarkerIdx >= 0) jarSpec.substring(0, md5MarkerIdx) else jarSpec
        val expectedMd5 = if (md5MarkerIdx >= 0) {
            jarSpec.substring(md5MarkerIdx + 5)
                .substringBefore(';')
                .trim()
                .lowercase()
                .takeIf { it.length == 32 && it.all { ch -> ch in '0'..'9' || ch in 'a'..'f' } }
        } else null

        val resolvedUrl = validateJarUrl(rawUrlPart, baseConfigUrl) ?: return null
        return ParsedJarSpec(url = resolvedUrl, expectedMd5 = expectedMd5)
    }

    fun validateJarUrl(jarSpec: String, baseConfigUrl: String = ""): String? {
        val clean = jarSpec.substringBefore(";md5;").trim()
        if (clean.isBlank()) return null
        if (clean.startsWith("http://") || clean.startsWith("https://") || clean.startsWith("file://")) {
            return clean
        }
        // Resolve relative path like ./spider.jar against baseConfigUrl
        if (baseConfigUrl.isNotBlank()) {
            return baseConfigUrl.toHttpUrlOrNull()?.resolve(clean)?.toString()
        }
        return null
    }

    fun md5Hex(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("MD5").digest(bytes)
        return digest.joinToString("") { "%02x".format(it) }
    }

    fun md5Hex(file: File): String? {
        if (!file.exists() || !file.isFile || file.length() == 0L) return null
        return runCatching {
            val md = MessageDigest.getInstance("MD5")
            file.inputStream().use { input ->
                val buf = ByteArray(8192)
                while (true) {
                    val n = input.read(buf)
                    if (n <= 0) break
                    md.update(buf, 0, n)
                }
            }
            md.digest().joinToString("") { "%02x".format(it) }
        }.getOrNull()
    }

    fun parseCategories(rawJson: String): List<CategoryItem> {
        if (rawJson.isBlank()) return emptyList()
        val root = runCatching { json.parseToJsonElement(rawJson).jsonObject }.getOrNull() ?: return emptyList()
        val arr = root["class"] as? JsonArray ?: return emptyList()
        return arr.mapNotNull { el ->
            val obj = el as? JsonObject ?: return@mapNotNull null
            val id = obj["type_id"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
            val name = obj["type_name"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
            if (id.isNotBlank() && name.isNotBlank()) CategoryItem(id, name) else null
        }
    }

    fun parseSpiderVodJson(site: SiteConfig, rawJson: String): List<MediaItem> {
        if (rawJson.isBlank()) return emptyList()
        val root = runCatching { json.parseToJsonElement(rawJson).jsonObject }.getOrNull() ?: return emptyList()
        val arr = root["list"] as? JsonArray ?: return emptyList()
        return arr.mapNotNull { el ->
            val obj = el as? JsonObject ?: return@mapNotNull null
            val vodId = obj["vod_id"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
            val name = obj["vod_name"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
            if (vodId.isBlank() || name.isBlank()) return@mapNotNull null
            val playFrom = obj["vod_play_from"]?.jsonPrimitive?.contentOrNull.orEmpty()
            val playUrl = obj["vod_play_url"]?.jsonPrimitive?.contentOrNull.orEmpty()
            val parsedRoutes = PlayUrlParser.parseRoutes(
                siteKey = site.key,
                siteName = site.name,
                vodId = vodId,
                playFrom = playFrom,
                playUrl = playUrl,
                latencyMs = site.latencyMs
            ).map { route ->
                // For Type 3 Jar spiders, detailContent episode URLs are opaque tokens passed into playerContent();
                // keep non-cloud-drive routes as DIRECT until playerContent() determines PARSE/DIRECT per Red Line #5.
                if (site.type == 3 && route.routeType == RouteType.PARSE) {
                    route.copy(routeType = RouteType.DIRECT)
                } else {
                    route
                }
            }
            // Home/Category/Search results in CatVod spiders often omit vod_play_url; keep a stub route so detailContent can be fetched.
            val routes = if (parsedRoutes.isNotEmpty()) parsedRoutes else listOf(
                PlayRoute(
                    siteKey = site.key,
                    siteName = site.name,
                    vodId = vodId,
                    latencyMs = site.latencyMs,
                    episodes = emptyList(),
                    routeType = com.reel.core.source.adapter.CloudDriveClassifier.classify("", "", site.name).let {
                        if (it.type == RouteType.CLOUD_DRIVE) RouteType.CLOUD_DRIVE else RouteType.DIRECT
                    }
                )
            )
            val synopsis = obj["vod_content"]?.jsonPrimitive?.contentOrNull.orEmpty()
                .replace(Regex("<[^>]+>"), "").trim()
            val cast = obj["vod_actor"]?.jsonPrimitive?.contentOrNull.orEmpty()
                .split(",", "，", "/").map { it.trim() }.filter { it.isNotBlank() }

            val remarks = obj["vod_remarks"]?.jsonPrimitive?.contentOrNull.orEmpty()
            val typeName = obj["type_name"]?.jsonPrimitive?.contentOrNull.orEmpty()
            val inferredKind = when {
                typeName.contains("动漫") || typeName.contains("动画") -> MediaKind.ANIME
                typeName.contains("综艺") -> MediaKind.VARIETY
                typeName.contains("纪录") -> MediaKind.DOCUMENTARY
                typeName.contains("剧") ||
                    (routes.maxOfOrNull { it.episodes.size } ?: 0) > 1 ||
                    remarks.contains("集") ||
                    remarks.contains("完结") -> MediaKind.SERIES
                else -> MediaKind.MOVIE
            }

            MediaItem(
                id = "${site.key}:$vodId",
                title = name,
                year = obj["vod_year"]?.jsonPrimitive?.contentOrNull?.take(4)?.toIntOrNull(),
                kind = inferredKind,
                region = obj["vod_area"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                director = obj["vod_director"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                totalEpisodes = routes.maxOfOrNull { it.episodes.size }?.takeIf { it > 1 },
                posterUrl = obj["vod_pic"]?.jsonPrimitive?.contentOrNull?.takeIf { it.startsWith("http") },
                synopsis = synopsis,
                cast = cast,
                routes = routes,
                remarks = obj["vod_remarks"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                rawCategory = obj["type_name"]?.jsonPrimitive?.contentOrNull.orEmpty()
            )
        }
    }

    fun parsePlayerContentJson(rawJson: String, fallbackUrl: String): ResolvedPlayUrl {
        if (rawJson.isBlank()) return ResolvedPlayUrl(url = fallbackUrl)
        val root = runCatching { json.parseToJsonElement(rawJson).jsonObject }.getOrNull()
            ?: return ResolvedPlayUrl(url = fallbackUrl)
        val urlEl = root["url"]
        val url = when (urlEl) {
            is JsonPrimitive -> urlEl.contentOrNull.orEmpty()
            is JsonArray -> urlEl.mapNotNull { it.jsonPrimitive.contentOrNull }
                .firstOrNull { it.startsWith("http", ignoreCase = true) }
                ?: urlEl.lastOrNull()?.jsonPrimitive?.contentOrNull.orEmpty()
            else -> ""
        }.ifBlank { fallbackUrl }

        val headers = linkedMapOf<String, String>()
        when (val headerEl = root["header"]) {
            is JsonObject -> headerEl.forEach { (k, v) ->
                v.jsonPrimitive.contentOrNull?.let { headers[k] = it }
            }
            is JsonPrimitive -> {
                val str = headerEl.contentOrNull.orEmpty()
                if (str.startsWith("{")) {
                    runCatching {
                        json.parseToJsonElement(str).jsonObject.forEach { (k, v) ->
                            v.jsonPrimitive.contentOrNull?.let { headers[k] = it }
                        }
                    }
                }
            }
            else -> Unit
        }
        val parseFlag = root["parse"]?.jsonPrimitive?.intOrNull ?: 0
        val jxFlag = root["jx"]?.jsonPrimitive?.intOrNull ?: 0
        val needParse = parseFlag == 1 || jxFlag == 1
        return ResolvedPlayUrl(url = url, headers = headers, needParse = needParse)
    }
}
