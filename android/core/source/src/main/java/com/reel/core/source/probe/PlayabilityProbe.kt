package com.reel.core.source.probe

import com.reel.core.model.Episode
import com.reel.core.model.PlayRoute
import com.reel.core.model.RouteType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import javax.inject.Inject
import javax.inject.Singleton

data class ProbeResult(
    val passed: Boolean,
    val latencyMs: Int? = null,
    val reason: String = ""
)

class ProbeMetricsCollector {
    val m3u8IndexRequests = AtomicInteger(0)
    val segmentRequests = AtomicInteger(0)
    val parseApiRequests = AtomicInteger(0)
    val cloudShareRequests = AtomicInteger(0)
    val skippedDeadSitePairs = AtomicInteger(0)
    val skippedNonDirectRoutes = AtomicInteger(0)

    val resolvePlayUrlMs = AtomicLong(0L)
    val m3u8IndexMs = AtomicLong(0L)
    val segmentProbeMs = AtomicLong(0L)
    val parseApiMs = AtomicLong(0L)
    val cloudShareMs = AtomicLong(0L)

    fun totalRequests(): Int =
        m3u8IndexRequests.get() + segmentRequests.get() + parseApiRequests.get() + cloudShareRequests.get()
}

/**
 * Deep playability health checker (Appendix §3):
 * - Tight probe timeouts by default: connect 2s, read(TTFB) 3s, overall single request 5s.
 * - m3u8: parses index (handles master -> variant) and probes FIRST media segment Range bytes=0-65535;
 *   speed metric is TTFB (time to first byte).
 * - mp4/progressive: Range bytes=0-65535, checks 200/206 + non-HTML first byte.
 * - multi-episode series: probes first episode AND middle episode.
 * - uses the exact same HTTP headers as real playback.
 * - cloud-drive routes: NEVER counted as playable; only checks share link liveness.
 */
@Singleton
class PlayabilityProbe @Inject constructor(
    private val baseClient: OkHttpClient
) {
    private val tightClient: OkHttpClient by lazy {
        baseClient.newBuilder()
            .connectTimeout(2, TimeUnit.SECONDS)
            .readTimeout(3, TimeUnit.SECONDS)
            .writeTimeout(3, TimeUnit.SECONDS)
            .callTimeout(5, TimeUnit.SECONDS)
            .retryOnConnectionFailure(false)
            .build()
    }

    suspend fun probeRoute(
        route: PlayRoute,
        timeoutMs: Long = 5_000L,
        useTightTimeouts: Boolean = true,
        metrics: ProbeMetricsCollector? = null
    ): ProbeResult = withContext(Dispatchers.IO) {
        if (route.routeType == RouteType.CLOUD_DRIVE) {
            return@withContext ProbeResult(passed = false, reason = "网盘线路不计入可播依据")
        }
        val eps = route.episodes
        if (eps.isEmpty()) {
            return@withContext ProbeResult(passed = false, reason = "无剧集地址")
        }
        val targets = selectProbeEpisodes(eps)
        var totalTtfb = 0
        var count = 0
        for (ep in targets) {
            val res = withTimeoutOrNull(timeoutMs) {
                probeSingleUrl(ep.playUrl, route.headers + ep.headers, useTightTimeouts, metrics)
            } ?: ProbeResult(passed = false, reason = "测活超时")
            if (!res.passed) {
                return@withContext ProbeResult(passed = false, reason = "${ep.name}: ${res.reason}")
            }
            res.latencyMs?.let { totalTtfb += it; count++ }
        }
        ProbeResult(
            passed = true,
            latencyMs = if (count > 0) totalTtfb / count else null,
            reason = "ok"
        )
    }

    fun selectProbeEpisodes(episodes: List<Episode>): List<Episode> {
        if (episodes.size <= 1) return episodes
        val midIdx = episodes.size / 2
        return if (midIdx == 0) listOf(episodes.first()) else listOf(episodes.first(), episodes[midIdx])
    }

    suspend fun probeSingleUrl(
        rawUrl: String,
        extraHeaders: Map<String, String> = emptyMap(),
        useTightTimeouts: Boolean = true,
        metrics: ProbeMetricsCollector? = null
    ): ProbeResult = withContext(Dispatchers.IO) {
        val resolveStart = System.currentTimeMillis()
        val (cleanUrl, headers) = extractUrlAndHeaders(rawUrl, extraHeaders)
        metrics?.resolvePlayUrlMs?.addAndGet(System.currentTimeMillis() - resolveStart)

        if (!cleanUrl.startsWith("http://", true) && !cleanUrl.startsWith("https://", true)) {
            return@withContext ProbeResult(passed = false, reason = "非 HTTP 直链")
        }
        val http = if (useTightTimeouts) tightClient else baseClient
        if (cleanUrl.contains(".m3u8", ignoreCase = true)) {
            probeM3u8(http, cleanUrl, headers, depth = 0, metrics = metrics)
        } else {
            probeRangeSegment(http, cleanUrl, headers, metrics = metrics)
        }
    }

    private fun probeM3u8(
        http: OkHttpClient,
        playlistUrl: String,
        headers: Map<String, String>,
        depth: Int,
        metrics: ProbeMetricsCollector?
    ): ProbeResult {
        if (depth > 2) return ProbeResult(passed = false, reason = "m3u8 嵌套过深")
        val start = System.currentTimeMillis()
        metrics?.m3u8IndexRequests?.incrementAndGet()
        val req = buildRequest(playlistUrl, headers)
        return runCatching {
            http.newCall(req).execute().use { resp ->
                metrics?.m3u8IndexMs?.addAndGet(System.currentTimeMillis() - start)
                if (!resp.isSuccessful) {
                    return@runCatching ProbeResult(passed = false, reason = "m3u8 索引 HTTP ${resp.code}")
                }
                val body = resp.body?.string().orEmpty()
                if (!body.contains("#EXTM3U", ignoreCase = true)) {
                    return@runCatching ProbeResult(passed = false, reason = "响应不是有效 m3u8")
                }
                // Always resolve relative URIs against the FINAL post-redirect URL (resp.request.url)
                val base = resp.request.url

                val lines = body.lineSequence().map { it.trim() }.filter { it.isNotBlank() }.toList()
                val streamInfIdx = lines.indexOfFirst { it.startsWith("#EXT-X-STREAM-INF", ignoreCase = true) }
                val isMaster = streamInfIdx >= 0
                val firstEntry = if (isMaster) {
                    lines.drop(streamInfIdx + 1).firstOrNull { !it.startsWith("#") }
                } else {
                    lines.firstOrNull { !it.startsWith("#") }
                } ?: return@runCatching ProbeResult(passed = false, reason = "m3u8 无分片条目")
                val resolved = base.resolve(firstEntry)?.toString()
                    ?: return@runCatching ProbeResult(passed = false, reason = "无法解析分片地址")

                if (isMaster || resolved.contains(".m3u8", ignoreCase = true)) {
                    probeM3u8(http, resolved, headers, depth + 1, metrics)
                } else {
                    val segRes = probeRangeSegment(http, resolved, headers, metrics)
                    if (segRes.passed) {
                        // Speed metric = TTFB of first segment
                        segRes
                    } else {
                        ProbeResult(passed = false, reason = "首分片不可达: ${segRes.reason}")
                    }
                }
            }
        }.getOrElse { e ->
            metrics?.m3u8IndexMs?.addAndGet(System.currentTimeMillis() - start)
            ProbeResult(passed = false, reason = "m3u8 请求失败: ${e.javaClass.simpleName}")
        }
    }

    /**
     * Probes first 64KB via Range header and measures TTFB (time until first byte arrives).
     * Falls back once to plain GET (reading only 1 byte before closing) if CDN rejects Range (400/403/416/501),
     * matching ExoPlayer HLS segment fetch behavior.
     */
    private fun probeRangeSegment(
        http: OkHttpClient,
        url: String,
        headers: Map<String, String>,
        metrics: ProbeMetricsCollector?,
        useRange: Boolean = true
    ): ProbeResult {
        val start = System.currentTimeMillis()
        metrics?.segmentRequests?.incrementAndGet()
        val req = buildRequest(url, headers, rangeHeader = if (useRange) "bytes=0-65535" else null)
        return runCatching {
            http.newCall(req).execute().use { resp ->
                if (useRange && resp.code in setOf(400, 403, 416, 501)) {
                    metrics?.segmentProbeMs?.addAndGet(System.currentTimeMillis() - start)
                    return@runCatching probeRangeSegment(http, url, headers, metrics, useRange = false)
                }
                if (resp.code != 200 && resp.code != 206) {
                    metrics?.segmentProbeMs?.addAndGet(System.currentTimeMillis() - start)
                    return@runCatching ProbeResult(passed = false, reason = "HTTP ${resp.code}")
                }
                val contentType = resp.header("Content-Type").orEmpty().lowercase()
                if (contentType.contains("text/html")) {
                    metrics?.segmentProbeMs?.addAndGet(System.currentTimeMillis() - start)
                    return@runCatching ProbeResult(passed = false, reason = "返回 HTML 页面而非媒体流")
                }
                val stream = resp.body?.byteStream()
                    ?: run {
                        metrics?.segmentProbeMs?.addAndGet(System.currentTimeMillis() - start)
                        return@runCatching ProbeResult(passed = false, reason = "空响应体")
                    }
                val firstByte = stream.read()
                val ttfb = (System.currentTimeMillis() - start).toInt()
                metrics?.segmentProbeMs?.addAndGet(ttfb.toLong())
                if (firstByte == -1) {
                    return@runCatching ProbeResult(passed = false, reason = "媒体字节为空")
                }
                ProbeResult(passed = true, latencyMs = ttfb, reason = "ok")
            }
        }.getOrElse { e ->
            metrics?.segmentProbeMs?.addAndGet(System.currentTimeMillis() - start)
            ProbeResult(passed = false, reason = e.javaClass.simpleName)
        }
    }

    suspend fun probeCloudShareAlive(
        shareUrl: String,
        metrics: ProbeMetricsCollector? = null
    ): Boolean? = withContext(Dispatchers.IO) {
        val clean = shareUrl.substringBefore('|').trim()
        if (!clean.startsWith("http://", true) && !clean.startsWith("https://", true)) return@withContext null
        val start = System.currentTimeMillis()
        metrics?.cloudShareRequests?.incrementAndGet()
        runCatching {
            val req = Request.Builder()
                .url(clean)
                .header("User-Agent", DEFAULT_UA)
                .build()
            tightClient.newCall(req).execute().use { resp ->
                metrics?.cloudShareMs?.addAndGet(System.currentTimeMillis() - start)
                if (resp.code == 404 || resp.code == 410) return@runCatching false
                if (!resp.isSuccessful) return@runCatching null
                val body = resp.body?.string().orEmpty().take(16_384).lowercase()
                val deadMarkers = listOf("分享已取消", "链接已失效", "已过期", "文件不存在", "分享不存在", "file not found", "share_not_found")
                deadMarkers.none { body.contains(it) }
            }
        }.onFailure {
            metrics?.cloudShareMs?.addAndGet(System.currentTimeMillis() - start)
        }.getOrNull()
    }

    private fun buildRequest(url: String, headers: Map<String, String>, rangeHeader: String? = null): Request {
        val b = Request.Builder().url(url)
        headers.forEach { (k, v) -> b.header(k, v) }
        if (rangeHeader != null) b.header("Range", rangeHeader)
        return b.build()
    }

    private fun extractUrlAndHeaders(rawUrl: String, extraHeaders: Map<String, String>): Pair<String, Map<String, String>> {
        val merged = linkedMapOf<String, String>()
        fun putCaseInsensitive(rawKey: String, rawVal: String) {
            val k = rawKey.trim()
            val v = rawVal.trim()
            if (k.isBlank() || v.isBlank()) return
            val existingKey = merged.keys.firstOrNull { it.equals(k, ignoreCase = true) }
            if (existingKey != null && existingKey != k) merged.remove(existingKey)
            merged[k] = v
        }
        putCaseInsensitive("User-Agent", DEFAULT_UA)
        extraHeaders.forEach { (k, v) -> putCaseInsensitive(k, v) }
        val pipe = rawUrl.indexOf('|')
        if (pipe < 0) return rawUrl.trim() to merged
        val clean = rawUrl.substring(0, pipe).trim()
        rawUrl.substring(pipe + 1).split("&").forEach { pair ->
            val eq = pair.indexOf('=')
            if (eq > 0) {
                val k = pair.substring(0, eq).trim()
                val rawVal = pair.substring(eq + 1).trim()
                val v = runCatching {
                    java.net.URLDecoder.decode(rawVal, "UTF-8")
                }.getOrDefault(rawVal)
                putCaseInsensitive(k, v)
            }
        }
        return clean to merged
    }

    companion object {
        private const val DEFAULT_UA = "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/126.0 Mobile Safari/537.36"
    }
}
