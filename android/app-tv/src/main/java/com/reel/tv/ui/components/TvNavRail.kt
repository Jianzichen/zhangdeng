package com.reel.tv.ui.components

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.focusable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.LiveTv
import androidx.compose.material.icons.outlined.Movie
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import kotlinx.coroutines.delay
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reel.core.designsystem.theme.ReelColors
import com.reel.tv.R

enum class TvDestination(val label: String, val icon: ImageVector) {
    SEARCH("搜索", Icons.Outlined.Search),
    HOME("首页", Icons.Outlined.Home),
    LIVE("直播", Icons.Outlined.LiveTv),
    LIBRARY("片库", Icons.Outlined.Movie),
    FOLLOWS("追剧", Icons.Outlined.BookmarkBorder),
    SETTINGS("设置", Icons.Outlined.Settings)
}

val TvNavRailCollapsedWidth = 96.dp

/**
 * Deterministic D-pad state machine for TV left rail:
 * - Collapsed + focus on rail: Right key -> expand in place (zero jump); OK -> select & enter content
 * - Expanded + focus on rail: Left key -> collapse in place (stay on rail); Right key -> collapse & enter content first button; OK -> select, collapse & enter content first button
 * - Leaving rail automatically collapses it
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun TvNavRail(
    selected: TvDestination,
    onSelectAndEnterContent: (TvDestination) -> Unit,
    onEnterCurrentContent: () -> Unit,
    onRailFocusChanged: (Boolean) -> Unit,
    railFocusRequester: FocusRequester,
    modifier: Modifier = Modifier
) {
    var railFocused by remember { mutableStateOf(false) }
    var isExpanded by remember { mutableStateOf(false) }
    var focusedDest by remember { mutableStateOf<TvDestination?>(null) }

    // Collapse only after focus genuinely leaves the rail (debounced so sibling Up/Down focus transfers never flicker-collapse)
    LaunchedEffect(railFocused) {
        if (!railFocused) {
            delay(60L)
            isExpanded = false
        }
    }

    Column(
        modifier = modifier
            .fillMaxHeight()
            .width(if (isExpanded) 248.dp else TvNavRailCollapsedWidth)
            .background(if (isExpanded) Color(0xF716130F) else Color(0xEA16130F))
            // Route any external focus entry synchronously to the currently selected menu item (zero flash on "搜索")
            .focusProperties { enter = { railFocusRequester } }
            .focusGroup()
            .onFocusChanged { state ->
                val now = state.hasFocus
                if (now != railFocused) {
                    railFocused = now
                    onRailFocusChanged(now)
                }
            }
            .onPreviewKeyEvent { keyEvent ->
                if (keyEvent.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                when (keyEvent.key) {
                    Key.DirectionUp -> focusedDest == TvDestination.entries.first()
                    Key.DirectionDown -> focusedDest == TvDestination.entries.last()
                    Key.DirectionRight -> {
                        if (!isExpanded) {
                            // Collapsed -> Right expands in place without jumping focus
                            isExpanded = true
                            true
                        } else {
                            // Expanded -> Right collapses and moves focus to page's first button
                            isExpanded = false
                            onEnterCurrentContent()
                            true
                        }
                    }
                    Key.DirectionLeft -> {
                        if (isExpanded) {
                            // Expanded -> Left collapses in place while keeping focus on rail
                            isExpanded = false
                            true
                        } else {
                            // Already collapsed -> consume Left so focus stays steady on rail
                            true
                        }
                    }
                    else -> false
                }
            }
            .padding(
                top = 20.dp,
                bottom = 20.dp,
                // Slight visual right-centering offset when collapsed so logo & icons sit dead-center inside visible rail
                start = if (isExpanded) 14.dp else 18.dp,
                end = if (isExpanded) 14.dp else 10.dp
            ),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(54.dp),
            contentAlignment = Alignment.Center
        ) {
            if (!isExpanded) {
                Box(
                    modifier = Modifier
                        .size(46.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(Color(0xFF211B14))
                        .border(1.dp, ReelColors.Lamp.copy(alpha = 0.25f), RoundedCornerShape(12.dp)),
                    contentAlignment = Alignment.Center
                ) {
                    Image(
                        painter = painterResource(id = R.drawable.ic_launcher_foreground),
                        contentDescription = "掌灯 TV",
                        modifier = Modifier.size(46.dp)
                    )
                }
            } else {
                Row(
                    verticalAlignment = Alignment.Bottom,
                    horizontalArrangement = Arrangement.Center
                ) {
                    Text(
                        text = "掌灯",
                        color = ReelColors.Lamp,
                        fontFamily = TvSerifFontFamily,
                        fontWeight = FontWeight.Black,
                        fontSize = 38.sp,
                        letterSpacing = 2.sp
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = "TV",
                        color = ReelColors.Dim,
                        fontFamily = TvFontFamily,
                        fontWeight = FontWeight.Bold,
                        fontSize = 18.sp,
                        modifier = Modifier.padding(bottom = 5.dp)
                    )
                }
            }
        }

        Spacer(Modifier.height(2.dp))

        TvDestination.entries.forEach { dest ->
            val isSelected = dest == selected
            val interaction = remember { MutableInteractionSource() }
            val itemFocused by interaction.collectIsFocusedAsState()
            val itemModifier = if (isSelected) {
                Modifier.focusRequester(railFocusRequester)
            } else {
                Modifier
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = if (isExpanded) Arrangement.Start else Arrangement.Center,
                modifier = itemModifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(
                        when {
                            itemFocused -> TvFocusFillColor
                            isSelected -> ReelColors.Ink3
                            else -> Color.Transparent
                        }
                    )
                    .border(
                        width = if (itemFocused) 3.dp else 0.dp,
                        color = if (itemFocused) TvFocusRingColor else Color.Transparent,
                        shape = RoundedCornerShape(10.dp)
                    )
                    .clickable(
                        interactionSource = interaction,
                        indication = null
                    ) {
                        isExpanded = false
                        onSelectAndEnterContent(dest)
                    }
                    .onFocusChanged { if (it.isFocused) focusedDest = dest }
                    .focusable(interactionSource = interaction)
                    .padding(horizontal = if (isExpanded) 18.dp else 0.dp, vertical = 11.dp)
            ) {
                Icon(
                    imageVector = dest.icon,
                    contentDescription = dest.label,
                    tint = when {
                        itemFocused -> Color(0xFF161008)
                        isSelected -> ReelColors.Lamp
                        else -> ReelColors.Dim
                    },
                    modifier = Modifier.requiredSize(30.dp)
                )
                if (isExpanded) {
                    Spacer(Modifier.width(16.dp))
                    Text(
                        text = dest.label,
                        color = when {
                            itemFocused -> Color(0xFF161008)
                            isSelected -> ReelColors.Paper
                            else -> ReelColors.BodyText
                        },
                        fontFamily = TvSerifFontFamily,
                        fontSize = 27.sp,
                        letterSpacing = 1.sp,
                        fontWeight = if (isSelected || itemFocused) FontWeight.Bold else FontWeight.Medium
                    )
                }
            }
        }
    }
}
