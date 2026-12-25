package com.reel.core.model

/**
 * Unified HD cover URL upgrader & fallback resolver shared across Phone, Pad, and TV.
 *
 * Strips known low-res thumbnail resize suffixes for Douban, TMDB, iQiyi, Tencent, Youku,
 * MangoTV, and common CMS/OSS image CDNs while keeping a safe fallback chain to the raw URL
 * if an upgraded CDN variant returns 404.
 */
object PosterUrlUpgrader {
    const val DOUBAN_REFERER = "https://movie.douban.com/"
    const val DEFAULT_USER_AGENT =
        "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/126.0 Mobile Safari/537.36"

    private val QPIC_SIZE_SUFFIX = Regex("/(?:120|150|180|200|220|240|260|300|332|350|400)$")
    private val IQIYI_POSTER_SUFFIX = Regex("_(?:120_160|150_200|180_236|195_260|220_308|240_320|260_360|280_380)\\.")
    private val IQIYI_BACKDROP_SUFFIX = Regex("_(?:284_160|320_180|360_202|480_270)\\.")
    private val MGTV_SIZE_SUFFIX = Regex("_\\d{2,3}x\\d{2,3}(?=\\.(?:jpg|jpeg|png|webp))", RegexOption.IGNORE_CASE)
    private val OSS_THUMB_QUERY = Regex("[?&](?:imageView2|imageMogr2|x-oss-process|w|width|h|height)=[^&]*", RegexOption.IGNORE_CASE)
    private val YOUKU_THUMB_SUFFIX = Regex("!(?:w\\d+|h\\d+|\\d+x\\d+|small|mid).*$", RegexOption.IGNORE_CASE)

    fun upgrade(raw: String?, isBackdrop: Boolean = false): String {
        val url = raw?.trim().orEmpty()
        if (url.isBlank()) return ""
        val lower = url.lowercase()
        return when {
            lower.contains("doubanio.com") -> url
                .replace("/view/photo/s_ratio_poster/", "/view/photo/l_ratio_poster/")
                .replace("/view/photo/m_ratio_poster/", "/view/photo/l_ratio_poster/")
                .replace("/view/photo/sqxs/", "/view/photo/l_ratio_poster/")
                .replace("/view/subject/s/", "/view/subject/l/")
                .replace("/view/subject/m/", "/view/subject/l/")

            lower.contains("image.tmdb.org") -> {
                val target = if (isBackdrop) "/w1280/" else "/w780/"
                url
                    .replace("/w92/", target)
                    .replace("/w154/", target)
                    .replace("/w185/", target)
                    .replace("/w300/", target)
                    .replace("/w342/", target)
                    .replace("/w500/", target)
                    .replace(if (isBackdrop) "/w780/" else "/w92/", target)
            }

            lower.contains("iqiyipic.com") || lower.contains("qiyipic.com") -> {
                if (isBackdrop) {
                    url.replace(IQIYI_BACKDROP_SUFFIX, "_720_405.")
                } else {
                    url.replace(IQIYI_POSTER_SUFFIX, "_480_640.")
                        .replace(IQIYI_BACKDROP_SUFFIX, "_720_405.")
                }
            }

            lower.contains("qpic.cn") && (lower.contains("vcover_vt_pic") || lower.contains("vcover_hz_pic")) ->
                url.replace(QPIC_SIZE_SUFFIX, "/0")

            lower.contains("mgtv.com") || lower.contains("hitv.com") ->
                url.replace(MGTV_SIZE_SUFFIX, "")

            lower.contains("ykimg.com") || lower.contains("youku.com") ->
                url.replace(YOUKU_THUMB_SUFFIX, "")

            lower.contains("imageView2".lowercase()) ||
                lower.contains("imageMogr2".lowercase()) ||
                lower.contains("x-oss-process") -> {
                val cleaned = url.replace(OSS_THUMB_QUERY, "")
                    .replace("?&", "?")
                    .trimEnd('?', '&')
                cleaned.ifBlank { url }
            }

            else -> url
        }
    }

    /**
     * Returns an ordered fallback chain: [upgradedUrl, rawUrl] (deduplicated).
     */
    fun fallbackChain(raw: String?, isBackdrop: Boolean = false): List<String> {
        val original = raw?.trim().orEmpty()
        if (original.isBlank()) return emptyList()
        val upgraded = upgrade(original, isBackdrop = isBackdrop)
        return if (upgraded.isNotBlank() && upgraded != original) {
            listOf(upgraded, original)
        } else {
            listOf(original)
        }
    }

    /**
     * Resolves the appropriate HTTP Referer header for anti-hotlink CDNs (e.g. Douban).
     */
    fun resolveReferer(url: String?, explicitReferer: String? = null): String? {
        if (!explicitReferer.isNullOrBlank()) return explicitReferer
        val u = url.orEmpty()
        return when {
            u.contains("doubanio.com", ignoreCase = true) -> DOUBAN_REFERER
            else -> null
        }
    }

    fun isHighRes(url: String?): Boolean {
        if (url.isNullOrBlank()) return false
        val u = url.lowercase()
        if (u.contains("s_ratio_poster") || u.contains("m_ratio_poster") ||
            u.contains("/subject/s/") || u.contains("/subject/m/") ||
            u.contains("_180_") || u.contains("_195_") || u.contains("_220_") || u.contains("_260_") ||
            u.contains("/220") || u.contains("/260") || u.contains("w=180") || u.contains("w=200") ||
            u.contains("/w185/") || u.contains("/w300/") || u.contains("/w342/")
        ) {
            return false
        }
        return u.contains("image.tmdb.org") ||
            (u.contains("doubanio.com") && (u.contains("l_ratio_poster") || u.contains("/subject/l/"))) ||
            u.contains("_480_640.") || u.contains("_720_405.") ||
            (u.contains("qpic.cn") && u.endsWith("/0"))
    }
}
