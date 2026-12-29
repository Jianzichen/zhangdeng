package com.reel.phone.update

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowForward
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.LocalFireDepartment
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reel.core.designsystem.theme.ReelColors

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppUpdateSheet(
    currentVersion: String,
    state: UpdateGlobalState,
    onPrimaryAction: () -> Unit,
    onBackgroundDownload: () -> Unit,
    onSkipVersion: () -> Unit,
    onDismiss: () -> Unit
) {
    val upd = state.availableUpdate ?: return
    val isDownloading = state.downloadProgress != null
    val hasCachedApk = !state.downloadedApkPath.isNullOrBlank() && state.errorMessage == null
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    ModalBottomSheet(
        onDismissRequest = {
            if (isDownloading) onBackgroundDownload() else onDismiss()
        },
        sheetState = sheetState,
        sheetMaxWidth = 540.dp,
        containerColor = ReelColors.Ink2,
        contentColor = ReelColors.Paper
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 22.dp)
                .padding(bottom = 22.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // Header with version transition pill
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.LocalFireDepartment,
                    contentDescription = null,
                    tint = ReelColors.Lamp,
                    modifier = Modifier.size(22.dp)
                )
                Text(
                    text = "发现新版本",
                    fontFamily = FontFamily.Serif,
                    fontWeight = FontWeight.Bold,
                    fontSize = 20.sp,
                    color = ReelColors.Paper
                )
                Spacer(Modifier.weight(1f))
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = ReelColors.Lamp.copy(alpha = 0.16f),
                    border = BorderStroke(1.dp, ReelColors.Lamp.copy(alpha = 0.45f))
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text("v$currentVersion", fontSize = 11.sp, color = ReelColors.Dim)
                        Icon(Icons.Rounded.ArrowForward, contentDescription = null, tint = ReelColors.Lamp, modifier = Modifier.size(11.dp))
                        Text("v${upd.latestVersion}", fontSize = 11.5.sp, fontWeight = FontWeight.Bold, color = ReelColors.Lamp)
                    }
                }
            }

            // Release notes container
            if (upd.releaseNotes.isNotBlank()) {
                Surface(
                    color = ReelColors.Ink3,
                    shape = RoundedCornerShape(16.dp),
                    border = BorderStroke(1.dp, ReelColors.Line),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 220.dp)
                ) {
                    Column(
                        modifier = Modifier
                            .verticalScroll(rememberScrollState())
                            .padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = "更新亮点",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = ReelColors.Lamp
                        )
                        Text(
                            text = upd.releaseNotes,
                            fontSize = 13.sp,
                            color = ReelColors.BodyText,
                            lineHeight = 20.sp
                        )
                    }
                }
            }

            state.statusMessage?.let { msg ->
                Text(text = msg, fontSize = 12.sp, color = ReelColors.Lamp)
            }
            state.errorMessage?.let { err ->
                Text(text = "下载失败：$err", fontSize = 12.sp, color = Color(0xFFE2614B))
            }

            // Integrated progress primary CTA button
            val pct = state.downloadProgress
            val animatedFraction by animateFloatAsState(
                targetValue = ((pct ?: 0) / 100f).coerceIn(0f, 1f),
                animationSpec = tween(180),
                label = "updBtnProg"
            )
            val buttonLabel = when {
                pct != null && pct >= 100 -> "下载完成，正在调起安装…"
                pct != null -> "正在下载 $pct%"
                state.errorMessage != null -> "重试下载"
                hasCachedApk -> "安装包已就绪 · 立即安装"
                else -> "立即更新"
            }

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(50.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .background(if (isDownloading) ReelColors.Ink3 else ReelColors.Lamp)
                    .then(
                        if (isDownloading) Modifier.border(
                            BorderStroke(1.dp, ReelColors.Lamp.copy(alpha = 0.55f)),
                            RoundedCornerShape(16.dp)
                        ) else Modifier
                    )
                    .clickable(enabled = !isDownloading, onClick = onPrimaryAction),
                contentAlignment = Alignment.Center
            ) {
                if (isDownloading) {
                    val fillFraction = animatedFraction.coerceAtLeast(0.04f)
                    Box(
                        modifier = Modifier
                            .align(Alignment.CenterStart)
                            .fillMaxWidth(fillFraction)
                            .fillMaxHeight()
                            .background(ReelColors.Lamp.copy(alpha = 0.28f))
                    )
                    Box(
                        modifier = Modifier
                            .align(Alignment.BottomStart)
                            .fillMaxWidth(fillFraction)
                            .height(2.dp)
                            .background(ReelColors.Lamp)
                    )
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (!isDownloading) {
                        Icon(
                            Icons.Rounded.Download,
                            contentDescription = null,
                            tint = ReelColors.LampInk,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                    Text(
                        text = buttonLabel,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                        color = if (isDownloading) ReelColors.Paper else ReelColors.LampInk
                    )
                }
            }

            // Secondary actions
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = if (isDownloading) Arrangement.Center else Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (isDownloading) {
                    TextButton(onClick = onBackgroundDownload) {
                        Text("后台下载（不耽误看片）", color = ReelColors.Dim, fontSize = 13.sp)
                    }
                } else {
                    TextButton(onClick = onSkipVersion) {
                        Text("跳过此版本", color = ReelColors.Faint, fontSize = 12.5.sp)
                    }
                    TextButton(onClick = onDismiss) {
                        Text("稍后再说", color = ReelColors.Dim, fontSize = 13.sp)
                    }
                }
            }
        }
    }
}

@Composable
fun BackgroundUpdateBanner(
    version: String,
    progress: Int?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    if (progress == null) return
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = ReelColors.Ink2.copy(alpha = 0.96f),
        border = BorderStroke(1.dp, ReelColors.Lamp.copy(alpha = 0.55f)),
        shadowElevation = 6.dp,
        modifier = modifier
            .statusBarsPadding()
            .padding(top = 10.dp)
            .clickable(onClick = onClick)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            CircularProgressIndicator(
                progress = { (progress / 100f).coerceIn(0f, 1f) },
                color = ReelColors.Lamp,
                trackColor = ReelColors.Ink3,
                strokeWidth = 2.dp,
                modifier = Modifier.size(16.dp)
            )
            Text(
                text = "正在后台下载 v$version · $progress%",
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                color = ReelColors.Paper
            )
        }
    }
}
