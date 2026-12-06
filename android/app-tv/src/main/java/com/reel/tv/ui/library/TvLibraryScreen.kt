package com.reel.tv.ui.library

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import com.reel.core.designsystem.theme.ReelColors
import com.reel.tv.ui.components.TvActionButton
import com.reel.tv.ui.components.TvOverscanPadding
import com.reel.tv.ui.home.TvPosterCard

@Composable
fun TvLibraryScreen(
    onOpenDetail: (String) -> Unit,
    viewModel: TvLibraryViewModel = hiltViewModel()
) {
    val selected by viewModel.selectedCategory.collectAsState()
    val items by viewModel.items.collectAsState()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(ReelColors.Ink)
            .padding(
                start = 24.dp,
                end = TvOverscanPadding.Horizontal,
                top = TvOverscanPadding.Vertical
            ),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Text(
            text = "片库",
            color = ReelColors.Paper,
            fontFamily = FontFamily.Serif,
            fontWeight = FontWeight.Bold,
            fontSize = 26.sp
        )

        LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            items(viewModel.categories) { cat ->
                TvActionButton(
                    text = cat,
                    primary = cat == selected,
                    onClick = { viewModel.selectCategory(cat) }
                )
            }
        }

        if (items.isEmpty()) {
            Text(
                text = "当前分类暂无影片，请先在首页或设置中扫码导入影视源",
                color = ReelColors.Dim,
                fontSize = 15.sp,
                modifier = Modifier.padding(top = 24.dp)
            )
        } else {
            LazyVerticalGrid(
                columns = GridCells.Adaptive(minSize = 154.dp),
                contentPadding = PaddingValues(top = 8.dp, bottom = 36.dp),
                horizontalArrangement = Arrangement.spacedBy(16.dp),
                verticalArrangement = Arrangement.spacedBy(20.dp),
                modifier = Modifier.fillMaxSize()
            ) {
                items(items, key = { it.id }) { media ->
                    TvPosterCard(
                        item = media,
                        onClick = {
                            viewModel.cacheMedia(media)
                            onOpenDetail(media.id)
                        }
                    )
                }
            }
        }
    }
}
