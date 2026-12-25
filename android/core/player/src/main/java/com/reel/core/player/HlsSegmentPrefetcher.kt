package com.reel.core.player

import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.net.URI
import java.nio.charset.StandardCharsets
import java.util.LinkedHashMap
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * Pure HLS media playlist parser used by [HlsSegmentPrefetcher].
 * Extracts ordered media segment URLs and ignores master playlists or byte-range playlists.
 */
object HlsPlaylistParser {
    fun parseMediaSegments(playlistUrl: String, playlistBody: String): List<String> {
        if (!playlistBody.contains("#EXTM3U")) return emptyList()
        // Master playlist selects variants; wait for the actual media playlist
        if (playlistBody.contains("#EXT-X-STREAM-INF")) return emptyList()
        // Byte-range playlists reuse the same URI with different offsets; skip to avoid cache key collisions
        if (playlistBody.contains("#EXT-X-BYTERANGE")) return emptyList()
        if (!playlistBody.contains("#EXTINF")) return emptyList()

        val baseUri = runCatching { URI(playlistUrl) }.getOrNull() ?: return emptyList()
        val result = ArrayList<String>(64)
        for (rawLine in playlistBody.lineSequence()) {
            val line = rawLine.trim()
            if (line.isEmpty() || line.startsWith("#")) continue
            val resolved = resolveUrl(baseUri, line) ?: continue
            if (resolved.startsWith("http://", ignoreCase = true) ||
                resolved.startsWith("https://", ignoreCase = true)
            ) {
                result.add(resolved)
            }
        }
        return result
    }

    internal fun resolveUrl(baseUri: URI, ref: String): String? = runCatching {
        if (ref.startsWith("http://", ignoreCase = true) || ref.startsWith("https://", ignoreCase = true)) {
            ref
        } else {
            baseUri.resolve(ref).toString()
        }
    }.getOrNull()

    fun looksLikePlaylistUrl(url: String): Boolean {
        val lower = url.lowercase()
        return lower.contains(".m3u8") || lower.contains("m3u8?") || lower.contains("type=m3u8")
    }
}

/**
 * In-process multi-threaded HLS segment prefetcher with bounded LRU memory cache
 * and automatic rate-limit circuit breaker (429 / 403 / 503 or consecutive failures).
 */
class HlsSegmentPrefetcher(
    private val okHttpClient: OkHttpClient,
    private val headers: Map<String, String> = emptyMap(),
    private val maxCacheBytes: Int = 24 * 1024 * 1024,
    private val concurrency: Int = 3,
    private val prefetchAhead: Int = 4,
    private val maxSingleSegmentBytes: Int = 6 * 1024 * 1024
) {
    private class InFlightDownload {
        val latch = CountDownLatch(1)
        @Volatile var data: ByteArray? = null
        @Volatile var call: Call? = null
    }

    private val closed = AtomicBoolean(false)
    private val circuitTripped = AtomicBoolean(false)
    private val consecutiveFailures = AtomicInteger(0)

    private val cacheLock = Any()
    private val cache = object : LinkedHashMap<String, ByteArray>(32, 0.75f, true) {}
    private var cachedBytes: Int = 0

    @Volatile private var segmentUrls: List<String> = emptyList()
    private val segmentIndexMap = ConcurrentHashMap<String, Int>()
    private val inFlight = ConcurrentHashMap<String, InFlightDownload>()

    private val executor: ExecutorService = Executors.newFixedThreadPool(
        concurrency.coerceIn(1, 4)
    ) { runnable ->
        Thread(runnable, "Lamplit-HlsPrefetch").apply {
            isDaemon = true
            priority = Thread.NORM_PRIORITY - 1
        }
    }
    private val delayedPrefetchExecutor = Executors.newSingleThreadScheduledExecutor { runnable ->
        Thread(runnable, "Lamplit-HlsPrefetchDelay").apply {
            isDaemon = true
            priority = Thread.NORM_PRIORITY - 1
        }
    }
    private val firstFramePrefetchScheduled = AtomicBoolean(false)

    val isCircuitTripped: Boolean
        get() = circuitTripped.get()

    fun isKnownSegment(url: String): Boolean = segmentIndexMap.containsKey(url)

    fun onMediaPlaylistLoaded(playlistUrl: String, playlistBody: String) {
        if (closed.get() || circuitTripped.get() || maxCacheBytes <= 0) return
        val segments = HlsPlaylistParser.parseMediaSegments(playlistUrl, playlistBody)
        if (segments.isEmpty()) return
        segmentUrls = segments
        segmentIndexMap.clear()
        segments.forEachIndexed { idx, url -> segmentIndexMap[url] = idx }
        firstFramePrefetchScheduled.set(false)
        // Intentionally do NOT call scheduleAheadFrom(0) here so ExoPlayer gets 100% exclusive bandwidth
        // for segment 0 (fastest first frame). Prefetch starts cleanly after segment 0 is requested.
    }

    /**
     * Returns prefetched bytes if cached or currently in-flight, and triggers prefetch of upcoming segments.
     * Returns null if not available (caller should fall back to normal upstream DataSource).
     */
    fun takeOrAwaitSegment(url: String, waitTimeoutMs: Long = 6_000L): ByteArray? {
        if (closed.get()) return null
        val idx = segmentIndexMap[url]
        if (idx != null && !circuitTripped.get()) {
            if (idx == 0) {
                // Give segment 0 a brief 250ms head start before warming segments 1..N
                if (firstFramePrefetchScheduled.compareAndSet(false, true)) {
                    runCatching {
                        delayedPrefetchExecutor.schedule({
                            if (!closed.get() && !circuitTripped.get()) {
                                scheduleAheadFrom(1)
                            }
                        }, 250L, TimeUnit.MILLISECONDS)
                    }
                }
            } else {
                scheduleAheadFrom(idx + 1)
            }
        }

        // 1. Immediate cache hit
        synchronized(cacheLock) {
            cache[url]?.let { return it }
        }

        // 2. Join an in-flight prefetch instead of opening a duplicate connection
        val pending = inFlight[url] ?: return null
        return try {
            if (pending.latch.await(waitTimeoutMs, TimeUnit.MILLISECONDS)) {
                pending.data
            } else {
                null
            }
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            null
        }
    }

    private fun scheduleAheadFrom(startIndex: Int) {
        if (closed.get() || circuitTripped.get() || maxCacheBytes <= 0) return
        val list = segmentUrls
        if (startIndex < 0 || startIndex >= list.size) return
        val endExclusive = (startIndex + prefetchAhead).coerceAtMost(list.size)
        for (i in startIndex until endExclusive) {
            val url = list[i]
            if (isCached(url) || inFlight.containsKey(url)) continue
            val slot = InFlightDownload()
            if (inFlight.putIfAbsent(url, slot) != null) continue
            runCatching {
                executor.execute {
                    downloadSegment(url, slot)
                }
            }.onFailure {
                inFlight.remove(url, slot)
                slot.latch.countDown()
            }
        }
    }

    private fun downloadSegment(url: String, slot: InFlightDownload) {
        try {
            if (closed.get() || circuitTripped.get()) return
            val reqBuilder = Request.Builder().url(url).get()
            headers.forEach { (k, v) ->
                if (k.isNotBlank() && v.isNotBlank()) reqBuilder.header(k, v)
            }
            val call = okHttpClient.newCall(reqBuilder.build())
            slot.call = call
            call.execute().use { resp ->
                if (resp.code == 429 || resp.code == 403 || resp.code == 503) {
                    // Rate-limit / WAF protection detected: trip circuit breaker and fall back to single-thread
                    circuitTripped.set(true)
                    return
                }
                if (!resp.isSuccessful) {
                    recordPrefetchFailure()
                    return
                }
                val contentLength = resp.body?.contentLength() ?: -1L
                if (contentLength > maxSingleSegmentBytes) {
                    // Too large to buffer in RAM; let ExoPlayer stream directly
                    return
                }
                val body = resp.body ?: return
                val bytes = readBoundedBytes(body.byteStream(), maxSingleSegmentBytes) ?: return
                consecutiveFailures.set(0)
                if (!closed.get()) {
                    putCache(url, bytes)
                    slot.data = bytes
                }
            }
        } catch (_: Throwable) {
            if (!closed.get()) {
                recordPrefetchFailure()
            }
        } finally {
            inFlight.remove(url, slot)
            slot.latch.countDown()
        }
    }

    private fun readBoundedBytes(stream: java.io.InputStream, maxBytes: Int): ByteArray? {
        val out = java.io.ByteArrayOutputStream()
        val buf = ByteArray(16 * 1024)
        var total = 0
        while (!closed.get()) {
            val n = stream.read(buf)
            if (n < 0) break
            total += n
            if (total > maxBytes) return null
            out.write(buf, 0, n)
        }
        return if (closed.get()) null else out.toByteArray()
    }

    private fun recordPrefetchFailure() {
        if (consecutiveFailures.incrementAndGet() >= 3) {
            circuitTripped.set(true)
        }
    }

    private fun isCached(url: String): Boolean = synchronized(cacheLock) {
        cache.containsKey(url)
    }

    private fun putCache(url: String, data: ByteArray) {
        if (data.size > maxCacheBytes) return
        synchronized(cacheLock) {
            cache.remove(url)?.let { cachedBytes -= it.size }
            while (cachedBytes + data.size > maxCacheBytes && cache.isNotEmpty()) {
                val eldest = cache.entries.iterator().next()
                cachedBytes -= eldest.value.size
                cache.remove(eldest.key)
            }
            cache[url] = data
            cachedBytes += data.size
        }
    }

    /**
     * Cancels all in-flight prefetch HTTP calls when the user seeks, freeing connection pool bandwidth
     * immediately for the new target segment.
     */
    fun cancelInFlightOnSeek() {
        val entries = inFlight.entries.toList()
        for ((k, slot) in entries) {
            runCatching { slot.call?.cancel() }
            slot.latch.countDown()
            inFlight.remove(k, slot)
        }
    }

    fun close() {
        if (!closed.compareAndSet(false, true)) return
        inFlight.values.forEach { slot ->
            runCatching { slot.call?.cancel() }
            slot.latch.countDown()
        }
        inFlight.clear()
        synchronized(cacheLock) {
            cache.clear()
            cachedBytes = 0
        }
        runCatching { delayedPrefetchExecutor.shutdownNow() }
        runCatching { executor.shutdownNow() }
    }
}

/**
 * ExoPlayer [DataSource] wrapper that transparently runs [HlsAdFilter] on `.m3u8` playlists
 * (both extension-based and Content-Type-based) and serves prefetched HLS segments from memory.
 * Falls back cleanly to [upstream] for non-HTTP streams, range requests, or cache misses.
 */
@OptIn(UnstableApi::class)
class HlsPrefetchDataSource(
    private val upstream: DataSource,
    private val prefetcherProvider: () -> HlsSegmentPrefetcher?,
    private val adFilterEnabledProvider: () -> Boolean = { true },
    private val onAdsFilteredProvider: () -> ((removedBlocks: Int, removedSeconds: Int) -> Unit)? = { null }
) : DataSource {

    private var memoryBytes: ByteArray? = null
    private var memoryPos: Int = 0
    private var memoryRemaining: Int = 0
    private var activeUri: Uri? = null
    private var usingUpstream: Boolean = false

    override fun addTransferListener(transferListener: TransferListener) {
        upstream.addTransferListener(transferListener)
    }

    override fun open(dataSpec: DataSpec): Long {
        memoryBytes = null
        memoryPos = 0
        memoryRemaining = 0
        usingUpstream = false
        activeUri = dataSpec.uri

        val url = dataSpec.uri.toString()
        val isHttp = url.startsWith("http://", ignoreCase = true) || url.startsWith("https://", ignoreCase = true)
        val isFullRequest = dataSpec.position == 0L && dataSpec.length == C.LENGTH_UNSET.toLong()

        if (!isHttp || !isFullRequest) {
            usingUpstream = true
            return upstream.open(dataSpec)
        }

        val prefetcher = prefetcherProvider()

        // 1. Intercept known media playlists (.m3u8 URLs) for Ad Filtering + background prefetch
        if (HlsPlaylistParser.looksLikePlaylistUrl(url)) {
            val bytes = readUpstreamFully(dataSpec, maxBytes = 2 * 1024 * 1024)
            if (bytes != null) {
                return servePlaylistBytes((upstream.uri ?: dataSpec.uri), bytes, prefetcher)
            }
            usingUpstream = true
            return upstream.open(dataSpec)
        }

        // 2. Serve known/cached segment from memory cache or join in-flight prefetch
        if (prefetcher != null) {
            val cached = prefetcher.takeOrAwaitSegment(url)
            if (cached != null) {
                memoryBytes = cached
                memoryPos = 0
                memoryRemaining = cached.size
                return cached.size.toLong()
            }
        }

        // 3. Normal upstream open — and if an extensionless URL returns an HLS Content-Type,
        //    still run HlsAdFilter + prefetch on the already-open stream (ZERO extra HTTP requests!)
        val len = upstream.open(dataSpec)
        val isKnownBinary = KNOWN_BINARY_EXT_REGEX.containsMatchIn(url.substringBefore('?'))
        if (!isKnownBinary && prefetcher?.isKnownSegment(url) != true && isHlsContentType(upstream.responseHeaders)) {
            val bytes = readOpenedUpstreamFully(len, maxBytes = 2 * 1024 * 1024)
            if (bytes != null) {
                return servePlaylistBytes((upstream.uri ?: dataSpec.uri), bytes, prefetcher)
            }
            // Stream exceeded 2MB (unexpected); reopen cleanly
            usingUpstream = true
            return upstream.open(dataSpec)
        }
        usingUpstream = true
        return len
    }

    private fun servePlaylistBytes(
        finalUri: Uri,
        rawBytes: ByteArray,
        prefetcher: HlsSegmentPrefetcher?
    ): Long {
        val finalUrl = finalUri.toString()
        val rawText = String(rawBytes, StandardCharsets.UTF_8)
        var effectiveText = rawText
        var effectiveBytes = rawBytes
        if (adFilterEnabledProvider() && rawText.contains("#EXTM3U")) {
            val filtered = HlsAdFilter.filter(finalUrl, rawText)
            if (filtered.removedBlocks > 0) {
                effectiveText = filtered.playlistBody
                effectiveBytes = effectiveText.toByteArray(StandardCharsets.UTF_8)
                onAdsFilteredProvider()?.invoke(filtered.removedBlocks, filtered.removedSeconds.toInt())
            }
        }
        prefetcher?.onMediaPlaylistLoaded(finalUrl, effectiveText)
        activeUri = finalUri
        memoryBytes = effectiveBytes
        memoryPos = 0
        memoryRemaining = effectiveBytes.size
        return effectiveBytes.size.toLong()
    }

    private fun isHlsContentType(headers: Map<String, List<String>>): Boolean {
        val values = headers.entries.firstOrNull { it.key.equals("Content-Type", ignoreCase = true) }?.value ?: return false
        return values.any { ct ->
            val lower = ct.lowercase()
            lower.contains("mpegurl") || lower.contains("m3u8")
        }
    }

    private fun readOpenedUpstreamFully(declaredLen: Long, maxBytes: Int): ByteArray? {
        try {
            if (declaredLen > maxBytes) {
                upstream.close()
                return null
            }
            val out = java.io.ByteArrayOutputStream()
            val buf = ByteArray(8 * 1024)
            var total = 0
            while (true) {
                val read = upstream.read(buf, 0, buf.size)
                if (read == C.RESULT_END_OF_INPUT) break
                if (read > 0) {
                    total += read
                    if (total > maxBytes) {
                        upstream.close()
                        return null
                    }
                    out.write(buf, 0, read)
                }
            }
            upstream.close()
            return out.toByteArray()
        } catch (e: IOException) {
            runCatching { upstream.close() }
            throw e
        }
    }

    private fun readUpstreamFully(dataSpec: DataSpec, maxBytes: Int): ByteArray? {
        val len = upstream.open(dataSpec)
        return readOpenedUpstreamFully(len, maxBytes)
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (usingUpstream) {
            return upstream.read(buffer, offset, length)
        }
        val bytes = memoryBytes ?: return C.RESULT_END_OF_INPUT
        if (memoryRemaining <= 0) return C.RESULT_END_OF_INPUT
        val toCopy = length.coerceAtMost(memoryRemaining)
        System.arraycopy(bytes, memoryPos, buffer, offset, toCopy)
        memoryPos += toCopy
        memoryRemaining -= toCopy
        return toCopy
    }

    override fun getUri(): Uri? = if (usingUpstream) upstream.uri else activeUri

    override fun getResponseHeaders(): Map<String, List<String>> =
        if (usingUpstream) upstream.responseHeaders else emptyMap()

    override fun close() {
        memoryBytes = null
        memoryPos = 0
        memoryRemaining = 0
        if (usingUpstream) {
            usingUpstream = false
            upstream.close()
        }
    }

    class Factory(
        private val upstreamFactory: DataSource.Factory,
        private val prefetcherProvider: () -> HlsSegmentPrefetcher?,
        private val adFilterEnabledProvider: () -> Boolean = { true },
        private val onAdsFilteredProvider: () -> ((removedBlocks: Int, removedSeconds: Int) -> Unit)? = { null }
    ) : DataSource.Factory {
        override fun createDataSource(): DataSource =
            HlsPrefetchDataSource(
                upstream = upstreamFactory.createDataSource(),
                prefetcherProvider = prefetcherProvider,
                adFilterEnabledProvider = adFilterEnabledProvider,
                onAdsFilteredProvider = onAdsFilteredProvider
            )
    }

    companion object {
        private val KNOWN_BINARY_EXT_REGEX = Regex("""(?i)\.(ts|mp4|mkv|m4s|m4a|aac|mp3|webm|flv|jpg|jpeg|png|webp|key)$""")
    }
}
