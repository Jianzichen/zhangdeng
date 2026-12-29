package com.reel.phone.share

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class SourceShareHelperTest {

    @Test
    fun `buildDeepLink and parseDeepLinkUri roundtrip chinese name and query url`() {
        val name = "王二小 4K 源"
        val url = "https://example.com/api/config.json?token=abc&v=2"
        val link = SourceShareHelper.buildDeepLink(name, url)
        val parsed = SourceShareHelper.parseDeepLinkUri(link)
        assertNotNull(parsed)
        assertEquals(name, parsed!!.name)
        assertEquals(url, parsed.url)
    }

    @Test
    fun `parseSharedSourceText extracts embedded deep link from multiline wechat message`() {
        val text = "朋友推荐你试试这个源：\n" + SourceShareHelper.buildShareText("家庭蓝光仓", "https://cdn.test.org/tv.json") + "\n快去导入吧！"
        val parsed = SourceShareHelper.parseSharedSourceText(text)
        assertNotNull(parsed)
        assertEquals("家庭蓝光仓", parsed!!.name)
        assertEquals("https://cdn.test.org/tv.json", parsed.url)
    }

    @Test
    fun `parseSharedSourceText supports plain formatted text without deep link`() {
        val raw = "【掌灯影视源】量子CMS\n源地址：https://cj.test.com/api.php"
        val parsed = SourceShareHelper.parseSharedSourceText(raw)
        assertNotNull(parsed)
        assertEquals("量子CMS", parsed!!.name)
        assertEquals("https://cj.test.com/api.php", parsed.url)
    }

    @Test
    fun `parseSharedSourceText rejects non http urls`() {
        assertNull(SourceShareHelper.parseSharedSourceText("zhangdeng://import-source?name=Bad&url=file%3A%2F%2F%2Fetc%2Fpasswd"))
        assertNull(SourceShareHelper.parseSharedSourceText("随便聊聊，今天天气不错"))
        assertNull(SourceShareHelper.parseSharedSourceText(""))
    }

    @Test
    fun `batch bundle deep link roundtrips multiple sources and ignores invalid urls`() {
        val entries = listOf(
            SharedSourcePayload("主源 4K", "https://example.com/main.json?v=1"),
            SharedSourcePayload("量子 CMS", "https://cj.test.org/api.php"),
            SharedSourcePayload("非法本地路径", "file:///etc/passwd")
        )
        val link = SourceShareHelper.buildBundleDeepLink(entries)
        val parsed = SourceShareHelper.parseBundleDeepLinkUri(link)
        assertNotNull(parsed)
        assertEquals(2, parsed!!.size)
        assertEquals("主源 4K", parsed[0].name)
        assertEquals("https://example.com/main.json?v=1", parsed[0].url)
        assertEquals("量子 CMS", parsed[1].name)
        assertEquals("https://cj.test.org/api.php", parsed[1].url)
    }

    @Test
    fun `parseSharedBundleText extracts embedded batch link from multiline chat message`() {
        val text = "给你打包好了：\n" + SourceShareHelper.buildBundleShareText(
            listOf(
                SharedSourcePayload("源A", "https://a.example.com/c.json"),
                SharedSourcePayload("源B", "https://b.example.com/c.json")
            )
        ) + "\n直接复制导入！"
        val parsed = SourceShareHelper.parseSharedBundleText(text)
        assertNotNull(parsed)
        assertEquals(2, parsed!!.size)
        assertEquals("源A", parsed[0].name)
        assertEquals("源B", parsed[1].name)
    }

    @Test
    fun `bundle json roundtrips mixed http and local rawJson sources`() {
        val entries = listOf(
            SharedSourceBundleEntry(name = "线上仓", url = "https://cdn.example.com/tv.json"),
            SharedSourceBundleEntry(name = "本地源", rawJson = """{"sites":[{"key":"k1","name":"s1"}]}""")
        )
        val raw = SourceShareHelper.buildBundleJson(entries, exportedAt = 123456L)
        val parsed = SourceShareHelper.parseSharedBundleJson(raw)
        assertNotNull(parsed)
        assertEquals(2, parsed!!.size)
        assertEquals("线上仓", parsed[0].name)
        assertEquals("https://cdn.example.com/tv.json", parsed[0].url)
        assertEquals("本地源", parsed[1].name)
        assertEquals("""{"sites":[{"key":"k1","name":"s1"}]}""", parsed[1].rawJson)
    }
}
