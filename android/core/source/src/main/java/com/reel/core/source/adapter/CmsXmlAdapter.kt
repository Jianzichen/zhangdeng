package com.reel.core.source.adapter

import com.reel.core.model.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory
import java.io.StringReader
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class CmsXmlAdapter @Inject constructor(
    private val client: OkHttpClient
) : VodAdapter {

    override fun supports(site: SiteConfig): Boolean = site.type == 0

    override suspend fun fetchHome(site: SiteConfig): SiteHomeResult = withContext(Dispatchers.IO) {
        val listXml = getXml(buildUrl(site.api, mapOf("ac" to "list")))
        val categories = parseCategories(listXml)
        val detailXml = getXml(buildUrl(site.api, mapOf("ac" to "videolist", "pg" to "1")))
        val items = parseVideos(site, detailXml)
        SiteHomeResult(categories = categories, items = items)
    }

    override suspend fun fetchCategory(site: SiteConfig, typeId: String, page: Int): List<MediaItem> =
        withContext(Dispatchers.IO) {
            parseVideos(site, getXml(buildUrl(site.api, mapOf("ac" to "videolist", "t" to typeId, "pg" to page.toString()))))
        }

    override suspend fun fetchDetail(site: SiteConfig, vodId: String): MediaItem? =
        withContext(Dispatchers.IO) {
            parseVideos(site, getXml(buildUrl(site.api, mapOf("ac" to "videolist", "ids" to vodId)))).firstOrNull()
        }

    override suspend fun search(site: SiteConfig, keyword: String): List<MediaItem> =
        withContext(Dispatchers.IO) {
            parseVideos(site, getXml(buildUrl(site.api, mapOf("ac" to "videolist", "wd" to keyword))))
        }

    internal fun parseCategories(xml: String): List<CategoryItem> {
        if (xml.isBlank()) return emptyList()
        val result = mutableListOf<CategoryItem>()
        val parser = XmlPullParserFactory.newInstance().newPullParser()
        parser.setInput(StringReader(xml))
        var event = parser.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            if (event == XmlPullParser.START_TAG && parser.name == "ty") {
                val id = parser.getAttributeValue(null, "id").orEmpty()
                val name = parser.nextText().trim()
                if (id.isNotBlank() && name.isNotBlank()) result += CategoryItem(id, name)
            }
            event = parser.next()
        }
        return result
    }

    internal fun parseVideos(site: SiteConfig, xml: String): List<MediaItem> {
        if (xml.isBlank()) return emptyList()
        val result = mutableListOf<MediaItem>()
        val parser = XmlPullParserFactory.newInstance().newPullParser()
        parser.setInput(StringReader(xml))
        var event = parser.eventType

        var vodId = ""
        var title = ""
        var typeName = ""
        var pic = ""
        var year: Int? = null
        var area = ""
        var director = ""
        var actor = ""
        var note = ""
        var des = ""
        val flags = mutableListOf<String>()
        val urls = mutableListOf<String>()
        var inVideo = false

        while (event != XmlPullParser.END_DOCUMENT) {
            when (event) {
                XmlPullParser.START_TAG -> when (parser.name) {
                    "video" -> {
                        inVideo = true
                        vodId = ""; title = ""; typeName = ""; pic = ""; year = null
                        area = ""; director = ""; actor = ""; note = ""; des = ""
                        flags.clear(); urls.clear()
                    }
                    "id" -> if (inVideo) vodId = parser.nextText().trim()
                    "name" -> if (inVideo) title = parser.nextText().trim()
                    "type" -> if (inVideo) typeName = parser.nextText().trim()
                    "pic" -> if (inVideo) pic = parser.nextText().trim()
                    "year" -> if (inVideo) year = parser.nextText().trim().take(4).toIntOrNull()
                    "area" -> if (inVideo) area = parser.nextText().trim()
                    "director" -> if (inVideo) director = parser.nextText().trim()
                    "actor" -> if (inVideo) actor = parser.nextText().trim()
                    "note" -> if (inVideo) note = parser.nextText().trim()
                    "des" -> if (inVideo) des = parser.nextText().replace(Regex("<[^>]+>"), "").trim()
                    "dd" -> if (inVideo) {
                        val flag = parser.getAttributeValue(null, "flag").orEmpty()
                        val rawUrl = parser.nextText().trim()
                        if (rawUrl.isNotBlank()) {
                            flags += flag
                            urls += rawUrl
                        }
                    }
                }
                XmlPullParser.END_TAG -> if (parser.name == "video" && inVideo) {
                    inVideo = false
                    if (vodId.isNotBlank() && title.isNotBlank()) {
                        val routes = PlayUrlParser.parseRoutes(
                            site.key, site.name, vodId,
                            flags.joinToString("$$$"),
                            urls.joinToString("$$$"),
                            site.latencyMs
                        )
                        result += MediaItem(
                            id = "${site.key}:$vodId",
                            title = title,
                            year = year,
                            kind = if ((routes.maxOfOrNull { it.episodes.size } ?: 0) > 1 || typeName.contains("剧")) MediaKind.SERIES else MediaKind.MOVIE,
                            region = area,
                            director = director,
                            totalEpisodes = routes.maxOfOrNull { it.episodes.size }?.takeIf { it > 1 },
                            genres = typeName.split(",", " ").filter { it.isNotBlank() },
                            posterUrl = pic.takeIf { it.startsWith("http") },
                            synopsis = des,
                            cast = actor.split(",", "，", "/").map { it.trim() }.filter { it.isNotBlank() },
                            routes = routes,
                            remarks = note
                        )
                    }
                }
            }
            event = parser.next()
        }
        return result
    }

    private fun buildUrl(base: String, params: Map<String, String>): String {
        val builder = base.toHttpUrlOrNull()?.newBuilder()
            ?: throw IllegalArgumentException("Invalid site URL: $base")
        params.forEach { (k, v) -> builder.setQueryParameter(k, v) }
        return builder.build().toString()
    }

    private fun getXml(url: String): String {
        val req = Request.Builder().url(url).header("User-Agent", "Mozilla/5.0 Reel/0.1").build()
        client.newCall(req).execute().use { resp ->
            return if (resp.isSuccessful) resp.body?.string().orEmpty() else ""
        }
    }
}
