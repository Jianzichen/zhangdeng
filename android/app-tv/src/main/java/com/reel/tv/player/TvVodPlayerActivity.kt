package com.reel.tv.player

import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.os.Bundle
import android.view.KeyEvent
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.annotation.OptIn
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import com.reel.core.data.MediaRepository
import com.reel.core.data.sync.LanSyncEngine
import com.reel.core.database.dao.HistoryDao
import com.reel.core.database.entity.SkipConfigEntity
import com.reel.core.database.prefs.ReelPreferences
import com.reel.core.designsystem.theme.ReelColors
import com.reel.core.designsystem.theme.ReelTheme
import com.reel.core.model.MediaItem
import com.reel.core.model.PlayRoute
import com.reel.core.model.WatchHistory
import com.reel.core.player.AudioTrackInfo
import com.reel.core.player.HeaderExtractor
import com.reel.core.player.MediaRequest
import com.reel.core.player.PlayerAudioOptions
import com.reel.core.player.ReelPlayerController
import com.reel.core.player.RouteCooldownRegistry
import com.reel.core.player.TvDeviceTier
import com.reel.core.player.TvHardwareProfile
import com.reel.core.player.VodPlaybackOptions
import com.reel.tv.ui.components.TvActionButton
import com.reel.tv.ui.components.TvFontFamily
import com.reel.tv.ui.components.TvOverscanPadding
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import javax.inject.Inject

private enum class VodOverlayPanel { NONE, BOTTOM_EPISODES, TOP_SETTINGS }

@AndroidEntryPoint
class TvVodPlayerActivity : ComponentActivity() {

    @Inject lateinit var repo: MediaRepository
    @Inject lateinit var prefs: ReelPreferences
    @Inject lateinit var historyDao: HistoryDao
    @Inject lateinit var okHttpClient: OkHttpClient
    @Inject lateinit var lanSyncEngine: LanSyncEngine
    @Inject lateinit var subtitleSearchClient: com.reel.core.metadata.SubtitleSearchClient

    private var onKeyHandler: ((KeyEvent) -> Boolean)? = null
    private var onSaveBeforeExit: (() -> Unit)? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        // N10: Wireless remote control & remote search handoff while player is foreground RESUMED
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.RESUMED) {
                launch {
                    lanSyncEngine.incomingRemoteKey.collect { cmd ->
                        val upper = cmd.key.uppercase()
                        if (upper == "VOL_UP" || upper == "VOL_DOWN") {
                            val am = getSystemService(Context.AUDIO_SERVICE) as? AudioManager
                            val dir = if (upper == "VOL_UP") AudioManager.ADJUST_RAISE else AudioManager.ADJUST_LOWER
                            am?.adjustStreamVolume(AudioManager.STREAM_MUSIC, dir, AudioManager.FLAG_SHOW_UI)
                            return@collect
                        }
                        val keyCode = when (upper) {
                            "UP" -> KeyEvent.KEYCODE_DPAD_UP
                            "DOWN" -> KeyEvent.KEYCODE_DPAD_DOWN
                            "LEFT" -> KeyEvent.KEYCODE_DPAD_LEFT
                            "RIGHT" -> KeyEvent.KEYCODE_DPAD_RIGHT
                            "OK" -> KeyEvent.KEYCODE_DPAD_CENTER
                            "BACK" -> KeyEvent.KEYCODE_BACK
                            "MENU" -> KeyEvent.KEYCODE_MENU
                            "PLAY_PAUSE" -> KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE
                            else -> return@collect
                        }
                        runCatching {
                            dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, keyCode))
                            dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_UP, keyCode))
                        }
                    }
                }
                launch {
                    lanSyncEngine.pendingRemoteSearch.collect { cmd ->
                        if (cmd != null) {
                            // Leave pendingRemoteSearch unconsumed so MainTvActivity consumes it on resume
                            onSaveBeforeExit?.invoke()
                            finish()
                        }
                    }
                }
            }
        }

        val mediaId = intent.getStringExtra(EXTRA_MEDIA_ID).orEmpty()
        val initialRoute = intent.getIntExtra(EXTRA_ROUTE_INDEX, 0)
        val initialEpisode = intent.getIntExtra(EXTRA_EPISODE_INDEX, 0)
        val snapTitle = intent.getStringExtra(EXTRA_TITLE).orEmpty()
        val snapSiteKey = intent.getStringExtra(EXTRA_SITE_KEY).orEmpty()
        val snapSiteName = intent.getStringExtra(EXTRA_SITE_NAME).orEmpty()
        val snapRouteFlag = intent.getStringExtra(EXTRA_ROUTE_FLAG).orEmpty()
        val snapVodId = intent.getStringExtra(EXTRA_VOD_ID).orEmpty()
        val snapRawPlayUrl = intent.getStringExtra(EXTRA_RAW_PLAY_URL).orEmpty()
        val snapEpName = intent.getStringExtra(EXTRA_EPISODE_NAME).orEmpty()
        val snapStartPosMs = intent.getLongExtra(EXTRA_START_POS_MS, 0L)

        val targetDensity = (resources.displayMetrics.heightPixels / 720f).coerceAtLeast(1.0f)
        val tvNormalizedDensity = Density(density = targetDensity, fontScale = 1.0f)

        setContent {
            ReelTheme {
                val elderMode by prefs.tvElderModeEnabled.collectAsState(initial = false)
                val effectiveDensity = remember(targetDensity, elderMode) {
                    Density(density = targetDensity, fontScale = if (elderMode) 1.15f else 1.0f)
                }
                CompositionLocalProvider(LocalDensity provides effectiveDensity) {
                    TvVodPlayerContent(
                        mediaId = mediaId,
                        initialRouteIndex = initialRoute,
                        initialEpisodeIndex = initialEpisode,
                        snapTitle = snapTitle,
                        snapSiteKey = snapSiteKey,
                        snapSiteName = snapSiteName,
                        snapRouteFlag = snapRouteFlag,
                        snapVodId = snapVodId,
                        snapRawPlayUrl = snapRawPlayUrl,
                        snapEpName = snapEpName,
                        snapStartPosMs = snapStartPosMs,
                        repo = repo,
                        prefs = prefs,
                        historyDao = historyDao,
                        okHttpClient = okHttpClient,
                        lanSyncEngine = lanSyncEngine,
                        subtitleSearchClient = subtitleSearchClient,
                        registerKeyHandler = { onKeyHandler = it },
                        registerSaveBeforeExit = { onSaveBeforeExit = it },
                        onExit = { finish() }
                    )
                }
            }
        }
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (onKeyHandler?.invoke(event) == true) return true
        return super.dispatchKeyEvent(event)
    }

    companion object {
        private const val EXTRA_MEDIA_ID = "media_id"
        private const val EXTRA_ROUTE_INDEX = "route_index"
        private const val EXTRA_EPISODE_INDEX = "episode_index"
        private const val EXTRA_TITLE = "title"
        private const val EXTRA_SITE_KEY = "site_key"
        private const val EXTRA_SITE_NAME = "site_name"
        private const val EXTRA_ROUTE_FLAG = "route_flag"
        private const val EXTRA_VOD_ID = "vod_id"
        private const val EXTRA_RAW_PLAY_URL = "raw_play_url"
        private const val EXTRA_EPISODE_NAME = "episode_name"
        private const val EXTRA_START_POS_MS = "start_pos_ms"

        fun createIntent(
            context: Context,
            mediaId: String,
            routeIndex: Int = 0,
            episodeIndex: Int = 0,
            title: String = "",
            siteKey: String = "",
            siteName: String = "",
            routeFlag: String = "",
            vodId: String = "",
            rawPlayUrl: String = "",
            episodeName: String = "",
            startPositionMs: Long = 0L
        ): Intent =
            Intent(context, TvVodPlayerActivity::class.java).apply {
                putExtra(EXTRA_MEDIA_ID, mediaId)
                putExtra(EXTRA_ROUTE_INDEX, routeIndex)
                putExtra(EXTRA_EPISODE_INDEX, episodeIndex)
                putExtra(EXTRA_TITLE, title)
                putExtra(EXTRA_SITE_KEY, siteKey)
                putExtra(EXTRA_SITE_NAME, siteName)
                putExtra(EXTRA_ROUTE_FLAG, routeFlag)
                putExtra(EXTRA_VOD_ID, vodId)
                putExtra(EXTRA_RAW_PLAY_URL, rawPlayUrl)
                putExtra(EXTRA_EPISODE_NAME, episodeName)
                putExtra(EXTRA_START_POS_MS, startPositionMs)
            }
    }
}

@OptIn(UnstableApi::class)
@Composable
private fun TvVodPlayerContent(
    mediaId: String,
    initialRouteIndex: Int,
    initialEpisodeIndex: Int,
    snapTitle: String,
    snapSiteKey: String,
    snapSiteName: String,
    snapRouteFlag: String,
    snapVodId: String,
    snapRawPlayUrl: String,
    snapEpName: String,
    snapStartPosMs: Long,
    repo: MediaRepository,
    prefs: ReelPreferences,
    historyDao: HistoryDao,
    okHttpClient: OkHttpClient,
    lanSyncEngine: LanSyncEngine,
    subtitleSearchClient: com.reel.core.metadata.SubtitleSearchClient,
    registerKeyHandler: ((KeyEvent) -> Boolean) -> Unit,
    registerSaveBeforeExit: (() -> Unit) -> Unit,
    onExit: () -> Unit
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val scope = rememberCoroutineScope()
    val controller = remember { ReelPlayerController(context, okHttpClient) }
    val useLiteTvAnim = remember(context) {
        android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.O ||
            TvHardwareProfile.detect(context).tier == TvDeviceTier.LOW_RAM_STB
    }
    val refreshedEpisodeKeys = remember { mutableStateListOf<String>() }

    var media by remember { mutableStateOf<MediaItem?>(null) }
    val preferMandarinAudio = remember(media?.title, snapTitle) {
        val t = media?.title?.ifBlank { snapTitle } ?: snapTitle
        t.contains("普通话") || t.contains("国语") || t.contains("中配") || t.contains("中文配音")
    }
    var routes by remember { mutableStateOf<List<PlayRoute>>(emptyList()) }
    var routeIndex by remember { mutableIntStateOf(initialRouteIndex) }
    var episodeIndex by remember { mutableIntStateOf(initialEpisodeIndex) }
    var panel by remember { mutableStateOf(VodOverlayPanel.NONE) }
    var showHud by remember { mutableStateOf(true) }
    var isPaused by remember { mutableStateOf(false) }
    var speed by remember { mutableFloatStateOf(1.0f) }
    var resizeMode by remember { mutableIntStateOf(AspectRatioFrameLayout.RESIZE_MODE_FIT) }
    var passthroughEnabled by remember { mutableStateOf(true) }
    var voiceEnhanceEnabled by remember { mutableStateOf(false) }
    var nightModeEnabled by remember { mutableStateOf(false) }
    var vodPrefetchEnabled by remember { mutableStateOf(true) }
    var hlsAdFilterEnabled by remember { mutableStateOf(true) }
    val adPenalizedSites by repo.observeAdPenalizedSiteKeys().collectAsState(initial = emptySet())
    var playerInstance by remember { mutableStateOf(controller.exoPlayer) }
    var reverseEpisodes by remember { mutableStateOf(false) }
    var sleepTimerMode by remember { mutableIntStateOf(0) }
    var sleepTimerEndMs by remember { mutableLongStateOf(0L) }
    var audioBadge by remember { mutableStateOf("") }
    var videoSpecBadge by remember { mutableStateOf("") }
    var audioTracks by remember { mutableStateOf<List<AudioTrackInfo>>(emptyList()) }
    var toastMsg by remember { mutableStateOf("正在解析播放地址...") }
    var positionMs by remember { mutableLongStateOf(0L) }
    var durationMs by remember { mutableLongStateOf(0L) }
    var introSkipSec by remember { mutableIntStateOf(0) }
    var outroSkipSec by remember { mutableIntStateOf(0) }
    var pausedSinceMs by remember { mutableLongStateOf(0L) }
    var showBurnInDimmer by remember { mutableStateOf(false) }
    var nextEpCountdownSec by remember { mutableIntStateOf(-1) }
    var lastPositiveCountdownSec by remember { mutableIntStateOf(8) }
    var nextEpDismissedForIndex by remember { mutableIntStateOf(-1) }
    var lastAdvancedKey by remember { mutableStateOf("") }
    var playerViewRef by remember { mutableStateOf<PlayerView?>(null) }
    var failoverState by remember { mutableStateOf(VodRouteFailoverState(0)) }
    var crossSourceSearched by remember { mutableStateOf(false) }
    var timeoutJob by remember { mutableStateOf<Job?>(null) }
    var seekDebounceJob by remember { mutableStateOf<Job?>(null) }
    var pendingSeekTargetMs by remember { mutableLongStateOf(-1L) }
    var seekOriginMs by remember { mutableLongStateOf(-1L) }
    var lastBackMs by remember { mutableLongStateOf(0L) }
    var lastInteractionMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var introSkippedForKey by remember { mutableStateOf("") }
    var subTracks by remember { mutableStateOf<List<com.reel.core.player.SubtitleTrackInfo>>(emptyList()) }
    var subBgAlpha by remember { mutableFloatStateOf(0.55f) }
    val episodeFocusRequester = remember { FocusRequester() }
    val settingsFocusRequester = remember { FocusRequester() }
    val nextEpPlayFocusRequester = remember { FocusRequester() }
    val nextEpCancelFocusRequester = remember { FocusRequester() }
    var nextEpSelectedAction by remember { mutableIntStateOf(0) } // 0=立即播放, 1=取消
    val showNextEpCard = nextEpCountdownSec > 0 &&
        panel == VodOverlayPanel.NONE &&
        routes.getOrNull(routeIndex)?.episodes?.getOrNull(episodeIndex + 1) != null

    LaunchedEffect(showNextEpCard) {
        if (showNextEpCard) {
            nextEpSelectedAction = 0
            repeat(8) {
                delay(40L)
                if (runCatching { nextEpPlayFocusRequester.requestFocus() }.isSuccess) return@LaunchedEffect
            }
        }
    }

    LaunchedEffect(toastMsg) {
        if (toastMsg.isNotBlank() &&
            !toastMsg.contains("正在") &&
            !toastMsg.contains("失败") &&
            !toastMsg.contains("超时")
        ) {
            delay(3_500L)
            toastMsg = ""
        }
    }

    // Auto-hide playback progress HUD after 4.5 seconds of remote inactivity while playing
    LaunchedEffect(showHud, isPaused, panel, lastInteractionMs) {
        if (showHud && !isPaused && panel == VodOverlayPanel.NONE) {
            delay(4_500L)
            showHud = false
        }
    }

    // Auto-hide bottom episode picker / top settings drawer after 8 seconds of remote inactivity while playing
    LaunchedEffect(panel, isPaused, toastMsg, lastInteractionMs) {
        val isPlaybackError = toastMsg.contains("失败") || toastMsg.contains("超时")
        if (panel != VodOverlayPanel.NONE && !isPaused && !isPlaybackError) {
            delay(8_000L)
            panel = VodOverlayPanel.NONE
        }
    }

    fun saveProgressNow() {
        val m = media ?: return
        val r = routes.getOrNull(routeIndex) ?: return
        val ep = r.episodes.getOrNull(episodeIndex) ?: return
        val pos = controller.currentPositionMs()
        val dur = controller.durationMs()
        if (pos <= 0L) return
        // Item 8.3: NonCancellable IO scope ensures exit progress always commits to Room
        CoroutineScope(SupervisorJob() + Dispatchers.IO + NonCancellable).launch {
            runCatching {
                repo.saveWatchProgress(
                    WatchHistory(
                        mediaId = m.id,
                        title = m.title,
                        posterUrl = m.posterUrl,
                        backdropUrl = m.backdropUrl,
                        siteKey = r.siteKey,
                        siteName = r.siteName,
                        vodId = r.vodId,
                        episodeIndex = episodeIndex,
                        episodeName = ep.name,
                        positionMs = pos,
                        durationMs = dur,
                        routeFlag = r.flag,
                        rawPlayUrl = ep.playUrl
                    )
                )
            }
        }
    }

    fun startPlayback(rIdx: Int, eIdx: Int, resumeMs: Long = 0L) {
        val r = routes.getOrNull(rIdx) ?: return
        val ep = r.episodes.getOrNull(eIdx) ?: return
        routeIndex = rIdx
        episodeIndex = eIdx
        isPaused = false
        pausedSinceMs = 0L
        showBurnInDimmer = false
        nextEpCountdownSec = -1
        toastMsg = "正在起播：${r.siteName} · ${ep.name}"
        showHud = true
        timeoutJob?.cancel()

        scope.launch {
            val hasAnySource = repo.hasAnyEnabledSource()
            if (!hasAnySource) {
                isPaused = true
                toastMsg = "当前未启用任何影视源，请先导入影视源"
                return@launch
            }
            val siteEnabled = repo.isSiteKeyEnabled(r.siteKey)
            if (!siteEnabled) {
                refreshedEpisodeKeys.add("${r.siteKey}|$eIdx")
                repo.invalidateResolvedUrl(r.siteKey, r.flag, ep.playUrl)
                val nextIdx = failoverState.nextUntriedAfter(rIdx) { idx ->
                    val candidate = routes.getOrNull(idx)
                    candidate != null &&
                        candidate.routeType != com.reel.core.model.RouteType.CLOUD_DRIVE &&
                        candidate.siteKey != r.siteKey
                }
                if (nextIdx != null) {
                    val nextEpIdx = eIdx.coerceIn(0, (routes[nextIdx].episodes.size - 1).coerceAtLeast(0))
                    toastMsg = "原播放源已删除，正在切换至 ${routes[nextIdx].siteName}"
                    startPlayback(nextIdx, nextEpIdx, resumeMs)
                } else {
                    isPaused = true
                    toastMsg = "原播放源已删除或停用，且暂无其他可用源"
                }
                return@launch
            }
            val resolved = runCatching {
                repo.resolvePlayUrl(r.siteKey, r.flag, ep.playUrl)
            }.getOrNull()
            val playUrl = resolved?.url?.takeIf(String::isNotBlank) ?: ep.playUrl
            val headers = (r.headers + ep.headers + (resolved?.headers.orEmpty()))

            controller.configureAudioOptions(
                PlayerAudioOptions(
                    passthroughEnabled = passthroughEnabled,
                    voiceEnhanceEnabled = voiceEnhanceEnabled
                )
            )
            controller.configureVodOptions(
                VodPlaybackOptions(
                    prefetchEnabled = vodPrefetchEnabled,
                    adFilterEnabled = hlsAdFilterEnabled
                )
            )

            fun triggerAutoSwitch(rIdxCur: Int, eIdxCur: Int, isRebuffer: Boolean, errDetail: String?) {
                timeoutJob?.cancel()
                // Always evict potentially expired/tokenized URLs (e.g. HTTP 444) from cache
                repo.invalidateResolvedUrl(r.siteKey, r.flag, ep.playUrl)

                // First line of defense: re-fetch fresh episode URL + headers from the same siteKey/vodId once per session
                val refreshKey = "${r.siteKey}|$eIdxCur"
                if (!isRebuffer && r.siteKey.isNotBlank() && r.vodId.isNotBlank() && refreshKey !in refreshedEpisodeKeys) {
                    refreshedEpisodeKeys.add(refreshKey)
                    toastMsg = "播放地址已过期，正在刷新直链…"
                    scope.launch {
                        val freshRoutes = runCatching {
                            repo.resolveSingleSiteRoutes(mediaId, r.siteKey, r.siteName, r.vodId, r.flag)
                        }.getOrDefault(emptyList())
                        val matchedRoute = freshRoutes.firstOrNull {
                            it.siteKey == r.siteKey && (r.flag.isBlank() || it.flag == r.flag)
                        } ?: freshRoutes.firstOrNull()
                        if (matchedRoute != null && matchedRoute.episodes.isNotEmpty()) {
                            val freshEpIdx = matchedRoute.episodes.indexOfFirst {
                                ep.name.isNotBlank() && it.name == ep.name
                            }.takeIf { it >= 0 }
                                ?: eIdxCur.coerceIn(0, matchedRoute.episodes.lastIndex)
                            val freshEp = matchedRoute.episodes[freshEpIdx]
                            val mergedRoutes = buildList {
                                addAll(freshRoutes)
                                val freshKeys = freshRoutes.map { "${it.siteKey}|${it.flag}|${it.vodId}" }.toSet()
                                addAll(routes.filter { "${it.siteKey}|${it.flag}|${it.vodId}" !in freshKeys })
                            }
                            val newRouteIdx = mergedRoutes.indexOfFirst {
                                it.siteKey == matchedRoute.siteKey && it.flag == matchedRoute.flag && it.vodId == matchedRoute.vodId
                            }.coerceAtLeast(0)
                            routes = mergedRoutes
                            failoverState = VodRouteFailoverState(mergedRoutes.size)
                            launch(Dispatchers.IO) {
                                runCatching { repo.backfillHistorySnapshot(mediaId, matchedRoute, freshEpIdx, freshEp, forceUpdate = true) }
                            }
                            startPlayback(newRouteIdx, freshEpIdx, positionMs.takeIf { it > 3_000L } ?: resumeMs)
                            return@launch
                        }
                        // Fallback to normal route switching if single-site refresh returned empty
                        triggerAutoSwitch(rIdxCur, eIdxCur, isRebuffer = false, errDetail = errDetail)
                    }
                    return
                }

                if (isRebuffer || refreshKey in refreshedEpisodeKeys) {
                    RouteCooldownRegistry.markCongested(r.siteKey)
                }
                val nextRoute = failoverState.nextUntriedAfter(rIdxCur) { idx ->
                    val candidate = routes.getOrNull(idx)
                    candidate != null &&
                        candidate.routeType != com.reel.core.model.RouteType.CLOUD_DRIVE &&
                        candidate.siteKey !in adPenalizedSites &&
                        !RouteCooldownRegistry.isCooledDown(candidate.siteKey)
                }
                if (nextRoute != null) {
                    val nextEpIdx = eIdxCur.coerceIn(0, (routes[nextRoute].episodes.size - 1).coerceAtLeast(0))
                    toastMsg = if (isRebuffer) {
                        "${r.siteName} 卡顿严重，已自动切至 ${routes[nextRoute].siteName}"
                    } else {
                        "${r.siteName} 播放失败，已自动切至 ${routes[nextRoute].siteName}"
                    }
                    startPlayback(nextRoute, nextEpIdx, positionMs)
                } else if (!crossSourceSearched && media != null) {
                    crossSourceSearched = true
                    toastMsg = if (isRebuffer) {
                        "当前线路卡顿严重，正在自动搜索更流畅的影视源..."
                    } else {
                        "当前源线路不可用，正在自动搜索其他可用影视源..."
                    }
                    scope.launch {
                        val expanded = runCatching { repo.searchMoreRoutesForMedia(media!!, routes) }.getOrDefault(routes)
                        val existingKeys = routes.map { "${it.siteKey}|${it.flag}|${it.vodId}" }.toSet()
                        val added = expanded.filter { nr ->
                            "${nr.siteKey}|${nr.flag}|${nr.vodId}" !in existingKeys &&
                                nr.routeType != com.reel.core.model.RouteType.CLOUD_DRIVE &&
                                nr.episodes.isNotEmpty()
                        }
                        val healthyAdded = added.filter { !RouteCooldownRegistry.isCooledDown(it.siteKey) }
                            .ifEmpty { added }
                        if (healthyAdded.isNotEmpty()) {
                            val newStartIdx = routes.size
                            routes = routes + healthyAdded
                            failoverState = VodRouteFailoverState(routes.size)
                            val nextEpIdx = eIdxCur.coerceIn(0, (healthyAdded.first().episodes.size - 1).coerceAtLeast(0))
                            toastMsg = "已自动切换至新源：${healthyAdded.first().siteName}"
                            startPlayback(newStartIdx, nextEpIdx, positionMs)
                        } else if (!isRebuffer) {
                            toastMsg = "播放失败（${errDetail.orEmpty()}），按「下键」手动切换线路"
                            panel = VodOverlayPanel.BOTTOM_EPISODES
                        } else {
                            toastMsg = ""
                        }
                    }
                } else if (!isRebuffer) {
                    toastMsg = "播放失败（${errDetail.orEmpty()}），按「下键」手动切换线路"
                    panel = VodOverlayPanel.BOTTOM_EPISODES
                }
            }

            val startPos = if (resumeMs > 0L) resumeMs else (introSkipSec * 1000L)
            val exo = controller.play(
                request = HeaderExtractor.extract(playUrl, headers),
                startPositionMs = startPos,
                onReady = {
                    timeoutJob?.cancel()
                    isPaused = false
                    pausedSinceMs = 0L
                    showBurnInDimmer = false
                    audioTracks = controller.getAudioTracks()
                    audioBadge = controller.currentAudioBadge()
                    videoSpecBadge = controller.currentVideoSpecBadge()
                    subTracks = controller.getSubtitleTracks()
                    controller.setNightMode(nightModeEnabled)
                    controller.autoPreferChineseSubtitle()
                    controller.autoPreferChineseAudio(preferMandarinAudio)
                    toastMsg = ""
                    lastInteractionMs = System.currentTimeMillis()
                    // Item 3: Prewarm next episode immediately so short cartoons like 《布鲁伊》 switch instantly!
                    val nextEp = routes.getOrNull(rIdx)?.episodes?.getOrNull(eIdx + 1)
                    if (nextEp != null) {
                        repo.prewarmEpisode(routes[rIdx], nextEp)
                    }
                },
                onError = { err ->
                    triggerAutoSwitch(rIdx, eIdx, isRebuffer = false, errDetail = ReelPlayerController.formatPlaybackError(err))
                },
                onSevereRebuffer = {
                    if (!isPaused) {
                        triggerAutoSwitch(rIdx, eIdx, isRebuffer = true, errDetail = null)
                    }
                },
                onAdsFiltered = { blocks, secs ->
                    if (r.siteKey.isNotBlank()) {
                        scope.launch(Dispatchers.IO) { runCatching { repo.recordAutoHlsAdHit(r.siteKey) } }
                    }
                    toastMsg = "已自动屏蔽 ${blocks} 段片源插播广告（省时 ${secs}s）"
                }
            )
            playerInstance = exo
            exo.setPlaybackSpeed(speed)
            playerViewRef?.player = exo

            // 5-second first-frame timeout auto-failover
            timeoutJob = scope.launch {
                delay(5_000L)
                if (controller.currentPositionMs() <= 0L && !isPaused) {
                    val nextRoute = failoverState.nextUntriedAfter(rIdx) { idx ->
                        val candidate = routes.getOrNull(idx)
                        candidate != null &&
                            candidate.routeType != com.reel.core.model.RouteType.CLOUD_DRIVE &&
                            candidate.siteKey !in adPenalizedSites &&
                            !RouteCooldownRegistry.isCooledDown(candidate.siteKey)
                    }
                    if (nextRoute != null) {
                        val nextEpIdx = eIdx.coerceIn(0, (routes[nextRoute].episodes.size - 1).coerceAtLeast(0))
                        toastMsg = "${r.siteName} 起播超时，已自动切至 ${routes[nextRoute].siteName}"
                        startPlayback(nextRoute, nextEpIdx, positionMs)
                    } else if (!crossSourceSearched && media != null) {
                        crossSourceSearched = true
                        toastMsg = "当前源起播超时，正在自动搜索其他可用影视源..."
                        val expanded = runCatching { repo.searchMoreRoutesForMedia(media!!, routes) }.getOrDefault(routes)
                        val existingKeys = routes.map { "${it.siteKey}|${it.flag}|${it.vodId}" }.toSet()
                        val added = expanded.filter { nr ->
                            "${nr.siteKey}|${nr.flag}|${nr.vodId}" !in existingKeys &&
                                nr.routeType != com.reel.core.model.RouteType.CLOUD_DRIVE &&
                                nr.episodes.isNotEmpty()
                        }
                        if (added.isNotEmpty()) {
                            val newStartIdx = routes.size
                            routes = routes + added
                            failoverState = VodRouteFailoverState(routes.size)
                            val nextEpIdx = eIdx.coerceIn(0, (added.first().episodes.size - 1).coerceAtLeast(0))
                            toastMsg = "已自动切换至新源：${added.first().siteName}"
                            startPlayback(newStartIdx, nextEpIdx, positionMs)
                        } else {
                            toastMsg = "全部线路均超时，按「下键」手动换源"
                            panel = VodOverlayPanel.BOTTOM_EPISODES
                        }
                    } else {
                        toastMsg = "全部线路均超时，按「下键」手动换源"
                        panel = VodOverlayPanel.BOTTOM_EPISODES
                    }
                }
            }
        }
    }

    LaunchedEffect(mediaId) {
        passthroughEnabled = prefs.audioPassthroughEnabled.first()
        voiceEnhanceEnabled = prefs.voiceEnhanceEnabled.first()
        nightModeEnabled = prefs.nightModeEnabled.first()
        vodPrefetchEnabled = prefs.vodPrefetchEnabled.first()
        hlsAdFilterEnabled = prefs.hlsAdFilterEnabled.first()
        subBgAlpha = prefs.subtitleBgAlpha.first()
        val item = repo.getMediaById(mediaId) ?: if (snapRawPlayUrl.isNotBlank() || (snapSiteKey.isNotBlank() && snapVodId.isNotBlank())) {
            MediaItem(id = mediaId, title = snapTitle.ifBlank { "正在播放" })
        } else return@LaunchedEffect
        media = item
        val skip = historyDao.getSkipConfig(item.id)
        introSkipSec = skip?.introSeconds ?: 0
        outroSkipSec = skip?.outroSeconds ?: 0
        val hist = repo.getWatchHistory(item.id)

        // Item 3 & 5A: 0ms instant snapshot start ONLY when snapshot matches the requested episode
        // (prevents clicking Episode 18 from accidentally playing a stale Episode 1 history URL!).
        val histMatchesRequestedEp = hist != null &&
            (snapEpName.isBlank() || hist.episodeName.isBlank() || hist.episodeName == snapEpName) &&
            (hist.episodeIndex == null || hist.episodeIndex == initialEpisodeIndex)
        val fastUrl = snapRawPlayUrl.ifBlank { if (histMatchesRequestedEp) hist?.rawPlayUrl.orEmpty() else "" }
        val fastSiteKey = snapSiteKey.ifBlank { if (histMatchesRequestedEp) hist?.siteKey.orEmpty() else "" }
        val fastSiteName = snapSiteName.ifBlank { if (histMatchesRequestedEp) hist?.siteName.orEmpty() else "" }.ifBlank { "上次源" }
        val fastFlag = snapRouteFlag.ifBlank { if (histMatchesRequestedEp) hist?.routeFlag.orEmpty() else "" }
        val fastEpName = snapEpName.ifBlank { if (histMatchesRequestedEp) hist?.episodeName.orEmpty() else "" }
        val fastResumeMs = if (snapStartPosMs > 5_000L) {
            snapStartPosMs
        } else if (histMatchesRequestedEp && hist.positionMs > 5_000L) {
            hist.positionMs
        } else 0L

        if (fastUrl.isNotBlank() && fastSiteKey.isNotBlank()) {
            val synthetic = PlayRoute(
                siteKey = fastSiteKey,
                siteName = fastSiteName,
                vodId = snapVodId.ifBlank { hist?.vodId.orEmpty() },
                flag = fastFlag,
                episodes = listOf(com.reel.core.model.Episode(index = initialEpisodeIndex + 1, name = fastEpName.ifBlank { "当前集" }, playUrl = fastUrl))
            )
            routes = listOf(synthetic)
            failoverState = VodRouteFailoverState(1)
            toastMsg = "正在连接 $fastSiteName…"
            startPlayback(0, 0, fastResumeMs)

            // Hydrate full routes & episodes asynchronously in background — exact siteKey/vodId FIRST so Mandarin never flips to English!
            val fastVodIdBg = snapVodId.ifBlank { hist?.vodId.orEmpty() }
            scope.launch {
                val fullRoutes = runCatching {
                    val single = if (fastSiteKey.isNotBlank() && fastVodIdBg.isNotBlank()) {
                        repo.resolveSingleSiteRoutes(item.id, fastSiteKey, fastSiteName, fastVodIdBg, fastFlag)
                    } else emptyList()
                    single.ifEmpty { repo.getCachedPlayableRoutes(item.id) }
                        .ifEmpty { repo.resolveRoutesForMedia(item) }
                }.getOrDefault(emptyList())
                if (fullRoutes.isNotEmpty() && refreshedEpisodeKeys.isEmpty() && !crossSourceSearched) {
                    val rIdxMatch = fullRoutes.indexOfFirst { it.siteKey == fastSiteKey && (fastFlag.isBlank() || it.flag == fastFlag) }
                    if (rIdxMatch >= 0) {
                        routes = fullRoutes
                        failoverState = VodRouteFailoverState(fullRoutes.size)
                        val eps = fullRoutes[rIdxMatch].episodes
                        val eIdxMatch = eps.indexOfFirst { fastEpName.isNotBlank() && it.name == fastEpName }
                            .takeIf { it >= 0 }
                            ?: initialEpisodeIndex.coerceIn(0, (eps.size - 1).coerceAtLeast(0))
                        routeIndex = rIdxMatch
                        episodeIndex = eIdxMatch
                        eps.getOrNull(eIdxMatch + 1)?.let { repo.prewarmEpisode(fullRoutes[rIdxMatch], it) }
                    } else {
                        // NEVER silently overwrite routeIndex = 0 with an unrelated/English route!
                        val extra = fullRoutes.filter { "${it.siteKey}|${it.flag}|${it.vodId}" != "${synthetic.siteKey}|${synthetic.flag}|${synthetic.vodId}" }
                        routes = listOf(synthetic) + extra
                        failoverState = VodRouteFailoverState(routes.size)
                        routeIndex = 0
                        episodeIndex = 0
                    }
                } else if (fullRoutes.isNotEmpty()) {
                    // Merge newly hydrated routes without clobbering an active failover/refresh session
                    val existingKeys = routes.map { "${it.siteKey}|${it.flag}|${it.vodId}" }.toSet()
                    val extra = fullRoutes.filter { "${it.siteKey}|${it.flag}|${it.vodId}" !in existingKeys }
                    if (extra.isNotEmpty()) {
                        routes = routes + extra
                        failoverState = VodRouteFailoverState(routes.size)
                    }
                }
            }
            return@LaunchedEffect
        }

        val fastVodId = snapVodId.ifBlank { hist?.vodId.orEmpty() }
        val resolvedRoutes = runCatching { repo.getCachedPlayableRoutes(item.id) }
            .getOrDefault(emptyList())
            .ifEmpty { item.routes.filter { it.episodes.isNotEmpty() } }
            .ifEmpty {
                if (fastSiteKey.isNotBlank() && fastVodId.isNotBlank()) {
                    runCatching {
                        repo.resolveSingleSiteRoutes(item.id, fastSiteKey, fastSiteName, fastVodId, fastFlag)
                    }.getOrDefault(emptyList())
                } else {
                    emptyList()
                }
            }
            .ifEmpty { repo.resolveRoutesForMedia(item) }
        routes = resolvedRoutes
        failoverState = VodRouteFailoverState(resolvedRoutes.size)
        val safeRoute = resolvedRoutes.indexOfFirst {
            fastSiteKey.isNotBlank() && it.siteKey == fastSiteKey && (fastFlag.isBlank() || it.flag == fastFlag)
        }.takeIf { it >= 0 }
            ?: initialRouteIndex.coerceIn(0, (resolvedRoutes.size - 1).coerceAtLeast(0))
        val targetEps = resolvedRoutes.getOrNull(safeRoute)?.episodes.orEmpty()
        val safeEp = targetEps.indexOfFirst { fastEpName.isNotBlank() && it.name == fastEpName }
            .takeIf { it >= 0 }
            ?: initialEpisodeIndex.coerceIn(0, (targetEps.size - 1).coerceAtLeast(0))
        val matchedEp = targetEps.getOrNull(safeEp)
        if (matchedEp != null) {
            scope.launch(Dispatchers.IO) {
                runCatching { repo.backfillHistorySnapshot(item.id, resolvedRoutes[safeRoute], safeEp, matchedEp) }
            }
        }
        val resumeMs = if (hist != null && ((hist.episodeName.isNotBlank() && hist.episodeName == matchedEp?.name) || hist.episodeIndex == safeEp) && hist.positionMs > 5_000L) hist.positionMs else 0L
        startPlayback(safeRoute, safeEp, resumeMs)
    }

    fun playNextEpisodeNow() {
        val r = routes.getOrNull(routeIndex) ?: return
        val nextEp = episodeIndex + 1
        if (nextEp >= r.episodes.size) return
        lastAdvancedKey = "$routeIndex|$episodeIndex"
        nextEpCountdownSec = -1
        saveProgressNow()
        failoverState.reset()
        startPlayback(routeIndex, nextEp, 0L)
    }

    fun dismissNextEpCard() {
        nextEpDismissedForIndex = episodeIndex
        nextEpCountdownSec = -1
    }

    // Single lifecycle-scoped listener (prevents duplicate STATE_ENDED skips & never falsely marks buffering as paused)
    DisposableEffect(playerInstance) {
        val exo = playerInstance
        val listener = object : Player.Listener {
            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                isPaused = !playWhenReady
                if (playWhenReady) {
                    pausedSinceMs = 0L
                    showBurnInDimmer = false
                } else if (pausedSinceMs == 0L) {
                    pausedSinceMs = System.currentTimeMillis()
                }
            }
            override fun onIsPlayingChanged(playing: Boolean) {
                if (playing) {
                    isPaused = false
                    pausedSinceMs = 0L
                    showBurnInDimmer = false
                } else if (!exo.playWhenReady) {
                    isPaused = true
                    if (pausedSinceMs == 0L) pausedSinceMs = System.currentTimeMillis()
                }
            }
            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == Player.STATE_ENDED) {
                    val key = "$routeIndex|$episodeIndex"
                    if (lastAdvancedKey == key) return
                    val r = routes.getOrNull(routeIndex) ?: return
                    val nextEp = episodeIndex + 1
                    if (nextEp < r.episodes.size) {
                        lastAdvancedKey = key
                        failoverState.reset()
                        startPlayback(routeIndex, nextEp, 0L)
                    }
                }
            }
        }
        exo.addListener(listener)
        onDispose { runCatching { exo.removeListener(listener) } }
    }

    // L3: Listen for live subtitle push from Phone over LAN
    LaunchedEffect(Unit) {
        lanSyncEngine.incomingSubtitlePush.collect { payload ->
            val ext = if (payload.format.equals("vtt", true)) "vtt" else "srt"
            val f = subtitleSearchClient.writeShiftedSubtitleFile(context.cacheDir, "lan_pushed.$ext", payload.content, 0L)
            val mime = if (ext == "vtt") androidx.media3.common.MimeTypes.TEXT_VTT else androidx.media3.common.MimeTypes.APPLICATION_SUBRIP
            controller.attachExternalSubtitle(android.net.Uri.fromFile(f), mime, payload.title, payload.lang)
            subTracks = controller.getSubtitleTracks()
            toastMsg = "已挂载手机推送字幕：${payload.title.take(18)}"
        }
    }

    fun reportHardAdAndSwitchToCleanRoute() {
        val curRoute = routes.getOrNull(routeIndex) ?: return
        val bannedKeys = adPenalizedSites + curRoute.siteKey
        val curEpName = curRoute.episodes.getOrNull(episodeIndex)?.name
        panel = VodOverlayPanel.NONE
        scope.launch {
            if (curRoute.siteKey.isNotBlank()) {
                withContext(Dispatchers.IO) { runCatching { repo.markSiteHasHardAd(curRoute.siteKey) } }
            }
            val cleanIdx = routes.indexOfFirst { r ->
                r.siteKey !in bannedKeys &&
                    r.routeType == com.reel.core.model.RouteType.DIRECT &&
                    r.episodes.isNotEmpty()
            }
            if (cleanIdx >= 0) {
                val target = routes[cleanIdx]
                val targetEpIdx = com.reel.core.model.EpisodeMatcher.resolveResumeIndex(
                    target.episodes, curEpName, episodeIndex
                ).coerceAtLeast(0)
                failoverState.markTried(routeIndex)
                routes.forEachIndexed { idx, rt ->
                    if (rt.siteKey in bannedKeys) failoverState.markTried(idx)
                }
                toastMsg = "已降权「${curRoute.siteName}」，正切至干净源「${target.siteName}」"
                startPlayback(cleanIdx, targetEpIdx, positionMs)
                return@launch
            }
            val m = media
            if (m != null) {
                toastMsg = "已降权「${curRoute.siteName}」，正在搜寻其他干净线路…"
                val expanded = runCatching { repo.searchMoreRoutesForMedia(m, routes) }.getOrDefault(routes)
                val existingKeys = routes.map { "${it.siteKey}|${it.flag}|${it.vodId}" }.toSet()
                val newClean = expanded.firstOrNull { r ->
                    "${r.siteKey}|${r.flag}|${r.vodId}" !in existingKeys &&
                        r.siteKey !in bannedKeys &&
                        r.routeType == com.reel.core.model.RouteType.DIRECT &&
                        r.episodes.isNotEmpty()
                }
                if (newClean != null) {
                    val newIdx = routes.size
                    routes = routes + newClean
                    failoverState = VodRouteFailoverState(routes.size)
                    routes.forEachIndexed { idx, rt ->
                        if (rt.siteKey in bannedKeys) failoverState.markTried(idx)
                    }
                    val targetEpIdx = com.reel.core.model.EpisodeMatcher.resolveResumeIndex(
                        newClean.episodes, curEpName, episodeIndex
                    ).coerceAtLeast(0)
                    toastMsg = "已自动切至干净源「${newClean.siteName}」"
                    startPlayback(newIdx, targetEpIdx, positionMs)
                    return@launch
                }
            }
            toastMsg = "已标记「${curRoute.siteName}」含广告，暂未搜到其他干净源"
        }
    }

    // Progress poller + reliable HUD auto-hide + sleep timer 30s fade + outro skip + next-episode countdown + burn-in dimmer
    LaunchedEffect(Unit) {
        while (true) {
            delay(1_000L)
            positionMs = controller.currentPositionMs()
            durationMs = controller.durationMs()
            if (sleepTimerMode > 0 && sleepTimerEndMs > 0L) {
                val leftMs = sleepTimerEndMs - System.currentTimeMillis()
                if (leftMs <= 0L) {
                    sleepTimerMode = 0
                    sleepTimerEndMs = 0L
                    controller.exoPlayer?.pause()
                    controller.setVolume(1f)
                    isPaused = true
                    toastMsg = "睡眠定时结束，已暂停播放"
                } else if (leftMs <= 30_000L) {
                    controller.setVolume((leftMs / 30_000f).coerceIn(0f, 1f))
                }
            }
            if (showHud && !isPaused && panel == VodOverlayPanel.NONE &&
                System.currentTimeMillis() - lastInteractionMs >= 4_500L
            ) {
                showHud = false
            }
            if (isPaused && controller.exoPlayer?.playWhenReady == false &&
                pausedSinceMs > 0L && System.currentTimeMillis() - pausedSinceMs >= 5 * 60 * 1000L
            ) {
                showBurnInDimmer = true
            }
            val r = routes.getOrNull(routeIndex)
            val hasNext = r != null && episodeIndex + 1 < r.episodes.size
            val remainSec = if (durationMs > 0L) ((durationMs - positionMs).coerceAtLeast(0L) / 1000L).toInt() else Int.MAX_VALUE
            val epKey = "$routeIndex|$episodeIndex"

            // RB-3: Auto-skip intro once per episode on TV (mirrors Phone behavior)
            if (!isPaused && introSkipSec > 0 && durationMs > introSkipSec * 1000L + 5_000L &&
                introSkippedForKey != epKey && positionMs in 1_000L..(introSkipSec * 1000L - 500L)
            ) {
                introSkippedForKey = epKey
                controller.seekTo(introSkipSec * 1000L)
                positionMs = introSkipSec * 1000L
                toastMsg = "已自动跳过片头 ${introSkipSec} 秒"
            }

            if (!isPaused && hasNext && outroSkipSec > 0 && remainSec <= outroSkipSec) {
                if (lastAdvancedKey != epKey) {
                    lastAdvancedKey = epKey
                    nextEpCountdownSec = -1
                    failoverState.reset()
                    startPlayback(routeIndex, episodeIndex + 1, 0L)
                }
            } else if (!isPaused && hasNext && durationMs > 60_000L && remainSec in 1..15 && nextEpDismissedForIndex != episodeIndex) {
                val sec = remainSec.coerceAtMost(8)
                lastPositiveCountdownSec = sec
                nextEpCountdownSec = sec
            } else {
                nextEpCountdownSec = -1
            }
        }
    }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        registerSaveBeforeExit { saveProgressNow() }
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_PAUSE -> {
                    // Only save progress on pause so translucent system dialogs never interrupt playback
                    saveProgressNow()
                }
                Lifecycle.Event.ON_STOP -> {
                    val changingConfig = (context as? ComponentActivity)?.isChangingConfigurations == true
                    if (!changingConfig) {
                        controller.pause()
                        isPaused = true
                        pausedSinceMs = System.currentTimeMillis()
                        saveProgressNow()
                        lanSyncEngine.requestSilentSync()
                    }
                }
                Lifecycle.Event.ON_RESUME -> {
                    val playingNow = controller.isPlaying()
                    isPaused = !playingNow
                    if (isPaused) {
                        showHud = true
                    }
                }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            timeoutJob?.cancel()
            saveProgressNow()
            controller.release()
        }
    }

    // D-pad shortcut contract
    LaunchedEffect(panel, isPaused, showBurnInDimmer, routeIndex, episodeIndex, showNextEpCard, nextEpSelectedAction) {
        registerKeyHandler { event ->
            if (event.action != KeyEvent.ACTION_DOWN) return@registerKeyHandler false
            val isPlaybackControlKey = when (event.keyCode) {
                KeyEvent.KEYCODE_BACK,
                KeyEvent.KEYCODE_DPAD_CENTER,
                KeyEvent.KEYCODE_ENTER,
                KeyEvent.KEYCODE_DPAD_LEFT,
                KeyEvent.KEYCODE_DPAD_RIGHT,
                KeyEvent.KEYCODE_DPAD_DOWN,
                KeyEvent.KEYCODE_DPAD_UP,
                KeyEvent.KEYCODE_MENU,
                KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> true
                else -> false
            }
            if (!isPlaybackControlKey) return@registerKeyHandler false
            lastInteractionMs = System.currentTimeMillis()
            if (showBurnInDimmer) {
                showBurnInDimmer = false
                pausedSinceMs = if (isPaused) System.currentTimeMillis() else 0L
                return@registerKeyHandler true
            }
            when (event.keyCode) {
                KeyEvent.KEYCODE_BACK -> {
                    if (showNextEpCard) {
                        dismissNextEpCard()
                        true
                    } else if (panel != VodOverlayPanel.NONE) {
                        panel = VodOverlayPanel.NONE
                        true
                    } else {
                        val now = System.currentTimeMillis()
                        if (now - lastBackMs < 2_000L) {
                            saveProgressNow()
                            onExit()
                        } else {
                            lastBackMs = now
                            toastMsg = "再按一次返回退出播放"
                            showHud = true
                        }
                        true
                    }
                }
                KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> {
                    // Direct deterministic dispatch on next-episode card (never falls through to pause!)
                    if (showNextEpCard) {
                        if (nextEpSelectedAction == 0) playNextEpisodeNow() else dismissNextEpCard()
                        true
                    } else if (panel == VodOverlayPanel.NONE) {
                        val playing = controller.togglePlayPause()
                        isPaused = !playing
                        pausedSinceMs = if (isPaused) System.currentTimeMillis() else 0L
                        showHud = true
                        true
                    } else false
                }
                KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> {
                    val playing = controller.togglePlayPause()
                    isPaused = !playing
                    pausedSinceMs = if (isPaused) System.currentTimeMillis() else 0L
                    showHud = true
                    true
                }
                KeyEvent.KEYCODE_DPAD_LEFT -> {
                    if (showNextEpCard) {
                        nextEpSelectedAction = 0
                        runCatching { nextEpPlayFocusRequester.requestFocus() }
                        true
                    } else if (panel == VodOverlayPanel.NONE) {
                        val step = if (event.repeatCount > 2) 30_000L else 10_000L
                        val cur = controller.currentPositionMs()
                        if (pendingSeekTargetMs < 0L) seekOriginMs = cur
                        val base = if (pendingSeekTargetMs >= 0L) pendingSeekTargetMs else cur
                        pendingSeekTargetMs = (base - step).coerceAtLeast(0L)
                        positionMs = pendingSeekTargetMs
                        showHud = true
                        seekDebounceJob?.cancel()
                        seekDebounceJob = scope.launch {
                            delay(300L)
                            val target = pendingSeekTargetMs
                            pendingSeekTargetMs = -1L
                            seekOriginMs = -1L
                            if (target >= 0L) controller.seekTo(target)
                        }
                        true
                    } else false
                }
                KeyEvent.KEYCODE_DPAD_RIGHT -> {
                    if (showNextEpCard) {
                        nextEpSelectedAction = 1
                        runCatching { nextEpCancelFocusRequester.requestFocus() }
                        true
                    } else if (panel == VodOverlayPanel.NONE) {
                        val step = if (event.repeatCount > 2) 30_000L else 10_000L
                        val cur = controller.currentPositionMs()
                        if (pendingSeekTargetMs < 0L) seekOriginMs = cur
                        val base = if (pendingSeekTargetMs >= 0L) pendingSeekTargetMs else cur
                        pendingSeekTargetMs = (base + step).coerceIn(0L, durationMs.coerceAtLeast(base + step))
                        positionMs = pendingSeekTargetMs
                        showHud = true
                        seekDebounceJob?.cancel()
                        seekDebounceJob = scope.launch {
                            delay(300L)
                            val target = pendingSeekTargetMs
                            pendingSeekTargetMs = -1L
                            seekOriginMs = -1L
                            if (target >= 0L) controller.seekTo(target)
                        }
                        true
                    } else false
                }
                KeyEvent.KEYCODE_DPAD_DOWN -> {
                    if (panel == VodOverlayPanel.NONE) {
                        panel = VodOverlayPanel.BOTTOM_EPISODES
                        true
                    } else false
                }
                KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_MENU -> {
                    if (panel == VodOverlayPanel.NONE) {
                        audioTracks = controller.getAudioTracks()
                        audioBadge = controller.currentAudioBadge()
                        panel = VodOverlayPanel.TOP_SETTINGS
                        true
                    } else false
                }
                else -> false
            }
        }
    }

    Box(modifier = Modifier.fillMaxSize().background(Color.Black)) {
        AndroidView(
            factory = { ctx ->
                PlayerView(ctx).apply {
                    useController = false
                    controllerAutoShow = false
                    isFocusable = false
                    isFocusableInTouchMode = false
                    hideController()
                    this.resizeMode = resizeMode
                    playerViewRef = this
                }
            },
            update = { view ->
                view.useController = false
                view.resizeMode = resizeMode
                view.subtitleView?.apply {
                    val bgColor = android.graphics.Color.argb((subBgAlpha * 255).toInt().coerceIn(0, 230), 22, 19, 15)
                    setStyle(
                        androidx.media3.ui.CaptionStyleCompat(
                            android.graphics.Color.parseColor("#EFE7DA"),
                            bgColor,
                            android.graphics.Color.TRANSPARENT,
                            androidx.media3.ui.CaptionStyleCompat.EDGE_TYPE_OUTLINE,
                            android.graphics.Color.BLACK,
                            null
                        )
                    )
                }
            },
            modifier = Modifier.fillMaxSize()
        )

        if (toastMsg.isNotBlank()) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = TvOverscanPadding.Vertical)
                    .clip(RoundedCornerShape(8.dp))
                    .background(ReelColors.Ink.copy(alpha = 0.88f))
                    .padding(horizontal = 20.dp, vertical = 10.dp)
            ) {
                Text(text = toastMsg, color = ReelColors.Lamp, fontSize = 15.sp, fontWeight = FontWeight.Medium)
            }
        }

        // B9: 3-meter readable Seek Jump Floating Pill during D-pad scrubbing
        AnimatedVisibility(
            visible = pendingSeekTargetMs >= 0L && panel == VodOverlayPanel.NONE,
            enter = fadeIn(tween(90)),
            exit = fadeOut(tween(150)),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 148.dp)
        ) {
            val deltaSec = if (seekOriginMs >= 0L) ((pendingSeekTargetMs - seekOriginMs) / 1000L) else 0L
            val deltaLabel = when {
                deltaSec > 0L -> "+${deltaSec}s"
                deltaSec < 0L -> "${deltaSec}s"
                else -> ""
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier
                    .clip(RoundedCornerShape(12.dp))
                    .background(ReelColors.Ink.copy(alpha = 0.90f))
                    .padding(horizontal = 22.dp, vertical = 10.dp)
            ) {
                Text(
                    text = "${formatClockMs(pendingSeekTargetMs)} / ${formatClockMs(durationMs)}",
                    color = ReelColors.Paper,
                    fontFamily = TvFontFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 24.sp
                )
                if (deltaLabel.isNotBlank()) {
                    Text(
                        text = "($deltaLabel)",
                        color = ReelColors.Lamp,
                        fontFamily = TvFontFamily,
                        fontWeight = FontWeight.Bold,
                        fontSize = 22.sp
                    )
                }
            }
        }

        // Minimal HUD when paused or seeking (hardware-adaptive transition)
        AnimatedVisibility(
            visible = showHud && panel == VodOverlayPanel.NONE,
            enter = if (useLiteTvAnim) fadeIn(tween(120)) else (slideInVertically(tween(200)) { it / 2 } + fadeIn(tween(180))),
            exit = if (useLiteTvAnim) fadeOut(tween(100)) else (slideOutVertically(tween(160)) { it / 2 } + fadeOut(tween(140))),
            modifier = Modifier.align(Alignment.BottomCenter)
        ) {
            val curRoute = routes.getOrNull(routeIndex)
            val curEp = curRoute?.episodes?.getOrNull(episodeIndex)
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(ReelColors.Ink.copy(alpha = 0.82f))
                    .padding(horizontal = TvOverscanPadding.Horizontal, vertical = 20.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "${media?.title.orEmpty()}  ${curEp?.name.orEmpty()}".trim(),
                        color = ReelColors.Paper,
                        fontFamily = FontFamily.Serif,
                        fontWeight = FontWeight.Bold,
                        fontSize = 20.sp
                    )
                    Text(
                        text = listOfNotNull(
                            videoSpecBadge.takeIf(String::isNotBlank),
                            audioBadge.takeIf(String::isNotBlank),
                            "${speed}x",
                            "下键选集换源 · 上键音效倍速"
                        ).joinToString("  |  "),
                        color = ReelColors.Dim,
                        fontSize = 13.sp
                    )
                }
                val fraction = if (durationMs > 0L) (positionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f) else 0f
                BoxWithConstraints(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(14.dp),
                    contentAlignment = Alignment.CenterStart
                ) {
                    val thumbSize = 12.dp
                    val thumbOffset = (maxWidth - thumbSize) * fraction
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(6.dp)
                            .clip(RoundedCornerShape(3.dp))
                            .background(ReelColors.Line)
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth(fraction)
                                .height(6.dp)
                                .clip(RoundedCornerShape(3.dp))
                                .background(ReelColors.Lamp)
                        )
                    }
                    Box(
                        modifier = Modifier
                            .offset(x = thumbOffset)
                            .size(thumbSize)
                            .clip(CircleShape)
                            .background(ReelColors.Lamp)
                    )
                }
                Text(
                    text = "${formatClockMs(positionMs)} / ${formatClockMs(durationMs)}",
                    color = ReelColors.BodyText,
                    fontSize = 13.sp
                )
            }
        }

        // Down-key drawer: Episodes + Routes (hardware-adaptive transition)
        AnimatedVisibility(
            visible = panel == VodOverlayPanel.BOTTOM_EPISODES,
            enter = if (useLiteTvAnim) fadeIn(tween(120)) else (slideInVertically(tween(220)) { it / 2 } + fadeIn(tween(180))),
            exit = if (useLiteTvAnim) fadeOut(tween(100)) else (slideOutVertically(tween(160)) { it / 2 } + fadeOut(tween(140))),
            modifier = Modifier.align(Alignment.BottomCenter)
        ) {
            val curRoute = routes.getOrNull(routeIndex)
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(ReelColors.Ink.copy(alpha = 0.94f))
                    .padding(horizontal = TvOverscanPadding.Horizontal, vertical = 22.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    Text("切换线路", color = ReelColors.Lamp, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                    TvActionButton(
                        text = "有广告 · 换干净源",
                        onClick = { reportHardAdAndSwitchToCleanRoute() }
                    )
                }
                LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    itemsIndexed(routes) { idx, r ->
                        val isAdSite = r.siteKey in adPenalizedSites
                        TvActionButton(
                            text = buildString {
                                append("${r.siteName} ${r.flag}".trim())
                                if (isAdSite) append(" · 广告")
                            },
                            primary = idx == routeIndex,
                            onClick = {
                                failoverState.reset()
                                val curEpName = curRoute?.episodes?.getOrNull(episodeIndex)?.name
                                val targetEp = com.reel.core.model.EpisodeMatcher.resolveResumeIndex(
                                    r.episodes, curEpName, episodeIndex
                                ).coerceAtLeast(0)
                                panel = VodOverlayPanel.NONE
                                startPlayback(idx, targetEp, positionMs)
                            }
                        )
                    }
                }
                Text("选集", color = ReelColors.Lamp, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                val rawEps = curRoute?.episodes.orEmpty()
                val displayEps = if (reverseEpisodes) rawEps.mapIndexed { i, ep -> i to ep }.reversed() else rawEps.mapIndexed { i, ep -> i to ep }
                val episodeRowState = rememberLazyListState()
                LaunchedEffect(panel) {
                    if (panel == VodOverlayPanel.BOTTOM_EPISODES) {
                        val posInDisplay = displayEps.indexOfFirst { it.first == episodeIndex }
                        if (posInDisplay >= 0) {
                            runCatching { episodeRowState.scrollToItem(posInDisplay + 1) }
                        }
                        delay(60L)
                        runCatching { episodeFocusRequester.requestFocus() }
                    }
                }
                // Item 6: Place 正序/倒序 inline as the FIRST item inside the Episode row so focus never jumps up to Routes!
                LazyRow(
                    state = episodeRowState,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    item(key = "ep_order_toggle") {
                        TvActionButton(
                            text = if (reverseEpisodes) "⇅ 倒序" else "⇅ 正序",
                            onClick = { reverseEpisodes = !reverseEpisodes }
                        )
                    }
                    itemsIndexed(displayEps) { _, (origIdx, ep) ->
                        TvActionButton(
                            text = ep.name.ifBlank { "第 ${origIdx + 1} 集" },
                            primary = origIdx == episodeIndex,
                            modifier = if (origIdx == episodeIndex) Modifier.focusRequester(episodeFocusRequester) else Modifier,
                            onClick = {
                                failoverState.reset()
                                panel = VodOverlayPanel.NONE
                                startPlayback(routeIndex, origIdx, 0L)
                            }
                        )
                    }
                }
            }
        }

        // Up/Menu-key bar: Grouped clean 3-row Settings panel with auto-focus (hardware-adaptive transition)
        AnimatedVisibility(
            visible = panel == VodOverlayPanel.TOP_SETTINGS,
            enter = if (useLiteTvAnim) fadeIn(tween(120)) else (slideInVertically(tween(200)) { -it / 2 } + fadeIn(tween(180))),
            exit = if (useLiteTvAnim) fadeOut(tween(100)) else (slideOutVertically(tween(160)) { -it / 2 } + fadeOut(tween(140))),
            modifier = Modifier.align(Alignment.TopCenter)
        ) {
            LaunchedEffect(Unit) {
                delay(60L)
                runCatching { settingsFocusRequester.requestFocus() }
            }
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(ReelColors.Ink.copy(alpha = 0.94f))
                    .padding(horizontal = TvOverscanPadding.Horizontal, vertical = 20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text("画面与倍速", color = ReelColors.Lamp, fontFamily = TvFontFamily, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(end = 24.dp)
                ) {
                    item {
                        TvActionButton(
                            text = when (resizeMode) {
                                AspectRatioFrameLayout.RESIZE_MODE_FILL -> "画面：铺满"
                                AspectRatioFrameLayout.RESIZE_MODE_ZOOM -> "画面：裁剪"
                                else -> "画面：原始"
                            },
                            modifier = Modifier.focusRequester(settingsFocusRequester),
                            onClick = {
                                resizeMode = when (resizeMode) {
                                    AspectRatioFrameLayout.RESIZE_MODE_FIT -> AspectRatioFrameLayout.RESIZE_MODE_FILL
                                    AspectRatioFrameLayout.RESIZE_MODE_FILL -> AspectRatioFrameLayout.RESIZE_MODE_ZOOM
                                    else -> AspectRatioFrameLayout.RESIZE_MODE_FIT
                                }
                            }
                        )
                    }
                    itemsIndexed(listOf(1.0f, 1.25f, 1.5f, 2.0f)) { _, sp ->
                        TvActionButton(
                            text = "${sp}x",
                            primary = speed == sp,
                            onClick = { speed = sp; controller.setSpeed(sp) }
                        )
                    }
                    item {
                        TvActionButton(
                            text = "有广告·换干净源",
                            onClick = { reportHardAdAndSwitchToCleanRoute() }
                        )
                    }
                }
                Text("声音与定时", color = ReelColors.Lamp, fontFamily = TvFontFamily, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(end = 24.dp)
                ) {
                    item {
                        TvActionButton(
                            text = if (passthroughEnabled) "源码直通：开" else "源码直通：关",
                            primary = passthroughEnabled,
                            onClick = {
                                passthroughEnabled = !passthroughEnabled
                                scope.launch { prefs.setAudioPassthroughEnabled(passthroughEnabled) }
                                startPlayback(routeIndex, episodeIndex, positionMs)
                            }
                        )
                    }
                    item {
                        TvActionButton(
                            text = if (voiceEnhanceEnabled) "人声增强：开" else "人声增强：关",
                            primary = voiceEnhanceEnabled,
                            onClick = {
                                voiceEnhanceEnabled = !voiceEnhanceEnabled
                                scope.launch { prefs.setVoiceEnhanceEnabled(voiceEnhanceEnabled) }
                                controller.setVoiceEnhance(voiceEnhanceEnabled)
                            }
                        )
                    }
                    item {
                        TvActionButton(
                            text = if (nightModeEnabled) "防炸耳：开" else "防炸耳：关",
                            primary = nightModeEnabled,
                            onClick = {
                                nightModeEnabled = !nightModeEnabled
                                scope.launch { prefs.setNightModeEnabled(nightModeEnabled) }
                                controller.setNightMode(nightModeEnabled)
                            }
                        )
                    }
                    item {
                        TvActionButton(
                            text = when (sleepTimerMode) {
                                15 -> "定时：15分"
                                30 -> "定时：30分"
                                60 -> "定时：60分"
                                else -> "定时：关"
                            },
                            primary = sleepTimerMode > 0,
                            onClick = {
                                sleepTimerMode = when (sleepTimerMode) {
                                    0 -> 15
                                    15 -> 30
                                    30 -> 60
                                    else -> 0
                                }
                                sleepTimerEndMs = if (sleepTimerMode > 0) System.currentTimeMillis() + sleepTimerMode * 60_000L else 0L
                                controller.setVolume(1f)
                            }
                        )
                    }
                }
                Text(
                    text = if (subTracks.isEmpty()) "片头片尾预设（当前片源为内嵌硬字幕）" else "字幕与片头片尾",
                    color = ReelColors.Lamp, fontFamily = TvFontFamily, fontWeight = FontWeight.Bold, fontSize = 15.sp
                )
                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(end = 24.dp)
                ) {
                    itemsIndexed(listOf(Triple("国产剧", 90, 120), Triple("动漫", 90, 90), Triple("美韩剧", 60, 90))) { _, (lbl, iS, oS) ->
                        TvActionButton(
                            text = "$lbl ${iS}/${oS}s",
                            onClick = {
                                introSkipSec = iS; outroSkipSec = oS
                                val id = media?.id ?: return@TvActionButton
                                scope.launch { historyDao.saveSkipConfig(SkipConfigEntity(id, iS, oS)) }
                                toastMsg = "已套用「$lbl」预设：片头${iS}s / 片尾${oS}s"
                            }
                        )
                    }
                    item {
                        TvActionButton(
                            text = if (subBgAlpha >= 0.85f) "字幕黑底：深" else "字幕黑底：柔",
                            onClick = {
                                subBgAlpha = if (subBgAlpha >= 0.85f) 0.55f else 0.94f
                                scope.launch { prefs.setSubtitleBgAlpha(subBgAlpha) }
                            }
                        )
                    }
                    item {
                        TvActionButton(
                            text = "设片头(${introSkipSec}s)",
                            onClick = {
                                val sec = (positionMs / 1000L).toInt().coerceIn(0, 600)
                                introSkipSec = sec
                                val id = media?.id ?: return@TvActionButton
                                scope.launch { historyDao.saveSkipConfig(SkipConfigEntity(id, introSkipSec, outroSkipSec)) }
                                toastMsg = "已记住本剧跳过片头 ${sec} 秒"
                            }
                        )
                    }
                    item {
                        TvActionButton(
                            text = "设片尾(${outroSkipSec}s)",
                            onClick = {
                                val remain = ((durationMs - positionMs).coerceAtLeast(0L) / 1000L).toInt().coerceIn(0, 600)
                                outroSkipSec = remain
                                val id = media?.id ?: return@TvActionButton
                                scope.launch { historyDao.saveSkipConfig(SkipConfigEntity(id, introSkipSec, outroSkipSec)) }
                                toastMsg = "已记住本剧提前 ${remain} 秒跳片尾"
                            }
                        )
                    }
                    if (introSkipSec > 0 || outroSkipSec > 0) {
                        item {
                            TvActionButton(
                                text = "清除片头尾",
                                onClick = {
                                    introSkipSec = 0
                                    outroSkipSec = 0
                                    val id = media?.id ?: return@TvActionButton
                                    scope.launch { historyDao.deleteSkipConfig(id) }
                                    toastMsg = "已清除本剧片头片尾设置"
                                }
                            )
                        }
                    }
                }
                if (subTracks.isNotEmpty()) {
                    LazyRow(
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        contentPadding = androidx.compose.foundation.layout.PaddingValues(end = 24.dp)
                    ) {
                        item {
                            TvActionButton(
                                text = "关闭字幕",
                                primary = subTracks.none { it.isSelected },
                                onClick = {
                                    controller.disableSubtitles()
                                    subTracks = controller.getSubtitleTracks()
                                    toastMsg = "已关闭软字幕"
                                }
                            )
                        }
                        itemsIndexed(subTracks) { _, st ->
                            TvActionButton(
                                text = st.label,
                                primary = st.isSelected,
                                onClick = {
                                    controller.selectSubtitleTrack(st.groupIndex, st.trackIndex)
                                    subTracks = controller.getSubtitleTracks()
                                }
                            )
                        }
                    }
                }
                if (audioTracks.size > 1) {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        itemsIndexed(audioTracks) { _, tr ->
                            TvActionButton(
                                text = "${tr.label} (${tr.codecBadge})",
                                primary = tr.isSelected,
                                onClick = {
                                    controller.selectAudioTrack(tr.groupIndex, tr.trackIndex)
                                    audioTracks = controller.getAudioTracks()
                                    audioBadge = controller.currentAudioBadge()
                                }
                            )
                        }
                    }
                }
            }
        }

        // Netflix-style Next Episode countdown card in bottom-right corner
        if (nextEpCountdownSec > 0 && panel == VodOverlayPanel.NONE) {
            val nextEp = routes.getOrNull(routeIndex)?.episodes?.getOrNull(episodeIndex + 1)
            if (nextEp != null) {
                Column(
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(TvOverscanPadding.Content)
                        .clip(RoundedCornerShape(12.dp))
                        .background(Color(0xEE1A1612))
                        .padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = "${lastPositiveCountdownSec} 秒后自动连播下一集",
                        color = ReelColors.Lamp,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = nextEp.name.ifBlank { "第 ${episodeIndex + 2} 集" },
                        color = ReelColors.Paper,
                        fontSize = 24.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        TvActionButton(
                            text = "立即播放",
                            primary = nextEpSelectedAction == 0,
                            modifier = Modifier.focusRequester(nextEpPlayFocusRequester),
                            onFocused = { nextEpSelectedAction = 0 },
                            onClick = { playNextEpisodeNow() }
                        )
                        TvActionButton(
                            text = "取消",
                            primary = nextEpSelectedAction == 1,
                            modifier = Modifier.focusRequester(nextEpCancelFocusRequester),
                            onFocused = { nextEpSelectedAction = 1 },
                            onClick = { dismissNextEpCard() }
                        )
                    }
                }
            }
        }

        // OLED burn-in dimmer after 5 minutes truly paused (live-updating clock)
        if (showBurnInDimmer) {
            var dimmerClock by remember { mutableStateOf(SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date())) }
            LaunchedEffect(showBurnInDimmer) {
                while (showBurnInDimmer) {
                    dimmerClock = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date())
                    delay(30_000L)
                }
            }
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.88f)),
                contentAlignment = Alignment.Center
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(text = dimmerClock, color = ReelColors.Dim, fontSize = 56.sp, fontWeight = FontWeight.Light)
                    Spacer(Modifier.height(8.dp))
                    Text(text = "已暂停，按任意键恢复观影", color = ReelColors.Faint, fontSize = 15.sp)
                }
            }
        }
    }
}

private fun formatClockMs(ms: Long): String {
    val totalSec = (ms / 1000L).coerceAtLeast(0L)
    val h = totalSec / 3600
    val m = (totalSec % 3600) / 60
    val s = totalSec % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%02d:%02d".format(m, s)
}
