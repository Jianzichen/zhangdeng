package com.reel.tv.ui.search

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.reel.core.data.MediaRepository
import com.reel.core.model.MediaItem
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

data class TvSearchUiState(
    val input: String = "",
    val suggestions: List<String> = emptyList(),
    val history: List<String> = emptyList(),
    val results: List<MediaItem> = emptyList(),
    val isSearching: Boolean = false,
    val activeKeyword: String = ""
)

@HiltViewModel
class TvSearchViewModel @Inject constructor(
    private val repo: MediaRepository
) : ViewModel() {

    private val inputFlow = MutableStateFlow("")
    private val resultsFlow = MutableStateFlow<List<MediaItem>>(emptyList())
    private val searchingFlow = MutableStateFlow(false)
    private val activeKeywordFlow = MutableStateFlow("")
    private var searchJob: Job? = null

    private val localTitlesFlow = repo.observeAggregatedLibrary(null, 500)
        .map { list -> list.map { it.title } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val uiState: StateFlow<TvSearchUiState> = combine(
        inputFlow,
        localTitlesFlow,
        repo.observeSearchHistory("home"),
        resultsFlow,
        combine(searchingFlow, activeKeywordFlow) { s, k -> s to k }
    ) { input, titles, history, results, (searching, activeKw) ->
        TvSearchUiState(
            input = input,
            suggestions = PinyinInitialMatcher.match(input, titles, limit = 8),
            history = history.take(8),
            results = results,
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
        searchJob?.cancel()
        searchingFlow.value = false
    }

    fun submitSearch(keyword: String) {
        val clean = keyword.trim()
        if (clean.isBlank()) return
        inputFlow.value = clean
        activeKeywordFlow.value = clean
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
}
