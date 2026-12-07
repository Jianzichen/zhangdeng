package com.reel.tv.lan

import android.content.Context
import coil3.SingletonImageLoader
import com.reel.core.data.MediaRepository
import com.reel.core.database.prefs.ReelPreferences
import com.reel.core.player.TvHardwareProfile
import com.reel.tv.BuildConfig
import com.reel.tv.ui.home.TvHomeSectionPolicy
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.flow.first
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
    suspend fun activateVodConfig(id: String): String
    suspend fun deleteVodConfig(id: String): String
    suspend fun selectLiveSource(id: String?): String
    suspend fun deleteLiveSource(id: String): String
    suspend fun updateSetting(key: String, enabled: Boolean): String
    suspend fun clearCache(): String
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
    private val prefs: ReelPreferences
) : TvLanAdminBridge {

    private val hardwareSummary by lazy { TvHardwareProfile.detect(appContext).deviceSummary }

    override suspend fun getStateJson(): String {
        val vodConfigs = repo.observeSourceConfigs().first()
        val liveSources = repo.observeLiveSources().first()
        val activeLiveId = repo.observeActiveLiveSourceId().first()
        val launchToLive = prefs.launchDirectlyToLive.first()
        val upIsNext = prefs.liveChannelUpIsNext.first()
        val passthrough = prefs.audioPassthroughEnabled.first()
        val voice = prefs.voiceEnhanceEnabled.first()
        val sections = TvHomeSectionPolicy.resolveSections(prefs.tvHomeSectionPrefs.first())

        val root = buildJsonObject {
            put("ok", true)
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
