package com.reel.tv.ui.follows

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.reel.core.data.MediaRepository
import com.reel.core.model.CustomList
import com.reel.core.model.DiaryEntry
import com.reel.core.model.FollowedShow
import com.reel.core.model.WatchHistory
import com.reel.core.database.entity.CustomListItemEntity
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

enum class TvFollowsTab(val label: String) {
    FOLLOWED("我追的剧"),
    HISTORY("观看历史"),
    WATCHED("已看过"),
    LISTS("我的片单")
}

data class TvFollowsUiState(
    val selectedTab: TvFollowsTab = TvFollowsTab.FOLLOWED,
    val followed: List<FollowedShow> = emptyList(),
    val history: List<WatchHistory> = emptyList(),
    val diary: List<DiaryEntry> = emptyList(),
    val customLists: List<CustomList> = emptyList(),
    val selectedListId: Long? = null,
    val selectedListItems: List<CustomListItemEntity> = emptyList()
)

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class TvFollowsViewModel @Inject constructor(
    private val repo: MediaRepository
) : ViewModel() {

    private val tabFlow = MutableStateFlow(TvFollowsTab.FOLLOWED)
    private val selectedListIdFlow = MutableStateFlow<Long?>(null)

    val uiState: StateFlow<TvFollowsUiState> = combine(
        combine(tabFlow, repo.observeFollowedShows(), repo.observeContinueWatching(50)) { t, f, h -> Triple(t, f, h) },
        combine(
            repo.observeDiary(),
            repo.observeCustomLists(),
            selectedListIdFlow,
            selectedListIdFlow.flatMapLatest { id -> if (id != null) repo.observeCustomListItems(id) else flowOf(emptyList()) }
        ) { d, lists, selId, items ->
            val effectiveId = selId ?: lists.firstOrNull()?.id
            if (selId == null && effectiveId != null) selectedListIdFlow.value = effectiveId
            listOf(d, lists, effectiveId, items)
        }
    ) { (tab, followed, history), extras ->
        @Suppress("UNCHECKED_CAST")
        TvFollowsUiState(
            selectedTab = tab,
            followed = followed,
            history = history,
            diary = extras[0] as List<DiaryEntry>,
            customLists = extras[1] as List<CustomList>,
            selectedListId = extras[2] as Long?,
            selectedListItems = extras[3] as List<CustomListItemEntity>
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), TvFollowsUiState())

    fun selectTab(tab: TvFollowsTab) {
        tabFlow.value = tab
    }

    fun selectCustomList(listId: Long) {
        selectedListIdFlow.value = listId
    }

    fun removeFollowed(mediaId: String) {
        viewModelScope.launch { repo.unfollowShow(mediaId) }
    }

    fun removeHistory(mediaId: String) {
        viewModelScope.launch { repo.removeContinueWatching(mediaId) }
    }
}
