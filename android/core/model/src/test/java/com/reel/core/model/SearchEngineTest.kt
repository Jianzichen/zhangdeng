package com.reel.core.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchEngineTest {

    @Test
    fun normalizeHandlesTraditionalAndChineseSeasonNumerals() {
        assertEquals(
            SearchEngine.normalize("慶餘年 第二季"),
            SearchEngine.normalize("庆余年 第2季")
        )
        assertEquals("悬疑剧场", SearchEngine.normalize("《懸疑劇場》"))
    }

    @Test
    fun pinyinInitialsMatchChineseTitles() {
        assertEquals("QYN", SearchEngine.toPinyinInitials("庆余年"))
        assertEquals("BLY", SearchEngine.toPinyinInitials("布鲁伊"))
        assertTrue(SearchEngine.matchesTitleOrPinyin("庆余年第二季", "qyn"))
        assertTrue(SearchEngine.matchesTitleOrPinyin("布鲁伊", "BLY"))
        assertFalse(SearchEngine.matchesTitleOrPinyin("雪中悍刀行", "qyn"))
    }

    @Test
    fun relevanceOrdersExactPrefixPinyinContainsDirectorAndDropsRecap() {
        val exact = SearchEngine.textRelevance("庆余年", "庆余年")
        val prefix = SearchEngine.textRelevance("庆余年第二季", "庆余年")
        val pinyin = SearchEngine.textRelevance("庆余年", "qyn")
        val contains = SearchEngine.textRelevance("大话庆余年", "庆余年")
        val director = SearchEngine.textRelevance("某悬疑剧", "张艺谋", director = "张艺谋")
        val recap = SearchEngine.textRelevance("[电影解说]庆余年", "庆余年")

        assertEquals(1000, exact)
        assertTrue(exact > prefix)
        assertTrue(prefix > contains)
        assertTrue(pinyin >= 760)
        assertTrue(director in 400..500)
        assertEquals(0, recap)
    }

    @Test
    fun isHeroMatchTrueForStrongTitleMatchAndFalseForWeakSynopsisMatch() {
        val strong = MediaItem(id = "1", title = "庆余年第二季")
        val weak = MediaItem(id = "2", title = "江湖往事", synopsis = "这里提到了庆余年的故事")
        assertTrue(SearchEngine.isHeroMatch(strong, "庆余年"))
        assertFalse(SearchEngine.isHeroMatch(weak, "庆余年"))
    }

    @Test
    fun suggestQueryFallbackStripsNoiseTokens() {
        assertEquals("庆余年", SearchEngine.suggestQueryFallback("庆余年 4K 高清"))
        assertEquals("布鲁伊", SearchEngine.suggestQueryFallback("布鲁伊 普通话版"))
        assertNull(SearchEngine.suggestQueryFallback("猫"))
    }

    @Test
    fun buildGuessYouWantPersonalizesAndRotatesAcrossPages() {
        val candidates = (1..12).map { idx ->
            val isSuspense = idx <= 6
            BlindBoxCandidate(
                media = MediaItem(
                    id = "m$idx",
                    title = if (isSuspense) "迷案$idx" else "日常$idx",
                    kind = MediaKind.SERIES,
                    genres = if (isSuspense) listOf("悬疑", "推理") else listOf("喜剧"),
                    posterUrl = "https://img.example.com/$idx.jpg",
                    externalRatings = ExternalRatings(tmdb = if (isSuspense) 8.3 else 7.6)
                ),
                playableSourceCount = 3,
                rankScore = 70.0 - idx,
                tmdbRating = if (isSuspense) 8.3 else 7.6
            )
        }
        val signals = listOf(
            TasteSignal(
                mediaId = "h1",
                title = "真相追踪",
                kind = MediaKind.SERIES,
                genres = listOf("悬疑", "推理"),
                weight = 3.5
            )
        )
        val page0 = SearchEngine.buildGuessYouWant(candidates, signals, page = 0, limit = 4)
        val page1 = SearchEngine.buildGuessYouWant(candidates, signals, page = 1, limit = 4)

        assertEquals(4, page0.size)
        assertEquals(4, page1.size)
        assertTrue(page0.first().keyword.startsWith("迷案"))
        assertEquals("合你口味", page0.first().reasonTag)
        assertNotEquals(page0.map { it.keyword }, page1.map { it.keyword })
        assertNotNull(page0.first().mediaId)
    }
}
