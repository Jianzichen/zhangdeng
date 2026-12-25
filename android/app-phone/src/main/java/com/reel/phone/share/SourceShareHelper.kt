package com.reel.phone.share

import android.content.ClipData
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import androidx.core.content.FileProvider
import java.io.File
import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder

data class SharedSourcePayload(
    val name: String,
    val url: String
)

object SourceShareHelper {
    const val DEEP_LINK_SCHEME = "zhangdeng"
    const val DEEP_LINK_HOST = "import-source"

    fun buildDeepLink(name: String, url: String): String {
        val encName = URLEncoder.encode(name.trim().ifBlank { "好友分享源" }, "UTF-8")
        val encUrl = URLEncoder.encode(url.trim(), "UTF-8")
        return "$DEEP_LINK_SCHEME://$DEEP_LINK_HOST?name=$encName&url=$encUrl"
    }

    fun buildShareText(name: String, url: String): String {
        val cleanName = name.trim().ifBlank { "好友分享源" }
        val cleanUrl = url.trim()
        val deepLink = buildDeepLink(cleanName, cleanUrl)
        return "【掌灯影视源】$cleanName\n源地址：$cleanUrl\n一键导入：$deepLink\n（复制本段文字打开「掌灯」App 即可自动识别一键导入）"
    }

    /**
     * Parses a deep link (`zhangdeng://import-source?name=...&url=...`) or formatted share text
     * even when embedded inside a multi-line WeChat/QQ chat snippet.
     */
    fun parseSharedSourceText(raw: String): SharedSourcePayload? {
        val trimmed = raw.trim()
        if (trimmed.isBlank()) return null

        // 1. Look for embedded deep link first
        val dlMatch = Regex("""zhangdeng://import-source\?[^\s\n\r]+""").find(trimmed)?.value
        if (dlMatch != null) {
            val parsed = parseDeepLinkUri(dlMatch)
            if (parsed != null) return parsed
        }

        // 2. Fallback to formatted text header
        val nameMatch = Regex("""【掌灯影视源】\s*([^\r\n]+)""").find(trimmed)?.groupValues?.getOrNull(1)?.trim().orEmpty()
        val urlMatch = Regex("""源地址[：:]\s*(https?://[^\s\r\n]+)""", RegexOption.IGNORE_CASE).find(trimmed)?.groupValues?.getOrNull(1)?.trim().orEmpty()
        if (urlMatch.startsWith("http://", ignoreCase = true) || urlMatch.startsWith("https://", ignoreCase = true)) {
            return SharedSourcePayload(
                name = nameMatch.ifBlank { "好友分享源" },
                url = urlMatch
            )
        }
        return null
    }

    fun parseDeepLinkUri(rawUri: String): SharedSourcePayload? = runCatching {
        val uri = URI(rawUri.trim())
        if (!uri.scheme.equals(DEEP_LINK_SCHEME, ignoreCase = true)) return null
        if (!uri.host.equals(DEEP_LINK_HOST, ignoreCase = true)) return null
        val params = uri.rawQuery.orEmpty().split("&").mapNotNull { pair ->
            val idx = pair.indexOf('=')
            if (idx <= 0) null else {
                val k = URLDecoder.decode(pair.substring(0, idx), "UTF-8")
                val v = URLDecoder.decode(pair.substring(idx + 1), "UTF-8")
                k to v
            }
        }.toMap()
        val url = params["url"]?.trim().orEmpty()
        if (!url.startsWith("http://", ignoreCase = true) && !url.startsWith("https://", ignoreCase = true)) {
            return null
        }
        SharedSourcePayload(
            name = params["name"]?.trim().orEmpty().ifBlank { "好友分享源" },
            url = url
        )
    }.getOrNull()

    fun generateSourceQrBitmap(name: String, url: String, size: Int = 520): Bitmap? =
        AppShareHelper.generateQrBitmap(buildDeepLink(name, url), size)

    fun writeShareableJsonFile(context: Context, name: String, rawJson: String): File {
        val dir = File(context.cacheDir, "share").apply { mkdirs() }
        val safeName = name.trim().ifBlank { "lamplit-source" }
            .replace(Regex("""[\\/:*?"<>|\s]+"""), "_")
            .take(40)
        val out = File(dir, "$safeName-掌灯源.json")
        out.writeText(rawJson, Charsets.UTF_8)
        return out
    }

    fun shareSourceUrl(context: Context, name: String, url: String, channel: ShareChannel): String {
        val text = buildShareText(name, url)
        return when (channel) {
            ShareChannel.WECHAT_FRIEND -> {
                val ok = AppShareHelper.launchTargetedText(context, text, "com.tencent.mm", "com.tencent.mm.ui.tools.ShareImgUI")
                if (ok) "已调起微信好友分享「$name」"
                else {
                    AppShareHelper.launchSystemChooser(context, text, null, "分享影视源")
                    "未检测到微信，已打开系统分享"
                }
            }
            ShareChannel.QQ_FRIEND -> {
                val ok = AppShareHelper.launchTargetedText(context, text, "com.tencent.mobileqq", "com.tencent.mobileqq.activity.JumpActivity") ||
                    AppShareHelper.launchTargetedText(context, text, "com.tencent.tim", null)
                if (ok) "已调起 QQ 好友分享「$name」"
                else {
                    AppShareHelper.launchSystemChooser(context, text, null, "分享影视源")
                    "未检测到 QQ，已打开系统分享"
                }
            }
            else -> {
                AppShareHelper.launchSystemChooser(context, text, null, "分享影视源")
                "已打开系统分享"
            }
        }
    }

    fun shareSourceJsonFile(context: Context, name: String, rawJson: String, channel: ShareChannel): String {
        val file = writeShareableJsonFile(context, name, rawJson)
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        val pm = context.packageManager
        fun buildJsonIntent(): Intent = Intent(Intent.ACTION_SEND).apply {
            type = "application/json"
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, "$name-掌灯源.json")
            clipData = ClipData.newRawUri("source", uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        val target = when (channel) {
            ShareChannel.WECHAT_FRIEND -> "com.tencent.mm" to "com.tencent.mm.ui.tools.ShareImgUI"
            ShareChannel.QQ_FRIEND -> "com.tencent.mobileqq" to "com.tencent.mobileqq.activity.JumpActivity"
            else -> null
        }
        if (target != null) {
            val comp = buildJsonIntent().apply { component = ComponentName(target.first, target.second) }
            if (comp.resolveActivity(pm) != null && runCatching { context.startActivity(comp) }.isSuccess) {
                return "已发送 JSON 源配置文件「$name」"
            }
            val pkgOnly = buildJsonIntent().apply { setPackage(target.first) }
            if (pkgOnly.resolveActivity(pm) != null && runCatching { context.startActivity(pkgOnly) }.isSuccess) {
                return "已发送 JSON 源配置文件「$name」"
            }
        }
        val chooser = Intent.createChooser(buildJsonIntent(), "发送影视源配置 (.json)").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { context.startActivity(chooser) }
        return "已打开系统分享发送 .json 源配置"
    }
}
