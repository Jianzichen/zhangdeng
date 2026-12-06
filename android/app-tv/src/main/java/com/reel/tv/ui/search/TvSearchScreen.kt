package com.reel.tv.ui.search

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import com.reel.core.designsystem.theme.ReelColors
import com.reel.tv.lan.LanPushEvent
import com.reel.tv.lan.QrBitmapGenerator
import com.reel.tv.lan.TvLanSyncServer
import com.reel.tv.ui.components.TvActionButton
import com.reel.tv.ui.components.TvFocusCard
import com.reel.tv.ui.components.TvOverscanPadding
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
    onOpenDetail: (String) -> Unit,
    viewModel: TvSearchViewModel = hiltViewModel()
) {
    val state by viewModel.uiState.collectAsState()
    val lanServer = remember { TvLanSyncServer() }
    var lanUrl by remember { mutableStateOf<String?>(null) }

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

    val qrBitmap = remember(lanUrl) { lanUrl?.let { QrBitmapGenerator.generate(it, 180) } }

    Row(
        modifier = Modifier
            .fillMaxSize()
            .background(ReelColors.Ink)
            .padding(
                start = 24.dp,
                end = TvOverscanPadding.Horizontal,
                top = TvOverscanPadding.Vertical,
                bottom = TvOverscanPadding.Vertical
            ),
        horizontalArrangement = Arrangement.spacedBy(28.dp)
    ) {
        // Left pane: custom TV keyboard + pinyin suggestions + LAN QR search
        Column(
            modifier = Modifier
                .width(340.dp)
                .fillMaxHeight(),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = "搜索",
                color = ReelColors.Paper,
                fontFamily = FontFamily.Serif,
                fontWeight = FontWeight.Bold,
                fontSize = 24.sp
            )

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .background(ReelColors.Ink2)
                    .padding(horizontal = 14.dp, vertical = 12.dp)
            ) {
                Text(
                    text = state.input.ifBlank { "输入拼音首字母（如 QYN）或扫码搜片" },
                    color = if (state.input.isBlank()) ReelColors.Faint else ReelColors.Lamp,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold
                )
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TvActionButton(text = "搜索", primary = true, onClick = { viewModel.submitSearch(state.input) })
                TvActionButton(text = "退格", onClick = viewModel::backspace)
                TvActionButton(text = "清空", onClick = viewModel::clearInput)
            }

            LazyVerticalGrid(
                columns = GridCells.Fixed(6),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.height(236.dp)
            ) {
                items(TV_KEYS) { key ->
                    TvFocusCard(
                        onClick = { viewModel.appendChar(key) },
                        modifier = Modifier.height(34.dp),
                        focusedScale = 1.08f
                    ) { isFocused ->
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            Text(
                                text = key,
                                color = if (isFocused) ReelColors.Lamp else ReelColors.Paper,
                                fontWeight = FontWeight.Bold,
                                fontSize = 14.sp
                            )
                        }
                    }
                }
            }

            if (state.suggestions.isNotEmpty()) {
                Text("首字母联想（选中即全网开搜）", color = ReelColors.Dim, fontSize = 12.sp)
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

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .background(ReelColors.Ink2)
                    .padding(10.dp)
            ) {
                if (qrBitmap != null) {
                    Image(
                        bitmap = qrBitmap.asImageBitmap(),
                        contentDescription = "扫码搜片",
                        modifier = Modifier
                            .size(64.dp)
                            .clip(RoundedCornerShape(4.dp))
                            .background(Color.White)
                            .padding(3.dp)
                    )
                }
                Column {
                    Text("手机扫码直接搜片", color = ReelColors.Lamp, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                    Text(lanUrl ?: "请连接局域网 Wi-Fi", color = ReelColors.Dim, fontSize = 11.sp)
                }
            }
        }

        // Right pane: history chips + streaming search results
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight(),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            if (state.activeKeyword.isBlank() && state.history.isNotEmpty()) {
                Text("最近搜索", color = ReelColors.Dim, fontSize = 14.sp)
                LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    items(state.history) { kw ->
                        TvActionButton(text = kw, onClick = { viewModel.submitSearch(kw) })
                    }
                }
            }

            val statusText = when {
                state.isSearching -> "正在多源流式搜索「${state.activeKeyword}」… 已找到 ${state.results.size} 部"
                state.activeKeyword.isNotBlank() -> "「${state.activeKeyword}」共找到 ${state.results.size} 部结果"
                else -> "输入片名首字母联想，或用手机扫码直接搜片"
            }
            Text(text = statusText, color = ReelColors.Paper, fontSize = 16.sp, fontWeight = FontWeight.Medium)

            LazyVerticalGrid(
                columns = GridCells.Adaptive(minSize = 148.dp),
                contentPadding = PaddingValues(top = 4.dp, bottom = 24.dp),
                horizontalArrangement = Arrangement.spacedBy(16.dp),
                verticalArrangement = Arrangement.spacedBy(18.dp),
                modifier = Modifier.fillMaxSize()
            ) {
                items(state.results, key = { it.id }) { item ->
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
