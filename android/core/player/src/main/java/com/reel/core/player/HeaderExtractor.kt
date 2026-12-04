package com.reel.core.player

import java.net.URLDecoder

data class MediaRequest(
    val cleanUrl: String,
    val headers: Map<String, String>
)

object HeaderExtractor {
    private const val DEFAULT_UA = "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/126.0 Mobile Safari/537.36"

    /**
     * Parses URLs with inline headers like `https://cdn/a.m3u8|Referer=https://ref.com&User-Agent=UA`
     * and merges them with route-level headers.
     */
    fun extract(rawUrl: String, routeHeaders: Map<String, String> = emptyMap()): MediaRequest {
        val merged = linkedMapOf<String, String>()
        fun putCaseInsensitive(rawKey: String, rawVal: String) {
            val k = rawKey.trim()
            val v = rawVal.trim()
            if (k.isBlank() || v.isBlank()) return
            val existingKey = merged.keys.firstOrNull { it.equals(k, ignoreCase = true) }
            if (existingKey != null && existingKey != k) {
                merged.remove(existingKey)
            }
            merged[k] = v
        }

        putCaseInsensitive("User-Agent", DEFAULT_UA)
        routeHeaders.forEach { (k, v) -> putCaseInsensitive(k, v) }

        val pipeIdx = rawUrl.indexOf('|')
        if (pipeIdx < 0) {
            return MediaRequest(cleanUrl = rawUrl.trim(), headers = merged)
        }

        val cleanUrl = rawUrl.substring(0, pipeIdx).trim()
        val headerPart = rawUrl.substring(pipeIdx + 1)
        headerPart.split("&").forEach { pair ->
            val eq = pair.indexOf('=')
            if (eq > 0) {
                val k = pair.substring(0, eq).trim()
                val v = runCatching {
                    URLDecoder.decode(pair.substring(eq + 1).trim(), "UTF-8")
                }.getOrDefault(pair.substring(eq + 1).trim())
                putCaseInsensitive(k, v)
            }
        }
        return MediaRequest(cleanUrl = cleanUrl, headers = merged)
    }
}
