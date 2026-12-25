package com.reel.core.metadata

data class CleanedTitle(
    val title: String,
    val year: Int? = null,
    val season: Int? = null,
    val edition: String = ""
) {
    fun isEditionCompatibleWith(candidate: CleanedTitle): Boolean {
        if (edition.isBlank()) return true
        return candidate.edition == edition
    }
}

object TitleCleaner {
    const val EDITION_MANDARIN = "MANDARIN"
    const val EDITION_CANTONESE = "CANTONESE"
    const val EDITION_ENGLISH = "ENGLISH"
    const val EDITION_JAPANESE = "JAPANESE"

    private val MANDARIN_REGEX = Regex("普通话版|普通话|国语版|国语|中配|中文配音|国配")
    private val CANTONESE_REGEX = Regex("粤语版|粤语|港配")
    private val ENGLISH_REGEX = Regex("英语版|英文版|英语|英配|原声英字")
    private val JAPANESE_REGEX = Regex("日语版|日配|日语")

    private val YEAR_REGEX = Regex("[(\\[（【\\s.]*(19\\d{2}|20\\d{2})[)\\]）】\\s.]*")
    private val CN_SEASON_REGEX = Regex("第([一二三四五六七八九十\\d]+)季")
    private val EN_SEASON_REGEX = Regex("(?i)\\bS(\\d{1,2})\\b")
    private val NOISE_REGEX = Regex(
        "(?i)(4K修复版|4K|2160P|1080P|720P|HD|BD|WEB-?DL|REMUX|蓝光|超清|高清|抢先版|枪版|修复版|导演剪辑版|加长版|中字|双字|中英双字|原声英字|普通话版|普通话|国语版|粤语版|英语版|英文版|日语版|配音版|中配|中文配音|国配|港配|英配|日配|国语|粤语|日语|英语|更新至\\d+集?|全\\d+集|完结|第\\d+集)"
    )
    private val EMPTY_BRACKETS = Regex("[(\\[（【]\\s*[)\\]）】]")

    fun detectEdition(rawTitle: String): String = when {
        MANDARIN_REGEX.containsMatchIn(rawTitle) -> EDITION_MANDARIN
        CANTONESE_REGEX.containsMatchIn(rawTitle) -> EDITION_CANTONESE
        ENGLISH_REGEX.containsMatchIn(rawTitle) -> EDITION_ENGLISH
        JAPANESE_REGEX.containsMatchIn(rawTitle) -> EDITION_JAPANESE
        else -> ""
    }

    fun clean(rawTitle: String): CleanedTitle {
        var text = rawTitle.trim()
        val edition = detectEdition(text)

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
            season = season,
            edition = edition
        )
    }

    private fun parseChineseNum(s: String): Int? = s.toIntOrNull() ?: when (s) {
        "一" -> 1; "二" -> 2; "三" -> 3; "四" -> 4; "五" -> 5
        "六" -> 6; "七" -> 7; "八" -> 8; "九" -> 9; "十" -> 10
        else -> null
    }
}
