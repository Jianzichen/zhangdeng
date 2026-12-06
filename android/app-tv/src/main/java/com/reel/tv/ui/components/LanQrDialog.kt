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
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.reel.core.designsystem.theme.ReelColors
import com.reel.tv.lan.LanPushEvent
import com.reel.tv.lan.QrBitmapGenerator
import com.reel.tv.lan.TvLanSyncServer

@Composable
fun LanQrDialog(
    title: String = "手机扫码推送配置",
    subtitle: String = "手机与电视连接同一 Wi-Fi，用微信或浏览器扫码即可导入影视源、直播源或推送搜片",
    statusMessage: String = "",
    onEvent: (LanPushEvent) -> Unit,
    onDismiss: () -> Unit
) {
    val server = remember { TvLanSyncServer() }
    var url by remember { mutableStateOf<String?>(null) }

    DisposableEffect(Unit) {
        url = server.start()
        onDispose { server.stop() }
    }

    LaunchedEffect(server) {
        server.events.collect { event ->
            onEvent(event)
        }
    }

    val qrBitmap = remember(url) { url?.let { QrBitmapGenerator.generate(it, 320) } }

    Dialog(onDismissRequest = onDismiss) {
        Row(
            modifier = Modifier
                .clip(RoundedCornerShape(10.dp))
                .background(ReelColors.Ink2)
                .border(1.5.dp, ReelColors.Lamp.copy(alpha = 0.6f), RoundedCornerShape(10.dp))
                .padding(28.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(24.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(210.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(Color.White)
                    .padding(10.dp),
                contentAlignment = Alignment.Center
            ) {
                if (qrBitmap != null) {
                    Image(
                        bitmap = qrBitmap.asImageBitmap(),
                        contentDescription = "局域网扫码二维码",
                        modifier = Modifier.size(190.dp)
                    )
                } else {
                    Text("启动服务中...", color = Color.Black, fontSize = 14.sp)
                }
            }

            Column(modifier = Modifier.width(300.dp)) {
                Text(
                    text = title,
                    color = ReelColors.Paper,
                    fontFamily = FontFamily.Serif,
                    fontWeight = FontWeight.Bold,
                    fontSize = 22.sp
                )
                Spacer(Modifier.height(10.dp))
                Text(
                    text = subtitle,
                    color = ReelColors.BodyText,
                    fontSize = 14.sp,
                    lineHeight = 22.sp
                )
                Spacer(Modifier.height(14.dp))
                Text(
                    text = url ?: "未检测到局域网连接",
                    color = ReelColors.Lamp,
                    fontWeight = FontWeight.Bold,
                    fontSize = 16.sp
                )
                if (statusMessage.isNotBlank()) {
                    Spacer(Modifier.height(10.dp))
                    Text(
                        text = statusMessage,
                        color = ReelColors.FastGreen,
                        fontSize = 14.sp
                    )
                }
                Spacer(Modifier.height(18.dp))
                TvActionButton(text = "关闭", onClick = onDismiss)
            }
        }
    }
}
