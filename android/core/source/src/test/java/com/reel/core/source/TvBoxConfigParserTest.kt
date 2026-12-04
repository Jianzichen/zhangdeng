package com.reel.core.source

import com.reel.core.model.ParsedConfig
import com.reel.core.source.config.TvBoxConfigParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TvBoxConfigParserTest {

    @Test
    fun parse_handlesCommentsTrailingCommasAndBom() {
        val raw = "\uFEFF{\n" +
            "  // 顶部注释\n" +
            "  \"spider\": \"https://example.com/spider.jar\",\n" +
            "  /* 块注释 */\n" +
            "  \"sites\": [\n" +
            "    {\"key\": \"lz\", \"name\": \"量子资源\", \"type\": 1, \"api\": \"https://cj.lziapi.com/api.php/provide/vod/\",},\n" +
            "  ],\n" +
            "  \"lives\": [{\"name\": \"IPTV\", \"url\": \"https://example.com/live.m3u\", \"epg\": \"https://example.com/epg.xml\"}],\n" +
            "}"
        val parsed = TvBoxConfigParser.parse(raw, "https://example.com/main.json", "我的主配置")
        assertTrue(parsed is ParsedConfig.SingleRepo)
        val cfg = (parsed as ParsedConfig.SingleRepo).config
        assertEquals(1, cfg.sites.size)
        assertEquals("量子资源", cfg.sites[0].name)
        assertEquals(1, cfg.lives.size)
        assertEquals("https://example.com/epg.xml", cfg.lives[0].epgUrl)
    }

    @Test
    fun parse_detectsMultiRepoFormat() {
        val raw = """{"urls":[{"name":"主仓","url":"https://a.com/1.json"},{"name":"备用","url":"https://b.com/2.json"}]}"""
        val parsed = TvBoxConfigParser.parse(raw, "https://multi.com/dc.json")
        assertTrue(parsed is ParsedConfig.MultiRepo)
        assertEquals(2, (parsed as ParsedConfig.MultiRepo).repos.size)
    }
}
