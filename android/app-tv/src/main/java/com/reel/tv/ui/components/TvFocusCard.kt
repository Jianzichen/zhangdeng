package com.reel.tv.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import coil3.compose.AsyncImage
import coil3.network.NetworkHeaders
import coil3.network.httpHeaders
import coil3.request.CachePolicy
import coil3.request.ImageRequest
import coil3.request.crossfade
import com.reel.core.designsystem.theme.ReelColors
import com.reel.core.model.PosterUrlUpgrader
import com.reel.core.player.TvDeviceTier
import com.reel.core.player.TvHardwareProfile
import com.reel.tv.R

val TvSerifFontFamily: FontFamily = FontFamily(
    Font(R.font.noto_serif_sc_bold, FontWeight.Bold),
    Font(R.font.noto_serif_sc_bold, FontWeight.Black)
)
val TvFontFamily: FontFamily = FontFamily.SansSerif
val TvFocusRingColor = Color(0xFFF7DAA8)
val TvFocusFillColor = Color(0xFFE9B872)

object TvOverscanPadding {
    val Horizontal = 48.dp
    val Vertical = 27.dp
    val BottomSafe = 136.dp
    val Content = PaddingValues(horizontal = Horizontal, vertical = Vertical)
}

fun upgradeTvBackdropUrl(url: String?): String? {
    if (url.isNullOrBlank()) return null
    val upgraded = PosterUrlUpgrader.upgrade(url, isBackdrop = true)
    return upgraded.ifBlank { url }
}

@Composable
fun rememberTvImageRequest(
    url: String?,
    referer: String? = null,
    targetWidth: Int = 540,
    targetHeight: Int = 810,
    upgradeToHd: Boolean = true
): ImageRequest? {
    if (url.isNullOrBlank()) return null
    val context = LocalContext.current
    val isLowRam = remember(context) { TvHardwareProfile.detect(context).tier == TvDeviceTier.LOW_RAM_STB }
    val effWidth = if (isLowRam) minOf(targetWidth, 320) else targetWidth
    val effHeight = if (isLowRam) minOf(targetHeight, 480) else targetHeight
    val isBackdrop = effWidth > effHeight
    val resolvedUrl = remember(url, upgradeToHd, isBackdrop, isLowRam) {
        if (upgradeToHd && !isLowRam) {
            PosterUrlUpgrader.upgrade(url, isBackdrop = isBackdrop).ifBlank { url }
        } else {
            PosterUrlUpgrader.upgrade(url, isBackdrop = false).ifBlank { url }
        }
    }
    val effectiveReferer = remember(resolvedUrl, referer) {
        PosterUrlUpgrader.resolveReferer(resolvedUrl, referer)
    }
    return remember(resolvedUrl, effectiveReferer, effWidth, effHeight) {
        val headers = NetworkHeaders.Builder().apply {
            add("User-Agent", PosterUrlUpgrader.DEFAULT_USER_AGENT)
            if (!effectiveReferer.isNullOrBlank()) add("Referer", effectiveReferer)
        }.build()
        ImageRequest.Builder(context)
            .data(resolvedUrl)
            .size(effWidth, effHeight)
            .crossfade(false)
            .httpHeaders(headers)
            .memoryCachePolicy(CachePolicy.ENABLED)
            .diskCachePolicy(CachePolicy.ENABLED)
            .build()
    }
}

/**
 * Cinema-grade poster image with warm film placeholder when loading or broken (zero blank/broken boxes).
 */
@Composable
fun TvFilmPosterImage(
    url: String?,
    title: String,
    modifier: Modifier = Modifier,
    referer: String? = null,
    fallbackUrl: String? = null,
    targetWidth: Int = 540,
    targetHeight: Int = 810,
    upgradeToHd: Boolean = true,
    alignment: Alignment = Alignment.Center,
    onAllFailed: (() -> Unit)? = null
) {
    val chain = remember(url, fallbackUrl, upgradeToHd, targetWidth, targetHeight) {
        val primary = if (upgradeToHd) PosterUrlUpgrader.fallbackChain(url, isBackdrop = targetWidth > targetHeight)
        else listOfNotNull(url?.trim()?.takeIf(String::isNotBlank))
        val fallback = if (upgradeToHd) PosterUrlUpgrader.fallbackChain(fallbackUrl, isBackdrop = false)
        else listOfNotNull(fallbackUrl?.trim()?.takeIf(String::isNotBlank))
        (primary + fallback).distinct()
    }
    var attemptIdx by remember(url, fallbackUrl) { mutableStateOf(0) }
    val activeUrl = chain.getOrNull(attemptIdx)
    val req = rememberTvImageRequest(activeUrl, referer, targetWidth, targetHeight, upgradeToHd = false)
    LaunchedEffect(url, fallbackUrl, attemptIdx) {
        if (onAllFailed != null && (chain.isEmpty() || attemptIdx >= chain.size)) {
            onAllFailed()
        }
    }

    Box(
        modifier = modifier.background(
            Brush.verticalGradient(
                0f to Color(0xFF2B231A),
                1f to Color(0xFF17130F)
            )
        ),
        contentAlignment = Alignment.Center
    ) {
        if (req == null || attemptIdx >= chain.size) {
            Text(
                text = title,
                color = ReelColors.Dim,
                fontFamily = TvSerifFontFamily,
                fontWeight = FontWeight.Bold,
                fontSize = 22.sp,
                textAlign = TextAlign.Center,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(14.dp)
            )
        } else {
            AsyncImage(
                model = req,
                contentDescription = title,
                contentScale = ContentScale.Crop,
                alignment = alignment,
                onError = { attemptIdx += 1 },
                modifier = Modifier.fillMaxSize()
            )
        }
    }
}

@Composable
fun TvMetaPill(
    text: String,
    highlighted: Boolean = false,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(6.dp))
            .background(if (highlighted) ReelColors.Lamp.copy(alpha = 0.22f) else Color(0x99241E17))
            .border(
                width = 1.dp,
                color = if (highlighted) ReelColors.Lamp.copy(alpha = 0.7f) else ReelColors.Line,
                shape = RoundedCornerShape(6.dp)
            )
            .padding(horizontal = 12.dp, vertical = 5.dp)
    ) {
        Text(
            text = text,
            color = if (highlighted) ReelColors.Lamp else ReelColors.Paper,
            fontFamily = TvFontFamily,
            fontSize = 18.sp,
            fontWeight = if (highlighted) FontWeight.Bold else FontWeight.Medium
        )
    }
}

@Composable
fun TvSectionTitle(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
    ) {
        Box(
            modifier = Modifier
                .width(4.dp)
                .height(26.dp)
                .clip(RoundedCornerShape(2.dp))
                .background(ReelColors.Lamp)
        )
        Spacer(Modifier.width(12.dp))
        Text(
            text = title,
            color = ReelColors.Paper,
            fontFamily = TvSerifFontFamily,
            fontWeight = FontWeight.Bold,
            fontSize = 28.sp,
            letterSpacing = 0.8.sp
        )
        if (!subtitle.isNullOrBlank()) {
            Spacer(Modifier.width(14.dp))
            Text(
                text = subtitle,
                color = ReelColors.Dim,
                fontFamily = TvFontFamily,
                fontSize = 20.sp
            )
        }
    }
}

private val OuterHaloShape = RoundedCornerShape(14.dp)
private val FocusedOuterBorder = BorderStroke(2.5.dp, TvFocusRingColor)
private val TransparentBorder = BorderStroke(0.dp, Color.Transparent)
private val UnfocusedInnerBorder = BorderStroke(1.dp, ReelColors.Line)
private val FocusScaleAnimSpec = tween<Float>(durationMillis = 105, easing = FastOutSlowInEasing)

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun TvFocusCard(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    onLongClick: (() -> Unit)? = null,
    onMenuClick: (() -> Unit)? = null,
    shape: Shape = RoundedCornerShape(11.dp),
    containerColor: Color = ReelColors.Ink2,
    focusedScale: Float = 1.08f,
    dimUnfocusedAlpha: Float = 1.0f,
    onFocused: (() -> Unit)? = null,
    onFocusState: ((Boolean) -> Unit)? = null,
    content: @Composable BoxScope.(isFocused: Boolean) -> Unit
) {
    val interactionSource = remember { MutableInteractionSource() }
    var isFocused by remember { mutableStateOf(false) }
    val context = LocalContext.current
    val useInstantFocus = remember(context) {
        android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.O ||
            TvHardwareProfile.detect(context).tier == TvDeviceTier.LOW_RAM_STB
    }
    val animatedScale = if (useInstantFocus) {
        if (isFocused) 1.04f else 1.0f
    } else {
        animateFloatAsState(
            targetValue = if (isFocused) focusedScale else 1.0f,
            animationSpec = FocusScaleAnimSpec,
            label = "tv_focus_scale"
        ).value
    }

    val menuKeyMod = if (onMenuClick != null) {
        Modifier.onPreviewKeyEvent { keyEvent ->
            if (keyEvent.type == KeyEventType.KeyDown &&
                (keyEvent.key == Key.Menu || keyEvent.key == Key.Info || keyEvent.key == Key.Bookmark)
            ) {
                onMenuClick()
                true
            } else {
                false
            }
        }
    } else {
        Modifier
    }

    val clickMod = if (onLongClick != null) {
        Modifier.combinedClickable(
            interactionSource = interactionSource,
            indication = null,
            onClick = onClick,
            onLongClick = onLongClick
        )
    } else {
        Modifier.clickable(
            interactionSource = interactionSource,
            indication = null,
            onClick = onClick
        )
    }

    val outerBorderColor = if (useInstantFocus) {
        if (isFocused) TvFocusRingColor else Color.Transparent
    } else {
        animateColorAsState(
            targetValue = if (isFocused) TvFocusRingColor else Color.Transparent,
            animationSpec = tween(durationMillis = 140),
            label = "tv_focus_ring_color"
        ).value
    }
    // Apple TV / Infuse double-ring floating halo: GPU-animated scale inside graphicsLayer for 60fps D-pad fluidity
    Box(
        modifier = modifier
            .zIndex(if (isFocused) 10f else 0f)
            .graphicsLayer {
                scaleX = animatedScale
                scaleY = animatedScale
                alpha = if (isFocused) 1.0f else dimUnfocusedAlpha
            }
            .border(
                border = BorderStroke(width = if (isFocused) 3.dp else 0.dp, color = outerBorderColor),
                shape = OuterHaloShape
            )
            .padding(3.dp)
            .clip(shape)
            .background(containerColor)
            .border(
                border = if (isFocused) TransparentBorder else UnfocusedInnerBorder,
                shape = shape
            )
            .onFocusChanged { st ->
                val now = st.isFocused || st.hasFocus
                if (now != isFocused) {
                    isFocused = now
                    onFocusState?.invoke(now)
                    if (now) onFocused?.invoke()
                }
            }
            .then(menuKeyMod)
            .then(clickMod)
            .focusable(interactionSource = interactionSource),
        content = {
            content(isFocused)
        }
    )
}

@Composable
fun TvActionButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    primary: Boolean = false,
    onFocused: (() -> Unit)? = null
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isFocused by interactionSource.collectIsFocusedAsState()
    LaunchedEffect(isFocused) {
        if (isFocused) onFocused?.invoke()
    }

    val scale = if (isFocused) 1.05f else 1.0f
    val shape = RoundedCornerShape(10.dp)

    val bgColor = when {
        isFocused -> TvFocusFillColor
        primary -> ReelColors.Lamp.copy(alpha = 0.28f)
        else -> Color(0xCC241E17)
    }
    val textColor = when {
        isFocused -> Color(0xFF161008)
        primary -> ReelColors.Lamp
        else -> ReelColors.Paper
    }
    val borderColor = when {
        isFocused -> TvFocusRingColor
        primary -> ReelColors.Lamp.copy(alpha = 0.78f)
        else -> ReelColors.Line
    }

    Box(
        modifier = modifier
            .zIndex(if (isFocused) 8f else 0f)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .clip(shape)
            .background(bgColor)
            .border(
                width = if (isFocused) 3.5.dp else 1.dp,
                color = borderColor,
                shape = shape
            )
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                onClick = onClick
            )
            .focusable(interactionSource = interactionSource)
            .padding(horizontal = 26.dp, vertical = 14.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = text,
            color = textColor,
            fontFamily = TvFontFamily,
            fontSize = 24.sp,
            fontWeight = if (isFocused || primary) FontWeight.Bold else FontWeight.Medium,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
fun TvIconActionButton(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    iconModifier: Modifier = Modifier,
    dangerOnFocus: Boolean = false,
    onFocused: (() -> Unit)? = null
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isFocused by interactionSource.collectIsFocusedAsState()
    LaunchedEffect(isFocused) {
        if (isFocused) onFocused?.invoke()
    }

    val scale = if (isFocused) 1.08f else 1.0f
    val shape = RoundedCornerShape(10.dp)
    val bgColor = when {
        isFocused && dangerOnFocus -> ReelColors.LiveRed
        isFocused -> TvFocusFillColor
        else -> Color(0xBB241E17)
    }
    val tint = when {
        isFocused && dangerOnFocus -> Color.White
        isFocused -> Color(0xFF161008)
        else -> ReelColors.Paper
    }

    Box(
        modifier = modifier
            .zIndex(if (isFocused) 8f else 0f)
            .size(54.dp)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .clip(shape)
            .background(bgColor)
            .border(
                width = if (isFocused) 3.5.dp else 1.dp,
                color = if (isFocused) TvFocusRingColor else ReelColors.Line,
                shape = shape
            )
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                onClick = onClick
            )
            .focusable(interactionSource = interactionSource),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = tint,
            modifier = iconModifier.size(26.dp)
        )
    }
}
