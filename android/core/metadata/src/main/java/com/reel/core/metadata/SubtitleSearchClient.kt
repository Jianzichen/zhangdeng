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
        val cleaned = cleanAdSubtitleCues(rawText)
        val shifted = if (offsetMs == 0L) cleaned else shiftSrtOrVttTimestamps(cleaned, offsetMs)
        out.writeText(shifted, Charsets.UTF_8)
        return out
    }

    companion object {
        private val TIMESTAMP_REGEX = Regex("(\\d{2}):(\\d{2}):(\\d{2})([,.])(\\d{3})")
        private val SUB_AD_GAMBLING_REGEX = Regex(
            """(?i)(澳门(威尼斯|新葡京|永利|银河|金沙|美高梅|皇冠|太阳城|线上|赌场|官方)|威尼斯人|新葡京|太阳城娱乐|真人荷官|真人发牌|在线荷官|棋牌娱乐|首存送|注册送彩金|高额返水|免费试玩.{0,8}(网址|域名|注册)|专业博彩|官方直营.{0,6}(棋牌|娱乐|博彩))"""
        )
        private val SUB_AD_SPAM_URL_REGEX = Regex(
            """(?i)((最新网址|官方网址|备用网址|永久域名|下载APP|加微信|联系微信|加QQ|电报群|飞机群|t\.me/)\s*[:：]?\s*\S+|https?://\S+\.(cc|vip|xyz|top|bet|win|app|me|club|icu)\b|\bwww\.[a-z0-9-]+\.(cc|vip|xyz|top|bet|win|app|me|club|icu)\b)"""
        )

        /**
         * Strips high-confidence gambling/marquee/spam-URL ad cues from SRT/VTT cue blocks
         * and ASS `Dialogue:` lines without touching normal dialogue or headers.
         */
        fun cleanAdSubtitleCues(content: String): String {
            if (content.isBlank()) return content
            val normalized = content.replace("\r\n", "\n").replace("\r", "\n")
            val isAss = normalized.contains("[Events]") && normalized.contains("Dialogue:")
            if (isAss) {
                return normalized.lineSequence()
                    .filter { line ->
                        if (!line.startsWith("Dialogue:", ignoreCase = true)) true
                        else !isAdCueText(line)
                    }
                    .joinToString("\n")
            }
            // SRT / VTT cue blocks separated by blank lines
            val blocks = normalized.split(Regex("\n{2,}"))
            val kept = blocks.filter { block ->
                val trimmed = block.trim()
                if (trimmed.isEmpty()) return@filter false
                if (trimmed.startsWith("WEBVTT", ignoreCase = true) || trimmed.startsWith("NOTE")) return@filter true
                !isAdCueText(trimmed)
            }
            return kept.joinToString("\n\n")
        }

        private fun isAdCueText(text: String): Boolean =
            SUB_AD_GAMBLING_REGEX.containsMatchIn(text) || SUB_AD_SPAM_URL_REGEX.containsMatchIn(text)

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
