package com.reel.tv.ui.detail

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
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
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
import com.reel.tv.ui.components.TvActionButton
import com.reel.tv.ui.components.TvFocusCard
import com.reel.tv.ui.components.TvOverscanPadding

@Composable
fun TvDetailScreen(
    mediaId: String,
    onPlayEpisode: (mediaId: String, routeIndex: Int, episodeIndex: Int) -> Unit,
    onBack: () -> Unit,
    viewModel: TvDetailViewModel = hiltViewModel()
) {
    LaunchedEffect(mediaId) { viewModel.load(mediaId) }
    val state by viewModel.uiState.collectAsState()
    val media = state.media

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(ReelColors.Ink)
    ) {
        if (media?.backdropUrl != null || media?.posterUrl != null) {
            AsyncImage(
                model = media.backdropUrl ?: media.posterUrl,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(340.dp)
            )
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(340.dp)
                    .background(
                        Brush.verticalGradient(
                            0.0f to ReelColors.Ink.copy(alpha = 0.55f),
                            0.7f to ReelColors.Ink.copy(alpha = 0.90f),
                            1.0f to ReelColors.Ink
                        )
                    )
            )
        }

        if (media == null) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(
                    text = if (state.loading) "正在加载详情..." else state.statusNote.ifBlank { "未找到影片" },
                    color = ReelColors.Dim,
                    fontSize = 18.sp
                )
            }
            return@Box
        }

        val currentRoute = state.routes.getOrNull(state.selectedRouteIndex)
        val episodes = currentRoute?.episodes.orEmpty()
        val chunks = EpisodeRangeChunker.chunk(episodes.size, pageSize = 20)
        val activeChunk = chunks.getOrNull(state.selectedChunkIndex) ?: (0 until episodes.size)

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                horizontal = TvOverscanPadding.Horizontal,
                vertical = TvOverscanPadding.Vertical
            ),
            verticalArrangement = Arrangement.spacedBy(22.dp)
        ) {
            item(key = "header") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(28.dp),
                    verticalAlignment = Alignment.Top
                ) {
                    AsyncImage(
                        model = media.posterUrl ?: media.backdropUrl,
                        contentDescription = media.title,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .width(176.dp)
                            .height(258.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(ReelColors.Ink2)
                    )

                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text(
                            text = media.title,
                            color = ReelColors.Paper,
                            fontFamily = FontFamily.Serif,
                            fontWeight = FontWeight.Black,
                            fontSize = 32.sp,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )

                        val meta = listOfNotNull(
                            media.year?.toString(),
                            media.region.takeIf(String::isNotBlank),
                            media.director.takeIf(String::isNotBlank)?.let { "导演：$it" },
                            media.formattedDuration().takeIf(String::isNotBlank),
                            media.externalRatings.douban?.let { "豆瓣 %.1f".format(it) }
                                ?: media.externalRatings.tmdb?.let { "TMDB %.1f".format(it) }
                        ).joinToString(" · ")
                        if (meta.isNotBlank()) {
                            Text(text = meta, color = ReelColors.Lamp, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                        }

                        if (media.synopsis.isNotBlank()) {
                            Text(
                                text = media.synopsis,
                                color = ReelColors.BodyText,
                                fontSize = 14.5.sp,
                                lineHeight = 22.sp,
                                maxLines = 4,
                                overflow = TextOverflow.Ellipsis
                            )
                        }

                        if (media.cast.isNotEmpty()) {
                            Text(
                                text = "主演：${media.cast.take(6).joinToString(" / ")}",
                                color = ReelColors.Dim,
                                fontSize = 13.5.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }

                        Spacer(Modifier.height(6.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            val resumeIdx = state.watchHistory?.episodeIndex?.coerceIn(0, (episodes.size - 1).coerceAtLeast(0)) ?: 0
                            val playLabel = if (state.watchHistory != null) {
                                "▶ 继续播放 ${state.watchHistory!!.episodeName}".trim()
                            } else {
                                "▶ 立即播放"
                            }
                            TvActionButton(
                                text = playLabel,
                                primary = true,
                                onClick = {
                                    if (episodes.isNotEmpty()) {
                                        onPlayEpisode(media.id, state.selectedRouteIndex, resumeIdx)
                                    }
                                }
                            )
                            TvActionButton(
                                text = if (state.isInWatchlist) "★ 已追剧" else "☆ 追剧",
                                onClick = viewModel::toggleWatchlist
                            )
                            TvActionButton(
                                text = if (state.isWatched) "✓ 已看过" else "标记看过",
                                onClick = viewModel::toggleWatched
                            )
                            TvActionButton(text = "返回", onClick = onBack)
                        }
                    }
                }
            }

            if (state.statusNote.isNotBlank()) {
                item(key = "status") {
                    Text(text = state.statusNote, color = ReelColors.Dim, fontSize = 15.sp)
                }
            }

            if (state.routes.isNotEmpty()) {
                item(key = "routes") {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(
                            text = "播放线路（${state.routes.size} 条）",
                            color = ReelColors.Paper,
                            fontFamily = FontFamily.Serif,
                            fontWeight = FontWeight.Bold,
                            fontSize = 19.sp
                        )
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            itemsIndexed(state.routes) { idx, route ->
                                val label = listOf(route.siteName, route.flag)
                                    .filter(String::isNotBlank)
                                    .distinct()
                                    .joinToString(" · ")
                                    .ifBlank { "线路 ${idx + 1}" }
                                TvActionButton(
                                    text = "$label (${route.episodes.size})",
                                    primary = idx == state.selectedRouteIndex,
                                    onClick = { viewModel.selectRoute(idx) }
                                )
                            }
                        }
                    }
                }
            }

            if (episodes.isNotEmpty()) {
                item(key = "episodes") {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Text(
                                text = "选集（共 ${episodes.size} 集）",
                                color = ReelColors.Paper,
                                fontFamily = FontFamily.Serif,
                                fontWeight = FontWeight.Bold,
                                fontSize = 19.sp
                            )
                            if (chunks.size > 1) {
                                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    itemsIndexed(chunks) { idx, range ->
                                        TvActionButton(
                                            text = EpisodeRangeChunker.formatLabel(range),
                                            primary = idx == state.selectedChunkIndex,
                                            onClick = { viewModel.selectChunk(idx) }
                                        )
                                    }
                                }
                            }
                        }

                        val slice = episodes.slice(activeChunk)
                        val rows = slice.chunked(6)
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            rows.forEachIndexed { rIdx, rowEps ->
                                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                    rowEps.forEachIndexed { cIdx, ep ->
                                        val globalIdx = activeChunk.first + rIdx * 6 + cIdx
                                        TvFocusCard(
                                            onClick = { onPlayEpisode(media.id, state.selectedRouteIndex, globalIdx) },
                                            modifier = Modifier
                                                .width(128.dp)
                                                .height(46.dp),
                                            focusedScale = 1.06f
                                        ) { isFocused ->
                                            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                                Text(
                                                    text = ep.name.ifBlank { "第 ${globalIdx + 1} 集" },
                                                    color = if (isFocused) ReelColors.Lamp else ReelColors.Paper,
                                                    fontSize = 14.sp,
                                                    fontWeight = if (isFocused) FontWeight.Bold else FontWeight.Medium,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                    modifier = Modifier.padding(horizontal = 8.dp)
                                                )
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
}
