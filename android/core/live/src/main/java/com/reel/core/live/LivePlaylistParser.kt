package com.reel.core.live

import com.reel.core.model.LiveChannel
import org.json.JSONArray
import org.json.JSONObject

object LivePlaylistParser {

    fun parse(content: String): List<LiveChannel> {
        val text = content.removePrefix("\uFEFF").trim()
        if (text.isBlank()) return emptyList()
        if (text.startsWith("[") || text.startsWith("{")) {
            val fromJson = parseTvBoxJson(text)
            if (fromJson.isNotEmpty()) return fromJson
        }
        return if (text.contains("#EXTM3U", ignoreCase = true) || text.contains("#EXTINF", ignoreCase = true)) {
            parseM3u(text).ifEmpty { parseTxt(text) }
        } else {
            parseTxt(text)
        }
    }

    /**
     * If content is a TVBox config JSON wrapper `{"lives":[{"url":"..."}]}`, extract candidate live URLs.
     */
    fun extractNestedLiveUrls(content: String): List<String> {
        val text = content.removePrefix("\uFEFF").trim()
        if (!text.startsWith("{")) return emptyList()
        return runCatching {
            val root = JSONObject(text)
            val lives = root.optJSONArray("lives") ?: return emptyList()
            buildList {
                for (i in 0 until lives.length()) {
                    val item = lives.optJSONObject(i) ?: continue
                    val direct = item.optString("url").trim()
                    if (isSupportedStreamUrl(direct)) add(direct)
                    val channels = item.optJSONArray("channels")
                    if (channels != null) {
                        for (j in 0 until channels.length()) {
                            val ch = channels.optJSONObject(j) ?: continue
                            val urls = ch.optJSONArray("urls") ?: continue
                            for (k in 0 until urls.length()) {
                                val u = urls.optString(k).trim()
                                if (u.startsWith("proxy://") || isSupportedStreamUrl(u)) add(u)
                            }
                        }
                    }
                }
            }
        }.getOrDefault(emptyList())
    }

    private fun parseTvBoxJson(text: String): List<LiveChannel> {
        val channels = linkedMapOf<String, MutableChannel>()
        runCatching {
            val array = when {
                text.startsWith("[") -> JSONArray(text)
                text.startsWith("{") -> {
                    val obj = JSONObject(text)
                    obj.optJSONArray("channels") ?: obj.optJSONArray("lives") ?: return emptyList()
                }
                else -> return emptyList()
            }
            for (i in 0 until array.length()) {
                val entry = array.optJSONObject(i) ?: continue
                val subChannels = entry.optJSONArray("channels")
                if (subChannels != null) {
                    val group = entry.optString("name").trim().ifBlank { "默认" }
                    for (j in 0 until subChannels.length()) {
                        val chObj = subChannels.optJSONObject(j) ?: continue
                        val name = chObj.optString("name").trim()
                        val urlsArr = chObj.optJSONArray("urls") ?: continue
                        val urls = (0 until urlsArr.length())
                            .mapNotNull { urlsArr.optString(it)?.let(::cleanStreamUrl) }
                            .filter(::isSupportedStreamUrl)
                        if (name.isNotBlank() && urls.isNotEmpty()) {
                            val key = "$group|$name"
                            val ch = channels.getOrPut(key) { MutableChannel(name, group, null) }
                            urls.forEach { if (it !in ch.streams) ch.streams += it }
                        }
                    }
                } else {
                    val name = entry.optString("name").trim()
                    val group = entry.optString("group").trim().ifBlank { "默认" }
                    val singleUrl = entry.optString("url").trim()
                    val urlsArr = entry.optJSONArray("urls")
                    val urls = buildList {
                        if (singleUrl.isNotBlank()) add(cleanStreamUrl(singleUrl))
                        if (urlsArr != null) {
                            for (k in 0 until urlsArr.length()) {
                                add(cleanStreamUrl(urlsArr.optString(k)))
                            }
                        }
                    }.filter(::isSupportedStreamUrl)
                    if (name.isNotBlank() && urls.isNotEmpty()) {
                        val key = "$group|$name"
                        val ch = channels.getOrPut(key) { MutableChannel(name, group, null) }
                        urls.forEach { if (it !in ch.streams) ch.streams += it }
                    }
                }
            }
        }
        return channels.values.mapIndexed { idx, ch ->
            LiveChannel(
                id = "${ch.group}:${ch.name}",
                number = idx + 1,
                name = ch.name,
                group = ch.group,
                streams = ch.streams,
                logoUrl = ch.logo
            )
        }
    }

    private fun parseM3u(text: String): List<LiveChannel> {
        val channels = linkedMapOf<String, MutableChannel>()
        var pendingName = ""
        var pendingGroup = "默认"
        var pendingLogo: String? = null

        for (rawLine in text.lineSequence()) {
            val line = rawLine.trim()
            if (line.isBlank()) continue
            if (line.startsWith("#EXTINF", ignoreCase = true)) {
                pendingGroup = extractAttr(line, "group-title").ifBlank { "默认" }
                pendingLogo = extractAttr(line, "tvg-logo").ifBlank { null }
                pendingName = line.substringAfterLast(',', "").trim()
                    .ifBlank { extractAttr(line, "tvg-name") }
            } else if (!line.startsWith("#")) {
                val cleaned = cleanStreamUrl(line)
                if (pendingName.isNotBlank() && isSupportedStreamUrl(cleaned)) {
                    val key = "$pendingGroup|$pendingName"
                    val ch = channels.getOrPut(key) { MutableChannel(pendingName, pendingGroup, pendingLogo) }
                    if (cleaned !in ch.streams) ch.streams += cleaned
                }
                pendingName = ""
            }
        }
        return channels.values.mapIndexed { idx, ch ->
            LiveChannel(
                id = "${ch.group}:${ch.name}",
                number = idx + 1,
                name = ch.name,
                group = ch.group,
                streams = ch.streams,
                logoUrl = ch.logo
            )
        }
    }

    private fun parseTxt(text: String): List<LiveChannel> {
        val channels = linkedMapOf<String, MutableChannel>()
        var currentGroup = "默认"
        for (rawLine in text.lineSequence()) {
            val line = rawLine.trim()
            if (line.isBlank() || line.startsWith("#")) continue
            if (line.contains(",#genre#", ignoreCase = true) || line.contains("，#genre#", ignoreCase = true)) {
                currentGroup = line.substringBefore(",#genre#").substringBefore("，#genre#").trim().ifBlank { "默认" }
                continue
            }
            val sepIdx = findTxtSeparator(line)
            if (sepIdx <= 0) continue
            val name = line.substring(0, sepIdx).trim()
            val urlsPart = line.substring(sepIdx + 1).trim()
            val urls = urlsPart.split("#")
                .map { cleanStreamUrl(it) }
                .filter(::isSupportedStreamUrl)
            if (name.isBlank() || urls.isEmpty()) continue
            val key = "$currentGroup|$name"
            val ch = channels.getOrPut(key) { MutableChannel(name, currentGroup, null) }
            urls.forEach { if (it !in ch.streams) ch.streams += it }
        }
        return channels.values.mapIndexed { idx, ch ->
            LiveChannel(
                id = "${ch.group}:${ch.name}",
                number = idx + 1,
                name = ch.name,
                group = ch.group,
                streams = ch.streams
            )
        }
    }

    private fun findTxtSeparator(line: String): Int {
        val comma = line.indexOf(',')
        if (comma > 0) return comma
        val cnComma = line.indexOf('，')
        if (cnComma > 0) return cnComma
        return line.indexOf('\t')
    }

    private fun isSupportedStreamUrl(url: String): Boolean {
        val lower = url.lowercase()
        return lower.startsWith("http://") ||
            lower.startsWith("https://") ||
            lower.startsWith("rtsp://") ||
            lower.startsWith("rtmp://")
    }

    private fun cleanStreamUrl(raw: String): String {
        val trimmed = raw.trim()
        // Many Chinese IPTV TXT/M3U lists append "$线路备注" (e.g. http://.../cctv1.m3u8$电信源);
        // strip trailing $label while preserving |User-Agent=... inline headers.
        val pipeIdx = trimmed.indexOf('|')
        return if (pipeIdx > 0) {
            val urlPart = trimmed.substring(0, pipeIdx).substringBefore('$').trim()
            val headerPart = trimmed.substring(pipeIdx).trim()
            "$urlPart$headerPart"
        } else {
            trimmed.substringBefore('$').trim()
        }
    }

    private fun extractAttr(line: String, attr: String): String {
        val regex = Regex("""$attr="([^"]*)"""", RegexOption.IGNORE_CASE)
        return regex.find(line)?.groupValues?.getOrNull(1)?.trim().orEmpty()
    }

    private class MutableChannel(val name: String, val group: String, val logo: String?) {
        val streams = mutableListOf<String>()
    }
}
