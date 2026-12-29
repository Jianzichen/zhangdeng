package com.reel.phone.ui.search

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.AutoStories
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.LocalFireDepartment
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.NewReleases
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Psychology
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.SentimentVerySatisfied
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.Tv
import androidx.compose.material.icons.rounded.WorkspacePremium
import androidx.compose.material.icons.rounded.Animation
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reel.core.data.MediaRepository
import com.reel.core.designsystem.component.PosterImage
import com.reel.core.designsystem.theme.ReelColors
import com.reel.core.model.MediaItem
import com.reel.core.model.SearchEngine
import com.reel.core.model.SearchExplorePreset
import com.reel.core.model.SearchGuessItem
import com.reel.core.model.SearchHotBoardTab
import com.reel.phone.ui.motion.lamplitPressable
import java.util.Locale

@Composable
fun HighlightedText(
    text: String,
    query: String,
    baseColor: Color = ReelColors.Paper,
    highlightColor: Color = ReelColors.Lamp,
    fontSize: TextUnit = 15.sp,
    fontFamily: FontFamily = FontFamily.Default,
    fontWeight: FontWeight = FontWeight.Normal,
    maxLines: Int = 1,
    modifier: Modifier = Modifier
) {
    val annotated = remember(text, query, baseColor, highlightColor) {
        val qClean = query.trim()
        if (qClean.isEmpty()) {
            buildAnnotatedString { append(text) }
        } else {
            val lowerText = SearchEngine.toSimplified(text).lowercase()
            val lowerQuery = SearchEngine.toSimplified(qClean).lowercase()
            val directIdx = lowerText.indexOf(lowerQuery)
            buildAnnotatedString {
                if (directIdx >= 0) {
                    append(text.substring(0, directIdx))
                    withStyle(SpanStyle(color = highlightColor, fontWeight = FontWeight.Bold)) {
                        append(text.substring(directIdx, (directIdx + lowerQuery.length).coerceAtMost(text.length)))
                    }
                    if (directIdx + lowerQuery.length < text.length) {
                        append(text.substring(directIdx + lowerQuery.length))
                    }
                } else {
                    append(text)
                }
            }
        }
    }
    Text(
        text = annotated,
        color = baseColor,
        fontSize = fontSize,
        fontFamily = fontFamily,
        fontWeight = fontWeight,
        maxLines = maxLines,
        overflow = TextOverflow.Ellipsis,
        modifier = modifier
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SearchHistorySection(
    history: List<String>,
    onClickKeyword: (String) -> Unit,
    onRemoveKeyword: (String) -> Unit,
    onClearAll: () -> Unit
) {
    if (history.isEmpty()) return
    var expanded by remember { mutableStateOf(false) }
    val visibleItems = if (expanded || history.size <= 8) history else history.take(8)

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Icon(Icons.Rounded.History, contentDescription = null, tint = ReelColors.Dim, modifier = Modifier.size(16.dp))
                Text("搜索历史", fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = ReelColors.Paper)
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (history.size > 8) {
                    TextButton(
                        onClick = { expanded = !expanded },
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                    ) {
                        Text(if (expanded) "收起" else "展开", fontSize = 12.sp, color = ReelColors.Dim)
                    }
                }
                TextButton(
                    onClick = onClearAll,
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                ) {
                    Icon(Icons.Rounded.DeleteOutline, contentDescription = null, tint = ReelColors.Dim, modifier = Modifier.size(15.dp))
                    Spacer(Modifier.width(3.dp))
                    Text("清空", fontSize = 12.sp, color = ReelColors.Dim)
                }
            }
        }
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            visibleItems.forEach { kw ->
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = ReelColors.Ink2,
                    border = BorderStroke(1.dp, ReelColors.Line)
                ) {
                    Row(
                        modifier = Modifier
                            .clickable { onClickKeyword(kw) }
                            .padding(start = 12.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            text = kw,
                            fontSize = 12.5.sp,
                            color = ReelColors.Paper,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Box(
                            modifier = Modifier
                                .size(18.dp)
                                .clip(CircleShape)
                                .clickable { onRemoveKeyword(kw) },
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Close,
                                contentDescription = "删除历史",
                                tint = ReelColors.Faint,
                                modifier = Modifier.size(12.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun GuessYouWantSection(
    items: List<SearchGuessItem>,
    onClickItem: (SearchGuessItem) -> Unit,
    onRefresh: () -> Unit,
    columns: Int = 2
) {
    if (items.isEmpty()) return
    val safeCols = columns.coerceAtLeast(1)
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Icon(Icons.Rounded.AutoAwesome, contentDescription = null, tint = ReelColors.Lamp, modifier = Modifier.size(16.dp))
                Text("猜你想搜", fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = ReelColors.Paper)
            }
            TextButton(
                onClick = onRefresh,
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
            ) {
                Icon(Icons.Rounded.Refresh, contentDescription = null, tint = ReelColors.Dim, modifier = Modifier.size(14.dp))
                Spacer(Modifier.width(3.dp))
                Text("换一换", fontSize = 12.sp, color = ReelColors.Dim)
            }
        }
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items.chunked(safeCols).forEach { rowItems ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    rowItems.forEach { guess ->
                        Surface(
                            color = ReelColors.Ink2,
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(1.dp, ReelColors.Line),
                            modifier = Modifier
                                .weight(1f)
                                .lamplitPressable(scaleDown = 0.98f) { onClickItem(guess) }
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Text(
                                    text = guess.keyword,
                                    fontSize = 13.sp,
                                    color = ReelColors.Paper,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                                if (guess.reasonTag.isNotBlank()) {
                                    val isPersonal = guess.reasonTag == "合你口味"
                                    Box(
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(6.dp))
                                            .background(
                                                if (isPersonal) ReelColors.Lamp.copy(alpha = 0.18f)
                                                else ReelColors.Ink3
                                            )
                                            .padding(horizontal = 5.dp, vertical = 2.dp)
                                    ) {
                                        Text(
                                            text = guess.reasonTag,
                                            fontSize = 9.5.sp,
                                            fontWeight = FontWeight.Medium,
                                            color = if (isPersonal) ReelColors.Lamp else ReelColors.Dim,
                                            maxLines = 1
                                        )
                                    }
                                }
                            }
                        }
                    }
                    repeat(safeCols - rowItems.size) {
                        Spacer(Modifier.weight(1f))
                    }
                }
            }
        }
    }
}

@Composable
fun SearchHotBoardSection(
    tabs: List<SearchHotBoardTab>,
    selectedTabId: String,
    onSelectTab: (String) -> Unit,
    onOpenFilm: (String) -> Unit,
    twoColumnItems: Boolean = false
) {
    if (tabs.isEmpty()) return
    val activeTab = tabs.firstOrNull { it.id == selectedTabId } ?: tabs.first()

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Icon(Icons.Rounded.LocalFireDepartment, contentDescription = null, tint = ReelColors.Lamp, modifier = Modifier.size(17.dp))
            Text("掌灯热搜榜", fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = ReelColors.Paper)
        }

        if (tabs.size > 1) {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(tabs, key = { it.id }) { tab ->
                    val selected = tab.id == activeTab.id
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = if (selected) ReelColors.Lamp else ReelColors.Ink2,
                        border = BorderStroke(1.dp, if (selected) ReelColors.Lamp else ReelColors.Line),
                        modifier = Modifier
                            .clip(RoundedCornerShape(14.dp))
                            .clickable { onSelectTab(tab.id) }
                    ) {
                        Text(
                            text = tab.label,
                            fontSize = 12.sp,
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                            color = if (selected) ReelColors.LampInk else ReelColors.Dim,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                        )
                    }
                }
            }
        }

        Surface(
            color = ReelColors.Ink2,
            shape = RoundedCornerShape(18.dp),
            border = BorderStroke(1.dp, ReelColors.Lamp.copy(alpha = 0.22f)),
            modifier = Modifier.fillMaxWidth()
        ) {
            if (twoColumnItems && activeTab.items.size >= 4) {
                val mid = (activeTab.items.size + 1) / 2
                val leftItems = activeTab.items.subList(0, mid)
                val rightItems = activeTab.items.subList(mid, activeTab.items.size)
                Row(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
                    verticalAlignment = Alignment.Top
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        leftItems.forEachIndexed { idx, item ->
                            HotBoardRowItem(item = item, onOpenFilm = onOpenFilm)
                            if (idx < leftItems.lastIndex) {
                                HorizontalDivider(
                                    color = ReelColors.Line.copy(alpha = 0.65f),
                                    modifier = Modifier.padding(horizontal = 14.dp)
                                )
                            }
                        }
                    }
                    Box(
                        modifier = Modifier
                            .width(1.dp)
                            .height((mid * 78).dp)
                            .padding(vertical = 8.dp)
                            .background(ReelColors.Line.copy(alpha = 0.65f))
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        rightItems.forEachIndexed { idx, item ->
                            HotBoardRowItem(item = item, onOpenFilm = onOpenFilm)
                            if (idx < rightItems.lastIndex) {
                                HorizontalDivider(
                                    color = ReelColors.Line.copy(alpha = 0.65f),
                                    modifier = Modifier.padding(horizontal = 14.dp)
                                )
                            }
                        }
                    }
                }
            } else {
                Column(modifier = Modifier.padding(vertical = 6.dp)) {
                    activeTab.items.forEachIndexed { index, item ->
                        HotBoardRowItem(item = item, onOpenFilm = onOpenFilm)
                        if (index < activeTab.items.lastIndex) {
                            HorizontalDivider(
                                color = ReelColors.Line.copy(alpha = 0.65f),
                                modifier = Modifier.padding(horizontal = 14.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun HotBoardRowItem(
    item: com.reel.core.model.SearchHotBoardItem,
    onOpenFilm: (String) -> Unit
) {
    val rankColor = when (item.rank) {
        1 -> Color(0xFFF2B84B)
        2 -> Color(0xFFC5CDD6)
        3 -> Color(0xFFC9895B)
        else -> ReelColors.Faint
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onOpenFilm(item.media.id) }
            .padding(horizontal = 14.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Box(
            modifier = Modifier.width(24.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = "${item.rank}",
                fontSize = if (item.rank <= 3) 16.sp else 14.sp,
                fontFamily = FontFamily.Serif,
                fontWeight = FontWeight.Bold,
                color = rankColor
            )
        }
        PosterImage(
            url = item.media.posterUrl,
            contentDescription = item.media.title,
            referer = item.media.posterReferer,
            modifier = Modifier
                .width(42.dp)
                .height(60.dp)
                .clip(RoundedCornerShape(7.dp))
        )
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            Text(
                text = item.media.title,
                fontFamily = FontFamily.Serif,
                fontWeight = FontWeight.SemiBold,
                fontSize = 14.5.sp,
                color = ReelColors.Paper,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (item.metaText.isNotBlank()) {
                Text(
                    text = item.metaText,
                    fontSize = 11.sp,
                    color = ReelColors.Dim,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        if (item.scoreText.isNotBlank()) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Icon(Icons.Rounded.Star, contentDescription = null, tint = ReelColors.Lamp, modifier = Modifier.size(12.dp))
                Text(
                    text = item.scoreText,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = ReelColors.Lamp
                )
            }
        } else if (item.badge.isNotBlank()) {
            val badgeColor = when {
                item.badge.contains("爆") -> Color(0xFFE86A4A)
                item.badge.contains("新") -> Color(0xFF56A87A)
                else -> ReelColors.Lamp
            }
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .background(badgeColor.copy(alpha = 0.16f))
                    .padding(horizontal = 6.dp, vertical = 2.dp)
            ) {
                Text(
                    text = item.badge,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    color = badgeColor,
                    maxLines = 1
                )
            }
        }
    }
}

@Composable
fun SearchExploreGridSection(
    presets: List<SearchExplorePreset>,
    onSelectPreset: (SearchExplorePreset) -> Unit,
    columns: Int = 2
) {
    val safeCols = columns.coerceAtLeast(1)
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("题材探索", fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = ReelColors.Paper)
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            presets.chunked(safeCols).forEach { pair ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    pair.forEach { preset ->
                        val icon = presetIcon(preset.id)
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .height(78.dp)
                                .clip(RoundedCornerShape(16.dp))
                                .background(
                                    Brush.linearGradient(
                                        listOf(Color(preset.accentHex), Color(preset.secondaryHex))
                                    )
                                )
                                .border(1.dp, ReelColors.Lamp.copy(alpha = 0.18f), RoundedCornerShape(16.dp))
                                .lamplitPressable(scaleDown = 0.97f) { onSelectPreset(preset) }
                                .padding(horizontal = 14.dp, vertical = 12.dp)
                        ) {
                            Icon(
                                imageVector = icon,
                                contentDescription = null,
                                tint = ReelColors.Lamp.copy(alpha = 0.16f),
                                modifier = Modifier
                                    .size(46.dp)
                                    .align(Alignment.BottomEnd)
                            )
                            Column(
                                modifier = Modifier.align(Alignment.CenterStart),
                                verticalArrangement = Arrangement.spacedBy(3.dp)
                            ) {
                                Text(
                                    text = preset.title,
                                    fontFamily = FontFamily.Serif,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 15.5.sp,
                                    color = ReelColors.Paper
                                )
                                Text(
                                    text = preset.subtitle,
                                    fontSize = 11.sp,
                                    color = ReelColors.Paper.copy(alpha = 0.68f),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                    repeat(safeCols - pair.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
    }
}

private fun presetIcon(id: String): ImageVector = when (id) {
    "suspense" -> Icons.Rounded.Psychology
    "movie" -> Icons.Rounded.Movie
    "comfort" -> Icons.Rounded.Tv
    "comedy" -> Icons.Rounded.SentimentVerySatisfied
    "anime" -> Icons.Rounded.Animation
    "sd_counterattack" -> Icons.Rounded.LocalFireDepartment
    "sd_romance" -> Icons.Rounded.Favorite
    "sd_costume" -> Icons.Rounded.AutoStories
    "sd_urban" -> Icons.Rounded.WorkspacePremium
    "sd_suspense" -> Icons.Rounded.Psychology
    "sd_latest" -> Icons.Rounded.NewReleases
    else -> Icons.Rounded.AutoAwesome
}

@Composable
fun DirectSuggestionCard(
    suggestion: MediaRepository.SearchSuggestion,
    query: String,
    onOpenFilm: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val mediaId = suggestion.mediaId ?: return
    Surface(
        color = ReelColors.Ink2,
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(1.dp, ReelColors.Lamp.copy(alpha = 0.3f)),
        modifier = modifier
            .fillMaxWidth()
            .lamplitPressable(scaleDown = 0.98f) { onOpenFilm(mediaId) }
    ) {
        Row(
            modifier = Modifier.padding(10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            PosterImage(
                url = suggestion.posterUrl,
                contentDescription = suggestion.title,
                referer = suggestion.posterReferer,
                modifier = Modifier
                    .width(48.dp)
                    .height(68.dp)
                    .clip(RoundedCornerShape(8.dp))
            )
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                HighlightedText(
                    text = suggestion.title,
                    query = query,
                    fontFamily = FontFamily.Serif,
                    fontWeight = FontWeight.Bold,
                    fontSize = 15.5.sp
                )
                val meta = listOfNotNull(
                    suggestion.tag.takeIf(String::isNotBlank),
                    suggestion.remarks.takeIf(String::isNotBlank)
                ).joinToString(" · ")
                if (meta.isNotBlank()) {
                    Text(meta, fontSize = 11.5.sp, color = ReelColors.Dim, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                suggestion.rating?.takeIf { it > 0.0 }?.let { r ->
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                        Icon(Icons.Rounded.Star, contentDescription = null, tint = ReelColors.Lamp, modifier = Modifier.size(12.dp))
                        Text(String.format(Locale.US, "%.1f", r), fontSize = 11.5.sp, color = ReelColors.Lamp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = ReelColors.Lamp.copy(alpha = 0.16f)
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("直达", fontSize = 11.sp, color = ReelColors.Lamp, fontWeight = FontWeight.SemiBold)
                    Icon(Icons.Rounded.ChevronRight, contentDescription = null, tint = ReelColors.Lamp, modifier = Modifier.size(14.dp))
                }
            }
        }
    }
}

@Composable
fun KeywordSuggestionRow(
    suggestion: MediaRepository.SearchSuggestion,
    query: String,
    onSearch: (String) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onSearch(suggestion.title) }
            .padding(vertical = 12.dp, horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Icon(
            Icons.Rounded.Search,
            contentDescription = null,
            tint = if (suggestion.isLocalHot) ReelColors.Lamp else ReelColors.Dim,
            modifier = Modifier.size(16.dp)
        )
        HighlightedText(
            text = suggestion.title,
            query = query,
            fontSize = 14.5.sp,
            modifier = Modifier.weight(1f)
        )
        if (suggestion.isLocalHot) {
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(4.dp))
                    .background(ReelColors.Lamp.copy(alpha = 0.14f))
                    .padding(horizontal = 5.dp, vertical = 1.dp)
            ) {
                Text("热播", fontSize = 10.sp, color = ReelColors.Lamp)
            }
        }
        if (suggestion.tag.isNotBlank()) {
            Text(suggestion.tag, fontSize = 11.5.sp, color = ReelColors.Dim)
        }
    }
}

@Composable
fun HeroSearchResultCard(
    entry: SearchResultEntry,
    query: String,
    onOpenFilm: (String) -> Unit,
    isWide: Boolean = false,
    modifier: Modifier = Modifier
) {
    Surface(
        color = ReelColors.Ink2,
        shape = RoundedCornerShape(18.dp),
        border = BorderStroke(1.2.dp, ReelColors.Lamp.copy(alpha = 0.5f)),
        modifier = modifier
            .fillMaxWidth()
            .lamplitPressable(scaleDown = 0.985f) { onOpenFilm(entry.id) }
    ) {
        Row(
            modifier = Modifier.padding(14.dp),
            horizontalArrangement = Arrangement.spacedBy(if (isWide) 18.dp else 14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            PosterImage(
                url = entry.posterUrl,
                contentDescription = entry.title,
                referer = entry.posterReferer,
                modifier = Modifier
                    .width(if (isWide) 112.dp else 96.dp)
                    .height(if (isWide) 162.dp else 140.dp)
                    .clip(RoundedCornerShape(12.dp))
            )
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(ReelColors.Lamp.copy(alpha = 0.2f))
                            .padding(horizontal = 6.dp, vertical = 2.dp)
                    ) {
                        Text("最佳匹配", fontSize = 10.sp, color = ReelColors.Lamp, fontWeight = FontWeight.Bold)
                    }
                    entry.rating?.takeIf { it > 0.0 }?.let { r ->
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                            Icon(Icons.Rounded.Star, contentDescription = null, tint = ReelColors.Lamp, modifier = Modifier.size(12.dp))
                            Text(String.format(Locale.US, "%.1f", r), fontSize = 11.5.sp, color = ReelColors.Lamp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
                HighlightedText(
                    text = entry.title,
                    query = query,
                    fontFamily = FontFamily.Serif,
                    fontWeight = FontWeight.Bold,
                    fontSize = if (isWide) 21.sp else 19.sp,
                    maxLines = 2
                )
                val meta = listOfNotNull(
                    entry.year?.toString(),
                    entry.filterTag,
                    entry.remarks.takeIf(String::isNotBlank)
                ).joinToString(" · ")
                if (meta.isNotBlank()) {
                    Text(meta, fontSize = 12.sp, color = ReelColors.Dim, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                if (entry.synopsis.isNotBlank()) {
                    Text(
                        text = entry.synopsis,
                        fontSize = 11.5.sp,
                        color = ReelColors.Dim.copy(alpha = 0.85f),
                        maxLines = if (isWide) 3 else 2,
                        overflow = TextOverflow.Ellipsis,
                        lineHeight = 16.sp
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = if (entry.routeCount > 0) "${entry.routeCount} 条线路可播" else "点击查看可用线路",
                        fontSize = 11.5.sp,
                        color = ReelColors.Lamp
                    )
                    Button(
                        onClick = { onOpenFilm(entry.id) },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = ReelColors.Lamp,
                            contentColor = ReelColors.LampInk
                        ),
                        shape = RoundedCornerShape(14.dp),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                        modifier = Modifier.height(32.dp)
                    ) {
                        Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(2.dp))
                        Text("立即观看", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }
}

@Composable
fun SearchResultCard(
    entry: SearchResultEntry,
    query: String,
    onOpenFilm: (String) -> Unit,
    asCard: Boolean = false,
    modifier: Modifier = Modifier
) {
    val content: @Composable () -> Unit = {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .then(
                    if (asCard) Modifier.padding(10.dp)
                    else Modifier
                        .lamplitPressable(scaleDown = 0.985f) { onOpenFilm(entry.id) }
                        .padding(vertical = 11.dp)
                ),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            PosterImage(
                url = entry.posterUrl,
                contentDescription = entry.title,
                referer = entry.posterReferer,
                modifier = Modifier
                    .width(if (asCard) 62.dp else 70.dp)
                    .height(if (asCard) 90.dp else 100.dp)
                    .clip(RoundedCornerShape(10.dp))
            )
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    HighlightedText(
                        text = entry.title,
                        query = query,
                        fontFamily = FontFamily.Serif,
                        fontWeight = FontWeight.Bold,
                        fontSize = if (asCard) 14.5.sp else 16.sp,
                        maxLines = 1,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    entry.rating?.takeIf { it > 0.0 }?.let { r ->
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                            Icon(Icons.Rounded.Star, contentDescription = null, tint = ReelColors.Lamp, modifier = Modifier.size(12.dp))
                            Text(String.format(Locale.US, "%.1f", r), fontSize = 11.5.sp, color = ReelColors.Lamp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
                Text(
                    text = listOfNotNull(
                        entry.year?.toString(),
                        entry.filterTag,
                        entry.remarks.takeIf(String::isNotBlank)
                    ).joinToString(" · "),
                    fontSize = 12.sp,
                    color = ReelColors.Dim,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (entry.synopsis.isNotBlank()) {
                    Text(
                        text = entry.synopsis,
                        fontSize = 11.5.sp,
                        color = ReelColors.Dim.copy(alpha = 0.78f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Text(
                    text = if (entry.routeCount > 0) "${entry.routeCount} 条线路可播" else "点击匹配播放线路",
                    fontSize = 11.5.sp,
                    color = ReelColors.Lamp
                )
            }
        }
    }
    if (asCard) {
        Surface(
            color = ReelColors.Ink2,
            shape = RoundedCornerShape(14.dp),
            border = BorderStroke(1.dp, ReelColors.Line),
            modifier = modifier
                .fillMaxWidth()
                .lamplitPressable(scaleDown = 0.985f) { onOpenFilm(entry.id) }
        ) {
            content()
        }
    } else {
        Box(modifier = modifier.fillMaxWidth()) {
            content()
        }
    }
}

@Composable
fun EmptySearchFallbackSection(
    query: String,
    fallbackQuery: String?,
    fallbackFilms: List<MediaItem>,
    onTryFallback: (String) -> Unit,
    onOpenFilm: (String) -> Unit,
    columns: Int = 3
) {
    val safeCols = columns.coerceAtLeast(2)
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 20.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Spacer(Modifier.height(12.dp))
        Text(
            text = "没有找到「$query」",
            fontFamily = FontFamily.Serif,
            fontWeight = FontWeight.Bold,
            fontSize = 17.sp,
            color = ReelColors.Paper
        )
        Text(
            text = "可简化关键词重试，或在「我的 → 影视源设置」启用更多站点",
            fontSize = 12.5.sp,
            color = ReelColors.Dim
        )
        if (!fallbackQuery.isNullOrBlank()) {
            Button(
                onClick = { onTryFallback(fallbackQuery) },
                colors = ButtonDefaults.buttonColors(
                    containerColor = ReelColors.Lamp,
                    contentColor = ReelColors.LampInk
                ),
                shape = RoundedCornerShape(18.dp)
            ) {
                Icon(Icons.Rounded.Search, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text("试试搜索「$fallbackQuery」", fontWeight = FontWeight.Bold)
            }
        }
        if (fallbackFilms.isNotEmpty()) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text("猜你可能想看", fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = ReelColors.Paper)
                fallbackFilms.take(6).chunked(safeCols).forEach { rowItems ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        rowItems.forEach { item ->
                            Column(
                                modifier = Modifier
                                    .weight(1f)
                                    .clickable { onOpenFilm(item.id) },
                                verticalArrangement = Arrangement.spacedBy(5.dp)
                            ) {
                                PosterImage(
                                    url = item.posterUrl,
                                    contentDescription = item.title,
                                    referer = item.posterReferer,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(10.dp))
                                )
                                Text(
                                    text = item.title,
                                    fontSize = 12.sp,
                                    color = ReelColors.Paper,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                        repeat(safeCols - rowItems.size) { Spacer(Modifier.weight(1f)) }
                    }
                }
            }
        }
    }
}
