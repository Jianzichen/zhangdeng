package com.reel.core.model

import java.nio.charset.Charset
import kotlin.math.exp
import kotlin.math.min

enum class SearchSortMode(val label: String) {
    RELEVANCE("综合"),
    ROUTES("线路最多"),
    NEWEST("最新"),
    RATING("评分最高")
}

data class SearchExplorePreset(
    val id: String,
    val title: String,
    val subtitle: String,
    val mood: String,
    val accentHex: Long,
    val secondaryHex: Long
)

object SearchExplorePresets {
    val ALL: List<SearchExplorePreset> = listOf(
        SearchExplorePreset("suspense", "高分悬疑", "反转烧脑 · 刑侦推理", BlindBoxMoods.SUSPENSE, 0xFF3E2920, 0xFF1F1613),
        SearchExplorePreset("movie", "口碑电影", "院线佳作 · 高分片单", BlindBoxMoods.HIGH_SCORE_MOVIE, 0xFF22303D, 0xFF151C24),
        SearchExplorePreset("comfort", "下饭神剧", "热播好剧 · 轻松追更", BlindBoxMoods.COMFORT_SHOW, 0xFF3A311D, 0xFF1D1912),
        SearchExplorePreset("comedy", "轻松喜剧", "治愈解压 · 爆笑日常", BlindBoxMoods.COMEDY, 0xFF2C3422, 0xFF171C13),
        SearchExplorePreset("anime", "热门动漫", "国漫番剧 · 少儿动画", BlindBoxMoods.ANIME, 0xFF30243C, 0xFF181320),
        SearchExplorePreset("smart", "懂你所爱", "按你的口味智能筛选", BlindBoxMoods.SMART, 0xFF423218, 0xFF1E170E)
    )

    val SHORT_DRAMA: List<SearchExplorePreset> = listOf(
        SearchExplorePreset("sd_counterattack", "逆袭爽剧", "重生打脸 · 强者归来", "逆袭爽剧", 0xFF42281F, 0xFF1F1410),
        SearchExplorePreset("sd_romance", "甜宠恋爱", "闪婚甜虐 · 双向奔赴", "甜宠恋爱", 0xFF412331, 0xFF1E1319),
        SearchExplorePreset("sd_costume", "古装穿越", "古风穿书 · 宫廷权谋", "古装穿越", 0xFF3B2E1E, 0xFF1C1711),
        SearchExplorePreset("sd_urban", "都市神豪", "总裁豪门 · 职场风云", "都市神豪", 0xFF21313D, 0xFF131B22),
        SearchExplorePreset("sd_suspense", "悬疑反转", "高能复仇 · 步步惊心", "悬疑反转", 0xFF2E243B, 0xFF17131E),
        SearchExplorePreset("sd_latest", "最新上线", "近期热更 · 一刷到底", "最新上线", 0xFF263628, 0xFF141C15)
    )
}

data class SearchHotBoardItem(
    val rank: Int,
    val media: MediaItem,
    val badge: String = "",
    val scoreText: String = "",
    val metaText: String = ""
)

data class SearchHotBoardTab(
    val id: String,
    val label: String,
    val items: List<SearchHotBoardItem>
)

data class SearchGuessItem(
    val keyword: String,
    val reasonTag: String = "",
    val mediaId: String? = null
)

/**
 * Pure, deterministic search normalization, offline pinyin matching, relevance ranking,
 * query fallback suggestion, and taste-aware "Guess You Want" generator shared by Phone & TV.
 */
object SearchEngine {

    private val GBK: Charset = runCatching { Charset.forName("GBK") }.getOrDefault(Charsets.UTF_8)

    private val BOUNDARIES = intArrayOf(
        1601, 1637, 1833, 2078, 2274, 2302, 2433, 2594, 2787,
        3106, 3212, 3472, 3635, 3722, 3730, 3858, 4027, 4086,
        4390, 4558, 4684, 4925, 5249, 5590
    )
    private val INITIALS = charArrayOf(
        'A', 'B', 'C', 'D', 'E', 'F', 'G', 'H', 'J',
        'K', 'L', 'M', 'N', 'O', 'P', 'Q', 'R', 'S',
        'T', 'W', 'X', 'Y', 'Z'
    )

    private val TRAD_TO_SIMP: Map<Char, Char> = mapOf(
        '慶' to '庆', '餘' to '余', '劇' to '剧', '電' to '电', '動' to '动',
        '懸' to '悬', '愛' to '爱', '國' to '国', '華' to '华', '傳' to '传',
        '記' to '记', '俠' to '侠', '龍' to '龙', '風' to '风', '雲' to '云',
        '劍' to '剑', '夢' to '梦', '畫' to '画', '語' to '语', '無' to '无',
        '間' to '间', '雙' to '双', '紅' to '红', '樓' to '楼', '長' to '长',
        '門' to '门', '東' to '东', '飛' to '飞', '戰' to '战', '殺' to '杀',
        '絕' to '绝', '對' to '对', '開' to '开', '關' to '关', '時' to '时',
        '後' to '后', '裡' to '里', '來' to '来', '個' to '个', '與' to '与',
        '為' to '为', '會' to '会', '發' to '发', '變' to '变', '實' to '实',
        '號' to '号', '體' to '体', '點' to '点', '總' to '总', '萬' to '万',
        '學' to '学', '義' to '义', '聖' to '圣', '靈' to '灵', '獵' to '猎',
        '偵' to '侦', '謎' to '谜', '錯' to '错', '鎮' to '镇', '嶺' to '岭',
        '歸' to '归', '歲' to '岁', '紀' to '纪', '錄' to '录', '藝' to '艺',
        '樂' to '乐', '歡' to '欢', '驚' to '惊', '險' to '险', '鐵' to '铁',
        '銀' to '银', '寶' to '宝', '島' to '岛', '灣' to '湾', '邊' to '边',
        '遙' to '遥', '遠' to '远', '進' to '进', '過' to '过', '還' to '还',
        '這' to '这', '運' to '运', '達' to '达', '選' to '选', '遺' to '遗',
        '醫' to '医', '師' to '师', '影' to '影', '視' to '视', '線' to '线',
        '當' to '当', '聽' to '听', '說' to '说', '話' to '话', '見' to '见',
        '親' to '亲', '兒' to '儿', '衛' to '卫', '車' to '车', '書' to '书',
        '場' to '场', '壓' to '压', '舊' to '旧', '歷' to '历', '層' to '层',
        '島' to '岛', '廣' to '广', '張' to '张', '強' to '强', '徹' to '彻',
        '憂' to '忧', '戀' to '恋', '惡' to '恶', '應' to '应', '成' to '成',
        '據' to '据', '斷' to '断', '條' to '条', '機' to '机', '殺' to '杀',
        '氣' to '气', '決' to '决', '獨' to '独', '獄' to '狱', '產' to '产',
        '異' to '异', '瘋' to '疯', '盡' to '尽', '確' to '确', '離' to '离',
        '種' to '种', '終' to '终', '結' to '结', '網' to '网', '罪' to '罪',
        '職' to '职', '聲' to '声', '處' to '处', '計' to '计', '認' to '认',
        '讓' to '让', '談' to '谈', '證' to '证', '議' to '议', '轉' to '转',
        '輸' to '输', '追' to '追', '難' to '难', '電' to '电', '靜' to '静',
        '韓' to '韩', '顧' to '顾', '類' to '类', '題' to '题', '頭' to '头',
        '顏' to '颜', '館' to '馆', '鳥' to '鸟', '點' to '点', '齊' to '齐'
    )

    private val CN_NUM_MAP = mapOf(
        '一' to "1", '二' to "2", '三' to "3", '四' to "4", '五' to "5",
        '六' to "6", '七' to "7", '八' to "8", '九' to "9", '十' to "10"
    )
    private val CN_SEASON_REGEX = Regex("第([一二三四五六七八九十])([季部辑期])")
    private val PUNCT_REGEX = Regex("[\\s·・:：\\-—_《》【】\\[\\]()（）!！?？,，.。'\"“”‘’/\\\\]+")
    private val ASCII_QUERY_REGEX = Regex("^[A-Za-z0-9]{2,}$")
    private val RECAP_REGEX = Regex("电影解说|\\[解说]|【解说】")
    private val FALLBACK_NOISE_REGEX = Regex(
        "(?i)\\b(4k|1080p|720p|2160p|hd|bd|uhd|tc|ts|s0?[0-9]+)\\b|高清|完整版|未删减|普通话版?|国语版?|粤语版?|英语版?|中字|在线观看?|免费观看?|第[一二三四五六七八九十0-9]+[季部辑期]"
    )

    fun toSimplified(text: String): String {
        if (text.isEmpty()) return text
        val sb = StringBuilder(text.length)
        for (ch in text) {
            sb.append(TRAD_TO_SIMP[ch] ?: ch)
        }
        return sb.toString()
    }

    fun normalize(raw: String): String {
        if (raw.isBlank()) return ""
        val simp = toSimplified(raw.trim()).lowercase()
        val folded = CN_SEASON_REGEX.replace(simp) { mr ->
            val digit = CN_NUM_MAP[mr.groupValues[1][0]] ?: mr.groupValues[1]
            "第$digit${mr.groupValues[2]}"
        }
        return PUNCT_REGEX.replace(folded, "")
    }

    fun toPinyinInitials(text: String): String {
        if (text.isBlank()) return ""
        val simplified = toSimplified(text)
        val sb = StringBuilder(simplified.length)
        for (ch in simplified) {
            when {
                ch in 'A'..'Z' || ch in '0'..'9' -> sb.append(ch)
                ch in 'a'..'z' -> sb.append(ch.uppercaseChar())
                ch.code in 0x4E00..0x9FFF -> {
                    hanziInitial(ch)?.let(sb::append)
                }
            }
        }
        return sb.toString()
    }

    private fun hanziInitial(ch: Char): Char? {
        val bytes = ch.toString().toByteArray(GBK)
        if (bytes.size != 2) return null
        val b0 = (bytes[0].toInt() and 0xFF) - 160
        val b1 = (bytes[1].toInt() and 0xFF) - 160
        if (b0 < 16 || b0 > 55) return null
        val code = b0 * 100 + b1
        for (i in INITIALS.indices) {
            val upper = if (i + 1 < BOUNDARIES.size) BOUNDARIES[i + 1] else 5590
            if (code >= BOUNDARIES[i] && code < upper) {
                return INITIALS[i]
            }
        }
        return null
    }

    fun matchesTitleOrPinyin(title: String, queryRaw: String): Boolean {
        val qTrim = queryRaw.trim()
        if (qTrim.isEmpty() || title.isBlank()) return false
        val qNorm = normalize(qTrim)
        val tNorm = normalize(title)
        if (qNorm.isNotEmpty() && tNorm.contains(qNorm)) return true
        if (ASCII_QUERY_REGEX.matches(qTrim)) {
            val initials = toPinyinInitials(title)
            if (initials.contains(qTrim.uppercase())) return true
        }
        return false
    }

    fun textRelevance(
        title: String,
        queryRaw: String,
        actors: List<String> = emptyList(),
        director: String = "",
        genres: List<String> = emptyList(),
        unifiedCategory: String = "",
        synopsis: String = ""
    ): Int {
        val qTrim = queryRaw.trim()
        val qNorm = normalize(qTrim)
        val tNorm = normalize(title)
        if (qNorm.isEmpty() || tNorm.isEmpty()) return 0

        if (!qTrim.contains("解说") && RECAP_REGEX.containsMatchIn(title)) {
            return 0
        }

        if (tNorm == qNorm) return 1000

        val qRoot = SimilarMediaRanker.extractFranchiseRoot(toSimplified(qTrim))
        val tRoot = SimilarMediaRanker.extractFranchiseRoot(toSimplified(title))
        if (qRoot.length >= 2 && tRoot == qRoot) return 920

        if (tNorm.startsWith(qNorm)) return 820

        val isAscii = ASCII_QUERY_REGEX.matches(qTrim)
        if (isAscii) {
            val qUpper = qTrim.uppercase()
            val initials = toPinyinInitials(title)
            if (initials == qUpper) return 800
            if (initials.startsWith(qUpper)) return 760
            if (initials.contains(qUpper)) return 620
        }

        if (tNorm.contains(qNorm)) return 660

        val tokens = qTrim.split(Regex("\\s+")).map(::normalize).filter { it.isNotEmpty() }
        if (tokens.size >= 2 && tokens.all { tNorm.contains(it) }) return 580

        if (qNorm.length >= 3 && qNorm.startsWith(tNorm) && tNorm.length >= 2) return 500

        if (director.isNotBlank() && normalize(director).contains(qNorm)) return 460
        if (actors.any { normalize(it).contains(qNorm) }) return 460

        if (unifiedCategory.isNotBlank() && normalize(unifiedCategory).contains(qNorm)) return 380
        if (genres.any { normalize(it).contains(qNorm) }) return 380
        val themeTags = SimilarMediaRanker.extractThemeTags(
            title = title,
            rawCategory = unifiedCategory,
            unifiedCategory = unifiedCategory,
            genres = genres,
            synopsis = synopsis,
            kind = MediaKind.SERIES
        )
        if (themeTags.any { normalize(it).contains(qNorm) || qNorm.contains(normalize(it).take(2)) && qNorm.length >= 2 }) {
            return 380
        }

        if (qNorm.length >= 2 && synopsis.isNotBlank() && normalize(synopsis).contains(qNorm)) {
            return 320
        }

        if (qNorm.length >= 4) {
            val qSet = qNorm.toSet()
            val tSet = tNorm.toSet()
            val overlap = qSet.intersect(tSet).size.toDouble() / qSet.size.toDouble()
            if (overlap >= 0.75) return 280
        }

        return 0
    }

    fun scoreItem(
        item: MediaItem,
        queryRaw: String,
        unifiedCategory: String = item.rawCategory,
        rankScore: Double = 0.0,
        tmdbRating: Double? = null,
        preferNonShortDrama: Boolean = true
    ): Int {
        val base = textRelevance(
            title = item.title,
            queryRaw = queryRaw,
            actors = item.cast,
            director = item.director,
            genres = item.genres,
            unifiedCategory = unifiedCategory.ifBlank { item.rawCategory },
            synopsis = item.synopsis
        )
        if (base <= 0) return 0

        var bonus = 0
        bonus += min(item.routes.size, 10) * 6
        if (preferNonShortDrama && !item.isShortDrama) bonus += 25
        val rating = item.primaryScore() ?: tmdbRating
        if (rating != null) {
            bonus += ((rating - 5.5).coerceIn(0.0, 4.0) * 8.0).toInt()
        }
        if (!item.posterUrl.isNullOrBlank()) bonus += 15
        if ((item.year ?: 0) >= 2023) bonus += 8
        bonus += (rankScore.coerceIn(0.0, 100.0) * 0.05).toInt()

        return base + bonus.coerceAtMost(140)
    }

    fun isHeroMatch(top: MediaItem, queryRaw: String): Boolean {
        return textRelevance(
            title = top.title,
            queryRaw = queryRaw,
            actors = top.cast,
            director = top.director
        ) >= 650
    }

    fun suggestQueryFallback(raw: String): String? {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return null
        val cleaned = FALLBACK_NOISE_REGEX.replace(trimmed, " ")
            .replace(Regex("[（）()【】\\[\\]]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
        if (cleaned.length >= 2 && cleaned != trimmed) {
            return cleaned
        }
        if (trimmed.contains(' ')) {
            val firstToken = trimmed.split(Regex("\\s+")).firstOrNull()?.trim().orEmpty()
            if (firstToken.length >= 2 && firstToken != trimmed) {
                return firstToken
            }
        }
        if (trimmed.length >= 5) {
            val shorter = trimmed.take(3).trim()
            if (shorter.length >= 2 && shorter != trimmed) return shorter
        }
        return null
    }

    fun buildGuessYouWant(
        candidates: List<BlindBoxCandidate>,
        tasteSignals: List<TasteSignal>,
        watchedMediaIds: Set<String> = emptySet(),
        watchedTitleRoots: Set<String> = emptySet(),
        page: Int = 0,
        limit: Int = 6
    ): List<SearchGuessItem> {
        if (limit <= 0) return emptyList()
        val playable = candidates
            .filter { it.playableSourceCount > 0 && !it.media.isShortDrama && it.media.title.isNotBlank() }
            .distinctBy { normalize(it.media.title) }
        if (playable.isEmpty()) return emptyList()

        val themeWeights = mutableMapOf<String, Double>()
        val kindWeights = mutableMapOf<MediaKind, Double>()
        val regionWeights = mutableMapOf<String, Double>()
        var weightedYearSum = 0.0
        var positiveYearWeight = 0.0
        var hasTaste = false

        for (sig in tasteSignals) {
            if (sig.weight == 0.0) continue
            if (sig.weight > 0.0) hasTaste = true
            val tags = SimilarMediaRanker.extractThemeTags(
                title = sig.title,
                rawCategory = sig.rawCategory,
                unifiedCategory = sig.unifiedCategory,
                genres = sig.genres,
                synopsis = sig.synopsis,
                kind = sig.kind ?: MediaKind.SERIES
            )
            tags.forEach { t -> themeWeights[t] = (themeWeights[t] ?: 0.0) + sig.weight }
            sig.kind?.let { k -> kindWeights[k] = (kindWeights[k] ?: 0.0) + sig.weight }
            val reg = sig.region.trim().take(2)
            if (reg.isNotEmpty()) regionWeights[reg] = (regionWeights[reg] ?: 0.0) + sig.weight
            if (sig.year != null && sig.weight > 0.0) {
                weightedYearSum += sig.year * sig.weight
                positiveYearWeight += sig.weight
            }
        }
        val yearCenter = if (positiveYearWeight > 0.0) weightedYearSum / positiveYearWeight else null
        val maxTheme = themeWeights.values.maxOfOrNull { kotlin.math.abs(it) }?.coerceAtLeast(1.0) ?: 1.0
        val maxKind = kindWeights.values.maxOfOrNull { kotlin.math.abs(it) }?.coerceAtLeast(1.0) ?: 1.0
        val maxRank = playable.maxOfOrNull { it.rankScore.coerceAtLeast(it.hotScore) }?.takeIf { it > 0.0 } ?: 1.0

        val ranked = playable.map { cand ->
            val m = cand.media
            val tags = SimilarMediaRanker.extractThemeTags(
                title = m.title,
                rawCategory = m.rawCategory,
                unifiedCategory = cand.unifiedCategory,
                genres = m.genres,
                synopsis = m.synopsis,
                kind = m.kind
            )
            var tasteHit = 0.0
            for (tag in tags) {
                val w = themeWeights[tag] ?: continue
                tasteHit += (w / maxTheme).coerceIn(-1.0, 1.0) * 18.0
            }
            kindWeights[m.kind]?.let { kw ->
                tasteHit += (kw / maxKind).coerceIn(-1.0, 1.0) * 10.0
            }
            val reg = m.region.trim().take(2)
            if (reg.isNotEmpty() && (regionWeights[reg] ?: 0.0) > 0.0) tasteHit += 4.0
            if (yearCenter != null && m.year != null) {
                val d = (m.year - yearCenter) / 10.0
                tasteHit += 4.0 * exp(-(d * d))
            }

            val rating = m.primaryScore() ?: cand.tmdbRating
            val quality = (if (rating != null) (rating - 5.5).coerceIn(0.0, 4.0) * 5.0 else 0.0) +
                ((cand.rankScore.coerceAtLeast(cand.hotScore) / maxRank).coerceIn(0.0, 1.0) * 14.0) +
                (if (!m.posterUrl.isNullOrBlank()) 5.0 else 0.0)

            val root = SimilarMediaRanker.extractFranchiseRoot(toSimplified(m.title))
            val isWatched = m.id in watchedMediaIds || (root.length >= 2 && root in watchedTitleRoots)
            val score = tasteHit + quality - (if (isWatched) 35.0 else 0.0)

            val reason = when {
                hasTaste && tasteHit >= 10.0 -> "合你口味"
                rating != null && rating >= 8.0 -> "高分"
                else -> "热播"
            }
            Triple(cand, score, reason)
        }.sortedByDescending { it.second }

        val pool = ranked.take(min(ranked.size, limit * 3))
        if (pool.isEmpty()) return emptyList()
        val start = ((page.coerceAtLeast(0)) * limit) % pool.size
        val picked = mutableListOf<SearchGuessItem>()
        val count = min(limit, pool.size)
        for (i in 0 until count) {
            val (cand, _, reason) = pool[(start + i) % pool.size]
            picked.add(
                SearchGuessItem(
                    keyword = cand.media.title,
                    reasonTag = reason,
                    mediaId = cand.media.id
                )
            )
        }
        return picked
    }
}
