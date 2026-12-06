package com.reel.tv.ui.home

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import coil3.compose.AsyncImage
import com.reel.core.designsystem.theme.ReelColors
import com.reel.core.model.MediaItem
import com.reel.core.model.WatchHistory
import com.reel.tv.ui.components.LanQrDialog
import com.reel.tv.ui.components.TvActionButton
import com.reel.tv.ui.components.TvFocusCard
import com.reel.tv.ui.components.TvOverscanPadding

@Composable
fun TvHomeScreen(
    onOpenDetail: (String) -> Unit,
    onResumePlay: (WatchHistory) -> Unit,
    onOpenLive: () -> Unit,
    viewModel: TvHomeViewModel = hiltViewModel()
) {
    val state by viewModel.uiState.collectAsState()
    var showLanDialog by remember { mutableStateOf(false) }
    val listState = rememberLazyListState()

    LazyColumn(
        state = listState,
        modifier = Modifier
            .fillMaxSize()
            .background(ReelColors.Ink),
        contentPadding = PaddingValues(
            top = TvOverscanPadding.Vertical,
            bottom = 48.dp,
            end = TvOverscanPadding.Horizontal
        ),
        verticalArrangement = Arrangement.spacedBy(26.dp)
    ) {
        if (!state.hasSource) {
            item(key = "empty_source_banner") {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 24.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(ReelColors.Ink2)
                        .padding(28.dp)
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text(
                            text = "静候好片，为你掌一盏放映灯",
                            color = ReelColors.Paper,
                            fontFamily = FontFamily.Serif,
                            fontWeight = FontWeight.Bold,
                            fontSize = 26.sp
                        )
                        Text(
                            text = "掌灯为纯净本地播放器，不内置任何影视源。手机微信/浏览器扫码即可一键推送 TVBox 影视源与直播源，无需遥控器打字。",
                            color = ReelColors.BodyText,
                            fontSize = 15.sp,
                            lineHeight = 23.sp
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                            TvActionButton(
                                text = "手机扫码导入源",
                                primary = true,
                                onClick = { showLanDialog = true }
                            )
                            TvActionButton(
                                text = "进入电视直播",
                                onClick = onOpenLive
                            )
                        }
                    }
                }
            }
        }

        state.hero?.let { hero ->
            item(key = "hero") {
                TvMubiHeroBanner(
                    item = hero,
                    onPlay = {
                        viewModel.cacheAndOpen(hero)
                        onOpenDetail(hero.id)
                    },
                    onOpenDetail = {
                        viewModel.cacheAndOpen(hero)
                        onOpenDetail(hero.id)
                    },
                    onOpenLive = onOpenLive
                )
            }
        }

        if (state.continueWatching.isNotEmpty()) {
            item(key = "continue_watching") {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(
                        text = "继续观看",
                        color = ReelColors.Paper,
                        fontFamily = FontFamily.Serif,
                        fontWeight = FontWeight.Bold,
                        fontSize = 20.sp,
                        modifier = Modifier.padding(start = 24.dp)
                    )
                    LazyRow(
                        contentPadding = PaddingValues(start = 24.dp, end = 24.dp),
                        horizontalArrangement = Arrangement.spacedBy(18.dp)
                    ) {
                        items(state.continueWatching, key = { it.mediaId }) { history ->
                            TvContinueWatchingCard(
                                history = history,
                                onClick = { onResumePlay(history) }
                            )
                        }
                    }
                }
            }
        }

        items(state.rows, key = { it.id }) { row ->
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    text = row.title,
                    color = ReelColors.Paper,
                    fontFamily = FontFamily.Serif,
                    fontWeight = FontWeight.Bold,
                    fontSize = 20.sp,
                    modifier = Modifier.padding(start = 24.dp)
                )
                LazyRow(
                    contentPadding = PaddingValues(start = 24.dp, end = 24.dp),
                    horizontalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    items(row.items, key = { "${row.id}_${it.id}" }) { media ->
                        TvPosterCard(
                            item = media,
                            onClick = {
                                viewModel.cacheAndOpen(media)
                                onOpenDetail(media.id)
                            }
                        )
                    }
                }
            }
        }
    }

    if (showLanDialog) {
        LanQrDialog(
            statusMessage = state.lanStatusMessage,
            onEvent = viewModel::handleLanEvent,
            onDismiss = { showLanDialog = false }
        )
    }
}

@Composable
private fun TvMubiHeroBanner(
    item: MediaItem,
    onPlay: () -> Unit,
    onOpenDetail: () -> Unit,
    onOpenLive: () -> Unit
) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 24.dp)
            .height(290.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(ReelColors.Ink2)
    ) {
        AsyncImage(
            model = item.backdropUrl ?: item.posterUrl,
            contentDescription = item.title,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize()
        )
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.horizontalGradient(
                        0.0f to ReelColors.Ink.copy(alpha = 0.94f),
                        0.55f to ReelColors.Ink.copy(alpha = 0.65f),
                        1.0f to Color.Transparent
                    )
                )
        )
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        0.5f to Color.Transparent,
                        1.0f to ReelColors.Ink.copy(alpha = 0.92f)
                    )
                )
        )
        Column(
            modifier = Modifier
                .align(Alignment.BottomStart)
                .padding(28.dp)
                .width(520.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = "今日一片 · LAMPLIT PICK",
                color = ReelColors.Lamp,
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 1.5.sp
            )
            Text(
                text = item.title,
                color = ReelColors.Paper,
                fontFamily = FontFamily.Serif,
                fontWeight = FontWeight.Black,
                fontSize = 32.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            val meta = listOfNotNull(
                item.year?.toString(),
                item.region.takeIf(String::isNotBlank),
                item.primaryScore()?.let { "评分 %.1f".format(it) },
                item.remarks.takeIf(String::isNotBlank)
            ).joinToString(" · ")
            if (meta.isNotBlank()) {
                Text(text = meta, color = ReelColors.Dim, fontSize = 14.sp)
            }
            if (item.synopsis.isNotBlank()) {
                Text(
                    text = item.synopsis,
                    color = ReelColors.BodyText,
                    fontSize = 14.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    lineHeight = 20.sp
                )
            }
            Spacer(Modifier.height(6.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                TvActionButton(text = "▶ 立即播放", primary = true, onClick = onPlay)
                TvActionButton(text = "查看详情", onClick = onOpenDetail)
                TvActionButton(text = "📺 看电视直播", onClick = onOpenLive)
            }
        }
    }
}

@Composable
private fun TvContinueWatchingCard(
    history: WatchHistory,
    onClick: () -> Unit
) {
    TvFocusCard(
        onClick = onClick,
        modifier = Modifier
            .width(248.dp)
            .height(152.dp)
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            AsyncImage(
                model = history.backdropUrl ?: history.posterUrl,
                contentDescription = history.title,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.verticalGradient(
                            0.35f to Color.Transparent,
                            1.0f to ReelColors.Ink.copy(alpha = 0.94f)
                        )
                    )
            )
            Column(
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .fillMaxWidth()
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(
                    text = history.title,
                    color = ReelColors.Paper,
                    fontWeight = FontWeight.Bold,
                    fontSize = 15.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                val ep = listOf(history.episodeName, history.remainingText())
                    .filter(String::isNotBlank)
                    .joinToString(" · ")
                if (ep.isNotBlank()) {
                    Text(text = ep, color = ReelColors.Dim, fontSize = 12.sp, maxLines = 1)
                }
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(3.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(ReelColors.Line)
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(history.progressFraction().coerceAtLeast(0.05f))
                            .height(3.dp)
                            .background(ReelColors.Lamp)
                    )
                }
            }
        }
    }
}

@Composable
fun TvPosterCard(
    item: MediaItem,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier.width(148.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        TvFocusCard(
            onClick = onClick,
            modifier = Modifier
                .width(148.dp)
                .height(216.dp)
        ) {
            Box(modifier = Modifier.fillMaxSize()) {
                AsyncImage(
                    model = item.posterUrl ?: item.backdropUrl,
                    contentDescription = item.title,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
                val badge = item.primaryScore()?.let { "%.1f".format(it) } ?: item.remarks.take(8)
                if (badge.isNotBlank()) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(6.dp)
                            .clip(RoundedCornerShape(4.dp))
                            .background(ReelColors.Ink.copy(alpha = 0.85f))
                            .padding(horizontal = 6.dp, vertical = 2.dp)
                    ) {
                        Text(
                            text = badge,
                            color = ReelColors.Lamp,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }
        }
        Text(
            text = item.title,
            color = ReelColors.Paper,
            fontSize = 14.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}
