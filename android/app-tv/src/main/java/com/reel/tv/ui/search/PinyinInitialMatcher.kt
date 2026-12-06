package com.reel.tv.ui.search

import java.nio.charset.Charset

/**
 * Lightweight offline Hanzi-to-pinyin-initial matcher using standard GB2312 level-1
 * codepoint boundaries (zero external lexicon dependency, fast on low-RAM TV boxes).
 */
object PinyinInitialMatcher {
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

    fun toInitials(text: String): String {
        if (text.isBlank()) return ""
        val sb = StringBuilder(text.length)
        for (ch in text) {
            when {
                ch in 'A'..'Z' || ch in '0'..'9' -> sb.append(ch)
                ch in 'a'..'z' -> sb.append(ch.uppercaseChar())
                ch.code >= 0x4E00 && ch.code <= 0x9FFF -> {
                    val letter = hanziInitial(ch)
                    if (letter != null) sb.append(letter)
                }
            }
        }
        return sb.toString()
    }

    fun match(query: String, candidates: List<String>, limit: Int = 8): List<String> {
        val clean = query.trim().uppercase().filter { it.isLetterOrDigit() }
        if (clean.isBlank() || candidates.isEmpty()) return emptyList()
        val seen = LinkedHashSet<String>()
        val prefixMatches = mutableListOf<String>()
        val containsMatches = mutableListOf<String>()

        for (title in candidates) {
            if (!seen.add(title)) continue
            val initials = toInitials(title)
            when {
                title.contains(query.trim(), ignoreCase = true) || initials.startsWith(clean) -> {
                    prefixMatches += title
                }
                initials.contains(clean) -> {
                    containsMatches += title
                }
            }
            if (prefixMatches.size >= limit) break
        }
        return (prefixMatches + containsMatches).take(limit)
    }

    private fun hanziInitial(ch: Char): Char? {
        val bytes = ch.toString().toByteArray(GBK)
        if (bytes.size != 2) return null
        val b0 = (bytes[0].toInt() and 0xFF) - 160
        val b1 = (bytes[1].toInt() and 0xFF) - 160
        if (b0 < 16 || b0 > 55) return null
        val code = b0 * 100 + b1
        for (i in INITIALS.indices) {
            if (code >= BOUNDARIES[i] && code < BOUNDARIES[i + 1]) {
                return INITIALS[i]
            }
        }
        return null
    }
}
