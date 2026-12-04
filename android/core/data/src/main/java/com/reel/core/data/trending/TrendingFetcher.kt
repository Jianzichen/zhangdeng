package com.reel.core.data.trending

import com.reel.core.model.RawTrendingEntry
import com.reel.core.model.TrendingKind
import com.reel.core.model.TrendingPlatform
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

data class TrendingFetchOutput(
    val entries: List<RawTrendingEntry>,
    val sourceSummary: String,
    val elapsedMs: Long,
    val errors: List<String> = emptyList()
)

/**
 * Fetches public trending lists from iQIYI, Tencent Video, and Youku (no login, no CAPTCHA).
 * Enforces Appendix §5 < 5s total budget and degrades gracefully if any platform fails.
 */
@Singleton
class TrendingFetcher @Inject constructor(
    baseClient: OkHttpClient
) {
    private val client: OkHttpClient = baseClient.newBuilder()
        .connectTimeout(4, TimeUnit.SECONDS)
        .readTimeout(4500, TimeUnit.MILLISECONDS)
        .callTimeout(5, TimeUnit.SECONDS)
        .build()

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    suspend fun fetchAll(
        budgetMs: Long = TrendingMergePolicy.FETCH_BUDGET_MS,
        limitPerKind: Int = TrendingMergePolicy.PER_PLATFORM_LIMIT
    ): TrendingFetchOutput = coroutineScope {
        val start = System.currentTimeMillis()
        val errors = mutableListOf<String>()

        val iqiyiDeferred = async(Dispatchers.IO) {
            withTimeoutOrNull(budgetMs) {
                runCatching { fetchIqiyi(limitPerKind) }.getOrElse { e ->
                    errors += "iqiyi:${e.javaClass.simpleName}"
                    emptyList()
                }
            } ?: run { errors += "iqiyi:timeout"; emptyList() }
        }
        val tencentDeferred = async(Dispatchers.IO) {
            withTimeoutOrNull(budgetMs) {
                runCatching { fetchTencent(limitPerKind) }.getOrElse { e ->
                    errors += "tencent:${e.javaClass.simpleName}"
                    emptyList()
                }
            } ?: run { errors += "tencent:timeout"; emptyList() }
        }
        val youkuDeferred = async(Dispatchers.IO) {
            withTimeoutOrNull(budgetMs) {
                runCatching { fetchYouku(limitPerKind) }.getOrElse { e ->
                    errors += "youku:${e.javaClass.simpleName}"
                    emptyList()
                }
            } ?: run { errors += "youku:timeout"; emptyList() }
        }

        val iq = iqiyiDeferred.await()
        val tx = tencentDeferred.await()
        val yk = youkuDeferred.await()
        val elapsed = System.currentTimeMillis() - start

        TrendingFetchOutput(
            entries = iq + tx + yk,
            sourceSummary = "iqiyi:${iq.size},tencent:${tx.size},youku:${yk.size}",
            elapsedMs = elapsed,
            errors = errors
        )
    }

    private fun fetchIqiyi(limit: Int): List<RawTrendingEntry> {
        val out = mutableListOf<RawTrendingEntry>()
        for ((cid, kind) in listOf(2 to TrendingKind.TV, 1 to TrendingKind.MOVIE, 4 to TrendingKind.ANIME, 15 to TrendingKind.KIDS)) {
            val url = "https://mesh.if.iqiyi.com/portal/pcw/rankList/comSecRankList?category_id=$cid&page_st=0&tag=0"
            val req = Request.Builder()
                .url(url)
                .header("User-Agent", UA)
                .header("Referer", "https://www.iqiyi.com/")
                .build()
            val body = client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use ""
                resp.body?.string().orEmpty()
            }
            if (body.isBlank()) continue
            val root = json.parseToJsonElement(body).jsonObject
            val contents = root["data"]?.jsonObject
                ?.get("items")?.jsonArray
                ?.firstOrNull()?.jsonObject
                ?.get("contents")?.jsonArray
                ?: continue

            contents.take(limit).forEachIndexed { idx, el ->
                val obj = el as? JsonObject ?: return@forEachIndexed
                val title = obj["title"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
                if (title.isBlank()) return@forEachIndexed
                val tags = obj["tags"]?.jsonPrimitive?.contentOrNull.orEmpty()
                val pub = obj["publishTime"]?.jsonPrimitive?.contentOrNull.orEmpty()
                val year = extractYear(tags) ?: extractYear(pub)
                val img = obj["img"]?.jsonPrimitive?.contentOrNull
                out += RawTrendingEntry(
                    platform = TrendingPlatform.IQIYI,
                    kind = kind,
                    rank = idx + 1,
                    rawTitle = title,
                    year = year,
                    posterUrl = img,
                    meta = tags
                )
            }
        }
        return out
    }

    private fun fetchTencent(limit: Int): List<RawTrendingEntry> {
        val out = mutableListOf<RawTrendingEntry>()
        val url = "https://pbaccess.video.qq.com/trpc.vector_layout.page_view.PageService/getPage?video_appid=3000010"
        for ((cid, kind) in listOf("100113" to TrendingKind.TV, "100173" to TrendingKind.MOVIE, "100119" to TrendingKind.ANIME, "100150" to TrendingKind.KIDS)) {
            val payload = """
                {
                  "page_context": {},
                  "page_params": {
                    "page_id": "channel_list_second_page",
                    "page_type": "operation",
                    "channel_id": "$cid",
                    "filter_params": "itype=-1&iarea=-1&iyear=-1&sort=75",
                    "page": "0"
                  },
                  "page_bypass_params": {
                    "params": {
                      "page_id": "channel_list_second_page",
                      "page_type": "operation",
                      "channel_id": "$cid",
                      "filter_params": "itype=-1&iarea=-1&iyear=-1&sort=75",
                      "page": "0",
                      "caller_id": "3000010",
                      "platform_id": "2",
                      "data_mode": "default",
                      "user_mode": "default"
                    },
                    "scene": "operation",
                    "app_version": ""
                  }
                }
            """.trimIndent()
            val req = Request.Builder()
                .url(url)
                .post(payload.toRequestBody("application/json; charset=utf-8".toMediaType()))
                .header("User-Agent", UA)
                .header("Origin", "https://v.qq.com")
                .header("Referer", "https://v.qq.com/")
                .build()
            val body = client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use ""
                resp.body?.string().orEmpty()
            }
            if (body.isBlank()) continue
            val root = json.parseToJsonElement(body)
            val seen = linkedSetOf<String>()
            val cards = mutableListOf<JsonObject>()
            fun walk(el: JsonElement) {
                when (el) {
                    is JsonObject -> {
                        val params = el["params"] as? JsonObject
                        if (params != null && params["cid"] != null && params["title"] != null) {
                            val title = params["title"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
                            if (title.isNotBlank() && seen.add(title)) {
                                cards += params
                            }
                        }
                        el.values.forEach(::walk)
                    }
                    is JsonArray -> el.forEach(::walk)
                    else -> Unit
                }
            }
            walk(root)
            cards.take(limit).forEachIndexed { idx, p ->
                val title = p["title"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
                val pub = p["publish_date"]?.jsonPrimitive?.contentOrNull.orEmpty()
                val poster = p["new_pic_vt"]?.jsonPrimitive?.contentOrNull
                    ?: p["new_pic_hz"]?.jsonPrimitive?.contentOrNull
                out += RawTrendingEntry(
                    platform = TrendingPlatform.TENCENT,
                    kind = kind,
                    rank = idx + 1,
                    rawTitle = title,
                    year = extractYear(pub),
                    posterUrl = poster,
                    meta = pub
                )
            }
        }
        return out
    }

    private fun fetchYouku(limit: Int): List<RawTrendingEntry> {
        val out = mutableListOf<RawTrendingEntry>()
        for ((url, kind) in listOf(
            "https://www.youku.com/ku/webtv" to TrendingKind.TV,
            "https://www.youku.com/ku/webmovie" to TrendingKind.MOVIE,
            "https://www.youku.com/ku/webcomic" to TrendingKind.ANIME,
            "https://www.youku.com/ku/webchild" to TrendingKind.KIDS
        )) {
            val req = Request.Builder()
                .url(url)
                .header("User-Agent", UA)
                .header("Referer", "https://www.youku.com/")
                .build()
            val html = client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use ""
                resp.body?.string().orEmpty()
            }
            if (html.isBlank()) continue
            val m = YOUKU_INITIAL_DATA_REGEX.find(html) ?: continue
            val rawJson = m.groupValues[1].replace(JS_UNDEFINED_REGEX, ":null")
            val root = runCatching { json.parseToJsonElement(rawJson).jsonObject }.getOrNull() ?: continue
            val modules = root["moduleList"]?.jsonArray?.take(2) ?: continue
            val seen = linkedSetOf<String>()
            val picked = mutableListOf<JsonObject>()
            for (modEl in modules) {
                val comps = (modEl as? JsonObject)?.get("components")?.jsonArray ?: continue
                for (compEl in comps) {
                    val items = (compEl as? JsonObject)?.get("itemList")?.jsonArray ?: continue
                    for (itemEl in items) {
                        val obj = itemEl as? JsonObject ?: continue
                        val title = obj["title"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
                        val sub = obj["subtitle"]?.jsonPrimitive?.contentOrNull
                            ?: obj["subTitle"]?.jsonPrimitive?.contentOrNull
                            ?: ""
                        val isAd = obj["isAd"]?.jsonPrimitive?.booleanOrNull == true ||
                            obj["ad"] != null ||
                            sub.contains("广告") ||
                            title.contains("打金")
                        if (title.isBlank() || isAd) continue
                        if (seen.add(title)) {
                            picked += obj
                        }
                    }
                }
            }
            picked.take(limit).forEachIndexed { idx, obj ->
                val title = obj["title"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
                val sub = obj["subtitle"]?.jsonPrimitive?.contentOrNull.orEmpty()
                val img = obj["img"]?.jsonPrimitive?.contentOrNull
                out += RawTrendingEntry(
                    platform = TrendingPlatform.YOUKU,
                    kind = kind,
                    rank = idx + 1,
                    rawTitle = title,
                    year = null,
                    posterUrl = img,
                    meta = sub
                )
            }
        }
        return out
    }

    companion object {
        private const val UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36"
        private val YEAR_REGEX = Regex("(19\\d{2}|20\\d{2})")
        private val YOUKU_INITIAL_DATA_REGEX = Regex("window\\.__INITIAL_DATA__\\s*=\\s*(\\{.*?\\});?\\s*</script>", RegexOption.DOT_MATCHES_ALL)
        private val JS_UNDEFINED_REGEX = Regex(":\\s*undefined\\b")

        private fun extractYear(text: String?): Int? {
            if (text.isNullOrBlank()) return null
            return YEAR_REGEX.find(text)?.groupValues?.getOrNull(1)?.toIntOrNull()
        }
    }
}
