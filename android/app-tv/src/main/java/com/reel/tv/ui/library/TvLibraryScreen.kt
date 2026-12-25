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
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalConfiguration
import kotlinx.coroutines.delay
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import com.reel.core.designsystem.theme.ReelColors
import com.reel.tv.ui.components.TvActionButton
import com.reel.tv.ui.components.TvFontFamily
import com.reel.tv.ui.components.TvOverscanPadding
import com.reel.tv.ui.components.TvSectionTitle
import com.reel.tv.ui.home.TvPosterCard

/**
 * Infuse-style uniform 5-column 2:3 poster wall + clean Chinese channel filter strip (zero promo banners).
 */
@Composable
fun TvLibraryScreen(
    enterContentTick: Int = 0,
    onOpenDetail: (String) -> Unit,
    viewModel: TvLibraryViewModel = hiltViewModel()
) {
    val selected by viewModel.selectedCategory.collectAsState()
    val sortByYear by viewModel.sortByYear.collectAsState()
    val items by viewModel.items.collectAsState()
    val firstItemFocusRequester = remember { FocusRequester() }
    val categoryRowState = rememberLazyListState()
    val isCompactTv = LocalConfiguration.current.screenHeightDp <= 600

    LaunchedEffect(enterContentTick) {
        if (enterContentTick > 0) {
            runCatching { categoryRowState.scrollToItem(0, 0) }
            repeat(8) {
                delay(45L)
                if (runCatching { firstItemFocusRequester.requestFocus() }.isSuccess) return@LaunchedEffect
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(ReelColors.Ink)
            .padding(
                start = 28.dp,
                end = TvOverscanPadding.Horizontal,
                top = TvOverscanPadding.Vertical
            ),
        verticalArrangement = Arrangement.spacedBy(20.dp)
    ) {
        TvSectionTitle(title = "片库", subtitle = "${items.size} 部")

        LazyRow(
            state = categoryRowState,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            contentPadding = PaddingValues(vertical = 6.dp, horizontal = 4.dp)
        ) {
            itemsIndexed(viewModel.categories) { idx, cat ->
                TvActionButton(
                    text = cat,
                    primary = cat == selected,
                    modifier = if (idx == 0) Modifier.focusRequester(firstItemFocusRequester) else Modifier,
                    onClick = { viewModel.selectCategory(cat) }
                )
            }
            item(key = "sort_toggle") {
                TvActionButton(
                    text = if (sortByYear) "⇅ 最新年份" else "⇅ 默认热度",
                    primary = sortByYear,
                    onClick = viewModel::toggleSort
                )
            }
        }

        if (items.isEmpty()) {
            Text(
                text = "当前分类暂无影片，请先扫码导入影视源",
                color = ReelColors.Dim,
                fontFamily = TvFontFamily,
                fontSize = 24.sp,
                modifier = Modifier.padding(top = 28.dp)
            )
        } else {
            LazyVerticalGrid(
                columns = GridCells.Fixed(if (isCompactTv) 4 else 5),
                contentPadding = PaddingValues(top = 14.dp, bottom = TvOverscanPadding.BottomSafe, start = 12.dp, end = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(if (isCompactTv) 16.dp else 20.dp),
                verticalArrangement = Arrangement.spacedBy(26.dp),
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
