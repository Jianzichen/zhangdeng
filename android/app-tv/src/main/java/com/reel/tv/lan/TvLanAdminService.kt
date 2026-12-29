package com.reel.tv.lan

import android.content.Context
import coil3.SingletonImageLoader
import com.reel.core.data.MediaRepository
import com.reel.core.data.sync.LanSyncEngine
import com.reel.core.data.update.MultiSourceApkDownloader
import com.reel.core.database.prefs.ReelPreferences
import com.reel.core.player.TvHardwareProfile
import com.reel.tv.BuildConfig
import com.reel.tv.ui.home.TvHomeSectionPolicy
import com.reel.tv.update.TvUpdateChecker
import kotlinx.coroutines.withContext
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Bridge invoked by TvLanSyncServer on Dispatchers.IO so the phone browser can read & manage
 * TV sources, live playlists, settings toggles, home sections, and cache in real time.
 */
interface TvLanAdminBridge {
    suspend fun getStateJson(): String
    suspend fun importVodUrl(url: String): String
    suspend fun importVodJson(name: String, json: String): String
    suspend fun activateVodConfig(id: String): String
    suspend fun deleteVodConfig(id: String): String
    suspend fun importLiveUrl(name: String, url: String, epgUrl: String): String
    suspend fun importLiveContent(name: String, content: String, epgUrl: String): String
    suspend fun selectLiveSource(id: String?): String
    suspend fun deleteLiveSource(id: String): String
    suspend fun pushSearch(keyword: String): String
    suspend fun updateSetting(key: String, enabled: Boolean): String
    suspend fun clearCache(): String
    fun createTempApkFile(): File
    suspend fun verifyAndInstallPushedApk(apkFile: File, expectedSha256: String?, displayName: String): String
}

@EntryPoint
@InstallIn(SingletonComponent::class)
interface TvLanAdminEntryPoint {
    fun adminService(): TvLanAdminService
}

@Singleton
class TvLanAdminService @Inject constructor(
    @ApplicationContext private val appContext: Context,
    private val repo: MediaRepository,
    private val prefs: ReelPreferences,
    private val lanSyncEngine: LanSyncEngine
) : TvLanAdminBridge {

    private val hardwareSummary by lazy { TvHardwareProfile.detect(appContext).deviceSummary }
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val persistentServer by lazy { TvLanSyncServer(adminBridge = this) }
    @Volatile private var activeServerUrl: String? = null
    @Volatile private var collectorStarted = false

    private val _lanStatusMessage = MutableStateFlow("")
    val lanStatusMessage: StateFlow<String> = _lanStatusMessage.asStateFlow()

    private val _importCompletedTick = MutableStateFlow(0)
    val importCompletedTick: StateFlow<Int> = _importCompletedTick.asStateFlow()

    /**
     * Starts or reuses the persistent port-9978 LAN HTTP server so closing the QR dialog
     * NEVER kills the phone web console mid-session.
     */
    @Synchronized
    fun ensureServerStarted(): String? {
        if (!collectorStarted) {
            collectorStarted = true
            serviceScope.launch {
                persistentServer.events.collect { event -> handleLanEvent(event) }
            }
        }
        val currentIp = TvLanSyncServer.findLanIpv4Address() ?: "127.0.0.1"
        if (persistentServer.isRunning && persistentServer.boundPort > 0) {
            val url = "http://$currentIp:${persistentServer.boundPort}"
            activeServerUrl = url
            return url
        }
        val started = persistentServer.start(preferredPort = 9978)
        activeServerUrl = started
        return started
    }

    @Synchronized
    fun stopServer() {
        persistentServer.stop()
        activeServerUrl = null
    }

    fun clearLanStatus() {
        _lanStatusMessage.value = ""
    }

    private suspend fun handleLanEvent(event: LanPushEvent) {
        runCatching {
            when (event) {
                is LanPushEvent.VodSourceUrl -> {
                    _lanStatusMessage.value = "正在导入影视源..."
                    repo.importConfigFromUrl(event.url)
                    repo.launchHomeRefreshInBackground(BuildConfig.TMDB_API_KEY, forceRestart = true)
                    _lanStatusMessage.value = "✓ 影视源导入成功，正在刷新首页"
                    _importCompletedTick.value += 1
                }
                is LanPushEvent.VodSourceJson -> {
                    _lanStatusMessage.value = "正在导入本地 JSON..."
                    repo.importConfigFromJson(event.json, "lan://push", event.name)
                    repo.launchHomeRefreshInBackground(BuildConfig.TMDB_API_KEY, forceRestart = true)
                    _lanStatusMessage.value = "✓ JSON 配置导入成功，正在刷新首页"
                    _importCompletedTick.value += 1
                }
                is LanPushEvent.LiveSourceUrl -> {
                    _lanStatusMessage.value = "正在校验并获取直播源..."
                    val (_, count) = repo.importLiveSourceUrl(event.name, event.url, event.epgUrl)
                    _lanStatusMessage.value = "✓ 直播源「${event.name}」导入成功（共 $count 个频道）"
                    _importCompletedTick.value += 1
                }
                is LanPushEvent.LiveSourceContent -> {
                    _lanStatusMessage.value = "正在解析本地直播列表..."
                    val (_, count) = repo.importLiveSourceContent(event.name, event.content, event.epgUrl)
                    _lanStatusMessage.value = "✓ 直播源「${event.name}」导入成功（共 $count 个频道）"
                    _importCompletedTick.value += 1
                }
                is LanPushEvent.SearchQuery -> {
                    _lanStatusMessage.value = "已接收手机推搜：${event.keyword}"
                    lanSyncEngine.enqueueRemoteSearch(event.keyword)
                }
            }
        }.onFailure { err ->
            _lanStatusMessage.value = "操作失败：${err.message ?: "请检查链接或文件格式"}"
        }
    }

    override suspend fun getStateJson(): String {
        val vodConfigs = repo.observeSourceConfigs().first()
        val liveSources = repo.observeLiveSources().first()
        val activeLiveId = repo.observeActiveLiveSourceId().first()
        val launchToLive = prefs.launchDirectlyToLive.first()
        val upIsNext = prefs.liveChannelUpIsNext.first()
        val passthrough = prefs.audioPassthroughEnabled.first()
        val voice = prefs.voiceEnhanceEnabled.first()
        val adFilter = prefs.hlsAdFilterEnabled.first()
        val prefetch = prefs.vodPrefetchEnabled.first()
        val sections = TvHomeSectionPolicy.resolveSections(prefs.tvHomeSectionPrefs.first())

        val root = buildJsonObject {
            put("ok", true)
            put("appVersion", BuildConfig.VERSION_NAME)
            put("deviceSummary", hardwareSummary)
            put("cacheSizeText", computeCacheSizeText())
            put("activeLiveSourceId", activeLiveId ?: "")
            put("vodConfigs", buildJsonArray {
                vodConfigs.forEach { cfg ->
                    add(buildJsonObject {
                        put("id", cfg.id)
                        put("name", cfg.name)
                        put("url", cfg.url)
                        put("siteCount", cfg.sites.size)
                        put("isActive", cfg.isActive)
                    })
                }
            })
            put("liveSources", buildJsonArray {
                liveSources.forEach { live ->
                    add(buildJsonObject {
                        put("id", live.id)
                        put("name", live.name)
                        put("url", if (live.isLocalFile) "本地上传列表" else live.urlOrFilePath)
                        put("isLocalFile", live.isLocalFile)
                        put("isActive", activeLiveId == live.id)
                    })
                }
            })
            put("settings", buildJsonObject {
                put("launchDirectlyToLive", launchToLive)
                put("liveChannelUpIsNext", upIsNext)
                put("audioPassthroughEnabled", passthrough)
                put("voiceEnhanceEnabled", voice)
                put("hlsAdFilterEnabled", adFilter)
                put("vodPrefetchEnabled", prefetch)
            })
            put("homeSections", buildJsonArray {
                sections.forEach { sec ->
                    add(buildJsonObject {
                        put("id", sec.id)
                        put("title", sec.title)
                        put("enabled", sec.enabled)
                    })
                }
            })
        }
        return root.toString()
    }

    override suspend fun importVodUrl(url: String): String {
        _lanStatusMessage.value = "正在导入影视源..."
        return runCatching {
            repo.importConfigFromUrl(url)
            repo.launchHomeRefreshInBackground(BuildConfig.TMDB_API_KEY, forceRestart = true)
            _importCompletedTick.value += 1
            "已导入影视源并开始刷新电视首页".also { _lanStatusMessage.value = "✓ $it" }
        }.onFailure { err ->
            _lanStatusMessage.value = "导入失败：${err.message ?: "请检查链接"}"
        }.getOrThrow()
    }

    override suspend fun importVodJson(name: String, json: String): String {
        _lanStatusMessage.value = "正在导入本地 JSON..."
        return runCatching {
            repo.importConfigFromJson(json, "lan://push", name)
            repo.launchHomeRefreshInBackground(BuildConfig.TMDB_API_KEY, forceRestart = true)
            _importCompletedTick.value += 1
            "已导入「$name」并开始刷新电视首页".also { _lanStatusMessage.value = "✓ $it" }
        }.onFailure { err ->
            _lanStatusMessage.value = "导入失败：${err.message ?: "JSON 格式错误"}"
        }.getOrThrow()
    }

    override suspend fun importLiveUrl(name: String, url: String, epgUrl: String): String {
        _lanStatusMessage.value = "正在校验并导入直播源..."
        return runCatching {
            val (_, count) = repo.importLiveSourceUrl(name, url, epgUrl)
            _importCompletedTick.value += 1
            "直播源「$name」导入成功（共 $count 个频道）".also { _lanStatusMessage.value = "✓ $it" }
        }.onFailure { err ->
            _lanStatusMessage.value = "直播源导入失败：${err.message ?: "无法获取列表"}"
        }.getOrThrow()
    }

    override suspend fun importLiveContent(name: String, content: String, epgUrl: String): String {
        _lanStatusMessage.value = "正在解析本地直播列表..."
        return runCatching {
            val (_, count) = repo.importLiveSourceContent(name, content, epgUrl)
            _importCompletedTick.value += 1
            "直播源「$name」导入成功（共 $count 个频道）".also { _lanStatusMessage.value = "✓ $it" }
        }.onFailure { err ->
            _lanStatusMessage.value = "直播源解析失败：${err.message ?: "格式异常"}"
        }.getOrThrow()
    }

    override suspend fun pushSearch(keyword: String): String {
        lanSyncEngine.enqueueRemoteSearch(keyword)
        return "已推送至电视搜索：$keyword".also { _lanStatusMessage.value = it }
    }

    override suspend fun activateVodConfig(id: String): String {
        repo.setActiveConfig(id)
        repo.launchHomeRefreshInBackground(BuildConfig.TMDB_API_KEY, forceRestart = true)
        return "已切换影视源并刷新电视首页"
    }

    override suspend fun deleteVodConfig(id: String): String {
        repo.deleteConfig(id)
        return "已删除该影视源"
    }

    override suspend fun selectLiveSource(id: String?): String {
        val target = id?.takeIf(String::isNotBlank)
        repo.selectLiveSource(target)
        return if (target == null) "已切换为「当前影视源附带直播」" else "已切换当前直播源"
    }

    override suspend fun deleteLiveSource(id: String): String {
        repo.deleteLiveSource(id)
        return "已删除该直播源"
    }

    override suspend fun updateSetting(key: String, enabled: Boolean): String {
        when {
            key == "launchDirectlyToLive" -> prefs.setLaunchDirectlyToLive(enabled)
            key == "liveChannelUpIsNext" -> prefs.setLiveChannelUpIsNext(enabled)
            key == "audioPassthroughEnabled" -> prefs.setAudioPassthroughEnabled(enabled)
            key == "voiceEnhanceEnabled" -> prefs.setVoiceEnhanceEnabled(enabled)
            key == "hlsAdFilterEnabled" -> prefs.setHlsAdFilterEnabled(enabled)
            key == "vodPrefetchEnabled" -> prefs.setVodPrefetchEnabled(enabled)
            key.startsWith("section:") -> {
                val secId = key.removePrefix("section:")
                val current = TvHomeSectionPolicy.resolveSections(prefs.tvHomeSectionPrefs.first())
                val updated = current.map { if (it.id == secId) it.copy(enabled = enabled) else it }
                prefs.saveTvHomeSectionPrefs(updated)
            }
            else -> throw IllegalArgumentException("未知设置项：$key")
        }
        return "设置已同步到电视"
    }

    override fun createTempApkFile(): File {
        val dir = TvUpdateChecker.resolveWritableUpdateDir(appContext)
        return File(dir, "pushed-tv-${System.currentTimeMillis()}.apk")
    }

    override suspend fun verifyAndInstallPushedApk(
        apkFile: File,
        expectedSha256: String?,
        displayName: String
    ): String {
        _lanStatusMessage.value = "正在校验手机推送的安装包..."
        return runCatching {
            MultiSourceApkDownloader.verifyApkIntegrity(appContext, apkFile, expectedSha256)
            val dir = TvUpdateChecker.resolveWritableUpdateDir(appContext)
            val finalFile = File(dir, "zhangdeng-tv-pushed.apk")
            if (finalFile.exists()) finalFile.delete()
            if (!apkFile.renameTo(finalFile)) {
                apkFile.copyTo(finalFile, overwrite = true)
                apkFile.delete()
            }
            _lanStatusMessage.value = "✓ 已收到安装包，正在调起电视安装界面…"
            val launched = withContext(Dispatchers.Main) {
                TvUpdateChecker.launchApkInstaller(appContext, finalFile)
            }
            TvUpdateChecker.pendingAutoInstallPath = if (launched) null else finalFile.absolutePath
            if (launched) {
                "电视已收到「$displayName」并调起安装界面，请在电视上按遥控确认安装"
            } else {
                "安装包已送到电视，请在电视授权「安装未知应用」后返回掌灯，将自动弹出安装界面"
            }
        }.onFailure { err ->
            runCatching { apkFile.delete() }
            _lanStatusMessage.value = "安装包校验失败：${err.message ?: "请检查文件"}"
        }.getOrThrow()
    }

    override suspend fun clearCache(): String {
        val beforeBytes = computeCacheBytes()
        runCatching {
            val loader = SingletonImageLoader.get(appContext)
            loader.memoryCache?.clear()
            loader.diskCache?.clear()
        }
        runCatching { File(appContext.cacheDir, "tv_image_cache").deleteRecursively() }
        runCatching { File(appContext.cacheDir, "updates").deleteRecursively() }
        runCatching { repo.clearTransientCaches() }
        val freedMb = beforeBytes / (1024.0 * 1024.0)
        return "缓存已清理（释放 %.1f MB）".format(freedMb)
    }

    private fun computeCacheBytes(): Long {
        fun dirSize(f: File): Long {
            if (!f.exists()) return 0L
            if (f.isFile) return f.length()
            return f.listFiles()?.sumOf { dirSize(it) } ?: 0L
        }
        return dirSize(File(appContext.cacheDir, "tv_image_cache")) +
            dirSize(File(appContext.cacheDir, "updates"))
    }

    private fun computeCacheSizeText(): String = "%.1f MB".format(computeCacheBytes() / (1024.0 * 1024.0))
}
