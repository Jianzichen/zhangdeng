package com.reel.tv.ui.detail

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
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
import com.reel.tv.ui.components.TvActionButton
import com.reel.tv.ui.components.TvFilmPosterImage
import com.reel.tv.ui.components.TvFocusCard
import com.reel.tv.ui.components.TvFontFamily
import com.reel.tv.ui.components.TvMetaPill
import com.reel.tv.ui.components.TvOverscanPadding
import com.reel.tv.ui.components.TvSectionTitle
import com.reel.tv.ui.components.TvSerifFontFamily
import com.reel.tv.ui.components.rememberTvImageRequest
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Full playback snapshot forwarded from TV Detail to TvVodPlayerActivity so mid-season
 * episode clicks launch at 0ms without mistakenly falling back to stale watch history.
 */
data class TvPlayLaunchParams(
    val mediaId: String,
    val routeIndex: Int,
    val episodeIndex: Int,
    val title: String = "",
    val siteKey: String = "",
    val siteName: String = "",
    val routeFlag: String = "",
    val vodId: String = "",
    val rawPlayUrl: String = "",
    val episodeName: String = "",
    val startPositionMs: Long = 0L
)

/**
 * Infuse-inspired TV Detail screen:
 * - Full-bleed cinema backdrop + sharp 2:3 poster + frosted metadata pills + 24sp+ body
 * - Auto-focus on Play button
 * - 2-step Route Switcher dialog right next to Play
 * - 1-step Down to crisp horizontal episode strip (with 20-ep chunk tabs) — zero bottom clipping
 */
@Composable
fun TvDetailScreen(
    mediaId: String,
    onPlayEpisode: (TvPlayLaunchParams) -> Unit,
    onBack: () -> Unit,
    viewModel: TvDetailViewModel = hiltViewModel()
) {
    LaunchedEffect(mediaId) { viewModel.load(mediaId) }
    val state by viewModel.uiState.collectAsState()
    val media = state.media
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val playButtonFocusRequester = remember { FocusRequester() }
    var showRoutePicker by remember { mutableStateOf(false) }
    var reverseEpisodes by remember { mutableStateOf(false) }
    var focusedEpisodeTarget by remember { mutableStateOf<Pair<Int, Int>?>(null) }

    LaunchedEffect(focusedEpisodeTarget) {
        val target = focusedEpisodeTarget ?: return@LaunchedEffect
        delay(220L)
        viewModel.prewarmEpisodeAt(target.first, target.second)
    }

    // Item 8.4: Scroll to top & re-focus Play whenever opening another film via "相似可播推荐"
    LaunchedEffect(media?.id) {
        if (media != null) {
            listState.scrollToItem(0)
            delay(80L)
            runCatching { playButtonFocusRequester.requestFocus() }
        }
    }

    fun scrollToTop() {
        scope.launch { listState.animateScrollToItem(0) }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(ReelColors.Ink)
    ) {
        val detailContext = LocalContext.current
        val useLiteTvAnim = remember(detailContext) {
            android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.O ||
                TvHardwareProfile.detect(detailContext).tier == TvDeviceTier.LOW_RAM_STB
        }
        Crossfade(
            targetState = Triple(media?.backdropUrl, media?.posterReferer, media?.id),
            animationSpec = tween(durationMillis = if (useLiteTvAnim) 0 else 220),
            label = "tv_detail_backdrop"
        ) { (bgUrl, bgRef, _) ->
        val hdBackdropReq = rememberTvImageRequest(bgUrl, bgRef, 1280, 720, upgradeToHd = true)

        if (hdBackdropReq != null) {
            AsyncImage(
                model = hdBackdropReq,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                alpha = 0.72f,
                modifier = Modifier.fillMaxSize()
            )
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.horizontalGradient(
                            0.0f to ReelColors.Ink.copy(alpha = 0.96f),
                            0.48f to ReelColors.Ink.copy(alpha = 0.78f),
                            1.0f to ReelColors.Ink.copy(alpha = 0.32f)
                        )
                    )
            )
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.verticalGradient(
                            0.0f to Color(0x4416130F),
                            0.62f to Color(0xCC16130F),
                            1.0f to ReelColors.Ink
                        )
                    )
            )
        } else {
            // Never stretch vertical poster across a 4K TV screen: genre-matched cinema ambient glow instead
            val mood = remember(media?.title, media?.rawCategory, media?.genres, media?.kind) {
                CinemaMoodPalette.resolve(
                    title = media?.title.orEmpty(),
                    rawCategory = media?.rawCategory.orEmpty(),
                    genres = media?.genres.orEmpty(),
                    kind = media?.kind ?: com.reel.core.model.MediaKind.MOVIE
                )
            }
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(mood.radialBackdropBrush())
            )
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.verticalGradient(
                            0.0f to Color(0x2816130F),
                            0.65f to Color(0xBB16130F),
                            1.0f to ReelColors.Ink
                        )
                    )
            )
        }
        }

        if (media == null) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(
                    text = if (state.loading) "正在加载详情..." else state.statusNote.ifBlank { "未找到影片" },
                    color = ReelColors.Dim,
                    fontFamily = TvFontFamily,
                    fontSize = 26.sp
                )
            }
            return@Box
        }

        val currentRoute = state.routes.getOrNull(state.selectedRouteIndex)
        val episodes = currentRoute?.episodes.orEmpty()
        val chunks = EpisodeRangeChunker.chunk(episodes.size, pageSize = 20)
        val activeChunk = chunks.getOrNull(state.selectedChunkIndex) ?: (0 until episodes.size)
        val matchedResumeIdx = state.watchHistory?.let { h ->
            com.reel.core.model.EpisodeMatcher.resolveResumeIndex(episodes, h.episodeName, h.episodeIndex)
        } ?: -1
        val resumeIdx = matchedResumeIdx.coerceAtLeast(0).coerceIn(0, (episodes.size - 1).coerceAtLeast(0))

        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                start = TvOverscanPadding.Horizontal,
                end = TvOverscanPadding.Horizontal,
                top = TvOverscanPadding.Vertical + 10.dp,
                bottom = TvOverscanPadding.BottomSafe
            ),
            verticalArrangement = Arrangement.spacedBy(28.dp)
        ) {
            // Infuse Hero Metadata Row
            item(key = "header") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(36.dp),
                    verticalAlignment = Alignment.Top
                ) {
                    TvFilmPosterImage(
                        url = media.posterUrl ?: media.backdropUrl,
                        title = media.title,
                        referer = media.posterReferer,
                        targetWidth = 440,
                        targetHeight = 660,
                        modifier = Modifier
                            .width(220.dp)
                            .height(330.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .border(1.5.dp, ReelColors.Line, RoundedCornerShape(12.dp))
                    )

                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        Text(
                            text = media.title,
                            color = ReelColors.Paper,
                            fontFamily = TvSerifFontFamily,
                            fontWeight = FontWeight.Black,
                            fontSize = 44.sp,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )

                        // Frosted glass metadata pills
                        val pills = listOfNotNull(
                            media.externalRatings.douban?.let { "豆瓣 %.1f".format(it) }
                                ?: media.externalRatings.tmdb?.let { "TMDB %.1f".format(it) },
                            media.year?.toString(),
                            media.region.takeIf(String::isNotBlank),
                            media.formattedDuration().takeIf(String::isNotBlank),
                            if (state.routes.isNotEmpty()) "${state.routes.size} 条线路" else null
                        )
                        if (pills.isNotEmpty()) {
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                pills.take(5).forEachIndexed { idx, pill ->
                                    TvMetaPill(text = pill, highlighted = idx == 0)
                                }
                            }
                        }

                        if (media.synopsis.isNotBlank()) {
                            Text(
                                text = media.synopsis,
                                color = ReelColors.BodyText,
                                fontFamily = TvFontFamily,
                                fontSize = 22.sp,
                                lineHeight = 32.sp,
                                maxLines = 3,
                                overflow = TextOverflow.Ellipsis
                            )
                        }

                        if (media.cast.isNotEmpty()) {
                            Text(
                                text = "主演：${media.cast.take(5).joinToString(" · ")}",
                                color = ReelColors.Dim,
                                fontFamily = TvFontFamily,
                                fontSize = 20.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }

                        Spacer(Modifier.height(4.dp))
                        // Primary action bar: Play -> 2-step Route Picker -> Follow -> Watched
                        Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                            val playLabel = if (state.watchHistory != null) {
                                "▶ 继续 ${state.watchHistory!!.formattedEpisodeLabel()}".trim()
                            } else {
                                "▶ 立即播放"
                            }
                            TvActionButton(
                                text = playLabel,
                                primary = true,
                                modifier = Modifier.focusRequester(playButtonFocusRequester),
                                onFocused = ::scrollToTop,
                                onClick = {
                                    val targetEp = episodes.getOrNull(resumeIdx)
                                    if (targetEp != null && currentRoute != null) {
                                        val startPos = if (state.watchHistory != null && resumeIdx == matchedResumeIdx && state.watchHistory!!.positionMs > 5_000L) {
                                            state.watchHistory!!.positionMs
                                        } else 0L
                                        onPlayEpisode(
                                            TvPlayLaunchParams(
                                                mediaId = media.id,
                                                routeIndex = state.selectedRouteIndex,
                                                episodeIndex = resumeIdx,
                                                title = media.title,
                                                siteKey = currentRoute.siteKey,
                                                siteName = currentRoute.siteName,
                                                routeFlag = currentRoute.flag,
                                                vodId = currentRoute.vodId,
                                                rawPlayUrl = targetEp.playUrl,
                                                episodeName = targetEp.name,
                                                startPositionMs = startPos
                                            )
                                        )
                                    }
                                }
                            )
                            if (state.routes.isNotEmpty()) {
                                val routeName = currentRoute?.siteName?.ifBlank { "线路 ${state.selectedRouteIndex + 1}" } ?: "切换线路"
                                TvActionButton(
                                    text = "⇄ $routeName",
                                    onFocused = ::scrollToTop,
                                    onClick = { showRoutePicker = true }
                                )
                            }
                            TvActionButton(
                                text = if (state.isInWatchlist) "★ 已追剧" else "☆ 追剧",
                                onFocused = ::scrollToTop,
                                onClick = viewModel::toggleWatchlist
                            )
                            TvActionButton(
                                text = if (state.isWatched) "✓ 已看过" else "看过",
                                onFocused = ::scrollToTop,
                                onClick = viewModel::toggleWatched
                            )
                        }
                    }
                }
            }

            if (state.statusNote.isNotBlank()) {
                item(key = "status") {
                    Text(text = state.statusNote, color = ReelColors.Lamp, fontFamily = TvFontFamily, fontSize = 22.sp)
                }
            }

            // Single-row crisp horizontal episode strip (1-step down from Play, zero bottom cutoff)
            if (episodes.isNotEmpty()) {
                item(key = "episodes") {
                    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(16.dp)
                        ) {
                            TvSectionTitle(title = "选集", subtitle = "共 ${episodes.size} 集")
                            if (chunks.size > 1) {
                                LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                    itemsIndexed(chunks) { idx, range ->
                                        TvActionButton(
                                            text = EpisodeRangeChunker.formatLabel(range),
                                            primary = idx == state.selectedChunkIndex,
                                            onClick = { viewModel.selectChunk(idx) }
                                        )
                                    }
                                }
                            }
                        }

                        val slice = episodes.slice(activeChunk)
                        val displaySlice = if (reverseEpisodes) slice.mapIndexed { o, e -> o to e }.reversed() else slice.mapIndexed { o, e -> o to e }
                        LazyRow(
                            contentPadding = PaddingValues(vertical = 12.dp, horizontal = 4.dp),
                            horizontalArrangement = Arrangement.spacedBy(16.dp)
                        ) {
                            item(key = "detail_ep_order") {
                                TvActionButton(
                                    text = if (reverseEpisodes) "⇅ 倒序" else "⇅ 正序",
                                    onClick = { reverseEpisodes = !reverseEpisodes }
                                )
                            }
                            itemsIndexed(displaySlice) { _, (offset, ep) ->
                                val globalIdx = activeChunk.first + offset
                                val isResumeEp = matchedResumeIdx >= 0 && globalIdx == matchedResumeIdx
                                TvFocusCard(
                                    onFocused = {
                                        focusedEpisodeTarget = state.selectedRouteIndex to globalIdx
                                    },
                                    onClick = {
                                        val startPos = if (isResumeEp && state.watchHistory != null && state.watchHistory!!.positionMs > 5_000L) {
                                            state.watchHistory!!.positionMs
                                        } else 0L
                                        onPlayEpisode(
                                            TvPlayLaunchParams(
                                                mediaId = media.id,
                                                routeIndex = state.selectedRouteIndex,
                                                episodeIndex = globalIdx,
                                                title = media.title,
                                                siteKey = currentRoute?.siteKey.orEmpty(),
                                                siteName = currentRoute?.siteName.orEmpty(),
                                                routeFlag = currentRoute?.flag.orEmpty(),
                                                vodId = currentRoute?.vodId.orEmpty(),
                                                rawPlayUrl = ep.playUrl,
                                                episodeName = ep.name,
                                                startPositionMs = startPos
                                            )
                                        )
                                    },
                                    containerColor = if (isResumeEp) Color(0xFF2E2417) else ReelColors.Ink2,
                                    focusedScale = 1.08f,
                                    dimUnfocusedAlpha = 0.88f,
                                    modifier = Modifier
                                        .width(186.dp)
                                        .height(74.dp)
                                ) { isFocused ->
                                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                        Text(
                                            text = (if (isResumeEp) "▶ " else "") + ep.name.ifBlank { "第 ${globalIdx + 1} 集" },
                                            color = when {
                                                isFocused -> ReelColors.Lamp
                                                isResumeEp -> ReelColors.Lamp
                                                else -> ReelColors.Paper
                                            },
                                            fontFamily = TvFontFamily,
                                            fontSize = 24.sp,
                                            fontWeight = if (isFocused || isResumeEp) FontWeight.Bold else FontWeight.Medium,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.padding(horizontal = 14.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // N7: Similar / same-director playable recommendations on TV
            if (state.similarItems.isNotEmpty()) {
                item(key = "similar") {
                    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                        TvSectionTitle(title = "相似可播推荐", subtitle = "${state.similarItems.size} 部")
                        LazyRow(
                            contentPadding = PaddingValues(vertical = 10.dp, horizontal = 4.dp),
                            horizontalArrangement = Arrangement.spacedBy(18.dp)
                        ) {
                            itemsIndexed(state.similarItems) { _, rec ->
                                val sim = rec.media
                                TvFocusCard(
                                    onClick = { viewModel.load(sim.id) },
                                    modifier = Modifier.width(156.dp).height(234.dp)
                                ) { _ ->
                                    Box(Modifier.fillMaxSize()) {
                                        TvFilmPosterImage(
                                            url = sim.posterUrl,
                                            title = sim.title,
                                            referer = sim.posterReferer,
                                            modifier = Modifier.fillMaxSize()
                                        )
                                        Text(
                                            text = rec.reason,
                                            color = ReelColors.Lamp,
                                            fontFamily = TvFontFamily,
                                            fontSize = 13.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier
                                                .align(Alignment.BottomStart)
                                                .padding(8.dp)
                                                .clip(RoundedCornerShape(4.dp))
                                                .background(Color(0xD916130F))
                                                .padding(horizontal = 7.dp, vertical = 2.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    // 2-step Route Picker Dialog (clean vertical list, instant switch)
    if (showRoutePicker) {
        Dialog(onDismissRequest = { showRoutePicker = false }) {
            Column(
                modifier = Modifier
                    .width(560.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(ReelColors.Ink2)
                    .border(2.dp, ReelColors.Lamp.copy(alpha = 0.65f), RoundedCornerShape(14.dp))
                    .padding(28.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                TvSectionTitle(title = "选择播放线路", subtitle = "${state.routes.size} 条可用")
                TvActionButton(
                    text = if (state.isSearchingMore) "正在全站搜源..." else "＋ 搜索更多可用线路",
                    primary = false,
                    modifier = Modifier.fillMaxWidth(),
                    onClick = { viewModel.searchMoreRoutes() }
                )
                LazyColumn(
                    modifier = Modifier.height(360.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    contentPadding = PaddingValues(vertical = 8.dp)
                ) {
                    itemsIndexed(state.routes) { idx, route ->
                        val label = listOf(route.siteName, route.flag)
                            .filter(String::isNotBlank)
                            .distinct()
                            .joinToString(" · ")
                            .ifBlank { "线路 ${idx + 1}" }
                        TvActionButton(
                            text = "$label  (${route.episodes.size} 集)",
                            primary = idx == state.selectedRouteIndex,
                            modifier = Modifier.fillMaxWidth(),
                            onClick = {
                                viewModel.selectRoute(idx)
                                showRoutePicker = false
                            }
                        )
                    }
                }
            }
        }
    }
}
