package com.reel.phone.ui.me

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.DownloadDone
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.reel.core.data.MediaRepository
import com.reel.core.data.offline.DownloadStatus
import com.reel.core.data.offline.OfflineCacheManager
import com.reel.core.data.offline.OfflineDownloadItem
import com.reel.core.designsystem.component.PosterImage
import com.reel.core.designsystem.theme.ReelColors
import com.reel.core.model.CustomList
import com.reel.core.model.DiaryEntry
import com.reel.core.model.FollowedShow
import com.reel.core.model.MediaItem
import com.reel.core.model.MediaKind
import com.reel.core.model.WatchHistory
import com.reel.core.model.YearStats
import com.reel.phone.player.PlayerActivity
import com.reel.phone.share.ShareAppBottomSheet
import com.reel.phone.ui.motion.lamplitPressable
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import javax.inject.Inject

data class MeUiState(
    val followed: List<FollowedShow> = emptyList(),
    val history: List<WatchHistory> = emptyList(),
    val downloads: List<OfflineDownloadItem> = emptyList(),
    val diary: List<DiaryEntry> = emptyList(),
    val customLists: List<CustomList> = emptyList(),
    val yearStats: YearStats = YearStats()
)

@HiltViewModel
class MeViewModel @Inject constructor(
    private val repository: MediaRepository,
    private val offlineCacheManager: OfflineCacheManager
) : ViewModel() {
    val state: StateFlow<MeUiState> = combine(
        combine(
            repository.observeFollowedShows(),
            repository.observeContinueWatching(limit = 500),
            offlineCacheManager.downloads
        ) { f, h, d -> Triple(f, h, d) },
        combine(
            repository.observeDiary(),
            repository.observeCustomLists(),
            repository.observeYearStats()
        ) { di, cl, st -> Triple(di, cl, st) }
    ) { (followed, history, downloads), (diary, customLists, stats) ->
        MeUiState(
            followed = followed,
            history = history,
            downloads = downloads,
            diary = diary,
            customLists = customLists,
            yearStats = stats
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), MeUiState())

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

    fun deleteDownload(id: String) {
        offlineCacheManager.deleteDownload(id)
    }

    fun clearAllDownloads() {
        state.value.downloads.forEach { offlineCacheManager.deleteDownload(it.id) }
    }

    fun createCustomList(name: String, onCreated: ((Long) -> Unit)? = null) {
        viewModelScope.launch {
            val id = repository.createCustomList(name)
            if (id > 0L) onCreated?.invoke(id)
        }
    }

    fun renameCustomList(id: Long, newName: String) {
        viewModelScope.launch { repository.renameCustomList(id, newName) }
    }

    fun deleteCustomList(id: Long) {
        viewModelScope.launch { repository.deleteCustomList(id) }
    }
}

@Composable
fun MeScreen(
    onOpenSettings: () -> Unit,
    onOpenCollection: (mode: String) -> Unit,
    onOpenFilm: (String) -> Unit,
    viewModel: MeViewModel = hiltViewModel()
) {
    val state by viewModel.state.collectAsState()
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val snackbarHostState = remember { SnackbarHostState() }
    val uiScope = rememberCoroutineScope()
    val progressByMediaId = remember(state.history) { state.history.associateBy { it.mediaId } }
    val updateCount = remember(state.followed) { state.followed.count { it.hasUpdate } }
    var confirmClearFollowed by remember { mutableStateOf(false) }
    var confirmClearHistory by remember { mutableStateOf(false) }
    var showCreateListDialog by remember { mutableStateOf(false) }
    var pendingDeleteList by remember { mutableStateOf<CustomList?>(null) }
    var pendingRenameList by remember { mutableStateOf<CustomList?>(null) }
    var showShareSheet by remember { mutableStateOf(false) }

    Scaffold(
        containerColor = ReelColors.Ink,
        snackbarHost = {
            // Float Snackbar cleanly ABOVE ReelNavHost's bottom NavigationBar
            SnackbarHost(
                hostState = snackbarHostState,
                modifier = Modifier.padding(bottom = 86.dp)
            )
        }
    ) { _ ->
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(ReelColors.Ink),
        contentAlignment = Alignment.TopCenter
    ) {
    Column(
        modifier = Modifier
            .widthIn(max = 1040.dp)
            .fillMaxSize()
            .statusBarsPadding()
    ) {
        // Top header aligned identically with Home, Library, and ShortDrama
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 12.dp)
                .heightIn(min = 48.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "我的",
                fontFamily = FontFamily.Serif,
                fontWeight = FontWeight.Black,
                fontSize = 24.sp,
                letterSpacing = 2.sp,
                color = ReelColors.Paper,
                modifier = Modifier.weight(1f)
            )
            IconButton(onClick = { showShareSheet = true }) {
                Icon(Icons.Default.Share, contentDescription = "分享掌灯 App", tint = ReelColors.Paper)
            }
            IconButton(onClick = onOpenSettings) {
                Icon(Icons.Default.Settings, contentDescription = "设置", tint = ReelColors.Paper)
            }
        }

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(top = 8.dp, bottom = 104.dp)
        ) {
            // Section 1: 观影足迹 (Top Personal Cinema Hero Card)
            item(key = "me_footprint_hero") {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp)
                        .clickable { onOpenCollection("diary") },
                    verticalAlignment = Alignment.Bottom,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("观影足迹", fontFamily = FontFamily.Serif, fontWeight = FontWeight.Bold, fontSize = 19.sp, color = ReelColors.Paper)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("${java.time.LocalDate.now().year} 年度 · 明细", fontSize = 12.sp, color = ReelColors.Lamp)
                        Icon(Icons.Default.ChevronRight, contentDescription = "查看明细", tint = ReelColors.Lamp, modifier = Modifier.size(15.dp))
                    }
                }
                Spacer(Modifier.height(10.dp))
                Surface(
                    onClick = { onOpenCollection("diary") },
                    color = ReelColors.Ink2,
                    shape = RoundedCornerShape(16.dp),
                    border = BorderStroke(1.dp, ReelColors.Line),
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp)
                ) {
                    val diaryIds = state.diary.map { it.mediaId }.toSet()
                    val footprintCount = (diaryIds + state.history.map { it.mediaId }).size
                    val historyExtraMinutes = state.history
                        .filter { it.mediaId !in diaryIds }
                        .sumOf { (it.positionMs / 60_000L).toInt() }
                    val totalMinutes = state.yearStats.totalHours * 60 + historyExtraMinutes
                    val totalHoursText = when {
                        totalMinutes <= 0 -> "0"
                        totalMinutes < 600 -> String.format(java.util.Locale.US, "%.1f", totalMinutes / 60.0).removeSuffix(".0")
                        else -> "${totalMinutes / 60}"
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 18.dp),
                        horizontalArrangement = Arrangement.SpaceEvenly,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.weight(1f)) {
                            Text("$footprintCount", fontFamily = FontFamily.Serif, fontWeight = FontWeight.Black, fontSize = 23.sp, color = ReelColors.Lamp)
                            Spacer(Modifier.height(2.dp))
                            Text("看过影片", fontSize = 11.5.sp, color = ReelColors.Dim)
                        }
                        VerticalDivider(modifier = Modifier.height(28.dp), color = ReelColors.Line)
                        Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.weight(1f)) {
                            Text(totalHoursText, fontFamily = FontFamily.Serif, fontWeight = FontWeight.Black, fontSize = 23.sp, color = ReelColors.Lamp)
                            Spacer(Modifier.height(2.dp))
                            Text("累计小时", fontSize = 11.5.sp, color = ReelColors.Dim)
                        }
                        VerticalDivider(modifier = Modifier.height(28.dp), color = ReelColors.Line)
                        Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.weight(1f)) {
                            Text("${state.followed.size}", fontFamily = FontFamily.Serif, fontWeight = FontWeight.Black, fontSize = 23.sp, color = ReelColors.Lamp)
                            Spacer(Modifier.height(2.dp))
                            Text("追剧收藏", fontSize = 11.5.sp, color = ReelColors.Dim)
                        }
                    }
                }
                Spacer(Modifier.height(24.dp))
            }

            // Section 2: 我追的剧
            item(key = "me_followed") {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp),
                    verticalAlignment = Alignment.Bottom,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.Bottom,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.clickable { onOpenCollection("followed") }
                    ) {
                        Text("我追的剧", fontFamily = FontFamily.Serif, fontWeight = FontWeight.Bold, fontSize = 19.sp, color = ReelColors.Paper)
                        if (updateCount > 0) {
                            Text("$updateCount 部有更新", fontSize = 12.sp, color = ReelColors.Lamp)
                        } else if (state.followed.isNotEmpty()) {
                            Text("${state.followed.size} 部", fontSize = 12.sp, color = ReelColors.Dim)
                        }
                    }
                    if (state.followed.isNotEmpty()) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Text(
                                text = "清空",
                                fontSize = 12.sp,
                                color = ReelColors.Dim,
                                modifier = Modifier
                                    .clickable { confirmClearFollowed = true }
                                    .padding(vertical = 2.dp, horizontal = 4.dp)
                            )
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier
                                    .clickable { onOpenCollection("followed") }
                                    .padding(vertical = 2.dp)
                            ) {
                                Text("全部", fontSize = 12.sp, color = ReelColors.Lamp)
                                Icon(Icons.Default.ChevronRight, contentDescription = "查看全部", tint = ReelColors.Lamp, modifier = Modifier.size(15.dp))
                            }
                        }
                    }
                }
                Spacer(Modifier.height(12.dp))
                if (state.followed.isEmpty()) {
                    Text(
                        "还没有追剧或收藏。在影片详情页点击「追剧 / 想看」，更新后将优先提醒。",
                        fontSize = 13.sp,
                        color = ReelColors.Dim,
                        lineHeight = 20.sp,
                        modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp)
                    )
                } else {
                    LazyRow(
                        contentPadding = PaddingValues(horizontal = 20.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        items(state.followed, key = { it.mediaId }) { show ->
                            val prog = progressByMediaId[show.mediaId]
                            Column(
                                modifier = Modifier
                                    .animateItem()
                                    .width(108.dp)
                                    .lamplitPressable(scaleDown = 0.955f) { onOpenFilm(show.mediaId) }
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
                                            .size(24.dp)
                                            .background(Color(0xB316130F), CircleShape)
                                            .clickable {
                                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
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
                                        Icon(Icons.Default.Close, contentDescription = "取消追剧", tint = ReelColors.Paper, modifier = Modifier.size(13.dp))
                                    }
                                }
                                Spacer(Modifier.height(6.dp))
                                Text(show.title, fontSize = 13.sp, fontWeight = FontWeight.Medium, color = ReelColors.Paper, maxLines = 1, overflow = TextOverflow.Ellipsis)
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
                    }
                }
                Spacer(Modifier.height(28.dp))
            }

            // Section 3: 私人片单 (N12: Custom Lists — tappable detail + confirm delete)
            item(key = "me_custom_lists") {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp),
                    verticalAlignment = Alignment.Bottom,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("我的片单", fontFamily = FontFamily.Serif, fontWeight = FontWeight.Bold, fontSize = 19.sp, color = ReelColors.Paper)
                    Text(
                        text = "+ 新建片单",
                        fontSize = 12.sp,
                        color = ReelColors.Lamp,
                        modifier = Modifier
                            .clickable {
                                showCreateListDialog = true
                            }
                            .padding(vertical = 2.dp, horizontal = 4.dp)
                    )
                }
                Spacer(Modifier.height(10.dp))
                if (state.customLists.isEmpty()) {
                    Text(
                        "创建「给爸妈的剧单」「周末影单」，可自动同步至电视端。",
                        fontSize = 13.sp,
                        color = ReelColors.Dim,
                        modifier = Modifier.padding(horizontal = 20.dp)
                    )
                } else {
                    Surface(
                        color = ReelColors.Ink2,
                        shape = RoundedCornerShape(16.dp),
                        border = BorderStroke(1.dp, ReelColors.Line),
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp)
                    ) {
                        Column {
                            state.customLists.forEachIndexed { idx, cl ->
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable { onOpenCollection("list:${cl.id}") }
                                        .padding(horizontal = 14.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                                ) {
                                    CustomListCollageCover(posters = cl.previewPosters, size = 50.dp)
                                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                        Text(cl.name, fontSize = 14.5.sp, fontWeight = FontWeight.Medium, color = ReelColors.Paper, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        Text("${cl.itemCount} 部影片", fontSize = 11.5.sp, color = ReelColors.Dim)
                                    }
                                    IconButton(onClick = { pendingRenameList = cl }, modifier = Modifier.size(30.dp)) {
                                        Icon(Icons.Default.Edit, contentDescription = "重命名片单", tint = ReelColors.Dim, modifier = Modifier.size(16.dp))
                                    }
                                    IconButton(onClick = { pendingDeleteList = cl }, modifier = Modifier.size(30.dp)) {
                                        Icon(Icons.Default.Close, contentDescription = "删除片单", tint = ReelColors.Faint, modifier = Modifier.size(16.dp))
                                    }
                                }
                                if (idx < state.customLists.lastIndex) {
                                    HorizontalDivider(color = ReelColors.Line, modifier = Modifier.padding(horizontal = 16.dp))
                                }
                            }
                        }
                    }
                }
                Spacer(Modifier.height(24.dp))
            }

            // Section 4: 观看历史
            item(key = "me_history") {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp),
                    verticalAlignment = Alignment.Bottom,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.Bottom,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.clickable { onOpenCollection("history") }
                    ) {
                        Text("观看历史", fontFamily = FontFamily.Serif, fontWeight = FontWeight.Bold, fontSize = 19.sp, color = ReelColors.Paper)
                        if (state.history.isNotEmpty()) {
                            Text("${state.history.size} 部", fontSize = 12.sp, color = ReelColors.Dim)
                        }
                    }
                    if (state.history.isNotEmpty()) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Text(
                                text = "清空",
                                fontSize = 12.sp,
                                color = ReelColors.Dim,
                                modifier = Modifier
                                    .clickable { confirmClearHistory = true }
                                    .padding(vertical = 2.dp, horizontal = 4.dp)
                            )
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier
                                    .clickable { onOpenCollection("history") }
                                    .padding(vertical = 2.dp)
                            ) {
                                Text("全部", fontSize = 12.sp, color = ReelColors.Lamp)
                                Icon(Icons.Default.ChevronRight, contentDescription = "查看全部", tint = ReelColors.Lamp, modifier = Modifier.size(15.dp))
                            }
                        }
                    }
                }
                Spacer(Modifier.height(12.dp))
                if (state.history.isEmpty()) {
                    Text(
                        "还没有观看历史，快去刷剧吧！",
                        fontSize = 13.sp,
                        color = ReelColors.Dim,
                        modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp)
                    )
                } else {
                    LazyRow(
                        contentPadding = PaddingValues(horizontal = 20.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        items(state.history, key = { it.mediaId }) { h ->
                            Column(
                                modifier = Modifier
                                    .animateItem()
                                    .width(108.dp)
                                    .lamplitPressable(scaleDown = 0.955f) { onOpenFilm(h.mediaId) }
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
                                            .size(24.dp)
                                            .background(Color(0xB316130F), CircleShape)
                                            .clickable {
                                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                viewModel.removeHistory(h.mediaId)
                                                uiScope.launch {
                                                    val res = snackbarHostState.showSnackbar(
                                                        message = "已移出「${h.title}」",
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
                                        Icon(Icons.Default.Close, contentDescription = "移除观看历史", tint = ReelColors.Paper, modifier = Modifier.size(13.dp))
                                    }
                                }
                                Spacer(Modifier.height(6.dp))
                                Text(h.title, fontSize = 13.sp, fontWeight = FontWeight.Medium, color = ReelColors.Paper, maxLines = 1, overflow = TextOverflow.Ellipsis)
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

            // Section: 离线缓存 (shown only when user has cached episodes)
            if (state.downloads.isNotEmpty()) {
                item {
                    val totalBytes = state.downloads.sumOf { it.sizeBytes }
                    val totalLabel = if (totalBytes >= 1024L * 1024L * 1024L) {
                        String.format("%.2f GB", totalBytes / (1024.0 * 1024.0 * 1024.0))
                    } else {
                        String.format("%.1f MB", totalBytes / (1024.0 * 1024.0))
                    }
                    Spacer(Modifier.height(28.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(Icons.Default.DownloadDone, contentDescription = null, tint = ReelColors.Lamp, modifier = Modifier.size(18.dp))
                        Text("离线缓存", fontFamily = FontFamily.Serif, fontWeight = FontWeight.Bold, fontSize = 19.sp, color = ReelColors.Paper)
                        Text("${state.downloads.size} 集 · $totalLabel", fontSize = 12.sp, color = ReelColors.Dim, modifier = Modifier.weight(1f))
                        Text(
                            text = "清空",
                            fontSize = 12.sp,
                            color = ReelColors.Dim,
                            modifier = Modifier.clickable { viewModel.clearAllDownloads() }.padding(horizontal = 4.dp)
                        )
                    }
                    Spacer(Modifier.height(12.dp))
                    Column(
                        modifier = Modifier.padding(horizontal = 20.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        state.downloads.forEach { dl ->
                            Surface(
                                onClick = {
                                    if (dl.status == DownloadStatus.COMPLETED) {
                                        PlayerActivity.launch(
                                            context = context,
                                            mediaId = dl.mediaId,
                                            title = dl.title,
                                            playUrl = "file://${dl.localM3u8Path}",
                                            episodeName = dl.episodeName,
                                            isShortDrama = dl.isShortDrama
                                        )
                                    }
                                },
                                color = ReelColors.Ink2,
                                shape = RoundedCornerShape(8.dp),
                                border = BorderStroke(1.dp, ReelColors.Line),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(Modifier.weight(1f)) {
                                        Text("${dl.title} · ${dl.episodeName}", fontSize = 14.sp, fontWeight = FontWeight.Medium, color = ReelColors.Paper, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        val statusText = when (dl.status) {
                                            DownloadStatus.DOWNLOADING -> "缓存中 ${(dl.progress * 100).toInt()}%"
                                            DownloadStatus.COMPLETED -> "已完成 · ${String.format("%.1f MB", dl.sizeBytes / (1024.0 * 1024.0))} · 点击离线播放"
                                            DownloadStatus.FAILED -> "缓存失败"
                                        }
                                        Text(statusText, fontSize = 11.5.sp, color = if (dl.status == DownloadStatus.COMPLETED) ReelColors.Lamp else ReelColors.Dim)
                                    }
                                    IconButton(onClick = { viewModel.deleteDownload(dl.id) }, modifier = Modifier.size(32.dp)) {
                                        Icon(Icons.Default.Close, contentDescription = "删除缓存", tint = ReelColors.Faint, modifier = Modifier.size(16.dp))
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
    }
    }

    pendingDeleteList?.let { cl ->
        AlertDialog(
            onDismissRequest = { pendingDeleteList = null },
            containerColor = ReelColors.Ink2,
            title = { Text("删除片单「${cl.name}」？", fontFamily = FontFamily.Serif, color = ReelColors.Paper) },
            text = { Text("将同时删除片单内的 ${cl.itemCount} 条收录记录，不会影响原影片与追剧收藏。", color = ReelColors.BodyText, fontSize = 14.sp) },
            confirmButton = {
                TextButton(onClick = {
                    viewModel.deleteCustomList(cl.id)
                    pendingDeleteList = null
                }) { Text("确认删除", color = ReelColors.Lamp, fontWeight = FontWeight.Bold) }
            },
            dismissButton = {
                TextButton(onClick = { pendingDeleteList = null }) { Text("取消", color = ReelColors.Dim) }
            }
        )
    }

    pendingRenameList?.let { cl ->
        RenameCustomListDialog(
            currentName = cl.name,
            onConfirm = { newName ->
                viewModel.renameCustomList(cl.id, newName)
                pendingRenameList = null
            },
            onDismiss = { pendingRenameList = null }
        )
    }

    if (showCreateListDialog) {
        CreateCustomListSheet(
            onCreateOnly = { name ->
                viewModel.createCustomList(name)
                showCreateListDialog = false
            },
            onCreateAndPick = { name ->
                showCreateListDialog = false
                viewModel.createCustomList(name) { newId ->
                    onOpenCollection("list:$newId:pick")
                }
            },
            onDismiss = { showCreateListDialog = false }
        )
    }

    if (showShareSheet) {
        ShareAppBottomSheet(
            onDismiss = { showShareSheet = false },
            onFeedback = { msg -> uiScope.launch { snackbarHostState.showSnackbar(msg) } }
        )
    }

    if (confirmClearFollowed) {
        AlertDialog(
            onDismissRequest = { confirmClearFollowed = false },
            containerColor = ReelColors.Ink2,
            title = { Text("清空「我追的剧」？", fontFamily = FontFamily.Serif, color = ReelColors.Paper) },
            text = { Text("将移除全部 ${state.followed.size} 部追剧与想看记录，此操作不可撤销。", color = ReelColors.BodyText, fontSize = 14.sp) },
            confirmButton = {
                TextButton(onClick = {
                    viewModel.clearAllFollowed()
                    confirmClearFollowed = false
                }) { Text("确认清空", color = ReelColors.Lamp, fontWeight = FontWeight.Bold) }
            },
            dismissButton = {
                TextButton(onClick = { confirmClearFollowed = false }) { Text("取消", color = ReelColors.Dim) }
            }
        )
    }

    if (confirmClearHistory) {
        AlertDialog(
            onDismissRequest = { confirmClearHistory = false },
            containerColor = ReelColors.Ink2,
            title = { Text("清空「观看历史」？", fontFamily = FontFamily.Serif, color = ReelColors.Paper) },
            text = { Text("将移除全部 ${state.history.size} 条观看历史记录，此操作不可撤销。", color = ReelColors.BodyText, fontSize = 14.sp) },
            confirmButton = {
                TextButton(onClick = {
                    viewModel.clearAllHistory()
                    confirmClearHistory = false
                }) { Text("确认清空", color = ReelColors.Lamp, fontWeight = FontWeight.Bold) }
            },
            dismissButton = {
                TextButton(onClick = { confirmClearHistory = false }) { Text("取消", color = ReelColors.Dim) }
            }
        )
    }
}
