package com.reel.tv.ui.detail

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.reel.core.data.MediaRepository
import com.reel.core.model.MediaItem
import com.reel.core.model.PlayRoute
import com.reel.core.model.WatchHistory
import com.reel.tv.BuildConfig
import dagger.hilt.android.lifecycle.HiltViewModel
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
    val selectedRouteIndex: Int = 0,
    val selectedChunkIndex: Int = 0,
    val isInWatchlist: Boolean = false,
    val isWatched: Boolean = false,
    val watchHistory: WatchHistory? = null,
    val statusNote: String = ""
)

@HiltViewModel
class TvDetailViewModel @Inject constructor(
    private val repo: MediaRepository
) : ViewModel() {

    private val _uiState = MutableStateFlow(TvDetailUiState())
    val uiState: StateFlow<TvDetailUiState> = _uiState.asStateFlow()

    fun load(mediaId: String) {
        viewModelScope.launch {
            _uiState.value = TvDetailUiState(loading = true)
            val base = repo.getMediaById(mediaId) ?: run {
                _uiState.value = TvDetailUiState(loading = false, statusNote = "未找到该影片信息")
                return@launch
            }
            val inWatchlist = repo.observeIsInWatchlist(base.id).first()
            val diary = repo.observeLatestDiary(base.id).first()
            val history = repo.getWatchHistory(base.id)

            _uiState.value = TvDetailUiState(
                loading = false,
                media = base,
                routes = base.routes,
                isInWatchlist = inWatchlist,
                isWatched = diary != null,
                watchHistory = history,
                statusNote = if (base.routes.isEmpty()) "正在匹配可播线路..." else ""
            )

            launch {
                val enriched = runCatching { repo.enrichMetadata(base, BuildConfig.TMDB_API_KEY) }.getOrDefault(base)
                _uiState.update { it.copy(media = enriched.copy(routes = it.routes.ifEmpty { enriched.routes })) }
            }

            launch {
                val routes = runCatching { repo.resolveRoutesForMedia(base) }.getOrDefault(base.routes)
                val hydrated = if (routes.isEmpty()) {
                    runCatching { repo.searchMoreRoutesForMedia(base, routes) }.getOrDefault(routes)
                } else routes
                repo.cacheMedia(base.copy(routes = hydrated))
                _uiState.update { cur ->
                    val preferredRoute = history?.siteKey?.let { key ->
                        hydrated.indexOfFirst { it.siteKey == key }.takeIf { it >= 0 }
                    } ?: 0
                    cur.copy(
                        routes = hydrated,
                        selectedRouteIndex = preferredRoute.coerceIn(0, (hydrated.size - 1).coerceAtLeast(0)),
                        statusNote = if (hydrated.isEmpty()) "暂未找到可播线路，可尝试扫码导入更多影视源" else ""
                    )
                }
            }
        }
    }

    fun selectRoute(index: Int) {
        _uiState.update { it.copy(selectedRouteIndex = index, selectedChunkIndex = 0) }
    }

    fun selectChunk(index: Int) {
        _uiState.update { it.copy(selectedChunkIndex = index) }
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
