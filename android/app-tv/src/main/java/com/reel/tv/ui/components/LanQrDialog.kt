package com.reel.tv.ui.components

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.reel.core.designsystem.theme.ReelColors
import com.reel.tv.lan.QrBitmapGenerator
import com.reel.tv.lan.TvLanAdminEntryPoint
import dagger.hilt.android.EntryPointAccessors

@Composable
fun LanQrDialog(
    title: String = "手机扫码控制台",
    subtitle: String = "手机与电视连接同一 Wi-Fi，扫码即可导源、切换/删除配置、远程管理 TV 设置与搜片（关闭此窗口后手机控制台仍保持连接）",
    statusMessage: String = "",
    onDismiss: () -> Unit
) {
    val appContext = LocalContext.current.applicationContext
    val adminService = remember(appContext) {
        runCatching {
            EntryPointAccessors.fromApplication(appContext, TvLanAdminEntryPoint::class.java).adminService()
        }.getOrNull()
    }
    var url by remember { mutableStateOf<String?>(null) }
    val liveLanStatus = adminService?.lanStatusMessage?.collectAsState()?.value.orEmpty()
    val effectiveStatus = liveLanStatus.ifBlank { statusMessage }

    // Persistent singleton server: NEVER call stop() when closing the dialog so phone can keep configuring!
    LaunchedEffect(adminService) {
        url = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            adminService?.ensureServerStarted()
        }
    }

    val qrBitmap = remember(url) { url?.let { QrBitmapGenerator.generate(it, 420) } }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Row(
            modifier = Modifier
                .clip(RoundedCornerShape(14.dp))
                .background(ReelColors.Ink2)
                .border(2.dp, ReelColors.Lamp.copy(alpha = 0.7f), RoundedCornerShape(14.dp))
                .padding(32.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(32.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(264.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(Color.White)
                    .padding(12.dp),
                contentAlignment = Alignment.Center
            ) {
                if (qrBitmap != null) {
                    Image(
                        bitmap = qrBitmap.asImageBitmap(),
                        contentDescription = "局域网扫码二维码",
                        modifier = Modifier.size(240.dp)
                    )
                } else {
                    Text("启动服务中...", color = Color.Black, fontSize = 16.sp)
                }
            }

            Column(modifier = Modifier.width(380.dp)) {
                Text(
                    text = title,
                    color = ReelColors.Paper,
                    fontFamily = TvFontFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 28.sp
                )
                Spacer(Modifier.height(12.dp))
                Text(
                    text = subtitle,
                    color = ReelColors.BodyText,
                    fontFamily = TvFontFamily,
                    fontSize = 17.sp,
                    lineHeight = 26.sp
                )
                Spacer(Modifier.height(16.dp))
                Text(
                    text = url ?: "未检测到局域网连接",
                    color = ReelColors.Lamp,
                    fontFamily = TvFontFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 20.sp
                )
                if (effectiveStatus.isNotBlank()) {
                    val statusColor = when {
                        effectiveStatus.contains("失败") || effectiveStatus.contains("错误") || effectiveStatus.contains("无法") -> ReelColors.LiveRed
                        effectiveStatus.contains("正在") -> ReelColors.Lamp
                        else -> ReelColors.FastGreen
                    }
                    Spacer(Modifier.height(12.dp))
                    Text(
                        text = effectiveStatus,
                        color = statusColor,
                        fontFamily = TvFontFamily,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.Medium
                    )
                }
                Spacer(Modifier.height(22.dp))
                TvActionButton(text = "关闭", onClick = onDismiss)
            }
        }
    }
}
