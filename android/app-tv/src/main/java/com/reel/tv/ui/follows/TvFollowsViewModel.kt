package com.reel.tv.ui.follows

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.reel.core.data.MediaRepository
import com.reel.core.model.DiaryEntry
import com.reel.core.model.FollowedShow
import com.reel.core.model.WatchHistory
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

enum class TvFollowsTab(val label: String) {
    FOLLOWED("我追的剧"),
    HISTORY("观看历史"),
    WATCHED("已看过")
}

data class TvFollowsUiState(
    val selectedTab: TvFollowsTab = TvFollowsTab.FOLLOWED,
    val followed: List<FollowedShow> = emptyList(),
    val history: List<WatchHistory> = emptyList(),
    val diary: List<DiaryEntry> = emptyList()
)

@HiltViewModel
class TvFollowsViewModel @Inject constructor(
    private val repo: MediaRepository
) : ViewModel() {

    private val tabFlow = MutableStateFlow(TvFollowsTab.FOLLOWED)

    val uiState: StateFlow<TvFollowsUiState> = combine(
        tabFlow,
        repo.observeFollowedShows(),
        repo.observeContinueWatching(50),
        repo.observeDiary()
    ) { tab, followed, history, diary ->
        TvFollowsUiState(tab, followed, history, diary)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), TvFollowsUiState())

    fun selectTab(tab: TvFollowsTab) {
        tabFlow.value = tab
    }

    fun removeFollowed(mediaId: String) {
        viewModelScope.launch { repo.unfollowShow(mediaId) }
    }

    fun removeHistory(mediaId: String) {
        viewModelScope.launch { repo.removeContinueWatching(mediaId) }
    }
}
