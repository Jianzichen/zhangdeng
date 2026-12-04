package com.reel.core.data.home

import com.reel.core.model.*

data class SiteVerticalProfile(
    val verticalKind: ContentKind,
    val isPureNonVideoVertical: Boolean,
    val isToolShell: Boolean = false,
    val reason: String = ""
) {
    /**
     * Per Chen's requirement #1:
     * Pre-skip during Home aggregation applies ONLY to pure non-video verticals
     * (MUSIC / SPORTS / KIDS / AUDIO / LIFESTYLE / OTHER_NON_VIDEO) and tool shells.
     * NEVER skip SHORT_DRAMA or ANIME vertical sites (Short Drama shelf & Hot List depend on them).
     */
    val shouldPreSkipInHomeAggregation: Boolean
        get() = isToolShell || (isPureNonVideoVertical && verticalKind != ContentKind.SHORT_DRAMA && !verticalKind.hotListEligible)
}

data class EntryClassificationInput(
    val siteKey: String,
    val rawCategory: String,
    val siteProfile: SiteVerticalProfile
)

data class ContentClassificationResult(
    val kind: ContentKind,
    val signal: ContentKindSignal,
    val reason: String
)

/**
 * Local-only content classifier for Home Hot List filtering (Appendix §1-§3).
 * - Zero network requests, zero LLM calls, single local constant keyword table.
 * - Priority: 1. TMDB -> 2. Item Category -> 3. Site Vertical -> 4. UNKNOWN.
 * - Multi-source conflict resolution: any video/general site hitting an eligible kind wins;
 *   pure non-video vertical sites only participate in fallback (Priority 3) and cannot elevate a film.
 */
object ContentClassifier {

    private data class KeywordRule(
        val kind: ContentKind,
        val keywords: List<String>,
        val wordBoundaryEnglish: List<String> = emptyList()
    )

    /**
     * Single constant mapping table (category name -> ContentKind).
     * Order matters: specific exclusions (e.g. 电影解说, 预告片, 伦理片, 戏曲, 儿歌)
     * MUST be checked before broad eligible terms (电影, 动漫, 剧).
     */
    private val CATEGORY_RULES: List<KeywordRule> = listOf(
        // Specific non-video compounds that contain video words (must precede MOVIE/TV/ANIME)
        KeywordRule(
            kind = ContentKind.OTHER_NON_VIDEO,
            keywords = listOf(
                "电影解说", "影视解说", "解说", "预告片", "预告", "伦理片", "伦理",
                "直播", "新闻", "资讯", "教育", "课程", "课堂", "小学", "初中", "高中"
            ),
            wordBoundaryEnglish = listOf("news", "course", "edu")
        ),
        // Short drama / comic drama (isolated into Short Drama shelf, excluded from Hot List)
        KeywordRule(
            kind = ContentKind.SHORT_DRAMA,
            keywords = listOf("短剧", "漫剧", "漫短", "微短剧", "竖屏剧", "ai漫剧", "ai漫", "爽剧", "女频", "男频", "manju", "duanju")
        ),
        // Kids rhymes / early learning (explicitly checked before ANIME; 少儿动漫 handled below by ANIME before 少儿)
        KeywordRule(
            kind = ContentKind.KIDS,
            keywords = listOf("儿歌", "启蒙", "宝宝", "贝贝", "兔兔", "幼儿", "早教", "儿童教学", "少儿教学", "children", "kids")
        ),
        // Music / KTV / Opera (戏曲 -> MUSIC per confirmed decision #4)
        KeywordRule(
            kind = ContentKind.MUSIC,
            keywords = listOf("音乐", "ktv", "演唱会", "戏曲", "舞曲", "歌曲", "儿歌mv", "music"),
            wordBoundaryEnglish = listOf("mv")
        ),
        // Sports
        KeywordRule(
            kind = ContentKind.SPORTS,
            keywords = listOf("体育", "足球", "篮球", "网球", "斯诺克", "赛事", "wwe", "nba", "cba", "sport")
        ),
        // Audio / Audiobooks / Radio
        KeywordRule(
            kind = ContentKind.AUDIO,
            keywords = listOf("听书", "有声", "相声", "评书", "广播", "电台", "audio", "pingshu"),
            wordBoundaryEnglish = listOf("book")
        ),
        // Lifestyle / Square Dance / Fitness / Tutorials
        KeywordRule(
            kind = ContentKind.LIFESTYLE,
            keywords = listOf("广场舞", "跳舞", "舞蹈", "健身", "教程", "教学", "美食", "生活技巧", "dance")
        ),
        // Eligible #5: Documentary (includes both 纪录片 and 量子/非凡's 记录片)
        KeywordRule(
            kind = ContentKind.DOCUMENTARY,
            keywords = listOf("纪录片", "记录片", "纪录", "记录", "documentary")
        ),
        // Eligible #3: Anime (checked BEFORE generic 少儿/儿童 so 少儿动漫 / 动画片 -> ANIME per §1)
        KeywordRule(
            kind = ContentKind.ANIME,
            keywords = listOf("动漫", "动画", "番剧", "国漫", "日漫", "anime")
        ),
        // Remaining Kids terms (when NOT 动漫/动画)
        KeywordRule(
            kind = ContentKind.KIDS,
            keywords = listOf("少儿", "儿童")
        ),
        // Eligible #4: Variety
        KeywordRule(
            kind = ContentKind.VARIETY,
            keywords = listOf("综艺", "真人秀", "脱口秀", "晚会", "variety")
        ),
        // Eligible #2: TV Series
        KeywordRule(
            kind = ContentKind.TV,
            keywords = listOf(
                "电视剧", "剧集", "连续剧", "国产剧", "大陆剧", "陆剧", "港剧", "香港剧",
                "台剧", "台湾剧", "韩剧", "韩国剧", "日剧", "日本剧", "美剧", "欧美剧",
                "泰剧", "泰国剧", "海外剧", "网剧"
            ),
            wordBoundaryEnglish = listOf("tv", "drama", "series")
        ),
        // Eligible #1: Movie
        KeywordRule(
            kind = ContentKind.MOVIE,
            keywords = listOf(
                "电影", "动作片", "喜剧片", "爱情片", "科幻片", "恐怖片", "剧情片",
                "战争片", "悬疑片", "犯罪片", "灾难片", "武侠片", "奇幻片", "冒险片",
                "惊悚片", "传记片", "历史片", "家庭片", "电影片", "movie"
            )
        )
    )

    private val TOOL_SHELL_KEYWORDS = listOf(
        "配置", "panconfig", "mypan", "我的网盘", "push_agent", "pushguard", "推送",
        "alist", "webdav", "diyvod", "盘搜", "全盘", "爱盘", "九七┃综合", "卡卡┃综合",
        "fakeai115", "doubanguard", "newdouban"
    )

    fun classifyCategoryName(rawCategory: String): ContentKind {
        val text = rawCategory.trim().lowercase()
        if (text.isBlank()) return ContentKind.UNKNOWN
        for (rule in CATEGORY_RULES) {
            if (rule.keywords.any { text.contains(it) }) return rule.kind
            if (rule.wordBoundaryEnglish.any { kw -> Regex("(^|[^a-z])$kw([^a-z]|$)").containsMatchIn(text) }) {
                return rule.kind
            }
        }
        return ContentKind.UNKNOWN
    }

    /**
     * Derives a site's vertical profile from its category list + site name/api tokens.
     * Does NOT hardcode a list of site names.
     */
    fun deriveSiteVertical(
        site: SiteConfig,
        siteCategories: List<CategoryItem> = emptyList()
    ): SiteVerticalProfile {
        val metaText = "${site.key} ${site.name} ${site.api}".lowercase()

        // Tool/config/push shells (not video providers for Home aggregation)
        if (TOOL_SHELL_KEYWORDS.any { metaText.contains(it) } ||
            site.name.contains("免费分享") ||
            site.name.contains("更新日期")
        ) {
            return SiteVerticalProfile(
                verticalKind = ContentKind.UNKNOWN,
                isPureNonVideoVertical = false,
                isToolShell = true,
                reason = "tool_shell"
            )
        }

        // Bilibili collection (哔哩合集) mixes tutorials/music/video -> UNKNOWN, rely only on item category or TMDB
        if (site.name.contains("合集") && !site.name.contains("影视")) {
            return SiteVerticalProfile(
                verticalKind = ContentKind.UNKNOWN,
                isPureNonVideoVertical = false,
                reason = "mixed_collection"
            )
        }

        // 1. Check site category list uniformity (if all known categories map to a single vertical)
        if (siteCategories.isNotEmpty()) {
            val mapped = siteCategories.map { classifyCategoryName(it.name) }.filter { it != ContentKind.UNKNOWN }.distinct()
            if (mapped.size == 1) {
                val single = mapped.first()
                return SiteVerticalProfile(
                    verticalKind = single,
                    isPureNonVideoVertical = !single.hotListEligible,
                    reason = "uniform_categories:${single.name}"
                )
            }
            // If site has multiple distinct eligible video categories (e.g. Movie + TV + Anime), it's a general video site
            if (mapped.count { it.hotListEligible } >= 2) {
                return SiteVerticalProfile(
                    verticalKind = ContentKind.UNKNOWN,
                    isPureNonVideoVertical = false,
                    reason = "general_video_site"
                )
            }
        }

        // 2. Derive from generic site name / spider api class vertical semantics
        val apiAndName = "${site.name} ${site.api}"
        val lower = apiAndName.lowercase()

        // Explicit non-video vertical checks first (note: 跳舞教学 / 戏曲秒播 / 蜻蜓电台 have MusicAi prefix!)
        return when {
            lower.contains("跳舞") || lower.contains("舞蹈") || lower.contains("广场舞") || lower.contains("教学") || lower.contains("dance") ->
                SiteVerticalProfile(ContentKind.LIFESTYLE, isPureNonVideoVertical = true, reason = "site_meta:LIFESTYLE")
            lower.contains("听书") || lower.contains("电台") || lower.contains("有声") || lower.contains("book") || lower.contains("qingting") ->
                SiteVerticalProfile(ContentKind.AUDIO, isPureNonVideoVertical = true, reason = "site_meta:AUDIO")
            lower.contains("儿歌") || lower.contains("宝宝") || lower.contains("children") || lower.contains("kids") ->
                SiteVerticalProfile(ContentKind.KIDS, isPureNonVideoVertical = true, reason = "site_meta:KIDS")
            lower.contains("教育") || lower.contains("课堂") || lower.contains("小学") || lower.contains("初中") || lower.contains("高中") ->
                SiteVerticalProfile(ContentKind.OTHER_NON_VIDEO, isPureNonVideoVertical = true, reason = "site_meta:EDUCATION")
            lower.contains("直播") || lower.contains("liveai") ->
                SiteVerticalProfile(ContentKind.OTHER_NON_VIDEO, isPureNonVideoVertical = true, reason = "site_meta:LIVE")
            lower.contains("体育") || lower.contains("wwe") || lower.contains("sport") ->
                SiteVerticalProfile(ContentKind.SPORTS, isPureNonVideoVertical = true, reason = "site_meta:SPORTS")
            lower.contains("音乐") || lower.contains("ktv") || lower.contains("戏曲") || lower.contains("舞曲") || lower.contains("歌曲") || lower.contains("music") || lower.contains("biliych") ->
                SiteVerticalProfile(ContentKind.MUSIC, isPureNonVideoVertical = true, reason = "site_meta:MUSIC")
            lower.contains("短剧") || lower.contains("漫剧") || lower.contains("漫短") || lower.contains("manju") || lower.contains("duanju") ->
                SiteVerticalProfile(ContentKind.SHORT_DRAMA, isPureNonVideoVertical = true, reason = "site_meta:SHORT_DRAMA")
            lower.contains("动漫") || lower.contains("anime") ->
                SiteVerticalProfile(ContentKind.ANIME, isPureNonVideoVertical = false, reason = "site_meta:ANIME")
            lower.contains("韩剧") ->
                SiteVerticalProfile(ContentKind.TV, isPureNonVideoVertical = false, reason = "site_meta:TV")
            else ->
                SiteVerticalProfile(ContentKind.UNKNOWN, isPureNonVideoVertical = false, reason = "general_or_unknown")
        }
    }

    /**
     * Classifies a merged film using the strict 4-level priority and conflict resolution rules (§2).
     */
    fun classifyFilm(
        tmdbId: Int?,
        tmdbMediaKind: MediaKind?,
        entries: List<EntryClassificationInput>
    ): ContentClassificationResult {
        // Priority 1: TMDB match type (strongest signal)
        if (tmdbId != null) {
            val tmdbKind = when (tmdbMediaKind) {
                MediaKind.MOVIE -> ContentKind.MOVIE
                MediaKind.ANIME -> ContentKind.ANIME
                MediaKind.VARIETY -> ContentKind.VARIETY
                MediaKind.DOCUMENTARY -> ContentKind.DOCUMENTARY
                MediaKind.SERIES, null -> ContentKind.TV
            }
            return ContentClassificationResult(
                kind = tmdbKind,
                signal = ContentKindSignal.TMDB,
                reason = "tmdb:$tmdbId:${tmdbKind.name}"
            )
        }

        // Priority 2: Item-level category name
        // Conflict resolution (§2): any video/general site entry hitting an eligible kind wins.
        // Pure non-video vertical sites CANNOT elevate a film into Hot List.
        val videoOrGeneralEntries = entries.filter { !it.siteProfile.isPureNonVideoVertical && !it.siteProfile.isToolShell }
        for (entry in videoOrGeneralEntries) {
            val k = classifyCategoryName(entry.rawCategory)
            if (k.hotListEligible) {
                return ContentClassificationResult(
                    kind = k,
                    signal = ContentKindSignal.ITEM_CATEGORY,
                    reason = "item_cat:${entry.siteKey}:${entry.rawCategory}"
                )
            }
        }
        // Check if any entry has an explicit non-eligible item category (e.g. SHORT_DRAMA / SPORTS / OTHER_NON_VIDEO)
        for (entry in entries) {
            val k = classifyCategoryName(entry.rawCategory)
            if (k != ContentKind.UNKNOWN && !k.hotListEligible) {
                return ContentClassificationResult(
                    kind = k,
                    signal = ContentKindSignal.ITEM_CATEGORY,
                    reason = "item_cat:${entry.siteKey}:${entry.rawCategory}"
                )
            }
        }

        // Priority 3: Site vertical fallback
        // Prefer eligible video verticals (e.g. ANIME / TV) from video sites; otherwise non-video vertical.
        val eligibleVertical = videoOrGeneralEntries.firstOrNull { it.siteProfile.verticalKind.hotListEligible }
        if (eligibleVertical != null) {
            return ContentClassificationResult(
                kind = eligibleVertical.siteProfile.verticalKind,
                signal = ContentKindSignal.SITE_VERTICAL,
                reason = "site_vertical:${eligibleVertical.siteKey}:${eligibleVertical.siteProfile.reason}"
            )
        }
        val anyVertical = entries.firstOrNull { it.siteProfile.verticalKind != ContentKind.UNKNOWN }
        if (anyVertical != null) {
            return ContentClassificationResult(
                kind = anyVertical.siteProfile.verticalKind,
                signal = ContentKindSignal.SITE_VERTICAL,
                reason = "site_vertical:${anyVertical.siteKey}:${anyVertical.siteProfile.reason}"
            )
        }

        // Priority 4: Insufficient signal -> UNKNOWN (excluded from Hot List)
        return ContentClassificationResult(
            kind = ContentKind.UNKNOWN,
            signal = ContentKindSignal.UNKNOWN,
            reason = "no_signal"
        )
    }
}
