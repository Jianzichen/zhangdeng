package com.reel.tv.ui.search

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PinyinInitialMatcherTest {

    @Test
    fun match_findsChineseTitlesByPinyinInitials() {
        val titles = listOf("庆余年", "花样年华", "漫长的季节", "狂飙", "流浪地球2")
        assertEquals(listOf("庆余年"), PinyinInitialMatcher.match("QYN", titles))
        assertEquals(listOf("花样年华"), PinyinInitialMatcher.match("hynh", titles))
        assertEquals(listOf("流浪地球2"), PinyinInitialMatcher.match("LLDQ2", titles))
    }

    @Test
    fun match_handlesSymbolsEmptyAndNoMatchGracefully() {
        val titles = listOf("庆余年", "狂飙")
        assertTrue(PinyinInitialMatcher.match("", titles).isEmpty())
        assertTrue(PinyinInitialMatcher.match("!!!", titles).isEmpty())
        assertTrue(PinyinInitialMatcher.match("QYN", emptyList()).isEmpty())
        assertTrue(PinyinInitialMatcher.match("ZZZZZ", titles).isEmpty())
    }
}
