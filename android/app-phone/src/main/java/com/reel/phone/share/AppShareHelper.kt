package com.reel.phone.share

import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ChatBubbleOutline
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.reel.core.designsystem.theme.ReelColors
import com.reel.phone.BuildConfig
import java.io.File

enum class ShareChannel(val label: String) {
    WECHAT_FRIEND("微信好友"),
    WECHAT_MOMENTS("朋友圈"),
    QQ_FRIEND("QQ 好友"),
    WEIBO("微博"),
    SYSTEM_MORE("更多方式")
}

object AppShareHelper {
    const val DOWNLOAD_PAGE_URL = "https://github.com/Jianzichen/zhangdeng/releases/latest"

    fun buildShareCopy(versionName: String): String =
        "【掌灯 · Lamplit v$versionName】静候好片，为你掌一盏放映灯。" +
            "极简暗调、纯净无广告的原生 Android 手机 / 平板 / TV 影视播放器，支持多源聚合、智能去广告与家庭同步。\n" +
            "下载安装：$DOWNLOAD_PAGE_URL"

    fun copyToClipboard(context: Context, label: String, text: String) {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
        cm.setPrimaryClip(ClipData.newPlainText(label, text))
    }

    fun copyDownloadLink(context: Context, versionName: String): String {
        copyToClipboard(context, "掌灯下载链接", DOWNLOAD_PAGE_URL)
        return "已复制掌灯下载链接"
    }

    fun generateAppSharePoster(
        context: Context,
        versionName: String,
        downloadUrl: String = DOWNLOAD_PAGE_URL
    ): File {
        val dir = File(context.cacheDir, "share").apply { mkdirs() }
        val outFile = File(dir, "lamplit-share-card.png")
        val w = 900
        val h = 1260
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)

        // Warm-black cinema backdrop
        canvas.drawColor(Color.parseColor("#16130F"))

        val framePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 3f
            color = Color.parseColor("#66E9B872")
        }
        canvas.drawRoundRect(RectF(42f, 42f, w - 42f, h - 42f), 32f, 32f, framePaint)

        // Amber brand badge
        val badgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#2A221A") }
        canvas.drawRoundRect(RectF(96f, 108f, 290f, 162f), 27f, 27f, badgePaint)
        val badgeTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#E9B872")
            textSize = 26f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        canvas.drawText("v$versionName", 136f, 145f, badgeTextPaint)

        val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#EFE7DA")
            textSize = 86f
            typeface = Typeface.create(Typeface.SERIF, Typeface.BOLD)
        }
        canvas.drawText("掌灯 · Lamplit", 96f, 286f, titlePaint)

        val sloganPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#E9B872")
            textSize = 36f
            typeface = Typeface.create(Typeface.SERIF, Typeface.NORMAL)
        }
        canvas.drawText("静候好片，为你掌一盏放映灯", 96f, 354f, sloganPaint)

        val dividerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#33EFE7DA")
            strokeWidth = 2f
        }
        canvas.drawLine(96f, 404f, w - 96f, 404f, dividerPaint)

        val bulletPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#D6CDBF")
            textSize = 32f
        }
        listOf(
            "•  纯净无广告 · 原生暗调影院体验",
            "•  手机 / 平板 / TV 电视盒子全端覆盖",
            "•  智能拦截播中广告 · 家庭无感同步"
        ).forEachIndexed { idx, line ->
            canvas.drawText(line, 96f, 474f + idx * 62f, bulletPaint)
        }

        // QR Card
        val qrSize = 420
        val qrLeft = (w - qrSize) / 2f
        val qrTop = 670f
        val whiteCardPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
        canvas.drawRoundRect(
            RectF(qrLeft - 26f, qrTop - 26f, qrLeft + qrSize + 26f, qrTop + qrSize + 26f),
            24f,
            24f,
            whiteCardPaint
        )
        generateQrBitmap(downloadUrl, qrSize)?.let { qr ->
            canvas.drawBitmap(qr, qrLeft, qrTop, null)
            qr.recycle()
        }

        val footerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#A0968A")
            textSize = 26f
            textAlign = Paint.Align.CENTER
        }
        canvas.drawText("长按识别二维码 · 前往下载手机 / TV 版", w / 2f, 1164f, footerPaint)
        val urlPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#6C6358")
            textSize = 20f
            textAlign = Paint.Align.CENTER
        }
        canvas.drawText(downloadUrl, w / 2f, 1202f, urlPaint)

        outFile.outputStream().use { fos ->
            bmp.compress(Bitmap.CompressFormat.PNG, 95, fos)
        }
        bmp.recycle()
        return outFile
    }

    fun generateQrBitmap(content: String, size: Int): Bitmap? = runCatching {
        val hints = mapOf(
            EncodeHintType.CHARACTER_SET to "UTF-8",
            EncodeHintType.MARGIN to 1
        )
        val matrix = QRCodeWriter().encode(content, BarcodeFormat.QR_CODE, size, size, hints)
        Bitmap.createBitmap(size, size, Bitmap.Config.RGB_565).apply {
            for (x in 0 until size) {
                for (y in 0 until size) {
                    setPixel(x, y, if (matrix[x, y]) Color.BLACK else Color.WHITE)
                }
            }
        }
    }.getOrNull()

    fun shareToChannel(context: Context, channel: ShareChannel, versionName: String): String {
        val text = buildShareCopy(versionName)
        return when (channel) {
            ShareChannel.WECHAT_FRIEND -> {
                val ok = launchTargetedText(
                    context = context,
                    text = text,
                    pkg = "com.tencent.mm",
                    activityClass = "com.tencent.mm.ui.tools.ShareImgUI"
                )
                if (ok) "已调起微信好友分享"
                else {
                    launchSystemChooser(context, text, null, "分享掌灯给好友")
                    "未检测到微信，已打开系统分享"
                }
            }
            ShareChannel.WECHAT_MOMENTS -> {
                copyToClipboard(context, "掌灯推荐文案", text)
                val poster = generateAppSharePoster(context, versionName)
                val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", poster)
                val ok = launchTargetedImage(
                    context = context,
                    imageUri = uri,
                    mime = "image/png",
                    caption = text,
                    pkg = "com.tencent.mm",
                    activityClass = "com.tencent.mm.ui.tools.ShareToTimeLineUI",
                    isWeChatMoments = true
                )
                if (ok) "已生成推荐海报并复制文案，正在打开朋友圈"
                else {
                    launchSystemChooser(context, text, uri, "分享掌灯海报")
                    "未检测到微信，已打开系统分享（文案已复制）"
                }
            }
            ShareChannel.QQ_FRIEND -> {
                val ok = launchTargetedText(
                    context = context,
                    text = text,
                    pkg = "com.tencent.mobileqq",
                    activityClass = "com.tencent.mobileqq.activity.JumpActivity"
                ) || launchTargetedText(
                    context = context,
                    text = text,
                    pkg = "com.tencent.tim",
                    activityClass = null
                )
                if (ok) "已调起 QQ 好友分享"
                else {
                    launchSystemChooser(context, text, null, "分享掌灯给 QQ 好友")
                    "未检测到 QQ，已打开系统分享"
                }
            }
            ShareChannel.WEIBO -> {
                val poster = generateAppSharePoster(context, versionName)
                val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", poster)
                val ok = launchTargetedImage(
                    context = context,
                    imageUri = uri,
                    mime = "image/png",
                    caption = text,
                    pkg = "com.sina.weibo",
                    activityClass = "com.sina.weibo.composerinde.ComposerDispatchActivity",
                    isWeChatMoments = false
                )
                if (ok) "已生成海报并调起微博发布"
                else {
                    launchSystemChooser(context, text, uri, "分享掌灯到微博")
                    "未检测到微博，已打开系统分享"
                }
            }
            ShareChannel.SYSTEM_MORE -> {
                val poster = generateAppSharePoster(context, versionName)
                val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", poster)
                launchSystemChooser(context, text, uri, "分享掌灯 App")
                "已打开系统分享"
            }
        }
    }

    internal fun launchTargetedText(
        context: Context,
        text: String,
        pkg: String,
        activityClass: String?
    ): Boolean {
        val pm = context.packageManager
        if (!activityClass.isNullOrBlank()) {
            val compIntent = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_TEXT, text)
                component = ComponentName(pkg, activityClass)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            if (compIntent.resolveActivity(pm) != null && runCatching { context.startActivity(compIntent) }.isSuccess) {
                return true
            }
        }
        val pkgIntent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, text)
            setPackage(pkg)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return pkgIntent.resolveActivity(pm) != null && runCatching { context.startActivity(pkgIntent) }.isSuccess
    }

    internal fun launchTargetedImage(
        context: Context,
        imageUri: android.net.Uri,
        mime: String,
        caption: String,
        pkg: String,
        activityClass: String?,
        isWeChatMoments: Boolean
    ): Boolean {
        val pm = context.packageManager
        fun buildIntent(): Intent = Intent(Intent.ACTION_SEND).apply {
            type = mime
            putExtra(Intent.EXTRA_STREAM, imageUri)
            if (isWeChatMoments) {
                putExtra("Kdescription", caption)
            } else {
                putExtra(Intent.EXTRA_TEXT, caption)
            }
            clipData = ClipData.newRawUri("share", imageUri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        if (!activityClass.isNullOrBlank()) {
            val compIntent = buildIntent().apply { component = ComponentName(pkg, activityClass) }
            if (compIntent.resolveActivity(pm) != null && runCatching { context.startActivity(compIntent) }.isSuccess) {
                return true
            }
        }
        val pkgIntent = buildIntent().apply { setPackage(pkg) }
        return pkgIntent.resolveActivity(pm) != null && runCatching { context.startActivity(pkgIntent) }.isSuccess
    }

    internal fun launchSystemChooser(
        context: Context,
        text: String,
        imageUri: android.net.Uri?,
        title: String
    ) {
        val base = Intent(Intent.ACTION_SEND).apply {
            if (imageUri != null) {
                type = "image/png"
                putExtra(Intent.EXTRA_STREAM, imageUri)
                putExtra(Intent.EXTRA_TEXT, text)
                clipData = ClipData.newRawUri("share", imageUri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            } else {
                type = "text/plain"
                putExtra(Intent.EXTRA_TEXT, text)
            }
        }
        val chooser = Intent.createChooser(base, title).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { context.startActivity(chooser) }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ShareAppBottomSheet(
    onDismiss: () -> Unit,
    onFeedback: (String) -> Unit
) {
    val context = LocalContext.current
    val versionName = BuildConfig.VERSION_NAME

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetMaxWidth = 540.dp,
        containerColor = ReelColors.Ink2,
        contentColor = ReelColors.Paper
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 8.dp)
                .navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Text(
                text = "分享掌灯 App",
                fontFamily = FontFamily.Serif,
                fontWeight = FontWeight.Bold,
                fontSize = 19.sp,
                color = ReelColors.Paper
            )
            Text(
                text = "生成专属暖黑二维码海报或直接发送下载链接，推荐给朋友一起纯净观影。",
                fontSize = 12.5.sp,
                lineHeight = 18.sp,
                color = ReelColors.Dim
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                ShareChannelTile(
                    label = "微信好友",
                    modifier = Modifier.weight(1f),
                    onClick = {
                        onFeedback(AppShareHelper.shareToChannel(context, ShareChannel.WECHAT_FRIEND, versionName))
                        onDismiss()
                    }
                )
                ShareChannelTile(
                    label = "朋友圈",
                    modifier = Modifier.weight(1f),
                    onClick = {
                        onFeedback(AppShareHelper.shareToChannel(context, ShareChannel.WECHAT_MOMENTS, versionName))
                        onDismiss()
                    }
                )
                ShareChannelTile(
                    label = "QQ 好友",
                    modifier = Modifier.weight(1f),
                    onClick = {
                        onFeedback(AppShareHelper.shareToChannel(context, ShareChannel.QQ_FRIEND, versionName))
                        onDismiss()
                    }
                )
                ShareChannelTile(
                    label = "微博",
                    modifier = Modifier.weight(1f),
                    onClick = {
                        onFeedback(AppShareHelper.shareToChannel(context, ShareChannel.WEIBO, versionName))
                        onDismiss()
                    }
                )
            }
            Surface(
                color = ReelColors.Ink3,
                shape = RoundedCornerShape(10.dp),
                border = BorderStroke(1.dp, ReelColors.Line),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = AppShareHelper.DOWNLOAD_PAGE_URL,
                        fontSize = 12.sp,
                        color = ReelColors.Dim,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    TextButton(
                        onClick = {
                            onFeedback(AppShareHelper.copyDownloadLink(context, versionName))
                            onDismiss()
                        },
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                    ) {
                        Icon(Icons.Default.ContentCopy, contentDescription = null, tint = ReelColors.Lamp, modifier = Modifier.size(15.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("复制链接", color = ReelColors.Lamp, fontSize = 12.5.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }
            OutlinedButton(
                onClick = {
                    onFeedback(AppShareHelper.shareToChannel(context, ShareChannel.SYSTEM_MORE, versionName))
                    onDismiss()
                },
                border = BorderStroke(1.dp, ReelColors.Lamp.copy(alpha = 0.45f)),
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(Icons.Default.Share, contentDescription = null, tint = ReelColors.Lamp, modifier = Modifier.size(17.dp))
                Spacer(Modifier.width(6.dp))
                Text("生成海报 · 更多系统分享方式", color = ReelColors.Lamp, fontWeight = FontWeight.SemiBold)
            }
            Spacer(Modifier.height(10.dp))
        }
    }
}

@Composable
private fun ShareChannelTile(
    label: String,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val icon = when (label) {
        "微博" -> Icons.Default.Public
        "朋友圈" -> Icons.Default.Share
        else -> Icons.Default.ChatBubbleOutline
    }
    Surface(
        onClick = onClick,
        color = ReelColors.Ink3,
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.dp, ReelColors.Line),
        modifier = modifier
    ) {
        Column(
            modifier = Modifier.padding(vertical = 12.dp, horizontal = 4.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Icon(icon, contentDescription = label, tint = ReelColors.Lamp, modifier = Modifier.size(22.dp))
            Text(label, color = ReelColors.Paper, fontSize = 12.sp, fontWeight = FontWeight.Medium, maxLines = 1)
        }
    }
}
