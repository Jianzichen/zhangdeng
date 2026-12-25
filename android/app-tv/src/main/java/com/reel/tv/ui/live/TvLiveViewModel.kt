package com.reel.tv.ui.live

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.reel.core.data.MediaRepository
import com.reel.core.database.prefs.ReelPreferences
import com.reel.core.model.ChannelEpg
import com.reel.core.model.LiveChannel
import com.reel.tv.lan.LanPushEvent
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import javax.inject.Inject

data class TvLiveUiState(
    val loading: Boolean = true,
    val channels: List<LiveChannel> = emptyList(),
    val epgMap: Map<String, ChannelEpg> = emptyMap(),
    val favoriteUrls: Set<String> = emptySet(),
    val currentIndex: Int = 0,
    val currentStreamIndex: Int = 0,
    val upIsNext: Boolean = true,
    val passthroughEnabled: Boolean = true,
    val voiceEnhanceEnabled: Boolean = false,
    val statusText: String = ""
)

@HiltViewModel
class TvLiveViewModel @Inject constructor(
    private val repo: MediaRepository,
    private val prefs: ReelPreferences,
    val okHttpClient: OkHttpClient
) : ViewModel() {

    private val _uiState = MutableStateFlow(TvLiveUiState())
    val uiState: StateFlow<TvLiveUiState> = _uiState.asStateFlow()

    init {
        reloadChannels()
        // Reactively reload channels when a live source is pushed/switched/deleted via persistent LAN console
        viewModelScope.launch {
            combine(
                repo.observeLiveSources(),
                repo.observeActiveLiveSourceId()
            ) { list, active -> list.map { it.id } to active }
                .distinctUntilChanged()
                .drop(1)
                .collect { reloadChannels() }
        }
    }

    fun reloadChannels() {
        viewModelScope.launch {
            _uiState.update { it.copy(loading = true, statusText = "正在加载直播频道...") }
            val result = runCatching { repo.loadLiveChannelsDetailed() }
                .getOrElse { err ->
                    MediaRepository.LiveChannelsLoadResult(
                        emptyList(),
                        emptyMap(),
                        "加载直播源失败：${err.message ?: "网络异常"}"
                    )
                }
            val channels = result.channels
            val epg = result.epg
            val favs = prefs.favoriteLiveChannelUrls.first()
            val lastUrl = prefs.lastLiveChannelUrl.first()
            val upIsNext = prefs.liveChannelUpIsNext.first()
            val passthrough = prefs.audioPassthroughEnabled.first()
            val voice = prefs.voiceEnhanceEnabled.first()

            val initialIdx = if (!lastUrl.isNullOrBlank()) {
                channels.indexOfFirst { ch -> ch.streams.contains(lastUrl) }.takeIf { it >= 0 } ?: 0
            } else 0

            _uiState.value = TvLiveUiState(
                loading = false,
                channels = channels,
                epgMap = epg,
                favoriteUrls = favs,
                currentIndex = initialIdx.coerceIn(0, (channels.size - 1).coerceAtLeast(0)),
                currentStreamIndex = 0,
                upIsNext = upIsNext,
                passthroughEnabled = passthrough,
                voiceEnhanceEnabled = voice,
                statusText = if (channels.isEmpty()) result.errorMessage.ifBlank { "尚未导入直播源，手机扫码即可一键添加央视/卫视列表" } else ""
            )
        }
    }

    fun selectChannel(index: Int) {
        val list = _uiState.value.channels
        if (index !in list.indices) return
        val ch = list[index]
        _uiState.update { it.copy(currentIndex = index, currentStreamIndex = 0, statusText = "") }
        ch.streams.firstOrNull()?.let { url ->
            viewModelScope.launch { prefs.setLastLiveChannelUrl(url) }
        }
    }

    fun stepChannel(isUpKey: Boolean) {
        val st = _uiState.value
        val next = LiveChannelNavigator.stepIndex(st.currentIndex, st.channels.size, isUpKey, st.upIsNext)
        if (next >= 0) selectChannel(next)
    }

    fun jumpByNumber(number: Int): Boolean {
        val idx = LiveChannelNavigator.jumpByChannelNumber(number, _uiState.value.channels.size) ?: return false
        selectChannel(idx)
        return true
    }

    fun tryNextBackupStreamOnError(): Boolean {
        val st = _uiState.value
        val ch = st.channels.getOrNull(st.currentIndex) ?: return false
        val nextStream = st.currentStreamIndex + 1
        if (nextStream >= ch.streams.size) return false
        _uiState.update {
            it.copy(
                currentStreamIndex = nextStream,
                statusText = "${ch.name} · 自动切换备用源 ${nextStream + 1}/${ch.streams.size}"
            )
        }
        return true
    }

    fun nextBackupStream(): Boolean {
        val st = _uiState.value
        val ch = st.channels.getOrNull(st.currentIndex) ?: return false
        if (ch.streams.size <= 1) return false
        val nextStream = (st.currentStreamIndex + 1) % ch.streams.size
        _uiState.update {
            it.copy(
                currentStreamIndex = nextStream,
                statusText = "${ch.name} · 切换备用源 ${nextStream + 1}/${ch.streams.size}"
            )
        }
        return true
    }

    fun toggleFavorite(channel: LiveChannel) {
        val key = channel.streams.firstOrNull() ?: return
        viewModelScope.launch {
            prefs.toggleFavoriteLiveChannel(key)
            val updated = prefs.favoriteLiveChannelUrls.first()
            _uiState.update { it.copy(favoriteUrls = updated) }
        }
    }

    fun handleLanEvent(event: LanPushEvent) {
        viewModelScope.launch {
            runCatching {
                when (event) {
                    is LanPushEvent.LiveSourceUrl -> {
                        _uiState.update { it.copy(statusText = "正在校验并导入直播源...") }
                        val (_, count) = repo.importLiveSourceUrl(event.name, event.url, event.epgUrl)
                        _uiState.update { it.copy(statusText = "导入成功（共 $count 个频道）") }
                        reloadChannels()
                    }
                    is LanPushEvent.LiveSourceContent -> {
                        _uiState.update { it.copy(statusText = "正在解析本地直播列表...") }
                        val (_, count) = repo.importLiveSourceContent(event.name, event.content, event.epgUrl)
                        _uiState.update { it.copy(statusText = "导入成功（共 $count 个频道）") }
                        reloadChannels()
                    }
                    else -> Unit
                }
            }.onFailure { err ->
                _uiState.update { it.copy(statusText = "导入失败：${err.message ?: "无法读取直播源"}") }
            }
        }
    }
}
