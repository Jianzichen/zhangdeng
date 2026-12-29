package com.reel.tv.ui.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.reel.core.data.MediaRepository
import com.reel.core.database.prefs.ReelPreferences
import com.reel.core.model.BlindBoxDrawResult
import com.reel.core.model.BlindBoxMoods
import com.reel.core.model.HomeSectionDefaults
import com.reel.core.model.HomeSectionPref
import com.reel.core.model.HomeSections
import com.reel.core.model.MediaItem
import com.reel.core.model.WatchHistory
import com.reel.tv.BuildConfig
import com.reel.tv.lan.LanPushEvent
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

object TvHomeSectionPolicy {
    const val SHORT_DRAMA_ID = "short_drama"

    val TV_DEFAULT_SECTIONS: List<HomeSectionPref> =
        HomeSectionDefaults.DEFAULT_SECTIONS + HomeSectionPref(SHORT_DRAMA_ID, "短剧精选", enabled = false)

    fun resolveSections(saved: List<HomeSectionPref>): List<HomeSectionPref> {
        if (saved.isEmpty()) return TV_DEFAULT_SECTIONS
        val byId = saved.associateBy { it.id }
        val ordered = saved.mapNotNull { pref ->
            TV_DEFAULT_SECTIONS.firstOrNull { it.id == pref.id }?.copy(enabled = pref.enabled)
        }
        val missing = TV_DEFAULT_SECTIONS.filter { it.id !in byId }
        return ordered + missing
    }
}

data class TvBlindBoxUiState(
    val isOpen: Boolean = false,
    val mood: String = BlindBoxMoods.SMART,
    val result: BlindBoxDrawResult? = null,
    val loading: Boolean = false
)

data class TvHomeRow(
    val id: String,
    val title: String,
    val items: List<MediaItem>
)

data class TvHomeUiState(
    val hasSource: Boolean = false,
    val hero: MediaItem? = null,
    val continueWatching: List<WatchHistory> = emptyList(),
    val rows: List<TvHomeRow> = emptyList(),
    val lanStatusMessage: String = ""
)

@HiltViewModel
class TvHomeViewModel @Inject constructor(
    private val repo: MediaRepository,
    private val prefs: ReelPreferences
) : ViewModel() {

    private val lanStatus = MutableStateFlow("")
    private val refreshingFlow = MutableStateFlow(false)
    private val importSuccessCounter = MutableStateFlow(0)
    val importCompletedTick: StateFlow<Int> = importSuccessCounter
    val isRefreshing: StateFlow<Boolean> = refreshingFlow

    val uiState: StateFlow<TvHomeUiState> = combine(
        repo.observeHomeSections(),
        repo.observeContinueWatching(16),
        prefs.tvHomeSectionPrefs,
        lanStatus
    ) { sections: HomeSections, history: List<WatchHistory>, sectionPrefs: List<HomeSectionPref>, msg: String ->
        val resolvedPrefs = TvHomeSectionPolicy.resolveSections(sectionPrefs)
        val rows = buildRows(sections, resolvedPrefs)
        val hero = sections.hotDramas.firstOrNull { !it.media.backdropUrl.isNullOrBlank() }?.media
            ?: sections.hotMovies.firstOrNull { !it.media.backdropUrl.isNullOrBlank() }?.media
            ?: sections.globalTrending.firstOrNull { !it.backdropUrl.isNullOrBlank() }
            ?: rows.firstOrNull()?.items?.firstOrNull()

        TvHomeUiState(
            hasSource = sections.hasSource,
            hero = hero,
            continueWatching = history,
            rows = rows,
            lanStatusMessage = msg
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), TvHomeUiState())

    init {
        repo.launchHomeRefreshInBackground(BuildConfig.TMDB_API_KEY, forceRestart = false)
        viewModelScope.launch {
            repo.repairMissingHistoryPosters(BuildConfig.TMDB_API_KEY)
        }
        viewModelScope.launch {
            repo.observeContinueWatching(16).collect { list ->
                if (list.any { it.posterUrl.isNullOrBlank() && it.backdropUrl.isNullOrBlank() }) {
                    launch { repo.repairMissingHistoryPosters(BuildConfig.TMDB_API_KEY) }
                }
                list.take(3).forEach { repo.prewarmMediaForPlayback(it.mediaId) }
            }
        }
    }

    private val _blindBoxState = MutableStateFlow(TvBlindBoxUiState())
    val blindBoxState: StateFlow<TvBlindBoxUiState> = _blindBoxState.asStateFlow()
    private val blindBoxExcludedIds = LinkedHashSet<String>()

    fun pickBlindBox(mood: String = _blindBoxState.value.mood) {
        _blindBoxState.value = _blindBoxState.value.copy(
            isOpen = true,
            mood = mood,
            loading = true
        )
        viewModelScope.launch {
            val res = repo.drawBlindBox(mood = mood, excludedIds = blindBoxExcludedIds.toSet())
            if (res != null) {
                if (blindBoxExcludedIds.size >= 30) {
                    blindBoxExcludedIds.clear()
                }
                blindBoxExcludedIds.add(res.picked.id)
            }
            if (_blindBoxState.value.isOpen) {
                _blindBoxState.value = _blindBoxState.value.copy(
                    result = res,
                    loading = false
                )
            }
        }
    }

    fun dismissBlindBox() {
        blindBoxExcludedIds.clear()
        _blindBoxState.value = TvBlindBoxUiState()
    }

    fun cacheAndOpen(item: MediaItem) {
        repo.cacheMedia(item)
    }

    fun removeContinueWatching(mediaId: String) {
        viewModelScope.launch {
            repo.removeContinueWatching(mediaId)
        }
    }

    fun repairBrokenHistoryCover(mediaId: String, brokenUrl: String?) {
        viewModelScope.launch {
            repo.repairBrokenHistoryPoster(mediaId, brokenUrl, BuildConfig.TMDB_API_KEY)
        }
    }

    fun manualRefresh() {
        if (refreshingFlow.value) return
        viewModelScope.launch {
            refreshingFlow.value = true
            lanStatus.value = "正在刷新首页片源与推荐..."
            repo.launchHomeRefreshInBackground(BuildConfig.TMDB_API_KEY, forceRestart = true)
            kotlinx.coroutines.delay(1_400L)
            refreshingFlow.value = false
            lanStatus.value = "✓ 首页已刷新"
            kotlinx.coroutines.delay(1_800L)
            if (lanStatus.value == "✓ 首页已刷新") {
                lanStatus.value = ""
            }
        }
    }

    fun handleLanEvent(event: LanPushEvent) {
        viewModelScope.launch {
            runCatching {
                when (event) {
                    is LanPushEvent.VodSourceUrl -> {
                        lanStatus.value = "正在导入影视源..."
                        repo.importConfigFromUrl(event.url)
                        repo.launchHomeRefreshInBackground(BuildConfig.TMDB_API_KEY, forceRestart = true)
                        lanStatus.value = "影视源导入成功，正在刷新首页"
                        importSuccessCounter.value += 1
                    }
                    is LanPushEvent.VodSourceJson -> {
                        lanStatus.value = "正在导入本地 JSON..."
                        repo.importConfigFromJson(event.json, "lan://push", event.name)
                        repo.launchHomeRefreshInBackground(BuildConfig.TMDB_API_KEY, forceRestart = true)
                        lanStatus.value = "JSON 配置导入成功，正在刷新首页"
                        importSuccessCounter.value += 1
                    }
                    is LanPushEvent.LiveSourceUrl -> {
                        lanStatus.value = "正在校验并获取直播源..."
                        val (_, count) = repo.importLiveSourceUrl(event.name, event.url, event.epgUrl)
                        lanStatus.value = "直播源「${event.name}」导入成功（共 $count 个频道）"
                        importSuccessCounter.value += 1
                    }
                    is LanPushEvent.LiveSourceContent -> {
                        lanStatus.value = "正在解析本地直播列表..."
                        val (_, count) = repo.importLiveSourceContent(event.name, event.content, event.epgUrl)
                        lanStatus.value = "本地直播列表「${event.name}」导入成功（共 $count 个频道）"
                        importSuccessCounter.value += 1
                    }
                    is LanPushEvent.SearchQuery -> {
                        lanStatus.value = "已收到搜片词：${event.keyword}"
                    }
                }
            }.onFailure { err ->
                lanStatus.value = "导入失败：${err.message ?: "未知错误"}"
            }
        }
    }

    private fun buildRows(sections: HomeSections, prefs: List<HomeSectionPref>): List<TvHomeRow> {
        val shelvesById = sections.categoryChannels.associateBy { it.id }
        return prefs.filter { it.enabled }.mapNotNull { pref ->
            val items = when (pref.id) {
                "hot_dramas" -> sections.hotDramas.map { it.media }
                "hot_movies" -> sections.hotMovies.map { it.media }
                "anime" -> sections.hotAnimes.map { it.media }.ifEmpty { sections.animeShelf }
                "kids" -> sections.hotKids.map { it.media }
                "global_trending" -> sections.globalTrending
                TvHomeSectionPolicy.SHORT_DRAMA_ID -> sections.shortDramaShelf
                else -> shelvesById[pref.id]?.items.orEmpty()
            }
            if (items.isEmpty()) null else TvHomeRow(pref.id, pref.title, items)
        }
    }
}
