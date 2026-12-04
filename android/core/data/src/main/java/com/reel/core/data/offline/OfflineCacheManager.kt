package com.reel.core.data.offline

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import javax.inject.Inject
import javax.inject.Singleton

@Serializable
enum class DownloadStatus {
    DOWNLOADING,
    COMPLETED,
    FAILED
}

@Serializable
data class OfflineDownloadItem(
    val id: String,
    val mediaId: String,
    val title: String,
    val episodeName: String,
    val posterUrl: String? = null,
    val localM3u8Path: String = "",
    val progress: Float = 0f,
    val status: DownloadStatus = DownloadStatus.DOWNLOADING,
    val sizeBytes: Long = 0L,
    val isShortDrama: Boolean = false,
    val createdAt: Long = System.currentTimeMillis()
)

@Singleton
class OfflineCacheManager @Inject constructor(
    @ApplicationContext private val context: Context,
    private val okHttpClient: OkHttpClient
) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val rootDir: File = File(context.filesDir, "offline_videos").apply { mkdirs() }
    private val manifestFile: File = File(rootDir, "manifest.json")
    private val activeJobs = ConcurrentHashMap<String, Job>()

    private val _downloads = MutableStateFlow<List<OfflineDownloadItem>>(loadManifest())
    val downloads: StateFlow<List<OfflineDownloadItem>> = _downloads.asStateFlow()

    fun findCompletedLocalPath(mediaId: String, episodeName: String): String? {
        val hit = _downloads.value.firstOrNull {
            it.mediaId == mediaId &&
                (episodeName.isBlank() || it.episodeName == episodeName) &&
                it.status == DownloadStatus.COMPLETED &&
                it.localM3u8Path.isNotBlank() &&
                File(it.localM3u8Path).exists()
        }
        return hit?.localM3u8Path
    }

    fun startDownload(
        mediaId: String,
        title: String,
        episodeName: String,
        posterUrl: String?,
        streamUrl: String,
        headers: Map<String, String> = emptyMap(),
        isShortDrama: Boolean = false
    ): Boolean {
        val id = "${mediaId}_${episodeName}".hashCode().toUInt().toString(16)
        if (activeJobs[id]?.isActive == true) return false
        val existing = _downloads.value.firstOrNull { it.id == id }
        if (existing?.status == DownloadStatus.COMPLETED && File(existing.localM3u8Path).exists()) {
            return false
        }

        val itemDir = File(rootDir, id).apply { mkdirs() }
        val localPlaylist = File(itemDir, "index.m3u8")
        val initial = OfflineDownloadItem(
            id = id,
            mediaId = mediaId,
            title = title,
            episodeName = episodeName.ifBlank { "正片" },
            posterUrl = posterUrl,
            localM3u8Path = localPlaylist.absolutePath,
            progress = 0f,
            status = DownloadStatus.DOWNLOADING,
            isShortDrama = isShortDrama
        )
        upsertItem(initial)

        activeJobs[id] = scope.launch {
            runCatching {
                downloadHlsToDir(streamUrl, headers, itemDir, localPlaylist) { prog, bytes ->
                    upsertItem(initial.copy(progress = prog, sizeBytes = bytes, status = DownloadStatus.DOWNLOADING))
                }
                val totalBytes = itemDir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
                upsertItem(
                    initial.copy(
                        progress = 1f,
                        sizeBytes = totalBytes,
                        status = DownloadStatus.COMPLETED
                    )
                )
            }.onFailure {
                upsertItem(initial.copy(status = DownloadStatus.FAILED))
            }
            activeJobs.remove(id)
        }
        return true
    }

    fun deleteDownload(id: String) {
        activeJobs.remove(id)?.cancel()
        File(rootDir, id).deleteRecursively()
        _downloads.update { list -> list.filterNot { it.id == id } }
        saveManifest()
    }

    private suspend fun downloadHlsToDir(
        rawUrl: String,
        headers: Map<String, String>,
        itemDir: File,
        outPlaylist: File,
        onProgress: (Float, Long) -> Unit
    ) {
        var playlistUrl = rawUrl
        var playlistText = fetchText(playlistUrl, headers)
        require(playlistText.contains("#EXTM3U")) { "Not a valid m3u8 playlist" }

        // Handle Master Playlist -> pick first variant stream
        if (playlistText.contains("#EXT-X-STREAM-INF")) {
            val variantRel = playlistText.lineSequence()
                .map { it.trim() }
                .firstOrNull { it.isNotBlank() && !it.startsWith("#") }
                ?: error("No variant stream in master playlist")
            playlistUrl = resolveRelativeUrl(playlistUrl, variantRel)
            playlistText = fetchText(playlistUrl, headers)
        }

        val lines = playlistText.lines()
        val segments = mutableListOf<Pair<Int, String>>() // (lineIndex, absoluteUrl)
        val rewritten = lines.toMutableList()

        // Download AES-128 key if present
        var keyIndex = 0
        for (i in lines.indices) {
            val line = lines[i].trim()
            if (line.startsWith("#EXT-X-KEY") && line.contains("URI=\"")) {
                val uriMatch = Regex("URI=\"([^\"]+)\"").find(line)
                val rawKeyUri = uriMatch?.groupValues?.getOrNull(1)
                if (!rawKeyUri.isNullOrBlank()) {
                    val absKeyUrl = resolveRelativeUrl(playlistUrl, rawKeyUri)
                    val keyFile = File(itemDir, "key_${keyIndex++}.key")
                    downloadBytesToFile(absKeyUrl, headers, keyFile)
                    rewritten[i] = line.replace("URI=\"$rawKeyUri\"", "URI=\"${keyFile.name}\"")
                }
            } else if (line.isNotBlank() && !line.startsWith("#")) {
                segments += i to resolveRelativeUrl(playlistUrl, line)
            }
        }
        require(segments.isNotEmpty()) { "Empty m3u8 segments" }

        val sem = Semaphore(4)
        val doneCount = AtomicInteger(0)
        var accBytes = 0L
        val total = segments.size

        segments.mapIndexed { segIdx, (lineIdx, segUrl) ->
            scope.async {
                sem.withPermit {
                    val segFile = File(itemDir, "seg_%05d.ts".format(segIdx))
                    val bytes = downloadBytesToFile(segUrl, headers, segFile)
                    rewritten[lineIdx] = segFile.name
                    val cur = doneCount.incrementAndGet()
                    accBytes += bytes
                    if (cur % 5 == 0 || cur == total) {
                        onProgress(cur.toFloat() / total.toFloat(), accBytes)
                    }
                }
            }
        }.awaitAll()

        outPlaylist.writeText(rewritten.joinToString("\n"))
    }

    private fun resolveRelativeUrl(baseUrl: String, relative: String): String {
        if (relative.startsWith("http://", true) || relative.startsWith("https://", true)) return relative
        return baseUrl.toHttpUrlOrNull()?.resolve(relative)?.toString() ?: relative
    }

    private fun fetchText(url: String, headers: Map<String, String>): String {
        val builder = Request.Builder().url(url).header("User-Agent", "Mozilla/5.0 Reel/0.1")
        headers.forEach { (k, v) -> builder.header(k, v) }
        okHttpClient.newCall(builder.build()).execute().use { resp ->
            if (!resp.isSuccessful) error("HTTP ${resp.code}")
            return resp.body?.string().orEmpty()
        }
    }

    private fun downloadBytesToFile(url: String, headers: Map<String, String>, dest: File): Long {
        val builder = Request.Builder().url(url).header("User-Agent", "Mozilla/5.0 Reel/0.1")
        headers.forEach { (k, v) -> builder.header(k, v) }
        okHttpClient.newCall(builder.build()).execute().use { resp ->
            if (!resp.isSuccessful) error("HTTP ${resp.code}")
            val body = resp.body ?: error("Empty body")
            dest.outputStream().use { out -> body.byteStream().copyTo(out) }
            return dest.length()
        }
    }

    private fun upsertItem(item: OfflineDownloadItem) {
        _downloads.update { list ->
            val filtered = list.filterNot { it.id == item.id }
            (listOf(item) + filtered).sortedByDescending { it.createdAt }
        }
        saveManifest()
    }

    private fun loadManifest(): List<OfflineDownloadItem> = runCatching {
        if (!manifestFile.exists()) return emptyList()
        json.decodeFromString<List<OfflineDownloadItem>>(manifestFile.readText()).map { item ->
            if (item.status == DownloadStatus.DOWNLOADING) item.copy(status = DownloadStatus.FAILED) else item
        }
    }.getOrDefault(emptyList())

    private fun saveManifest() {
        runCatching { manifestFile.writeText(json.encodeToString(_downloads.value)) }
    }
}
