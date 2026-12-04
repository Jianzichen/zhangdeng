package com.reel.core.source.config

import com.reel.core.model.*
import kotlinx.serialization.json.*
import java.util.UUID

object TvBoxConfigParser {

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    fun parse(rawText: String, sourceUrl: String, fallbackName: String = "导入配置"): ParsedConfig {
        val trimmed = rawText.trimStart('\uFEFF').trim()
        // Handle bare XML CMS endpoint (Type 0)
        if ((trimmed.startsWith("<?xml", true) || trimmed.startsWith("<rss", true)) &&
            trimmed.contains("<list", true)
        ) {
            return wrapBareCmsEndpoint(sourceUrl, fallbackName, type = 0)
        }

        val cleaned = sanitizeJson(rawText)
        val root = json.parseToJsonElement(cleaned).jsonObject

        // Multi-repo format: { "urls": [ { "url": "...", "name": "..." } ] }
        val urlsArr = root["urls"]?.takeIf { it is JsonArray }?.jsonArray
        if (urlsArr != null && urlsArr.isNotEmpty() && root["sites"] == null) {
            val repos = urlsArr.mapNotNull { el ->
                val obj = el as? JsonObject ?: return@mapNotNull null
                val url = obj["url"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
                if (url.isBlank()) return@mapNotNull null
                val name = obj["name"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty().ifBlank { url }
                RepoEntry(name = name, url = url)
            }
            return ParsedConfig.MultiRepo(repos)
        }

        val spider = root["spider"]?.jsonPrimitive?.contentOrNull.orEmpty()

        val sites = root["sites"]?.takeIf { it is JsonArray }?.jsonArray?.mapNotNull { el ->
            val obj = el as? JsonObject ?: return@mapNotNull null
            val key = obj["key"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
            val name = obj["name"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
            val api = obj["api"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
            if (key.isBlank() || api.isBlank()) return@mapNotNull null
            val type = obj["type"]?.jsonPrimitive?.intOrNull ?: 1
            val ext = when (val extEl = obj["ext"]) {
                null, JsonNull -> ""
                is JsonPrimitive -> extEl.content
                else -> extEl.toString()
            }
            SiteConfig(
                key = key,
                name = name.ifBlank { key },
                type = type,
                api = api,
                searchable = (obj["searchable"]?.jsonPrimitive?.intOrNull ?: 1) != 0,
                quickSearch = (obj["quickSearch"]?.jsonPrimitive?.intOrNull ?: 1) != 0,
                filterable = (obj["filterable"]?.jsonPrimitive?.intOrNull ?: 1) != 0,
                ext = ext,
                jar = obj["jar"]?.jsonPrimitive?.contentOrNull.orEmpty()
            )
        }.orEmpty()

        // Auto-wrap bare CMS JSON API URL (e.g. https://cj.lziapi.com/api.php/provide/vod/) as a Type 1 SiteConfig
        if (sites.isEmpty() && isBareCmsJson(sourceUrl, root)) {
            return wrapBareCmsEndpoint(sourceUrl, fallbackName, type = 1)
        }

        val parses = root["parses"]?.takeIf { it is JsonArray }?.jsonArray?.mapNotNull { el ->
            val obj = el as? JsonObject ?: return@mapNotNull null
            val url = obj["url"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
            if (url.isBlank()) return@mapNotNull null
            ParseConfig(
                name = obj["name"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty().ifBlank { "解析" },
                url = url,
                type = obj["type"]?.jsonPrimitive?.intOrNull ?: 0
            )
        }.orEmpty()

        val lives = parseLives(root["lives"])

        return ParsedConfig.SingleRepo(
            SourceConfig(
                id = UUID.nameUUIDFromBytes(sourceUrl.toByteArray()).toString(),
                name = fallbackName,
                url = sourceUrl,
                spiderJar = spider,
                sites = sites,
                parses = parses,
                lives = lives,
                updatedAt = System.currentTimeMillis()
            )
        )
    }

    private fun isBareCmsJson(sourceUrl: String, root: JsonObject): Boolean {
        val urlMatch = sourceUrl.contains("/api.php/provide/vod", ignoreCase = true) ||
            sourceUrl.contains("/provide/vod", ignoreCase = true)
        val hasCmsShape = (root["class"] is JsonArray || root["list"] is JsonArray) &&
            (root["code"] != null || root["pagecount"] != null || root["total"] != null || root["page"] != null)
        return urlMatch || hasCmsShape
    }

    private fun wrapBareCmsEndpoint(sourceUrl: String, fallbackName: String, type: Int): ParsedConfig.SingleRepo {
        val cleanApi = sourceUrl.substringBefore('?').trim()
        val host = runCatching { java.net.URI(cleanApi).host.orEmpty() }.getOrDefault("")
            .ifBlank { "cms_site" }
        val key = "cms_" + host.lowercase().replace(Regex("[^a-z0-9]+"), "_").trim('_')
        val displayName = if (fallbackName.isNotBlank() && fallbackName != "我的配置" && fallbackName != "导入配置") {
            fallbackName
        } else {
            host
        }
        val site = SiteConfig(
            key = key,
            name = displayName,
            type = type,
            api = cleanApi
        )
        return ParsedConfig.SingleRepo(
            SourceConfig(
                id = UUID.nameUUIDFromBytes(cleanApi.toByteArray()).toString(),
                name = "$displayName (CMS)",
                url = cleanApi,
                sites = listOf(site),
                updatedAt = System.currentTimeMillis()
            )
        )
    }

    private fun parseLives(el: JsonElement?): List<LiveSourceConfig> {
        val arr = el as? JsonArray ?: return emptyList()
        return arr.mapNotNull { item ->
            val obj = item as? JsonObject ?: return@mapNotNull null
            val url = obj["url"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
            if (url.isBlank()) return@mapNotNull null
            LiveSourceConfig(
                name = obj["name"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty().ifBlank { "直播源" },
                url = url,
                epgUrl = obj["epg"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
            )
        }
    }

    /** Strips UTF-8 BOM, // and /* */ comments outside JSON strings, and trailing commas. */
    fun sanitizeJson(raw: String): String {
        val text = raw.removePrefix("\uFEFF")
        val sb = StringBuilder(text.length)
        var i = 0
        var inString = false
        var escape = false
        while (i < text.length) {
            val c = text[i]
            if (inString) {
                sb.append(c)
                if (escape) {
                    escape = false
                } else if (c == '\\') {
                    escape = true
                } else if (c == '"') {
                    inString = false
                }
                i++
            } else {
                if (c == '"') {
                    inString = true
                    sb.append(c)
                    i++
                } else if (c == '/' && i + 1 < text.length && text[i + 1] == '/') {
                    i += 2
                    while (i < text.length && text[i] != '\n') i++
                } else if (c == '/' && i + 1 < text.length && text[i + 1] == '*') {
                    i += 2
                    while (i + 1 < text.length && !(text[i] == '*' && text[i + 1] == '/')) i++
                    i += 2
                } else {
                    sb.append(c)
                    i++
                }
            }
        }
        // Remove trailing commas before ] or }
        return sb.toString().replace(Regex(",\\s*([}\\]])"), "$1").trim()
    }
}
