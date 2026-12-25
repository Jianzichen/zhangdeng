package com.reel.tv.ui.library

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.reel.core.data.MediaRepository
import com.reel.core.model.MediaItem
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.stateIn
import javax.inject.Inject

@HiltViewModel
class TvLibraryViewModel @Inject constructor(
    private val repo: MediaRepository
) : ViewModel() {

    val categories = listOf("全部", "国产剧", "国产电影", "海外影视", "综艺", "动漫", "少儿")
    private val _selectedCategory = MutableStateFlow("全部")
    val selectedCategory: StateFlow<String> = _selectedCategory
    private val _sortByYear = MutableStateFlow(false)
    val sortByYear: StateFlow<Boolean> = _sortByYear

    @OptIn(ExperimentalCoroutinesApi::class)
    val items: StateFlow<List<MediaItem>> = combine(
        _selectedCategory.flatMapLatest { cat ->
            repo.observeAggregatedLibrary(
                category = if (cat == "全部") null else cat,
                limit = 1000
            )
        },
        _sortByYear
    ) { list, byYear ->
        if (byYear) list.sortedByDescending { it.year ?: 0 } else list
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    fun selectCategory(category: String) {
        _selectedCategory.value = category
    }

    fun toggleSort() {
        _sortByYear.value = !_sortByYear.value
    }

    fun cacheMedia(item: MediaItem) {
        repo.cacheMedia(item)
    }
}
