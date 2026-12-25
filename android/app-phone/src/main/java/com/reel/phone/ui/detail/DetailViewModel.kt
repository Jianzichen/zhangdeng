package com.reel.phone.ui.detail

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.reel.core.data.MediaRepository
import com.reel.core.model.EpisodeMatcher
import com.reel.core.model.MediaItem
import com.reel.core.model.PlayRoute
import com.reel.core.model.WatchHistory
import com.reel.phone.BuildConfig
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

sealed interface RouteState {
    data object Loading : RouteState
    data class Ready(val routes: List<PlayRoute>, val selectedIndex: Int = 0) : RouteState
    data object Empty : RouteState
}

data class DetailUiState(
    val media: MediaItem? = null,
    val routeState: RouteState = RouteState.Loading,
    val watchHistory: WatchHistory? = null,
    val similarItems: List<com.reel.core.model.SimilarRecommendation> = emptyList(),
    val customLists: List<com.reel.core.model.CustomList> = emptyList(),
    val inCustomListIds: Set<Long> = emptySet(),
    val isInWatchlist: Boolean = false,
    val isSeen: Boolean = false,
    val message: String? = null
)

@HiltViewModel
class DetailViewModel @Inject constructor(
    private val repository: MediaRepository,
    private val offlineCacheManager: com.reel.core.data.offline.OfflineCacheManager
) : ViewModel() {

    private val _uiState = MutableStateFlow(DetailUiState())
    val uiState: StateFlow<DetailUiState> = _uiState.asStateFlow()
    private var loadJob: Job? = null

    fun load(mediaId: String) {
        loadJob?.cancel()
        loadJob = viewModelScope.launch {
            val item = repository.getMediaById(mediaId) ?: return@launch
            val hist = runCatching { repository.getWatchHistory(mediaId) }.getOrNull()
            val adPenalized = runCatching { repository.getAdPenalizedSiteKeys() }.getOrDefault(emptySet())
            // Fast 0ms path: show cached/Room playable routes immediately without flashing Loading
            val cachedRoutes = runCatching { repository.getCachedPlayableRoutes(item.id) }.getOrDefault(emptyList())
            val preferredIdx = cachedRoutes.let { list ->
                val hasCleanDirect = list.any {
                    it.routeType == com.reel.core.model.RouteType.DIRECT && it.siteKey !in adPenalized
                }
                val bySite = hist?.siteKey?.takeIf { it.isNotBlank() && (!hasCleanDirect || it !in adPenalized) }?.let { sk ->
                    list.indexOfFirst { it.siteKey == sk && (hist.routeFlag.isBlank() || it.flag == hist.routeFlag) }
                        .takeIf { it >= 0 }
                }
                bySite
                    ?: list.indexOfFirst { it.routeType == com.reel.core.model.RouteType.DIRECT && it.siteKey !in adPenalized }.takeIf { it >= 0 }
                    ?: list.indexOfFirst { it.routeType == com.reel.core.model.RouteType.DIRECT }.takeIf { it >= 0 }
                    ?: 0
            }
            _uiState.update {
                it.copy(
                    media = if (cachedRoutes.isNotEmpty()) item.copy(routes = cachedRoutes) else item,
                    watchHistory = hist,
                    routeState = if (cachedRoutes.isNotEmpty()) RouteState.Ready(cachedRoutes, preferredIdx) else RouteState.Loading
                )
            }
            if (cachedRoutes.isNotEmpty()) {
                val r = cachedRoutes[preferredIdx]
                val resumeEp = resolveMatchingEpisode(r.episodes, hist)
                if (resumeEp != null) {
                    repository.prewarmEpisode(r, resumeEp)
                }
            }
            // Opening a followed show marks any pending episode update as seen
            launch { runCatching { repository.markFollowedShowSeen(mediaId, item.remarks) } }

            // Observe watch history live so returning from Player updates resume CTA & highlight
            // without resetting the user's manually chosen route or episode chunk.
            launch {
                repository.observeWatchHistory(mediaId).collect { latestHist ->
                    _uiState.update { it.copy(watchHistory = latestHist) }
                }
            }

            launch {
                repository.observeIsInWatchlist(mediaId).collect { inList ->
                    _uiState.update { it.copy(isInWatchlist = inList) }
                }
            }
            launch {
                repository.observeLatestDiary(mediaId).collect { diary ->
                    _uiState.update { it.copy(isSeen = diary != null) }
                }
            }
            launch {
                repository.observeCustomLists().collect { lists ->
                    _uiState.update { it.copy(customLists = lists) }
                }
            }
            launch {
                repository.observeListIdsForMedia(mediaId).collect { ids ->
                    _uiState.update { it.copy(inCustomListIds = ids) }
                }
            }
            launch {
                val similar = runCatching { repository.findSimilarPlayableWithReasons(item, 10) }.getOrDefault(emptyList())
                _uiState.update { it.copy(similarItems = similar) }
            }
            launch {
                val enriched = runCatching { repository.enrichMetadata(item, BuildConfig.TMDB_API_KEY) }.getOrDefault(item)
                _uiState.update { state ->
                    val keepRoutes = state.media?.routes?.takeIf { it.isNotEmpty() } ?: enriched.routes
                    state.copy(media = enriched.copy(routes = keepRoutes))
                }
                val sharpened = runCatching { repository.findSimilarPlayableWithReasons(enriched, 10) }.getOrDefault(emptyList())
                if (sharpened.isNotEmpty()) {
                    _uiState.update { it.copy(similarItems = sharpened) }
                }
            }
            if (cachedRoutes.isEmpty()) {
                resolveRoutes(item)
            }
        }
    }

    private fun resolveMatchingEpisode(episodes: List<com.reel.core.model.Episode>, hist: WatchHistory?): com.reel.core.model.Episode? {
        if (episodes.isEmpty()) return null
        if (hist == null || hist.positionMs <= 0L) return episodes.first()
        val idx = EpisodeMatcher.resolveResumeIndex(episodes, hist.episodeName, hist.episodeIndex)
        return episodes.getOrNull(idx) ?: episodes.first()
    }

    fun addToCustomList(listId: Long, listName: String) {
        val item = _uiState.value.media ?: return
        val alreadyIn = listId in _uiState.value.inCustomListIds
        viewModelScope.launch {
            if (alreadyIn) {
                runCatching { repository.removeMediaFromCustomList(listId, item.id) }
                _uiState.update { it.copy(message = "已从片单「$listName」移出") }
            } else {
                runCatching { repository.addMediaToCustomList(listId, item) }
                _uiState.update { it.copy(message = "已加入片单「$listName」") }
            }
        }
    }

    fun createAndAddToCustomList(name: String) {
        val item = _uiState.value.media ?: return
        val clean = name.trim()
        if (clean.isBlank()) return
        viewModelScope.launch {
            val id = runCatching { repository.createCustomList(clean) }.getOrDefault(-1L)
            if (id > 0L) {
                runCatching { repository.addMediaToCustomList(id, item) }
                _uiState.update { it.copy(message = "已新建并加入片单「$clean」") }
            }
        }
    }

    fun resolveRoutes(item: MediaItem? = _uiState.value.media) {
        if (item == null) return
        _uiState.update { it.copy(routeState = RouteState.Loading) }
        viewModelScope.launch {
            val routes = runCatching { repository.resolveRoutesForMedia(item) }.getOrDefault(emptyList())
            val updated = _uiState.value.media?.copy(routes = routes)
            if (updated != null) {
                repository.cacheMedia(updated)
            }
            val defaultIdx = routes.indexOfFirst { it.routeType == com.reel.core.model.RouteType.DIRECT }
                .takeIf { it >= 0 } ?: 0
            _uiState.update {
                it.copy(
                    media = updated,
                    routeState = if (routes.isEmpty()) RouteState.Empty else RouteState.Ready(routes, defaultIdx)
                )
            }
        }
    }

    fun selectRoute(index: Int) {
        _uiState.update { state ->
            val rs = state.routeState as? RouteState.Ready ?: return@update state
            val safeIdx = index.coerceIn(0, rs.routes.lastIndex)
            val route = rs.routes[safeIdx]
            val ep = resolveMatchingEpisode(route.episodes, state.watchHistory)
            if (ep != null) repository.prewarmEpisode(route, ep)
            state.copy(routeState = rs.copy(selectedIndex = safeIdx))
        }
    }

    fun prewarmEpisode(route: PlayRoute, episode: com.reel.core.model.Episode) {
        repository.prewarmEpisode(route, episode)
    }

    fun searchMoreRoutes() {
        val item = _uiState.value.media ?: return
        val currentRoutes = (_uiState.value.routeState as? RouteState.Ready)?.routes.orEmpty()
        viewModelScope.launch {
            _uiState.update { it.copy(message = "正在从已启用的多源搜索更多播放线路…") }
            val merged = runCatching { repository.searchMoreRoutesForMedia(item, currentRoutes) }
                .getOrDefault(currentRoutes)
            val added = (merged.size - currentRoutes.size).coerceAtLeast(0)
            val updated = _uiState.value.media?.copy(routes = merged)
            if (updated != null) repository.cacheMedia(updated)
            val prevSel = (_uiState.value.routeState as? RouteState.Ready)?.selectedIndex ?: 0
            _uiState.update {
                it.copy(
                    media = updated,
                    routeState = if (merged.isEmpty()) RouteState.Empty else RouteState.Ready(merged, prevSel.coerceIn(0, merged.lastIndex)),
                    message = if (added > 0) "新增 $added 条直连线路，共 ${merged.size} 条可选" else "当前已是全部可用线路（${merged.size} 条）"
                )
            }
        }
    }

    fun toggleWatchlist() {
        val item = _uiState.value.media ?: return
        val isSeriesLike = item.isShortDrama || item.kind != com.reel.core.model.MediaKind.MOVIE
        viewModelScope.launch {
            val added = repository.toggleWatchlist(item)
            val msg = when {
                added && isSeriesLike -> "已加入「我追的剧」，更新时优先提示"
                added -> "已加入想看"
                isSeriesLike -> "已取消追剧"
                else -> "已移出想看"
            }
            _uiState.update { it.copy(message = msg) }
        }
    }

    fun markSeen() {
        val item = _uiState.value.media ?: return
        viewModelScope.launch {
            repository.recordDiary(item, 0f)
            _uiState.update { it.copy(isSeen = true, message = "已记入观影日记") }
        }
    }

    fun cacheCurrentEpisode() {
        val item = _uiState.value.media ?: return
        val ready = _uiState.value.routeState as? RouteState.Ready ?: run {
            _uiState.update { it.copy(message = "暂无可缓存的播放线路") }
            return
        }
        val activeRoute = ready.routes.getOrNull(ready.selectedIndex) ?: return
        val hist = _uiState.value.watchHistory
        val epIdx = EpisodeMatcher.resolveResumeIndex(activeRoute.episodes, hist?.episodeName, hist?.episodeIndex)
        val ep = activeRoute.episodes.getOrNull(epIdx) ?: return
        viewModelScope.launch {
            _uiState.update { it.copy(message = "正在解析「${ep.name}」m3u8 地址并加入离线缓存…") }
            val resolved = runCatching { repository.resolvePlayUrl(activeRoute.siteKey, activeRoute.flag, ep.playUrl) }
                .getOrNull()
            val url = resolved?.url?.trim().orEmpty()
            if (!url.startsWith("http", ignoreCase = true) || !url.contains(".m3u8", ignoreCase = true)) {
                _uiState.update { it.copy(message = "当前线路非标准 m3u8 直链，暂不支持离线缓存") }
                return@launch
            }
            val started = offlineCacheManager.startDownload(
                mediaId = item.id,
                title = item.title,
                episodeName = ep.name,
                posterUrl = item.posterUrl,
                streamUrl = url,
                headers = activeRoute.headers + resolved!!.headers,
                isShortDrama = item.isShortDrama
            )
            _uiState.update {
                it.copy(
                    message = if (started) "已开始离线缓存「${item.title} · ${ep.name}」，可在「我的 → 离线缓存」查看"
                    else "该集已在离线缓存中"
                )
            }
        }
    }

    fun consumeMessage() {
        _uiState.update { it.copy(message = null) }
    }
}
