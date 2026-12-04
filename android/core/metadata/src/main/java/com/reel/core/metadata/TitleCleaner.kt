package com.reel.core.metadata

data class CleanedTitle(
    val title: String,
    val year: Int? = null,
    val season: Int? = null
)

object TitleCleaner {
    private val YEAR_REGEX = Regex("[(\\[（【\\s.]*(19\\d{2}|20\\d{2})[)\\]）】\\s.]*")
    private val CN_SEASON_REGEX = Regex("第([一二三四五六七八九十\\d]+)季")
    private val EN_SEASON_REGEX = Regex("(?i)\\bS(\\d{1,2})\\b")
    private val NOISE_REGEX = Regex(
        "(?i)(4K修复版|4K|2160P|1080P|720P|HD|BD|WEB-?DL|REMUX|蓝光|超清|高清|抢先版|枪版|修复版|导演剪辑版|加长版|中字|双字|中英双字|国语|粤语|日语|英语|更新至\\d+集?|全\\d+集|完结|第\\d+集)"
    )
    private val EMPTY_BRACKETS = Regex("[(\\[（【]\\s*[)\\]）】]")

    fun clean(rawTitle: String): CleanedTitle {
        var text = rawTitle.trim()

        val yearMatch = YEAR_REGEX.find(text)
        val year = yearMatch?.groupValues?.getOrNull(1)?.toIntOrNull()
        if (yearMatch != null) {
            text = text.removeRange(yearMatch.range)
        }

        var season: Int? = null
        val cnSeason = CN_SEASON_REGEX.find(text)
        if (cnSeason != null) {
            season = parseChineseNum(cnSeason.groupValues[1])
            text = text.removeRange(cnSeason.range)
        } else {
            val enSeason = EN_SEASON_REGEX.find(text)
            if (enSeason != null) {
                season = enSeason.groupValues[1].toIntOrNull()
                text = text.removeRange(enSeason.range)
            }
        }

        text = text.replace(NOISE_REGEX, " ")
        text = text.replace(EMPTY_BRACKETS, " ")
        text = text.replace(Regex("[._\\[\\]()【】（）]+"), " ")
        text = text.replace(Regex("\\s+"), " ").trim()

        return CleanedTitle(
            title = text.ifBlank { rawTitle.trim() },
            year = year,
            season = season
        )
    }

    private fun parseChineseNum(s: String): Int? = s.toIntOrNull() ?: when (s) {
        "一" -> 1; "二" -> 2; "三" -> 3; "四" -> 4; "五" -> 5
        "六" -> 6; "七" -> 7; "八" -> 8; "九" -> 9; "十" -> 10
        else -> null
    }
}
