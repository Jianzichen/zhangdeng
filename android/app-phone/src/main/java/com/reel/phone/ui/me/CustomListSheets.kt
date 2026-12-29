package com.reel.phone.ui.me

import androidx.compose.animation.AnimatedVisibility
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
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.MovieFilter
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.reel.core.designsystem.component.PosterImage
import com.reel.core.designsystem.theme.ReelColors
import com.reel.core.model.CustomList
import com.reel.core.model.MediaItem

val CUSTOM_LIST_PRESETS = listOf(
    "周末必看",
    "下饭神剧",
    "给爸妈的剧",
    "熬夜悬疑",
    "高分电影",
    "亲子动画"
)

/**
 * Letterboxd / Douban-style collage cover:
 * - 0 posters: warm dark obsidian tile with golden film icon
 * - 1..3 posters: crisp single poster cover
 * - 4+ posters: 2x2 four-tile poster mosaic
 */
@Composable
fun CustomListCollageCover(
    posters: List<String>,
    size: Dp = 54.dp,
    modifier: Modifier = Modifier
) {
    val clean = remember(posters) { posters.filter { it.isNotBlank() }.take(4) }
    val shape = RoundedCornerShape(10.dp)
    Box(
        modifier = modifier
            .size(size)
            .clip(shape)
            .background(
                Brush.linearGradient(
                    listOf(Color(0xFF28221A), ReelColors.Ink3)
                )
            )
            .border(0.75.dp, ReelColors.Lamp.copy(alpha = 0.2f), shape),
        contentAlignment = Alignment.Center
    ) {
        when {
            clean.isEmpty() -> {
                Icon(
                    imageVector = Icons.Rounded.MovieFilter,
                    contentDescription = null,
                    tint = ReelColors.Lamp.copy(alpha = 0.72f),
                    modifier = Modifier.size(size * 0.44f)
                )
            }
            clean.size < 4 -> {
                AsyncImage(
                    model = clean.first(),
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
            }
            else -> {
                Column(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                    Row(modifier = Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(1.dp)) {
                        AsyncImage(model = clean[0], contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.weight(1f).fillMaxHeight())
                        AsyncImage(model = clean[1], contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.weight(1f).fillMaxHeight())
                    }
                    Row(modifier = Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(1.dp)) {
                        AsyncImage(model = clean[2], contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.weight(1f).fillMaxHeight())
                        AsyncImage(model = clean[3], contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.weight(1f).fillMaxHeight())
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun CreateCustomListSheet(
    onCreateOnly: (String) -> Unit,
    onCreateAndPick: (String) -> Unit,
    onDismiss: () -> Unit
) {
    var name by remember { mutableStateOf("") }
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val canSubmit = name.trim().isNotBlank()

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        sheetMaxWidth = 540.dp,
        containerColor = ReelColors.Ink2,
        contentColor = ReelColors.Paper
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp)
                .padding(bottom = 22.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Text(
                text = "新建私人片单",
                fontFamily = FontFamily.Serif,
                fontWeight = FontWeight.Bold,
                fontSize = 19.sp,
                color = ReelColors.Paper
            )
            OutlinedTextField(
                value = name,
                onValueChange = { if (it.length <= 24) name = it },
                placeholder = { Text("输入片单名称，或点选下方灵感", color = ReelColors.Faint) },
                singleLine = true,
                colors = OutlinedTextFieldDefaults.colors(
                    focusedTextColor = ReelColors.Paper,
                    unfocusedTextColor = ReelColors.Paper,
                    focusedBorderColor = ReelColors.Lamp,
                    unfocusedBorderColor = ReelColors.Line
                ),
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth()
            )
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("快速灵感", fontSize = 12.sp, color = ReelColors.Dim)
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    CUSTOM_LIST_PRESETS.forEach { preset ->
                        val selected = name.trim() == preset
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = if (selected) ReelColors.Lamp.copy(alpha = 0.2f) else ReelColors.Ink3,
                            border = BorderStroke(1.dp, if (selected) ReelColors.Lamp else ReelColors.Line),
                            modifier = Modifier
                                .clip(RoundedCornerShape(14.dp))
                                .clickable { name = preset }
                        ) {
                            Text(
                                text = preset,
                                fontSize = 12.sp,
                                color = if (selected) ReelColors.Lamp else ReelColors.Paper,
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                            )
                        }
                    }
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedButton(
                    enabled = canSubmit,
                    onClick = { onCreateOnly(name.trim()) },
                    border = BorderStroke(1.dp, ReelColors.Line),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .weight(1f)
                        .height(46.dp)
                ) {
                    Text("仅创建", color = if (canSubmit) ReelColors.Paper else ReelColors.Faint)
                }
                Button(
                    enabled = canSubmit,
                    onClick = { onCreateAndPick(name.trim()) },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = ReelColors.Lamp,
                        contentColor = ReelColors.LampInk
                    ),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .weight(1.4f)
                        .height(46.dp)
                ) {
                    Text("创建并挑片", fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

@Composable
fun RenameCustomListDialog(
    currentName: String,
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit
) {
    var name by remember(currentName) { mutableStateOf(currentName) }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = ReelColors.Ink2,
        title = { Text("重命名片单", fontFamily = FontFamily.Serif, color = ReelColors.Paper) },
        text = {
            OutlinedTextField(
                value = name,
                onValueChange = { if (it.length <= 24) name = it },
                singleLine = true,
                colors = OutlinedTextFieldDefaults.colors(
                    focusedTextColor = ReelColors.Paper,
                    unfocusedTextColor = ReelColors.Paper,
                    focusedBorderColor = ReelColors.Lamp,
                    unfocusedBorderColor = ReelColors.Line
                ),
                modifier = Modifier.fillMaxWidth()
            )
        },
        confirmButton = {
            TextButton(
                enabled = name.trim().isNotBlank(),
                onClick = { onConfirm(name.trim()) }
            ) {
                Text("保存", color = ReelColors.Lamp, fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("取消", color = ReelColors.Dim)
            }
        }
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AddFilmsToListSheet(
    listName: String,
    existingMediaIds: Set<String>,
    hotFilms: List<MediaItem>,
    historyFilms: List<MediaItem>,
    followedFilms: List<MediaItem>,
    onAddSelected: (List<MediaItem>) -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var tabIdx by remember { mutableIntStateOf(0) }
    var filterQuery by remember { mutableStateOf("") }
    val selectedMap = remember { mutableStateMapOf<String, MediaItem>() }
    val tabs = listOf("热播片库", "观看历史", "我追的剧")

    val sourceList = when (tabIdx) {
        1 -> historyFilms
        2 -> followedFilms
        else -> hotFilms
    }
    val filteredList = remember(sourceList, filterQuery) {
        val q = filterQuery.trim().lowercase()
        if (q.isEmpty()) sourceList else sourceList.filter { it.title.lowercase().contains(q) }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        sheetMaxWidth = 540.dp,
        containerColor = ReelColors.Ink2,
        contentColor = ReelColors.Paper
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 18.dp)
                .padding(bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        text = "向「$listName」添加影片",
                        fontFamily = FontFamily.Serif,
                        fontWeight = FontWeight.Bold,
                        fontSize = 17.sp,
                        color = ReelColors.Paper,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text("可多选连续加入", fontSize = 11.5.sp, color = ReelColors.Dim)
                }
                Button(
                    enabled = selectedMap.isNotEmpty(),
                    onClick = { onAddSelected(selectedMap.values.toList()) },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = ReelColors.Lamp,
                        contentColor = ReelColors.LampInk
                    ),
                    shape = RoundedCornerShape(14.dp),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                    modifier = Modifier.height(36.dp)
                ) {
                    Text("添加 (${selectedMap.size})", fontSize = 12.5.sp, fontWeight = FontWeight.Bold)
                }
            }

            OutlinedTextField(
                value = filterQuery,
                onValueChange = { filterQuery = it },
                placeholder = { Text("输入片名快速筛选", color = ReelColors.Faint, fontSize = 13.sp) },
                leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null, tint = ReelColors.Dim, modifier = Modifier.size(18.dp)) },
                trailingIcon = {
                    if (filterQuery.isNotBlank()) {
                        IconButton(onClick = { filterQuery = "" }) {
                            Icon(Icons.Rounded.Close, contentDescription = "清除", tint = ReelColors.Dim, modifier = Modifier.size(16.dp))
                        }
                    }
                },
                singleLine = true,
                shape = RoundedCornerShape(14.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedTextColor = ReelColors.Paper,
                    unfocusedTextColor = ReelColors.Paper,
                    focusedBorderColor = ReelColors.Lamp,
                    unfocusedBorderColor = ReelColors.Line
                ),
                modifier = Modifier.fillMaxWidth()
            )

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                tabs.forEachIndexed { idx, label ->
                    val selected = tabIdx == idx
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = if (selected) ReelColors.Lamp else ReelColors.Ink3,
                        modifier = Modifier
                            .clip(RoundedCornerShape(14.dp))
                            .clickable { tabIdx = idx }
                    ) {
                        Text(
                            text = label,
                            fontSize = 12.sp,
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                            color = if (selected) ReelColors.LampInk else ReelColors.Dim,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                        )
                    }
                }
            }

            if (filteredList.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(200.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text("当前列表暂无可选影片", color = ReelColors.Dim, fontSize = 13.sp)
                }
            } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 200.dp, max = 380.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    items(filteredList, key = { "pick:${it.id}" }) { item ->
                        val alreadyIn = item.id in existingMediaIds
                        val isChecked = alreadyIn || selectedMap.containsKey(item.id)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .clickable(enabled = !alreadyIn) {
                                    if (selectedMap.containsKey(item.id)) selectedMap.remove(item.id)
                                    else selectedMap[item.id] = item
                                }
                                .padding(horizontal = 6.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            PosterImage(
                                url = item.posterUrl,
                                contentDescription = item.title,
                                referer = item.posterReferer,
                                modifier = Modifier
                                    .width(42.dp)
                                    .height(60.dp)
                                    .clip(RoundedCornerShape(7.dp))
                            )
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(
                                    text = item.title,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = ReelColors.Paper,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                val meta = listOfNotNull(
                                    item.year?.toString(),
                                    item.rawCategory.takeIf(String::isNotBlank),
                                    item.remarks.takeIf(String::isNotBlank)
                                ).joinToString(" · ")
                                if (meta.isNotBlank()) {
                                    Text(meta, fontSize = 11.sp, color = ReelColors.Dim, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }
                            if (alreadyIn) {
                                Text("已在片单", fontSize = 11.sp, color = ReelColors.Lamp)
                            } else {
                                Checkbox(
                                    checked = isChecked,
                                    onCheckedChange = {
                                        if (it) selectedMap[item.id] = item else selectedMap.remove(item.id)
                                    },
                                    colors = CheckboxDefaults.colors(
                                        checkedColor = ReelColors.Lamp,
                                        checkmarkColor = ReelColors.LampInk,
                                        uncheckedColor = ReelColors.Faint
                                    )
                                )
                            }
                        }
                        HorizontalDivider(color = ReelColors.Line.copy(alpha = 0.5f))
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun AddToCustomListSheet(
    filmTitle: String,
    customLists: List<CustomList>,
    memberListIds: Set<Long>,
    onToggleList: (Long, String) -> Unit,
    onCreateAndAdd: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val haptic = LocalHapticFeedback.current
    var showCreateInline by remember { mutableStateOf(customLists.isEmpty()) }
    var newName by remember { mutableStateOf("") }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        sheetMaxWidth = 540.dp,
        containerColor = ReelColors.Ink2,
        contentColor = ReelColors.Paper
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp)
                .padding(bottom = 18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = "加入私人片单",
                    fontFamily = FontFamily.Serif,
                    fontWeight = FontWeight.Bold,
                    fontSize = 19.sp,
                    color = ReelColors.Paper
                )
                Text(
                    text = filmTitle,
                    fontSize = 12.sp,
                    color = ReelColors.Dim,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            // Top expandable "+ 新建片单并加入本片" card
            Surface(
                color = ReelColors.Ink3,
                shape = RoundedCornerShape(14.dp),
                border = BorderStroke(1.dp, ReelColors.Lamp.copy(alpha = if (showCreateInline) 0.5f else 0.2f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { showCreateInline = !showCreateInline },
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(30.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .background(ReelColors.Lamp.copy(alpha = 0.16f)),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(Icons.Rounded.Add, contentDescription = null, tint = ReelColors.Lamp, modifier = Modifier.size(18.dp))
                        }
                        Text(
                            text = "新建片单并加入本片",
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = ReelColors.Lamp
                        )
                    }
                    AnimatedVisibility(visible = showCreateInline) {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                OutlinedTextField(
                                    value = newName,
                                    onValueChange = { if (it.length <= 24) newName = it },
                                    placeholder = { Text("输入片单名称", color = ReelColors.Faint, fontSize = 13.sp) },
                                    singleLine = true,
                                    shape = RoundedCornerShape(12.dp),
                                    colors = OutlinedTextFieldDefaults.colors(
                                        focusedTextColor = ReelColors.Paper,
                                        unfocusedTextColor = ReelColors.Paper,
                                        focusedBorderColor = ReelColors.Lamp,
                                        unfocusedBorderColor = ReelColors.Line
                                    ),
                                    modifier = Modifier.weight(1f)
                                )
                                Button(
                                    enabled = newName.trim().isNotBlank(),
                                    onClick = {
                                        onCreateAndAdd(newName.trim())
                                        newName = ""
                                        showCreateInline = false
                                    },
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = ReelColors.Lamp,
                                        contentColor = ReelColors.LampInk
                                    ),
                                    shape = RoundedCornerShape(12.dp),
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp)
                                ) {
                                    Text("加入", fontWeight = FontWeight.Bold, fontSize = 13.sp)
                                }
                            }
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                CUSTOM_LIST_PRESETS.forEach { preset ->
                                    Surface(
                                        shape = RoundedCornerShape(12.dp),
                                        color = ReelColors.Ink2,
                                        border = BorderStroke(1.dp, ReelColors.Line),
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(12.dp))
                                            .clickable { newName = preset }
                                    ) {
                                        Text(
                                            text = preset,
                                            fontSize = 11.sp,
                                            color = ReelColors.Paper,
                                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            if (customLists.isNotEmpty()) {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 280.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(customLists, key = { it.id }) { cl ->
                        val isMember = cl.id in memberListIds
                        Surface(
                            color = if (isMember) ReelColors.Lamp.copy(alpha = 0.12f) else ReelColors.Ink3,
                            shape = RoundedCornerShape(14.dp),
                            border = BorderStroke(1.dp, if (isMember) ReelColors.Lamp.copy(alpha = 0.55f) else ReelColors.Line),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    onToggleList(cl.id, cl.name)
                                }
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                CustomListCollageCover(posters = cl.previewPosters, size = 44.dp)
                                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Text(
                                        text = cl.name,
                                        fontSize = 14.5.sp,
                                        fontWeight = FontWeight.Medium,
                                        color = if (isMember) ReelColors.Lamp else ReelColors.Paper,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text("${cl.itemCount} 部影片", fontSize = 11.5.sp, color = ReelColors.Dim)
                                }
                                Box(
                                    modifier = Modifier
                                        .size(24.dp)
                                        .clip(CircleShape)
                                        .background(if (isMember) ReelColors.Lamp else Color.Transparent)
                                        .border(1.5.dp, if (isMember) ReelColors.Lamp else ReelColors.Faint, CircleShape),
                                    contentAlignment = Alignment.Center
                                ) {
                                    if (isMember) {
                                        Icon(Icons.Rounded.Check, contentDescription = null, tint = ReelColors.LampInk, modifier = Modifier.size(15.dp))
                                    }
                                }
                            }
                        }
                    }
                }
            }

            Button(
                onClick = onDismiss,
                colors = ButtonDefaults.buttonColors(
                    containerColor = ReelColors.Lamp,
                    contentColor = ReelColors.LampInk
                ),
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(46.dp)
            ) {
                Text("完成", fontWeight = FontWeight.Bold, fontSize = 14.5.sp)
            }
        }
    }
}
