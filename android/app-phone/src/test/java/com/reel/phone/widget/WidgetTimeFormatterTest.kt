package com.reel.phone.widget

import org.junit.Assert.assertEquals
import org.junit.Test

class WidgetTimeFormatterTest {

    @Test
    fun formatRemainingHandlesAlmostDone() {
        assertEquals(
            "第08集 · 即将看完",
            WidgetTimeFormatter.formatRemaining("第08集", positionMs = 59 * 60_000L, durationMs = 60 * 60_000L)
        )
    }

    @Test
    fun formatRemainingHandlesMinutesNormalAndCompact() {
        assertEquals(
            "第02集 · 剩 29 分钟",
            WidgetTimeFormatter.formatRemaining("第02集", positionMs = 11 * 60_000L, durationMs = 40 * 60_000L)
        )
        assertEquals(
            "第02集 · 剩29分",
            WidgetTimeFormatter.formatRemaining("第02集", positionMs = 11 * 60_000L, durationMs = 40 * 60_000L, compact = true)
        )
    }

    @Test
    fun formatRemainingHandlesOverOneHour() {
        assertEquals(
            "剩 1小时25分",
            WidgetTimeFormatter.formatRemaining("", positionMs = 10 * 60_000L, durationMs = 95 * 60_000L)
        )
        assertEquals(
            "剩1h25m",
            WidgetTimeFormatter.formatRemaining("", positionMs = 10 * 60_000L, durationMs = 95 * 60_000L, compact = true)
        )
    }

    @Test
    fun formatRemainingFallsBackWhenDurationUnknown() {
        assertEquals("看到 第05集", WidgetTimeFormatter.formatRemaining("第05集", 10_000L, 0L))
        assertEquals("继续观看", WidgetTimeFormatter.formatRemaining("", 0L, 0L))
    }

    @Test
    fun progressPercentClampsCorrectly() {
        assertEquals(0, WidgetTimeFormatter.progressPercent(1000L, 0L))
        assertEquals(50, WidgetTimeFormatter.progressPercent(30_000L, 60_000L))
        assertEquals(100, WidgetTimeFormatter.progressPercent(90_000L, 60_000L))
    }
}
