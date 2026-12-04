package com.reel.core.data.home

import com.reel.core.model.MediaKind

data class CategoryClassification(
    val unifiedCategory: String,
    val isShortDrama: Boolean
)

/**
 * Maps heterogeneous source categories into unified Home channels (Appendix §5).
 * Short dramas / comic dramas are isolated into their own section and bypass TMDB.
 */
object CategoryMapper {
    private val SHORT_DRAMA_KEYWORDS = listOf(
        "短剧", "微短剧", "爽剧", "爽文", "女频", "男频", "漫剧", "漫短", "动态漫", "ai漫", "竖屏剧",
        "甜宠短", "古装仙侠", "现代都市", "年代穿越", "脑洞悬疑", "反转爽", "都市脑洞", "重生民国",
        "女频恋爱", "有声动漫", "萌宝", "情感短", "都市情感短"
    )
    private val SHORT_DRAMA_TITLE_TROPES = listOf(
        "闪婚", "替嫁", "休夫", "退婚", "离婚后", "真千金", "假千金", "带球跑", "追妻", "火葬场",
        "总裁", "霸总", "豪门", "娇妻", "小娇妻", "奶爸", "首富", "千亿", "战神", "龙王", "仙帝", "女帝", "下山",
        "出狱", "神医", "马甲", "团宠", "偏宠", "独宠", "娇宠", "甜宠", "穿书", "读心", "签到", "系统",
        "老太", "白月光", "协议婚姻", "先婚后爱", "京圈", "港圈", "黑莲花", "疯批", "大佬",
        "萌宝", "复仇", "逆袭", "打脸", "重生", "穿越"
    )
    private val STRONG_SHORT_DRAMA_MARKERS = listOf(
        "偏宠", "独宠", "娇宠", "闪婚", "替嫁", "带球跑", "追妻", "火葬场", "真千金", "假千金",
        "协议婚姻", "先婚后爱", "小娇妻", "霸总", "京圈", "港圈", "穿书", "读心", "休夫", "退婚",
        "离婚后", "团宠", "黑莲花", "疯批", "奶爸", "龙王", "仙帝", "短剧", "微短剧", "ai漫剧"
    )
    private val EPISODE_COUNT_REGEX = Regex("(?:全|共|更新至|第)\\s*(\\d{2,3})\\s*集")
    private val DOMESTIC_REGIONS = listOf("中国", "大陆", "内地", "国产", "香港", "台湾", "华语")

    private val BILIBILI_KEYWORDS = listOf("哔哩", "bilibili", "b站", "hdslb")
    private val RANK_PLACEHOLDER_REGEX = Regex(
        "(必看榜|热播榜|新剧榜|飙升榜|人气榜|推荐榜|热搜榜|完结榜|收藏榜|口碑榜|好评榜|免费榜|畅销榜|经典榜|总榜|排行榜|榜单$|[\\-—·].*榜$)"
    )

    fun isLikelyShortDrama(rawCategory: String, title: String = "", remarks: String = ""): Boolean {
        val catLower = rawCategory.lowercase()
        val titleLower = title.lowercase()
        val combined = "$catLower $titleLower"
        if (isBilibiliText(combined)) return false
        if (SHORT_DRAMA_KEYWORDS.any { catLower.contains(it) }) return true
        if (STRONG_SHORT_DRAMA_MARKERS.any { titleLower.contains(it) }) return true
        val epCount = EPISODE_COUNT_REGEX.find(remarks)?.groupValues?.getOrNull(1)?.toIntOrNull()
        val hasTrope = SHORT_DRAMA_TITLE_TROPES.any { title.contains(it) }
        // High episode count (>= 50 eps) + micro-drama title tropes or >= 65 eps without standard TV/Anime category
        if (epCount != null && epCount >= 50 && hasTrope) return true
        if (epCount != null && epCount >= 65 && !catLower.contains("动漫") && !catLower.contains("动画") && !catLower.contains("综艺")) {
            return true
        }
        // Mislabeled as movie/blank category with "已完结/完结" + micro-drama title tropes
        if (hasTrope && (remarks.contains("完结") || remarks.contains("全集")) &&
            (catLower.isBlank() || catLower.contains("电影") || catLower.contains("剧情") || catLower.contains("爱情"))
        ) {
            return true
        }
        return false
    }

    fun isBilibiliText(text: String): Boolean {
        val lower = text.lowercase()
        return BILIBILI_KEYWORDS.any { lower.contains(it) }
    }

    fun isHongGuoSite(siteKey: String, siteName: String, api: String = ""): Boolean {
        val t = "$siteKey $siteName $api".lowercase()
        return t.contains("hongguo") || t.contains("红果") || t.contains("小红")
    }

    fun isShortDramaSite(siteKey: String, siteName: String): Boolean {
        val t = "$siteKey $siteName".lowercase()
        if (t.contains("听书") || isBilibiliText(t) || isHongGuoSite(siteKey, siteName)) return false
        return t.contains("短剧") || t.contains("漫剧") || t.contains("漫短") ||
            t.contains("duanju") || t.contains("manju")
    }

    fun isRankListPlaceholderTitle(title: String): Boolean {
        val t = title.trim()
        if (t.isEmpty()) return false
        return RANK_PLACEHOLDER_REGEX.containsMatchIn(t)
    }

    fun classify(rawCategory: String, region: String, kind: MediaKind, title: String = ""): CategoryClassification {
        val catLower = rawCategory.lowercase()
        val regLower = region.lowercase()
        val combined = "$catLower $title".lowercase()

        if (!isBilibiliText(combined) && SHORT_DRAMA_KEYWORDS.any { combined.contains(it) }) {
            return CategoryClassification(unifiedCategory = "短剧漫剧", isShortDrama = true)
        }
        if (catLower.contains("综艺") || kind == MediaKind.VARIETY) {
            return CategoryClassification(unifiedCategory = "综艺", isShortDrama = false)
        }
        if (catLower.contains("动漫") || catLower.contains("动画") || kind == MediaKind.ANIME) {
            return CategoryClassification(unifiedCategory = "动漫", isShortDrama = false)
        }
        val isDomestic = DOMESTIC_REGIONS.any { regLower.contains(it) || catLower.contains(it) } ||
            catLower.contains("国产") || catLower.contains("大陆") || catLower.contains("港剧") || catLower.contains("台剧")

        return when {
            kind == MediaKind.MOVIE && isDomestic -> CategoryClassification("国产电影", false)
            kind != MediaKind.MOVIE && isDomestic -> CategoryClassification("国产剧", false)
            else -> CategoryClassification("海外影视", false)
        }
    }
}
