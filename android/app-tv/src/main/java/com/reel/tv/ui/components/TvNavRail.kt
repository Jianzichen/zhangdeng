package com.reel.tv.ui.components

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reel.core.designsystem.theme.ReelColors

enum class TvDestination(val label: String, val icon: ImageVector) {
    SEARCH("搜索", Icons.Outlined.Search),
    HOME("首页", Icons.Outlined.Home),
    LIVE("直播", Icons.Outlined.LiveTv),
    LIBRARY("片库", Icons.Outlined.Movie),
    FOLLOWS("追剧", Icons.Outlined.BookmarkBorder),
    SETTINGS("设置", Icons.Outlined.Settings)
}

@Composable
fun TvNavRail(
    selected: TvDestination,
    onSelect: (TvDestination) -> Unit,
    railFocusRequester: FocusRequester,
    modifier: Modifier = Modifier
) {
    var railFocused by remember { mutableStateOf(false) }

    Column(
        modifier = modifier
            .fillMaxHeight()
            .width(if (railFocused) 186.dp else 76.dp)
            .animateContentSize()
            .background(ReelColors.Ink.copy(alpha = 0.96f))
            .onFocusChanged { railFocused = it.hasFocus }
            .padding(top = TvOverscanPadding.Vertical, bottom = TvOverscanPadding.Vertical, start = 14.dp, end = 10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(12.dp)
                    .clip(CircleShape)
                    .background(ReelColors.Lamp)
            )
            if (railFocused) {
                Spacer(Modifier.width(10.dp))
                Text(
                    text = "掌灯 TV",
                    color = ReelColors.Paper,
                    fontFamily = FontFamily.Serif,
                    fontWeight = FontWeight.Bold,
                    fontSize = 18.sp
                )
            }
        }

        Spacer(Modifier.height(10.dp))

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
                modifier = itemModifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .background(
                        when {
                            itemFocused -> ReelColors.Lamp
                            isSelected -> ReelColors.Ink3
                            else -> Color.Transparent
                        }
                    )
                    .border(
                        width = if (itemFocused) 2.dp else 0.dp,
                        color = if (itemFocused) ReelColors.Lamp else Color.Transparent,
                        shape = RoundedCornerShape(8.dp)
                    )
                    .clickable(
                        interactionSource = interaction,
                        indication = null
                    ) { onSelect(dest) }
                    .focusable(interactionSource = interaction)
                    .padding(horizontal = 12.dp, vertical = 12.dp)
            ) {
                Icon(
                    imageVector = dest.icon,
                    contentDescription = dest.label,
                    tint = when {
                        itemFocused -> ReelColors.LampInk
                        isSelected -> ReelColors.Lamp
                        else -> ReelColors.Dim
                    },
                    modifier = Modifier.size(22.dp)
                )
                if (railFocused) {
                    Spacer(Modifier.width(12.dp))
                    Text(
                        text = dest.label,
                        color = when {
                            itemFocused -> ReelColors.LampInk
                            isSelected -> ReelColors.Paper
                            else -> ReelColors.Dim
                        },
                        fontSize = 15.sp,
                        fontWeight = if (isSelected || itemFocused) FontWeight.Bold else FontWeight.Medium
                    )
                }
            }
        }
    }
}
