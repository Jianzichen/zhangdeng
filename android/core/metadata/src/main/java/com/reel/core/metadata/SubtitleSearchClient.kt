package com.reel.core.metadata

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.net.URLEncoder
import java.nio.ByteBuffer
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import javax.inject.Inject
import javax.inject.Singleton

data class OnlineSubtitleItem(
    val id: String,
    val title: String,
    val language: String,
    val format: String, // "srt" | "vtt" | "ass"
    val downloadUrl: String,
    val source: String
)

/**
 * Zero-friction online subtitle searcher + charset auto-decoder (UTF-8 / UTF-16 / GB18030)
 * + SRT/VTT timestamp offset shifter.
 *
 * Pure protocol helper: searches public keyless subtitle endpoints gracefully; never blocks
 * playback and never includes any bundled copyrighted subtitle packs.
 */
@Singleton
class SubtitleSearchClient @Inject constructor(
    private val okHttpClient: OkHttpClient
) {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    suspend fun search(
        rawTitle: String,
        year: Int? = null,
        episodeLabel: String = ""
    ): List<OnlineSubtitleItem> = withContext(Dispatchers.IO) {
        val cleaned = TitleCleaner.clean(rawTitle).title.ifBlank { rawTitle.trim() }
        if (cleaned.length < 1) return@withContext emptyList()
        val query = buildString {
            append(cleaned)
            if (year != null && year in 1900..2099) append(" ").append(year)
            val epNum = Regex("(\\d+)").find(episodeLabel)?.groupValues?.getOrNull(1)
            if (!epNum.isNullOrBlank() && epNum.toIntOrNull() in 1..200) {
                append(" E").append(epNum.padStart(2, '0'))
            }
        }
        val encoded = runCatching { URLEncoder.encode(query, "UTF-8") }.getOrNull() ?: return@withContext emptyList()

        val results = mutableListOf<OnlineSubtitleItem>()

        // Public keyless Assrt / Shooter-style compatible search endpoint (graceful fallback on error)
        runCatching {
            val req = Request.Builder()
                .url("https://api.assrt.net/v1/sub/search?q=$encoded&cnt=15&pos=0")
                .header("User-Agent", "Lamplit/0.3.0")
                .build()
            okHttpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@runCatching
                val body = resp.body?.string().orEmpty()
                val subs = json.parseToJsonElement(body).jsonObject["sub"]?.jsonObject?.get("subs")?.jsonArray
                    ?: return@runCatching
                subs.forEach { el ->
                    val obj = el.jsonObject
                    val id = obj["id"]?.jsonPrimitive?.content ?: return@forEach
                    val name = obj["native_name"]?.jsonPrimitive?.content
                        ?: obj["videoname"]?.jsonPrimitive?.content
                        ?: cleaned
                    val lang = obj["lang"]?.jsonObject?.get("desc")?.jsonPrimitive?.content ?: "中文"
                    val fmt = obj["subtype"]?.jsonPrimitive?.content?.lowercase()?.ifBlank { "srt" } ?: "srt"
                    results += OnlineSubtitleItem(
                        id = "assrt:$id",
                        title = name,
                        language = lang,
                        format = fmt,
                        downloadUrl = "https://api.assrt.net/v1/sub/detail?id=$id",
                        source = "Assrt"
                    )
                }
            }
        }

        // Rank bilingual > Simplified Chinese > Traditional Chinese > others
        results.sortedByDescending { item ->
            val l = "${item.language} ${item.title}".lowercase()
            when {
                l.contains("双语") || l.contains("中英") -> 100
                l.contains("简") || l.contains("chs") || l.contains("zh-cn") -> 80
                l.contains("繁") || l.contains("cht") -> 60
                l.contains("中") || l.contains("zh") -> 50
                else -> 10
            }
        }
    }

    suspend fun downloadSubtitleText(item: OnlineSubtitleItem): String? = withContext(Dispatchers.IO) {
        runCatching {
            val detailUrl = if (item.source == "Assrt" && item.downloadUrl.contains("/sub/detail")) {
                val req = Request.Builder()
                    .url(item.downloadUrl)
                    .header("User-Agent", "Lamplit/0.3.0")
                    .build()
                okHttpClient.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) return@withContext null
                    val body = resp.body?.string().orEmpty()
                    val sub = json.parseToJsonElement(body).jsonObject["sub"]?.jsonObject?.get("subs")?.jsonArray
                        ?.firstOrNull()?.jsonObject ?: return@withContext null
                    val fileUrl = sub["filelist"]?.jsonArray?.firstOrNull { el ->
                        val fn = el.jsonObject["f"]?.jsonPrimitive?.content.orEmpty().lowercase()
                        fn.endsWith(".srt") || fn.endsWith(".vtt") || fn.endsWith(".ass")
                    }?.jsonObject?.get("url")?.jsonPrimitive?.content
                        ?: sub["url"]?.jsonPrimitive?.content
                    fileUrl ?: return@withContext null
                }
            } else {
                item.downloadUrl
            }
            val fileReq = Request.Builder()
                .url(detailUrl)
                .header("User-Agent", "Lamplit/0.3.0")
                .build()
            okHttpClient.newCall(fileReq).execute().use { resp ->
                if (!resp.isSuccessful) return@withContext null
                val bytes = resp.body?.bytes() ?: return@withContext null
                decodeBytesAuto(bytes)
            }
        }.getOrNull()
    }

    fun writeShiftedSubtitleFile(
        cacheDir: File,
        fileName: String,
        rawText: String,
        offsetMs: Long
    ): File {
        val dir = File(cacheDir, "subtitles").apply { mkdirs() }
        val safeName = fileName.replace(Regex("[^a-zA-Z0-9._-]"), "_")
        val out = File(dir, safeName)
        val shifted = if (offsetMs == 0L) rawText else shiftSrtOrVttTimestamps(rawText, offsetMs)
        out.writeText(shifted, Charsets.UTF_8)
        return out
    }

    companion object {
        private val TIMESTAMP_REGEX = Regex("(\\d{2}):(\\d{2}):(\\d{2})([,.])(\\d{3})")

        /**
         * Detects BOM / strict UTF-8 / falls back cleanly to GB18030 for legacy Chinese subtitles.
         */
        fun decodeBytesAuto(bytes: ByteArray): String {
            if (bytes.size >= 3 && bytes[0] == 0xEF.toByte() && bytes[1] == 0xBB.toByte() && bytes[2] == 0xBF.toByte()) {
                return String(bytes, 3, bytes.size - 3, Charsets.UTF_8)
            }
            if (bytes.size >= 2 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xFE.toByte()) {
                return String(bytes, 2, bytes.size - 2, Charsets.UTF_16LE)
            }
            if (bytes.size >= 2 && bytes[0] == 0xFE.toByte() && bytes[1] == 0xFF.toByte()) {
                return String(bytes, 2, bytes.size - 2, Charsets.UTF_16BE)
            }
            return try {
                val decoder = Charsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                decoder.decode(ByteBuffer.wrap(bytes)).toString()
            } catch (_: Exception) {
                runCatching { String(bytes, Charset.forName("GB18030")) }
                    .getOrElse { String(bytes, Charsets.UTF_8) }
            }
        }

        /**
         * Shifts every SRT/VTT cue timestamp by [offsetMs] (clamped at 00:00:00,000).
         */
        fun shiftSrtOrVttTimestamps(content: String, offsetMs: Long): String {
            if (offsetMs == 0L) return content
            return TIMESTAMP_REGEX.replace(content) { m ->
                val h = m.groupValues[1].toLong()
                val min = m.groupValues[2].toLong()
                val sec = m.groupValues[3].toLong()
                val sep = m.groupValues[4]
                val ms = m.groupValues[5].toLong()
                val total = (h * 3_600_000L + min * 60_000L + sec * 1_000L + ms + offsetMs).coerceAtLeast(0L)
                val nh = total / 3_600_000L
                val nmin = (total % 3_600_000L) / 60_000L
                val nsec = (total % 60_000L) / 1_000L
                val nms = total % 1_000L
                "%02d:%02d:%02d%s%03d".format(nh, nmin, nsec, sep, nms)
            }
        }
    }
}
