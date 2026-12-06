package com.reel.tv.ui.settings

import android.content.Context
import android.os.Build
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.reel.core.data.MediaRepository
import com.reel.core.database.entity.LiveSourceEntity
import com.reel.core.database.prefs.ReelPreferences
import com.reel.core.model.HomeSectionPref
import com.reel.core.model.SourceConfig
import com.reel.core.player.TvAudioCapabilities
import com.reel.tv.BuildConfig
import com.reel.tv.lan.LanPushEvent
import com.reel.tv.ui.home.TvHomeSectionPolicy
import com.reel.tv.update.TvReleaseInfo
import com.reel.tv.update.TvUpdateChecker
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import javax.inject.Inject

data class TvSettingsUiState(
    val vodConfigs: List<SourceConfig> = emptyList(),
    val liveSources: List<LiveSourceEntity> = emptyList(),
    val activeLiveSourceId: String? = null,
    val launchDirectlyToLive: Boolean = false,
    val liveChannelUpIsNext: Boolean = true,
    val audioPassthroughEnabled: Boolean = true,
    val voiceEnhanceEnabled: Boolean = false,
    val homeSections: List<HomeSectionPref> = TvHomeSectionPolicy.TV_DEFAULT_SECTIONS,
    val deviceAudioSummary: String = "",
    val deviceOsSummary: String = "",
    val statusMessage: String = "",
    val pendingUpdate: TvReleaseInfo? = null,
    val downloadProgress: Int? = null
)

@HiltViewModel
class TvSettingsViewModel @Inject constructor(
    @ApplicationContext private val appContext: Context,
    private val repo: MediaRepository,
    private val prefs: ReelPreferences,
    private val okHttpClient: OkHttpClient
) : ViewModel() {

    private val statusFlow = MutableStateFlow("")
    private val updateFlow = MutableStateFlow<TvReleaseInfo?>(null)
    private val progressFlow = MutableStateFlow<Int?>(null)

    private val audioSummary = TvAudioCapabilities.describeDeviceCapabilities(appContext)
    private val osSummary = "Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT}) · v${BuildConfig.VERSION_NAME}"

    val uiState: StateFlow<TvSettingsUiState> = combine(
        combine(repo.observeSourceConfigs(), repo.observeLiveSources(), repo.observeActiveLiveSourceId()) { a, b, c -> Triple(a, b, c) },
        combine(prefs.launchDirectlyToLive, prefs.liveChannelUpIsNext, prefs.audioPassthroughEnabled, prefs.voiceEnhanceEnabled) { a, b, c, d ->
            listOf(a, b, c, d)
        },
        prefs.tvHomeSectionPrefs,
        combine(statusFlow, updateFlow, progressFlow) { s, u, p -> Triple(s, u, p) }
    ) { (vods, lives, activeLive), flags, sections, (status, update, progress) ->
        TvSettingsUiState(
            vodConfigs = vods,
            liveSources = lives,
            activeLiveSourceId = activeLive,
            launchDirectlyToLive = flags[0],
            liveChannelUpIsNext = flags[1],
            audioPassthroughEnabled = flags[2],
            voiceEnhanceEnabled = flags[3],
            homeSections = TvHomeSectionPolicy.resolveSections(sections),
            deviceAudioSummary = audioSummary,
            deviceOsSummary = osSummary,
            statusMessage = status,
            pendingUpdate = update,
            downloadProgress = progress
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), TvSettingsUiState())

    fun toggleLaunchDirectlyToLive() = viewModelScope.launch {
        prefs.setLaunchDirectlyToLive(!uiState.value.launchDirectlyToLive)
    }

    fun toggleLiveChannelUpIsNext() = viewModelScope.launch {
        prefs.setLiveChannelUpIsNext(!uiState.value.liveChannelUpIsNext)
    }

    fun toggleAudioPassthrough() = viewModelScope.launch {
        prefs.setAudioPassthroughEnabled(!uiState.value.audioPassthroughEnabled)
    }

    fun toggleVoiceEnhance() = viewModelScope.launch {
        prefs.setVoiceEnhanceEnabled(!uiState.value.voiceEnhanceEnabled)
    }

    fun toggleHomeSection(id: String) = viewModelScope.launch {
        val updated = uiState.value.homeSections.map {
            if (it.id == id) it.copy(enabled = !it.enabled) else it
        }
        prefs.saveTvHomeSectionPrefs(updated)
    }

    fun activateVodConfig(configId: String) = viewModelScope.launch {
        repo.setActiveConfig(configId)
        repo.launchHomeRefreshInBackground(BuildConfig.TMDB_API_KEY, forceRestart = true)
        statusFlow.value = "已切换影视源并刷新首页"
    }

    fun deleteVodConfig(configId: String) = viewModelScope.launch {
        repo.deleteConfig(configId)
        statusFlow.value = "已删除影视源"
    }

    fun selectLiveSource(id: String?) = viewModelScope.launch {
        repo.selectLiveSource(id)
        statusFlow.value = if (id == null) "已切回 TVBox 默认直播源" else "已切换当前直播源"
    }

    fun deleteLiveSource(id: String) = viewModelScope.launch {
        repo.deleteLiveSource(id)
        statusFlow.value = "已删除独立直播源"
    }

    fun handleLanEvent(event: LanPushEvent) = viewModelScope.launch {
        runCatching {
            when (event) {
                is LanPushEvent.VodSourceUrl -> {
                    statusFlow.value = "正在导入影视源..."
                    repo.importConfigFromUrl(event.url)
                    repo.launchHomeRefreshInBackground(BuildConfig.TMDB_API_KEY, forceRestart = true)
                    statusFlow.value = "影视源导入成功"
                }
                is LanPushEvent.VodSourceJson -> {
                    repo.importConfigFromJson(event.json, "lan://push", event.name)
                    repo.launchHomeRefreshInBackground(BuildConfig.TMDB_API_KEY, forceRestart = true)
                    statusFlow.value = "本地 JSON 影视源导入成功"
                }
                is LanPushEvent.LiveSourceUrl -> {
                    repo.importLiveSourceUrl(event.name, event.url, event.epgUrl)
                    statusFlow.value = "直播源「${event.name}」导入成功"
                }
                is LanPushEvent.LiveSourceContent -> {
                    repo.importLiveSourceContent(event.name, event.content, event.epgUrl)
                    statusFlow.value = "本地直播源「${event.name}」导入成功"
                }
                is LanPushEvent.SearchQuery -> {
                    statusFlow.value = "请在搜索页使用扫码搜片"
                }
            }
        }.onFailure { err ->
            statusFlow.value = "推送失败：${err.message ?: "未知错误"}"
        }
    }

    fun checkUpdate() = viewModelScope.launch {
        statusFlow.value = "正在检查新版本..."
        TvUpdateChecker.checkUpdate(okHttpClient, BuildConfig.VERSION_NAME)
            .onSuccess { rel ->
                updateFlow.value = rel
                statusFlow.value = if (rel != null) "发现新版本 v${rel.versionName}" else "当前已是最新版本 v${BuildConfig.VERSION_NAME}"
            }
            .onFailure { err ->
                statusFlow.value = "检查更新失败：${err.message ?: "网络异常"}"
            }
    }

    fun installPendingUpdate() {
        val rel = updateFlow.value ?: return
        viewModelScope.launch {
            statusFlow.value = "正在下载 v${rel.versionName}..."
            TvUpdateChecker.downloadAndInstall(appContext, okHttpClient, rel) { pct ->
                progressFlow.value = pct
            }.onFailure { err ->
                progressFlow.value = null
                statusFlow.value = "下载或安装失败：${err.message ?: "请检查网络或安装权限"}"
            }
        }
    }
}
