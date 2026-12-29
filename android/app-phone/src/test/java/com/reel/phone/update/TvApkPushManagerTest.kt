package com.reel.phone.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException

class TvApkPushManagerTest {

    @Test
    fun `parsePrimaryTvReleaseJson reads nested tv node`() {
        val json = """
            {
              "tag": "v0.3.1",
              "versionName": "0.3.1",
              "downloadUrl": "https://dl.example.com/zhangdeng-v0.3.1-release.apk",
              "tv": {
                "tag": "tv-v0.2.1",
                "versionName": "0.2.1",
                "downloadUrl": "https://dl.example.com/zhangdeng-tv-v0.2.1-release.apk",
                "notes": "修复左菜单右键",
                "sha256": "abc123"
              },
              "mirrors": ["https://mirror.example.com/"]
            }
        """.trimIndent()
        val rel = TvApkPushManager.parsePrimaryTvReleaseJson(json)
        assertNotNull(rel)
        assertEquals("0.2.1", rel!!.versionName)
        assertEquals("https://dl.example.com/zhangdeng-tv-v0.2.1-release.apk", rel.downloadUrl)
        assertEquals("修复左菜单右键", rel.releaseNotes)
        assertEquals("abc123", rel.sha256)
        assertEquals(listOf("https://mirror.example.com/"), rel.mirrors)
    }

    @Test
    fun `parsePrimaryTvReleaseJson rejects phone-only json`() {
        val json = """
            {
              "tag": "v0.3.1",
              "versionName": "0.3.1",
              "downloadUrl": "https://dl.example.com/zhangdeng-v0.3.1-release.apk"
            }
        """.trimIndent()
        assertNull(TvApkPushManager.parsePrimaryTvReleaseJson(json))
    }

    @Test
    fun `parseGitHubTvRelease skips phone apk and drafts`() {
        val json = """
            [
              {
                "tag_name": "tv-v0.2.2",
                "draft": true,
                "prerelease": false,
                "assets": [{"name": "zhangdeng-tv-v0.2.2-release.apk", "browser_download_url": "https://gh/draft.apk"}]
              },
              {
                "tag_name": "v0.3.1",
                "draft": false,
                "prerelease": false,
                "assets": [{"name": "zhangdeng-v0.3.1-release.apk", "browser_download_url": "https://gh/phone.apk"}]
              },
              {
                "tag_name": "tv-v0.2.1",
                "draft": false,
                "prerelease": false,
                "body": "TV更新说明",
                "assets": [{"name": "zhangdeng-tv-v0.2.1-release.apk", "browser_download_url": "https://gh/tv.apk"}]
              }
            ]
        """.trimIndent()
        val rel = TvApkPushManager.parseGitHubTvRelease(json)
        assertNotNull(rel)
        assertEquals("0.2.1", rel!!.versionName)
        assertEquals("https://gh/tv.apk", rel.downloadUrl)
        assertEquals("TV更新说明", rel.releaseNotes)
    }

    @Test
    fun `formatPushError translates network exceptions to actionable Chinese`() {
        val url = "http://192.168.100.27:9978"

        val connMsg = TvApkPushManager.formatPushError(url, ConnectException("Failed to connect to /192.168.100.27:9978"))
        assertTrue(connMsg.contains("192.168.100.27:9978"))
        assertTrue(connMsg.contains("扫码"))
        assertFalse(connMsg.contains("Failed to connect"))

        val timeoutMsg = TvApkPushManager.formatPushError(url, SocketTimeoutException("connect timed out"))
        assertTrue(timeoutMsg.contains("192.168.100.27:9978"))
        assertTrue(timeoutMsg.contains("超时"))

        val hostMsg = TvApkPushManager.formatPushError(url, UnknownHostException("Unable to resolve host"))
        assertTrue(hostMsg.contains("192.168.100.27:9978"))
        assertTrue(hostMsg.contains("IP"))
    }

    @Test
    fun `isLegacyUnsupportedPushResponse detects old TV endpoints`() {
        assertTrue(TvApkPushManager.isLegacyUnsupportedPushResponse(404, "not found"))
        assertTrue(TvApkPushManager.isLegacyUnsupportedPushResponse(413, "payload too large"))
        assertTrue(TvApkPushManager.isLegacyUnsupportedPushResponse(400, """{"ok":false,"error":"上传内容超过 5MB 上限"}"""))
        assertFalse(TvApkPushManager.isLegacyUnsupportedPushResponse(400, """{"ok":false,"error":"安装包校验失败"}"""))
    }
}
