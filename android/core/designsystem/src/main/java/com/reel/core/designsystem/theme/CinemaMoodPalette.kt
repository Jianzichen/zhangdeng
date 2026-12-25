package com.reel.core.designsystem.theme

import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import com.reel.core.model.MediaKind

data class CinemaMood(
    val id: String,
    val glowColor: Color,
    val midColor: Color
) {
    fun radialBackdropBrush(endColor: Color = ReelColors.Ink): Brush =
        Brush.radialGradient(
            colorStops = arrayOf(
                0.0f to glowColor,
                0.52f to midColor,
                1.0f to endColor
            )
        )
}

/**
 * Lightweight 6-theme cinema ambient lighting mapper (Apple TV+ / Infuse style).
 * Zero bitmap sampling, zero extra memory allocation, 100% safe on LOW_RAM_STB / Android 5.0+.
 */
object CinemaMoodPalette {
    val AnimationKids = CinemaMood("kids", Color(0x42F0A854), Color(0xFF261E14))
    val NoirThriller = CinemaMood("noir", Color(0x385A8FA8), Color(0xFF151D22))
    val SciFiCosmos = CinemaMood("scifi", Color(0x3A5F78C8), Color(0xFF151824))
    val PeriodWuxia = CinemaMood("period", Color(0x3DD4765A), Color(0xFF231714))
    val WarmHealing = CinemaMood("healing", Color(0x367CA882), Color(0xFF162018))
    val ClassicAmber = CinemaMood("classic", Color(0x3CE9B872), Color(0xFF231C14))

    fun resolve(
        title: String,
        rawCategory: String = "",
        genres: List<String> = emptyList(),
        kind: MediaKind = MediaKind.MOVIE
    ): CinemaMood {
        val text = buildString {
            append(title).append(' ')
            append(rawCategory).append(' ')
            append(genres.joinToString(" "))
        }.lowercase()
        return when {
            kind == MediaKind.ANIME ||
                text.containsAny("少儿", "儿童", "亲子", "动画", "动漫", "布鲁伊", "bluey", "小猪") -> AnimationKids
            text.containsAny("科幻", "太空", "星际", "机甲", "赛博", "末日", "穿越", "sci-fi") -> SciFiCosmos
            text.containsAny("悬疑", "犯罪", "刑侦", "推理", "惊悚", "恐怖", "探案", "侦探", "mystery", "thriller", "crime") -> NoirThriller
            text.containsAny("古装", "武侠", "仙侠", "权谋", "历史", "战争", "宫廷", "王朝", "historical") -> PeriodWuxia
            kind == MediaKind.DOCUMENTARY ||
                text.containsAny("治愈", "家庭", "喜剧", "自然", "纪录", "美食", "温暖", "田园", "comedy", "family") -> WarmHealing
            else -> ClassicAmber
        }
    }

    private fun String.containsAny(vararg words: String): Boolean = words.any { this.contains(it) }
}
