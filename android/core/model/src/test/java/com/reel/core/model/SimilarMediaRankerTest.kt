package com.reel.core.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SimilarMediaRankerTest {

    @Test
    fun franchiseSequelsRankFirstWithSameSeriesReason() {
        val bluey3 = MediaItem(
            id = "b3",
            title = "布鲁伊第三季（普通话版）",
            year = 2024,
            kind = MediaKind.ANIME,
            rawCategory = "少儿",
            genres = listOf("动画", "少儿")
        )
        val candidates = listOf(
            SimilarCandidate(
                media = MediaItem(id = "crime1", title = "狂飙", year = 2023, kind = MediaKind.SERIES, synopsis = "刑侦犯罪"),
                unifiedCategory = "国产剧",
                contentKind = "SERIES",
                playableSourceCount = 5,
                rankScore = 900.0,
                tmdbRating = 8.8
            ),
            SimilarCandidate(
                media = MediaItem(id = "b2", title = "布鲁伊第二季", year = 2022, kind = MediaKind.ANIME, rawCategory = "少儿"),
                unifiedCategory = "少儿",
                contentKind = "ANIME",
                playableSourceCount = 3,
                rankScore = 400.0,
                tmdbRating = 9.0
            ),
            SimilarCandidate(
                media = MediaItem(id = "peppa", title = "小猪佩奇第十季", year = 2023, kind = MediaKind.ANIME, synopsis = "少儿益智亲子"),
                unifiedCategory = "少儿",
                contentKind = "ANIME",
                playableSourceCount = 4,
                rankScore = 500.0,
                tmdbRating = 7.8
            )
        )

        val ranked = SimilarMediaRanker.rank(bluey3, candidates, limit = 5)
        assertEquals("b2", ranked.first().media.id)
        assertEquals("同系列", ranked.first().reason)
        assertEquals("peppa", ranked[1].media.id)
        assertEquals("crime1", ranked.last().media.id)
    }

    @Test
    fun directorAndCastOverlapOutrankGenericItems() {
        val source = MediaItem(
            id = "s1",
            title = "盗梦空间",
            year = 2010,
            kind = MediaKind.MOVIE,
            director = "克里斯托弗·诺兰",
            cast = listOf("莱昂纳多", "汤姆·哈迪"),
            genres = listOf("科幻", "悬疑")
        )
        val candidates = listOf(
            SimilarCandidate(
                media = MediaItem(id = "m_generic", title = "普通爱情片", year = 2024, kind = MediaKind.MOVIE, synopsis = "浪漫甜宠爱情"),
                unifiedCategory = "海外影视",
                contentKind = "MOVIE",
                playableSourceCount = 5,
                rankScore = 800.0,
                tmdbRating = 7.2
            ),
            SimilarCandidate(
                media = MediaItem(id = "m_nolan", title = "星际穿越", year = 2014, kind = MediaKind.MOVIE, director = "克里斯托弗·诺兰", synopsis = "太空科幻时间"),
                unifiedCategory = "海外影视",
                contentKind = "MOVIE",
                playableSourceCount = 4,
                rankScore = 700.0,
                tmdbRating = 9.0
            )
        )

        val ranked = SimilarMediaRanker.rank(source, candidates, limit = 5)
        assertEquals("m_nolan", ranked.first().media.id)
        assertEquals("同导演", ranked.first().reason)
    }

    @Test
    fun franchiseDiversityCapAndWatchedDemotion() {
        val source = MediaItem(
            id = "root",
            title = "侦探系列第一季",
            year = 2024,
            kind = MediaKind.SERIES,
            synopsis = "悬疑推理"
        )
        val sequels = (2..6).map { i ->
            SimilarCandidate(
                media = MediaItem(id = "seq_$i", title = "侦探系列第${i}季", year = 2024, kind = MediaKind.SERIES, synopsis = "悬疑推理"),
                unifiedCategory = "国产剧",
                contentKind = "SERIES",
                playableSourceCount = 4,
                rankScore = 500.0,
                tmdbRating = 8.0
            )
        }
        val other = SimilarCandidate(
            media = MediaItem(id = "other_1", title = "隐秘的角落", year = 2020, kind = MediaKind.SERIES, synopsis = "悬疑推理犯罪"),
            unifiedCategory = "国产剧",
            contentKind = "SERIES",
            playableSourceCount = 5,
            rankScore = 600.0,
            tmdbRating = 8.8
        )
        val otherWatched = SimilarCandidate(
            media = MediaItem(id = "other_watched", title = "沉默的真相", year = 2020, kind = MediaKind.SERIES, synopsis = "悬疑推理犯罪"),
            unifiedCategory = "国产剧",
            contentKind = "SERIES",
            playableSourceCount = 5,
            rankScore = 600.0,
            tmdbRating = 8.8
        )

        val ranked = SimilarMediaRanker.rank(
            source = source,
            candidates = sequels + other + otherWatched,
            watchedMediaIds = setOf("other_watched"),
            limit = 5
        )
        val franchiseInTop5 = ranked.count { it.reason == "同系列" }
        assertTrue("Expected diversity cap <= 3 franchise items, got $franchiseInTop5", franchiseInTop5 <= 3)
        assertTrue(ranked.indexOfFirst { it.media.id == "other_1" } < ranked.indexOfFirst { it.media.id == "other_watched" })
    }
}
