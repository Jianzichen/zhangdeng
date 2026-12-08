package com.reel.phone.update

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import javax.inject.Inject
import javax.inject.Singleton

data class AppUpdateInfo(
    val latestVersion: String,
    val downloadUrl: String,
    val releaseNotes: String = ""
)

@Singleton
class AppUpdateChecker @Inject constructor(
    private val okHttpClient: OkHttpClient
) {
    companion object {
        private const val REPO = "Jianzichen/zhangdeng"
        private const val API_LATEST_URL = "https://api.github.com/repos/$REPO/releases/latest"
        private const val WEB_LATEST_URL = "https://github.com/$REPO/releases/latest"
        const val RELEASES_PAGE_URL = "https://github.com/$REPO/releases"
    }

    /**
     * Resilient multi-strategy GitHub Releases update check:
     * 1) GitHub REST API (full release notes + exact APK asset URL)
     * 2) Fallback: github.com/releases/latest 302 Location redirect (zero API rate limit, tiny payload)
     *
     * Returns [AppUpdateInfo] if a newer version is available, or null if already up to date.
     */
    suspend fun checkLatest(currentVersion: String): Result<AppUpdateInfo?> = withContext(Dispatchers.IO) {
        val apiRes = runCatching { fetchFromGitHubApi(currentVersion) }
        if (apiRes.isSuccess) return@withContext apiRes

        val redirectRes = runCatching { fetchFromWebRedirect(currentVersion) }
        if (redirectRes.isSuccess) return@withContext redirectRes

        // Return the more informative failure reason
        Result.failure(apiRes.exceptionOrNull() ?: redirectRes.exceptionOrNull() ?: Exception("网络不可用"))
    }

    private fun fetchFromGitHubApi(currentVersion: String): AppUpdateInfo? {
        val req = Request.Builder()
            .url(API_LATEST_URL)
            .header("Accept", "application/vnd.github+json")
            .header("User-Agent", "Mozilla/5.0 (Linux; Android 14) zhangdeng/$currentVersion")
            .build()
        okHttpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) error("API HTTP ${resp.code}")
            val body = resp.body?.string().orEmpty()
            val obj = JSONObject(body)
            val tag = obj.optString("tag_name", "").trim()
            val htmlUrl = obj.optString("html_url", RELEASES_PAGE_URL)
            val notes = obj.optString("body", "").trim()
            var apkUrl = htmlUrl
            val assets = obj.optJSONArray("assets")
            if (assets != null) {
                for (i in 0 until assets.length()) {
                    val a = assets.optJSONObject(i) ?: continue
                    val name = a.optString("name", "")
                    if (!name.startsWith("zhangdeng-tv-", ignoreCase = true) &&
                        name.endsWith(".apk", ignoreCase = true)
                    ) {
                        val dl = a.optString("browser_download_url", "")
                        if (dl.isNotBlank()) {
                            apkUrl = dl
                            break
                        }
                    }
                }
            }
            return buildUpdateIfNewer(tag, apkUrl, notes, currentVersion)
        }
    }

    /**
     * Bypasses api.github.com 60/hr IP rate limits & API-only blocks by inspecting
     * the 302 Location header of github.com/.../releases/latest -> .../releases/tag/vX.Y.Z
     */
    private fun fetchFromWebRedirect(currentVersion: String): AppUpdateInfo? {
        val noRedirectClient = okHttpClient.newBuilder()
            .followRedirects(false)
            .followSslRedirects(false)
            .build()
        val req = Request.Builder()
            .url(WEB_LATEST_URL)
            .header("User-Agent", "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/126.0 Mobile Safari/537.36")
            .build()
        val resolvedUrl = noRedirectClient.newCall(req).execute().use { resp ->
            val loc = resp.header("Location")
            if (!loc.isNullOrBlank()) {
                loc
            } else if (resp.isSuccessful) {
                resp.request.url.toString()
            } else {
                error("Web HTTP ${resp.code}")
            }
        }
        val tag = Regex("/releases/tag/([^/?#]+)").find(resolvedUrl)?.groupValues?.getOrNull(1)?.trim().orEmpty()
        if (tag.isBlank()) error("未解析到最新版本号")
        val ver = tag.removePrefix("v").removePrefix("V")
        val directApkUrl = "https://github.com/$REPO/releases/download/$tag/zhangdeng-v$ver-release.apk"
        return buildUpdateIfNewer(
            tag = tag,
            apkUrl = directApkUrl,
            notes = "点击下方按钮直接下载最新版 v$ver 安装包。",
            currentVersion = currentVersion
        )
    }

    private fun buildUpdateIfNewer(
        tag: String,
        apkUrl: String,
        notes: String,
        currentVersion: String
    ): AppUpdateInfo? {
        val remoteVer = tag.removePrefix("v").removePrefix("V")
        if (remoteVer.isNotBlank() && compareVersions(remoteVer, currentVersion) > 0) {
            return AppUpdateInfo(
                latestVersion = remoteVer,
                downloadUrl = apkUrl,
                releaseNotes = notes.lines()
                    .filter { it.isNotBlank() }
                    .take(6)
                    .joinToString("\n")
            )
        }
        return null
    }

    private fun compareVersions(a: String, b: String): Int {
        val pa = a.split(".").map { it.takeWhile(Char::isDigit).toIntOrNull() ?: 0 }
        val pb = b.split(".").map { it.takeWhile(Char::isDigit).toIntOrNull() ?: 0 }
        val maxLen = maxOf(pa.size, pb.size)
        for (i in 0 until maxLen) {
            val va = pa.getOrElse(i) { 0 }
            val vb = pb.getOrElse(i) { 0 }
            if (va != vb) return va.compareTo(vb)
        }
        return 0
    }
}
