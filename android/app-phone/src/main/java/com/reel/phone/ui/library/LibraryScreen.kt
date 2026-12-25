package com.reel.phone.ui.library

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.LocalMovies
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.reel.core.data.MediaRepository
import com.reel.core.designsystem.component.CinemaEmptyState
import com.reel.core.designsystem.component.PosterCard
import com.reel.core.designsystem.component.SourceChip
import com.reel.core.designsystem.theme.ReelColors
import com.reel.core.model.MediaItem
import com.reel.phone.BuildConfig
import com.reel.phone.ui.motion.LamplitMotion
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import javax.inject.Inject

data class LibraryUiState(
    val hasSource: Boolean = false,
    val enabledSourceCount: Int = 0,
    val activeCategory: String = "全部",
    val activeSort: String = "默认热度",
    val activeYear: String = "全部",
    val items: List<MediaItem> = emptyList(),
    val refreshing: Boolean = false
)

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class LibraryViewModel @Inject constructor(
    private val repository: MediaRepository
) : ViewModel() {
    private val _selectedCategory = MutableStateFlow("全部")
    private val _selectedSort = MutableStateFlow("默认热度")
    private val _selectedYear = MutableStateFlow("全部")
    private val _refreshing = MutableStateFlow(false)

    val categories = listOf("全部", "国产剧", "国产电影", "海外影视", "动漫", "少儿", "综艺")
    val sortOptions = listOf("默认热度", "年份倒序", "片名排序")
    val yearOptions = listOf("全部", "2026", "2025", "2024", "更早")

    val state: StateFlow<LibraryUiState> = combine(
        repository.observeSourceConfigs(),
        _selectedCategory,
        _selectedCategory.flatMapLatest { cat -> repository.observeAggregatedLibrary(cat, limit = 2000) },
        combine(_selectedSort, _selectedYear, _refreshing) { s, y, r -> Triple(s, y, r) }
    ) { cfgs, activeCat, items, (sort, year, refreshing) ->
        val filtered = when (year) {
            "全部" -> items
            "更早" -> items.filter { (it.year ?: 0) in 1900..2023 }
            else -> items.filter { it.year?.toString() == year }
        }
        val sorted = when (sort) {
            "年份倒序" -> filtered.sortedByDescending { it.year ?: 0 }
            "片名排序" -> filtered.sortedBy { it.title }
            else -> filtered
        }
        LibraryUiState(
            hasSource = cfgs.isNotEmpty(),
            enabledSourceCount = cfgs.count { it.isActive },
            activeCategory = activeCat,
            activeSort = sort,
            activeYear = year,
            items = sorted,
            refreshing = refreshing
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), LibraryUiState())

    fun selectCategory(category: String) {
        _selectedCategory.value = category
    }

    fun selectSort(sort: String) {
        _selectedSort.value = sort
    }

    fun selectYear(year: String) {
        _selectedYear.value = year
    }

    fun refresh() {
        if (_refreshing.value) return
        viewModelScope.launch {
            _refreshing.value = true
            runCatching { repository.refreshHomeInBackground(BuildConfig.TMDB_API_KEY) }
            _refreshing.value = false
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LibraryScreen(
    onOpenFilm: (String) -> Unit,
    onOpenSources: () -> Unit,
    onOpenSearch: () -> Unit,
    viewModel: LibraryViewModel = hiltViewModel()
) {
    val state by viewModel.state.collectAsState()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(ReelColors.Ink)
            .statusBarsPadding()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 12.dp)
                .heightIn(min = 48.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                "片库",
                fontFamily = FontFamily.Serif,
                fontWeight = FontWeight.Black,
                fontSize = 24.sp,
                letterSpacing = 2.sp,
                color = ReelColors.Paper,
                modifier = Modifier.weight(1f)
            )
            if (state.hasSource) {
                IconButton(onClick = onOpenSearch) {
                    Icon(Icons.Default.Search, contentDescription = "搜索片库", tint = ReelColors.Paper)
                }
            }
        }

        if (state.hasSource) {
            Text(
                text = "多源聚合 · ${state.items.size} 部（已启用 ${state.enabledSourceCount} 个源）",
                fontSize = 11.5.sp,
                color = ReelColors.Dim,
                modifier = Modifier.padding(start = 20.dp, end = 20.dp, bottom = 10.dp)
            )
            LazyRow(
                contentPadding = PaddingValues(horizontal = 20.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.padding(bottom = 6.dp)
            ) {
                items(viewModel.categories, key = { it }) { cat ->
                    SourceChip(
                        label = cat,
                        selected = cat == state.activeCategory,
                        onClick = { viewModel.selectCategory(cat) }
                    )
                }
            }
            LazyRow(
                contentPadding = PaddingValues(horizontal = 20.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.padding(bottom = 10.dp)
            ) {
                items(viewModel.sortOptions, key = { "sort:$it" }) { s ->
                    SourceChip(
                        label = s,
                        selected = s == state.activeSort,
                        onClick = { viewModel.selectSort(s) }
                    )
                }
                items(viewModel.yearOptions, key = { "yr:$it" }) { y ->
                    SourceChip(
                        label = if (y == "全部") "年份" else y,
                        selected = y == state.activeYear && y != "全部",
                        onClick = { viewModel.selectYear(if (state.activeYear == y) "全部" else y) }
                    )
                }
            }
        }

        PullToRefreshBox(
            isRefreshing = state.refreshing,
            onRefresh = { viewModel.refresh() },
            modifier = Modifier.weight(1f).fillMaxWidth()
        ) {
        if (!state.hasSource) {
            CinemaEmptyState(
                icon = Icons.Default.LocalMovies,
                title = "片库空空如也",
                subtitle = "前往「我的 → 影视源设置」导入配置源后，聚合片库会自动呈现于此"
            )
        } else if (state.items.isEmpty()) {
            CinemaEmptyState(
                icon = Icons.Default.LocalMovies,
                title = if (state.refreshing) "正在聚合片库…" else "当前分类暂无影片",
                subtitle = if (state.refreshing) "请稍候，正在从已启用的影视源拉取片单" else "可切换其他分类或下拉刷新重试"
            )
        } else {
            val cachedByCategory = remember { mutableStateMapOf<String, List<MediaItem>>() }
            LaunchedEffect(state.activeCategory, state.items) {
                if (state.items.isNotEmpty()) {
                    cachedByCategory[state.activeCategory] = state.items
                }
            }
            val gridState = rememberLazyGridState()
            val scope = rememberCoroutineScope()
            val showScrollTop by remember {
                derivedStateOf { gridState.firstVisibleItemIndex >= 6 }
            }
            Box(Modifier.fillMaxSize()) {
                Crossfade(
                    targetState = state.activeCategory,
                    animationSpec = tween(200, easing = LamplitMotion.CinemaEasing),
                    modifier = Modifier.fillMaxSize(),
                    label = "library_category_crossfade"
                ) { category ->
                    val displayItems = if (category == state.activeCategory) {
                        state.items
                    } else {
                        cachedByCategory[category].orEmpty()
                    }
                    LazyVerticalGrid(
                        state = gridState,
                        columns = GridCells.Adaptive(minSize = 104.dp),
                        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 104.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalArrangement = Arrangement.spacedBy(16.dp),
                        modifier = Modifier.fillMaxSize()
                    ) {
                        items(displayItems, key = { "lib:$category:${it.id}" }) { f ->
                            PosterCard(
                                title = f.title,
                                subtitle = listOfNotNull(f.year?.toString(), f.rawCategory.takeIf(String::isNotBlank)).joinToString(" · "),
                                posterUrl = f.posterUrl,
                                badge = f.remarks.takeIf(String::isNotBlank),
                                cloudBadge = false,
                                referer = f.posterReferer,
                                width = null,
                                onClick = { onOpenFilm(f.id) },
                                modifier = Modifier.animateItem()
                            )
                        }
                    }
                }
                if (showScrollTop) {
                    SmallFloatingActionButton(
                        onClick = { scope.launch { gridState.animateScrollToItem(0) } },
                        containerColor = ReelColors.Lamp,
                        contentColor = ReelColors.LampInk,
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(end = 20.dp, bottom = 104.dp)
                    ) {
                        Icon(Icons.Default.KeyboardArrowUp, contentDescription = "回到顶部")
                    }
                }
            }
        }
        }
    }
}
