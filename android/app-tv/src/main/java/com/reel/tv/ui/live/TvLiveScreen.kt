package com.reel.tv.ui.live

import android.view.KeyEvent
import androidx.annotation.OptIn
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.PlayerView
import com.reel.core.designsystem.theme.ReelColors
import com.reel.core.player.HeaderExtractor
import com.reel.core.player.MediaRequest
import com.reel.core.player.PlayerAudioOptions
import com.reel.core.player.ReelPlayerController
import com.reel.tv.ui.components.LanQrDialog
import com.reel.tv.ui.components.TvActionButton
import com.reel.tv.ui.components.TvFocusCard
import com.reel.tv.ui.components.TvOverscanPadding
import kotlinx.coroutines.delay

@OptIn(UnstableApi::class)
@Composable
fun TvLiveScreen(
    registerKeyHandler: (((KeyEvent) -> Boolean)?) -> Unit,
    onExitLive: () -> Unit,
    viewModel: TvLiveViewModel = hiltViewModel()
) {
    val context = LocalContext.current
    val state by viewModel.uiState.collectAsState()
    val controller = remember { ReelPlayerController(context, viewModel.okHttpClient) }
    var playerViewRef by remember { mutableStateOf<PlayerView?>(null) }
    var showDrawer by remember { mutableStateOf(false) }
    var showLanDialog by remember { mutableStateOf(false) }
    var selectedGroup by remember { mutableStateOf("全部频道") }
    var digitBuffer by remember { mutableStateOf("") }
    var bannerText by remember { mutableStateOf("") }
    var lastZapMs by remember { mutableStateOf(0L) }
    var resizeModeIdx by remember { mutableStateOf(0) }
    val resizeModes = listOf(
        androidx.media3.ui.AspectRatioFrameLayout.RESIZE_MODE_FIT to "适应",
        androidx.media3.ui.AspectRatioFrameLayout.RESIZE_MODE_FILL to "拉伸铺满",
        androidx.media3.ui.AspectRatioFrameLayout.RESIZE_MODE_ZOOM to "裁剪满屏",
        androidx.media3.ui.AspectRatioFrameLayout.RESIZE_MODE_FIXED_WIDTH to "宽屏适应"
    )

    val currentChannel = state.channels.getOrNull(state.currentIndex)
    val currentStreamUrl = currentChannel?.streams?.getOrNull(state.currentStreamIndex)

    // Always reload channels when entering Live screen so newly imported/selected live sources take effect immediately
    LaunchedEffect(Unit) {
        viewModel.reloadChannels()
    }

    // Fast live channel zapping:
    // - Deliberate single press starts immediately at 0ms (zero artificial delay!)
    // - Rapid-fire pressing (<350ms apart) debounces 130ms to skip intermediate channels
    // - After current channel starts, pre-warms DNS/TCP for prev & next channel in background
    LaunchedEffect(currentStreamUrl, state.passthroughEnabled, state.voiceEnhanceEnabled) {
        val url = currentStreamUrl ?: return@LaunchedEffect
        val ch = currentChannel ?: return@LaunchedEffect
        val now = android.os.SystemClock.elapsedRealtime()
        val isRapidZap = lastZapMs > 0L && (now - lastZapMs) < 350L
        lastZapMs = now
        bannerText = "${ch.number}. ${ch.name}  ·  正在切台..."
        if (isRapidZap) {
            delay(130L)
        }
        controller.configureAudioOptions(
            PlayerAudioOptions(
                passthroughEnabled = state.passthroughEnabled,
                voiceEnhanceEnabled = state.voiceEnhanceEnabled
            )
        )
        val extracted = HeaderExtractor.extract(url)
        val headers = if (extracted.headers.keys.none { it.equals("User-Agent", ignoreCase = true) }) {
            extracted.headers + ("User-Agent" to "okhttp/3.15")
        } else {
            extracted.headers
        }
        val exo = controller.playLiveFast(
            request = MediaRequest(cleanUrl = extracted.cleanUrl, headers = headers),
            onVideoSpecChanged = { spec ->
                bannerText = "${ch.number}. ${ch.name}  ·  $spec"
            },
            onError = { err ->
                if (!viewModel.tryNextBackupStreamOnError()) {
                    bannerText = "${ch.name} 无法播放（${ReelPlayerController.formatPlaybackError(err)}），按左键换台"
                }
            }
        )
        if (playerViewRef?.player !== exo) {
            playerViewRef?.player = exo
        }

        // Background pre-warm next & previous channels' DNS/TCP connection after 700ms
        delay(700L)
        val total = state.channels.size
        if (total > 1) {
            val nextUrl = state.channels[(state.currentIndex + 1) % total].streams.firstOrNull()
            val prevUrl = state.channels[(state.currentIndex - 1 + total) % total].streams.firstOrNull()
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                if (!nextUrl.isNullOrBlank()) controller.prewarmLiveUrl(nextUrl)
                if (!prevUrl.isNullOrBlank() && prevUrl != nextUrl) controller.prewarmLiveUrl(prevUrl)
            }
        }
    }

    // 1.5s debounce for 0-9 numeric remote channel jump
    LaunchedEffect(digitBuffer) {
        if (digitBuffer.isBlank()) return@LaunchedEffect
        delay(1_500L)
        val num = digitBuffer.toIntOrNull()
        digitBuffer = ""
        if (num != null && !viewModel.jumpByNumber(num)) {
            bannerText = "未找到第 $num 台"
        }
    }

    // Auto-hide channel banner after 4s
    LaunchedEffect(bannerText) {
        if (bannerText.isBlank()) return@LaunchedEffect
        delay(4_000L)
        bannerText = ""
    }

    // D-pad remote shortcuts for elders
    LaunchedEffect(showDrawer, state.channels.size) {
        registerKeyHandler { event ->
            if (event.action != KeyEvent.ACTION_DOWN) return@registerKeyHandler false
            val digit = when (event.keyCode) {
                in KeyEvent.KEYCODE_0..KeyEvent.KEYCODE_9 -> (event.keyCode - KeyEvent.KEYCODE_0).toString()
                in KeyEvent.KEYCODE_NUMPAD_0..KeyEvent.KEYCODE_NUMPAD_9 -> (event.keyCode - KeyEvent.KEYCODE_NUMPAD_0).toString()
                else -> null
            }
            if (digit != null) {
                digitBuffer = (digitBuffer + digit).take(4)
                return@registerKeyHandler true
            }
            when (event.keyCode) {
                KeyEvent.KEYCODE_BACK -> {
                    if (showDrawer) {
                        showDrawer = false
                        true
                    } else {
                        onExitLive()
                        true
                    }
                }
                KeyEvent.KEYCODE_DPAD_UP -> {
                    if (!showDrawer) {
                        viewModel.stepChannel(isUpKey = true)
                        true
                    } else false
                }
                KeyEvent.KEYCODE_DPAD_DOWN -> {
                    if (!showDrawer) {
                        viewModel.stepChannel(isUpKey = false)
                        true
                    } else false
                }
                KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_DPAD_LEFT -> {
                    if (!showDrawer) {
                        showDrawer = true
                        true
                    } else false
                }
                KeyEvent.KEYCODE_DPAD_RIGHT -> {
                    if (!showDrawer) {
                        if (!viewModel.nextBackupStream()) {
                            bannerText = "当前频道暂无其他备用源"
                        }
                        true
                    } else false
                }
                else -> false
            }
        }
    }

    val lifecycleOwner = LocalLifecycleOwner.current
    var pausedByLifecycle by remember { mutableStateOf(false) }
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_STOP -> {
                    if (controller.isPlaying()) {
                        controller.pause()
                        pausedByLifecycle = true
                    }
                }
                Lifecycle.Event.ON_START -> {
                    if (pausedByLifecycle && currentStreamUrl != null) {
                        controller.resume()
                        pausedByLifecycle = false
                    }
                }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            registerKeyHandler(null)
            playerViewRef?.player = null
            controller.release()
        }
    }

    Box(modifier = Modifier.fillMaxSize().background(Color.Black)) {
        if (state.loading && state.channels.isEmpty()) {
            // Silent clean loading state — never flash empty-source buttons while live channels are loading
            Text(
                text = "正在进入直播…",
                color = ReelColors.Dim,
                fontFamily = FontFamily.Serif,
                fontSize = 24.sp,
                modifier = Modifier.align(Alignment.Center)
            )
        } else if (state.channels.isEmpty()) {
            Column(
                modifier = Modifier.align(Alignment.Center).padding(TvOverscanPadding.Content),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                Text(
                    text = state.statusText.ifBlank { "暂无直播频道" },
                    color = ReelColors.Paper,
                    fontFamily = FontFamily.Serif,
                    fontSize = 24.sp
                )
                Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    TvActionButton(text = "手机扫码导入直播源", primary = true, onClick = { showLanDialog = true })
                    TvActionButton(text = "返回首页", onClick = onExitLive)
                }
            }
        } else {
            AndroidView(
                factory = { ctx ->
                    PlayerView(ctx).apply {
                        useController = false
                        isFocusable = false
                        isFocusableInTouchMode = false
                        setKeepContentOnPlayerReset(true)
                        resizeMode = resizeModes[resizeModeIdx].first
                        playerViewRef = this
                    }
                },
                update = { pv ->
                    pv.resizeMode = resizeModes[resizeModeIdx].first
                },
                modifier = Modifier.fillMaxSize()
            )

            // Numeric jump OSD
            if (digitBuffer.isNotBlank()) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(TvOverscanPadding.Content)
                        .clip(RoundedCornerShape(10.dp))
                        .background(ReelColors.Ink.copy(alpha = 0.88f))
                        .padding(horizontal = 24.dp, vertical = 12.dp)
                ) {
                    Text(
                        text = digitBuffer,
                        color = ReelColors.Lamp,
                        fontSize = 42.sp,
                        fontWeight = FontWeight.Black
                    )
                }
            }

            // Bottom channel info + EPG banner
            if (bannerText.isNotBlank() && !showDrawer && currentChannel != null) {
                val epg = state.epgMap[currentChannel.name]
                Column(
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .padding(TvOverscanPadding.Content)
                        .clip(RoundedCornerShape(10.dp))
                        .background(ReelColors.Ink.copy(alpha = 0.86f))
                        .padding(horizontal = 24.dp, vertical = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(
                        text = bannerText,
                        color = ReelColors.Paper,
                        fontFamily = com.reel.tv.ui.components.TvSerifFontFamily,
                        fontWeight = FontWeight.Bold,
                        fontSize = 36.sp
                    )
                    if (epg?.current != null) {
                        Text("正在播出：${epg.current!!.title}", color = ReelColors.Lamp, fontSize = 22.sp, fontWeight = FontWeight.Medium)
                        val prog = epg.current!!.progressAt(System.currentTimeMillis())
                        Box(
                            modifier = Modifier
                                .width(420.dp)
                                .height(5.dp)
                                .clip(RoundedCornerShape(3.dp))
                                .background(ReelColors.Line)
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth(prog.coerceIn(0.02f, 1f))
                                    .height(5.dp)
                                    .background(ReelColors.Lamp)
                            )
                        }
                    }
                    if (epg?.next != null) {
                        Text("即将播出：${epg.next!!.title}", color = ReelColors.Dim, fontSize = 20.sp)
                    }
                    Text(
                        text = "上下键换台 · 确定/左键选台 · 右键切备用源 · 数字键直达",
                        color = ReelColors.Faint,
                        fontSize = 16.sp
                    )
                }
            }

            // Elder-friendly dual-column channel + EPG drawer
            if (showDrawer) {
                val groups = remember(state.channels, state.favoriteUrls) {
                    val rawGroups = state.channels.map { it.group.ifBlank { "未分组" } }.distinct()
                    val prioritized = rawGroups.sortedBy { g ->
                        when {
                            g.contains("央视") || g.contains("CCTV", ignoreCase = true) -> 0
                            g.contains("卫视") -> 1
                            else -> 2
                        }
                    }
                    listOf("常用收藏", "全部频道") + prioritized
                }
                val filteredChannels = remember(state.channels, state.favoriteUrls, selectedGroup) {
                    when (selectedGroup) {
                        "常用收藏" -> state.channels.filter { ch -> ch.streams.any { it in state.favoriteUrls } }
                        "全部频道" -> state.channels
                        else -> state.channels.filter { it.group.ifBlank { "未分组" } == selectedGroup }
                    }
                }
                val channelListState = rememberLazyListState()
                val activeChannelFocusRequester = remember { FocusRequester() }
                val targetFocusIdx = remember(filteredChannels, state.currentIndex) {
                    val cur = state.channels.getOrNull(state.currentIndex)
                    val matched = if (cur != null) {
                        filteredChannels.indexOfFirst { it.number == cur.number && it.id == cur.id }
                    } else -1
                    if (matched >= 0) matched else 0
                }
                LaunchedEffect(showDrawer) {
                    if (showDrawer && filteredChannels.isNotEmpty()) {
                        runCatching { channelListState.scrollToItem(targetFocusIdx) }
                        repeat(5) {
                            delay(40L)
                            if (runCatching { activeChannelFocusRequester.requestFocus() }.isSuccess) return@LaunchedEffect
                        }
                    }
                }

                Row(
                    modifier = Modifier
                        .fillMaxHeight()
                        .width(660.dp)
                        .background(ReelColors.Ink.copy(alpha = 0.94f))
                        .padding(
                            start = TvOverscanPadding.Horizontal,
                            top = TvOverscanPadding.Vertical,
                            bottom = TvOverscanPadding.Vertical,
                            end = 20.dp
                        ),
                    horizontalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    LazyColumn(
                        modifier = Modifier.width(170.dp).fillMaxHeight(),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        item {
                            TvActionButton(
                                text = "比例: ${resizeModes[resizeModeIdx].second}",
                                onClick = { resizeModeIdx = (resizeModeIdx + 1) % resizeModes.size },
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                        items(groups) { g ->
                            TvActionButton(
                                text = g,
                                primary = g == selectedGroup,
                                onClick = { selectedGroup = g },
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                    }

                    LazyColumn(
                        state = channelListState,
                        modifier = Modifier.weight(1f).fillMaxHeight(),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        items(filteredChannels, key = { "${it.number}_${it.id}" }) { ch ->
                            val rowIdx = filteredChannels.indexOf(ch)
                            val globalIdx = state.channels.indexOf(ch)
                            val isFav = ch.streams.any { it in state.favoriteUrls }
                            val epg = state.epgMap[ch.name]
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                TvFocusCard(
                                    onClick = {
                                        viewModel.selectChannel(globalIdx)
                                        showDrawer = false
                                    },
                                    modifier = Modifier
                                        .weight(1f)
                                        .then(
                                            if (rowIdx == targetFocusIdx) Modifier.focusRequester(activeChannelFocusRequester)
                                            else Modifier
                                        )
                                ) {
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 16.dp, vertical = 14.dp)
                                    ) {
                                        Text(
                                            text = "${ch.number}. ${ch.name}",
                                            color = if (globalIdx == state.currentIndex) ReelColors.Lamp else ReelColors.Paper,
                                            fontSize = 18.sp,
                                            fontWeight = FontWeight.Bold,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        epg?.current?.let { cur ->
                                            Text(
                                                text = cur.title,
                                                color = ReelColors.Dim,
                                                fontSize = 13.sp,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                    }
                                }
                                TvActionButton(
                                    text = if (isFav) "★" else "☆",
                                    onClick = { viewModel.toggleFavorite(ch) }
                                )
                            }
                        }
                    }
                }
            }
        }

        if (showLanDialog) {
            LanQrDialog(
                title = "扫码导入直播源",
                onDismiss = { showLanDialog = false }
            )
        }
    }
}
