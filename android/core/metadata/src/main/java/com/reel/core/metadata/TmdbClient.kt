package com.reel.core.metadata

import com.reel.core.model.ExternalRatings
import com.reel.core.model.MediaItem
import com.reel.core.model.MediaKind
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import javax.inject.Inject
import javax.inject.Singleton

data class TmdbFetchResult(
    val items: List<MediaItem>,
    val error: String? = null
)

@Singleton
class TmdbClient @Inject constructor(
    private val client: OkHttpClient
) {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    suspend fun testConnection(baseUrl: String, apiKey: String): Result<String> = withContext(Dispatchers.IO) {
        val trimmed = apiKey.trim()
        if (trimmed.isBlank()) return@withContext Result.failure(IllegalArgumentException("请先填写 TMDB API Key 或 Read Access Token"))
        val (obj, err) = getJsonWithError(baseUrl, "/trending/movie/week", mapOf("language" to "zh-CN"), trimmed)
        if (obj == null) {
            Result.failure(IllegalStateException(err ?: "连接失败"))
        } else {
            val count = obj["results"]?.jsonArray?.size ?: 0
            Result.success("TMDB 连接成功（获取到 $count 部热门影片）")
        }
    }

    suspend fun searchMulti(
        baseUrl: String,
        imageBaseUrl: String,
        apiKey: String,
        query: String,
        year: Int? = null
    ): List<MediaItem> = withContext(Dispatchers.IO) {
        if (apiKey.isBlank()) return@withContext emptyList()
        val params = mutableMapOf("language" to "zh-CN", "query" to query)
        if (year != null) params["year"] = year.toString()
        val (root, _) = getJsonWithError(baseUrl, "/search/multi", params, apiKey)
        parseResults(root?.get("results")?.jsonArray, imageBaseUrl)
    }

    suspend fun discoverMovies(
        baseUrl: String,
        imageBaseUrl: String,
        apiKey: String,
        params: Map<String, String>
    ): List<MediaItem> = discoverMoviesWithError(baseUrl, imageBaseUrl, apiKey, params).items

    suspend fun discoverMoviesWithError(
        baseUrl: String,
        imageBaseUrl: String,
        apiKey: String,
        params: Map<String, String>
    ): TmdbFetchResult = withContext(Dispatchers.IO) {
        if (apiKey.isBlank()) return@withContext TmdbFetchResult(emptyList(), "未填写 TMDB API Key")
        val fullParams = buildMap {
            put("language", "zh-CN")
            putAll(params)
        }
        val (root, err) = getJsonWithError(baseUrl, "/discover/movie", fullParams, apiKey)
        TmdbFetchResult(parseResults(root?.get("results")?.jsonArray, imageBaseUrl, defaultKind = MediaKind.MOVIE), err)
    }

    suspend fun trending(
        baseUrl: String,
        imageBaseUrl: String,
        apiKey: String
    ): List<MediaItem> = withContext(Dispatchers.IO) {
        if (apiKey.isBlank()) return@withContext emptyList()
        val (root, _) = getJsonWithError(baseUrl, "/trending/all/week", mapOf("language" to "zh-CN"), apiKey)
        parseResults(root?.get("results")?.jsonArray, imageBaseUrl)
    }

    private fun parseResults(
        arr: JsonArray?,
        imageBaseUrl: String,
        defaultKind: MediaKind? = null
    ): List<MediaItem> {
        if (arr == null) return emptyList()
        val imgBase = imageBaseUrl.trimEnd('/')
        return arr.mapNotNull { el ->
            val obj = el as? JsonObject ?: return@mapNotNull null
            val mediaType = obj["media_type"]?.jsonPrimitive?.contentOrNull
            if (mediaType == "person") return@mapNotNull null
            val tmdbId = obj["id"]?.jsonPrimitive?.intOrNull ?: return@mapNotNull null
            val kind = when {
                defaultKind != null -> defaultKind
                mediaType == "tv" || obj["name"] != null -> MediaKind.SERIES
                else -> MediaKind.MOVIE
            }
            val title = (obj["title"] ?: obj["name"])?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
            if (title.isBlank()) return@mapNotNull null
            val origTitle = (obj["original_title"] ?: obj["original_name"])?.jsonPrimitive?.contentOrNull.orEmpty()
            val dateStr = (obj["release_date"] ?: obj["first_air_date"])?.jsonPrimitive?.contentOrNull.orEmpty()
            val year = dateStr.take(4).toIntOrNull()
            val poster = obj["poster_path"]?.jsonPrimitive?.contentOrNull?.let { "$imgBase/w500$it" }
            val backdrop = obj["backdrop_path"]?.jsonPrimitive?.contentOrNull?.let { "$imgBase/w1280$it" }
            val vote = obj["vote_average"]?.jsonPrimitive?.doubleOrNull?.let { kotlin.math.round(it * 10) / 10.0 }
            val overview = obj["overview"]?.jsonPrimitive?.contentOrNull.orEmpty()

            MediaItem(
                id = "tmdb:$tmdbId",
                tmdbId = tmdbId,
                title = title,
                originalTitle = origTitle,
                year = year,
                kind = kind,
                posterUrl = poster,
                backdropUrl = backdrop,
                tagline = overview.take(42),
                synopsis = overview,
                externalRatings = ExternalRatings(tmdb = vote)
            )
        }
    }

    internal fun buildRequest(baseUrl: String, path: String, params: Map<String, String>, apiKey: String): Request? {
        val cleanBase = baseUrl.trim().trimEnd('/')
        val normalizedBase = if (cleanBase.endsWith("/3")) cleanBase else "$cleanBase/3"
        val urlBuilder = (normalizedBase + path).toHttpUrlOrNull()?.newBuilder() ?: return null
        val trimmedKey = apiKey.trim()
        val isBearerToken = trimmedKey.startsWith("eyJ") || trimmedKey.length > 50

        params.forEach { (k, v) -> urlBuilder.addQueryParameter(k, v) }
        if (!isBearerToken && trimmedKey.isNotBlank()) {
            urlBuilder.addQueryParameter("api_key", trimmedKey)
        }
        val builder = Request.Builder()
            .url(urlBuilder.build())
            .header("Accept", "application/json")
        if (isBearerToken) {
            builder.header("Authorization", "Bearer $trimmedKey")
        }
        return builder.build()
    }

    private fun getJsonWithError(
        baseUrl: String,
        path: String,
        params: Map<String, String>,
        apiKey: String
    ): Pair<JsonObject?, String?> {
        val req = buildRequest(baseUrl, path, params, apiKey)
            ?: return null to "TMDB 地址格式无效：$baseUrl"
        return try {
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    val hint = when (resp.code) {
                        401 -> "TMDB 认证失败 (401)：请检查 API Key 或 Read Access Token 是否完整"
                        404 -> "TMDB 接口 404：请检查镜像地址是否需要以 /3 结尾"
                        else -> "TMDB 返回 HTTP ${resp.code}"
                    }
                    return null to hint
                }
                val body = resp.body?.string().orEmpty()
                if (body.isBlank()) null to "TMDB 返回空内容"
                else json.parseToJsonElement(body).jsonObject to null
            }
        } catch (e: Exception) {
            null to "TMDB 连接失败（${e.javaClass.simpleName}）：若在国内网络，请在源管理中填写 TMDB 镜像/反代地址"
        }
    }
}
