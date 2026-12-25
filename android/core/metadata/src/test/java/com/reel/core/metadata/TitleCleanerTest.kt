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

    @Test
    fun clean_preservesMandarinAndEnglishEditionsDistinctly() {
        val m2 = TitleCleaner.clean("布鲁伊第二季普通话版")
        assertEquals("布鲁伊", m2.title)
        assertEquals(2, m2.season)
        assertEquals(TitleCleaner.EDITION_MANDARIN, m2.edition)

        val m3 = TitleCleaner.clean("布鲁伊第三季（普通话版）")
        assertEquals("布鲁伊", m3.title)
        assertEquals(3, m3.season)
        assertEquals(TitleCleaner.EDITION_MANDARIN, m3.edition)

        val e3 = TitleCleaner.clean("布鲁伊第三季（英语版）")
        assertEquals("布鲁伊", e3.title)
        assertEquals(3, e3.season)
        assertEquals(TitleCleaner.EDITION_ENGLISH, e3.edition)

        val plain3 = TitleCleaner.clean("布鲁伊第三季")
        assertEquals("布鲁伊", plain3.title)
        assertEquals(3, plain3.season)
        assertEquals("", plain3.edition)

        assertEquals(true, m3.isEditionCompatibleWith(m2))
        assertEquals(false, m3.isEditionCompatibleWith(e3))
        assertEquals(false, m3.isEditionCompatibleWith(plain3))
    }
}
