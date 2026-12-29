package com.reel.phone.update

import android.content.Context
import com.reel.core.data.update.MultiSourceApkDownloader
import com.reel.core.database.prefs.ReelPreferences
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.MediaType
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okio.BufferedSink
import org.json.JSONObject
import java.io.File
import java.net.Proxy
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

data class TvRemoteRelease(
    val versionName: String,
    val downloadUrl: String,
    val releaseNotes: String = "",
    val sha256: String? = null,
    val githubDownloadUrl: String? = null,
    val mirrors: List<String> = emptyList()
)

@Singleton
class TvApkPushManager @Inject constructor(
    @ApplicationContext private val context: Context,
    private val okHttpClient: OkHttpClient,
    private val prefs: ReelPreferences
) {
    companion object {
        const val TV_PACKAGE_NAME = "com.reel.tv"
        private const val REPO = "Jianzichen/zhangdeng"
        internal const val PRIMARY_VERSION_URL = "https://dl.chenzijian.cn/zhangdeng/version.json"
        private const val API_RELEASES_URL = "https://api.github.com/repos/$REPO/releases?per_page=15"

        internal fun parsePrimaryTvReleaseJson(rawJson: String): TvRemoteRelease? {
            val root = runCatching { Json.parseToJsonElement(rawJson).jsonObject }.getOrNull() ?: return null
            val tvNode = root["tv"]?.let { runCatching { it.jsonObject }.getOrNull() } ?: root
            val tag = tvNode.optStr("tag")
            val ver = tvNode.optStr("versionName").ifBlank { tag }
            val dlUrl = tvNode.optStr("downloadUrl")
            val notes = tvNode.optStr("notes")
            val sha256 = tvNode.optStr("sha256").takeIf(String::isNotBlank)
            val mirrors = parseMirrors(tvNode["mirrors"] ?: root["mirrors"])
            if (ver.isBlank() || dlUrl.isBlank()) return null
            val isTvRelease = root.containsKey("tv") ||
                tag.startsWith("tv-", ignoreCase = true) ||
                dlUrl.contains("zhangdeng-tv-", ignoreCase = true)
            if (!isTvRelease) return null
            val cleanVer = ver.removePrefix("tv-v").removePrefix("v").removePrefix("V")
            val effectiveTag = tag.ifBlank { "tv-v$cleanVer" }
            val ghFallback = tvNode.optStr("githubDownloadUrl").ifBlank {
                "https://github.com/$REPO/releases/download/$effectiveTag/zhangdeng-tv-v$cleanVer-release.apk"
            }
            return TvRemoteRelease(
                versionName = cleanVer,
                downloadUrl = dlUrl,
                releaseNotes = notes,
                sha256 = sha256,
                githubDownloadUrl = ghFallback,
                mirrors = mirrors
            )
        }

        internal fun parseGitHubTvRelease(rawJson: String): TvRemoteRelease? {
            val arr = runCatching { Json.parseToJsonElement(rawJson).jsonArray }.getOrNull() ?: return null
            for (el in arr) {
                val obj = runCatching { el.jsonObject }.getOrNull() ?: continue
                if (obj["draft"]?.let { runCatching { it.jsonPrimitive.booleanOrNull }.getOrNull() } == true) continue
                if (obj["prerelease"]?.let { runCatching { it.jsonPrimitive.booleanOrNull }.getOrNull() } == true) continue
                val assets = runCatching { obj["assets"]?.jsonArray }.getOrNull() ?: continue
                for (assetEl in assets) {
                    val a = runCatching { assetEl.jsonObject }.getOrNull() ?: continue
                    val name = a.optStr("name")
                    if (name.startsWith("zhangdeng-tv-", ignoreCase = true) &&
                        name.endsWith(".apk", ignoreCase = true)
                    ) {
                        val dl = a.optStr("browser_download_url")
                        if (dl.isNotBlank()) {
                            val ver = obj.optStr("tag_name")
                                .removePrefix("tv-v")
                                .removePrefix("v")
                                .removePrefix("V")
                                .trim()
                            return TvRemoteRelease(
                                versionName = ver.ifBlank { "latest" },
                                downloadUrl = dl,
                                releaseNotes = obj.optStr("body"),
                                githubDownloadUrl = dl
                            )
                        }
                    }
                }
            }
            return null
        }

        private fun JsonObject.optStr(key: String): String =
            this[key]?.let { runCatching { it.jsonPrimitive.content }.getOrNull() }?.trim().orEmpty()

        private fun parseMirrors(el: kotlinx.serialization.json.JsonElement?): List<String> {
            val arr: JsonArray = runCatching { el?.jsonArray }.getOrNull() ?: return emptyList()
            return arr.mapNotNull { item ->
                runCatching { item.jsonPrimitive.content.trim() }.getOrNull()
                    ?.takeIf { it.startsWith("http://") || it.startsWith("https://") }
            }.distinct()
        }

        internal fun isLegacyUnsupportedPushResponse(httpCode: Int, rawBody: String): Boolean =
            httpCode == 404 || httpCode == 413 || rawBody.contains("5MB", ignoreCase = true)

        internal fun formatPushError(tvBaseUrl: String, err: Throwable): String {
            val hostPort = tvBaseUrl.trim()
                .removePrefix("http://")
                .removePrefix("https://")
                .substringBefore("/")
                .ifBlank { tvBaseUrl.trim() }
            val raw = err.message.orEmpty()
            return when {
                err is java.net.ConnectException ||
                    raw.contains("Failed to connect", ignoreCase = true) ||
                    raw.contains("Connection refused", ignoreCase = true) ->
                    "无法连接电视（$hostPort）：请确认电视已打开掌灯 TV；若电视尚未升级到新版，请先在电视首页点右上角「扫码」启动接收服务，再点「重推已下载包」"
                err is java.net.SocketTimeoutException ||
                    raw.contains("timeout", ignoreCase = true) ->
                    "连接电视超时（$hostPort）：请确认手机与电视在同一 Wi-Fi，且未开启 VPN 或访客网络隔离"
                err is java.net.UnknownHostException ||
                    err is java.net.NoRouteToHostException ||
                    raw.contains("unreachable", ignoreCase = true) ->
                    "无法访问电视地址（$hostPort）：电视 IP 可能已变更，请到「控制台」重新扫码连接"
                else -> raw.takeIf(String::isNotBlank) ?: "推送失败，请检查局域网连接"
            }
        }
    }

    private val lanUploadClient: OkHttpClient by lazy {
        okHttpClient.newBuilder()
            .proxy(Proxy.NO_PROXY)
            .connectTimeout(5, TimeUnit.SECONDS)
            .writeTimeout(90, TimeUnit.SECONDS)
            .readTimeout(90, TimeUnit.SECONDS)
            .build()
    }

    suspend fun fetchLatestTvRelease(): Result<TvRemoteRelease> = withContext(Dispatchers.IO) {
        val primary = runCatching {
            val fast = okHttpClient.newBuilder()
                .connectTimeout(5, TimeUnit.SECONDS)
                .readTimeout(5, TimeUnit.SECONDS)
                .callTimeout(5, TimeUnit.SECONDS)
                .followRedirects(true)
                .followSslRedirects(true)
                .build()
            val req = Request.Builder()
                .url(PRIMARY_VERSION_URL)
                .header("Accept", "application/json")
                .header("User-Agent", "Mozilla/5.0 (Linux; Android 14) zhangdeng-tv-pusher")
                .build()
            fast.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) error("Worker HTTP ${resp.code}")
                parsePrimaryTvReleaseJson(resp.body?.string().orEmpty()) ?: error("Worker 未返回 TV 安装包信息")
            }
        }
        if (primary.isSuccess) {
            primary.getOrNull()?.mirrors?.takeIf { it.isNotEmpty() }?.let {
                prefs.saveRemoteUpdateMirrors(it)
            }
            return@withContext primary
        }

        runCatching {
            val req = Request.Builder()
                .url(API_RELEASES_URL)
                .header("Accept", "application/vnd.github+json")
                .header("User-Agent", "Mozilla/5.0 (Linux; Android 14) zhangdeng-tv-pusher")
                .build()
            okHttpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) error("GitHub API HTTP ${resp.code}")
                parseGitHubTvRelease(resp.body?.string().orEmpty()) ?: error("未找到可用的 TV 版安装包")
            }
        }
    }

    suspend fun downloadTvApk(
        release: TvRemoteRelease,
        onProgress: (Int) -> Unit
    ): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            val dir = File(context.cacheDir, "tv_updates").apply { mkdirs() }
            val safeVer = release.versionName.replace(Regex("[^0-9A-Za-z._-]"), "_")
            val dest = File(dir, "zhangdeng-tv-v$safeVer-release.apk")
            val tmp = File(dir, "zhangdeng-tv-v$safeVer.tmp")
            val effectiveMirrors = release.mirrors.ifEmpty { prefs.getRemoteUpdateMirrors() }
            val candidates = MultiSourceApkDownloader.buildCandidateUrls(
                primaryDownloadUrl = release.downloadUrl,
                githubDownloadUrl = release.githubDownloadUrl,
                remoteMirrors = effectiveMirrors
            )
            MultiSourceApkDownloader.downloadAndVerifyForPackage(
                context = context,
                okHttpClient = okHttpClient,
                candidateUrls = candidates,
                destApkFile = dest,
                tmpFile = tmp,
                userAgent = "Mozilla/5.0 (Linux; Android 14) zhangdeng-tv-pusher",
                expectedPackageName = TV_PACKAGE_NAME,
                verifySameSignerAsSelf = true,
                expectedSha256 = release.sha256,
                minFileBytes = 1_000_000L,
                estimatedFallbackBytes = 13_000_000L,
                onProgress = onProgress
            )
            dest
        }
    }

    suspend fun copyAndVerifyLocalTvApk(uri: android.net.Uri): Result<File> = withContext(Dispatchers.IO) {
        val dir = File(context.cacheDir, "tv_updates").apply { mkdirs() }
        val dest = File(dir, "picked-tv.apk")
        runCatching {
            val stream = context.contentResolver.openInputStream(uri)
                ?: error("所选文件不是有效的安装包或读取失败")
            stream.use { input ->
                dest.outputStream().use { out -> input.copyTo(out) }
            }
            if (!dest.exists() || dest.length() < 500_000L) {
                error("所选文件不是有效的安装包或读取失败")
            }
            MultiSourceApkDownloader.verifyApkIntegrityForPackage(
                context = context,
                apkFile = dest,
                expectedPackageName = TV_PACKAGE_NAME,
                verifySameSignerAsSelf = true,
                expectedSha256 = null
            )
            dest
        }.onFailure {
            runCatching { dest.delete() }
        }
    }

    suspend fun pushApkToTv(
        tvBaseUrl: String,
        apkFile: File,
        onProgress: (Int) -> Unit
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            require(apkFile.exists() && apkFile.length() >= 500_000L) { "安装包文件无效或过小" }
            val sha256 = MultiSourceApkDownloader.computeFileSha256(apkFile)
            val totalLen = apkFile.length()
            val cleanBase = tvBaseUrl.trim().trimEnd('/')
            val body = object : RequestBody() {
                override fun contentType(): MediaType = "application/vnd.android.package-archive".toMediaType()
                override fun contentLength(): Long = totalLen
                override fun writeTo(sink: BufferedSink) {
                    var sent = 0L
                    var lastPct = -1
                    apkFile.inputStream().use { input ->
                        val buf = ByteArray(32 * 1024)
                        while (true) {
                            val n = input.read(buf)
                            if (n <= 0) break
                            sink.write(buf, 0, n)
                            sent += n
                            val pct = ((sent * 100L) / totalLen).toInt().coerceIn(0, 100)
                            if (pct != lastPct) {
                                lastPct = pct
                                onProgress(pct)
                            }
                        }
                    }
                }
            }
            val req = Request.Builder()
                .url("$cleanBase/api/apk/install")
                .header("X-Apk-Sha256", sha256)
                .header("X-Apk-Filename", apkFile.name)
                .post(body)
                .build()
            lanUploadClient.newCall(req).execute().use { resp ->
                val raw = resp.body?.string().orEmpty()
                if (!resp.isSuccessful && isLegacyUnsupportedPushResponse(resp.code, raw)) {
                    throw IllegalStateException("电视端当前版本过旧（≤ v0.2.1），暂不支持手机推送安装，请先在电视「设置 → 检查更新」升级一次")
                }
                val json = runCatching { JSONObject(raw) }.getOrNull()
                if (!resp.isSuccessful || json?.optBoolean("ok", false) != true) {
                    throw IllegalStateException(json?.optString("error")?.ifBlank { "HTTP ${resp.code}" } ?: "推送失败（HTTP ${resp.code}）")
                }
                json.optString("message").ifBlank { "已推送到电视并调起安装界面" }
            }
        }.recoverCatching { err ->
            throw IllegalStateException(formatPushError(tvBaseUrl, err), err)
        }
    }
}
