package com.reel.tv.ui.search

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.DeleteOutline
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
import kotlinx.coroutines.delay
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import com.reel.core.designsystem.theme.ReelColors
import com.reel.tv.lan.LanPushEvent
import androidx.compose.ui.platform.LocalContext
import com.reel.tv.lan.QrBitmapGenerator
import com.reel.tv.lan.TvLanAdminEntryPoint
import com.reel.tv.lan.TvLanSyncServer
import dagger.hilt.android.EntryPointAccessors
import com.reel.tv.ui.components.TvActionButton
import com.reel.tv.ui.components.TvFocusCard
import com.reel.tv.ui.components.TvFontFamily
import com.reel.tv.ui.components.TvIconActionButton
import com.reel.tv.ui.components.TvOverscanPadding
import com.reel.tv.ui.components.TvSectionTitle
import com.reel.tv.ui.home.TvPosterCard

private val TV_KEYS = listOf(
    "A", "B", "C", "D", "E", "F",
    "G", "H", "I", "J", "K", "L",
    "M", "N", "O", "P", "Q", "R",
    "S", "T", "U", "V", "W", "X",
    "Y", "Z", "0", "1", "2", "3",
    "4", "5", "6", "7", "8", "9"
)

@Composable
fun TvSearchScreen(
    enterContentTick: Int = 0,
    externalSearchCommand: Pair<Long, String>? = null,
    onOpenDetail: (String) -> Unit,
    viewModel: TvSearchViewModel = hiltViewModel()
) {
    val state by viewModel.uiState.collectAsState()
    val appContext = LocalContext.current.applicationContext
    val adminBridge = remember(appContext) {
        runCatching {
            EntryPointAccessors.fromApplication(appContext, TvLanAdminEntryPoint::class.java).adminService()
        }.getOrNull()
    }
    val lanServer = remember(adminBridge) { TvLanSyncServer(adminBridge = adminBridge) }
    var lanUrl by remember { mutableStateOf<String?>(null) }
    val firstItemFocusRequester = remember { FocusRequester() }

    LaunchedEffect(enterContentTick) {
        if (enterContentTick > 0) {
            repeat(5) {
                delay(45L)
                if (runCatching { firstItemFocusRequester.requestFocus() }.isSuccess) return@LaunchedEffect
            }
        }
    }

    LaunchedEffect(externalSearchCommand) {
        val query = externalSearchCommand?.second?.trim().orEmpty()
        if (query.isNotBlank()) {
            viewModel.submitSearch(query)
        }
    }

    DisposableEffect(Unit) {
        lanUrl = lanServer.start()
        onDispose { lanServer.stop() }
    }

    LaunchedEffect(lanServer) {
        lanServer.events.collect { event ->
            if (event is LanPushEvent.SearchQuery) {
                viewModel.submitSearch(event.keyword)
            }
        }
    }

    val qrBitmap = remember(lanUrl) { lanUrl?.let { QrBitmapGenerator.generate(it, 280) } }

    Row(
        modifier = Modifier
            .fillMaxSize()
            .background(ReelColors.Ink)
            .padding(
                start = 28.dp,
                end = TvOverscanPadding.Horizontal,
                top = TvOverscanPadding.Vertical,
                bottom = TvOverscanPadding.Vertical
            ),
        horizontalArrangement = Arrangement.spacedBy(28.dp)
    ) {
        // Left pane: cleanly proportioned so QR card NEVER overlaps keyboard
        Column(
            modifier = Modifier
                .width(400.dp)
                .fillMaxHeight(),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(ReelColors.Ink2)
                    .border(1.dp, ReelColors.Line, RoundedCornerShape(10.dp))
                    .padding(horizontal = 16.dp, vertical = 12.dp)
            ) {
                Text(
                    text = state.input.ifBlank { "输入首字母（如 QYN）或扫码搜片" },
                    color = if (state.input.isBlank()) ReelColors.Faint else ReelColors.Lamp,
                    fontFamily = TvFontFamily,
                    fontSize = 20.sp,
                    fontWeight = FontWeight.Bold
                )
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TvActionButton(
                    text = "搜索",
                    primary = true,
                    modifier = Modifier.focusRequester(firstItemFocusRequester),
                    onClick = { viewModel.submitSearch(state.input) }
                )
                TvActionButton(text = "退格", onClick = viewModel::backspace)
                TvActionButton(text = "清空", onClick = viewModel::clearInput)
            }

            LazyVerticalGrid(
                columns = GridCells.Fixed(6),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.height(256.dp)
            ) {
                items(TV_KEYS) { key ->
                    TvFocusCard(
                        onClick = { viewModel.appendChar(key) },
                        modifier = Modifier.height(38.dp),
                        containerColor = Color(0xFF231E18),
                        focusedScale = 1.07f
                    ) { isFocused ->
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            Text(
                                text = key,
                                color = if (isFocused) ReelColors.Lamp else ReelColors.Paper,
                                fontFamily = TvFontFamily,
                                fontWeight = FontWeight.Bold,
                                fontSize = 20.sp
                            )
                        }
                    }
                }
            }

            if (state.suggestions.isNotEmpty()) {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(state.suggestions) { title ->
                        TvActionButton(
                            text = title,
                            onClick = { viewModel.submitSearch(title) }
                        )
                    }
                }
            }

            Spacer(Modifier.weight(1f))

            // Clean non-overlapping QR box at bottom
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(ReelColors.Ink2)
                    .border(1.dp, ReelColors.Lamp.copy(alpha = 0.35f), RoundedCornerShape(12.dp))
                    .padding(12.dp)
            ) {
                if (qrBitmap != null) {
                    Image(
                        bitmap = qrBitmap.asImageBitmap(),
                        contentDescription = "扫码搜片",
                        modifier = Modifier
                            .size(116.dp)
                            .clip(RoundedCornerShape(6.dp))
                            .background(Color.White)
                            .padding(5.dp)
                    )
                }
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = "手机扫码搜片",
                        color = ReelColors.Lamp,
                        fontFamily = TvFontFamily,
                        fontWeight = FontWeight.Bold,
                        fontSize = 20.sp
                    )
                    Text(
                        text = "扫码直接输中文推送到电视",
                        color = ReelColors.BodyText,
                        fontFamily = TvFontFamily,
                        fontSize = 15.sp
                    )
                    Text(
                        text = lanUrl ?: "请连接局域网 Wi-Fi",
                        color = ReelColors.Dim,
                        fontFamily = TvFontFamily,
                        fontSize = 13.sp
                    )
                }
            }
        }

        // Right pane: recent search with Clear button + uniform 2:3 results wall
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight(),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            if (state.activeKeyword.isBlank() && state.history.isNotEmpty()) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    TvSectionTitle(title = "最近搜索")
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        TvIconActionButton(
                            icon = Icons.Outlined.DeleteOutline,
                            contentDescription = "清空搜索历史",
                            dangerOnFocus = true,
                            onClick = {
                                runCatching { firstItemFocusRequester.requestFocus() }
                                viewModel.clearSearchHistory()
                            }
                        )
                    }
                }
                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    contentPadding = PaddingValues(vertical = 4.dp)
                ) {
                    items(state.history) { kw ->
                        TvActionButton(text = kw, onClick = { viewModel.submitSearch(kw) })
                    }
                }
            }

            val showingTrending = state.activeKeyword.isBlank() && state.results.isEmpty() && state.trending.isNotEmpty()
            val statusText = when {
                state.isSearching -> "正在多源流式搜索「${state.activeKeyword}」… 已找到 ${state.results.size} 部"
                state.activeKeyword.isNotBlank() -> "「${state.activeKeyword}」共找到 ${state.results.size} 部结果"
                showingTrending -> "大家都在看"
                else -> "输入片名首字母联想，或用手机扫码直接搜片"
            }
            if (showingTrending) {
                TvSectionTitle(title = statusText, subtitle = "输入首字母或扫码可搜全网")
            } else {
                Text(
                    text = statusText,
                    color = ReelColors.Paper,
                    fontFamily = TvFontFamily,
                    fontSize = 24.sp,
                    fontWeight = FontWeight.Medium
                )
            }

            val displayItems = if (showingTrending) state.trending else state.results
            BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
                val columns = if (maxWidth < 620.dp) 2 else 3
                LazyVerticalGrid(
                    columns = GridCells.Fixed(columns),
                    contentPadding = PaddingValues(top = 10.dp, bottom = TvOverscanPadding.BottomSafe, start = 10.dp, end = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(20.dp),
                    verticalArrangement = Arrangement.spacedBy(24.dp),
                    modifier = Modifier.fillMaxSize()
                ) {
                    items(displayItems, key = { it.id }) { item ->
                        TvPosterCard(
                            item = item,
                            onClick = {
                                viewModel.cacheMedia(item)
                                onOpenDetail(item.id)
                            }
                        )
                    }
                }
            }
        }
    }
}
