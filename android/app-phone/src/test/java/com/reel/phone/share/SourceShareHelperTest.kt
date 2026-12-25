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
}
