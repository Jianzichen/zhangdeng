package com.reel.tv.ui.follows

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import coil3.compose.AsyncImage
import com.reel.core.designsystem.theme.ReelColors
import com.reel.core.model.WatchHistory
import com.reel.tv.ui.components.TvActionButton
import com.reel.tv.ui.components.TvFocusCard
import com.reel.tv.ui.components.TvOverscanPadding

@Composable
fun TvFollowsScreen(
    onOpenDetail: (String) -> Unit,
    onResumePlay: (WatchHistory) -> Unit,
    viewModel: TvFollowsViewModel = hiltViewModel()
) {
    val state by viewModel.uiState.collectAsState()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(ReelColors.Ink)
            .padding(
                start = 24.dp,
                end = TvOverscanPadding.Horizontal,
                top = TvOverscanPadding.Vertical
            ),
        verticalArrangement = Arrangement.spacedBy(18.dp)
    ) {
        Text(
            text = "追剧与记录",
            color = ReelColors.Paper,
            fontFamily = FontFamily.Serif,
            fontWeight = FontWeight.Bold,
            fontSize = 26.sp
        )

        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            TvFollowsTab.entries.forEach { tab ->
                TvActionButton(
                    text = tab.label,
                    primary = tab == state.selectedTab,
                    onClick = { viewModel.selectTab(tab) }
                )
            }
        }

        when (state.selectedTab) {
            TvFollowsTab.FOLLOWED -> {
                if (state.followed.isEmpty()) {
                    Text("还没有追剧记录，在影片详情页点击「追剧」即可收藏", color = ReelColors.Dim, fontSize = 15.sp)
                } else {
                    LazyVerticalGrid(
                        columns = GridCells.Adaptive(minSize = 154.dp),
                        contentPadding = PaddingValues(bottom = 32.dp),
                        horizontalArrangement = Arrangement.spacedBy(16.dp),
                        verticalArrangement = Arrangement.spacedBy(20.dp)
                    ) {
                        items(state.followed, key = { it.mediaId }) { show ->
                            Column(modifier = Modifier.width(148.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                TvFocusCard(
                                    onClick = { onOpenDetail(show.mediaId) },
                                    modifier = Modifier.width(148.dp).height(216.dp)
                                ) {
                                    Box(Modifier.fillMaxSize()) {
                                        AsyncImage(
                                            model = show.posterUrl,
                                            contentDescription = show.title,
                                            contentScale = ContentScale.Crop,
                                            modifier = Modifier.fillMaxSize()
                                        )
                                        if (show.hasUpdate) {
                                            Box(
                                                modifier = Modifier
                                                    .align(Alignment.TopEnd)
                                                    .padding(6.dp)
                                                    .clip(RoundedCornerShape(4.dp))
                                                    .background(ReelColors.LiveRed)
                                                    .padding(horizontal = 6.dp, vertical = 2.dp)
                                            ) {
                                                Text("更新", color = ReelColors.Paper, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                            }
                                        }
                                    }
                                }
                                Text(show.title, color = ReelColors.Paper, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
            }
            TvFollowsTab.HISTORY -> {
                if (state.history.isEmpty()) {
                    Text("暂无观看历史", color = ReelColors.Dim, fontSize = 15.sp)
                } else {
                    LazyVerticalGrid(
                        columns = GridCells.Adaptive(minSize = 236.dp),
                        contentPadding = PaddingValues(bottom = 32.dp),
                        horizontalArrangement = Arrangement.spacedBy(16.dp),
                        verticalArrangement = Arrangement.spacedBy(18.dp)
                    ) {
                        items(state.history, key = { it.mediaId }) { h ->
                            TvFocusCard(
                                onClick = { onResumePlay(h) },
                                modifier = Modifier.width(236.dp).height(140.dp)
                            ) {
                                Box(Modifier.fillMaxSize()) {
                                    AsyncImage(
                                        model = h.backdropUrl ?: h.posterUrl,
                                        contentDescription = h.title,
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier.fillMaxSize()
                                    )
                                    Column(
                                        modifier = Modifier
                                            .align(Alignment.BottomStart)
                                            .background(ReelColors.Ink.copy(alpha = 0.86f))
                                            .padding(10.dp)
                                    ) {
                                        Text(h.title, color = ReelColors.Paper, fontSize = 14.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                                        Text("${h.episodeName} · ${h.remainingText()}".trim(' ', '·'), color = ReelColors.Dim, fontSize = 12.sp, maxLines = 1)
                                    }
                                }
                            }
                        }
                    }
                }
            }
            TvFollowsTab.WATCHED -> {
                if (state.diary.isEmpty()) {
                    Text("还没有标记看过的影片", color = ReelColors.Dim, fontSize = 15.sp)
                } else {
                    LazyVerticalGrid(
                        columns = GridCells.Adaptive(minSize = 154.dp),
                        contentPadding = PaddingValues(bottom = 32.dp),
                        horizontalArrangement = Arrangement.spacedBy(16.dp),
                        verticalArrangement = Arrangement.spacedBy(20.dp)
                    ) {
                        items(state.diary, key = { it.id }) { entry ->
                            Column(modifier = Modifier.width(148.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                TvFocusCard(
                                    onClick = { onOpenDetail(entry.mediaId) },
                                    modifier = Modifier.width(148.dp).height(216.dp)
                                ) {
                                    AsyncImage(
                                        model = entry.posterUrl,
                                        contentDescription = entry.title,
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier.fillMaxSize()
                                    )
                                }
                                Text(entry.title, color = ReelColors.Paper, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(entry.watchedDate, color = ReelColors.Dim, fontSize = 12.sp)
                            }
                        }
                    }
                }
            }
        }
    }
}
