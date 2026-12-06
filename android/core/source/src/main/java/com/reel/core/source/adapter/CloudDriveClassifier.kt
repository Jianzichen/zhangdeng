package com.reel.core.source.adapter

import com.reel.core.model.CloudDriveRule
import com.reel.core.model.PlayRoute
import com.reel.core.model.RouteClassification
import com.reel.core.model.RouteType
import com.reel.core.model.SiteConfig
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okio.ByteString.Companion.decodeBase64

/**
 * Extensible classifier separating DIRECT, PARSE, and CLOUD_DRIVE routes (Appendix §4).
 */
object CloudDriveClassifier {
    private val DIRECT_MEDIA_EXTENSIONS = listOf(".m3u8", ".mp4", ".flv", ".mkv", ".mpd", ".webm", ".ts")

    val DEFAULT_RULES: List<CloudDriveRule> = listOf(
        CloudDriveRule("quark", "夸克网盘", listOf("pan.quark.cn", "quark.cn"), listOf("夸克", "quark", "eyjhijoicxvhcm")),
        CloudDriveRule("uc", "UC网盘", listOf("drive.uc.cn", "fast.uc.cn"), listOf("uc网盘", "优汐", "uc盘", "uc://")),
        CloudDriveRule("aliyun", "阿里云盘", listOf("aliyundrive.com", "alipan.com"), listOf("阿里", "alipan", "aliyundrive", "ali://")),
        CloudDriveRule("baidu", "百度网盘", listOf("pan.baidu.com", "yun.baidu.com"), listOf("百度网盘", "度盘", "baidu")),
        CloudDriveRule("115", "115网盘", listOf("115.com", "115cdn.com", "anxia.com"), listOf("115网盘", "115盘", "115分享", "115┃")),
        CloudDriveRule("pikpak", "PikPak", listOf("mypikpak.com", "pikpak.me"), listOf("pikpak")),
        CloudDriveRule("189", "天翼云盘", listOf("cloud.189.cn"), listOf("天翼", "189云")),
        CloudDriveRule("139", "移动云盘", listOf("caiyun.139.com", "yun.139.com"), listOf("移动云盘", "移动云", "逸动", "yidong", "139云")),
        CloudDriveRule("123pan", "123云盘", listOf("123pan.com", "123684.com", "123865.com"), listOf("123云盘", "123网盘", "123盘")),
        CloudDriveRule("pan", "网盘", emptyList(), listOf("网盘", "云盘", "玩偶", "wogg", "push://", "proxy://"))
    )

    private val CLOUD_OR_META_SITE_KEYWORDS = listOf(
        "夸克", "quark", "阿里", "ali", "优汐", "uc", "115", "天翼", "百度",
        "123pan", "123盘", "移动云", "逸动", "yidong",
        "网盘", "玩偶", "wogg", "云盘", "盘库", "盘迷", "盘搜", "全盘", "爱盘", "九七", "卡卡", "原盘",
        "豆瓣", "douban", "push", "推送", "配置", "panconfig", "mypan",
        "pansoo", "aipanso", "quanpan", "haiyin", "sokaka",
        "┃4k", "4k💓", "emby", "alist", "webdav", "diy",
        "花卷", "虎斑", "木偶", "蜡笔", "蜗牛", "立播", "剧透", "快影", "观影", "七味", "多多"
    )

    fun isCloudOrMetaSiteText(text: String): Boolean {
        val lower = text.lowercase()
        return CLOUD_OR_META_SITE_KEYWORDS.any { lower.contains(it) }
    }

    fun isCloudOrMetaSite(site: SiteConfig): Boolean =
        isCloudOrMetaSiteText("${site.name} ${site.api} ${site.key}")

    fun isCloudRoute(route: PlayRoute): Boolean {
        if (route.routeType == RouteType.CLOUD_DRIVE) return true
        val sample = route.episodes.firstOrNull()?.playUrl.orEmpty()
        if (classify(sample, route.flag, route.siteName).type == RouteType.CLOUD_DRIVE) return true
        return isCloudOrMetaSiteText("${route.siteKey} ${route.siteName} ${route.flag}")
    }

    @Volatile
    private var rules: List<CloudDriveRule> = DEFAULT_RULES

    fun registerRules(extraRules: List<CloudDriveRule>) {
        rules = DEFAULT_RULES + extraRules
    }

    fun classify(sampleUrl: String, flag: String = "", siteName: String = ""): RouteClassification {
        val cleanUrl = sampleUrl.substringBefore('|').trim()
        val host = cleanUrl.toHttpUrlOrNull()?.host?.lowercase().orEmpty()
        val decodedPrefix = if (cleanUrl.startsWith("eyJ")) {
            runCatching {
                val b64 = cleanUrl.take(160).let { s ->
                    val rem = s.length % 4
                    if (rem == 0) s else s + "=".repeat(4 - rem)
                }
                b64.decodeBase64()?.utf8().orEmpty()
            }.getOrDefault("")
        } else ""
        val combined = "$cleanUrl $decodedPrefix $flag $siteName".lowercase()

        for (rule in rules) {
            val hostMatch = host.isNotBlank() && rule.hostPatterns.any { host == it || host.endsWith(".$it") }
            val kwMatch = rule.keywordPatterns.any { combined.contains(it) }
            if (hostMatch || kwMatch) {
                return RouteClassification(
                    type = RouteType.CLOUD_DRIVE,
                    cloudProvider = rule.provider,
                    cloudDisplayName = rule.displayName
                )
            }
        }

        val isDirect = DIRECT_MEDIA_EXTENSIONS.any { cleanUrl.contains(it, ignoreCase = true) }
        return RouteClassification(
            type = if (isDirect) RouteType.DIRECT else RouteType.PARSE
        )
    }
}
