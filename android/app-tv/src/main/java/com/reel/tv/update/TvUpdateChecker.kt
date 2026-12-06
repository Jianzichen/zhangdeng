package com.reel.tv.update

import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File

data class TvReleaseInfo(
    val versionName: String,
    val downloadUrl: String,
    val releaseNotes: String
)

object TvUpdateChecker {
    private const val RELEASES_API = "https://api.github.com/repos/Jianzichen/zhangdeng/releases?per_page=15"

    fun parseLatestTvRelease(rawJson: String, currentVersionName: String): TvReleaseInfo? {
        val arr = runCatching { Json.parseToJsonElement(rawJson).jsonArray }.getOrNull() ?: return null
        for (el in arr) {
            val obj = el.jsonObject
            if (obj["draft"]?.jsonPrimitive?.booleanOrNull == true) continue
            if (obj["prerelease"]?.jsonPrimitive?.booleanOrNull == true) continue
            val assets = obj["assets"]?.jsonArray ?: continue
            val tvAsset = assets.firstOrNull { asset ->
                val name = asset.jsonObject["name"]?.jsonPrimitive?.content.orEmpty()
                name.startsWith("zhangdeng-tv-", ignoreCase = true) && name.endsWith(".apk", ignoreCase = true)
            }?.jsonObject ?: continue

            val url = tvAsset["browser_download_url"]?.jsonPrimitive?.content.orEmpty()
            if (url.isBlank()) continue
            val tag = obj["tag_name"]?.jsonPrimitive?.content.orEmpty()
                .removePrefix("tv-v")
                .removePrefix("v")
            if (isNewerVersion(tag, currentVersionName)) {
                return TvReleaseInfo(
                    versionName = tag,
                    downloadUrl = url,
                    releaseNotes = obj["body"]?.jsonPrimitive?.content.orEmpty()
                )
            }
            return null
        }
        return null
    }

    internal fun isNewerVersion(remote: String, current: String): Boolean {
        val rParts = remote.split('.').map { it.filter(Char::isDigit).toIntOrNull() ?: 0 }
        val cParts = current.split('.').map { it.filter(Char::isDigit).toIntOrNull() ?: 0 }
        val max = maxOf(rParts.size, cParts.size)
        for (i in 0 until max) {
            val r = rParts.getOrElse(i) { 0 }
            val c = cParts.getOrElse(i) { 0 }
            if (r != c) return r > c
        }
        return false
    }

    suspend fun checkUpdate(client: OkHttpClient, currentVersionName: String): Result<TvReleaseInfo?> =
        withContext(Dispatchers.IO) {
            runCatching {
                val req = Request.Builder()
                    .url(RELEASES_API)
                    .header("Accept", "application/vnd.github+json")
                    .build()
                client.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) error("HTTP ${resp.code}")
                    parseLatestTvRelease(resp.body?.string().orEmpty(), currentVersionName)
                }
            }
        }

    suspend fun downloadAndInstall(
        context: Context,
        client: OkHttpClient,
        release: TvReleaseInfo,
        onProgress: (Int) -> Unit
    ): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val dir = File(context.cacheDir, "updates").apply { mkdirs() }
            val apkFile = File(dir, "zhangdeng-tv-${release.versionName}.apk")
            client.newCall(Request.Builder().url(release.downloadUrl).build()).execute().use { resp ->
                if (!resp.isSuccessful) error("下载失败 HTTP ${resp.code}")
                val body = resp.body ?: error("空响应体")
                val total = body.contentLength()
                body.byteStream().use { input ->
                    apkFile.outputStream().use { out ->
                        val buf = ByteArray(16 * 1024)
                        var downloaded = 0L
                        while (true) {
                            val n = input.read(buf)
                            if (n <= 0) break
                            out.write(buf, 0, n)
                            downloaded += n
                            if (total > 0L) {
                                onProgress(((downloaded * 100) / total).toInt().coerceIn(0, 100))
                            }
                        }
                    }
                }
            }
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", apkFile)
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            context.startActivity(intent)
        }
    }
}
