package com.reel.core.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class BlindBoxRecommenderTest {

    private fun cand(
        id: String,
        title: String,
        kind: MediaKind = MediaKind.SERIES,
        unifiedCategory: String = "国产剧",
        rawCategory: String = unifiedCategory,
        region: String = "中国大陆",
        year: Int = 2024,
        genres: List<String> = emptyList(),
        director: String = "",
        cast: List<String> = emptyList(),
        synopsis: String = "",
        rating: Double? = 7.5,
        rankScore: Double = 50.0,
        playableCount: Int = 3,
        posterUrl: String? = "https://img.example.com/$id.jpg",
        isShortDrama: Boolean = false
    ) = BlindBoxCandidate(
        media = MediaItem(
            id = id,
            title = title,
            year = year,
            kind = kind,
            region = region,
            director = director,
            genres = genres,
            posterUrl = posterUrl,
            synopsis = synopsis,
            externalRatings = ExternalRatings(tmdb = rating),
            cast = cast,
            rawCategory = rawCategory,
            isShortDrama = isShortDrama
        ),
        unifiedCategory = unifiedCategory,
        playableSourceCount = playableCount,
        rankScore = rankScore,
        hotScore = rankScore,
        tmdbRating = rating
    )

    @Test
    fun smartModePrefersUserTasteAffinity() {
        val candidates = listOf(
            cand("s1", "迷雾追踪", kind = MediaKind.SERIES, genres = listOf("悬疑", "推理"), synopsis = "密室真相反转", rating = 8.4),
            cand("c1", "欢乐宿舍", kind = MediaKind.SERIES, genres = listOf("喜剧", "搞笑"), synopsis = "日常爆笑", rating = 8.0),
            cand("a1", "星河战队番剧", kind = MediaKind.ANIME, unifiedCategory = "动漫", genres = listOf("动漫", "机甲"), rating = 8.2),
            cand("m1", "春日恋人", kind = MediaKind.MOVIE, unifiedCategory = "国产电影", genres = listOf("爱情", "甜宠"), rating = 8.1)
        )
        val signals = listOf(
            TasteSignal(
                mediaId = "h1",
                title = "隐秘悬案",
                kind = MediaKind.SERIES,
                genres = listOf("悬疑", "推理"),
                region = "中国大陆",
                year = 2023,
                weight = 3.5
            ),
            TasteSignal(
                mediaId = "h2",
                title = "真相追凶",
                kind = MediaKind.SERIES,
                genres = listOf("悬疑", "犯罪"),
                region = "中国大陆",
                year = 2024,
                weight = 3.0
            )
        )

        var suspenseHits = 0
        repeat(20) { i ->
            val res = BlindBoxRecommender.draw(
                candidates = candidates,
                mood = BlindBoxMoods.SMART,
                tasteSignals = signals,
                random = Random(42 + i)
            )
            assertNotNull(res)
            if (res!!.picked.id == "s1") {
                suspenseHits++
                assertTrue(res.isPersonalized)
                assertTrue("Expected 悬疑推理 in '${res.reasonTag}'", res.reasonTag.contains("悬疑推理"))
            }
        }
        assertTrue("Expected suspense candidate to dominate, got $suspenseHits/20", suspenseHits >= 15)
    }

    @Test
    fun unwatchedNoveltyDemotesAlreadyWatched() {
        val candidates = listOf(
            cand("w1", "白夜探案 第一季", kind = MediaKind.SERIES, genres = listOf("悬疑", "推理"), rating = 9.0, rankScore = 95.0),
            cand("u1", "暗夜迷局", kind = MediaKind.SERIES, genres = listOf("悬疑", "推理"), rating = 8.0, rankScore = 70.0)
        )
        val signals = listOf(
            TasteSignal(mediaId = "w1", title = "白夜探案 第一季", kind = MediaKind.SERIES, genres = listOf("悬疑", "推理"), weight = 3.0)
        )

        var unwatchedHits = 0
        repeat(15) { i ->
            val res = BlindBoxRecommender.draw(
                candidates = candidates,
                mood = BlindBoxMoods.SMART,
                tasteSignals = signals,
                watchedMediaIds = setOf("w1"),
                watchedTitleRoots = setOf(SimilarMediaRanker.extractFranchiseRoot("白夜探案 第一季")),
                random = Random(100 + i)
            )
            assertNotNull(res)
            if (res!!.picked.id == "u1") unwatchedHits++
        }
        assertTrue("Expected unwatched item to be strongly preferred, got $unwatchedHits/15", unwatchedHits >= 13)
    }

    @Test
    fun excludedIdsPreventsSessionRepeats() {
        val candidates = listOf(
            cand("a", "影片A", rating = 8.5),
            cand("b", "影片B", rating = 8.4),
            cand("c", "影片C", rating = 8.3)
        )
        val r1 = BlindBoxRecommender.draw(candidates, excludedIds = setOf("a", "b"), random = Random(42))
        assertNotNull(r1)
        assertEquals("c", r1!!.picked.id)

        // When all items are excluded, gracefully fall back rather than returning null
        val fallback = BlindBoxRecommender.draw(candidates, excludedIds = setOf("a", "b", "c"), random = Random(42))
        assertNotNull(fallback)
    }

    @Test
    fun coldStartFallsBackToHighRatedAndPlayable() {
        val candidates = listOf(
            cand("unplayable", "不可播神作", rating = 9.8, playableCount = 0),
            cand("short", "爽剧短片", rating = 9.5, isShortDrama = true),
            cand("high", "口碑佳作", rating = 9.1, rankScore = 90.0),
            cand("low", "普通作品", rating = 5.5, rankScore = 20.0, posterUrl = null)
        )

        val res = BlindBoxRecommender.draw(
            candidates = candidates,
            mood = BlindBoxMoods.SMART,
            tasteSignals = emptyList(),
            random = Random(7)
        )
        assertNotNull(res)
        assertNotEquals("unplayable", res!!.picked.id)
        assertNotEquals("short", res.picked.id)
        assertFalse(res.isPersonalized)
        assertTrue(res.reasonTag.isNotBlank())
    }

    @Test
    fun moodFiltersMatchTargetCategories() {
        val candidates = listOf(
            cand("susp", "深渊悬案", kind = MediaKind.SERIES, genres = listOf("悬疑", "犯罪")),
            cand("mov", "山河电影", kind = MediaKind.MOVIE, unifiedCategory = "国产电影", genres = listOf("剧情")),
            cand("ani", "光年番剧", kind = MediaKind.ANIME, unifiedCategory = "动漫", genres = listOf("动画")),
            cand("com", "开心小馆", kind = MediaKind.SERIES, genres = listOf("喜剧", "搞笑"))
        )

        assertEquals("susp", BlindBoxRecommender.draw(candidates, BlindBoxMoods.SUSPENSE, random = Random(1))!!.picked.id)
        assertEquals("mov", BlindBoxRecommender.draw(candidates, BlindBoxMoods.HIGH_SCORE_MOVIE, random = Random(1))!!.picked.id)
        assertEquals("ani", BlindBoxRecommender.draw(candidates, BlindBoxMoods.ANIME, random = Random(1))!!.picked.id)
        assertEquals("com", BlindBoxRecommender.draw(candidates, BlindBoxMoods.COMEDY, random = Random(1))!!.picked.id)
    }

    @Test
    fun negativeDiaryRatingDemotesDislikedTheme() {
        val candidates = listOf(
            cand("horror", "午夜怪谈", kind = MediaKind.MOVIE, unifiedCategory = "国产电影", genres = listOf("恐怖", "惊悚"), rating = 7.6),
            cand("warm", "海边食堂", kind = MediaKind.MOVIE, unifiedCategory = "国产电影", genres = listOf("治愈", "美食"), rating = 7.6)
        )
        val signals = listOf(
            TasteSignal(mediaId = "d1", title = "吓人电影", kind = MediaKind.MOVIE, genres = listOf("恐怖", "惊悚"), weight = -2.0)
        )

        var warmHits = 0
        repeat(15) { i ->
            val res = BlindBoxRecommender.draw(
                candidates = candidates,
                mood = BlindBoxMoods.SMART,
                tasteSignals = signals,
                random = Random(55 + i)
            )
            assertNotNull(res)
            if (res!!.picked.id == "warm") warmHits++
        }
        assertTrue("Expected non-disliked candidate to dominate, got $warmHits/15", warmHits >= 12)
    }

    @Test
    fun reelPreviewEndsWithPickedAndHasDistinctItems() {
        val candidates = (1..12).map { i ->
            cand("f$i", "影片$i", rating = 7.5 + (i % 3) * 0.4)
        }
        val res = BlindBoxRecommender.draw(candidates, BlindBoxMoods.RANDOM, random = Random(42))
        assertNotNull(res)
        val preview = res!!.reelPreview
        assertTrue(preview.isNotEmpty())
        assertTrue(preview.size <= 8)
        assertEquals(res.picked.id, preview.last().id)
        assertEquals(preview.size, preview.map { it.id }.distinct().size)
    }

    @Test
    fun emptyOrAllShortDramaPoolReturnsNull() {
        assertNull(BlindBoxRecommender.draw(emptyList()))
        assertNull(BlindBoxRecommender.draw(listOf(cand("sd1", "短剧", isShortDrama = true))))
        assertNull(BlindBoxRecommender.draw(listOf(cand("np1", "无源", playableCount = 0))))
    }
}
