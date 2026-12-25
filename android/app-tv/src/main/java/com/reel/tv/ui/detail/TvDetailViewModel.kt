package com.reel.tv.ui.detail

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.reel.core.data.MediaRepository
import com.reel.core.model.EpisodeMatcher
import com.reel.core.model.MediaItem
import com.reel.core.model.PlayRoute
import com.reel.core.model.WatchHistory
import com.reel.tv.BuildConfig
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

data class TvDetailUiState(
    val loading: Boolean = true,
    val media: MediaItem? = null,
    val routes: List<PlayRoute> = emptyList(),
    val similarItems: List<com.reel.core.model.SimilarRecommendation> = emptyList(),
    val selectedRouteIndex: Int = 0,
    val selectedChunkIndex: Int = 0,
    val isInWatchlist: Boolean = false,
    val isWatched: Boolean = false,
    val watchHistory: WatchHistory? = null,
    val isSearchingMore: Boolean = false,
    val statusNote: String = ""
)

@HiltViewModel
class TvDetailViewModel @Inject constructor(
    private val repo: MediaRepository
) : ViewModel() {

    private val _uiState = MutableStateFlow(TvDetailUiState())
    val uiState: StateFlow<TvDetailUiState> = _uiState.asStateFlow()
    private var loadJob: Job? = null

    fun load(mediaId: String) {
        loadJob?.cancel()
        loadJob = viewModelScope.launch {
            _uiState.value = TvDetailUiState(loading = true)
            val base = repo.getMediaById(mediaId) ?: run {
                _uiState.value = TvDetailUiState(loading = false, statusNote = "未找到该影片信息")
                return@launch
            }
            val inWatchlist = repo.observeIsInWatchlist(base.id).first()
            val diary = repo.observeLatestDiary(base.id).first()
            val history = repo.getWatchHistory(base.id)
            val adPenalized = runCatching { repo.getAdPenalizedSiteKeys() }.getOrDefault(emptySet())
            val fastRoutes = runCatching { repo.getCachedPlayableRoutes(base.id) }.getOrDefault(base.routes)
            val preferredRoute = run {
                val hasCleanDirect = fastRoutes.any {
                    it.routeType == com.reel.core.model.RouteType.DIRECT && it.siteKey !in adPenalized
                }
                val byHist = history?.siteKey?.takeIf { it.isNotBlank() && (!hasCleanDirect || it !in adPenalized) }?.let { key ->
                    fastRoutes.indexOfFirst { it.siteKey == key }.takeIf { it >= 0 }
                }
                byHist
                    ?: fastRoutes.indexOfFirst { it.routeType == com.reel.core.model.RouteType.DIRECT && it.siteKey !in adPenalized }.takeIf { it >= 0 }
                    ?: 0
            }

            val activeEps = fastRoutes.getOrNull(preferredRoute.coerceIn(0, (fastRoutes.size - 1).coerceAtLeast(0)))?.episodes.orEmpty()
            val resumeEpIdx = if (history != null) {
                EpisodeMatcher.resolveResumeIndex(activeEps, history.episodeName, history.episodeIndex).coerceAtLeast(0)
            } else 0
            val initialChunk = if (activeEps.isNotEmpty()) (resumeEpIdx / 20).coerceAtLeast(0) else 0

            _uiState.value = TvDetailUiState(
                loading = false,
                media = base.copy(routes = fastRoutes),
                routes = fastRoutes,
                selectedRouteIndex = preferredRoute.coerceIn(0, (fastRoutes.size - 1).coerceAtLeast(0)),
                selectedChunkIndex = initialChunk,
                isInWatchlist = inWatchlist,
                isWatched = diary != null,
                watchHistory = history,
                statusNote = if (fastRoutes.isEmpty()) "正在匹配可播线路..." else ""
            )

            // Keep watchHistory updated live when returning from TvVodPlayerActivity
            // without resetting user's manually chosen route or episode chunk.
            launch {
                repo.observeWatchHistory(base.id).collect { latestHist ->
                    _uiState.update { it.copy(watchHistory = latestHist) }
                }
            }

            // Prewarm playback URL for immediate launch when user hits OK
            if (fastRoutes.isNotEmpty()) {
                val r = fastRoutes[preferredRoute.coerceIn(0, fastRoutes.lastIndex)]
                val prewarmIdx = EpisodeMatcher.resolveResumeIndex(r.episodes, history?.episodeName, history?.episodeIndex)
                val ep = r.episodes.getOrNull(prewarmIdx)
                if (ep != null) repo.prewarmEpisode(r, ep)
            }

            launch {
                val similar = runCatching { repo.findSimilarPlayableWithReasons(base, 10) }.getOrDefault(emptyList())
                _uiState.update { it.copy(similarItems = similar) }
            }

            launch {
                val enriched = runCatching { repo.enrichMetadata(base, BuildConfig.TMDB_API_KEY) }.getOrDefault(base)
                _uiState.update { it.copy(media = enriched.copy(routes = it.routes.ifEmpty { enriched.routes })) }
                val sharpened = runCatching { repo.findSimilarPlayableWithReasons(enriched, 10) }.getOrDefault(emptyList())
                if (sharpened.isNotEmpty()) {
                    _uiState.update { it.copy(similarItems = sharpened) }
                }
            }

            if (fastRoutes.isEmpty()) {
                launch {
                    val routes = runCatching { repo.resolveRoutesForMedia(base) }.getOrDefault(base.routes)
                    val hydrated = if (routes.isEmpty()) {
                        runCatching { repo.searchMoreRoutesForMedia(base, routes) }.getOrDefault(routes)
                    } else routes
                    repo.cacheMedia(base.copy(routes = hydrated))
                    _uiState.update { cur ->
                        val hasCleanDirect = hydrated.any {
                            it.routeType == com.reel.core.model.RouteType.DIRECT && it.siteKey !in adPenalized
                        }
                        val byHist = cur.watchHistory?.siteKey?.takeIf { it.isNotBlank() && (!hasCleanDirect || it !in adPenalized) }?.let { key ->
                            hydrated.indexOfFirst { it.siteKey == key }.takeIf { it >= 0 }
                        }
                        val pIdx = (byHist
                            ?: hydrated.indexOfFirst { it.routeType == com.reel.core.model.RouteType.DIRECT && it.siteKey !in adPenalized }.takeIf { it >= 0 }
                            ?: 0).coerceIn(0, (hydrated.size - 1).coerceAtLeast(0))
                        val hydratedEps = hydrated.getOrNull(pIdx)?.episodes.orEmpty()
                        val h = cur.watchHistory
                        val hydratedResumeIdx = if (h != null && hydratedEps.isNotEmpty()) {
                            EpisodeMatcher.resolveResumeIndex(hydratedEps, h.episodeName, h.episodeIndex).coerceAtLeast(0)
                        } else 0
                        val hydratedChunk = if (hydratedEps.isNotEmpty()) (hydratedResumeIdx / 20).coerceAtLeast(0) else 0
                        cur.copy(
                            routes = hydrated,
                            selectedRouteIndex = pIdx,
                            selectedChunkIndex = hydratedChunk,
                            statusNote = if (hydrated.isEmpty()) "暂未找到可播线路，可尝试扫码导入更多影视源" else ""
                        )
                    }
                }
            }
        }
    }

    fun searchMoreRoutes() {
        val item = _uiState.value.media ?: return
        if (_uiState.value.isSearchingMore) return
        viewModelScope.launch {
            _uiState.update { it.copy(isSearchingMore = true, statusNote = "正在全站搜寻更多可用线路...") }
            val current = _uiState.value.routes
            val merged = runCatching { repo.searchMoreRoutesForMedia(item, current) }.getOrDefault(current)
            val added = (merged.size - current.size).coerceAtLeast(0)
            repo.cacheMedia(item.copy(routes = merged))
            _uiState.update {
                it.copy(
                    isSearchingMore = false,
                    routes = merged,
                    statusNote = if (added > 0) "新增 $added 条直连线路，共 ${merged.size} 条" else "当前已是全部可用线路"
                )
            }
        }
    }

    fun selectRoute(index: Int) {
        _uiState.update { it.copy(selectedRouteIndex = index, selectedChunkIndex = 0) }
    }

    fun selectChunk(index: Int) {
        _uiState.update { it.copy(selectedChunkIndex = index) }
        val rIdx = _uiState.value.selectedRouteIndex
        val startEp = (index * 20).coerceAtLeast(0)
        prewarmEpisodeAt(rIdx, startEp)
    }

    fun prewarmEpisodeAt(routeIndex: Int, episodeIndex: Int) {
        val route = _uiState.value.routes.getOrNull(routeIndex) ?: return
        val ep = route.episodes.getOrNull(episodeIndex) ?: return
        repo.prewarmEpisode(route, ep)
        route.episodes.getOrNull(episodeIndex + 1)?.let { repo.prewarmEpisode(route, it) }
    }

    fun toggleWatchlist() {
        val item = _uiState.value.media ?: return
        viewModelScope.launch {
            val added = repo.toggleWatchlist(item)
            _uiState.update { it.copy(isInWatchlist = added) }
        }
    }

    fun toggleWatched() {
        val item = _uiState.value.media ?: return
        viewModelScope.launch {
            if (_uiState.value.isWatched) {
                repo.removeDiaryEntry(item.id)
                _uiState.update { it.copy(isWatched = false) }
            } else {
                repo.recordDiary(item)
                _uiState.update { it.copy(isWatched = true) }
            }
        }
    }
}
