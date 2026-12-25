package com.reel.phone.ui.live

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.media3.ui.PlayerView
import com.reel.core.data.MediaRepository
import com.reel.core.designsystem.component.SourceChip
import com.reel.core.designsystem.theme.ReelColors
import com.reel.core.live.LiveStreamFailover
import com.reel.core.model.ChannelEpg
import com.reel.core.model.LiveChannel
import com.reel.core.player.HeaderExtractor
import com.reel.core.player.ReelPlayerController
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import javax.inject.Inject

data class LiveUiState(
    val loading: Boolean = true,
    val channels: List<LiveChannel> = emptyList(),
    val groups: List<String> = emptyList(),
    val activeGroup: String = "",
    val activeChannel: LiveChannel? = null,
    val epgMap: Map<String, ChannelEpg> = emptyMap(),
    val streamStatus: String? = null
)

@HiltViewModel
class LiveViewModel @Inject constructor(
    private val repository: MediaRepository,
    val okHttpClient: OkHttpClient
) : ViewModel() {
    private val _state = MutableStateFlow(LiveUiState())
    val state: StateFlow<LiveUiState> = _state.asStateFlow()

    init {
        load()
    }

    fun load() {
        viewModelScope.launch {
            _state.update { it.copy(loading = true) }
            val (channels, epg) = runCatching { repository.loadLiveChannels() }.getOrDefault(emptyList<LiveChannel>() to emptyMap())
            val groups = channels.map { it.group }.distinct()
            val firstGroup = groups.firstOrNull().orEmpty()
            val firstChannel = channels.firstOrNull { it.group == firstGroup } ?: channels.firstOrNull()
            _state.update {
                it.copy(
                    loading = false,
                    channels = channels,
                    groups = groups,
                    activeGroup = firstGroup,
                    activeChannel = firstChannel,
                    epgMap = epg
                )
            }
        }
    }

    fun selectGroup(group: String) {
        _state.update { it.copy(activeGroup = group) }
    }

    fun selectChannel(channel: LiveChannel) {
        _state.update { it.copy(activeChannel = channel, streamStatus = null) }
    }

    fun setStatus(msg: String?) {
        _state.update { it.copy(streamStatus = msg) }
    }
}

@Composable
fun LiveScreen(
    onOpenSources: () -> Unit,
    onOpenFullscreen: (channelName: String, url: String) -> Unit,
    viewModel: LiveViewModel = hiltViewModel()
) {
    val state by viewModel.state.collectAsState()
    val context = androidx.compose.ui.platform.LocalContext.current
    val controller = remember { ReelPlayerController(context, viewModel.okHttpClient) }
    var failover by remember(state.activeChannel?.id) {
        mutableStateOf(state.activeChannel?.let { LiveStreamFailover(it) })
    }
    var activeStreamUrl by remember(state.activeChannel?.id) {
        mutableStateOf(failover?.currentStream().orEmpty())
    }
    var playerInstance by remember { mutableStateOf(controller.exoPlayer) }

    DisposableEffect(Unit) {
        onDispose { controller.release() }
    }

    LaunchedEffect(activeStreamUrl) {
        if (activeStreamUrl.isNotBlank()) {
            viewModel.setStatus(null)
            playerInstance = controller.play(
                request = HeaderExtractor.extract(activeStreamUrl),
                onError = {
                    val backup = failover?.nextBackup()
                    if (backup != null) {
                        viewModel.setStatus("当前流失效，自动切换备用流 ${failover?.currentStreamNumber()}/${failover?.totalStreams()}…")
                        activeStreamUrl = backup
                    } else {
                        viewModel.setStatus("该频道所有直播流均无法播放，请换台或检查直播源")
                    }
                }
            )
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(ReelColors.Ink)
            .statusBarsPadding()
    ) {
        if (state.loading) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = ReelColors.Lamp)
            }
            return
        }

        if (state.channels.isEmpty()) {
            Box(Modifier.fillMaxSize().padding(32.dp), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("当前配置没有包含直播源", color = ReelColors.Dim)
                    Spacer(Modifier.height(12.dp))
                    Button(
                        onClick = onOpenSources,
                        colors = ButtonDefaults.buttonColors(containerColor = ReelColors.Lamp, contentColor = ReelColors.LampInk)
                    ) { Text("去源管理导入", fontWeight = FontWeight.Bold) }
                }
            }
            return
        }

        val ch = state.activeChannel
        val epg = ch?.let { state.epgMap[it.name] }

        // 16:9 Live Player Window
        Box(Modifier.fillMaxWidth().aspectRatio(16f / 9f).background(Color.Black)) {
            AndroidView(
                factory = { ctx -> PlayerView(ctx).apply { useController = false; player = playerInstance } },
                update = { it.player = playerInstance },
                modifier = Modifier.fillMaxSize()
            )
            if (state.streamStatus != null) {
                Text(
                    state.streamStatus!!,
                    fontSize = 12.sp,
                    color = ReelColors.Paper,
                    modifier = Modifier
                        .align(Alignment.Center)
                        .background(ReelColors.Ink.copy(alpha = 0.85f), RoundedCornerShape(4.dp))
                        .padding(horizontal = 12.dp, vertical = 8.dp)
                )
            }
            if (ch != null && activeStreamUrl.isNotBlank()) {
                IconButton(
                    onClick = { onOpenFullscreen(ch.name, activeStreamUrl) },
                    modifier = Modifier.align(Alignment.BottomEnd).padding(8.dp)
                ) {
                    Icon(Icons.Default.Fullscreen, contentDescription = "全屏", tint = ReelColors.Paper)
                }
            }
        }

        // Now / Next EPG bar
        if (ch != null) {
            Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 14.dp)) {
                Text("正在播 · ${ch.name}", fontSize = 12.sp, color = ReelColors.Lamp)
                Spacer(Modifier.height(4.dp))
                Text(
                    epg?.current?.title ?: "直播信号播放中",
                    fontFamily = FontFamily.Serif,
                    fontWeight = FontWeight.Bold,
                    fontSize = 19.sp,
                    color = ReelColors.Paper
                )
                epg?.next?.let { next ->
                    Spacer(Modifier.height(6.dp))
                    Text("下一个  ${next.title}", fontSize = 12.5.sp, color = ReelColors.Dim)
                }
            }
            HorizontalDivider(color = ReelColors.Line)
        }

        // Group tabs
        LazyRow(
            contentPadding = PaddingValues(horizontal = 20.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            items(state.groups) { g ->
                SourceChip(label = g, selected = g == state.activeGroup, onClick = { viewModel.selectGroup(g) })
            }
        }

        // Channel list
        val groupChannels = state.channels.filter { it.group == state.activeGroup }
        LazyColumn(contentPadding = PaddingValues(bottom = 104.dp)) {
            items(groupChannels, key = { it.id }) { item ->
                val selected = item.id == ch?.id
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(if (selected) ReelColors.Lamp.copy(alpha = 0.08f) else Color.Transparent)
                        .clickable { viewModel.selectChannel(item) }
                        .padding(horizontal = 20.dp, vertical = 13.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    Text("%02d".format(item.number), fontSize = 13.sp, color = ReelColors.Faint, modifier = Modifier.width(28.dp))
                    Column(Modifier.weight(1f)) {
                        Text(item.name, fontSize = 15.sp, fontWeight = FontWeight.Medium, color = if (selected) ReelColors.Lamp else ReelColors.Paper)
                        state.epgMap[item.name]?.current?.title?.let { prog ->
                            Text(prog, fontSize = 12.sp, color = ReelColors.Dim)
                        }
                    }
                    Text("${item.streams.size} 源", fontSize = 11.5.sp, color = ReelColors.Faint)
                }
                HorizontalDivider(color = ReelColors.Line, modifier = Modifier.padding(horizontal = 20.dp))
            }
        }
    }
}
