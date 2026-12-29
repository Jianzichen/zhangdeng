package com.reel.tv.ui.home

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.reel.core.designsystem.theme.ReelColors
import com.reel.core.model.BlindBoxDrawResult
import com.reel.core.model.BlindBoxMoods
import com.reel.core.model.MediaItem
import com.reel.tv.ui.components.TvActionButton
import com.reel.tv.ui.components.TvFilmPosterImage
import com.reel.tv.ui.components.TvFontFamily
import com.reel.tv.ui.components.TvSerifFontFamily
import kotlinx.coroutines.delay

@Composable
fun TvBlindBoxDialog(
    state: TvBlindBoxUiState,
    useLiteTvAnim: Boolean,
    onSelectMood: (String) -> Unit,
    onDrawAnother: () -> Unit,
    onWatchNow: (MediaItem) -> Unit,
    onDismiss: () -> Unit
) {
    val watchNowFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        delay(80L)
        runCatching { watchNowFocus.requestFocus() }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Column(
            modifier = Modifier
                .width(780.dp)
                .clip(RoundedCornerShape(18.dp))
                .background(ReelColors.Ink2)
                .border(1.5.dp, ReelColors.Lamp.copy(alpha = 0.65f), RoundedCornerShape(18.dp))
                .padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp)
        ) {
            // Top D-pad focusable mood pill bar
            LazyRow(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                items(BlindBoxMoods.ALL) { mood ->
                    TvMoodPill(
                        label = mood,
                        selected = mood == state.mood,
                        onClick = { onSelectMood(mood) }
                    )
                }
            }

            // Main content area: lightweight fade on normal TV, instant 0ms swap on low-RAM STB
            val bodyContent: @Composable (BlindBoxDrawResult?) -> Unit = { result ->
                if (result == null) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(228.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = if (state.loading) "正在为你匹配口味抽片..." else "暂无符合条件的可播影片",
                            color = ReelColors.Dim,
                            fontFamily = TvFontFamily,
                            fontSize = 20.sp
                        )
                    }
                } else {
                    val picked = result.picked
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(24.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        TvFilmPosterImage(
                            url = picked.posterUrl,
                            title = picked.title,
                            referer = picked.posterReferer,
                            modifier = Modifier
                                .width(152.dp)
                                .height(228.dp)
                                .clip(RoundedCornerShape(10.dp))
                        )
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Text(
                                    text = "掌灯抽片 · 智能推荐",
                                    color = ReelColors.Lamp,
                                    fontFamily = TvFontFamily,
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.Bold
                                )
                                Box(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(
                                            ReelColors.Lamp.copy(alpha = if (result.isPersonalized) 0.22f else 0.12f)
                                        )
                                        .border(
                                            1.dp,
                                            ReelColors.Lamp.copy(alpha = if (result.isPersonalized) 0.55f else 0.3f),
                                            RoundedCornerShape(10.dp)
                                        )
                                        .padding(horizontal = 10.dp, vertical = 3.dp)
                                ) {
                                    Text(
                                        text = result.reasonTag,
                                        color = ReelColors.Lamp,
                                        fontFamily = TvFontFamily,
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                            Text(
                                text = picked.title,
                                color = ReelColors.Paper,
                                fontFamily = TvSerifFontFamily,
                                fontSize = 28.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                            val meta = listOfNotNull(
                                picked.year?.toString(),
                                picked.rawCategory.takeIf(String::isNotBlank),
                                picked.remarks.takeIf(String::isNotBlank)
                            ).joinToString(" · ")
                            if (meta.isNotBlank()) {
                                Text(
                                    text = meta,
                                    color = ReelColors.Dim,
                                    fontFamily = TvFontFamily,
                                    fontSize = 17.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            if (picked.synopsis.isNotBlank()) {
                                Text(
                                    text = picked.synopsis,
                                    color = ReelColors.Dim.copy(alpha = 0.9f),
                                    fontFamily = TvFontFamily,
                                    fontSize = 15.sp,
                                    lineHeight = 22.sp,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
            }

            if (useLiteTvAnim) {
                bodyContent(state.result)
            } else {
                AnimatedContent(
                    targetState = state.result,
                    transitionSpec = {
                        fadeIn(tween(180)) togetherWith fadeOut(tween(120))
                    },
                    label = "tvBlindBoxFade"
                ) { target ->
                    bodyContent(target)
                }
            }

            // Persistent action row so D-pad focus stays put on "换一部" / "关闭" across swaps
            Row(
                horizontalArrangement = Arrangement.spacedBy(14.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                TvActionButton(
                    text = "立即观看",
                    primary = true,
                    modifier = Modifier.focusRequester(watchNowFocus),
                    onClick = { state.result?.picked?.let(onWatchNow) }
                )
                TvActionButton(
                    text = if (state.loading) "抽取中..." else "换一部",
                    onClick = onDrawAnother
                )
                TvActionButton(
                    text = "关闭",
                    onClick = onDismiss
                )
            }
        }
    }
}

@Composable
private fun TvMoodPill(
    label: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isFocused by interactionSource.collectIsFocusedAsState()

    val bgColor = when {
        isFocused -> ReelColors.Lamp
        selected -> ReelColors.Lamp.copy(alpha = 0.22f)
        else -> ReelColors.Ink3
    }
    val borderColor = when {
        isFocused -> ReelColors.Paper
        selected -> ReelColors.Lamp.copy(alpha = 0.7f)
        else -> ReelColors.Line
    }
    val textColor = when {
        isFocused -> ReelColors.LampInk
        selected -> ReelColors.Lamp
        else -> ReelColors.Paper
    }

    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(18.dp))
            .background(bgColor)
            .border(if (isFocused) 2.dp else 1.dp, borderColor, RoundedCornerShape(18.dp))
            .clickable(interactionSource = interactionSource, indication = null, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            color = textColor,
            fontFamily = TvFontFamily,
            fontSize = 15.sp,
            fontWeight = if (selected || isFocused) FontWeight.Bold else FontWeight.Medium,
            maxLines = 1
        )
    }
}
