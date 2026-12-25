package com.reel.core.model

import kotlin.math.exp
import kotlin.math.min

data class SimilarCandidate(
    val media: MediaItem,
    val unifiedCategory: String,
    val contentKind: String,
    val playableSourceCount: Int,
    val rankScore: Double,
    val tmdbRating: Double?,
    val extraGenres: List<String> = emptyList()
)

data class SimilarRecommendation(
    val media: MediaItem,
    val reason: String,
    val score: Double
)

/**
 * Multi-signal content recommendation engine modeled after Douban / Netflix / Apple TV+:
 * - Franchise / sequel detection ("同系列") with diversity cap
 * - 18-taxonomy genre/theme Jaccard overlap ("同题材 · <tag>")
 * - Director & cast overlap ("同导演" / "同主演")
 * - ContentKind / MediaKind alignment + cross-kind mismatch penalty
 * - Gaussian year decay + quality/playability prior
 * - Finished/watched item demotion
 */
object SimilarMediaRanker {

    private data class ThemeCluster(val label: String, val keywords: List<String>)

    private val THEME_CLUSTERS = listOf(
        ThemeCluster("少儿亲子", listOf("少儿", "儿童", "亲子", "益智", "启蒙", "宝宝", "早教", "小狗", "小猪", "绘本", "汪汪", "布鲁伊", "bluey", "家庭动画")),
        ThemeCluster("动画番剧", listOf("动漫", "动画", "番剧", "anime", "二次元", "热血", "日漫", "国漫", "异世界")),
        ThemeCluster("悬疑推理", listOf("悬疑", "推理", "谜", "真相", "密室", "反转", "探案", "侦探", "悬案", "mystery", "thriller")),
        ThemeCluster("犯罪刑侦", listOf("犯罪", "刑侦", "警", "罪", "黑帮", "毒", "缉毒", "凶手", "法医", "crime")),
        ThemeCluster("科幻机甲", listOf("科幻", "太空", "星际", "机甲", "末日", "赛博", "穿越", "时间", "AI", "sci-fi", "science fiction")),
        ThemeCluster("奇幻仙侠", listOf("奇幻", "仙侠", "修仙", "玄幻", "妖", "神", "魔", "魔法", "fantasy")),
        ThemeCluster("古装权谋", listOf("古装", "权谋", "朝堂", "宫廷", "王朝", "皇帝", "太子", "嫡女", "宅斗", "historical")),
        ThemeCluster("武侠江湖", listOf("武侠", "江湖", "剑客", "门派", "大侠", "刀剑", "武林")),
        ThemeCluster("喜剧搞笑", listOf("喜剧", "搞笑", "爆笑", "幽默", "沙雕", "欢乐", "comedy")),
        ThemeCluster("爱情甜宠", listOf("爱情", "甜宠", "恋爱", "暗恋", "浪漫", "婚姻", "cp", "romance")),
        ThemeCluster("动作冒险", listOf("动作", "冒险", "格斗", "枪战", "飙车", "特工", "救援", "action", "adventure")),
        ThemeCluster("战争历史", listOf("战争", "历史", "谍战", "抗战", "战役", "军旅", "民国", "war")),
        ThemeCluster("恐怖惊悚", listOf("恐怖", "惊悚", "鬼", "灵异", "怪谈", "丧尸", "horror")),
        ThemeCluster("治愈日常", listOf("治愈", "日常", "温暖", "温馨", "慢生活", "美食", "田园", "slice of life")),
        ThemeCluster("纪录自然", listOf("纪录", "自然", "人文", "探索", "动物", "星球", "documentary")),
        ThemeCluster("家庭伦理", listOf("家庭", "亲情", "父母", "夫妻", "育儿", "伦理", "family")),
        ThemeCluster("职场都市", listOf("职场", "都市", "创业", "律师", "医生", "金融", "商战", "现代")),
        ThemeCluster("体育竞技", listOf("体育", "竞技", "足球", "篮球", "赛车", "电竞", "运动", "sport"))
    )

    private val BRACKET_REGEX = Regex("[（(【\\[].*?[）)】\\]]")
    private val SEASON_CN_REGEX = Regex("第[一二三四五六七八九十百0-9]+[季部辑卷期]")
    private val SEASON_EN_REGEX = Regex("(?i)\\b(s|season)\\s*0?[0-9]+\\b")
    private val EDITION_REGEX = Regex("(?i)(普通话版|国语版|粤语版|英文版|英语版|日语版|中字|未删减|导演剪辑版|加长版|剧场版|特别篇|番外篇|OVA|OAD|HD|4K|1080P|720P)")
    private val TRAILING_NUM_REGEX = Regex("[\\s:：·\\-—_]*[0-9]{1,2}$")
    private val PUNCT_REGEX = Regex("[\\s·・:：\\-—_《》【】\\[\\]()（）!！?？,，.。'\"“”‘’/\\\\]+")

    fun extractFranchiseRoot(title: String): String {
        var s = title.trim()
        s = BRACKET_REGEX.replace(s, "")
        s = SEASON_CN_REGEX.replace(s, "")
        s = SEASON_EN_REGEX.replace(s, "")
        s = EDITION_REGEX.replace(s, "")
        s = TRAILING_NUM_REGEX.replace(s.trim(), "")
        s = PUNCT_REGEX.replace(s, "").lowercase()
        return s
    }

    private fun extractThemeTags(
        title: String,
        rawCategory: String,
        unifiedCategory: String,
        genres: List<String>,
        synopsis: String,
        kind: MediaKind
    ): Set<String> {
        val haystack = buildString {
            append(title).append(' ')
            append(rawCategory).append(' ')
            append(unifiedCategory).append(' ')
            append(genres.joinToString(" ")).append(' ')
            append(synopsis)
        }.lowercase()
        val tags = mutableSetOf<String>()
        for (cluster in THEME_CLUSTERS) {
            if (cluster.keywords.any { haystack.contains(it) }) {
                tags.add(cluster.label)
            }
        }
        if (kind == MediaKind.ANIME) tags.add("动画番剧")
        if (kind == MediaKind.DOCUMENTARY) tags.add("纪录自然")
        if (rawCategory.contains("少儿") || unifiedCategory.contains("少儿")) tags.add("少儿亲子")
        return tags
    }

    fun rank(
        source: MediaItem,
        candidates: List<SimilarCandidate>,
        watchedMediaIds: Set<String> = emptySet(),
        limit: Int = 10
    ): List<SimilarRecommendation> {
        if (candidates.isEmpty() || limit <= 0) return emptyList()

        val srcRoot = extractFranchiseRoot(source.title)
        val srcTags = extractThemeTags(
            title = source.title,
            rawCategory = source.rawCategory,
            unifiedCategory = source.rawCategory,
            genres = source.genres,
            synopsis = source.synopsis,
            kind = source.kind
        )
        val srcDirector = source.director.trim().lowercase()
        val srcActors = source.cast.take(5).map { it.trim().lowercase() }.filter { it.length >= 2 }
        val srcRegionPrefix = source.region.trim().take(2)
        val srcIsKids = "少儿亲子" in srcTags || source.rawCategory.contains("少儿")
        val srcIsAnime = source.kind == MediaKind.ANIME || "动画番剧" in srcTags

        val scored = candidates.asSequence()
            .filter { it.media.id != source.id && it.playableSourceCount > 0 }
            .filter { source.isShortDrama || !it.media.isShortDrama }
            .distinctBy { it.media.id }
            .map { cand ->
                val cm = cand.media
                var score = 0.0
                val candRoot = extractFranchiseRoot(cm.title)
                val isSameFranchise = srcRoot.length >= 2 && candRoot == srcRoot
                if (isSameFranchise) {
                    score += 120.0
                }

                // 18-taxonomy genre/theme Jaccard (0..55)
                val candTags = extractThemeTags(
                    title = cm.title,
                    rawCategory = cm.rawCategory,
                    unifiedCategory = cand.unifiedCategory,
                    genres = cm.genres + cand.extraGenres,
                    synopsis = cm.synopsis,
                    kind = cm.kind
                )
                val sharedTags = srcTags.intersect(candTags)
                val unionTags = srcTags.union(candTags)
                val jaccard = if (unionTags.isNotEmpty()) sharedTags.size.toDouble() / unionTags.size.toDouble() else 0.0
                score += jaccard * 55.0

                // Director & Cast overlap
                val candText = "${cm.director} ${cm.cast.joinToString(" ")} ${cm.synopsis}".lowercase()
                val sameDirector = srcDirector.length >= 2 && candText.contains(srcDirector)
                if (sameDirector) score += 40.0

                var matchedActors = 0
                for (actor in srcActors) {
                    if (candText.contains(actor)) matchedActors++
                }
                if (matchedActors > 0) {
                    score += min(matchedActors * 18, 45).toDouble()
                }

                // Kind & Category alignment (with strong isolation for kids/anime/variety)
                val candIsKids = "少儿亲子" in candTags || cand.unifiedCategory.contains("少儿")
                val candIsAnime = cm.kind == MediaKind.ANIME || "动画番剧" in candTags
                if (cm.kind == source.kind) {
                    score += 25.0
                } else {
                    score -= 22.0
                }
                if (srcIsKids && !candIsKids && !candIsAnime) {
                    score -= 25.0
                } else if (srcIsAnime && !candIsAnime && !candIsKids) {
                    score -= 18.0
                }

                if (source.rawCategory.isNotBlank() && cand.unifiedCategory == source.rawCategory) {
                    score += 18.0
                }
                val sameRegion = srcRegionPrefix.isNotBlank() && cm.region.contains(srcRegionPrefix)
                if (sameRegion) {
                    score += 12.0
                }

                // Gaussian temporal decay (0..12)
                val sy = source.year
                val cy = cm.year
                if (sy != null && cy != null) {
                    val dy = (sy - cy).toDouble()
                    score += exp(-(dy * dy) / 32.0) * 12.0
                }

                // Quality & Playability prior (0..22)
                val rating = cand.tmdbRating ?: cm.primaryScore()
                if (rating != null) {
                    when {
                        rating >= 7.5 -> score += (((rating - 7.0) * 4.0).coerceAtMost(12.0))
                        rating < 5.5 -> score -= 5.0
                    }
                }
                score += min(cand.playableSourceCount, 5) * 2.0
                score += (cand.rankScore / 150.0).coerceIn(0.0, 8.0)

                // Freshness demotion for already-watched items
                if (cm.id in watchedMediaIds) {
                    score -= 16.0
                }

                val topSharedTag = sharedTags.firstOrNull { it != "动画番剧" } ?: sharedTags.firstOrNull()
                val reason = when {
                    isSameFranchise -> "同系列"
                    sameDirector -> "同导演"
                    matchedActors > 0 -> "同主演"
                    topSharedTag != null -> "同题材 · $topSharedTag"
                    rating != null && rating >= 7.5 && cm.kind == source.kind -> "高分同类型"
                    sameRegion -> "热门同区"
                    else -> "精选推荐"
                }

                Triple(candRoot, SimilarRecommendation(media = cm, reason = reason, score = score), cy)
            }
            .sortedByDescending { it.second.score }
            .toList()

        // MMR-lite diversity selection: cap same franchise at 3 & cap identical year at 6 when pool > 12
        val result = mutableListOf<SimilarRecommendation>()
        val franchiseCounts = mutableMapOf<String, Int>()
        val yearCounts = mutableMapOf<Int, Int>()
        val deferred = mutableListOf<Triple<String, SimilarRecommendation, Int?>>()
        val enforceYearCap = scored.size > 12

        for (entry in scored) {
            if (result.size >= limit) break
            val (root, rec, yr) = entry
            val fCount = if (root.length >= 2) franchiseCounts.getOrDefault(root, 0) else 0
            val yCount = if (yr != null) yearCounts.getOrDefault(yr, 0) else 0
            if (fCount >= 3 || (enforceYearCap && yr != null && yCount >= 6)) {
                deferred.add(entry)
                continue
            }
            result.add(rec)
            if (root.length >= 2) franchiseCounts[root] = fCount + 1
            if (yr != null) yearCounts[yr] = yCount + 1
        }
        // Fill remaining slots if diversity caps left room
        for ((_, rec, _) in deferred) {
            if (result.size >= limit) break
            result.add(rec)
        }
        return result
    }
}
