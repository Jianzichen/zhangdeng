package com.reel.tv.ui.home

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.QrCode2
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import kotlinx.coroutines.launch
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import com.reel.core.player.TvDeviceTier
import com.reel.core.player.TvHardwareProfile
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.hilt.navigation.compose.hiltViewModel
import coil3.compose.AsyncImage
import com.reel.core.designsystem.theme.CinemaMoodPalette
import com.reel.core.designsystem.theme.ReelColors
import com.reel.core.model.MediaItem
import com.reel.core.model.WatchHistory
import com.reel.tv.ui.components.LanQrDialog
import com.reel.tv.ui.components.TvActionButton
import com.reel.tv.ui.components.TvFilmPosterImage
import com.reel.tv.ui.components.TvFocusCard
import com.reel.tv.ui.components.TvFocusFillColor
import com.reel.tv.ui.components.TvFontFamily
import com.reel.tv.ui.components.TvIconActionButton
import com.reel.tv.ui.components.TvMetaPill
import com.reel.tv.ui.components.TvOverscanPadding
import com.reel.tv.ui.components.TvSectionTitle
import com.reel.tv.ui.components.TvSerifFontFamily
import com.reel.tv.ui.components.rememberTvImageRequest
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private data class StagePreview(
    val title: String,
    val backdropUrl: String?,
    val posterUrl: String?,
    val referer: String?,
    val pills: List<String>,
    val synopsis: String
)

/**
 * Apple TV + Netflix TV Home architecture:
 * - Pinned top immersive preview stage (~48% height) that debounces 250ms to mirror whatever card is focused
 * - Bottom scrollable horizontal rows starting directly with "继续观看" (16:9) followed by uniform 2:3 poster rows
 */
@Composable
fun TvHomeScreen(
    enterContentTick: Int = 0,
    restoreMediaId: String? = null,
    restoreMediaTick: Int = 0,
    onOpenDetail: (String) -> Unit,
    onResumePlay: (WatchHistory) -> Unit,
    onOpenLive: () -> Unit,
    viewModel: TvHomeViewModel = hiltViewModel()
) {
    val state by viewModel.uiState.collectAsState()
    val importTick by viewModel.importCompletedTick.collectAsState()
    val isRefreshing by viewModel.isRefreshing.collectAsState()
    val blindBoxItem by viewModel.blindBoxItem.collectAsState()
    var showLanDialog by remember { mutableStateOf(false) }
    var longPressedHistory by remember { mutableStateOf<WatchHistory?>(null) }
    val listState = rememberLazyListState()
    val continueRowState = rememberLazyListState()
    val firstHotRowState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val focusManager = LocalFocusManager.current
    val firstItemFocusRequester = remember { FocusRequester() }
    val firstHotRowFocusRequester = remember { FocusRequester() }
    val restoreItemFocusRequester = remember { FocusRequester() }
    val toolbarFirstFocusRequester = remember { FocusRequester() }
    var isContinueWatchingFocused by remember { mutableStateOf(true) }
    var pendingEnterFocus by remember { mutableStateOf(false) }

    // Reliable multi-frame retry so pressing Right/OK in left rail ALWAYS collapses rail & focuses right-side film area
    // Resets both vertical AND horizontal scroll so card #0 is composed/attached before requesting focus.
    LaunchedEffect(enterContentTick) {
        if (enterContentTick > 0) {
            pendingEnterFocus = true
            isContinueWatchingFocused = state.continueWatching.isNotEmpty()
            runCatching { listState.scrollToItem(0, 0) }
            if (state.continueWatching.isNotEmpty()) {
                runCatching { continueRowState.scrollToItem(0, 0) }
            }
            if (state.rows.isNotEmpty()) {
                runCatching { firstHotRowState.scrollToItem(0, 0) }
            }
            repeat(10) { attempt ->
                delay(if (attempt == 0) 32L else 55L)
                if (runCatching { firstItemFocusRequester.requestFocus() }.isSuccess) {
                    pendingEnterFocus = false
                    return@LaunchedEffect
                }
                if (runCatching { firstHotRowFocusRequester.requestFocus() }.isSuccess) {
                    pendingEnterFocus = false
                    return@LaunchedEffect
                }
            }
            // Empty/loading catalog fallback: focus toolbar action or let FocusManager move right
            if (runCatching { toolbarFirstFocusRequester.requestFocus() }.isSuccess) {
                return@LaunchedEffect
            }
            runCatching { focusManager.moveFocus(FocusDirection.Right) }
        }
    }

    // If user pressed Right while cold-start catalog was still loading, jump straight to first card once loaded
    LaunchedEffect(pendingEnterFocus, state.continueWatching.isNotEmpty(), state.rows.isNotEmpty()) {
        if (pendingEnterFocus && (state.continueWatching.isNotEmpty() || state.rows.isNotEmpty())) {
            isContinueWatchingFocused = state.continueWatching.isNotEmpty()
            runCatching { listState.scrollToItem(0, 0) }
            if (state.continueWatching.isNotEmpty()) {
                runCatching { continueRowState.scrollToItem(0, 0) }
            }
            if (state.rows.isNotEmpty()) {
                runCatching { firstHotRowState.scrollToItem(0, 0) }
            }
            delay(50L)
            if (runCatching { firstItemFocusRequester.requestFocus() }.isSuccess ||
                runCatching { firstHotRowFocusRequester.requestFocus() }.isSuccess
            ) {
                pendingEnterFocus = false
            }
        }
    }

    LaunchedEffect(restoreMediaTick) {
        if (restoreMediaTick > 0 && restoreMediaId != null) {
            repeat(4) {
                delay(45L)
                if (runCatching { restoreItemFocusRequester.requestFocus() }.isSuccess) return@LaunchedEffect
            }
        }
    }

    // Hero preview stage ONLY displays when focusing Continue Watching items.
    // Moving focus down to other poster shelves collapses the top stage so more poster rows are visible.
    val defaultContinuePreview = remember(state.continueWatching) {
        state.continueWatching.firstOrNull()?.toStagePreview()
    }
    var pendingContinuePreview by remember { mutableStateOf<StagePreview?>(null) }
    var activeContinuePreview by remember { mutableStateOf<StagePreview?>(null) }
    var activeContinueMediaId by remember { mutableStateOf<String?>(null) }
    var pendingFocusAfterRemoveIdx by remember { mutableStateOf(-1) }
    val removeNextFocusRequester = remember { FocusRequester() }

    // Item 7: When a Continue Watching item is removed, immediately update hero stage & shift focus to next item
    LaunchedEffect(state.continueWatching) {
        val cw = state.continueWatching
        if (activeContinueMediaId != null && cw.none { it.mediaId == activeContinueMediaId }) {
            pendingContinuePreview = null
            if (cw.isNotEmpty()) {
                val targetIdx = pendingFocusAfterRemoveIdx.coerceIn(0, cw.lastIndex)
                val nextItem = cw[targetIdx]
                activeContinueMediaId = nextItem.mediaId
                activeContinuePreview = nextItem.toStagePreview()
            } else {
                activeContinueMediaId = null
                activeContinuePreview = null
                isContinueWatchingFocused = false
            }
        }
        if (pendingFocusAfterRemoveIdx >= 0) {
            delay(70L)
            if (cw.isNotEmpty()) {
                runCatching { removeNextFocusRequester.requestFocus() }
                    .onFailure { runCatching { firstItemFocusRequester.requestFocus() } }
            } else {
                runCatching { firstHotRowFocusRequester.requestFocus() }
            }
            pendingFocusAfterRemoveIdx = -1
        }
    }

    // 200ms focus debounce for Continue Watching stage
    LaunchedEffect(pendingContinuePreview) {
        val target = pendingContinuePreview ?: return@LaunchedEffect
        delay(200L)
        activeContinuePreview = target
    }

    // Keep QR dialog open after import so phone console stays uninterrupted (and persistent server stays alive even after close!)
    // Also remove auto-close on importTick.

    val isCompactTv = LocalConfiguration.current.screenHeightDp <= 600
    val heroStageHeight = if (isCompactTv) 236.dp else 304.dp
    val emptyStageHeight = if (isCompactTv) 252.dp else 312.dp
    val stage = activeContinuePreview ?: defaultContinuePreview
    val showEmptyWelcome = !state.hasSource && state.continueWatching.isEmpty() && state.rows.isEmpty()
    val showHeroStage = state.continueWatching.isNotEmpty() && isContinueWatchingFocused && stage != null
    val showTopHeader = showEmptyWelcome || showHeroStage
    val homeContext = LocalContext.current
    val useLiteTvAnim = remember(homeContext) {
        android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.O ||
            TvHardwareProfile.detect(homeContext).tier == TvDeviceTier.LOW_RAM_STB
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(ReelColors.Ink)
    ) {
        // Cinema stage backdrop ONLY when focusing a Continue Watching item (hardware-adaptive crossfade)
        if (showHeroStage) {
            Crossfade(
                targetState = stage,
                animationSpec = tween(durationMillis = if (useLiteTvAnim) 0 else 240),
                label = "tv_home_hero_backdrop"
            ) { activeStage ->
            val hdBackdrop = rememberTvImageRequest(activeStage.backdropUrl, activeStage.referer, 1280, 720, upgradeToHd = true)
            val hdPoster = rememberTvImageRequest(activeStage.posterUrl, activeStage.referer, 480, 720, upgradeToHd = true)
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(372.dp)
            ) {
                if (hdBackdrop != null) {
                    AsyncImage(
                        model = hdBackdrop,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        alpha = 0.88f,
                        modifier = Modifier.fillMaxSize()
                    )
                    // Smooth left-to-right editorial vignette
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(
                                Brush.horizontalGradient(
                                    0.0f to ReelColors.Ink,
                                    0.42f to Color(0xCC16130F),
                                    0.70f to Color(0x2816130F),
                                    1.0f to Color.Transparent
                                )
                            )
                    )
                    // Smooth bottom fade into Continue Watching row
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(
                                Brush.verticalGradient(
                                    0.0f to Color(0x3816130F),
                                    0.58f to Color(0x5516130F),
                                    1.0f to ReelColors.Ink
                                )
                            )
                    )
                } else if (hdPoster != null) {
                    // Genre-matched cinema ambient glow + razor-sharp un-cropped 2:3 framed showcase on the right
                    val mood = remember(activeStage.title) {
                        CinemaMoodPalette.resolve(title = activeStage.title)
                    }
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(mood.radialBackdropBrush())
                    )
                    TvFilmPosterImage(
                        url = activeStage.posterUrl,
                        title = activeStage.title,
                        referer = activeStage.referer,
                        targetWidth = 480,
                        targetHeight = 720,
                        upgradeToHd = true,
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(top = 88.dp, end = TvOverscanPadding.Horizontal + 6.dp)
                            .width(136.dp)
                            .height(204.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .border(1.dp, ReelColors.Lamp.copy(alpha = 0.40f), RoundedCornerShape(12.dp))
                    )
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(
                                Brush.verticalGradient(
                                    0.65f to Color.Transparent,
                                    1.0f to ReelColors.Ink
                                )
                            )
                    )
                }
            }
            }
        }

        Column(modifier = Modifier.fillMaxSize()) {
            // Top Header (Refresh + QR + Clock + Hero): ONLY shown when at top (Continue Watching or Empty Welcome).
            // Completely hidden when scrolling down into poster shelves so posters fill the screen cleanly.
            if (showTopHeader) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(if (showEmptyWelcome) emptyStageHeight else heroStageHeight)
                        .padding(
                            start = 28.dp,
                            end = TvOverscanPadding.Horizontal,
                            top = if (isCompactTv) 18.dp else TvOverscanPadding.Vertical
                        )
                ) {
                    // Top-right minimal Apple TV toolbar: Refresh (animated) + QR + subtle clock
                    val navigateDownFromToolbar: () -> Boolean = {
                        if (state.continueWatching.isNotEmpty()) {
                            if (runCatching { firstItemFocusRequester.requestFocus() }.isFailure) {
                                scope.launch {
                                    runCatching { listState.scrollToItem(0, 0) }
                                    runCatching { continueRowState.scrollToItem(0, 0) }
                                    delay(70L)
                                    runCatching { firstItemFocusRequester.requestFocus() }
                                        .onFailure { runCatching { firstHotRowFocusRequester.requestFocus() } }
                                }
                            }
                        } else {
                            val targetRow = if (state.continueWatching.isNotEmpty()) 1 else 0
                            if (runCatching { firstHotRowFocusRequester.requestFocus() }.isFailure) {
                                scope.launch {
                                    runCatching { listState.animateScrollToItem(targetRow) }
                                    runCatching { firstHotRowState.scrollToItem(0, 0) }
                                    delay(70L)
                                    runCatching { firstHotRowFocusRequester.requestFocus() }
                                }
                            }
                        }
                        true
                    }
                    TvHomeTopToolbar(
                        isRefreshing = isRefreshing,
                        statusText = state.lanStatusMessage,
                        useLiteTvAnim = useLiteTvAnim,
                        firstButtonFocusRequester = toolbarFirstFocusRequester,
                        onPickBlindBox = { viewModel.pickBlindBox() },
                        onRefresh = viewModel::manualRefresh,
                        onOpenLan = { showLanDialog = true },
                        onNavigateDown = navigateDownFromToolbar,
                        modifier = Modifier.align(Alignment.TopEnd)
                    )

                    // Bottom-left dynamic preview details (only for empty state or Continue Watching focus)
                    if (showEmptyWelcome) {
                        Column(
                            modifier = Modifier
                                .align(Alignment.BottomStart)
                                .width(720.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Text(
                                text = "静候好片，为你掌一盏放映灯",
                                color = ReelColors.Paper,
                                fontFamily = TvSerifFontFamily,
                                fontWeight = FontWeight.Black,
                                fontSize = 40.sp
                            )
                            Text(
                                text = "纯净无广告本地播放器。手机扫码即可一键导入影视源与直播源。",
                                color = ReelColors.BodyText,
                                fontFamily = TvFontFamily,
                                fontSize = 24.sp
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                                TvActionButton(
                                    text = "手机扫码导入源",
                                    primary = true,
                                    modifier = Modifier.focusRequester(firstItemFocusRequester),
                                    onClick = { showLanDialog = true }
                                )
                                TvActionButton(text = "看电视直播", onClick = onOpenLive)
                            }
                        }
                    } else if (showHeroStage) {
                        stage.let { heroStage ->
                        Column(
                            modifier = Modifier
                                .align(Alignment.BottomStart)
                                .padding(bottom = 10.dp)
                                .width(700.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Text(
                                text = heroStage.title,
                                color = ReelColors.Paper,
                                fontFamily = TvSerifFontFamily,
                                fontWeight = FontWeight.Black,
                                fontSize = 44.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            if (heroStage.pills.isNotEmpty()) {
                                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                    heroStage.pills.take(4).forEachIndexed { idx, pill ->
                                        TvMetaPill(text = pill, highlighted = idx == 0)
                                    }
                                }
                            }
                            if (heroStage.synopsis.isNotBlank()) {
                                Text(
                                    text = heroStage.synopsis,
                                    color = ReelColors.BodyText,
                                    fontFamily = TvFontFamily,
                                    fontSize = 21.sp,
                                    lineHeight = 28.sp,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                        }
                    }
                }
            } else {
                // Dedicated non-overlapping toolbar row when scrolled or when Continue Watching is empty
                val navigateDownFromToolbar: () -> Boolean = {
                    val targetRow = if (state.continueWatching.isNotEmpty()) 1 else 0
                    if (runCatching { firstHotRowFocusRequester.requestFocus() }.isFailure) {
                        scope.launch {
                            runCatching { listState.animateScrollToItem(targetRow) }
                            runCatching { firstHotRowState.scrollToItem(0, 0) }
                            delay(70L)
                            runCatching { firstHotRowFocusRequester.requestFocus() }
                        }
                    }
                    true
                }
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(
                            start = 28.dp,
                            end = TvOverscanPadding.Horizontal,
                            top = if (isCompactTv) 16.dp else 22.dp,
                            bottom = 6.dp
                        )
                ) {
                    TvHomeTopToolbar(
                        isRefreshing = isRefreshing,
                        statusText = state.lanStatusMessage,
                        useLiteTvAnim = useLiteTvAnim,
                        firstButtonFocusRequester = toolbarFirstFocusRequester,
                        onPickBlindBox = { viewModel.pickBlindBox() },
                        onRefresh = viewModel::manualRefresh,
                        onOpenLan = { showLanDialog = true },
                        onNavigateDown = navigateDownFromToolbar,
                        modifier = Modifier.align(Alignment.CenterEnd)
                    )
                }
            }

            // Bottom Scrollable Rows (Continue Watching first, then uniform 2:3 poster rows)
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                contentPadding = PaddingValues(
                    top = 8.dp,
                    bottom = TvOverscanPadding.BottomSafe,
                    end = TvOverscanPadding.Horizontal
                ),
                verticalArrangement = Arrangement.spacedBy(32.dp)
            ) {
                if (state.continueWatching.isNotEmpty()) {
                    item(key = "continue_watching") {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            TvSectionTitle(
                                title = "继续观看",
                                modifier = Modifier.padding(start = 28.dp)
                            )
                            LazyRow(
                                state = continueRowState,
                                contentPadding = PaddingValues(start = 18.dp, end = 28.dp, top = 4.dp, bottom = 4.dp),
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                itemsIndexed(state.continueWatching, key = { _, h -> h.mediaId }) { idx, history ->
                                    val isFirstHomeItem = idx == 0
                                    val isRestoreTarget = restoreMediaId != null && history.mediaId == restoreMediaId
                                    val isRemoveNextTarget = pendingFocusAfterRemoveIdx >= 0 &&
                                        idx == pendingFocusAfterRemoveIdx.coerceIn(0, state.continueWatching.lastIndex)
                                    var mod: Modifier = Modifier
                                    if (isFirstHomeItem) mod = mod.focusRequester(firstItemFocusRequester)
                                    if (isRestoreTarget) mod = mod.focusRequester(restoreItemFocusRequester)
                                    if (isRemoveNextTarget) mod = mod.focusRequester(removeNextFocusRequester)
                                    // Safe padding inside each item guarantees scaled focus border is NEVER clipped on return
                                    Box(modifier = Modifier.padding(horizontal = 10.dp, vertical = 10.dp)) {
                                        TvContinueWatchingCard(
                                            history = history,
                                            modifier = mod,
                                            onFocused = {
                                                pendingEnterFocus = false
                                                isContinueWatchingFocused = true
                                                activeContinueMediaId = history.mediaId
                                                pendingContinuePreview = history.toStagePreview()
                                            },
                                            onClick = { onResumePlay(history) },
                                            onMenuClick = { longPressedHistory = history }
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                itemsIndexed(state.rows, key = { _, row -> row.id }) { rowIndex, row ->
                    val fallbackRowState = rememberLazyListState()
                    val activeRowState = if (rowIndex == 0) firstHotRowState else fallbackRowState
                    // Item 1: NEVER inject an inline toolbar inside "热播剧集" row — keep header fixed & clean!
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        TvSectionTitle(
                            title = row.title,
                            modifier = Modifier.padding(start = 28.dp)
                        )
                        LazyRow(
                            state = activeRowState,
                            contentPadding = PaddingValues(start = 18.dp, end = 28.dp, top = 4.dp, bottom = 4.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            itemsIndexed(row.items, key = { _, it -> "${row.id}_${it.id}" }) { cardIdx, media ->
                                val isFirstHotCard = rowIndex == 0 && cardIdx == 0
                                val isFirstHomeItem = state.continueWatching.isEmpty() && isFirstHotCard
                                val isRestoreTarget = restoreMediaId != null && media.id == restoreMediaId
                                var mod: Modifier = Modifier
                                if (isFirstHotCard) mod = mod.focusRequester(firstHotRowFocusRequester)
                                if (isFirstHomeItem) mod = mod.focusRequester(firstItemFocusRequester)
                                if (isRestoreTarget) mod = mod.focusRequester(restoreItemFocusRequester)
                                Box(modifier = Modifier.padding(horizontal = 8.dp, vertical = 10.dp)) {
                                    TvPosterCard(
                                        item = media,
                                        cardModifier = mod,
                                        onFocused = {
                                            pendingEnterFocus = false
                                            isContinueWatchingFocused = false
                                        },
                                        onClick = {
                                            viewModel.cacheAndOpen(media)
                                            onOpenDetail(media.id)
                                        }
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    // Apple TV / Infuse style Long-Press Context Menu for Continue Watching
    longPressedHistory?.let { hist ->
        Dialog(onDismissRequest = { longPressedHistory = null }) {
            Column(
                modifier = Modifier
                    .width(420.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(ReelColors.Ink2)
                    .border(2.dp, ReelColors.Lamp.copy(alpha = 0.65f), RoundedCornerShape(14.dp))
                    .padding(28.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Text(
                    text = hist.title,
                    color = ReelColors.Paper,
                    fontFamily = TvSerifFontFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 28.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                TvActionButton(
                    text = "继续播放",
                    primary = true,
                    modifier = Modifier.fillMaxWidth(),
                    onClick = {
                        longPressedHistory = null
                        onResumePlay(hist)
                    }
                )
                TvActionButton(
                    text = "查看详情与选集",
                    modifier = Modifier.fillMaxWidth(),
                    onClick = {
                        longPressedHistory = null
                        onOpenDetail(hist.mediaId)
                    }
                )
                TvActionButton(
                    text = "移出继续观看",
                    modifier = Modifier.fillMaxWidth(),
                    onClick = {
                        pendingFocusAfterRemoveIdx = state.continueWatching.indexOfFirst { it.mediaId == hist.mediaId }
                        longPressedHistory = null
                        viewModel.removeContinueWatching(hist.mediaId)
                    }
                )
            }
        }
    }

    blindBoxItem?.let { picked ->
        val watchNowFocus = remember { FocusRequester() }
        LaunchedEffect(picked.id) {
            delay(80L)
            runCatching { watchNowFocus.requestFocus() }
        }
        Dialog(onDismissRequest = viewModel::dismissBlindBox) {
            Row(
                modifier = Modifier
                    .width(740.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .background(ReelColors.Ink2)
                    .border(1.5.dp, ReelColors.Lamp.copy(alpha = 0.65f), RoundedCornerShape(16.dp))
                    .padding(26.dp),
                horizontalArrangement = Arrangement.spacedBy(22.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                TvFilmPosterImage(
                    url = picked.posterUrl,
                    title = picked.title,
                    referer = picked.posterReferer,
                    modifier = Modifier.width(146.dp).height(219.dp).clip(RoundedCornerShape(10.dp))
                )
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("掌灯抽片 · 盲盒推荐", color = ReelColors.Lamp, fontFamily = TvFontFamily, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                    Text(picked.title, color = ReelColors.Paper, fontFamily = TvSerifFontFamily, fontSize = 28.sp, fontWeight = FontWeight.Bold, maxLines = 2)
                    val meta = listOfNotNull(picked.year?.toString(), picked.rawCategory.takeIf(String::isNotBlank), picked.remarks.takeIf(String::isNotBlank)).joinToString(" · ")
                    if (meta.isNotBlank()) Text(meta, color = ReelColors.Dim, fontFamily = TvFontFamily, fontSize = 18.sp)
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        TvActionButton(
                            text = "立即观看",
                            primary = true,
                            modifier = Modifier.focusRequester(watchNowFocus),
                            onClick = {
                                viewModel.dismissBlindBox()
                                viewModel.cacheAndOpen(picked)
                                onOpenDetail(picked.id)
                            }
                        )
                        TvActionButton(text = "换一部", onClick = { viewModel.pickBlindBox() })
                        TvActionButton(text = "关闭", onClick = viewModel::dismissBlindBox)
                    }
                }
            }
        }
    }

    if (showLanDialog) {
        LanQrDialog(
            statusMessage = state.lanStatusMessage,
            onDismiss = { showLanDialog = false }
        )
    }
}

@Composable
private fun TvHomeTopToolbar(
    isRefreshing: Boolean,
    statusText: String,
    useLiteTvAnim: Boolean,
    firstButtonFocusRequester: FocusRequester,
    onPickBlindBox: () -> Unit,
    onRefresh: () -> Unit,
    onOpenLan: () -> Unit,
    onNavigateDown: () -> Boolean,
    modifier: Modifier = Modifier
) {
    val refreshRotation = if (isRefreshing && !useLiteTvAnim) {
        val transition = rememberInfiniteTransition(label = "tv_home_refresh_spin")
        val deg by transition.animateFloat(
            initialValue = 0f,
            targetValue = 360f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 750, easing = LinearEasing),
                repeatMode = RepeatMode.Restart
            ),
            label = "tv_home_refresh_deg"
        )
        deg
    } else 0f

    val displayMsg = statusText.ifBlank { if (isRefreshing) "正在刷新..." else "" }

    Row(
        modifier = modifier.onPreviewKeyEvent { keyEvent ->
            if (keyEvent.type == KeyEventType.KeyDown && keyEvent.key == Key.DirectionDown) {
                onNavigateDown()
            } else {
                false
            }
        },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        AnimatedVisibility(
            visible = displayMsg.isNotBlank(),
            enter = fadeIn(tween(140)),
            exit = fadeOut(tween(180))
        ) {
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(10.dp))
                    .background(Color(0xD9251E16))
                    .border(
                        width = 1.dp,
                        color = if (displayMsg.contains("✓")) ReelColors.FastGreen.copy(alpha = 0.65f) else ReelColors.Lamp.copy(alpha = 0.55f),
                        shape = RoundedCornerShape(10.dp)
                    )
                    .padding(horizontal = 14.dp, vertical = 8.dp)
            ) {
                Text(
                    text = displayMsg,
                    color = if (displayMsg.contains("✓")) ReelColors.FastGreen else ReelColors.Lamp,
                    fontFamily = TvFontFamily,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Medium
                )
            }
        }
        TvActionButton(
            text = "抽片",
            modifier = Modifier.focusRequester(firstButtonFocusRequester),
            onClick = onPickBlindBox
        )
        TvIconActionButton(
            icon = Icons.Outlined.Refresh,
            contentDescription = "刷新首页",
            iconModifier = Modifier.rotate(refreshRotation),
            onClick = onRefresh
        )
        TvIconActionButton(
            icon = Icons.Outlined.QrCode2,
            contentDescription = "扫码导源",
            onClick = onOpenLan
        )
        TvClockText()
    }
}

private fun cleanSiteDisplayName(raw: String): String {
    val base = raw.substringBefore("·").substringBefore("|").trim()
    return base.ifBlank { raw.trim() }
}

private fun WatchHistory.toStagePreview(): StagePreview {
    val cleanSite = cleanSiteDisplayName(siteName)
    val pills = listOfNotNull(
        episodeName.takeIf(String::isNotBlank),
        remainingText().takeIf(String::isNotBlank),
        cleanSite.takeIf(String::isNotBlank)
    )
    return StagePreview(
        title = title,
        backdropUrl = backdropUrl,
        posterUrl = posterUrl,
        referer = null,
        pills = pills,
        synopsis = "按确认键立即续播 · 菜单键查看详情或移出"
    )
}

private fun MediaItem.toStagePreview(): StagePreview {
    val pills = listOfNotNull(
        primaryScore()?.let { "评分 %.1f".format(it) },
        year?.toString(),
        region.takeIf(String::isNotBlank),
        remarks.takeIf(String::isNotBlank) ?: formattedDuration().takeIf(String::isNotBlank)
    )
    return StagePreview(
        title = title,
        backdropUrl = backdropUrl,
        posterUrl = posterUrl,
        referer = posterReferer,
        pills = pills,
        synopsis = synopsis.ifBlank { "按确认键进入详情页查看线路与选集" }
    )
}

private fun formatCurrentTime(): String =
    SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date())

@Composable
private fun TvContinueWatchingCard(
    history: WatchHistory,
    modifier: Modifier = Modifier,
    onFocused: () -> Unit,
    onClick: () -> Unit,
    onMenuClick: () -> Unit
) {
    val isCompactTv = LocalConfiguration.current.screenHeightDp <= 600
    val cardW = if (isCompactTv) 268.dp else 336.dp
    val cardH = if (isCompactTv) 151.dp else 189.dp
    val hasWideBackdrop = !history.backdropUrl.isNullOrBlank()
    TvFocusCard(
        onClick = onClick,
        onMenuClick = onMenuClick,
        onFocused = onFocused,
        focusedScale = 1.05f,
        shape = RoundedCornerShape(11.dp),
        modifier = modifier
            .width(cardW)
            .height(cardH)
    ) { isFocused ->
        Box(modifier = Modifier.fillMaxSize()) {
            TvFilmPosterImage(
                url = if (hasWideBackdrop) history.backdropUrl else history.posterUrl,
                title = history.title,
                fallbackUrl = if (hasWideBackdrop) history.posterUrl else null,
                targetWidth = if (hasWideBackdrop) 960 else 540,
                targetHeight = if (hasWideBackdrop) 540 else 810,
                upgradeToHd = true,
                // TopCenter framing keeps faces and poster titles nicely visible on vertical posters
                alignment = if (hasWideBackdrop) Alignment.Center else Alignment.TopCenter,
                modifier = Modifier.fillMaxSize()
            )
            // Sleek cinema bottom scrim
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.verticalGradient(
                            0.0f to Color.Transparent,
                            0.38f to Color(0x22120F0B),
                            0.74f to Color(0xBB120F0B),
                            1.0f to Color(0xF2120F0B)
                        )
                    )
            )
            // Bottom title + episode + subtle play badge
            Row(
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .fillMaxWidth()
                    .padding(start = 16.dp, end = 14.dp, bottom = 14.dp),
                verticalAlignment = Alignment.Bottom,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(3.dp)
                ) {
                    Text(
                        text = history.title,
                        color = if (isFocused) TvFocusFillColor else ReelColors.Paper,
                        fontFamily = TvFontFamily,
                        fontWeight = FontWeight.Bold,
                        fontSize = 22.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    val ep = listOf(history.formattedEpisodeLabel(), history.remainingText())
                        .filter(String::isNotBlank)
                        .joinToString(" · ")
                    if (ep.isNotBlank()) {
                        Text(
                            text = ep,
                            color = ReelColors.BodyText,
                            fontFamily = TvFontFamily,
                            fontSize = 16.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                Spacer(Modifier.width(10.dp))
                Box(
                    modifier = Modifier
                        .size(34.dp)
                        .clip(CircleShape)
                        .background(if (isFocused) ReelColors.Lamp else Color(0xB316130F))
                        .border(1.dp, ReelColors.Lamp.copy(alpha = 0.72f), CircleShape),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "▶",
                        color = if (isFocused) Color(0xFF161008) else ReelColors.Lamp,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
            // Edge-to-edge sleek golden progress bar along the bottom edge
            Box(
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .fillMaxWidth()
                    .height(4.dp)
                    .background(Color(0x55FFFFFF))
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(history.progressFraction().coerceAtLeast(0.05f))
                        .height(4.dp)
                        .background(ReelColors.Lamp)
                )
            }
        }
    }
}

/**
 * Uniform 2:3 poster card across Home, Library, Search, and Follows (192×288dp, 24sp title).
 */
@Composable
fun TvPosterCard(
    item: MediaItem,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    cardModifier: Modifier = Modifier,
    onFocused: (() -> Unit)? = null,
    onLongClick: (() -> Unit)? = null,
    onMenuClick: (() -> Unit)? = null
) {
    val isCompactTv = LocalConfiguration.current.screenHeightDp <= 600
    val cardW = if (isCompactTv) 148.dp else 186.dp
    val cardH = if (isCompactTv) 222.dp else 276.dp
    val titleSp = if (isCompactTv) 18.sp else 21.sp
    val metaSp = if (isCompactTv) 13.sp else 15.sp
    val badgeSp = if (isCompactTv) 12.sp else 14.sp
    var cardFocused by remember { mutableStateOf(false) }
    val metaLine = remember(item.year, item.region, item.remarks) {
        listOfNotNull(
            item.year?.toString(),
            item.region.takeIf(String::isNotBlank),
            item.remarks.takeIf { it.isNotBlank() && item.primaryScore() != null }
        ).take(2).joinToString(" · ")
    }
    // Responsive cinema gallery proportions:
    // - 1280x720dp TVs: 186x276dp (~5.5 across x 2 rows)
    // - 960x540dp high-DPI 4K projectors: 148x222dp (~5 across x 2 rows)
    Column(
        modifier = modifier.width(cardW),
        verticalArrangement = Arrangement.spacedBy(if (isCompactTv) 5.dp else 7.dp)
    ) {
        TvFocusCard(
            onClick = onClick,
            onLongClick = onLongClick,
            onMenuClick = onMenuClick,
            onFocused = onFocused,
            onFocusState = { cardFocused = it },
            shape = RoundedCornerShape(11.dp),
            modifier = cardModifier
                .width(cardW)
                .height(cardH)
        ) {
            Box(modifier = Modifier.fillMaxSize()) {
                TvFilmPosterImage(
                    url = item.posterUrl ?: item.backdropUrl,
                    title = item.title,
                    referer = item.posterReferer,
                    targetWidth = 360,
                    targetHeight = 540,
                    modifier = Modifier.fillMaxSize()
                )
                val score = item.primaryScore()
                val badge = score?.let { "★ %.1f".format(it) } ?: item.remarks.take(6)
                if (badge.isNotBlank()) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(if (isCompactTv) 6.dp else 8.dp)
                            .clip(RoundedCornerShape(6.dp))
                            .background(Color(0xD916130F))
                            .border(0.8.dp, ReelColors.Lamp.copy(alpha = 0.42f), RoundedCornerShape(6.dp))
                            .padding(horizontal = if (isCompactTv) 6.dp else 8.dp, vertical = 3.dp)
                    ) {
                        Text(
                            text = badge,
                            color = ReelColors.Lamp,
                            fontFamily = TvFontFamily,
                            fontSize = badgeSp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }
        }
        Column(
            modifier = Modifier.padding(horizontal = 3.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text(
                text = item.title,
                color = if (cardFocused) Color(0xFFF7DAA8) else ReelColors.Paper,
                fontFamily = TvFontFamily,
                fontSize = titleSp,
                fontWeight = if (cardFocused) FontWeight.Bold else FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (metaLine.isNotBlank()) {
                Text(
                    text = metaLine,
                    color = if (cardFocused) ReelColors.BodyText else ReelColors.Dim,
                    fontFamily = TvFontFamily,
                    fontSize = metaSp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

/** Isolated 30s clock composable so timer ticks never recompose the entire TV Home LazyColumn */
@Composable
private fun TvClockText() {
    var clockText by remember { mutableStateOf(formatCurrentTime()) }
    LaunchedEffect(Unit) {
        while (true) {
            clockText = formatCurrentTime()
            delay(30_000L)
        }
    }
    Text(
        text = clockText,
        color = ReelColors.Dim,
        fontFamily = TvFontFamily,
        fontWeight = FontWeight.Medium,
        fontSize = 22.sp,
        modifier = Modifier.padding(start = 6.dp)
    )
}
