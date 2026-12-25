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
}
