package com.reel.core.designsystem.component

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import coil3.network.NetworkHeaders
import coil3.network.httpHeaders
import coil3.request.CachePolicy
import coil3.request.ImageRequest
import coil3.request.crossfade
import com.reel.core.designsystem.theme.ReelColors
import com.reel.core.model.PosterUrlUpgrader

@Composable
fun SectionHeader(
    title: String,
    subtitle: String? = null,
    modifier: Modifier = Modifier,
    onSubtitleClick: (() -> Unit)? = null
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.Bottom
    ) {
        Text(
            text = title,
            fontFamily = FontFamily.Serif,
            fontWeight = FontWeight.Bold,
            fontSize = 19.sp,
            color = ReelColors.Paper
        )
        if (!subtitle.isNullOrBlank()) {
            Text(
                text = if (onSubtitleClick != null) "$subtitle ›" else subtitle,
                fontSize = 12.sp,
                color = if (onSubtitleClick != null) ReelColors.Lamp else ReelColors.Dim,
                modifier = if (onSubtitleClick != null) {
                    Modifier
                        .clickable { onSubtitleClick() }
                        .padding(vertical = 2.dp, horizontal = 4.dp)
                } else {
                    Modifier
                }
            )
        }
    }
}

@Composable
fun rememberPosterRequest(
    url: String?,
    referer: String? = null,
    targetWidth: Int = 600,
    targetHeight: Int = 900,
    isBackdrop: Boolean = false
): ImageRequest? {
    if (url.isNullOrBlank()) return null
    val context = LocalContext.current
    val upgradedUrl = remember(url, isBackdrop) {
        PosterUrlUpgrader.upgrade(url, isBackdrop = isBackdrop)
    }
    val effectiveReferer = remember(upgradedUrl, referer) {
        PosterUrlUpgrader.resolveReferer(upgradedUrl, referer)
    }
    return remember(upgradedUrl, effectiveReferer, targetWidth, targetHeight) {
        val headers = NetworkHeaders.Builder().apply {
            add("User-Agent", PosterUrlUpgrader.DEFAULT_USER_AGENT)
            if (!effectiveReferer.isNullOrBlank()) add("Referer", effectiveReferer)
        }.build()
        ImageRequest.Builder(context)
            .data(upgradedUrl)
            .size(targetWidth, targetHeight)
            .crossfade(180)
            .httpHeaders(headers)
            .memoryCachePolicy(CachePolicy.ENABLED)
            .diskCachePolicy(CachePolicy.ENABLED)
            .build()
    }
}

@Composable
private fun rememberRawImageRequest(
    url: String?,
    referer: String?,
    targetWidth: Int,
    targetHeight: Int
): ImageRequest? {
    if (url.isNullOrBlank()) return null
    val context = LocalContext.current
    val effectiveReferer = remember(url, referer) {
        PosterUrlUpgrader.resolveReferer(url, referer)
    }
    return remember(url, effectiveReferer, targetWidth, targetHeight) {
        val headers = NetworkHeaders.Builder().apply {
            add("User-Agent", PosterUrlUpgrader.DEFAULT_USER_AGENT)
            if (!effectiveReferer.isNullOrBlank()) add("Referer", effectiveReferer)
        }.build()
        ImageRequest.Builder(context)
            .data(url)
            .size(targetWidth, targetHeight)
            .crossfade(180)
            .httpHeaders(headers)
            .memoryCachePolicy(CachePolicy.ENABLED)
            .diskCachePolicy(CachePolicy.ENABLED)
            .build()
    }
}

@Composable
fun CinemaShimmerBox(
    modifier: Modifier = Modifier,
    cornerRadius: Dp = 4.dp
) {
    val transition = rememberInfiniteTransition(label = "cinema_shimmer")
    val shift by transition.animateFloat(
        initialValue = 0f,
        targetValue = 900f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1250, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "cinema_shimmer_shift"
    )
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(cornerRadius))
            .background(
                Brush.linearGradient(
                    colors = listOf(Color(0xFF211B14), Color(0xFF33291E), Color(0xFF211B14)),
                    start = Offset(shift - 320f, 0f),
                    end = Offset(shift, 220f)
                )
            )
    )
}

@Composable
fun PosterImage(
    url: String?,
    contentDescription: String?,
    modifier: Modifier = Modifier,
    badge: String? = null,
    cloudBadge: Boolean = false,
    referer: String? = null,
    fallbackTitle: String = contentDescription.orEmpty(),
    onAllFailed: (() -> Unit)? = null
) {
    val chain = remember(url) { PosterUrlUpgrader.fallbackChain(url, isBackdrop = false) }
    var attemptIdx by remember(url) { mutableIntStateOf(0) }
    val activeUrl = chain.getOrNull(attemptIdx)
    val request = rememberRawImageRequest(activeUrl, referer, targetWidth = 600, targetHeight = 900)
    LaunchedEffect(url, attemptIdx) {
        if (onAllFailed != null && (chain.isEmpty() || attemptIdx >= chain.size)) {
            onAllFailed()
        }
    }

    Box(
        modifier = modifier
            .aspectRatio(2f / 3f)
            .clip(RoundedCornerShape(4.dp))
            .background(
                Brush.radialGradient(
                    colors = listOf(Color(0xFF3A2F22), ReelColors.Ink)
                )
            )
    ) {
        if (request != null && attemptIdx < chain.size) {
            AsyncImage(
                model = request,
                contentDescription = contentDescription,
                contentScale = ContentScale.Crop,
                onError = { attemptIdx += 1 },
                modifier = Modifier.fillMaxSize()
            )
        } else {
            // Never render a blank card: show warm cinema placeholder + title text (Appendix §5)
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(10.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = fallbackTitle.ifBlank { "暂无封面" },
                    fontFamily = FontFamily.Serif,
                    fontWeight = FontWeight.Bold,
                    fontSize = 13.sp,
                    lineHeight = 18.sp,
                    color = ReelColors.Dim,
                    textAlign = TextAlign.Center,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        if (!badge.isNullOrBlank()) {
            Text(
                text = badge,
                fontSize = 10.sp,
                color = ReelColors.Paper,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(6.dp)
                    .background(Color(0xBF16130F), RoundedCornerShape(3.dp))
                    .padding(horizontal = 6.dp, vertical = 2.dp)
            )
        }
        if (cloudBadge) {
            Text(
                text = "网盘",
                fontSize = 10.sp,
                fontWeight = FontWeight.Bold,
                color = ReelColors.LampInk,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(6.dp)
                    .background(ReelColors.Lamp, RoundedCornerShape(3.dp))
                    .padding(horizontal = 5.dp, vertical = 2.dp)
            )
        }
    }
}

@Composable
fun StillImage(
    url: String?,
    contentDescription: String?,
    modifier: Modifier = Modifier,
    progress: Float? = null,
    referer: String? = null,
    fallbackUrl: String? = null,
    onAllFailed: (() -> Unit)? = null
) {
    val chain = remember(url, fallbackUrl) {
        (PosterUrlUpgrader.fallbackChain(url, isBackdrop = true) +
            PosterUrlUpgrader.fallbackChain(fallbackUrl, isBackdrop = false)).distinct()
    }
    var attemptIdx by remember(url, fallbackUrl) { mutableIntStateOf(0) }
    val activeUrl = chain.getOrNull(attemptIdx)
    val request = rememberRawImageRequest(activeUrl, referer, targetWidth = 1280, targetHeight = 720)
    LaunchedEffect(url, fallbackUrl, attemptIdx) {
        if (onAllFailed != null && (chain.isEmpty() || attemptIdx >= chain.size)) {
            onAllFailed()
        }
    }

    Box(
        modifier = modifier
            .aspectRatio(16f / 9f)
            .clip(RoundedCornerShape(4.dp))
            .background(
                Brush.radialGradient(
                    colors = listOf(Color(0xFF3A2F22), ReelColors.Ink)
                )
            )
    ) {
        if (request != null && attemptIdx < chain.size) {
            AsyncImage(
                model = request,
                contentDescription = contentDescription,
                contentScale = ContentScale.Crop,
                onError = { attemptIdx += 1 },
                modifier = Modifier.fillMaxSize()
            )
        } else if (!contentDescription.isNullOrBlank()) {
            Box(Modifier.fillMaxSize().padding(12.dp), contentAlignment = Alignment.Center) {
                Text(
                    text = contentDescription,
                    fontFamily = FontFamily.Serif,
                    fontSize = 14.sp,
                    color = ReelColors.Dim,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        if (progress != null) {
            val animProgress by animateFloatAsState(
                targetValue = progress.coerceIn(0f, 1f),
                animationSpec = tween(durationMillis = 420, easing = CubicBezierEasing(0.22f, 1f, 0.36f, 1f)),
                label = "still_progress_fill"
            )
            Box(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .height(3.dp)
                    .background(Color(0x33EFE7DA))
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxHeight()
                        .fillMaxWidth(animProgress)
                        .background(ReelColors.Lamp)
                )
            }
        }
    }
}

@Composable
fun PosterCard(
    title: String,
    subtitle: String,
    posterUrl: String?,
    badge: String? = null,
    reasonTag: String? = null,
    cloudBadge: Boolean = false,
    referer: String? = null,
    width: Dp? = 112.dp,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (isPressed) 0.955f else 1f,
        animationSpec = spring(dampingRatio = 0.74f, stiffness = 540f),
        label = "poster_press_scale"
    )
    Column(
        modifier = modifier
            .then(if (width != null) Modifier.width(width) else Modifier.fillMaxWidth())
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                onClick = onClick
            )
    ) {
        PosterImage(
            url = posterUrl,
            contentDescription = title,
            badge = badge,
            cloudBadge = cloudBadge,
            referer = referer,
            fallbackTitle = title
        )
        Spacer(Modifier.height(8.dp))
        Text(
            text = title,
            fontSize = 13.sp,
            fontWeight = FontWeight.Medium,
            color = ReelColors.Paper,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        if (subtitle.isNotBlank()) {
            Text(
                text = subtitle,
                fontSize = 11.5.sp,
                color = ReelColors.Dim,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        if (!reasonTag.isNullOrBlank()) {
            Spacer(Modifier.height(4.dp))
            Text(
                text = reasonTag,
                fontSize = 10.sp,
                fontWeight = FontWeight.Medium,
                color = ReelColors.Lamp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .background(ReelColors.Lamp.copy(alpha = 0.14f), RoundedCornerShape(3.dp))
                    .padding(horizontal = 5.dp, vertical = 1.5.dp)
            )
        }
    }
}

@Composable
fun SourceChip(
    label: String,
    detail: String? = null,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (isPressed) 0.94f else 1f,
        animationSpec = spring(dampingRatio = 0.72f, stiffness = 560f),
        label = "chip_press_scale"
    )
    val bgColor by animateColorAsState(
        targetValue = if (selected) ReelColors.Lamp.copy(alpha = 0.12f) else Color.Transparent,
        animationSpec = tween(180),
        label = "chip_bg"
    )
    val borderColor by animateColorAsState(
        targetValue = if (selected) ReelColors.Lamp else ReelColors.Line,
        animationSpec = tween(180),
        label = "chip_border"
    )
    val textColor by animateColorAsState(
        targetValue = if (selected) ReelColors.Lamp else ReelColors.Dim,
        animationSpec = tween(180),
        label = "chip_text"
    )
    Surface(
        onClick = onClick,
        interactionSource = interactionSource,
        shape = RoundedCornerShape(17.dp),
        color = bgColor,
        border = BorderStroke(1.dp, borderColor),
        modifier = modifier
            .height(34.dp)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Text(
                text = label,
                fontSize = 13.sp,
                color = textColor
            )
            if (!detail.isNullOrBlank()) {
                Text(
                    text = detail,
                    fontSize = 11.sp,
                    color = ReelColors.Faint
                )
            }
        }
    }
}

@Composable
fun CinemaEmptyState(
    icon: ImageVector,
    title: String,
    subtitle: String,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = 36.dp, vertical = 24.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.padding(bottom = 72.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(64.dp)
                    .background(ReelColors.Ink2, CircleShape),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = ReelColors.Lamp.copy(alpha = 0.78f),
                    modifier = Modifier.size(28.dp)
                )
            }
            Spacer(Modifier.height(18.dp))
            Text(
                text = title,
                fontFamily = FontFamily.Serif,
                fontWeight = FontWeight.Bold,
                fontSize = 17.sp,
                color = ReelColors.Paper,
                textAlign = TextAlign.Center
            )
            Spacer(Modifier.height(8.dp))
            Text(
                text = subtitle,
                fontSize = 13.sp,
                lineHeight = 20.sp,
                color = ReelColors.Dim,
                textAlign = TextAlign.Center
            )
        }
    }
}
