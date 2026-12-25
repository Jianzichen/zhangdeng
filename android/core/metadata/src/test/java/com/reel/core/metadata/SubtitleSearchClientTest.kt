package com.reel.core.metadata

import org.junit.Assert.assertEquals
import org.junit.Test
import java.nio.charset.Charset

class SubtitleSearchClientTest {

    @Test
    fun shiftsPositiveAndNegativeTimestampsAndClampsAtZero() {
        val srt = """
            1
            00:00:01,000 --> 00:00:03,500
            你好世界
        """.trimIndent()

        val plus = SubtitleSearchClient.shiftSrtOrVttTimestamps(srt, 1500L)
        assertEquals(true, plus.contains("00:00:02,500 --> 00:00:05,000"))

        val minus = SubtitleSearchClient.shiftSrtOrVttTimestamps(srt, -2000L)
        assertEquals(true, minus.contains("00:00:00,000 --> 00:00:01,500"))
    }

    @Test
    fun decodesUtf8BomAndGb18030Correctly() {
        val utf8Bom = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) + "中文字幕".toByteArray(Charsets.UTF_8)
        assertEquals("中文字幕", SubtitleSearchClient.decodeBytesAuto(utf8Bom))

        val gb = "你好掌灯".toByteArray(Charset.forName("GB18030"))
        assertEquals("你好掌灯", SubtitleSearchClient.decodeBytesAuto(gb))
    }

    @Test
    fun cleansGamblingAndUrlAdCuesFromSrtAndAssWithoutTouchingNormalDialogue() {
        val srt = """
            1
            00:00:01,000 --> 00:00:03,000
            我打算下周去澳门玩两天

            2
            00:00:04,000 --> 00:00:09,000
            澳门威尼斯人官方直营 首存送彩金 最新网址: https://bet99.vip

            3
            00:00:10,000 --> 00:00:12,000
            他昨天买了一张彩票

            4
            00:00:13,000 --> 00:00:18,000
            加微信 abc123 领取棋牌娱乐体验金
        """.trimIndent()
        val cleanedSrt = SubtitleSearchClient.cleanAdSubtitleCues(srt)
        assertEquals(true, cleanedSrt.contains("我打算下周去澳门玩两天"))
        assertEquals(true, cleanedSrt.contains("他昨天买了一张彩票"))
        assertEquals(false, cleanedSrt.contains("威尼斯人"))
        assertEquals(false, cleanedSrt.contains("bet99.vip"))
        assertEquals(false, cleanedSrt.contains("棋牌娱乐"))

        val ass = """
            [Script Info]
            Title: Test
            [Events]
            Format: Layer, Start, End, Style, Name, MarginL, MarginR, MarginV, Effect, Text
            Dialogue: 0,0:00:01.00,0:00:04.00,Default,,0,0,0,,晚上一起看电影吧
            Dialogue: 0,0:00:05.00,0:00:12.00,Top,,0,0,0,,{\an8}澳门新葡京真人荷官在线发牌 永久域名 www.qipai88.cc
            Dialogue: 0,0:00:15.00,0:00:18.00,Default,,0,0,0,,好的，不见不散
        """.trimIndent()
        val cleanedAss = SubtitleSearchClient.cleanAdSubtitleCues(ass)
        assertEquals(true, cleanedAss.contains("[Script Info]"))
        assertEquals(true, cleanedAss.contains("晚上一起看电影吧"))
        assertEquals(true, cleanedAss.contains("好的，不见不散"))
        assertEquals(false, cleanedAss.contains("新葡京"))
        assertEquals(false, cleanedAss.contains("qipai88.cc"))
    }
}
