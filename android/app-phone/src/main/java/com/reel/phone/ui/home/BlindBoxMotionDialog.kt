package com.reel.phone.ui.home

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Casino
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.LocalMovies
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.VolumeOff
import androidx.compose.material.icons.rounded.VolumeUp
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.platform.LocalContext
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.reel.core.designsystem.component.PosterImage
import com.reel.core.designsystem.theme.ReelColors
import com.reel.core.model.BlindBoxDrawResult
import com.reel.core.model.BlindBoxMoods
import com.reel.core.model.MediaItem
import kotlin.math.abs
import kotlin.math.floor

private enum class BlindBoxStage {
    SELECTING,
    DRAWING,
    REVEALED
}

private val ReelDecelEasing = CubicBezierEasing(0.08f, 0.84f, 0.16f, 1.0f)

@Composable
fun BlindBoxMotionDialog(
    selectedMood: String,
    result: BlindBoxDrawResult?,
    drawNonce: Int,
    isLoading: Boolean,
    onSelectMood: (String) -> Unit,
    onStartDraw: (String) -> Unit,
    onWatchNow: (MediaItem) -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val soundFx = remember(context) { BlindBoxSoundEffects(context) }
    var soundEnabled by remember { mutableStateOf(true) }
    DisposableEffect(soundFx) {
        onDispose { soundFx.release() }
    }
    var isRevealed by remember { mutableStateOf(false) }
    var lastHapticFrame by remember { mutableIntStateOf(-1) }
    val reelProgress = remember { Animatable(0f) }
    val haloProgress = remember { Animatable(0f) }
    val revealScale = remember { Animatable(0.92f) }

    val reelFrames = remember(result?.picked?.id, drawNonce) {
        if (result == null) {
            emptyList()
        } else {
            buildReelFrames(result)
        }
    }

    LaunchedEffect(drawNonce, result?.picked?.id) {
        if (result == null || drawNonce <= 0 || reelFrames.isEmpty()) {
            isRevealed = false
            return@LaunchedEffect
        }
        isRevealed = false
        lastHapticFrame = -1
        reelProgress.snapTo(0f)
        haloProgress.snapTo(0f)
        revealScale.snapTo(0.92f)

        val targetIndex = reelFrames.lastIndex.toFloat()
        reelProgress.animateTo(
            targetValue = targetIndex,
            animationSpec = tween(durationMillis = 2400, easing = ReelDecelEasing)
        ) {
            val frameIdx = floor(value).toInt()
            if (frameIdx > lastHapticFrame && frameIdx < reelFrames.lastIndex) {
                lastHapticFrame = frameIdx
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                if (soundEnabled && targetIndex > 0f) {
                    soundFx.playTick(value / targetIndex)
                }
            }
        }
        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
        if (soundEnabled) {
            soundFx.playRevealChime()
        }
        isRevealed = true
        haloProgress.animateTo(1f, animationSpec = tween(420, easing = CubicBezierEasing(0.16f, 1f, 0.3f, 1f)))
    }

    LaunchedEffect(isRevealed) {
        if (isRevealed) {
            revealScale.animateTo(
                targetValue = 1f,
                animationSpec = spring(
                    dampingRatio = Spring.DampingRatioMediumBouncy,
                    stiffness = Spring.StiffnessMediumLow
                )
            )
        }
    }

    val stage = when {
        isLoading -> BlindBoxStage.DRAWING
        result == null -> BlindBoxStage.SELECTING
        !isRevealed -> BlindBoxStage.DRAWING
        else -> BlindBoxStage.REVEALED
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp),
            contentAlignment = Alignment.Center
        ) {
        Surface(
            modifier = Modifier
                .widthIn(max = 460.dp)
                .fillMaxWidth(),
            shape = RoundedCornerShape(24.dp),
            color = ReelColors.Ink2,
            border = BorderStroke(1.dp, ReelColors.Lamp.copy(alpha = 0.28f)),
            tonalElevation = 8.dp
        ) {
            Column(
                modifier = Modifier
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp, vertical = 18.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                // Header
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(32.dp)
                                .clip(CircleShape)
                                .background(ReelColors.Lamp.copy(alpha = 0.16f)),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Casino,
                                contentDescription = null,
                                tint = ReelColors.Lamp,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                        Column {
                            Text(
                                text = "掌灯抽片 · 智能推荐",
                                fontFamily = FontFamily.Serif,
                                fontWeight = FontWeight.Bold,
                                fontSize = 18.sp,
                                color = ReelColors.Paper
                            )
                            Text(
                                text = "结合你的观影口味，抽出今夜想看的一部",
                                fontSize = 11.sp,
                                color = ReelColors.Dim
                            )
                        }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = { soundEnabled = !soundEnabled }, modifier = Modifier.size(32.dp)) {
                            Icon(
                                imageVector = if (soundEnabled) Icons.Rounded.VolumeUp else Icons.Rounded.VolumeOff,
                                contentDescription = if (soundEnabled) "关闭抽片音效" else "开启抽片音效",
                                tint = if (soundEnabled) ReelColors.Lamp else ReelColors.Dim,
                                modifier = Modifier.size(19.dp)
                            )
                        }
                        IconButton(onClick = onDismiss, modifier = Modifier.size(32.dp)) {
                            Icon(
                                imageVector = Icons.Rounded.Close,
                                contentDescription = "关闭",
                                tint = ReelColors.Dim,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                }

                // Mood selector strip
                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    contentPadding = PaddingValues(vertical = 2.dp)
                ) {
                    items(BlindBoxMoods.ALL) { mood ->
                        val selected = mood == selectedMood
                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = if (selected) ReelColors.Lamp else ReelColors.Ink3,
                            border = BorderStroke(
                                width = 1.dp,
                                color = if (selected) ReelColors.Lamp else ReelColors.Line
                            ),
                            modifier = Modifier
                                .clip(RoundedCornerShape(16.dp))
                                .clickable(enabled = stage != BlindBoxStage.DRAWING) { onSelectMood(mood) }
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                if (mood == BlindBoxMoods.SMART) {
                                    Icon(
                                        imageVector = Icons.Rounded.AutoAwesome,
                                        contentDescription = null,
                                        tint = if (selected) ReelColors.LampInk else ReelColors.Lamp,
                                        modifier = Modifier.size(14.dp)
                                    )
                                }
                                Text(
                                    text = mood,
                                    fontSize = 12.sp,
                                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                    color = if (selected) ReelColors.LampInk else ReelColors.Paper,
                                    maxLines = 1
                                )
                            }
                        }
                    }
                }

                // Main stage viewport
                when (stage) {
                    BlindBoxStage.SELECTING -> SelectingStage(selectedMood = selectedMood)
                    BlindBoxStage.DRAWING -> DrawingReelStage(
                        frames = reelFrames,
                        progress = reelProgress.value,
                        isLoading = isLoading,
                        selectedMood = selectedMood
                    )
                    BlindBoxStage.REVEALED -> {
                        val safeResult = result ?: return@Column
                        RevealedStage(
                            result = safeResult,
                            haloProgress = haloProgress.value,
                            scale = revealScale.value
                        )
                    }
                }

                // Action bar
                when (stage) {
                    BlindBoxStage.SELECTING -> {
                        Button(
                            onClick = { onStartDraw(selectedMood) },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = ReelColors.Lamp,
                                contentColor = ReelColors.LampInk
                            ),
                            shape = RoundedCornerShape(16.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp)
                        ) {
                            Icon(Icons.Rounded.Casino, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text("开始抽片", fontWeight = FontWeight.Bold, fontSize = 15.sp)
                        }
                    }
                    BlindBoxStage.DRAWING -> {
                        Button(
                            onClick = {},
                            enabled = false,
                            colors = ButtonDefaults.buttonColors(
                                disabledContainerColor = ReelColors.Lamp.copy(alpha = 0.25f),
                                disabledContentColor = ReelColors.Paper.copy(alpha = 0.7f)
                            ),
                            shape = RoundedCornerShape(16.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp)
                        ) {
                            Text("胶片滚动中...", fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                        }
                    }
                    BlindBoxStage.REVEALED -> {
                        val safeResult = result ?: return@Column
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            OutlinedButton(
                                onClick = { onStartDraw(selectedMood) },
                                border = BorderStroke(1.dp, ReelColors.Line),
                                shape = RoundedCornerShape(16.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .height(46.dp)
                            ) {
                                Icon(
                                    Icons.Rounded.Refresh,
                                    contentDescription = null,
                                    tint = ReelColors.Paper,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(Modifier.width(6.dp))
                                Text("再抽一次", color = ReelColors.Paper, fontWeight = FontWeight.Medium)
                            }
                            Button(
                                onClick = { onWatchNow(safeResult.picked) },
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = ReelColors.Lamp,
                                    contentColor = ReelColors.LampInk
                                ),
                                shape = RoundedCornerShape(16.dp),
                                modifier = Modifier
                                    .weight(1.3f)
                                    .height(46.dp)
                            ) {
                                Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(20.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("立即观看", fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
            }
        }
        }
    }
}

@Composable
private fun SelectingStage(selectedMood: String) {
    val transition = rememberInfiniteTransition(label = "blindBoxPulse")
    val pulse by transition.animateFloat(
        initialValue = 0.88f,
        targetValue = 1.12f,
        animationSpec = infiniteRepeatable(
            animation = tween(1600, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "pulse"
    )

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(220.dp)
            .clip(RoundedCornerShape(18.dp))
            .background(
                Brush.verticalGradient(
                    listOf(Color(0xFF1A1714), ReelColors.Ink3, Color(0xFF171411))
                )
            )
            .border(1.dp, ReelColors.Lamp.copy(alpha = 0.22f), RoundedCornerShape(18.dp)),
        contentAlignment = Alignment.Center
    ) {
        FilmSprocketTrack(glowAlpha = 0.28f)

        // Subtle warm lamp halo
        Box(
            modifier = Modifier
                .size(136.dp)
                .graphicsLayer {
                    scaleX = pulse
                    scaleY = pulse
                }
                .background(
                    Brush.radialGradient(
                        listOf(
                            ReelColors.Lamp.copy(alpha = 0.22f),
                            ReelColors.Lamp.copy(alpha = 0.05f),
                            Color.Transparent
                        )
                    ),
                    shape = CircleShape
                )
        )

        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier.padding(horizontal = 36.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(58.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .background(ReelColors.Lamp.copy(alpha = 0.14f))
                    .border(1.dp, ReelColors.Lamp.copy(alpha = 0.45f), RoundedCornerShape(16.dp)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Rounded.LocalMovies,
                    contentDescription = null,
                    tint = ReelColors.Lamp,
                    modifier = Modifier.size(30.dp)
                )
            }
            Text(
                text = "准备抽取「$selectedMood」",
                fontFamily = FontFamily.Serif,
                fontWeight = FontWeight.Bold,
                fontSize = 17.sp,
                color = ReelColors.Paper
            )
            Text(
                text = if (selectedMood == BlindBoxMoods.SMART) {
                    "将优先匹配你追剧、评分与常看题材的未看佳作"
                } else {
                    "优先过滤已看影片，为你转动胶片抽出惊喜"
                },
                fontSize = 12.sp,
                color = ReelColors.Dim,
                maxLines = 2
            )
        }
    }
}

@Composable
private fun DrawingReelStage(
    frames: List<MediaItem>,
    progress: Float,
    isLoading: Boolean,
    selectedMood: String
) {
    val density = LocalDensity.current
    val itemHeightDp = 156.dp
    val itemHeightPx = with(density) { itemHeightDp.toPx() }
    val sweepTransition = rememberInfiniteTransition(label = "projectorSweep")
    val sweepX by sweepTransition.animateFloat(
        initialValue = -0.35f,
        targetValue = 1.35f,
        animationSpec = infiniteRepeatable(
            animation = tween(900, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "sweepX"
    )

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(220.dp)
            .clip(RoundedCornerShape(18.dp))
            .background(Color(0xFF14110E))
            .border(1.2.dp, ReelColors.Lamp.copy(alpha = 0.48f), RoundedCornerShape(18.dp))
            .clipToBounds()
    ) {
        FilmSprocketTrack(glowAlpha = 0.55f)

        if (isLoading || frames.isEmpty()) {
            Column(
                modifier = Modifier.align(Alignment.Center),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                CircularProgressIndicator(
                    color = ReelColors.Lamp,
                    strokeWidth = 2.5.dp,
                    modifier = Modifier.size(34.dp)
                )
                Text(
                    text = "正在分析「$selectedMood」口味片池...",
                    color = ReelColors.Paper.copy(alpha = 0.85f),
                    fontSize = 12.sp
                )
            }
        } else {
            val baseIndex = floor(progress).toInt().coerceIn(0, frames.lastIndex)
            val startIdx = (baseIndex - 1).coerceAtLeast(0)
            val endIdx = (baseIndex + 1).coerceAtMost(frames.lastIndex)

            for (idx in startIdx..endIdx) {
                val item = frames[idx]
                val delta = idx - progress
                val distance = abs(delta).coerceIn(0f, 1.5f)
                val frameScale = (1f - distance * 0.14f).coerceIn(0.76f, 1f)
                val frameAlpha = (1f - distance * 0.58f).coerceIn(0.18f, 1f)

                Row(
                    modifier = Modifier
                        .align(Alignment.Center)
                        .fillMaxWidth()
                        .padding(horizontal = 34.dp)
                        .height(140.dp)
                        .graphicsLayer {
                            translationY = delta * itemHeightPx
                            scaleX = frameScale
                            scaleY = frameScale
                            alpha = frameAlpha
                        }
                        .clip(RoundedCornerShape(14.dp))
                        .background(ReelColors.Ink2)
                        .border(
                            width = 1.dp,
                            color = ReelColors.Lamp.copy(alpha = if (distance < 0.3f) 0.55f else 0.16f),
                            shape = RoundedCornerShape(14.dp)
                        )
                        .padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    PosterImage(
                        url = item.posterUrl,
                        contentDescription = item.title,
                        referer = item.posterReferer,
                        modifier = Modifier
                            .width(78.dp)
                            .fillMaxHeight()
                            .clip(RoundedCornerShape(8.dp))
                    )
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = item.title,
                            fontFamily = FontFamily.Serif,
                            fontWeight = FontWeight.Bold,
                            fontSize = 16.sp,
                            color = ReelColors.Paper,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                        val meta = listOfNotNull(
                            item.year?.toString(),
                            item.rawCategory.takeIf(String::isNotBlank)
                        ).joinToString(" · ")
                        if (meta.isNotBlank()) {
                            Text(
                                text = meta,
                                fontSize = 11.sp,
                                color = ReelColors.Lamp.copy(alpha = 0.85f),
                                maxLines = 1
                            )
                        }
                    }
                }
            }

            // Center viewfinder focus bar
            Box(
                modifier = Modifier
                    .align(Alignment.Center)
                    .fillMaxWidth()
                    .padding(horizontal = 26.dp)
                    .height(146.dp)
                    .border(1.5.dp, ReelColors.Lamp.copy(alpha = 0.6f), RoundedCornerShape(16.dp))
            )

            // Warm projector light sweep
            Canvas(modifier = Modifier.fillMaxSize()) {
                val beamWidth = size.width * 0.28f
                val left = size.width * sweepX - beamWidth / 2f
                drawRect(
                    brush = Brush.horizontalGradient(
                        colors = listOf(
                            Color.Transparent,
                            ReelColors.Lamp.copy(alpha = 0.14f),
                            Color.Transparent
                        ),
                        startX = left,
                        endX = left + beamWidth
                    )
                )
            }

            // Bottom subtle caption
            Text(
                text = "正在为你匹配口味 · 胶片滚动中...",
                fontSize = 11.sp,
                color = ReelColors.Lamp.copy(alpha = 0.9f),
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 8.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(Color(0xB8110E0B))
                    .padding(horizontal = 10.dp, vertical = 3.dp)
            )
        }
    }
}

@Composable
private fun RevealedStage(
    result: BlindBoxDrawResult,
    haloProgress: Float,
    scale: Float
) {
    val picked = result.picked
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(220.dp),
        contentAlignment = Alignment.Center
    ) {
        // Expanding golden halo shockwave
        if (haloProgress > 0f && haloProgress < 1f) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val radius = (size.minDimension * 0.45f) + (size.maxDimension * 0.35f * haloProgress)
                drawCircle(
                    color = ReelColors.Lamp.copy(alpha = (1f - haloProgress) * 0.45f),
                    radius = radius,
                    style = Stroke(width = 3.dp.toPx() * (1f - haloProgress * 0.5f))
                )
            }
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    scaleX = scale
                    scaleY = scale
                }
                .clip(RoundedCornerShape(18.dp))
                .background(
                    Brush.linearGradient(
                        listOf(Color(0xFF231E18), ReelColors.Ink3)
                    )
                )
                .border(1.2.dp, ReelColors.Lamp.copy(alpha = 0.62f), RoundedCornerShape(18.dp))
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            // Personalized reason pill
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = ReelColors.Lamp.copy(alpha = if (result.isPersonalized) 0.2f else 0.12f),
                border = BorderStroke(
                    width = 1.dp,
                    color = ReelColors.Lamp.copy(alpha = if (result.isPersonalized) 0.55f else 0.3f)
                )
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.AutoAwesome,
                        contentDescription = null,
                        tint = ReelColors.Lamp,
                        modifier = Modifier.size(13.dp)
                    )
                    Text(
                        text = result.reasonTag,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = ReelColors.Lamp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                horizontalArrangement = Arrangement.spacedBy(14.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                PosterImage(
                    url = picked.posterUrl,
                    contentDescription = picked.title,
                    referer = picked.posterReferer,
                    modifier = Modifier
                        .width(104.dp)
                        .fillMaxHeight()
                        .clip(RoundedCornerShape(12.dp))
                )
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = picked.title,
                        fontFamily = FontFamily.Serif,
                        fontWeight = FontWeight.Bold,
                        fontSize = 19.sp,
                        color = ReelColors.Paper,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    val meta = listOfNotNull(
                        picked.year?.toString(),
                        picked.rawCategory.takeIf(String::isNotBlank),
                        picked.remarks.takeIf(String::isNotBlank)
                    ).joinToString(" · ")
                    if (meta.isNotBlank()) {
                        Text(
                            text = meta,
                            fontSize = 12.sp,
                            color = ReelColors.Lamp.copy(alpha = 0.9f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    if (picked.synopsis.isNotBlank()) {
                        Text(
                            text = picked.synopsis,
                            fontSize = 12.sp,
                            color = ReelColors.Dim,
                            lineHeight = 17.sp,
                            maxLines = 3,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun FilmSprocketTrack(glowAlpha: Float) {
    Canvas(modifier = Modifier.fillMaxSize()) {
        val holeWidth = 8.dp.toPx()
        val holeHeight = 12.dp.toPx()
        val gap = 12.dp.toPx()
        val step = holeHeight + gap
        val startY = 12.dp.toPx()
        val leftX = 9.dp.toPx()
        val rightX = size.width - leftX - holeWidth
        val color = ReelColors.Lamp.copy(alpha = glowAlpha)
        var y = startY
        while (y + holeHeight < size.height - 6.dp.toPx()) {
            drawRoundRect(
                color = color,
                topLeft = Offset(leftX, y),
                size = Size(holeWidth, holeHeight),
                cornerRadius = CornerRadius(2.dp.toPx(), 2.dp.toPx())
            )
            drawRoundRect(
                color = color,
                topLeft = Offset(rightX, y),
                size = Size(holeWidth, holeHeight),
                cornerRadius = CornerRadius(2.dp.toPx(), 2.dp.toPx())
            )
            y += step
        }
    }
}

private fun buildReelFrames(result: BlindBoxDrawResult): List<MediaItem> {
    val base = result.reelPreview.ifEmpty { listOf(result.picked) }
    val filler = if (base.last().id == result.picked.id) base.dropLast(1) else base
    if (filler.isEmpty()) {
        return List(21) { result.picked } + result.picked
    }
    val frames = mutableListOf<MediaItem>()
    var idx = 0
    while (frames.size < 21) {
        frames.add(filler[idx % filler.size])
        idx++
    }
    frames.add(result.picked)
    return frames
}
