package com.reel.phone.share

import android.content.ClipData
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import androidx.core.content.FileProvider
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.Base64

data class SharedSourcePayload(
    val name: String,
    val url: String
)

@Serializable
data class SharedSourceBundleEntry(
    val name: String,
    val url: String = "",
    val rawJson: String = ""
)

@Serializable
data class SharedSourceBundle(
    val lamplitSourceBundle: Int = 1,
    val exportedAt: Long = 0L,
    val sources: List<SharedSourceBundleEntry> = emptyList()
)

object SourceShareHelper {
    const val DEEP_LINK_SCHEME = "zhangdeng"
    const val DEEP_LINK_HOST = "import-source"
    const val BUNDLE_DEEP_LINK_HOST = "import-bundle"
    private const val MAX_QR_PAYLOAD_LENGTH = 1800

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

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
        val params = parseQueryParams(uri.rawQuery.orEmpty())
        val url = params["url"]?.trim().orEmpty()
        if (!isHttpUrl(url)) {
            return null
        }
        SharedSourcePayload(
            name = params["name"]?.trim().orEmpty().ifBlank { "好友分享源" },
            url = url
        )
    }.getOrNull()

    fun buildBundleDeepLink(entries: List<SharedSourcePayload>): String {
        val valid = entries
            .map { SharedSourceBundleEntry(name = it.name.trim().ifBlank { "好友分享源" }, url = it.url.trim()) }
            .filter { isHttpUrl(it.url) }
        val compact = json.encodeToString(valid)
        val encoded = Base64.getUrlEncoder().withoutPadding()
            .encodeToString(compact.toByteArray(StandardCharsets.UTF_8))
        return "$DEEP_LINK_SCHEME://$BUNDLE_DEEP_LINK_HOST?data=$encoded"
    }

    fun buildBundleShareText(entries: List<SharedSourcePayload>): String {
        val valid = entries.filter { isHttpUrl(it.url.trim()) }
        val link = buildBundleDeepLink(valid)
        return buildString {
            appendLine("【掌灯影视源合集 · 共 ${valid.size} 个】")
            valid.forEachIndexed { idx, s ->
                appendLine("${idx + 1}. ${s.name.trim().ifBlank { "源${idx + 1}" }}")
            }
            appendLine("一键批量导入：$link")
            append("（复制整段文字打开「掌灯」App，进入影视源页即可一键导入全部）")
        }
    }

    fun parseBundleDeepLinkUri(rawUri: String): List<SharedSourceBundleEntry>? = runCatching {
        val uri = URI(rawUri.trim())
        if (!uri.scheme.equals(DEEP_LINK_SCHEME, ignoreCase = true)) return null
        if (!uri.host.equals(BUNDLE_DEEP_LINK_HOST, ignoreCase = true)) return null
        val encoded = parseQueryParams(uri.rawQuery.orEmpty())["data"]?.trim().orEmpty()
        if (encoded.isBlank()) return null
        val jsonStr = String(Base64.getUrlDecoder().decode(encoded), StandardCharsets.UTF_8)
        val items = json.decodeFromString<List<SharedSourceBundleEntry>>(jsonStr)
        items.filter { isHttpUrl(it.url) }.map {
            it.copy(name = it.name.trim().ifBlank { "好友分享源" }, url = it.url.trim(), rawJson = "")
        }.takeIf { it.isNotEmpty() }
    }.getOrNull()

    fun buildBundleJson(entries: List<SharedSourceBundleEntry>, exportedAt: Long = System.currentTimeMillis()): String {
        val cleaned = entries.filter { isHttpUrl(it.url) || it.rawJson.isNotBlank() }
        return json.encodeToString(
            SharedSourceBundle(
                lamplitSourceBundle = 1,
                exportedAt = exportedAt,
                sources = cleaned
            )
        )
    }

    fun parseSharedBundleJson(raw: String): List<SharedSourceBundleEntry>? = runCatching {
        val trimmed = raw.trim()
        if (!trimmed.contains("\"lamplitSourceBundle\"")) return null
        val bundle = json.decodeFromString<SharedSourceBundle>(trimmed)
        bundle.sources
            .filter { isHttpUrl(it.url) || it.rawJson.isNotBlank() }
            .map { it.copy(name = it.name.trim().ifBlank { "好友分享源" }, url = it.url.trim()) }
            .takeIf { it.isNotEmpty() }
    }.getOrNull()

    fun parseSharedBundleText(raw: String): List<SharedSourceBundleEntry>? {
        val trimmed = raw.trim()
        if (trimmed.isBlank()) return null
        val dlMatch = Regex("""zhangdeng://import-bundle\?[^\s\n\r]+""").find(trimmed)?.value
        if (dlMatch != null) {
            parseBundleDeepLinkUri(dlMatch)?.let { return it }
        }
        return parseSharedBundleJson(trimmed)
    }

    fun generateSourceQrBitmap(name: String, url: String, size: Int = 520): Bitmap? =
        AppShareHelper.generateQrBitmap(buildDeepLink(name, url), size)

    fun generateBundleQrBitmap(entries: List<SharedSourcePayload>, size: Int = 520): Bitmap? {
        val valid = entries.filter { isHttpUrl(it.url.trim()) }
        if (valid.isEmpty()) return null
        val link = buildBundleDeepLink(valid)
        if (link.length > MAX_QR_PAYLOAD_LENGTH) return null
        return AppShareHelper.generateQrBitmap(link, size)
    }

    fun writeShareableJsonFile(context: Context, name: String, rawJson: String): File {
        val dir = File(context.cacheDir, "share").apply { mkdirs() }
        val safeName = name.trim().ifBlank { "lamplit-source" }
            .replace(Regex("""[\\/:*?"<>|\s]+"""), "_")
            .take(40)
        val out = File(dir, "$safeName-掌灯源.json")
        out.writeText(rawJson, Charsets.UTF_8)
        return out
    }

    fun writeShareableBundleFile(context: Context, entries: List<SharedSourceBundleEntry>): File {
        val dir = File(context.cacheDir, "share").apply { mkdirs() }
        val count = entries.count { isHttpUrl(it.url) || it.rawJson.isNotBlank() }
        val out = File(dir, "掌灯全量影视源-${count}个.json")
        out.writeText(buildBundleJson(entries), Charsets.UTF_8)
        return out
    }

    fun shareSourceUrl(context: Context, name: String, url: String, channel: ShareChannel): String {
        val text = buildShareText(name, url)
        return sharePlainText(context, text, channel, "分享影视源", "「$name」")
    }

    fun shareBundleText(context: Context, entries: List<SharedSourcePayload>, channel: ShareChannel): String {
        val valid = entries.filter { isHttpUrl(it.url.trim()) }
        val text = buildBundleShareText(valid)
        return sharePlainText(context, text, channel, "批量分享影视源", "${valid.size} 个影视源")
    }

    fun shareSourceJsonFile(context: Context, name: String, rawJson: String, channel: ShareChannel): String {
        val file = writeShareableJsonFile(context, name, rawJson)
        return shareJsonFile(context, file, "$name-掌灯源.json", channel, "发送影视源配置 (.json)", "已发送 JSON 源配置文件「$name」")
    }

    fun shareBundleJsonFile(context: Context, entries: List<SharedSourceBundleEntry>, channel: ShareChannel): String {
        val file = writeShareableBundleFile(context, entries)
        val count = entries.count { isHttpUrl(it.url) || it.rawJson.isNotBlank() }
        return shareJsonFile(context, file, file.name, channel, "发送全量影视源合集 (.json)", "已发送全量影视源合集（$count 个）")
    }

    private fun sharePlainText(
        context: Context,
        text: String,
        channel: ShareChannel,
        chooserTitle: String,
        label: String
    ): String = when (channel) {
        ShareChannel.WECHAT_FRIEND -> {
            val ok = AppShareHelper.launchTargetedText(context, text, "com.tencent.mm", "com.tencent.mm.ui.tools.ShareImgUI")
            if (ok) "已调起微信好友分享$label"
            else {
                AppShareHelper.launchSystemChooser(context, text, null, chooserTitle)
                "未检测到微信，已打开系统分享"
            }
        }
        ShareChannel.QQ_FRIEND -> {
            val ok = AppShareHelper.launchTargetedText(context, text, "com.tencent.mobileqq", "com.tencent.mobileqq.activity.JumpActivity") ||
                AppShareHelper.launchTargetedText(context, text, "com.tencent.tim", null)
            if (ok) "已调起 QQ 好友分享$label"
            else {
                AppShareHelper.launchSystemChooser(context, text, null, chooserTitle)
                "未检测到 QQ，已打开系统分享"
            }
        }
        else -> {
            AppShareHelper.launchSystemChooser(context, text, null, chooserTitle)
            "已打开系统分享"
        }
    }

    private fun shareJsonFile(
        context: Context,
        file: File,
        subject: String,
        channel: ShareChannel,
        chooserTitle: String,
        successMsg: String
    ): String {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        val pm = context.packageManager
        fun buildJsonIntent(): Intent = Intent(Intent.ACTION_SEND).apply {
            type = "application/json"
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, subject)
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
                return successMsg
            }
            val pkgOnly = buildJsonIntent().apply { setPackage(target.first) }
            if (pkgOnly.resolveActivity(pm) != null && runCatching { context.startActivity(pkgOnly) }.isSuccess) {
                return successMsg
            }
        }
        val chooser = Intent.createChooser(buildJsonIntent(), chooserTitle).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { context.startActivity(chooser) }
        return "已打开系统分享发送 .json 文件"
    }

    private fun parseQueryParams(rawQuery: String): Map<String, String> =
        rawQuery.split("&").mapNotNull { pair ->
            val idx = pair.indexOf('=')
            if (idx <= 0) null else {
                val k = URLDecoder.decode(pair.substring(0, idx), "UTF-8")
                val v = URLDecoder.decode(pair.substring(idx + 1), "UTF-8")
                k to v
            }
        }.toMap()

    private fun isHttpUrl(url: String): Boolean =
        url.startsWith("http://", ignoreCase = true) || url.startsWith("https://", ignoreCase = true)
}
