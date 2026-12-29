package com.reel.phone.ui.search

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.reel.core.data.MediaRepository
import com.reel.core.designsystem.component.SourceChip
import com.reel.core.designsystem.theme.ReelColors
import com.reel.core.model.MediaItem
import com.reel.core.model.MediaKind
import com.reel.core.model.SearchEngine
import com.reel.core.model.SearchExplorePreset
import com.reel.core.model.SearchExplorePresets
import com.reel.core.model.SearchGuessItem
import com.reel.core.model.SearchHotBoardTab
import com.reel.core.model.SearchSortMode
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import javax.inject.Inject

data class SearchResultEntry(
    val id: String,
    val title: String,
    val year: Int?,
    val kind: MediaKind,
    val posterUrl: String?,
    val posterReferer: String? = null,
    val remarks: String,
    val routeCount: Int,
    val isShortDrama: Boolean,
    val filterTag: String, // "剧集" | "电影" | "动漫" | "综艺" | "短剧"
    val synopsis: String = "",
    val rating: Double? = null,
    val region: String = "",
    val relevanceScore: Int = 0
)

data class SearchUiState(
    val scope: String = "home", // "home" | "library" | "short_drama"
    val query: String = "",
    val searching: Boolean = false,
    val results: List<SearchResultEntry> = emptyList(),
    val suggestions: List<MediaRepository.SearchSuggestion> = emptyList(),
    val activeFilter: String = "全部",
    val activeSort: SearchSortMode = SearchSortMode.RELEVANCE,
    val searched: Boolean = false,
    val history: List<String> = emptyList(),
    val hotBoards: List<SearchHotBoardTab> = emptyList(),
    val selectedBoardId: String = "all",
    val guessItems: List<SearchGuessItem> = emptyList(),
    val guessPage: Int = 0,
    val activeExplorePreset: SearchExplorePreset? = null,
    val exploreLoading: Boolean = false,
    val exploreResults: List<SearchResultEntry> = emptyList()
)

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class SearchViewModel @Inject constructor(
    private val repository: MediaRepository
) : ViewModel() {
    private val scopeFlow = MutableStateFlow("home")
    private val _state = MutableStateFlow(SearchUiState())
    val state: StateFlow<SearchUiState> = _state.asStateFlow()
    private var searchJob: Job? = null
    private var suggestJob: Job? = null
    private var exploreJob: Job? = null

    init {
        viewModelScope.launch {
            scopeFlow.flatMapLatest { sc ->
                repository.observeSearchHistory(sc)
            }.collect { hist ->
                _state.update { it.copy(history = hist) }
            }
        }
        viewModelScope.launch {
            scopeFlow.collectLatest { sc ->
                val boards = runCatching { repository.loadSearchHotBoards(sc, perTabLimit = 10) }
                    .getOrDefault(emptyList())
                val guess = runCatching { repository.loadGuessYouWant(sc, page = 0, limit = 6) }
                    .getOrDefault(emptyList())
                _state.update {
                    it.copy(
                        hotBoards = boards,
                        selectedBoardId = boards.firstOrNull()?.id ?: "all",
                        guessItems = guess,
                        guessPage = 0
                    )
                }
            }
        }
    }

    fun setScope(scope: String) {
        if (scopeFlow.value != scope) {
            exploreJob?.cancel()
            scopeFlow.value = scope
            _state.update {
                it.copy(
                    scope = scope,
                    activeFilter = "全部",
                    activeSort = SearchSortMode.RELEVANCE,
                    activeExplorePreset = null,
                    exploreResults = emptyList()
                )
            }
        }
    }

    fun updateQuery(q: String) {
        val trimmed = q.trim()
        if (trimmed.isNotEmpty()) exploreJob?.cancel()
        _state.update {
            it.copy(
                query = q,
                searched = false,
                searching = false,
                activeExplorePreset = if (trimmed.isNotEmpty()) null else it.activeExplorePreset,
                results = if (trimmed.isEmpty()) emptyList() else it.results,
                suggestions = if (trimmed.isEmpty()) emptyList() else it.suggestions
            )
        }
        suggestJob?.cancel()
        if (trimmed.isEmpty()) return
        val scope = _state.value.scope
        suggestJob = viewModelScope.launch {
            delay(140)
            runCatching {
                repository.suggestTitlesFlow(trimmed, scope).collect { list ->
                    if (!_state.value.searched && _state.value.query.trim() == trimmed) {
                        _state.update { it.copy(suggestions = list) }
                    }
                }
            }
        }
    }

    fun selectFilter(filter: String) {
        _state.update { it.copy(activeFilter = filter) }
    }

    fun selectSort(sort: SearchSortMode) {
        _state.update { it.copy(activeSort = sort) }
    }

    fun selectBoardTab(tabId: String) {
        _state.update { it.copy(selectedBoardId = tabId) }
    }

    fun refreshGuessItems() {
        val nextPage = _state.value.guessPage + 1
        val sc = scopeFlow.value
        viewModelScope.launch {
            val items = runCatching { repository.loadGuessYouWant(sc, page = nextPage, limit = 6) }
                .getOrDefault(emptyList())
            if (items.isNotEmpty()) {
                _state.update { it.copy(guessItems = items, guessPage = nextPage) }
            }
        }
    }

    fun openExplorePreset(preset: SearchExplorePreset) {
        exploreJob?.cancel()
        _state.update {
            it.copy(
                activeExplorePreset = preset,
                exploreLoading = true,
                exploreResults = emptyList(),
                activeFilter = "全部",
                activeSort = SearchSortMode.RELEVANCE,
                searched = false,
                query = ""
            )
        }
        exploreJob = viewModelScope.launch {
            val films = runCatching { repository.loadExplorePresetFilms(preset.id, limit = 30) }
                .getOrDefault(emptyList())
            if (_state.value.activeExplorePreset?.id == preset.id) {
                _state.update {
                    it.copy(
                        exploreLoading = false,
                        exploreResults = films.map { item -> item.toSearchEntry(relevance = 0) }
                    )
                }
            }
        }
    }

    fun closeExplorePreset() {
        exploreJob?.cancel()
        _state.update {
            it.copy(
                activeExplorePreset = null,
                exploreLoading = false,
                exploreResults = emptyList(),
                activeFilter = "全部"
            )
        }
    }

    fun removeHistoryItem(keyword: String) {
        val sc = scopeFlow.value
        viewModelScope.launch { repository.removeSearchHistory(keyword, sc) }
    }

    fun clearHistory() {
        val sc = scopeFlow.value
        viewModelScope.launch { repository.clearSearchHistory(sc) }
    }

    fun submit(overrideQuery: String? = null) {
        val kw = (overrideQuery ?: _state.value.query).trim()
        if (kw.isBlank()) return
        val scope = scopeFlow.value
        suggestJob?.cancel()
        searchJob?.cancel()
        exploreJob?.cancel()
        _state.update {
            it.copy(
                query = kw,
                searching = true,
                searched = true,
                results = emptyList(),
                suggestions = emptyList(),
                activeFilter = "全部",
                activeSort = SearchSortMode.RELEVANCE,
                activeExplorePreset = null
            )
        }
        searchJob = viewModelScope.launch {
            repository.addSearchHistory(kw, scope)
            runCatching {
                repository.searchStreaming(kw, scope).collect { items ->
                    val entries = items.map { item ->
                        item.toSearchEntry(
                            relevance = SearchEngine.textRelevance(
                                title = item.title,
                                queryRaw = kw,
                                actors = item.cast,
                                director = item.director,
                                genres = item.genres,
                                unifiedCategory = item.rawCategory,
                                synopsis = item.synopsis
                            )
                        )
                    }
                    _state.update { it.copy(results = entries) }
                }
            }
            _state.update { it.copy(searching = false) }
        }
    }

    private fun MediaItem.toSearchEntry(relevance: Int): SearchResultEntry = SearchResultEntry(
        id = id,
        title = title,
        year = year,
        kind = kind,
        posterUrl = posterUrl,
        posterReferer = posterReferer,
        remarks = remarks,
        routeCount = routes.size,
        isShortDrama = isShortDrama,
        filterTag = kindToFilterTag(kind, isShortDrama = isShortDrama),
        synopsis = synopsis,
        rating = primaryScore(),
        region = region,
        relevanceScore = relevance
    )

    private fun kindToFilterTag(kind: MediaKind, isShortDrama: Boolean): String = when {
        isShortDrama -> "短剧"
        kind == MediaKind.ANIME -> "动漫"
        kind == MediaKind.VARIETY -> "综艺"
        kind == MediaKind.MOVIE || kind == MediaKind.DOCUMENTARY -> "电影"
        else -> "剧集"
    }
}

@Composable
fun SearchScreen(
    scope: String = "home",
    onBack: () -> Unit,
    onOpenFilm: (String) -> Unit,
    viewModel: SearchViewModel = hiltViewModel()
) {
    LaunchedEffect(scope) { viewModel.setScope(scope) }
    val state by viewModel.state.collectAsState()
    val keyboard = LocalSoftwareKeyboardController.current
    val submitAndHideKeyboard: (String?) -> Unit = { override ->
        keyboard?.hide()
        viewModel.submit(override)
    }

    val filterTabs = remember(scope) {
        when (scope) {
            "library" -> listOf("全部", "剧集", "电影", "动漫", "综艺")
            "short_drama" -> emptyList()
            else -> listOf("全部", "剧集", "电影", "动漫", "综艺", "短剧")
        }
    }

    val placeholderText = when (scope) {
        "library" -> "搜索片库、拼音首字母、导演或演员"
        "short_drama" -> "搜索短剧名称"
        else -> "搜索片名、拼音首字母（如 qyn）、导演或演员"
    }

    val activeListRaw = if (state.activeExplorePreset != null) state.exploreResults else state.results
    val displayedResults = remember(activeListRaw, state.activeFilter, state.activeSort, filterTabs) {
        val filtered = if (filterTabs.isEmpty() || state.activeFilter == "全部") {
            activeListRaw
        } else {
            activeListRaw.filter { it.filterTag == state.activeFilter }
        }
        when (state.activeSort) {
            SearchSortMode.RELEVANCE -> filtered
            SearchSortMode.ROUTES -> filtered.sortedByDescending { it.routeCount }
            SearchSortMode.NEWEST -> filtered.sortedByDescending { it.year ?: 0 }
            SearchSortMode.RATING -> filtered.sortedByDescending { it.rating ?: 0.0 }
        }
    }

    val fallbackFilms = remember(state.hotBoards) {
        state.hotBoards.firstOrNull()?.items?.map { it.media }?.take(6).orEmpty()
    }
    val fallbackQuery = remember(state.query, state.searched, displayedResults.isEmpty()) {
        if (state.searched && displayedResults.isEmpty()) SearchEngine.suggestQueryFallback(state.query) else null
    }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(ReelColors.Ink)
            .statusBarsPadding()
    ) {
        val isMediumWide = maxWidth >= 600.dp
        val isExpandedWide = maxWidth >= 840.dp
        val resultCols = when {
            maxWidth >= 960.dp -> 3
            maxWidth >= 600.dp -> 2
            else -> 1
        }
        val horizontalPad = if (isMediumWide) 28.dp else 20.dp

        Column(
            modifier = Modifier
                .widthIn(max = 1120.dp)
                .fillMaxSize()
                .align(Alignment.TopCenter)
        ) {
        // Capsule Search Input Bar (centered and capped on wide screens)
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = if (isMediumWide) 28.dp else 16.dp, vertical = 12.dp),
            contentAlignment = Alignment.Center
        ) {
        Row(
            modifier = Modifier
                .widthIn(max = 780.dp)
                .fillMaxWidth()
                .background(ReelColors.Ink2, RoundedCornerShape(24.dp))
                .padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = {
                if (state.activeExplorePreset != null) viewModel.closeExplorePreset() else onBack()
            }) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回", tint = ReelColors.Paper)
            }
            TextField(
                value = state.query,
                onValueChange = viewModel::updateQuery,
                placeholder = { Text(placeholderText, color = ReelColors.Faint, fontSize = 13.5.sp, maxLines = 1) },
                singleLine = true,
                colors = TextFieldDefaults.colors(
                    focusedContainerColor = Color.Transparent,
                    unfocusedContainerColor = Color.Transparent,
                    focusedIndicatorColor = Color.Transparent,
                    unfocusedIndicatorColor = Color.Transparent,
                    focusedTextColor = ReelColors.Paper,
                    unfocusedTextColor = ReelColors.Paper
                ),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { submitAndHideKeyboard(null) }),
                modifier = Modifier.weight(1f)
            )
            if (state.query.isNotBlank()) {
                IconButton(onClick = { viewModel.updateQuery("") }) {
                    Icon(Icons.Default.Close, contentDescription = "清除", tint = ReelColors.Dim, modifier = Modifier.size(18.dp))
                }
            }
            IconButton(onClick = { submitAndHideKeyboard(null) }) {
                Icon(Icons.Default.Search, contentDescription = "搜索", tint = ReelColors.Lamp)
            }
        }
        }

        // Preset banner when browsing an Explore category card
        state.activeExplorePreset?.let { preset ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = horizontalPad, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column {
                    Text(
                        text = preset.title,
                        fontFamily = FontFamily.Serif,
                        fontWeight = FontWeight.Bold,
                        fontSize = 18.sp,
                        color = ReelColors.Paper
                    )
                    Text(preset.subtitle, fontSize = 11.5.sp, color = ReelColors.Dim)
                }
                TextButton(onClick = viewModel::closeExplorePreset) {
                    Text("返回发现", fontSize = 12.5.sp, color = ReelColors.Lamp)
                }
            }
        }

        // Filter + Sort toolbars (single aligned row on wide screens, stacked on compact phones)
        val showingListView = (state.searched || state.activeExplorePreset != null) && activeListRaw.isNotEmpty()
        if (showingListView) {
            if (isMediumWide) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = horizontalPad, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    if (filterTabs.isNotEmpty()) {
                        LazyRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            items(filterTabs, key = { it }) { tag ->
                                val count = if (tag == "全部") activeListRaw.size else activeListRaw.count { it.filterTag == tag }
                                SourceChip(
                                    label = tag,
                                    detail = if (count > 0) "$count" else null,
                                    selected = state.activeFilter == tag,
                                    onClick = { viewModel.selectFilter(tag) }
                                )
                            }
                        }
                    } else {
                        Spacer(Modifier.weight(1f))
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                        SearchSortMode.entries.forEach { mode ->
                            val selected = state.activeSort == mode
                            Text(
                                text = mode.label,
                                fontSize = 12.sp,
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                                color = if (selected) ReelColors.Lamp else ReelColors.Dim,
                                modifier = Modifier
                                    .background(
                                        if (selected) ReelColors.Lamp.copy(alpha = 0.14f) else Color.Transparent,
                                        RoundedCornerShape(10.dp)
                                    )
                                    .clickable { viewModel.selectSort(mode) }
                                    .padding(horizontal = 10.dp, vertical = 4.dp)
                            )
                        }
                    }
                }
            } else {
                if (filterTabs.isNotEmpty()) {
                    LazyRow(
                        contentPadding = PaddingValues(horizontal = horizontalPad),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.padding(bottom = 8.dp)
                    ) {
                        items(filterTabs, key = { it }) { tag ->
                            val count = if (tag == "全部") activeListRaw.size else activeListRaw.count { it.filterTag == tag }
                            SourceChip(
                                label = tag,
                                detail = if (count > 0) "$count" else null,
                                selected = state.activeFilter == tag,
                                onClick = { viewModel.selectFilter(tag) }
                            )
                        }
                    }
                }
                LazyRow(
                    contentPadding = PaddingValues(horizontal = horizontalPad),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.padding(bottom = 8.dp)
                ) {
                    items(SearchSortMode.entries, key = { it.name }) { mode ->
                        val selected = state.activeSort == mode
                        Text(
                            text = mode.label,
                            fontSize = 12.sp,
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                            color = if (selected) ReelColors.Lamp else ReelColors.Dim,
                            modifier = Modifier
                                .background(
                                    if (selected) ReelColors.Lamp.copy(alpha = 0.14f) else Color.Transparent,
                                    RoundedCornerShape(10.dp)
                                )
                                .clickable { viewModel.selectSort(mode) }
                                .padding(horizontal = 10.dp, vertical = 4.dp)
                        )
                    }
                }
            }
        }

        if (state.searching && state.results.isNotEmpty()) {
            LinearProgressIndicator(
                color = ReelColors.Lamp,
                trackColor = ReelColors.Ink2,
                modifier = Modifier.fillMaxWidth().height(2.dp)
            )
        }

        when {
            // Loading initial results or explore preset
            (state.searching && state.results.isEmpty()) || (state.activeExplorePreset != null && state.exploreLoading) -> {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = ReelColors.Lamp)
                }
            }

            // Typing / Autocomplete State: Direct Hit Cards + Highlighted Keyword Suggestions
            !state.searched && state.activeExplorePreset == null && state.query.isNotBlank() -> {
                val directHits = state.suggestions.filter { it.mediaId != null && !it.posterUrl.isNullOrBlank() }.take(2)
                val directIds = directHits.map { it.mediaId }.toSet()
                val textSuggestions = state.suggestions.filter { it.mediaId == null || it.mediaId !in directIds }

                if (state.suggestions.isNotEmpty()) {
                    LazyColumn(
                        contentPadding = PaddingValues(horizontal = horizontalPad, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier
                            .widthIn(max = 840.dp)
                            .fillMaxWidth()
                            .weight(1f)
                            .align(Alignment.CenterHorizontally)
                    ) {
                        if (directHits.isNotEmpty()) {
                            item {
                                Text("最佳直达", fontSize = 12.sp, color = ReelColors.Dim, modifier = Modifier.padding(bottom = 2.dp))
                            }
                            if (isMediumWide && directHits.size == 2) {
                                item(key = "direct_pair") {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                                    ) {
                                        directHits.forEach { hit ->
                                            DirectSuggestionCard(
                                                suggestion = hit,
                                                query = state.query,
                                                onOpenFilm = onOpenFilm,
                                                modifier = Modifier.weight(1f)
                                            )
                                        }
                                    }
                                }
                            } else {
                                items(directHits, key = { "direct:${it.mediaId}" }) { hit ->
                                    DirectSuggestionCard(
                                        suggestion = hit,
                                        query = state.query,
                                        onOpenFilm = onOpenFilm
                                    )
                                }
                            }
                        }
                        if (textSuggestions.isNotEmpty()) {
                            item {
                                Spacer(Modifier.height(4.dp))
                                Text("相关联想", fontSize = 12.sp, color = ReelColors.Dim)
                            }
                            items(textSuggestions, key = { "sug:${it.title}:${it.year}" }) { s ->
                                KeywordSuggestionRow(
                                    suggestion = s,
                                    query = state.query,
                                    onSearch = submitAndHideKeyboard
                                )
                                HorizontalDivider(color = ReelColors.Line)
                            }
                        }
                    }
                } else {
                    Box(Modifier.fillMaxSize().padding(bottom = 80.dp), contentAlignment = Alignment.Center) {
                        Text("按回车或点击右侧搜索图标查找「${state.query.trim()}」", fontSize = 13.5.sp, color = ReelColors.Dim)
                    }
                }
            }

            // Empty / Discovery Hub State (responsive: 2-pane expanded Pad, balanced medium Pad, stacked Phone)
            !state.searched && state.activeExplorePreset == null -> {
                val activeExplorePresets = if (scope == "short_drama") {
                    SearchExplorePresets.SHORT_DRAMA
                } else {
                    SearchExplorePresets.ALL
                }
                LazyColumn(
                    contentPadding = PaddingValues(start = horizontalPad, end = horizontalPad, top = 6.dp, bottom = 36.dp),
                    verticalArrangement = Arrangement.spacedBy(22.dp),
                    modifier = Modifier.fillMaxSize()
                ) {
                    if (isExpandedWide) {
                        item(key = "pad_two_pane_hub") {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(24.dp),
                                verticalAlignment = Alignment.Top
                            ) {
                                Column(
                                    modifier = Modifier.weight(1.05f),
                                    verticalArrangement = Arrangement.spacedBy(22.dp)
                                ) {
                                    if (state.history.isNotEmpty()) {
                                        SearchHistorySection(
                                            history = state.history,
                                            onClickKeyword = submitAndHideKeyboard,
                                            onRemoveKeyword = viewModel::removeHistoryItem,
                                            onClearAll = viewModel::clearHistory
                                        )
                                    }
                                    if (state.guessItems.isNotEmpty()) {
                                        GuessYouWantSection(
                                            items = state.guessItems,
                                            onClickItem = { guess -> submitAndHideKeyboard(guess.keyword) },
                                            onRefresh = viewModel::refreshGuessItems,
                                            columns = 2
                                        )
                                    }
                                    SearchExploreGridSection(
                                        presets = activeExplorePresets,
                                        onSelectPreset = viewModel::openExplorePreset,
                                        columns = 2
                                    )
                                }
                                if (state.hotBoards.isNotEmpty()) {
                                    Column(modifier = Modifier.weight(0.95f)) {
                                        SearchHotBoardSection(
                                            tabs = state.hotBoards,
                                            selectedTabId = state.selectedBoardId,
                                            onSelectTab = viewModel::selectBoardTab,
                                            onOpenFilm = onOpenFilm,
                                            twoColumnItems = false
                                        )
                                    }
                                }
                            }
                        }
                    } else {
                        if (state.history.isNotEmpty()) {
                            item {
                                SearchHistorySection(
                                    history = state.history,
                                    onClickKeyword = submitAndHideKeyboard,
                                    onRemoveKeyword = viewModel::removeHistoryItem,
                                    onClearAll = viewModel::clearHistory
                                )
                            }
                        }
                        if (state.guessItems.isNotEmpty()) {
                            item {
                                GuessYouWantSection(
                                    items = state.guessItems,
                                    onClickItem = { guess -> submitAndHideKeyboard(guess.keyword) },
                                    onRefresh = viewModel::refreshGuessItems,
                                    columns = if (isMediumWide) 3 else 2
                                )
                            }
                        }
                        if (state.hotBoards.isNotEmpty()) {
                            item {
                                SearchHotBoardSection(
                                    tabs = state.hotBoards,
                                    selectedTabId = state.selectedBoardId,
                                    onSelectTab = viewModel::selectBoardTab,
                                    onOpenFilm = onOpenFilm,
                                    twoColumnItems = isMediumWide
                                )
                            }
                        }
                        item {
                            SearchExploreGridSection(
                                presets = activeExplorePresets,
                                onSelectPreset = viewModel::openExplorePreset,
                                columns = if (isMediumWide) 3 else 2
                            )
                        }
                    }
                }
            }

            // Empty Result Fallback (with noise-stripped fallback query + recommended posters)
            displayedResults.isEmpty() -> {
                if (state.activeExplorePreset != null) {
                    Box(Modifier.fillMaxSize().padding(32.dp), contentAlignment = Alignment.Center) {
                        Text("当前题材暂无可播影片", color = ReelColors.Dim, fontSize = 14.sp)
                    }
                } else {
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
                        Box(modifier = Modifier.widthIn(max = 880.dp).fillMaxSize()) {
                            EmptySearchFallbackSection(
                                query = state.query,
                                fallbackQuery = fallbackQuery,
                                fallbackFilms = fallbackFilms,
                                onTryFallback = submitAndHideKeyboard,
                                onOpenFilm = onOpenFilm,
                                columns = when {
                                    isExpandedWide -> 6
                                    isMediumWide -> 4
                                    else -> 3
                                }
                            )
                        }
                    }
                }
            }

            // Rich Results List / Responsive 2-3 Column Card Grid on Pads
            else -> {
                val showHero = state.activeExplorePreset == null &&
                    state.activeSort == SearchSortMode.RELEVANCE &&
                    displayedResults.first().relevanceScore >= 650
                val heroEntry = if (showHero) displayedResults.first() else null
                val listEntries = if (showHero) displayedResults.drop(1) else displayedResults

                LazyColumn(
                    contentPadding = PaddingValues(start = horizontalPad, end = horizontalPad, top = 6.dp, bottom = 32.dp),
                    verticalArrangement = Arrangement.spacedBy(if (resultCols >= 2) 12.dp else 4.dp),
                    modifier = Modifier.fillMaxSize()
                ) {
                    item {
                        Text(
                            text = if (state.searching) {
                                "正在多源流式检索… 已找到 ${displayedResults.size} 部"
                            } else if (state.activeExplorePreset != null) {
                                "精选 ${displayedResults.size} 部可播佳作"
                            } else {
                                "找到 ${displayedResults.size} 部，同名线路已自动合并"
                            },
                            fontSize = 12.sp,
                            color = ReelColors.Dim,
                            modifier = Modifier.padding(bottom = if (resultCols >= 2) 2.dp else 8.dp)
                        )
                    }
                    if (heroEntry != null) {
                        item(key = "hero:${heroEntry.id}") {
                            HeroSearchResultCard(
                                entry = heroEntry,
                                query = state.query,
                                onOpenFilm = onOpenFilm,
                                isWide = isMediumWide,
                                modifier = if (isMediumWide) Modifier.widthIn(max = 760.dp) else Modifier
                            )
                            if (resultCols == 1) Spacer(Modifier.height(10.dp))
                        }
                    }
                    if (resultCols >= 2) {
                        items(
                            items = listEntries.chunked(resultCols),
                            key = { row -> "grid:${row.joinToString("_") { "${it.id}_${it.year}" }}" }
                        ) { rowEntries ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                rowEntries.forEach { entry ->
                                    SearchResultCard(
                                        entry = entry,
                                        query = state.query,
                                        onOpenFilm = onOpenFilm,
                                        asCard = true,
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                                repeat(resultCols - rowEntries.size) {
                                    Spacer(Modifier.weight(1f))
                                }
                            }
                        }
                    } else {
                        items(listEntries, key = { "${it.id}_${it.year}" }) { entry ->
                            SearchResultCard(
                                entry = entry,
                                query = state.query,
                                onOpenFilm = onOpenFilm
                            )
                            HorizontalDivider(color = ReelColors.Line)
                        }
                    }
                }
            }
        }
        }
    }
}
