package com.reel.core.source.adapter

import com.reel.core.model.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class CmsJsonAdapter @Inject constructor(
    private val client: OkHttpClient
) : VodAdapter {

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    override fun supports(site: SiteConfig): Boolean = site.type == 1

    override suspend fun fetchHome(site: SiteConfig): SiteHomeResult = withContext(Dispatchers.IO) {
        val catRoot = getJson(buildUrl(site.api, mapOf("ac" to "list")))
        val categories = catRoot["class"]?.jsonArray?.mapNotNull { el ->
            val obj = el as? JsonObject ?: return@mapNotNull null
            val id = obj["type_id"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
            val name = obj["type_name"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
            CategoryItem(id = id, name = name)
        }.orEmpty()

        val detailRoot = getJson(buildUrl(site.api, mapOf("ac" to "detail", "pg" to "1")))
        val items = parseList(site, detailRoot["list"]?.jsonArray)
        SiteHomeResult(categories = categories, items = items)
    }

    override suspend fun fetchCategory(site: SiteConfig, typeId: String, page: Int): List<MediaItem> =
        withContext(Dispatchers.IO) {
            val root = getJson(buildUrl(site.api, mapOf("ac" to "detail", "t" to typeId, "pg" to page.toString())))
            parseList(site, root["list"]?.jsonArray)
        }

    override suspend fun fetchDetail(site: SiteConfig, vodId: String): MediaItem? =
        withContext(Dispatchers.IO) {
            val root = getJson(buildUrl(site.api, mapOf("ac" to "detail", "ids" to vodId)))
            parseList(site, root["list"]?.jsonArray).firstOrNull()
        }

    override suspend fun search(site: SiteConfig, keyword: String): List<MediaItem> =
        withContext(Dispatchers.IO) {
            val root = getJson(buildUrl(site.api, mapOf("ac" to "detail", "wd" to keyword)))
            parseList(site, root["list"]?.jsonArray)
        }

    private fun parseList(site: SiteConfig, arr: JsonArray?): List<MediaItem> {
        if (arr == null) return emptyList()
        return arr.mapNotNull { el ->
            val obj = el as? JsonObject ?: return@mapNotNull null
            val vodId = obj["vod_id"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
            val title = obj["vod_name"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
            if (title.isBlank()) return@mapNotNull null
            val playFrom = obj["vod_play_from"]?.jsonPrimitive?.contentOrNull.orEmpty()
            val playUrl = obj["vod_play_url"]?.jsonPrimitive?.contentOrNull.orEmpty()
            val parsedRoutes = PlayUrlParser.parseRoutes(site.key, site.name, vodId, playFrom, playUrl, site.latencyMs)
            val routes = if (parsedRoutes.isNotEmpty()) parsedRoutes else listOf(
                PlayRoute(siteKey = site.key, siteName = site.name, vodId = vodId, latencyMs = site.latencyMs)
            )
            val typeName = obj["type_name"]?.jsonPrimitive?.contentOrNull.orEmpty()
            val kind = inferKind(typeName, routes)
            val year = obj["vod_year"]?.jsonPrimitive?.contentOrNull?.take(4)?.toIntOrNull()
            val synopsis = obj["vod_content"]?.jsonPrimitive?.contentOrNull.orEmpty()
                .replace(Regex("<[^>]+>"), "").trim()
            val cast = obj["vod_actor"]?.jsonPrimitive?.contentOrNull.orEmpty()
                .split(",", "，", "/").map { it.trim() }.filter { it.isNotBlank() }

            val hits = listOf("vod_hits_week", "vod_hits_day", "vod_hits", "vod_hits_month")
                .mapNotNull { k -> obj[k]?.jsonPrimitive?.contentOrNull?.toLongOrNull() }
                .firstOrNull { it > 0L } ?: 0L
            val originReferer = site.api.toHttpUrlOrNull()?.let { "${it.scheme}://${it.host}/" }

            MediaItem(
                id = "${site.key}:$vodId",
                title = title,
                year = year,
                kind = kind,
                region = obj["vod_area"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                director = obj["vod_director"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                totalEpisodes = routes.maxOfOrNull { it.episodes.size }?.takeIf { it > 1 },
                genres = typeName.split(",", " ", "/").filter { it.isNotBlank() },
                posterUrl = obj["vod_pic"]?.jsonPrimitive?.contentOrNull?.takeIf { it.startsWith("http") },
                synopsis = synopsis,
                cast = cast,
                routes = routes,
                remarks = obj["vod_remarks"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                sourceHits = hits,
                rawCategory = typeName,
                posterReferer = originReferer
            )
        }
    }

    private fun inferKind(typeName: String, routes: List<PlayRoute>): MediaKind = when {
        typeName.contains("动漫") || typeName.contains("动画") -> MediaKind.ANIME
        typeName.contains("综艺") -> MediaKind.VARIETY
        typeName.contains("纪录") -> MediaKind.DOCUMENTARY
        typeName.contains("剧") || (routes.maxOfOrNull { it.episodes.size } ?: 0) > 1 -> MediaKind.SERIES
        else -> MediaKind.MOVIE
    }

    private fun buildUrl(base: String, params: Map<String, String>): String {
        val builder = base.toHttpUrlOrNull()?.newBuilder()
            ?: throw IllegalArgumentException("Invalid site URL: $base")
        params.forEach { (k, v) -> builder.setQueryParameter(k, v) }
        return builder.build().toString()
    }

    private fun getJson(url: String): JsonObject {
        val req = Request.Builder().url(url).header("User-Agent", "Mozilla/5.0 Reel/0.1").build()
        client.newCall(req).execute().use { resp ->
            val body = resp.body?.string().orEmpty()
            if (!resp.isSuccessful || body.isBlank()) return JsonObject(emptyMap())
            return json.parseToJsonElement(body).jsonObject
        }
    }
}
