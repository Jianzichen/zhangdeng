package com.reel.tv.ui.search

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.reel.core.data.MediaRepository
import com.reel.core.model.MediaItem
import com.reel.core.model.MediaKind
import com.reel.core.model.SearchEngine
import com.reel.core.model.SearchHotBoardTab
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

data class TvSearchUiState(
    val input: String = "",
    val suggestions: List<String> = emptyList(),
    val history: List<String> = emptyList(),
    val results: List<MediaItem> = emptyList(),
    val trending: List<MediaItem> = emptyList(),
    val hotBoards: List<SearchHotBoardTab> = emptyList(),
    val tastePicks: List<MediaItem> = emptyList(),
    val selectedDiscoveryTab: String = "all",
    val activeFilter: String = "全部",
    val fallbackQuery: String? = null,
    val isSearching: Boolean = false,
    val activeKeyword: String = ""
) {
    fun filteredResults(): List<MediaItem> {
        if (activeFilter == "全部") return results
        return results.filter { item ->
            val tag = when {
                item.isShortDrama -> "短剧"
                item.kind == MediaKind.ANIME -> "动漫"
                item.kind == MediaKind.VARIETY -> "综艺"
                item.kind == MediaKind.MOVIE || item.kind == MediaKind.DOCUMENTARY -> "电影"
                else -> "剧集"
            }
            tag == activeFilter
        }
    }
}

@HiltViewModel
class TvSearchViewModel @Inject constructor(
    private val repo: MediaRepository
) : ViewModel() {

    private val inputFlow = MutableStateFlow("")
    private val resultsFlow = MutableStateFlow<List<MediaItem>>(emptyList())
    private val searchingFlow = MutableStateFlow(false)
    private val activeKeywordFlow = MutableStateFlow("")
    private val hotBoardsFlow = MutableStateFlow<List<SearchHotBoardTab>>(emptyList())
    private val tastePicksFlow = MutableStateFlow<List<MediaItem>>(emptyList())
    private val selectedTabFlow = MutableStateFlow("all")
    private val activeFilterFlow = MutableStateFlow("全部")
    private var searchJob: Job? = null

    private val localCatalogFlow = repo.observeAggregatedLibrary(null, 500)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    init {
        viewModelScope.launch {
            hotBoardsFlow.value = runCatching {
                repo.loadSearchHotBoards(scope = "home", perTabLimit = 12)
            }.getOrDefault(emptyList())
            tastePicksFlow.value = runCatching {
                repo.loadExplorePresetFilms(presetId = "smart", limit = 12)
            }.getOrDefault(emptyList())
        }
    }

    private val discoveryFlow = combine(
        hotBoardsFlow,
        tastePicksFlow,
        selectedTabFlow,
        activeFilterFlow
    ) { boards, tastes, tab, filter ->
        DiscoveryBundle(boards, tastes, tab, filter)
    }

    private data class DiscoveryBundle(
        val boards: List<SearchHotBoardTab>,
        val tastes: List<MediaItem>,
        val selectedTab: String,
        val activeFilter: String
    )

    val uiState: StateFlow<TvSearchUiState> = combine(
        inputFlow,
        localCatalogFlow,
        repo.observeSearchHistory("home"),
        resultsFlow,
        combine(
            combine(searchingFlow, activeKeywordFlow) { s, k -> s to k },
            discoveryFlow
        ) { sk, disc -> sk to disc }
    ) { input, catalog, history, results, (sk, disc) ->
        val (searching, activeKw) = sk
        val titles = catalog.map { it.title }
        val fallback = if (!searching && activeKw.isNotBlank() && results.isEmpty()) {
            SearchEngine.suggestQueryFallback(activeKw)
        } else {
            null
        }
        TvSearchUiState(
            input = input,
            suggestions = PinyinInitialMatcher.match(input, titles, limit = 8),
            history = history.take(8),
            results = results,
            trending = catalog.take(12),
            hotBoards = disc.boards,
            tastePicks = disc.tastes,
            selectedDiscoveryTab = disc.selectedTab,
            activeFilter = disc.activeFilter,
            fallbackQuery = fallback,
            isSearching = searching,
            activeKeyword = activeKw
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), TvSearchUiState())

    fun appendChar(ch: String) {
        inputFlow.value = (inputFlow.value + ch).take(24)
    }

    fun backspace() {
        val cur = inputFlow.value
        if (cur.isNotEmpty()) inputFlow.value = cur.dropLast(1)
    }

    fun clearInput() {
        inputFlow.value = ""
        resultsFlow.value = emptyList()
        activeKeywordFlow.value = ""
        activeFilterFlow.value = "全部"
        searchJob?.cancel()
        searchingFlow.value = false
    }

    fun selectDiscoveryTab(tabId: String) {
        selectedTabFlow.value = tabId
    }

    fun selectResultFilter(filter: String) {
        activeFilterFlow.value = filter
    }

    fun submitSearch(keyword: String) {
        val clean = keyword.trim()
        if (clean.isBlank()) return
        inputFlow.value = clean
        activeKeywordFlow.value = clean
        activeFilterFlow.value = "全部"
        searchJob?.cancel()
        searchJob = viewModelScope.launch {
            searchingFlow.value = true
            repo.addSearchHistory(clean, "home")
            try {
                repo.searchStreaming(clean, "home").collect { items ->
                    resultsFlow.value = items
                }
            } finally {
                searchingFlow.value = false
            }
        }
    }

    fun cacheMedia(item: MediaItem) {
        repo.cacheMedia(item)
    }

    fun clearSearchHistory() {
        viewModelScope.launch {
            repo.clearSearchHistory("home")
        }
    }
}
