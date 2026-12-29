package com.reel.phone.ui.me

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.reel.core.data.MediaRepository
import com.reel.core.database.entity.CustomListItemEntity
import com.reel.core.designsystem.component.PosterImage
import com.reel.core.designsystem.theme.ReelColors
import com.reel.core.model.CustomList
import com.reel.core.model.DiaryEntry
import com.reel.core.model.FollowedShow
import com.reel.core.model.MediaItem
import com.reel.core.model.MediaKind
import com.reel.core.model.WatchHistory
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import javax.inject.Inject

data class MeCollectionUiState(
    val followed: List<FollowedShow> = emptyList(),
    val history: List<WatchHistory> = emptyList(),
    val diary: List<DiaryEntry> = emptyList(),
    val customLists: List<CustomList> = emptyList(),
    val hotCandidates: List<MediaItem> = emptyList()
)

private data class FootprintItem(
    val mediaId: String,
    val title: String,
    val posterUrl: String?,
    val badge: String?,
    val subtitle: String,
    val sortTime: Long,
    val diary: DiaryEntry?,
    val history: WatchHistory?
)

@HiltViewModel
class MeCollectionViewModel @Inject constructor(
    private val repository: MediaRepository
) : ViewModel() {
    private val hotCandidatesFlow = MutableStateFlow<List<MediaItem>>(emptyList())

    init {
        viewModelScope.launch {
            hotCandidatesFlow.value = runCatching { repository.loadQuickPickCandidates(60) }
                .getOrDefault(emptyList())
        }
    }

    val state: StateFlow<MeCollectionUiState> = combine(
        repository.observeFollowedShows(),
        repository.observeContinueWatching(limit = 500),
        repository.observeDiary(),
        repository.observeCustomLists(),
        hotCandidatesFlow
    ) { followed, history, diary, lists, hot ->
        MeCollectionUiState(
            followed = followed,
            history = history,
            diary = diary,
            customLists = lists,
            hotCandidates = hot
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), MeCollectionUiState())

    fun renameCustomList(listId: Long, newName: String) {
        viewModelScope.launch { repository.renameCustomList(listId, newName) }
    }

    fun addFilmsToList(listId: Long, items: List<MediaItem>) {
        viewModelScope.launch { repository.addMediasToCustomList(listId, items) }
    }

    fun observeListItems(listId: Long): Flow<List<CustomListItemEntity>> =
        repository.observeCustomListItems(listId)

    fun removeFromList(listId: Long, mediaId: String) {
        viewModelScope.launch { repository.removeMediaFromCustomList(listId, mediaId) }
    }

    fun restoreToList(listId: Long, item: CustomListItemEntity) {
        viewModelScope.launch {
            repository.addMediaToCustomList(
                listId,
                MediaItem(id = item.mediaId, title = item.title, posterUrl = item.posterUrl)
            )
        }
    }

    fun clearCustomList(listId: Long, items: List<CustomListItemEntity>) {
        viewModelScope.launch {
            items.forEach { repository.removeMediaFromCustomList(listId, it.mediaId) }
        }
    }

    fun unfollow(mediaId: String) {
        viewModelScope.launch { repository.unfollowShow(mediaId) }
    }

    fun restoreFollow(show: FollowedShow) {
        viewModelScope.launch {
            repository.toggleWatchlist(
                MediaItem(
                    id = show.mediaId,
                    title = show.title,
                    year = show.year,
                    kind = runCatching { MediaKind.valueOf(show.kind) }.getOrDefault(MediaKind.SERIES),
                    posterUrl = show.posterUrl,
                    remarks = show.latestRemarks
                )
            )
        }
    }

    fun clearAllFollowed() {
        viewModelScope.launch { repository.clearFollowedShows() }
    }

    fun removeHistory(mediaId: String) {
        viewModelScope.launch { repository.removeContinueWatching(mediaId) }
    }

    fun restoreHistory(h: WatchHistory) {
        viewModelScope.launch { repository.saveWatchProgress(h) }
    }

    fun clearAllHistory() {
        viewModelScope.launch { repository.clearWatchHistory() }
    }

    fun removeDiary(mediaId: String) {
        viewModelScope.launch { repository.removeDiaryEntry(mediaId) }
    }

    fun restoreDiary(entry: DiaryEntry) {
        viewModelScope.launch {
            repository.recordDiary(
                MediaItem(
                    id = entry.mediaId,
                    title = entry.title,
                    year = entry.year,
                    posterUrl = entry.posterUrl
                ),
                note = entry.note
            )
        }
    }

    fun clearAllDiary() {
        viewModelScope.launch { repository.clearDiary() }
    }
}

@Composable
fun MeCollectionScreen(
    mode: String, // "followed" | "history" | "diary" | "list:<id>"
    onBack: () -> Unit,
    onOpenFilm: (String) -> Unit,
    viewModel: MeCollectionViewModel = hiltViewModel()
) {
    val state by viewModel.state.collectAsState()
    val snackbarHostState = remember { SnackbarHostState() }
    val uiScope = rememberCoroutineScope()
    val listId = remember(mode) {
        if (mode.startsWith("list:")) {
            mode.removePrefix("list:").substringBefore(":").toLongOrNull()
        } else null
    }
    val autoOpenPicker = remember(mode) { mode.endsWith(":pick") }
    var showAddFilmsSheet by remember { mutableStateOf(autoOpenPicker) }
    var showRenameDialog by remember { mutableStateOf(false) }
    val isList = listId != null
    val listItems by remember(listId) {
        if (listId != null) viewModel.observeListItems(listId) else flowOf(emptyList())
    }.collectAsState(initial = emptyList())
    val activeCustomList = remember(state.customLists, listId) {
        state.customLists.firstOrNull { it.id == listId }
    }
    val isFollowed = mode == "followed"
    val isDiary = mode == "diary"
    val title = when {
        isList -> activeCustomList?.name ?: "私人片单"
        isFollowed -> "我追的剧"
        isDiary -> "观影足迹明细"
        else -> "观看历史"
    }
    val footprintItems = remember(state.diary, state.history) {
        val diaryById = state.diary.associateBy { it.mediaId }
        val historyById = state.history.associateBy { it.mediaId }
        (diaryById.keys + historyById.keys).mapNotNull { id ->
            val d = diaryById[id]
            val h = historyById[id]
            val title = d?.title ?: h?.title ?: return@mapNotNull null
            FootprintItem(
                mediaId = id,
                title = title,
                posterUrl = d?.posterUrl ?: h?.posterUrl ?: h?.backdropUrl,
                badge = d?.watchedDate ?: h?.formattedEpisodeLabel()?.takeIf(String::isNotBlank),
                subtitle = if (d != null) {
                    listOfNotNull(d.year?.toString(), d.watchedDate).joinToString(" · ")
                } else {
                    h?.remainingText()?.ifBlank { "已观看" }.orEmpty()
                },
                sortTime = maxOf(d?.createdAt ?: 0L, h?.updatedAt ?: 0L),
                diary = d,
                history = h
            )
        }.sortedByDescending { it.sortTime }
    }
    val count = when {
        isList -> listItems.size
        isFollowed -> state.followed.size
        isDiary -> footprintItems.size
        else -> state.history.size
    }
    val progressByMediaId = remember(state.history) { state.history.associateBy { it.mediaId } }
    var confirmClear by remember { mutableStateOf(false) }

    Scaffold(
        containerColor = ReelColors.Ink,
        snackbarHost = {
            SnackbarHost(
                hostState = snackbarHostState,
                modifier = Modifier.navigationBarsPadding()
            )
        }
    ) { _ ->
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(ReelColors.Ink)
            .statusBarsPadding()
            .navigationBarsPadding()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回", tint = ReelColors.Paper)
            }
            Text(
                text = title,
                fontFamily = FontFamily.Serif,
                fontWeight = FontWeight.Bold,
                fontSize = 19.sp,
                color = ReelColors.Paper,
                modifier = Modifier.weight(1f)
            )
            if (isList && listId != null) {
                IconButton(onClick = { showRenameDialog = true }) {
                    Icon(Icons.Default.Edit, contentDescription = "重命名片单", tint = ReelColors.Dim, modifier = Modifier.size(19.dp))
                }
                IconButton(onClick = { showAddFilmsSheet = true }) {
                    Icon(Icons.Default.Add, contentDescription = "添加影片", tint = ReelColors.Lamp, modifier = Modifier.size(22.dp))
                }
            }
            if (count > 0) {
                Text(
                    text = "$count 部",
                    fontSize = 12.sp,
                    color = ReelColors.Dim,
                    modifier = Modifier.padding(end = 8.dp)
                )
                TextButton(onClick = { confirmClear = true }) {
                    Text("清空", color = ReelColors.Dim, fontSize = 13.sp)
                }
            }
        }

        if (count == 0) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 28.dp),
                contentAlignment = Alignment.Center
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    Text(
                        text = when {
                            isList -> "该片单还没有影片，点击下方按钮立即挑片加入。"
                            isFollowed -> "还没有追剧或收藏，在影片详情页点击「追剧 / 想看」即可加入。"
                            isDiary -> "还没有观影足迹记录，观看影片或标记看过后会记录于此。"
                            else -> "还没有观看历史，快去刷剧吧！"
                        },
                        fontSize = 14.sp,
                        color = ReelColors.Dim,
                        lineHeight = 22.sp
                    )
                    if (isList && listId != null) {
                        Button(
                            onClick = { showAddFilmsSheet = true },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = ReelColors.Lamp,
                                contentColor = ReelColors.LampInk
                            ),
                            shape = androidx.compose.foundation.shape.RoundedCornerShape(16.dp)
                        ) {
                            Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("添加影片", fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        } else {
            LazyVerticalGrid(
                columns = GridCells.Adaptive(minSize = 104.dp),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 40.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
                modifier = Modifier.fillMaxSize()
            ) {
                if (isList && listId != null) {
                    items(listItems, key = { "col:list:${it.listId}:${it.mediaId}" }) { item ->
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onOpenFilm(item.mediaId) }
                        ) {
                            Box {
                                PosterImage(
                                    url = item.posterUrl,
                                    contentDescription = item.title,
                                    modifier = Modifier.fillMaxWidth()
                                )
                                Box(
                                    modifier = Modifier
                                        .align(Alignment.TopEnd)
                                        .padding(4.dp)
                                        .size(20.dp)
                                        .background(Color(0xB316130F), CircleShape)
                                        .clickable {
                                            viewModel.removeFromList(listId, item.mediaId)
                                            uiScope.launch {
                                                val res = snackbarHostState.showSnackbar(
                                                    message = "已从「$title」移出「${item.title}」",
                                                    actionLabel = "撤销",
                                                    duration = SnackbarDuration.Short
                                                )
                                                if (res == SnackbarResult.ActionPerformed) {
                                                    viewModel.restoreToList(listId, item)
                                                }
                                            }
                                        },
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(Icons.Default.Close, contentDescription = "移出片单", tint = ReelColors.Paper, modifier = Modifier.size(12.dp))
                                }
                            }
                            Spacer(Modifier.height(6.dp))
                            Text(
                                text = item.title,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Medium,
                                color = ReelColors.Paper,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                } else if (isDiary) {
                    items(footprintItems, key = { "col:diary:${it.mediaId}" }) { item ->
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onOpenFilm(item.mediaId) }
                        ) {
                            Box {
                                PosterImage(
                                    url = item.posterUrl,
                                    contentDescription = item.title,
                                    badge = item.badge,
                                    modifier = Modifier.fillMaxWidth()
                                )
                                Box(
                                    modifier = Modifier
                                        .align(Alignment.TopEnd)
                                        .padding(4.dp)
                                        .size(20.dp)
                                        .background(Color(0xB316130F), CircleShape)
                                        .clickable {
                                            item.diary?.let { viewModel.removeDiary(it.mediaId) }
                                            item.history?.let { viewModel.removeHistory(it.mediaId) }
                                            uiScope.launch {
                                                val res = snackbarHostState.showSnackbar(
                                                    message = "已删除「${item.title}」的观影足迹",
                                                    actionLabel = "撤销",
                                                    duration = SnackbarDuration.Short
                                                )
                                                if (res == SnackbarResult.ActionPerformed) {
                                                    item.diary?.let { viewModel.restoreDiary(it) }
                                                    item.history?.let { viewModel.restoreHistory(it) }
                                                }
                                            }
                                        },
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(Icons.Default.Close, contentDescription = "删除记录", tint = ReelColors.Paper, modifier = Modifier.size(12.dp))
                                }
                            }
                            Spacer(Modifier.height(6.dp))
                            Text(
                                text = item.title,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Medium,
                                color = ReelColors.Paper,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = item.subtitle,
                                fontSize = 11.sp,
                                color = ReelColors.Dim,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                } else if (isFollowed) {
                    items(state.followed, key = { "col:followed:${it.mediaId}" }) { show ->
                        val prog = progressByMediaId[show.mediaId]
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onOpenFilm(show.mediaId) }
                        ) {
                            Box {
                                PosterImage(
                                    url = show.posterUrl,
                                    contentDescription = show.title,
                                    badge = if (show.hasUpdate) "有更新" else show.latestRemarks.takeIf(String::isNotBlank),
                                    modifier = Modifier.fillMaxWidth()
                                )
                                Box(
                                    modifier = Modifier
                                        .align(Alignment.TopEnd)
                                        .padding(4.dp)
                                        .size(20.dp)
                                        .background(Color(0xB316130F), CircleShape)
                                        .clickable {
                                            viewModel.unfollow(show.mediaId)
                                            uiScope.launch {
                                                val res = snackbarHostState.showSnackbar(
                                                    message = "已取消追剧「${show.title}」",
                                                    actionLabel = "撤销",
                                                    duration = SnackbarDuration.Short
                                                )
                                                if (res == SnackbarResult.ActionPerformed) {
                                                    viewModel.restoreFollow(show)
                                                }
                                            }
                                        },
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(Icons.Default.Close, contentDescription = "取消追剧", tint = ReelColors.Paper, modifier = Modifier.size(12.dp))
                                }
                            }
                            Spacer(Modifier.height(6.dp))
                            Text(
                                text = show.title,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Medium,
                                color = ReelColors.Paper,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            val sub = when {
                                prog != null && prog.formattedEpisodeLabel().isNotBlank() -> "看到 ${prog.formattedEpisodeLabel()}"
                                prog != null && prog.positionMs > 0L -> prog.remainingText().ifBlank { "可续播" }
                                else -> show.latestRemarks.ifBlank { show.lastKnownRemarks }.ifBlank { show.year?.toString().orEmpty() }
                            }
                            if (sub.isNotBlank()) {
                                Text(
                                    text = sub,
                                    fontSize = 11.sp,
                                    color = if (show.hasUpdate || prog != null) ReelColors.Lamp else ReelColors.Dim,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                } else {
                    items(state.history, key = { "col:history:${it.mediaId}" }) { h ->
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onOpenFilm(h.mediaId) }
                        ) {
                            Box {
                                PosterImage(
                                    url = h.posterUrl ?: h.backdropUrl,
                                    contentDescription = h.title,
                                    badge = h.formattedEpisodeLabel().takeIf(String::isNotBlank),
                                    modifier = Modifier.fillMaxWidth()
                                )
                                Box(
                                    modifier = Modifier
                                        .align(Alignment.TopEnd)
                                        .padding(4.dp)
                                        .size(20.dp)
                                        .background(Color(0xB316130F), CircleShape)
                                        .clickable {
                                            viewModel.removeHistory(h.mediaId)
                                            uiScope.launch {
                                                val res = snackbarHostState.showSnackbar(
                                                    message = "已移除「${h.title}」的观看历史",
                                                    actionLabel = "撤销",
                                                    duration = SnackbarDuration.Short
                                                )
                                                if (res == SnackbarResult.ActionPerformed) {
                                                    viewModel.restoreHistory(h)
                                                }
                                            }
                                        },
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(Icons.Default.Close, contentDescription = "移除观看历史", tint = ReelColors.Paper, modifier = Modifier.size(12.dp))
                                }
                            }
                            Spacer(Modifier.height(6.dp))
                            Text(
                                text = h.title,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Medium,
                                color = ReelColors.Paper,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = h.remainingText().ifBlank { "已观看" },
                                fontSize = 11.sp,
                                color = ReelColors.Dim,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
        }
    }

    if (showRenameDialog && isList && listId != null) {
        RenameCustomListDialog(
            currentName = title,
            onConfirm = { newName ->
                viewModel.renameCustomList(listId, newName)
                showRenameDialog = false
            },
            onDismiss = { showRenameDialog = false }
        )
    }

    if (showAddFilmsSheet && isList && listId != null) {
        val existingIds = remember(listItems) { listItems.map { it.mediaId }.toSet() }
        val historyAsMedia = remember(state.history) {
            state.history.map {
                MediaItem(
                    id = it.mediaId,
                    title = it.title,
                    posterUrl = it.posterUrl ?: it.backdropUrl,
                    remarks = it.formattedEpisodeLabel()
                )
            }
        }
        val followedAsMedia = remember(state.followed) {
            state.followed.map {
                MediaItem(
                    id = it.mediaId,
                    title = it.title,
                    year = it.year,
                    posterUrl = it.posterUrl,
                    remarks = it.latestRemarks
                )
            }
        }
        AddFilmsToListSheet(
            listName = title,
            existingMediaIds = existingIds,
            hotFilms = state.hotCandidates,
            historyFilms = historyAsMedia,
            followedFilms = followedAsMedia,
            onAddSelected = { chosen ->
                viewModel.addFilmsToList(listId, chosen)
                showAddFilmsSheet = false
                uiScope.launch {
                    snackbarHostState.showSnackbar("已向「$title」加入 ${chosen.size} 部影片")
                }
            },
            onDismiss = { showAddFilmsSheet = false }
        )
    }

    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            containerColor = ReelColors.Ink2,
            title = { Text("清空「$title」？", fontFamily = FontFamily.Serif, color = ReelColors.Paper) },
            text = {
                Text(
                    when {
                        isList -> "将移出该片单中的全部 $count 部影片，此操作不可撤销。"
                        isFollowed -> "将移除全部 $count 部追剧与想看记录，此操作不可撤销。"
                        isDiary -> "将移除全部 $count 条观影足迹与观看记录，此操作不可撤销。"
                        else -> "将移除全部 $count 条观看历史记录，此操作不可撤销。"
                    },
                    color = ReelColors.BodyText,
                    fontSize = 14.sp
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    when {
                        isList && listId != null -> viewModel.clearCustomList(listId, listItems)
                        isFollowed -> viewModel.clearAllFollowed()
                        isDiary -> {
                            viewModel.clearAllDiary()
                            viewModel.clearAllHistory()
                        }
                        else -> viewModel.clearAllHistory()
                    }
                    confirmClear = false
                }) { Text("确认清空", color = ReelColors.Lamp, fontWeight = FontWeight.Bold) }
            },
            dismissButton = {
                TextButton(onClick = { confirmClear = false }) { Text("取消", color = ReelColors.Dim) }
            }
        )
    }
    }
}
