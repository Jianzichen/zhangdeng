package com.reel.core.live

import com.reel.core.model.LiveChannel

object LivePlaylistParser {

    fun parse(content: String): List<LiveChannel> {
        val text = content.removePrefix("\uFEFF").trim()
        if (text.isBlank()) return emptyList()
        return if (text.contains("#EXTM3U", ignoreCase = true) || text.contains("#EXTINF", ignoreCase = true)) {
            parseM3u(text)
        } else {
            parseTxt(text)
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
                if (pendingName.isNotBlank() && line.startsWith("http", ignoreCase = true)) {
                    val key = "$pendingGroup|$pendingName"
                    val ch = channels.getOrPut(key) { MutableChannel(pendingName, pendingGroup, pendingLogo) }
                    if (line !in ch.streams) ch.streams += line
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
            if (line.contains(",#genre#", ignoreCase = true)) {
                currentGroup = line.substringBefore(",#genre#").trim().ifBlank { "默认" }
                continue
            }
            val comma = line.indexOf(',')
            if (comma <= 0) continue
            val name = line.substring(0, comma).trim()
            val urlsPart = line.substring(comma + 1).trim()
            val urls = urlsPart.split("#").map { it.trim() }.filter { it.startsWith("http", ignoreCase = true) }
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

    private fun extractAttr(line: String, attr: String): String {
        val regex = Regex("""$attr="([^"]*)"""", RegexOption.IGNORE_CASE)
        return regex.find(line)?.groupValues?.getOrNull(1)?.trim().orEmpty()
    }

    private class MutableChannel(val name: String, val group: String, val logo: String?) {
        val streams = mutableListOf<String>()
    }
}
