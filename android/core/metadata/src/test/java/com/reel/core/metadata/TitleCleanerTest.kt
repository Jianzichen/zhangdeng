package com.reel.core.metadata

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TitleCleanerTest {

    @Test
    fun clean_stripsQualityTagsYearAndSeason() {
        val a = TitleCleaner.clean("花样年华 4K修复版 (2000)")
        assertEquals("花样年华", a.title)
        assertEquals(2000, a.year)
        assertNull(a.season)

        val b = TitleCleaner.clean("繁花 第一季 更新至08")
        assertEquals("繁花", b.title)
        assertEquals(1, b.season)

        val c = TitleCleaner.clean("沙丘2.BD1080P中字")
        assertEquals("沙丘2", c.title)
    }
}
