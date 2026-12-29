package com.reel.phone.player

import android.app.PictureInPictureParams
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.Build
import android.os.Bundle
import android.util.Rational
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.lifecycle.Lifecycle
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AspectRatio
import androidx.compose.material.icons.filled.Bedtime
import androidx.compose.material.icons.filled.Cast
import androidx.compose.material.icons.filled.ClosedCaption
import androidx.compose.material.icons.filled.Forward10
import androidx.compose.material.icons.filled.Headphones
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.PictureInPictureAlt
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Replay10
import androidx.compose.material.icons.filled.ScreenRotation
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.Tune
import android.media.AudioManager
import android.net.Uri
import android.util.TypedValue
import android.widget.Toast
import androidx.media3.common.MimeTypes
import androidx.media3.common.Player
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.CaptionStyleCompat
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.media3.ui.PlayerView
import com.reel.core.data.MediaRepository
import com.reel.core.designsystem.theme.ReelColors
import com.reel.core.designsystem.theme.ReelTheme
import com.reel.core.model.Episode
import com.reel.core.model.PlayRoute
import com.reel.core.model.WatchHistory
import com.reel.core.player.HeaderExtractor
import com.reel.core.player.ReelPlayerController
import com.reel.core.player.RouteCooldownRegistry
import com.reel.core.player.SkipIntroOutroPolicy
import com.reel.core.player.VodPlaybackOptions
import com.reel.phone.ui.motion.LamplitMotion
import com.reel.phone.ui.motion.lamplitPressable
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import javax.inject.Inject

@AndroidEntryPoint
class PlayerActivity : ComponentActivity() {

    @Inject lateinit var repository: MediaRepository
    @Inject lateinit var okHttpClient: OkHttpClient
    @Inject lateinit var feedbackRecorder: com.reel.core.player.PlaybackFeedbackRecorder
    @Inject lateinit var dlnaCaster: com.reel.core.player.dlna.DlnaCaster
    @Inject lateinit var offlineCacheManager: com.reel.core.data.offline.OfflineCacheManager
    @Inject lateinit var lanSyncEngine: com.reel.core.data.sync.LanSyncEngine
    @Inject lateinit var prefs: com.reel.core.database.prefs.ReelPreferences
    @Inject lateinit var historyDao: com.reel.core.database.dao.HistoryDao
    @Inject lateinit var subtitleSearchClient: com.reel.core.metadata.SubtitleSearchClient

    private lateinit var controller: ReelPlayerController
    private var isPortraitMode: Boolean = false
    @Volatile private var bgAudioEnabled: Boolean = false
    @Volatile private var activeTitleForNotif: String = ""
    @Volatile private var activeEpForNotif: String = ""
    private var onImmediateSave: (() -> Unit)? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        hideSystemBars()
        controller = ReelPlayerController(this, okHttpClient)

        val mediaId = intent.getStringExtra(EXTRA_MEDIA_ID).orEmpty()
        val title = intent.getStringExtra(EXTRA_TITLE).orEmpty()
        val playUrl = intent.getStringExtra(EXTRA_PLAY_URL).orEmpty()
        val episodeName = intent.getStringExtra(EXTRA_EPISODE_NAME).orEmpty()
        val episodeIndex = intent.getIntExtra(EXTRA_EPISODE_INDEX, 0)
        val siteKey = intent.getStringExtra(EXTRA_SITE_KEY).orEmpty()
        val siteName = intent.getStringExtra(EXTRA_SITE_NAME).orEmpty()
        val routeFlag = intent.getStringExtra(EXTRA_ROUTE_FLAG).orEmpty()
        val vodId = intent.getStringExtra(EXTRA_VOD_ID).orEmpty()
        val startPos = intent.getLongExtra(EXTRA_START_POS, 0L)
        val extraPosterUrl = intent.getStringExtra(EXTRA_POSTER_URL)
        val extraBackdropUrl = intent.getStringExtra(EXTRA_BACKDROP_URL)

        val cachedMedia = repository.getCachedMedia(mediaId)
        val effectivePosterUrl = cachedMedia?.posterUrl?.takeIf(String::isNotBlank) ?: extraPosterUrl?.takeIf(String::isNotBlank)
        val effectiveBackdropUrl = cachedMedia?.backdropUrl?.takeIf(String::isNotBlank) ?: extraBackdropUrl?.takeIf(String::isNotBlank)
        val isShortDrama = intent.getBooleanExtra(EXTRA_IS_SHORT_DRAMA, false) ||
            (cachedMedia?.isShortDrama == true) ||
            com.reel.core.data.home.CategoryMapper.isLikelyShortDrama(
                rawCategory = cachedMedia?.rawCategory.orEmpty(),
                title = title.ifBlank { cachedMedia?.title.orEmpty() },
                remarks = cachedMedia?.remarks.orEmpty()
            )
        val isTablet = resources.configuration.smallestScreenWidthDp >= 600
        isPortraitMode = if (isTablet) {
            resources.configuration.orientation == android.content.res.Configuration.ORIENTATION_PORTRAIT
        } else {
            isShortDrama
        }
        if (!isTablet) {
            requestedOrientation = if (isPortraitMode) {
                ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
            } else {
                ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            }
        }
        val routes = cachedMedia?.routes.orEmpty()

        setContent {
            ReelTheme {
                PlayerScreen(
                    mediaId = mediaId,
                    title = title.ifBlank { cachedMedia?.title ?: "播放" },
                    initialUrl = playUrl,
                    initialSiteKey = siteKey,
                    initialFlag = routeFlag,
                    initialEpName = episodeName,
                    initialEpIndex = episodeIndex,
                    routes = routes,
                    controller = controller,
                    startPositionMs = startPos,
                    dlnaCaster = dlnaCaster,
                    offlineCacheManager = offlineCacheManager,
                    lanSyncEngine = lanSyncEngine,
                    prefs = prefs,
                    historyDao = historyDao,
                    subtitleSearchClient = subtitleSearchClient,
                    activity = this@PlayerActivity,
                    siteName = siteName,
                    vodId = vodId,
                    posterUrl = effectivePosterUrl,
                    backdropUrl = effectiveBackdropUrl,
                    onBgAudioChanged = { enabled, t, ep ->
                        bgAudioEnabled = enabled
                        activeTitleForNotif = t
                        activeEpForNotif = ep
                        if (!enabled) PlayerExtrasHelper.cancelBackgroundAudioNotification(this@PlayerActivity)
                    },
                    onRegisterImmediateSave = { saver -> onImmediateSave = saver },
                    onCheckActiveSourceState = { sk ->
                        repository.hasAnyEnabledSource() to repository.isSiteKeyEnabled(sk)
                    },
                    onLoadRoutesInBackground = {
                        if (siteKey.isNotBlank() && vodId.isNotBlank()) {
                            val single = repository.resolveSingleSiteRoutes(mediaId, siteKey, siteName, vodId, routeFlag)
                            if (single.isNotEmpty()) return@PlayerScreen single
                        }
                        val cached = repository.getCachedPlayableRoutes(mediaId)
                        if (cached.isNotEmpty()) return@PlayerScreen cached
                        val m = cachedMedia ?: repository.getMediaById(mediaId) ?: return@PlayerScreen emptyList()
                        repository.resolveRoutesForMedia(m)
                    },
                    onBackfillSnapshot = { r, epIdx, ep ->
                        repository.backfillHistorySnapshot(mediaId, r, epIdx, ep)
                    },
                    onPrewarmEpisode = { r, ep ->
                        repository.prewarmEpisode(r, ep)
                    },
                    onInvalidateResolvedUrl = { sk, flg, raw ->
                        repository.invalidateResolvedUrl(sk, flg, raw)
                    },
                    onRefreshCurrentSiteRoute = { sk, sName, vId, flg ->
                        repository.resolveSingleSiteRoutes(mediaId, sk, sName, vId, flg)
                    },
                    onForceUpdateSnapshot = { r, epIdx, ep ->
                        repository.backfillHistorySnapshot(mediaId, r, epIdx, ep, forceUpdate = true)
                    },
                    onResolvePlayUrl = { sk, flg, raw -> repository.resolvePlayUrl(sk, flg, raw) },
                    onSearchMoreRoutes = { existing ->
                        val m = cachedMedia ?: repository.getMediaById(mediaId) ?: com.reel.core.model.MediaItem(
                            id = mediaId,
                            title = title.ifBlank { "未知影片" }
                        )
                        repository.searchMoreRoutesForMedia(m, existing)
                    },
                    onToggleOrientation = {
                        isPortraitMode = !isPortraitMode
                        requestedOrientation = if (isPortraitMode) {
                            ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
                        } else {
                            ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                        }
                    },
                    onPlaybackSucceeded = { sk, ms ->
                        if (mediaId.isNotBlank()) feedbackRecorder.onPlaybackSucceeded(mediaId, sk, ms)
                    },
                    onPlaybackFailed = { sk, reason ->
                        if (mediaId.isNotBlank()) feedbackRecorder.onPlaybackFailed(mediaId, sk, reason)
                    },
                    onObserveAdPenalizedSites = { repository.observeAdPenalizedSiteKeys() },
                    onAutoHlsAdHit = { sk -> repository.recordAutoHlsAdHit(sk) },
                    onMarkSiteHardAd = { sk -> repository.markSiteHasHardAd(sk) },
                    onBack = { finish() },
                    onEnterPip = { enterPip() },
                    onSaveProgress = { pos, dur, epIdx, epNm, rFlag, rawUrl, sKey, sName, sVodId ->
                        if (mediaId.isNotBlank()) {
                            val resolvedTitle = title.ifBlank { cachedMedia?.title.orEmpty() }
                            val finalSiteKey = sKey.ifBlank { siteKey }
                            val finalSiteName = sName.ifBlank { siteName }
                            val finalVodId = sVodId.ifBlank { vodId }
                            repository.saveWatchProgress(
                                WatchHistory(
                                    mediaId = mediaId,
                                    title = resolvedTitle,
                                    posterUrl = effectivePosterUrl,
                                    backdropUrl = effectiveBackdropUrl,
                                    siteKey = finalSiteKey,
                                    siteName = finalSiteName,
                                    vodId = finalVodId,
                                    episodeIndex = epIdx,
                                    episodeName = epNm,
                                    positionMs = pos,
                                    durationMs = dur,
                                    routeFlag = rFlag,
                                    rawPlayUrl = rawUrl
                                )
                            )
                            com.reel.phone.widget.ContinueWatchingWidgetProvider.updateSnapshot(
                                context = this@PlayerActivity,
                                mediaId = mediaId,
                                title = resolvedTitle,
                                episodeName = epNm,
                                episodeIndex = epIdx,
                                siteKey = finalSiteKey,
                                siteName = finalSiteName,
                                routeFlag = rFlag,
                                vodId = finalVodId,
                                rawPlayUrl = rawUrl,
                                positionMs = pos,
                                durationMs = dur,
                                posterUrl = effectivePosterUrl,
                                backdropUrl = effectiveBackdropUrl
                            )
                        }
                    }
                )
            }
        }
    }

    private fun hideSystemBars() {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowInsetsControllerCompat(window, window.decorView).apply {
            hide(WindowInsetsCompat.Type.systemBars())
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
    }

    private fun enterPip() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val params = PictureInPictureParams.Builder()
                .setAspectRatio(Rational(16, 9))
                .build()
            enterPictureInPictureMode(params)
        }
    }

    override fun onPictureInPictureModeChanged(isInPictureInPictureMode: Boolean, newConfig: Configuration) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        if (!isInPictureInPictureMode && lifecycle.currentState == Lifecycle.State.CREATED) {
            // User dismissed the PiP floating window -> stop playback and exit PlayerActivity
            controller.exoPlayer?.pause()
            finish()
        }
    }

    override fun onPause() {
        super.onPause()
        onImmediateSave?.invoke()
    }

    override fun onStop() {
        super.onStop()
        onImmediateSave?.invoke()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N && isInPictureInPictureMode) {
            return
        }
        if (bgAudioEnabled) {
            PlayerExtrasHelper.showBackgroundAudioNotification(this, activeTitleForNotif, activeEpForNotif)
            return
        }
        if (!isChangingConfigurations) {
            controller.exoPlayer?.pause()
            lanSyncEngine.requestSilentSync()
        }
    }

    override fun onResume() {
        super.onResume()
        PlayerExtrasHelper.cancelBackgroundAudioNotification(this)
    }

    override fun onDestroy() {
        super.onDestroy()
        PlayerExtrasHelper.cancelBackgroundAudioNotification(this)
        controller.release()
    }

    companion object {
        private const val EXTRA_MEDIA_ID = "media_id"
        private const val EXTRA_TITLE = "title"
        private const val EXTRA_PLAY_URL = "play_url"
        private const val EXTRA_EPISODE_NAME = "ep_name"
        private const val EXTRA_EPISODE_INDEX = "ep_index"
        private const val EXTRA_SITE_KEY = "site_key"
        private const val EXTRA_SITE_NAME = "site_name"
        private const val EXTRA_ROUTE_FLAG = "route_flag"
        private const val EXTRA_VOD_ID = "vod_id"
        private const val EXTRA_START_POS = "start_pos"
        private const val EXTRA_IS_SHORT_DRAMA = "is_short_drama"
        private const val EXTRA_POSTER_URL = "poster_url"
        private const val EXTRA_BACKDROP_URL = "backdrop_url"

        fun launch(
            context: Context,
            mediaId: String,
            title: String,
            playUrl: String,
            episodeName: String = "",
            episodeIndex: Int = 0,
            siteKey: String = "",
            siteName: String = "",
            routeFlag: String = "",
            vodId: String = "",
            startPositionMs: Long = 0L,
            isShortDrama: Boolean = false,
            posterUrl: String? = null,
            backdropUrl: String? = null
        ) {
            val intent = Intent(context, PlayerActivity::class.java).apply {
                putExtra(EXTRA_MEDIA_ID, mediaId)
                putExtra(EXTRA_TITLE, title)
                putExtra(EXTRA_PLAY_URL, playUrl)
                putExtra(EXTRA_EPISODE_NAME, episodeName)
                putExtra(EXTRA_EPISODE_INDEX, episodeIndex)
                putExtra(EXTRA_SITE_KEY, siteKey)
                putExtra(EXTRA_SITE_NAME, siteName)
                putExtra(EXTRA_ROUTE_FLAG, routeFlag)
                putExtra(EXTRA_VOD_ID, vodId)
                putExtra(EXTRA_START_POS, startPositionMs)
                putExtra(EXTRA_IS_SHORT_DRAMA, isShortDrama)
                if (!posterUrl.isNullOrBlank()) putExtra(EXTRA_POSTER_URL, posterUrl)
                if (!backdropUrl.isNullOrBlank()) putExtra(EXTRA_BACKDROP_URL, backdropUrl)
            }
            context.startActivity(intent)
        }
    }
}

@Composable
private fun PlayerScreen(
    mediaId: String,
    title: String,
    initialUrl: String,
    initialSiteKey: String,
    initialFlag: String,
    initialEpName: String,
    initialEpIndex: Int,
    routes: List<PlayRoute>,
    controller: ReelPlayerController,
    startPositionMs: Long,
    dlnaCaster: com.reel.core.player.dlna.DlnaCaster,
    offlineCacheManager: com.reel.core.data.offline.OfflineCacheManager,
    lanSyncEngine: com.reel.core.data.sync.LanSyncEngine,
    prefs: com.reel.core.database.prefs.ReelPreferences,
    historyDao: com.reel.core.database.dao.HistoryDao,
    subtitleSearchClient: com.reel.core.metadata.SubtitleSearchClient,
    activity: ComponentActivity,
    siteName: String,
    vodId: String,
    posterUrl: String?,
    backdropUrl: String?,
    onBgAudioChanged: (Boolean, String, String) -> Unit,
    onRegisterImmediateSave: (() -> Unit) -> Unit,
    onCheckActiveSourceState: suspend (siteKey: String) -> Pair<Boolean, Boolean>,
    onLoadRoutesInBackground: suspend () -> List<PlayRoute>,
    onBackfillSnapshot: suspend (PlayRoute, Int, Episode) -> Unit,
    onPrewarmEpisode: (PlayRoute, Episode) -> Unit,
    onInvalidateResolvedUrl: (String, String, String) -> Unit,
    onRefreshCurrentSiteRoute: suspend (String, String, String, String) -> List<PlayRoute>,
    onForceUpdateSnapshot: suspend (PlayRoute, Int, Episode) -> Unit,
    onResolvePlayUrl: suspend (String, String, String) -> com.reel.core.source.adapter.ResolvedPlayUrl,
    onSearchMoreRoutes: suspend (List<PlayRoute>) -> List<PlayRoute>,
    onToggleOrientation: () -> Unit,
    onPlaybackSucceeded: suspend (siteKey: String, firstFrameMs: Long) -> Unit,
    onPlaybackFailed: suspend (siteKey: String, reason: String) -> Unit,
    onObserveAdPenalizedSites: () -> kotlinx.coroutines.flow.Flow<Set<String>>,
    onAutoHlsAdHit: suspend (siteKey: String) -> Unit,
    onMarkSiteHardAd: suspend (siteKey: String) -> Unit,
    onBack: () -> Unit,
    onEnterPip: () -> Unit,
    onSaveProgress: suspend (Long, Long, Int, String, String, String, String, String, String) -> Unit
) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val refreshedSitesThisSession = remember { mutableStateListOf<String>() }
    val adPenalizedSites by remember(onObserveAdPenalizedSites) { onObserveAdPenalizedSites() }
        .collectAsState(initial = emptySet())
    val preferMandarinAudio = remember(title) {
        title.contains("普通话") || title.contains("国语") || title.contains("中配") || title.contains("中文配音")
    }
    var currentRoutes by remember(routes) { mutableStateOf(routes) }
    var crossSourceSearched by remember { mutableStateOf(false) }
    var activeUrl by remember { mutableStateOf(initialUrl) }
    var activeSiteKey by remember { mutableStateOf(initialSiteKey) }
    var activeFlag by remember { mutableStateOf(initialFlag) }
    var activeEpName by remember { mutableStateOf(initialEpName) }
    var activeEpIndex by remember { mutableIntStateOf(initialEpIndex) }
    val initialIdx = remember(routes, initialSiteKey, initialFlag) {
        routes.indexOfFirst { it.siteKey == initialSiteKey && (initialFlag.isBlank() || it.flag == initialFlag) }.coerceAtLeast(0)
    }
    var activeRouteIdx by remember { mutableIntStateOf(initialIdx) }
    val failedIndices = remember { mutableStateListOf<Int>() }
    var controlsVisible by remember { mutableStateOf(true) }
    var isPlaying by remember { mutableStateOf(true) }
    var speedIdx by remember { mutableIntStateOf(1) }
    var drawerMode by remember { mutableStateOf<String?>(null) } // "route" | "eps" | "cast" | "sub" | "tools" | null
    var positionMs by remember { mutableLongStateOf(startPositionMs) }
    var durationMs by remember { mutableLongStateOf(0L) }
    var isLiveStream by remember { mutableStateOf(false) }
    var videoSpecBadge by remember { mutableStateOf("") }
    var errorMsg by remember { mutableStateOf<String?>(null) }
    var isLoadingStage by remember { mutableStateOf<String?>("正在连接播放源…") }
    var resolvedStreamUrl by remember { mutableStateOf(initialUrl) }
    var dlnaDevices by remember { mutableStateOf<List<com.reel.core.player.dlna.DlnaDevice>>(emptyList()) }
    var dlnaSearching by remember { mutableStateOf(false) }
    var dlnaStatus by remember { mutableStateOf<String?>(null) }

    // Phase 2.1 + 3.2 states
    var isLocked by remember { mutableStateOf(false) }
    var resizeModeIdx by remember { mutableIntStateOf(0) }
    val resizeModes = remember {
        listOf(
            AspectRatioFrameLayout.RESIZE_MODE_FIT to "适应",
            AspectRatioFrameLayout.RESIZE_MODE_ZOOM to "铺满",
            AspectRatioFrameLayout.RESIZE_MODE_FILL to "拉伸",
            AspectRatioFrameLayout.RESIZE_MODE_FIXED_WIDTH to "宽屏"
        )
    }
    var clockText by remember { mutableStateOf(PlayerExtrasHelper.currentClockText()) }
    var batteryPct by remember { mutableIntStateOf(PlayerExtrasHelper.currentBatteryPercent(context)) }
    var playerViewRef by remember { mutableStateOf<PlayerView?>(null) }
    var nextEpCountdownSec by remember { mutableIntStateOf(-1) }
    var lastPositiveCountdownSec by remember { mutableIntStateOf(15) }
    var nextEpDismissedForIdx by remember { mutableIntStateOf(-1) }
    var lastAdvancedFromUrl by remember { mutableStateOf("") }
    var isScrubbingSlider by remember { mutableStateOf(false) }
    var sliderPreviewMs by remember { mutableLongStateOf(0L) }
    var drawerEpChunk by remember(activeRouteIdx) { mutableIntStateOf((activeEpIndex / 20).coerceAtLeast(0)) }
    LaunchedEffect(drawerMode) {
        if (drawerMode == "eps") {
            drawerEpChunk = (activeEpIndex / 20).coerceAtLeast(0)
        }
    }
    var introSkippedUndoVisible by remember { mutableStateOf(false) }
    var introSkipDisabledForThisEp by remember { mutableStateOf(false) }
    var smartIntroCandidateSec by remember { mutableIntStateOf(0) }
    var smartOutroCandidateSec by remember { mutableIntStateOf(0) }
    var smartSkipDismissed by remember { mutableStateOf(false) }
    var doubleTapPulseIcon by remember { mutableStateOf<Boolean?>(null) } // true=playing, false=paused
    var doubleTapPulseJob by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    var seekStepHint by remember { mutableStateOf<String?>(null) }
    var seekStepHintJob by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }

    // N1: Synced Skip Intro / Outro
    var introSkipSec by remember { mutableIntStateOf(0) }
    var outroSkipSec by remember { mutableIntStateOf(0) }

    // N2: Sleep Timer with 30s smooth volume fade-out
    // sleepMode: 0=off, -1=end of episode, >0=remaining minutes
    var sleepTimerMode by remember { mutableIntStateOf(0) }
    var sleepTimerEndMs by remember { mutableLongStateOf(0L) }

    // N3: Night mode & Phone voice enhance
    var nightModeEnabled by remember { mutableStateOf(false) }
    var voiceEnhanceEnabled by remember { mutableStateOf(false) }

    // N4: Background audio ("熄屏听剧")
    var bgAudioEnabled by remember { mutableStateOf(false) }

    // N5: Clean Screenshot & Film Postcard dialog
    var capturedBitmap by remember { mutableStateOf<android.graphics.Bitmap?>(null) }

    // L1/L2/L3: Subtitles
    var subTracks by remember { mutableStateOf<List<com.reel.core.player.SubtitleTrackInfo>>(emptyList()) }
    var onlineSubs by remember { mutableStateOf<List<com.reel.core.metadata.OnlineSubtitleItem>>(emptyList()) }
    var subSearching by remember { mutableStateOf(false) }
    var subStatus by remember { mutableStateOf<String?>(null) }
    var activeExtSubText by remember { mutableStateOf<String?>(null) }
    var activeExtSubName by remember { mutableStateOf<String?>(null) }
    var activeExtSubExt by remember { mutableStateOf("srt") }
    var subOffsetMs by remember { mutableLongStateOf(0L) }
    var subFontSizeSp by remember { mutableFloatStateOf(18f) }
    var subBottomDp by remember { mutableFloatStateOf(28f) }
    var subBgAlpha by remember { mutableFloatStateOf(0.55f) }

    // Brightness / Volume vertical drag HUD
    var gestureHudText by remember { mutableStateOf<String?>(null) }
    var gestureHudJob by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    var playLaunchJob by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    val audioManager = remember(context) { context.getSystemService(Context.AUDIO_SERVICE) as AudioManager }
    var initialDragBrightness by remember { mutableFloatStateOf(0.5f) }
    var initialDragVolume by remember { mutableIntStateOf(0) }
    var isVerticalDragging by remember { mutableStateOf(false) }
    var verticalDragIsBrightness by remember { mutableStateOf(false) }
    var verticalDragAccum by remember { mutableFloatStateOf(0f) }

    // Hydrate saved settings & skip config & background routes immediately for 0ms snapshot playback
    LaunchedEffect(mediaId) {
        nightModeEnabled = prefs.nightModeEnabled.first()
        voiceEnhanceEnabled = prefs.phoneVoiceEnhanceEnabled.first()
        subFontSizeSp = prefs.subtitleFontSizeSp.first()
        subBottomDp = prefs.subtitleBottomPaddingDp.first()
        subBgAlpha = prefs.subtitleBgAlpha.first()
        val skip = runCatching { historyDao.getSkipConfig(mediaId) }.getOrNull()
        introSkipSec = skip?.introSeconds ?: 0
        outroSkipSec = skip?.outroSeconds ?: 0
        if (currentRoutes.isEmpty()) {
            val loaded = runCatching { onLoadRoutesInBackground() }.getOrDefault(emptyList())
            if (loaded.isNotEmpty()) {
                val matchIdx = loaded.indexOfFirst { it.siteKey == activeSiteKey && (activeFlag.isBlank() || it.flag == activeFlag) }
                if (matchIdx >= 0) {
                    currentRoutes = loaded
                    activeRouteIdx = matchIdx
                    if (activeUrl.isBlank()) {
                        val eps = loaded[matchIdx].episodes
                        val resolvedEpIdx = eps.indexOfFirst { activeEpName.isNotBlank() && it.name == activeEpName }
                            .takeIf { it >= 0 }
                            ?: activeEpIndex.coerceIn(0, (eps.size - 1).coerceAtLeast(0))
                        val ep = eps.getOrNull(resolvedEpIdx)
                        if (ep != null) {
                            activeSiteKey = loaded[matchIdx].siteKey
                            activeFlag = loaded[matchIdx].flag
                            activeEpIndex = resolvedEpIdx
                            activeEpName = ep.name
                            activeUrl = ep.playUrl
                            scope.launch(Dispatchers.IO) {
                                runCatching { onBackfillSnapshot(loaded[matchIdx], resolvedEpIdx, ep) }
                            }
                        }
                    } else {
                        val eps = loaded[matchIdx].episodes
                        val resolvedEpIdx = eps.indexOfFirst { activeEpName.isNotBlank() && it.name == activeEpName }
                            .takeIf { it >= 0 }
                        if (resolvedEpIdx != null) {
                            activeEpIndex = resolvedEpIdx
                        }
                    }
                } else if (activeUrl.isNotBlank() && activeSiteKey.isNotBlank()) {
                    val (_, siteStillEnabled) = onCheckActiveSourceState(activeSiteKey)
                    if (siteStillEnabled) {
                        // NEVER silently hijack activeRouteIdx = 0 with an unrelated/English route!
                        val synthetic = PlayRoute(
                            siteKey = activeSiteKey,
                            siteName = siteName.ifBlank { "上次源" },
                            vodId = vodId,
                            flag = activeFlag,
                            episodes = listOf(Episode(index = activeEpIndex + 1, name = activeEpName.ifBlank { "当前集" }, playUrl = activeUrl))
                        )
                        currentRoutes = listOf(synthetic) + loaded.filter {
                            "${it.siteKey}|${it.flag}|${it.vodId}" != "${synthetic.siteKey}|${synthetic.flag}|${synthetic.vodId}"
                        }
                        activeRouteIdx = 0
                    } else {
                        currentRoutes = loaded
                        activeRouteIdx = 0
                        val eps = loaded[0].episodes
                        val resolvedEpIdx = eps.indexOfFirst { activeEpName.isNotBlank() && it.name == activeEpName }
                            .takeIf { it >= 0 }
                            ?: activeEpIndex.coerceIn(0, (eps.size - 1).coerceAtLeast(0))
                        val ep = eps.getOrNull(resolvedEpIdx)
                        if (ep != null) {
                            activeSiteKey = loaded[0].siteKey
                            activeFlag = loaded[0].flag
                            activeEpIndex = resolvedEpIdx
                            activeEpName = ep.name
                            activeUrl = ep.playUrl
                            scope.launch(Dispatchers.IO) {
                                runCatching { onBackfillSnapshot(loaded[0], resolvedEpIdx, ep) }
                            }
                        }
                    }
                } else {
                    currentRoutes = loaded
                    activeRouteIdx = 0
                    val eps = loaded[0].episodes
                    val resolvedEpIdx = eps.indexOfFirst { activeEpName.isNotBlank() && it.name == activeEpName }
                        .takeIf { it >= 0 }
                        ?: activeEpIndex.coerceIn(0, (eps.size - 1).coerceAtLeast(0))
                    val ep = eps.getOrNull(resolvedEpIdx)
                    if (ep != null) {
                        activeSiteKey = loaded[0].siteKey
                        activeFlag = loaded[0].flag
                        activeEpIndex = resolvedEpIdx
                        activeEpName = ep.name
                        activeUrl = ep.playUrl
                        scope.launch(Dispatchers.IO) {
                            runCatching { onBackfillSnapshot(loaded[0], resolvedEpIdx, ep) }
                        }
                    }
                }
            }
        }
    }

    fun saveProgressNow() {
        val pos = controller.currentPositionMs()
        val dur = controller.durationMs()
        if (pos > 0L && dur > 0L) {
            val curRoute = currentRoutes.getOrNull(activeRouteIdx)
            val sKey = curRoute?.siteKey ?: activeSiteKey
            val sName = curRoute?.siteName ?: siteName
            val sVodId = curRoute?.vodId ?: vodId
            val epIdx = activeEpIndex
            val epNm = activeEpName
            val rFlg = curRoute?.flag ?: activeFlag
            val rUrl = activeUrl
            CoroutineScope(SupervisorJob() + Dispatchers.IO + NonCancellable).launch {
                runCatching { onSaveProgress(pos, dur, epIdx, epNm, rFlg, rUrl, sKey, sName, sVodId) }
            }
        }
    }

    LaunchedEffect(Unit) {
        onRegisterImmediateSave { saveProgressNow() }
    }

    // Mobile-data guard: prompt before cellular playback with traffic estimate, and auto-pause on Wi-Fi -> Cellular switch
    var cellularAllowed by remember { mutableStateOf(false) }
    var cellularPromptMode by remember { mutableStateOf<String?>(null) } // "initial" | "switched" | null
    var activeNetworkLabel by remember { mutableStateOf(describeCurrentNetwork(context)) }
    var wasOnWifi by remember { mutableStateOf(isWifiConnected(context)) }
    var failoverTimeoutJob by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }

    DisposableEffect(context) {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                scope.launch {
                    if (errorMsg != null && activeUrl.isNotBlank() && cellularPromptMode == null) {
                        errorMsg = null
                        isLoadingStage = "网络已恢复，正在自动续播…"
                        val retryUrl = activeUrl
                        activeUrl = ""
                        delay(60L)
                        activeUrl = retryUrl
                    }
                }
            }
            override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
                val onWifi = caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
                val onCellular = caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)
                val label = when {
                    onWifi -> "Wi-Fi"
                    onCellular -> "移动数据（流量）"
                    caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "有线网络"
                    else -> "其他网络"
                }
                scope.launch {
                    activeNetworkLabel = label
                    if (wasOnWifi && !onWifi && onCellular && !resolvedStreamUrl.startsWith("file://")) {
                        controller.exoPlayer?.pause()
                        isPlaying = false
                        cellularAllowed = false
                        cellularPromptMode = "switched"
                    }
                    if (onWifi) {
                        wasOnWifi = true
                        if (cellularPromptMode == "switched") {
                            cellularPromptMode = null
                        }
                    } else if (onCellular) {
                        wasOnWifi = false
                    }
                }
            }
        }
        runCatching { cm?.registerDefaultNetworkCallback(callback) }
        onDispose {
            failoverTimeoutJob?.cancel()
            runCatching { cm?.unregisterNetworkCallback(callback) }
        }
    }

    fun switchToCleanRouteFromAd() {
        val curRoute = currentRoutes.getOrNull(activeRouteIdx)
        val curSiteKey = curRoute?.siteKey ?: activeSiteKey
        val curSiteName = curRoute?.siteName?.ifBlank { "当前源" } ?: "当前源"
        val bannedKeys = adPenalizedSites + curSiteKey
        if (activeRouteIdx !in failedIndices) failedIndices.add(activeRouteIdx)
        drawerMode = null
        scope.launch {
            if (curSiteKey.isNotBlank()) {
                kotlinx.coroutines.withContext(Dispatchers.IO) { runCatching { onMarkSiteHardAd(curSiteKey) } }
            }
            val directCandidateIdx = currentRoutes.indexOfFirst { r ->
                r.siteKey !in bannedKeys &&
                    r.routeType == com.reel.core.model.RouteType.DIRECT &&
                    r.episodes.isNotEmpty()
            }
            if (directCandidateIdx >= 0) {
                val target = currentRoutes[directCandidateIdx]
                val targetEpIdx = com.reel.core.model.EpisodeMatcher.resolveResumeIndex(
                    target.episodes, activeEpName, activeEpIndex
                ).coerceAtLeast(0)
                val targetEp = target.episodes[targetEpIdx]
                saveProgressNow()
                activeRouteIdx = directCandidateIdx
                activeSiteKey = target.siteKey
                activeFlag = target.flag
                activeEpIndex = targetEpIdx
                activeEpName = targetEp.name
                activeUrl = targetEp.playUrl
                Toast.makeText(context, "已降权「$curSiteName」，已切至干净源「${target.siteName}」", Toast.LENGTH_SHORT).show()
                return@launch
            }
            Toast.makeText(context, "已降权「$curSiteName」，正在搜索其他干净线路…", Toast.LENGTH_SHORT).show()
            val expanded = runCatching { onSearchMoreRoutes(currentRoutes) }.getOrDefault(currentRoutes)
            val existingKeys = currentRoutes.map { "${it.siteKey}|${it.flag}|${it.vodId}" }.toSet()
            val newClean = expanded.firstOrNull { r ->
                "${r.siteKey}|${r.flag}|${r.vodId}" !in existingKeys &&
                    r.siteKey !in bannedKeys &&
                    r.routeType == com.reel.core.model.RouteType.DIRECT &&
                    r.episodes.isNotEmpty()
            }
            if (newClean != null) {
                val newIdx = currentRoutes.size
                currentRoutes = currentRoutes + newClean
                val targetEpIdx = com.reel.core.model.EpisodeMatcher.resolveResumeIndex(
                    newClean.episodes, activeEpName, activeEpIndex
                ).coerceAtLeast(0)
                val targetEp = newClean.episodes[targetEpIdx]
                saveProgressNow()
                activeRouteIdx = newIdx
                activeSiteKey = newClean.siteKey
                activeFlag = newClean.flag
                activeEpIndex = targetEpIdx
                activeEpName = targetEp.name
                activeUrl = targetEp.playUrl
                Toast.makeText(context, "已自动切至干净源「${newClean.siteName}」", Toast.LENGTH_SHORT).show()
            } else {
                Toast.makeText(context, "已降低「$curSiteName」优先级，暂未找到其他干净线路", Toast.LENGTH_SHORT).show()
            }
        }
    }

    val speeds = listOf(0.75f, 1.0f, 1.25f, 1.5f, 2.0f)
    val skipPolicy = remember { SkipIntroOutroPolicy(introSeconds = 0) }
    var playerInstance by remember { mutableStateOf(controller.exoPlayer) }

    fun advanceToNextEpisodeIdempotent(sourceTag: String) {
        val curUrl = activeUrl
        val advKey = "$activeRouteIdx|$activeEpIndex|$curUrl"
        if (curUrl.isBlank() || lastAdvancedFromUrl == advKey) return
        val eps = currentRoutes.getOrNull(activeRouteIdx)?.episodes.orEmpty()
        val nextIdx = activeEpIndex + 1
        val nextEp = eps.getOrNull(nextIdx) ?: return
        lastAdvancedFromUrl = advKey
        saveProgressNow()
        nextEpCountdownSec = -1
        introSkipDisabledForThisEp = false
        introSkippedUndoVisible = false
        errorMsg = null
        isPlaying = true
        activeEpIndex = nextIdx
        activeEpName = nextEp.name
        positionMs = 0L
        activeUrl = nextEp.playUrl
    }

    // Single lifecycle-scoped Player.Listener:
    // - Item 8: Keeps isPlaying synced with playWhenReady (never flashes pause icon during brief buffering!)
    // - Item 4: Prevents duplicate STATE_ENDED listeners from jumping ep 1 -> ep 3!
    DisposableEffect(playerInstance) {
        val listener = object : Player.Listener {
            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                isPlaying = playWhenReady
            }

            override fun onIsPlayingChanged(playing: Boolean) {
                if (playing) {
                    isPlaying = true
                } else if (!playerInstance.playWhenReady) {
                    isPlaying = false
                }
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == Player.STATE_ENDED) {
                    if (sleepTimerMode == -1) {
                        sleepTimerMode = 0
                        isPlaying = false
                        controller.setVolume(1f)
                        activity.runOnUiThread {
                            Toast.makeText(context, "睡眠定时：已播完本集并暂停", Toast.LENGTH_SHORT).show()
                        }
                        return
                    }
                    advanceToNextEpisodeIdempotent("ended")
                }
            }
        }
        playerInstance.addListener(listener)
        isPlaying = playerInstance.isPlaying
        onDispose {
            runCatching { playerInstance.removeListener(listener) }
        }
    }

    fun handleFailureAndAutoSwitch(reason: String, fallbackMsg: String, isRebuffer: Boolean = false) {
        failoverTimeoutJob?.cancel()
        val currentSite = activeSiteKey
        val currentFlag = activeFlag
        val currentUrl = activeUrl
        val currentEpIdx = activeEpIndex
        val currentEpName = activeEpName
        val curRoute = currentRoutes.getOrNull(activeRouteIdx)
        val currentVodId = curRoute?.vodId?.takeIf(String::isNotBlank) ?: vodId
        val currentSiteName = curRoute?.siteName?.takeIf(String::isNotBlank) ?: siteName

        // Always evict potentially expired/tokenized URLs (e.g. HTTP 444) from cache
        onInvalidateResolvedUrl(currentSite, currentFlag, currentUrl)

        // First line of defense: re-fetch fresh episode URL + headers from the same siteId/vodId once per session
        val refreshKey = "$currentSite|$currentEpIdx"
        if (!isRebuffer && currentSite.isNotBlank() && currentVodId.isNotBlank() && refreshKey !in refreshedSitesThisSession) {
            refreshedSitesThisSession.add(refreshKey)
            isLoadingStage = "播放地址已过期，正在刷新直链…"
            errorMsg = null
            scope.launch {
                val freshRoutes = runCatching {
                    onRefreshCurrentSiteRoute(currentSite, currentSiteName, currentVodId, currentFlag)
                }.getOrDefault(emptyList())
                val matchedRoute = freshRoutes.firstOrNull {
                    it.siteKey == currentSite && (currentFlag.isBlank() || it.flag == currentFlag)
                } ?: freshRoutes.firstOrNull()
                if (matchedRoute != null && matchedRoute.episodes.isNotEmpty()) {
                    val freshEpIdx = matchedRoute.episodes.indexOfFirst {
                        currentEpName.isNotBlank() && it.name == currentEpName
                    }.takeIf { it >= 0 }
                        ?: currentEpIdx.coerceIn(0, matchedRoute.episodes.lastIndex)
                    val freshEp = matchedRoute.episodes[freshEpIdx]
                    val mergedRoutes = buildList {
                        addAll(freshRoutes)
                        val freshKeys = freshRoutes.map { "${it.siteKey}|${it.flag}|${it.vodId}" }.toSet()
                        addAll(currentRoutes.filter { "${it.siteKey}|${it.flag}|${it.vodId}" !in freshKeys })
                    }
                    val newRouteIdx = mergedRoutes.indexOfFirst {
                        it.siteKey == matchedRoute.siteKey && it.flag == matchedRoute.flag && it.vodId == matchedRoute.vodId
                    }.coerceAtLeast(0)
                    currentRoutes = mergedRoutes
                    activeRouteIdx = newRouteIdx
                    activeSiteKey = matchedRoute.siteKey
                    activeFlag = matchedRoute.flag
                    activeEpIndex = freshEpIdx
                    activeEpName = freshEp.name
                    // Force LaunchedEffect re-run even if raw URL string is identical (headers may now be fresh)
                    activeUrl = ""
                    delay(40L)
                    activeUrl = freshEp.playUrl
                    scope.launch(Dispatchers.IO) {
                        runCatching { onForceUpdateSnapshot(matchedRoute, freshEpIdx, freshEp) }
                    }
                    return@launch
                }
                // Single-site refresh yielded nothing -> fall back to normal route failover / multi-source search
                handleFailureAndAutoSwitch(reason, fallbackMsg, isRebuffer = false)
            }
            return
        }

        if (activeRouteIdx !in failedIndices) failedIndices.add(activeRouteIdx)
        if (isRebuffer || refreshKey in refreshedSitesThisSession) {
            RouteCooldownRegistry.markCongested(currentSite)
        }
        scope.launch { onPlaybackFailed(currentSite, reason) }

        val candidateIndices = currentRoutes.indices.filter { idx ->
            idx !in failedIndices && currentRoutes[idx].routeType != com.reel.core.model.RouteType.CLOUD_DRIVE
        }
        val nextIdx = candidateIndices.firstOrNull {
            val sk = currentRoutes[it].siteKey
            sk !in adPenalizedSites && !RouteCooldownRegistry.isCooledDown(sk)
        }
            ?: candidateIndices.firstOrNull { currentRoutes[it].siteKey !in adPenalizedSites }
            ?: candidateIndices.firstOrNull { !RouteCooldownRegistry.isCooledDown(currentRoutes[it].siteKey) }
            ?: candidateIndices.firstOrNull()
        if (nextIdx != null) {
            val nextRoute = currentRoutes[nextIdx]
            val targetIdx = activeEpIndex.coerceIn(0, (nextRoute.episodes.size - 1).coerceAtLeast(0))
            val nextEp = nextRoute.episodes.getOrNull(targetIdx) ?: nextRoute.episodes.firstOrNull()
            if (nextEp != null) {
                errorMsg = if (isRebuffer) {
                    "当前线路卡顿严重，已自动切换至 ${nextRoute.siteName}…"
                } else {
                    "当前线路不可用，已自动切换至 ${nextRoute.siteName}…"
                }
                activeRouteIdx = nextIdx
                activeSiteKey = nextRoute.siteKey
                activeFlag = nextRoute.flag
                activeEpIndex = targetIdx
                activeEpName = nextEp.name
                activeUrl = nextEp.playUrl
                return
            }
        }
        if (!crossSourceSearched && title.isNotBlank()) {
            crossSourceSearched = true
            errorMsg = if (isRebuffer) {
                "当前线路卡顿严重，正在自动搜索更流畅的影视源…"
            } else {
                "当前源线路不可用，正在自动搜索其他可用影视源…"
            }
            scope.launch {
                val expanded = runCatching { onSearchMoreRoutes(currentRoutes) }.getOrDefault(currentRoutes)
                val existingKeys = currentRoutes.map { "${it.siteKey}|${it.flag}|${it.vodId}" }.toSet()
                val newlyFound = expanded.filter { r ->
                    "${r.siteKey}|${r.flag}|${r.vodId}" !in existingKeys &&
                        r.routeType != com.reel.core.model.RouteType.CLOUD_DRIVE &&
                        r.episodes.isNotEmpty()
                }.sortedBy { RouteCooldownRegistry.isCooledDown(it.siteKey) }
                if (newlyFound.isNotEmpty()) {
                    val startNewIdx = currentRoutes.size
                    currentRoutes = currentRoutes + newlyFound
                    val chosen = newlyFound.first()
                    val targetIdx = activeEpIndex.coerceIn(0, (chosen.episodes.size - 1).coerceAtLeast(0))
                    val ep = chosen.episodes.getOrNull(targetIdx) ?: chosen.episodes.firstOrNull()
                    if (ep != null) {
                        errorMsg = "已自动切换至新源：${chosen.siteName}…"
                        activeRouteIdx = startNewIdx
                        activeSiteKey = chosen.siteKey
                        activeFlag = chosen.flag
                        activeEpIndex = targetIdx
                        activeEpName = ep.name
                        activeUrl = ep.playUrl
                        return@launch
                    }
                }
                if (!isRebuffer) {
                    errorMsg = fallbackMsg
                } else {
                    errorMsg = null
                }
            }
            return
        }
        if (!isRebuffer) {
            errorMsg = fallbackMsg
        }
    }

    LaunchedEffect(activeUrl, activeSiteKey, activeFlag, cellularAllowed) {
        if (activeUrl.isNotBlank()) {
            // Check local offline cached m3u8 first (works without network!)
            val offlinePath = if (activeUrl.startsWith("file://")) {
                activeUrl
            } else {
                offlineCacheManager.findCompletedLocalPath(mediaId, activeEpName)?.let { "file://$it" }
            }
            if (offlinePath != null) {
                errorMsg = null
                resolvedStreamUrl = offlinePath
                val req = HeaderExtractor.extract(offlinePath, emptyMap())
                playerInstance = controller.play(
                    request = req,
                    startPositionMs = positionMs.takeIf { it > 3_000L } ?: if (activeUrl == initialUrl) startPositionMs else 0L,
                    onReady = {},
                    onError = { err ->
                        errorMsg = "本地缓存播放失败 (${ReelPlayerController.formatPlaybackError(err)})"
                    }
                )
                isPlaying = true
                return@LaunchedEffect
            }
            // Check cellular network before streaming online video
            if (!cellularAllowed && isCellularOnlyConnected(context)) {
                activeNetworkLabel = describeCurrentNetwork(context)
                cellularPromptMode = "initial"
                isPlaying = false
                controller.exoPlayer?.pause()
                return@LaunchedEffect
            }
            // Appendix §4: never pass cloud-drive share link to ExoPlayer
            val curRoute = currentRoutes.getOrNull(activeRouteIdx)
            if (curRoute?.routeType == com.reel.core.model.RouteType.CLOUD_DRIVE) {
                errorMsg = "该线路为${curRoute.cloudDisplayName ?: "网盘"}资源，需在网盘 App 或官网登录后使用"
                return@LaunchedEffect
            }
            // Hard guard: NEVER connect to a deleted/disabled source!
            val (hasAnySource, siteEnabled) = onCheckActiveSourceState(activeSiteKey)
            if (!hasAnySource) {
                isLoadingStage = null
                isPlaying = false
                errorMsg = "当前未启用任何影视源，请先导入或开启影视源"
                return@LaunchedEffect
            }
            if (!siteEnabled) {
                refreshedSitesThisSession.add("$activeSiteKey|$activeEpIndex")
                isLoadingStage = null
                handleFailureAndAutoSwitch("source_deleted", "原播放源已删除或停用，且未找到其他可用源")
                return@LaunchedEffect
            }
            errorMsg = null
            isLoadingStage = "正在连接播放源…"
            isLiveStream = false
            val resolved = onResolvePlayUrl(activeSiteKey, activeFlag, activeUrl)
            val targetUrl = resolved.url.trim()
            if (!targetUrl.startsWith("http://", ignoreCase = true) && !targetUrl.startsWith("https://", ignoreCase = true)) {
                val isCloudPayload = targetUrl.startsWith("eyJ") || targetUrl.contains("quark", true) || targetUrl.contains("ali", true)
                val msg = when {
                    isCloudPayload -> "当前线路为网盘资源，需在网盘 App/官网登录后使用"
                    targetUrl.startsWith("proxy://", ignoreCase = true) -> "当前线路依赖本地代理 (proxy://)，请切换其他线路"
                    else -> "未能解析出直链播放地址，请切换其他线路\n(${targetUrl.take(48)})"
                }
                isLoadingStage = null
                handleFailureAndAutoSwitch("unresolvable_url", msg)
                return@LaunchedEffect
            }
            if (resolved.needParse) {
                isLoadingStage = null
                handleFailureAndAutoSwitch("need_parse", "当前线路需要网页嗅探解析 (parse=1)，请切换其他直连线路")
                return@LaunchedEffect
            }
            errorMsg = null
            isLoadingStage = "正在缓冲首帧…"
            resolvedStreamUrl = targetUrl
            val curRForHeaders = currentRoutes.getOrNull(activeRouteIdx)
            val curEpForHeaders = curRForHeaders?.episodes?.getOrNull(activeEpIndex)
            val routeHeaders = curRForHeaders?.headers.orEmpty() + curEpForHeaders?.headers.orEmpty() + resolved.headers
            val req = HeaderExtractor.extract(targetUrl, routeHeaders)
            val siteAtLaunch = activeSiteKey
            val prefetchEnabled = runCatching { prefs.vodPrefetchEnabled.first() }.getOrDefault(true)
            val adFilterEnabled = runCatching { prefs.hlsAdFilterEnabled.first() }.getOrDefault(true)
            controller.configureVodOptions(
                VodPlaybackOptions(
                    prefetchEnabled = prefetchEnabled,
                    adFilterEnabled = adFilterEnabled
                )
            )
            val launchResumePos = positionMs.takeIf { it > 3_000L } ?: if (activeUrl == initialUrl) startPositionMs else 0L
            playerInstance = controller.play(
                request = req,
                startPositionMs = launchResumePos,
                onReady = { firstFrameMs ->
                    failoverTimeoutJob?.cancel()
                    isLoadingStage = null
                    controller.setVoiceEnhance(voiceEnhanceEnabled)
                    controller.setNightMode(nightModeEnabled)
                    controller.autoPreferChineseSubtitle()
                    controller.autoPreferChineseAudio(preferMandarinAudio)
                    subTracks = controller.getSubtitleTracks()
                    videoSpecBadge = controller.currentVideoSpecBadge()
                    scope.launch { onPlaybackSucceeded(siteAtLaunch, firstFrameMs) }
                    val curR = currentRoutes.getOrNull(activeRouteIdx)
                    val nextEp = curR?.episodes?.getOrNull(activeEpIndex + 1)
                    if (curR != null && nextEp != null) {
                        onPrewarmEpisode(curR, nextEp)
                    }
                },
                onError = { err ->
                    isLoadingStage = null
                    val detail = ReelPlayerController.formatPlaybackError(err)
                    handleFailureAndAutoSwitch(err.errorCodeName, "当前线路播放失败，请切换其他线路\n($detail)")
                },
                onSevereRebuffer = { reason ->
                    if (isPlaying && cellularPromptMode == null && !isLiveStream) {
                        handleFailureAndAutoSwitch(reason, "当前线路卡顿严重，请切换其他线路", isRebuffer = true)
                    }
                },
                onAdsFiltered = { blocks, secs ->
                    if (siteAtLaunch.isNotBlank()) {
                        scope.launch(Dispatchers.IO) { runCatching { onAutoHlsAdHit(siteAtLaunch) } }
                    }
                    Toast.makeText(context, "已自动跳过 ${blocks} 段片源插播广告（省时 ${secs}s）", Toast.LENGTH_SHORT).show()
                }
            )
            // Listener is registered once in DisposableEffect(playerInstance) above (fixes duplicate STATE_ENDED jumps!)
            isPlaying = true
            // Tightened 5-second first-frame timeout auto-failover
            failoverTimeoutJob?.cancel()
            failoverTimeoutJob = scope.launch {
                delay(5_000L)
                if (controller.currentPositionMs() <= launchResumePos + 300L && isPlaying && cellularPromptMode == null && isLoadingStage != null) {
                    handleFailureAndAutoSwitch("timeout_5s", "当前线路加载超时，请切换其他线路")
                }
            }
        }
    }

    // Periodic progress update, clock/battery, skip intro/outro (N1), next-ep countdown, sleep timer fade (N2)
    LaunchedEffect(playerInstance) {
        var tick = 0
        while (true) {
            delay(1000L)
            val live = if (errorMsg != null) false else controller.isCurrentStreamLive()
            isLiveStream = live
            tick++
            if (tick % 15 == 0) {
                clockText = PlayerExtrasHelper.currentClockText()
                batteryPct = PlayerExtrasHelper.currentBatteryPercent(context)
            }
            if (!live) {
                positionMs = controller.currentPositionMs()
                durationMs = controller.durationMs()
                if (introSkipSec > 0 && !introSkipDisabledForThisEp && positionMs in 1_000L..(introSkipSec * 1000L - 500L)) {
                    controller.seekTo(introSkipSec * 1000L)
                    introSkippedUndoVisible = true
                    scope.launch {
                        delay(3_500L)
                        introSkippedUndoVisible = false
                    }
                }
                val eps = currentRoutes.getOrNull(activeRouteIdx)?.episodes.orEmpty()
                val hasNext = activeEpIndex + 1 < eps.size
                val remainSec = if (durationMs > 0L) ((durationMs - positionMs).coerceAtLeast(0L) / 1000L).toInt() else Int.MAX_VALUE
                if (isPlaying && sleepTimerMode == -1 && outroSkipSec > 0 && remainSec in 1..outroSkipSec) {
                    sleepTimerMode = 0
                    isPlaying = false
                    nextEpCountdownSec = -1
                    controller.exoPlayer?.pause()
                    controller.setVolume(1f)
                    Toast.makeText(context, "睡眠定时：已播完本集并暂停", Toast.LENGTH_SHORT).show()
                } else if (isPlaying && hasNext && outroSkipSec > 0 && remainSec in 1..outroSkipSec) {
                    advanceToNextEpisodeIdempotent("outro_skip")
                } else if (isPlaying && hasNext && sleepTimerMode != -1 && durationMs > 60_000L && remainSec in 1..15 && nextEpDismissedForIdx != activeEpIndex) {
                    lastPositiveCountdownSec = remainSec
                    nextEpCountdownSec = remainSec
                } else {
                    nextEpCountdownSec = -1
                }
                if (tick % 5 == 0 && durationMs > 0L) {
                    val curRoute = currentRoutes.getOrNull(activeRouteIdx)
                    onSaveProgress(
                        positionMs,
                        durationMs,
                        activeEpIndex,
                        activeEpName,
                        curRoute?.flag ?: activeFlag,
                        activeUrl,
                        curRoute?.siteKey ?: activeSiteKey,
                        curRoute?.siteName ?: siteName,
                        curRoute?.vodId ?: vodId
                    )
                }
            }
            // N2: Sleep timer countdown + 30s smooth volume fade-out
            if (sleepTimerMode > 0 && sleepTimerEndMs > 0L) {
                val leftMs = sleepTimerEndMs - System.currentTimeMillis()
                if (leftMs <= 0L) {
                    sleepTimerMode = 0
                    sleepTimerEndMs = 0L
                    controller.exoPlayer?.pause()
                    controller.setVolume(1f)
                    isPlaying = false
                    Toast.makeText(context, "睡眠定时结束，已暂停播放", Toast.LENGTH_SHORT).show()
                } else if (leftMs <= 30_000L) {
                    controller.setVolume((leftMs / 30_000f).coerceIn(0f, 1f))
                }
            }
        }
    }

    // Auto-hide controls after 4s ONLY when actively playing & not scrubbing
    LaunchedEffect(controlsVisible, drawerMode, isScrubbingSlider, isPlaying) {
        if (controlsVisible && drawerMode == null && !isScrubbingSlider && isPlaying) {
            delay(4_000L)
            controlsVisible = false
        }
    }

    var longPressMode by remember { mutableStateOf<String?>(null) } // "ff" | "rw" | null
    var isDraggingSeek by remember { mutableStateOf(false) }
    var dragBasePosMs by remember { mutableLongStateOf(0L) }
    var dragDeltaMs by remember { mutableLongStateOf(0L) }
    var dragTargetPosMs by remember { mutableLongStateOf(0L) }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .pointerInput(drawerMode, isLiveStream, durationMs, isLocked) {
                detectHorizontalDragGestures(
                    onDragStart = {
                        if (isLocked || drawerMode != null || isLiveStream || durationMs <= 0L) return@detectHorizontalDragGestures
                        if (longPressMode != null) {
                            controller.setSpeed(speeds[speedIdx])
                            longPressMode = null
                        }
                        dragBasePosMs = controller.currentPositionMs().coerceAtLeast(0L)
                        dragDeltaMs = 0L
                        dragTargetPosMs = dragBasePosMs
                        isDraggingSeek = true
                    },
                    onHorizontalDrag = { change, dragAmount ->
                        if (isLocked || !isDraggingSeek || durationMs <= 0L) return@detectHorizontalDragGestures
                        change.consume()
                        // Non-linear precision curve: small drags fine-tune dialogue, wide drags scrub faster
                        val normDelta = dragAmount / size.width.coerceAtLeast(1)
                        val spanMs = (durationMs * 0.12).toLong().coerceIn(50_000L, 180_000L)
                        val speedFactor = if (kotlin.math.abs(normDelta) < 0.015f) 0.55f else 1.0f
                        val deltaThisStep = (normDelta * spanMs * speedFactor).toLong()
                        dragDeltaMs += deltaThisStep
                        dragTargetPosMs = (dragBasePosMs + dragDeltaMs).coerceIn(0L, durationMs)
                    },
                    onDragEnd = {
                        if (isDraggingSeek) {
                            val fromMs = dragBasePosMs
                            val toMs = dragTargetPosMs
                            controller.seekTo(toMs)
                            positionMs = toMs
                            isDraggingSeek = false
                            // Item 6: Smart intro skip behavior detection (pure local, zero extra traffic)
                            val epsCount = currentRoutes.getOrNull(activeRouteIdx)?.episodes?.size ?: 0
                            if (epsCount >= 2 && introSkipSec == 0 && !smartSkipDismissed &&
                                fromMs < 180_000L && toMs in 30_000L..210_000L && (toMs - fromMs) >= 25_000L
                            ) {
                                smartIntroCandidateSec = (toMs / 1000L).toInt()
                            }
                        }
                    },
                    onDragCancel = {
                        isDraggingSeek = false
                    }
                )
            }
            .pointerInput(drawerMode, isLocked) {
                detectVerticalDragGestures(
                    onDragStart = { offset ->
                        if (isLocked || drawerMode != null) return@detectVerticalDragGestures
                        verticalDragIsBrightness = offset.x < size.width / 2f
                        verticalDragAccum = 0f
                        isVerticalDragging = true
                        if (verticalDragIsBrightness) {
                            val cur = activity.window.attributes.screenBrightness
                            initialDragBrightness = if (cur in 0f..1f) cur else 0.5f
                        } else {
                            initialDragVolume = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)
                        }
                    },
                    onVerticalDrag = { change, dragAmount ->
                        if (isLocked || !isVerticalDragging) return@detectVerticalDragGestures
                        change.consume()
                        verticalDragAccum -= dragAmount
                        val ratio = verticalDragAccum / (size.height * 0.65f).coerceAtLeast(200f)
                        if (verticalDragIsBrightness) {
                            val target = (initialDragBrightness + ratio).coerceIn(0.03f, 1.0f)
                            val lp = activity.window.attributes
                            lp.screenBrightness = target
                            activity.window.attributes = lp
                            gestureHudText = "亮度 ${(target * 100).toInt()}%"
                        } else {
                            val maxVol = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
                            val target = (initialDragVolume + (ratio * maxVol).toInt()).coerceIn(0, maxVol)
                            audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, target, 0)
                            gestureHudText = "音量 ${((target * 100f) / maxVol).toInt()}%"
                        }
                    },
                    onDragEnd = {
                        isVerticalDragging = false
                        gestureHudJob?.cancel()
                        gestureHudJob = scope.launch { delay(650L); gestureHudText = null }
                    },
                    onDragCancel = {
                        isVerticalDragging = false
                        gestureHudText = null
                    }
                )
            }
            .pointerInput(speeds, speedIdx, drawerMode, isLiveStream, durationMs, isLocked) {
                detectTapGestures(
                    onTap = {
                        if (drawerMode != null) drawerMode = null else controlsVisible = !controlsVisible
                    },
                    onDoubleTap = {
                        if (isLocked || drawerMode != null) return@detectTapGestures
                        val nowPlaying = controller.togglePlayPause()
                        isPlaying = nowPlaying
                        doubleTapPulseIcon = nowPlaying
                        doubleTapPulseJob?.cancel()
                        doubleTapPulseJob = scope.launch {
                            delay(550L)
                            doubleTapPulseIcon = null
                        }
                    },
                    onPress = {
                        val holdJob = scope.launch {
                            delay(280L)
                            if (isLocked || isLiveStream || drawerMode != null) return@launch
                            longPressMode = "ff"
                            controller.setSpeed(2.0f)
                        }
                        tryAwaitRelease()
                        holdJob.cancel()
                        if (longPressMode != null) {
                            controller.setSpeed(speeds[speedIdx])
                            longPressMode = null
                        }
                    }
                )
            }
    ) {
        AndroidView(
            factory = { ctx ->
                PlayerView(ctx).apply {
                    useController = false
                    resizeMode = resizeModes[resizeModeIdx].first
                    player = playerInstance
                    playerViewRef = this
                }
            },
            update = { pv ->
                pv.player = playerInstance
                pv.resizeMode = resizeModes[resizeModeIdx].first
                pv.subtitleView?.apply {
                    setFixedTextSize(TypedValue.COMPLEX_UNIT_SP, subFontSizeSp)
                    setBottomPaddingFraction((subBottomDp / 360f).coerceIn(0.02f, 0.35f))
                    val bgColor = android.graphics.Color.argb((subBgAlpha * 255).toInt().coerceIn(0, 230), 22, 19, 15)
                    setStyle(
                        CaptionStyleCompat(
                            android.graphics.Color.parseColor("#EFE7DA"),
                            bgColor,
                            android.graphics.Color.TRANSPARENT,
                            CaptionStyleCompat.EDGE_TYPE_OUTLINE,
                            android.graphics.Color.BLACK,
                            null
                        )
                    )
                }
            },
            modifier = Modifier.fillMaxSize()
        )

        // Cinema Loading Stage (replaces dry black screen)
        AnimatedVisibility(
            visible = isLoadingStage != null && errorMsg == null,
            enter = fadeIn(tween(180)),
            exit = fadeOut(tween(240)),
            modifier = Modifier.fillMaxSize()
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Brush.radialGradient(listOf(Color(0x552E2417), Color(0xCC16130F)))),
                contentAlignment = Alignment.Center
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    CircularProgressIndicator(color = ReelColors.Lamp, strokeWidth = 2.5.dp, modifier = Modifier.size(32.dp))
                    Text(title, fontFamily = FontFamily.Serif, fontWeight = FontWeight.Bold, fontSize = 19.sp, color = ReelColors.Paper)
                    Text(
                        text = listOfNotNull(activeEpName.takeIf(String::isNotBlank), isLoadingStage).joinToString(" · "),
                        fontSize = 12.5.sp,
                        color = ReelColors.Lamp
                    )
                }
            }
        }

        // Brightness / Volume gesture pill HUD
        AnimatedVisibility(
            visible = gestureHudText != null,
            enter = fadeIn(tween(100)),
            exit = fadeOut(tween(180)),
            modifier = Modifier.align(Alignment.Center)
        ) {
            Surface(color = Color(0xD916130F), shape = RoundedCornerShape(16.dp)) {
                Text(
                    text = gestureHudText.orEmpty(),
                    color = ReelColors.Lamp,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(horizontal = 22.dp, vertical = 10.dp)
                )
            }
        }

        // Item 1: Double-tap Play/Pause visual pulse
        AnimatedVisibility(
            visible = doubleTapPulseIcon != null,
            enter = fadeIn(tween(110)) + scaleIn(initialScale = 0.78f, animationSpec = tween(150)),
            exit = fadeOut(tween(220)) + scaleOut(targetScale = 1.08f, animationSpec = tween(220)),
            modifier = Modifier.align(Alignment.Center)
        ) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(72.dp)
                    .background(Color(0x9916130F), CircleShape)
            ) {
                Icon(
                    if (doubleTapPulseIcon == true) Icons.Default.PlayArrow else Icons.Default.Pause,
                    contentDescription = null,
                    tint = ReelColors.Lamp,
                    modifier = Modifier.size(38.dp)
                )
            }
        }

        // Item 1: ±10s step hint pill
        AnimatedVisibility(
            visible = seekStepHint != null,
            enter = fadeIn(tween(100)),
            exit = fadeOut(tween(180)),
            modifier = Modifier.align(Alignment.TopCenter).statusBarsPadding().padding(top = 64.dp)
        ) {
            Surface(color = Color(0xCC16130F), shape = RoundedCornerShape(16.dp)) {
                Text(seekStepHint.orEmpty(), color = ReelColors.Lamp, fontSize = 13.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp))
            }
        }

        // Item 6: Auto-skip intro undo pill
        AnimatedVisibility(
            visible = introSkippedUndoVisible && !isLocked && drawerMode == null,
            enter = fadeIn(tween(180)),
            exit = fadeOut(tween(180)),
            modifier = Modifier.align(Alignment.BottomStart).padding(start = 22.dp, bottom = 92.dp)
        ) {
            Surface(color = ReelColors.Ink2.copy(alpha = 0.94f), shape = RoundedCornerShape(18.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(start = 14.dp, end = 6.dp, top = 2.dp, bottom = 2.dp)) {
                    Text("已自动跳过片头 ${introSkipSec}s", color = ReelColors.Paper, fontSize = 12.sp)
                    TextButton(onClick = {
                        introSkipDisabledForThisEp = true
                        introSkippedUndoVisible = false
                        controller.seekTo(0L)
                        positionMs = 0L
                    }) { Text("回看", color = ReelColors.Lamp, fontSize = 12.sp, fontWeight = FontWeight.Bold) }
                }
            }
        }

        // Item 6: Smart learned intro/outro suggestion pill
        AnimatedVisibility(
            visible = (smartIntroCandidateSec > 0 || smartOutroCandidateSec > 0) && !isLocked && drawerMode == null,
            enter = fadeIn(tween(200)),
            exit = fadeOut(tween(160)),
            modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 96.dp)
        ) {
            val isIntroSuggest = smartIntroCandidateSec > 0
            val secVal = if (isIntroSuggest) smartIntroCandidateSec else smartOutroCandidateSec
            Surface(color = ReelColors.Ink2.copy(alpha = 0.96f), shape = RoundedCornerShape(20.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(start = 14.dp, end = 6.dp, top = 4.dp, bottom = 4.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        if (isIntroSuggest) "检测到跳过片头至 ${formatTime(secVal * 1000L)}，后续自动跳过？"
                        else "记住本剧提前 ${secVal}s 跳过片尾？",
                        color = ReelColors.Paper, fontSize = 12.sp
                    )
                    TextButton(onClick = {
                        smartIntroCandidateSec = 0; smartOutroCandidateSec = 0; smartSkipDismissed = true
                    }) { Text("忽略", color = ReelColors.Dim, fontSize = 12.sp) }
                    Button(
                        onClick = {
                            if (isIntroSuggest) introSkipSec = secVal else outroSkipSec = secVal
                            scope.launch {
                                historyDao.saveSkipConfig(com.reel.core.database.entity.SkipConfigEntity(mediaId, introSkipSec, outroSkipSec))
                            }
                            smartIntroCandidateSec = 0; smartOutroCandidateSec = 0
                            Toast.makeText(context, "已记住并同步本剧片头/片尾设置", Toast.LENGTH_SHORT).show()
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = ReelColors.Lamp, contentColor = ReelColors.LampInk),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp),
                        shape = RoundedCornerShape(14.dp)
                    ) { Text("记住", fontSize = 12.sp, fontWeight = FontWeight.Bold) }
                }
            }
        }

        AnimatedVisibility(
            visible = longPressMode != null,
            enter = fadeIn(tween(140)) + scaleIn(initialScale = 0.90f, animationSpec = tween(160, easing = LamplitMotion.CinemaEasing)),
            exit = fadeOut(tween(120)) + scaleOut(targetScale = 0.92f, animationSpec = tween(120)),
            modifier = Modifier
                .align(Alignment.TopCenter)
                .statusBarsPadding()
                .padding(top = 24.dp)
        ) {
            Surface(
                color = Color(0xCC16130F),
                shape = RoundedCornerShape(18.dp)
            ) {
                Text(
                    text = if (longPressMode == "ff") "2.0× 快进中 ››" else "‹‹ 2.0× 快退中",
                    color = ReelColors.Lamp,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 7.dp)
                )
            }
        }

        AnimatedVisibility(
            visible = isDraggingSeek,
            enter = fadeIn(tween(120)) + scaleIn(initialScale = 0.92f, animationSpec = tween(150, easing = LamplitMotion.CinemaEasing)),
            exit = fadeOut(tween(120)) + scaleOut(targetScale = 0.94f, animationSpec = tween(120)),
            modifier = Modifier.align(Alignment.Center)
        ) {
            val deltaSec = ((dragTargetPosMs - dragBasePosMs) / 1000L)
            val deltaLabel = when {
                deltaSec > 0 -> "+${deltaSec}s"
                deltaSec < 0 -> "${deltaSec}s"
                else -> "0s"
            }
            Surface(
                color = Color(0xD916130F),
                shape = RoundedCornerShape(14.dp)
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier.padding(horizontal = 22.dp, vertical = 12.dp)
                ) {
                    Text(
                        text = "${formatTime(dragTargetPosMs)} / ${formatTime(durationMs)}",
                        color = ReelColors.Paper,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Spacer(Modifier.height(3.dp))
                    Text(
                        text = deltaLabel,
                        color = ReelColors.Lamp,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium
                    )
                }
            }
        }

        AnimatedVisibility(
            visible = errorMsg != null,
            enter = fadeIn(tween(180)) + scaleIn(initialScale = 0.95f, animationSpec = tween(180, easing = LamplitMotion.CinemaEasing)),
            exit = fadeOut(tween(150)),
            modifier = Modifier.align(Alignment.Center)
        ) {
            val msg = errorMsg.orEmpty()
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier
                    .background(ReelColors.Ink2.copy(alpha = 0.92f), RoundedCornerShape(8.dp))
                    .padding(horizontal = 22.dp, vertical = 14.dp)
            ) {
                Text(text = msg, color = ReelColors.Paper, fontSize = 13.5.sp)
                if (currentRoutes.size > 1 && !msg.startsWith("正在解析")) {
                    Spacer(Modifier.height(10.dp))
                    Button(
                        onClick = { drawerMode = "route" },
                        shape = RoundedCornerShape(18.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = ReelColors.Lamp, contentColor = ReelColors.LampInk),
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp)
                    ) { Text("切换线路", fontWeight = FontWeight.Bold, fontSize = 13.sp) }
                }
            }
        }

        // Minimal Unlock button + Item 2: subtle 3s clock/battery when user taps locked screen
        AnimatedVisibility(
            visible = controlsVisible && isLocked,
            enter = fadeIn(tween(150)),
            exit = fadeOut(tween(150)),
            modifier = Modifier.fillMaxSize()
        ) {
            Box(Modifier.fillMaxSize()) {
                IconButton(
                    onClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        isLocked = false
                    },
                    modifier = Modifier
                        .align(Alignment.CenterStart)
                        .padding(start = 24.dp)
                        .size(48.dp)
                        .background(Color(0xB316130F), CircleShape)
                ) {
                    Icon(Icons.Default.Lock, contentDescription = "解锁屏幕", tint = ReelColors.Lamp)
                }
                Text(
                    text = "$clockText · ${batteryPct}%",
                    fontSize = 12.sp,
                    color = ReelColors.Paper.copy(alpha = 0.72f),
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .statusBarsPadding()
                        .padding(top = 18.dp, end = 24.dp)
                        .background(Color(0x6616130F), RoundedCornerShape(10.dp))
                        .padding(horizontal = 10.dp, vertical = 4.dp)
                )
            }
        }

        AnimatedVisibility(
            visible = controlsVisible && !isLocked,
            enter = fadeIn(tween(200, easing = LamplitMotion.CinemaEasing)),
            exit = fadeOut(tween(220, easing = LamplitMotion.ExitEasing)),
            modifier = Modifier.fillMaxSize()
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.verticalGradient(
                            listOf(
                                Color(0x99000000),
                                Color.Transparent,
                                Color.Transparent,
                                Color(0xBF000000)
                            )
                        )
                    )
                    .padding(horizontal = 22.dp, vertical = 14.dp)
            ) {
                // Top bar
                Row(
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(onClick = {
                        saveProgressNow()
                        onBack()
                    }) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回", tint = ReelColors.Paper)
                    }
                    Text(
                        text = title,
                        fontFamily = FontFamily.Serif,
                        fontWeight = FontWeight.Bold,
                        fontSize = 17.sp,
                        color = ReelColors.Paper
                    )
                    if (activeEpName.isNotBlank()) {
                        Spacer(Modifier.width(10.dp))
                        Text(
                            text = activeEpName,
                            fontSize = 13.sp,
                            color = ReelColors.Dim,
                            maxLines = 1,
                            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                    } else {
                        Spacer(Modifier.weight(1f))
                    }
                    if (videoSpecBadge.isNotBlank()) {
                        Text(
                            text = videoSpecBadge,
                            fontSize = 10.5.sp,
                            fontWeight = FontWeight.Medium,
                            color = ReelColors.Lamp,
                            modifier = Modifier
                                .padding(end = 8.dp)
                                .background(ReelColors.Lamp.copy(alpha = 0.16f), RoundedCornerShape(4.dp))
                                .padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }
                    Text(
                        text = "$clockText · ${batteryPct}%",
                        fontSize = 11.5.sp,
                        color = ReelColors.Dim,
                        modifier = Modifier.padding(end = 6.dp)
                    )
                    IconButton(onClick = {
                        PlayerExtrasHelper.captureVideoFrame(playerViewRef) { bmp ->
                            if (bmp == null) {
                                Toast.makeText(context, "当前画面暂不支持截图", Toast.LENGTH_SHORT).show()
                            } else {
                                capturedBitmap = bmp
                            }
                        }
                    }) {
                        Icon(Icons.Default.PhotoCamera, contentDescription = "截图/胶片明信片", tint = ReelColors.Paper)
                    }
                    IconButton(onClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        isLocked = true
                        controlsVisible = true
                    }) {
                        Icon(Icons.Default.LockOpen, contentDescription = "锁定屏幕", tint = ReelColors.Paper)
                    }
                    IconButton(onClick = onToggleOrientation) {
                        Icon(Icons.Default.ScreenRotation, contentDescription = "横竖屏切换", tint = ReelColors.Paper)
                    }
                    IconButton(onClick = {
                        drawerMode = "cast"
                        dlnaStatus = null
                        dlnaSearching = true
                        scope.launch {
                            dlnaDevices = runCatching { dlnaCaster.discoverDevices() }.getOrDefault(emptyList())
                            dlnaSearching = false
                        }
                    }) {
                        Icon(Icons.Default.Cast, contentDescription = "DLNA 投屏", tint = ReelColors.Paper)
                    }
                    IconButton(onClick = onEnterPip) {
                        Icon(Icons.Default.PictureInPictureAlt, contentDescription = "画中画", tint = ReelColors.Paper)
                    }
                }

                // Center -10s / Play-Pause / +10s cluster (Item 1: clean ±10s replacement!)
                Row(
                    modifier = Modifier.align(Alignment.Center),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(32.dp)
                ) {
                    if (!isLiveStream && durationMs > 0L) {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .size(48.dp)
                                .background(ReelColors.Ink.copy(alpha = 0.45f), CircleShape)
                                .lamplitPressable(scaleDown = 0.88f, hapticOnClick = true) {
                                    val target = (controller.currentPositionMs() - 10_000L).coerceAtLeast(0L)
                                    controller.seekTo(target)
                                    positionMs = target
                                    seekStepHint = "‹‹ -10s"
                                    seekStepHintJob?.cancel()
                                    seekStepHintJob = scope.launch { delay(600L); seekStepHint = null }
                                }
                        ) {
                            Icon(Icons.Default.Replay10, contentDescription = "快退10秒", tint = ReelColors.Paper, modifier = Modifier.size(26.dp))
                        }
                    }
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .size(64.dp)
                            .background(ReelColors.Ink.copy(alpha = 0.56f), CircleShape)
                            .lamplitPressable(scaleDown = 0.88f, hapticOnClick = true) {
                                isPlaying = controller.togglePlayPause()
                            }
                    ) {
                        AnimatedContent(
                            targetState = isPlaying,
                            transitionSpec = {
                                (fadeIn(tween(130)) + scaleIn(initialScale = 0.82f, animationSpec = tween(150))) togetherWith
                                    (fadeOut(tween(110)) + scaleOut(targetScale = 0.85f, animationSpec = tween(110)))
                            },
                            label = "player_center_play_pause"
                        ) { playing ->
                            Icon(
                                if (playing) Icons.Default.Pause else Icons.Default.PlayArrow,
                                contentDescription = "播放/暂停",
                                tint = ReelColors.Paper,
                                modifier = Modifier.size(34.dp)
                            )
                        }
                    }
                    if (!isLiveStream && durationMs > 0L) {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .size(48.dp)
                                .background(ReelColors.Ink.copy(alpha = 0.45f), CircleShape)
                                .lamplitPressable(scaleDown = 0.88f, hapticOnClick = true) {
                                    val target = (controller.currentPositionMs() + 10_000L).coerceIn(0L, durationMs)
                                    controller.seekTo(target)
                                    positionMs = target
                                    seekStepHint = "+10s ››"
                                    seekStepHintJob?.cancel()
                                    seekStepHintJob = scope.launch { delay(600L); seekStepHint = null }
                                }
                        ) {
                            Icon(Icons.Default.Forward10, contentDescription = "快进10秒", tint = ReelColors.Paper, modifier = Modifier.size(26.dp))
                        }
                    }
                }

                // Bottom bar
                Column(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                ) {
                    if (isLiveStream) {
                        Row(
                            modifier = Modifier.padding(bottom = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(8.dp)
                                    .background(ReelColors.LiveRed, CircleShape)
                            )
                            Text(
                                text = "直播中",
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.Medium,
                                color = ReelColors.Paper
                            )
                        }
                    } else {
                        val shownPosMs = if (isScrubbingSlider) sliderPreviewMs else positionMs
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(formatTime(shownPosMs), fontSize = 12.sp, color = if (isScrubbingSlider) ReelColors.Lamp else ReelColors.Dim)
                            Text(formatTime(durationMs), fontSize = 12.sp, color = ReelColors.Dim)
                        }
                        // Item 3: Preview smoothly while dragging; execute a single seekTo on release!
                        Slider(
                            value = if (durationMs > 0) (shownPosMs.toFloat() / durationMs).coerceIn(0f, 1f) else 0f,
                            onValueChange = { frac ->
                                if (durationMs > 0) {
                                    isScrubbingSlider = true
                                    sliderPreviewMs = (frac * durationMs).toLong()
                                }
                            },
                            onValueChangeFinished = {
                                if (durationMs > 0) {
                                    val fromMs = positionMs
                                    val toMs = sliderPreviewMs
                                    isScrubbingSlider = false
                                    positionMs = toMs
                                    controller.seekTo(toMs)
                                    val epsCount = currentRoutes.getOrNull(activeRouteIdx)?.episodes?.size ?: 0
                                    if (epsCount >= 2 && introSkipSec == 0 && !smartSkipDismissed &&
                                        fromMs < 180_000L && toMs in 30_000L..210_000L && (toMs - fromMs) >= 25_000L
                                    ) {
                                        smartIntroCandidateSec = (toMs / 1000L).toInt()
                                    }
                                }
                            },
                            colors = SliderDefaults.colors(
                                thumbColor = ReelColors.Lamp,
                                activeTrackColor = ReelColors.Lamp,
                                inactiveTrackColor = Color(0x33EFE7DA)
                            )
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        val episodes = currentRoutes.getOrNull(activeRouteIdx)?.episodes.orEmpty()
                        if (episodes.size > 1) {
                            IconButton(onClick = {
                                val remainSec = if (durationMs > 0L) ((durationMs - positionMs).coerceAtLeast(0L) / 1000L).toInt() else 0
                                if (outroSkipSec == 0 && !smartSkipDismissed && remainSec in 45..210) {
                                    smartOutroCandidateSec = remainSec
                                }
                                advanceToNextEpisodeIdempotent("manual_next")
                            }) {
                                Icon(Icons.Default.SkipNext, contentDescription = "下一集", tint = ReelColors.Paper)
                            }
                        }
                        Spacer(Modifier.weight(1f))
                        TextButton(onClick = {
                            resizeModeIdx = (resizeModeIdx + 1) % resizeModes.size
                        }) {
                            Text(resizeModes[resizeModeIdx].second, color = ReelColors.Paper, fontSize = 12.5.sp)
                        }
                        TextButton(onClick = {
                            drawerMode = "sub"
                            subTracks = controller.getSubtitleTracks()
                        }) {
                            Text("字幕", color = ReelColors.Paper, fontSize = 12.5.sp)
                        }
                        TextButton(onClick = { drawerMode = "tools" }) {
                            Text(
                                text = if (sleepTimerMode != 0) "定时中" else "更多",
                                color = if (sleepTimerMode != 0 || nightModeEnabled || bgAudioEnabled) ReelColors.Lamp else ReelColors.Paper,
                                fontSize = 12.5.sp
                            )
                        }
                        TextButton(onClick = {
                            speedIdx = (speedIdx + 1) % speeds.size
                            controller.setSpeed(speeds[speedIdx])
                        }) {
                            Text("${speeds[speedIdx]}×", color = ReelColors.Paper, fontSize = 12.5.sp)
                        }
                        if (episodes.size > 1) {
                            TextButton(onClick = { drawerMode = "eps" }) {
                                Text("选集", color = ReelColors.Paper, fontSize = 12.5.sp)
                            }
                        }
                        if (currentRoutes.isNotEmpty()) {
                            TextButton(onClick = { drawerMode = "route" }) {
                                Text(currentRoutes.getOrNull(activeRouteIdx)?.siteName ?: "线路", color = ReelColors.Lamp, fontSize = 12.5.sp)
                            }
                        }
                    }
                }
            }
        }

        // Next episode 15s countdown pill (placed ABOVE controls overlay with tap isolation so tap ALWAYS hits "立即下集"!)
        AnimatedVisibility(
            visible = nextEpCountdownSec > 0 && !isLocked && drawerMode == null,
            enter = fadeIn(tween(180)),
            exit = fadeOut(tween(140)),
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(end = 22.dp, bottom = 96.dp)
        ) {
            Surface(
                color = ReelColors.Ink2.copy(alpha = 0.96f),
                shape = RoundedCornerShape(22.dp),
                modifier = Modifier.clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null
                ) {}
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.padding(start = 16.dp, end = 6.dp, top = 4.dp, bottom = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text("${lastPositiveCountdownSec}s 后自动播放下一集", color = ReelColors.Paper, fontSize = 12.5.sp)
                    TextButton(onClick = { nextEpDismissedForIdx = activeEpIndex; nextEpCountdownSec = -1 }) {
                        Text("取消", color = ReelColors.Dim, fontSize = 12.sp)
                    }
                    Button(
                        onClick = { advanceToNextEpisodeIdempotent("countdown_btn") },
                        colors = ButtonDefaults.buttonColors(containerColor = ReelColors.Lamp, contentColor = ReelColors.LampInk),
                        shape = RoundedCornerShape(16.dp),
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                        modifier = Modifier.heightIn(min = 38.dp)
                    ) { Text("立即下集", fontSize = 12.sp, fontWeight = FontWeight.Bold) }
                }
            }
        }

        // Right-side Drawer for Routes or Episodes with smooth slide-in (absorbs empty taps so drawer stays open)
        AnimatedVisibility(
            visible = drawerMode != null,
            enter = slideInHorizontally(
                animationSpec = tween(240, easing = LamplitMotion.CinemaEasing),
                initialOffsetX = { it }
            ) + fadeIn(tween(180)),
            exit = slideOutHorizontally(
                animationSpec = tween(200, easing = LamplitMotion.ExitEasing),
                targetOffsetX = { it }
            ) + fadeOut(tween(150)),
            modifier = Modifier
                .align(Alignment.CenterEnd)
                .fillMaxHeight()
                .width(280.dp)
        ) {
            Surface(
                color = ReelColors.Ink.copy(alpha = 0.96f),
                modifier = Modifier
                    .fillMaxSize()
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null
                    ) {}
            ) {
                Column(Modifier.padding(20.dp)) {
                    Text(
                        text = when (drawerMode) {
                            "route" -> "切换线路"
                            "cast" -> "家庭接力与客厅投屏"
                            "sub" -> "字幕与时间轴"
                            "tools" -> "观影工具箱"
                            else -> "选集"
                        },
                        fontFamily = FontFamily.Serif,
                        fontWeight = FontWeight.Bold,
                        fontSize = 17.sp,
                        color = ReelColors.Paper
                    )
                    Spacer(Modifier.height(14.dp))
                    if (drawerMode == "sub") {
                        val syncState by lanSyncEngine.uiState.collectAsState()
                        val tvPeer = syncState.trustedPeers.firstOrNull { it.deviceType == com.reel.core.data.sync.SyncDeviceType.TV }
                        val hasConfigurableSub = subTracks.isNotEmpty() || activeExtSubText != null
                        LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            if (!hasConfigurableSub) {
                                item {
                                    Surface(
                                        color = ReelColors.Ink2,
                                        shape = RoundedCornerShape(8.dp),
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Text(
                                            text = "当前片源为画面内嵌硬字幕（烧录在视频中），无法关闭或调整字号；如需外语/双语字幕，请点击下方「一键搜字幕」。",
                                            color = ReelColors.Dim,
                                            fontSize = 12.sp,
                                            lineHeight = 18.sp,
                                            modifier = Modifier.padding(12.dp)
                                        )
                                    }
                                }
                            }
                            item {
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    if (hasConfigurableSub) {
                                        OutlinedButton(onClick = {
                                            controller.disableSubtitles()
                                            subStatus = "已关闭软字幕"
                                        }, contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)) {
                                            Text("关闭", color = ReelColors.Dim, fontSize = 12.sp)
                                        }
                                    }
                                    Button(
                                        onClick = {
                                            subSearching = true
                                            subStatus = "正在检索在线字幕…"
                                            scope.launch {
                                                onlineSubs = runCatching { subtitleSearchClient.search(title, null, activeEpName) }.getOrDefault(emptyList())
                                                subSearching = false
                                                subStatus = if (onlineSubs.isEmpty()) "未找到匹配字幕，可换个片名重试" else "找到 ${onlineSubs.size} 条匹配字幕"
                                            }
                                        },
                                        colors = ButtonDefaults.buttonColors(containerColor = ReelColors.Lamp, contentColor = ReelColors.LampInk),
                                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp)
                                    ) { Text(if (subSearching) "搜索中…" else "一键搜字幕", fontSize = 12.sp, fontWeight = FontWeight.Bold) }
                                }
                            }
                            if (subStatus != null) {
                                item { Text(subStatus!!, fontSize = 11.5.sp, color = ReelColors.Lamp) }
                            }
                            if (subTracks.isNotEmpty()) {
                                item { Text("内嵌软字幕轨", fontSize = 12.sp, color = ReelColors.Dim) }
                                itemsIndexed(subTracks) { _, t ->
                                    Surface(
                                        onClick = {
                                            controller.selectSubtitleTrack(t.groupIndex, t.trackIndex)
                                            subTracks = controller.getSubtitleTracks()
                                        },
                                        color = if (t.isSelected) ReelColors.Lamp.copy(alpha = 0.14f) else ReelColors.Ink2,
                                        shape = RoundedCornerShape(6.dp),
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Text(t.label, color = if (t.isSelected) ReelColors.Lamp else ReelColors.Paper, fontSize = 13.sp, modifier = Modifier.padding(10.dp))
                                    }
                                }
                            }
                            if (hasConfigurableSub) {
                                item {
                                    Text("字号 ${subFontSizeSp.toInt()}sp", fontSize = 12.sp, color = ReelColors.Dim)
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        listOf(14f, 18f, 22f, 26f).forEach { sz ->
                                            OutlinedButton(onClick = {
                                                subFontSizeSp = sz
                                                scope.launch { prefs.setSubtitleFontSizeSp(sz) }
                                            }, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)) {
                                                Text("${sz.toInt()}", color = if (subFontSizeSp == sz) ReelColors.Lamp else ReelColors.Paper, fontSize = 12.sp)
                                            }
                                        }
                                    }
                                }
                                item {
                                    val opaqueMask = subBgAlpha >= 0.85f
                                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                                        Text("防重叠不透明黑底", color = ReelColors.Paper, fontSize = 12.5.sp)
                                        Switch(checked = opaqueMask, onCheckedChange = { on ->
                                            val alpha = if (on) 0.94f else 0.55f
                                            subBgAlpha = alpha
                                            scope.launch { prefs.setSubtitleBgAlpha(alpha) }
                                        })
                                    }
                                }
                            }
                            if (activeExtSubText != null) {
                                item {
                                    Text("时间轴偏移：${subOffsetMs / 1000.0}s", fontSize = 12.sp, color = ReelColors.Dim)
                                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        listOf(-2000L to "-2s", -500L to "-0.5s", 500L to "+0.5s", 2000L to "+2s").forEach { (delta, lbl) ->
                                            OutlinedButton(onClick = {
                                                subOffsetMs += delta
                                                val file = subtitleSearchClient.writeShiftedSubtitleFile(context.cacheDir, "active_sub.$activeExtSubExt", activeExtSubText!!, subOffsetMs)
                                                val mime = if (activeExtSubExt == "vtt") MimeTypes.TEXT_VTT else MimeTypes.APPLICATION_SUBRIP
                                                controller.attachExternalSubtitle(Uri.fromFile(file), mime, activeExtSubName ?: "在线字幕")
                                            }, contentPadding = PaddingValues(horizontal = 6.dp, vertical = 2.dp)) {
                                                Text(lbl, color = ReelColors.Paper, fontSize = 11.sp)
                                            }
                                        }
                                        if (subOffsetMs != 0L) {
                                            OutlinedButton(onClick = {
                                                subOffsetMs = 0L
                                                val file = subtitleSearchClient.writeShiftedSubtitleFile(context.cacheDir, "active_sub.$activeExtSubExt", activeExtSubText!!, 0L)
                                                val mime = if (activeExtSubExt == "vtt") MimeTypes.TEXT_VTT else MimeTypes.APPLICATION_SUBRIP
                                                controller.attachExternalSubtitle(Uri.fromFile(file), mime, activeExtSubName ?: "在线字幕")
                                            }, contentPadding = PaddingValues(horizontal = 6.dp, vertical = 2.dp)) {
                                                Text("归零", color = ReelColors.Lamp, fontSize = 11.sp)
                                            }
                                        }
                                    }
                                }
                                if (tvPeer != null) {
                                    item {
                                        OutlinedButton(onClick = {
                                            scope.launch {
                                                val payload = com.reel.core.data.sync.SubtitlePushPayload(
                                                    title = activeExtSubName ?: title,
                                                    format = activeExtSubExt,
                                                    content = activeExtSubText!!
                                                )
                                                lanSyncEngine.sendSubtitlePush(tvPeer, payload)
                                                    .onSuccess { subStatus = "已推送字幕至 ${tvPeer.deviceName}" }
                                                    .onFailure { subStatus = "推送失败：${it.message}" }
                                            }
                                        }, modifier = Modifier.fillMaxWidth()) {
                                            Text("秒推当前字幕到 ${tvPeer.deviceName}", color = ReelColors.Lamp, fontSize = 12.sp)
                                        }
                                    }
                                }
                            }
                            if (onlineSubs.isNotEmpty()) {
                                item { Text("在线搜索结果（点击挂载）", fontSize = 12.sp, color = ReelColors.Dim) }
                                itemsIndexed(onlineSubs) { _, sub ->
                                    Surface(
                                        onClick = {
                                            subStatus = "正在下载并挂载字幕…"
                                            scope.launch {
                                                val txt = subtitleSearchClient.downloadSubtitleText(sub)
                                                if (txt.isNullOrBlank()) {
                                                    subStatus = "字幕下载失败，请换一条"
                                                } else {
                                                    activeExtSubText = txt
                                                    activeExtSubName = sub.title
                                                    activeExtSubExt = if (sub.format == "vtt") "vtt" else "srt"
                                                    subOffsetMs = 0L
                                                    val f = subtitleSearchClient.writeShiftedSubtitleFile(context.cacheDir, "active_sub.$activeExtSubExt", txt, 0L)
                                                    val mime = if (activeExtSubExt == "vtt") MimeTypes.TEXT_VTT else MimeTypes.APPLICATION_SUBRIP
                                                    controller.attachExternalSubtitle(Uri.fromFile(f), mime, sub.title)
                                                    subStatus = "已挂载：${sub.title.take(18)}"
                                                }
                                            }
                                        },
                                        color = ReelColors.Ink2,
                                        shape = RoundedCornerShape(6.dp),
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Column(Modifier.padding(10.dp)) {
                                            Text(sub.title, color = ReelColors.Paper, fontSize = 12.5.sp, maxLines = 2)
                                            Text("${sub.language} · ${sub.format.uppercase()}", color = ReelColors.Lamp, fontSize = 11.sp)
                                        }
                                    }
                                }
                            }
                        }
                    } else if (drawerMode == "tools") {
                        LazyColumn(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            // Plan A: Pure source-level marquee/ad avoidance (zero screen masking)
                            item {
                                Text("画面有跑马灯或广告？", fontSize = 12.5.sp, color = ReelColors.Lamp, fontWeight = FontWeight.Medium)
                                Spacer(Modifier.height(6.dp))
                                OutlinedButton(
                                    onClick = { switchToCleanRouteFromAd() },
                                    border = androidx.compose.foundation.BorderStroke(1.dp, ReelColors.Lamp.copy(alpha = 0.55f)),
                                    shape = RoundedCornerShape(10.dp),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text("有广告 · 一键换干净源并降权", color = ReelColors.Lamp, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold)
                                }
                            }
                            // N1: Synced Skip Intro / Outro
                            item {
                                Text("跳过片头 / 片尾（双端同步）", fontSize = 12.5.sp, color = ReelColors.Lamp, fontWeight = FontWeight.Medium)
                                Spacer(Modifier.height(6.dp))
                                Text("当前：片头 ${introSkipSec}s · 片尾 ${outroSkipSec}s", fontSize = 11.5.sp, color = ReelColors.Dim)
                                Spacer(Modifier.height(6.dp))
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    OutlinedButton(onClick = {
                                        val sec = (positionMs / 1000L).toInt().coerceAtLeast(1)
                                        introSkipSec = sec
                                        scope.launch { historyDao.saveSkipConfig(com.reel.core.database.entity.SkipConfigEntity(mediaId, introSkipSec, outroSkipSec)) }
                                        Toast.makeText(context, "已设为片头结束：${sec}s", Toast.LENGTH_SHORT).show()
                                    }, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)) { Text("设片头", color = ReelColors.Paper, fontSize = 11.5.sp) }
                                    OutlinedButton(onClick = {
                                        val sec = ((durationMs - positionMs).coerceAtLeast(0L) / 1000L).toInt().coerceAtLeast(1)
                                        outroSkipSec = sec
                                        scope.launch { historyDao.saveSkipConfig(com.reel.core.database.entity.SkipConfigEntity(mediaId, introSkipSec, outroSkipSec)) }
                                        Toast.makeText(context, "已设为片尾开始：剩${sec}s", Toast.LENGTH_SHORT).show()
                                    }, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)) { Text("设片尾", color = ReelColors.Paper, fontSize = 11.5.sp) }
                                    OutlinedButton(onClick = {
                                        introSkipSec = 0; outroSkipSec = 0
                                        scope.launch { historyDao.deleteSkipConfig(mediaId) }
                                        Toast.makeText(context, "已清除跳过设置", Toast.LENGTH_SHORT).show()
                                    }, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)) { Text("清除", color = ReelColors.Dim, fontSize = 11.5.sp) }
                                }
                                Spacer(Modifier.height(6.dp))
                                @OptIn(ExperimentalLayoutApi::class)
                                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    listOf(Triple("国产剧", 90, 120), Triple("动漫", 90, 90), Triple("美韩剧", 60, 90)).forEach { (lbl, iSec, oSec) ->
                                        Surface(
                                            onClick = {
                                                introSkipSec = iSec; outroSkipSec = oSec
                                                scope.launch { historyDao.saveSkipConfig(com.reel.core.database.entity.SkipConfigEntity(mediaId, iSec, oSec)) }
                                                Toast.makeText(context, "已套用「$lbl」预设：片头${iSec}s / 片尾${oSec}s", Toast.LENGTH_SHORT).show()
                                            },
                                            color = ReelColors.Ink2,
                                            shape = RoundedCornerShape(12.dp)
                                        ) {
                                            Text("$lbl ${iSec}/${oSec}s", color = ReelColors.Dim, fontSize = 11.sp, maxLines = 1, softWrap = false, modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp))
                                        }
                                    }
                                }
                            }
                            // N2: Sleep Timer (FlowRow prevents 60m wrapping!)
                            item {
                                Text("睡前睡眠定时（最后30s音量渐弱）", fontSize = 12.5.sp, color = ReelColors.Lamp, fontWeight = FontWeight.Medium)
                                Spacer(Modifier.height(6.dp))
                                @OptIn(ExperimentalLayoutApi::class)
                                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    listOf(0 to "关", -1 to "本集", 15 to "15m", 30 to "30m", 60 to "60m").forEach { (mode, lbl) ->
                                        val selected = sleepTimerMode == mode
                                        Surface(
                                            onClick = {
                                                sleepTimerMode = mode
                                                sleepTimerEndMs = if (mode > 0) System.currentTimeMillis() + mode * 60_000L else 0L
                                                controller.setVolume(1f)
                                                Toast.makeText(context, if (mode == 0) "已关闭定时" else "已开启睡眠定时：$lbl", Toast.LENGTH_SHORT).show()
                                            },
                                            color = if (selected) ReelColors.Lamp else ReelColors.Ink2,
                                            shape = RoundedCornerShape(14.dp)
                                        ) {
                                            Text(lbl, color = if (selected) ReelColors.LampInk else ReelColors.Paper, fontSize = 12.sp, maxLines = 1, softWrap = false, modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp))
                                        }
                                    }
                                }
                            }
                            // N3: Night mode & Voice enhance
                            item {
                                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                                    Column {
                                        Text("深夜防炸耳（动态压限）", color = ReelColors.Paper, fontSize = 13.sp)
                                        Text("压低爆炸配乐，对白更稳", color = ReelColors.Dim, fontSize = 11.sp)
                                    }
                                    Switch(checked = nightModeEnabled, onCheckedChange = {
                                        nightModeEnabled = it
                                        controller.setNightMode(it)
                                        scope.launch { prefs.setNightModeEnabled(it) }
                                    })
                                }
                            }
                            item {
                                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                                    Column {
                                        Text("人声增强", color = ReelColors.Paper, fontSize = 13.sp)
                                        Text("增强人物对白清晰度", color = ReelColors.Dim, fontSize = 11.sp)
                                    }
                                    Switch(checked = voiceEnhanceEnabled, onCheckedChange = {
                                        voiceEnhanceEnabled = it
                                        controller.setVoiceEnhance(it)
                                        scope.launch { prefs.setPhoneVoiceEnhanceEnabled(it) }
                                    })
                                }
                            }
                            // N4: Background Audio ("熄屏听剧")
                            item {
                                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                                    Column {
                                        Text("熄屏纯音频听剧", color = ReelColors.Paper, fontSize = 13.sp)
                                        Text("切后台/锁屏继续播放声音", color = ReelColors.Dim, fontSize = 11.sp)
                                    }
                                    Switch(checked = bgAudioEnabled, onCheckedChange = {
                                        bgAudioEnabled = it
                                        onBgAudioChanged(it, title, activeEpName)
                                    })
                                }
                            }
                        }
                    } else if (drawerMode == "cast") {
                        val syncState by lanSyncEngine.uiState.collectAsState()
                        val familyPeers = syncState.trustedPeers
                        if (dlnaStatus != null) {
                            Text(dlnaStatus!!, fontSize = 12.5.sp, color = ReelColors.Lamp, modifier = Modifier.padding(bottom = 10.dp))
                        }
                        if (familyPeers.isNotEmpty()) {
                            Text(
                                text = "掌灯家庭接力（TV / Pad 原生续播）",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = ReelColors.Lamp,
                                modifier = Modifier.padding(bottom = 8.dp)
                            )
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                familyPeers.forEach { peer ->
                                    Surface(
                                        onClick = {
                                            dlnaStatus = "正在接力至 ${peer.deviceName}…"
                                            scope.launch {
                                                val curRoute = currentRoutes.getOrNull(activeRouteIdx)
                                                val req = com.reel.core.data.sync.HandoffPlayRequest(
                                                    mediaId = mediaId,
                                                    title = title,
                                                    posterUrl = posterUrl,
                                                    backdropUrl = backdropUrl,
                                                    siteKey = curRoute?.siteKey ?: activeSiteKey,
                                                    siteName = curRoute?.siteName ?: siteName,
                                                    routeFlag = curRoute?.flag ?: activeFlag,
                                                    vodId = curRoute?.vodId ?: vodId,
                                                    rawPlayUrl = activeUrl,
                                                    episodeIndex = activeEpIndex,
                                                    episodeName = activeEpName,
                                                    positionMs = positionMs,
                                                    durationMs = durationMs
                                                )
                                                lanSyncEngine.sendHandoff(peer, req)
                                                    .onSuccess {
                                                        controller.exoPlayer?.pause()
                                                        isPlaying = false
                                                        dlnaStatus = "已接力到 ${peer.deviceName} 续播"
                                                    }
                                                    .onFailure { err ->
                                                        dlnaStatus = "接力失败：${err.message ?: "请确认对方已打开掌灯"}"
                                                    }
                                            }
                                        },
                                        color = ReelColors.Ink2,
                                        shape = RoundedCornerShape(8.dp),
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Column(Modifier.padding(12.dp)) {
                                            Text(peer.deviceName, fontSize = 14.sp, color = ReelColors.Paper, fontWeight = FontWeight.Medium)
                                            Text("原生续播 · 手机锁屏不断", fontSize = 11.sp, color = ReelColors.Dim)
                                        }
                                    }
                                }
                            }
                            Spacer(Modifier.height(14.dp))
                            Text(
                                text = "DLNA 客厅投屏",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = ReelColors.Dim,
                                modifier = Modifier.padding(bottom = 8.dp)
                            )
                        }
                        if (dlnaSearching) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                CircularProgressIndicator(color = ReelColors.Lamp, strokeWidth = 2.dp, modifier = Modifier.size(16.dp))
                                Text("正在搜索同一 Wi-Fi 下的电视/盒子…", fontSize = 12.5.sp, color = ReelColors.Dim)
                            }
                        } else if (dlnaDevices.isEmpty()) {
                            Text("未发现可投屏设备，请确认手机与电视连接同一 Wi-Fi 且电视已开启投屏接收。", fontSize = 12.5.sp, color = ReelColors.Dim, lineHeight = 19.sp)
                            Spacer(Modifier.height(12.dp))
                            OutlinedButton(
                                onClick = {
                                    dlnaSearching = true
                                    scope.launch {
                                        dlnaDevices = runCatching { dlnaCaster.discoverDevices() }.getOrDefault(emptyList())
                                        dlnaSearching = false
                                    }
                                },
                                shape = RoundedCornerShape(18.dp)
                            ) { Text("重新搜索", color = ReelColors.Paper) }
                        } else {
                            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                itemsIndexed(dlnaDevices) { _, dev ->
                                    Surface(
                                        onClick = {
                                            if (!resolvedStreamUrl.startsWith("http", ignoreCase = true)) {
                                                dlnaStatus = "当前视频未解析为网络直链，暂不支持投屏"
                                                return@Surface
                                            }
                                            dlnaStatus = "正在投屏至 ${dev.friendlyName}…"
                                            scope.launch {
                                                val ok = dlnaCaster.cast(dev.controlUrl, resolvedStreamUrl, title)
                                                dlnaStatus = if (ok) "已投屏至 ${dev.friendlyName}" else "投屏失败，请重试"
                                            }
                                        },
                                        color = ReelColors.Ink2,
                                        shape = RoundedCornerShape(8.dp),
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Text(
                                            text = dev.friendlyName,
                                            fontSize = 14.sp,
                                            color = ReelColors.Paper,
                                            modifier = Modifier.padding(14.dp)
                                        )
                                    }
                                }
                            }
                        }
                    } else {
                    LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        if (drawerMode == "route") {
                            item {
                                OutlinedButton(
                                    onClick = { switchToCleanRouteFromAd() },
                                    border = androidx.compose.foundation.BorderStroke(1.dp, ReelColors.Lamp.copy(alpha = 0.55f)),
                                    shape = RoundedCornerShape(8.dp),
                                    modifier = Modifier.fillMaxWidth().padding(bottom = 6.dp)
                                ) {
                                    Text("当前源有广告？一键换干净源", color = ReelColors.Lamp, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold)
                                }
                            }
                            itemsIndexed(currentRoutes) { idx, r ->
                                val selected = idx == activeRouteIdx
                                val isAdSite = r.siteKey in adPenalizedSites
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .background(
                                            if (selected) ReelColors.Lamp.copy(alpha = 0.12f) else Color.Transparent,
                                            RoundedCornerShape(4.dp)
                                        )
                                        .clickable {
                                            saveProgressNow()
                                            activeRouteIdx = idx
                                            activeSiteKey = r.siteKey
                                            activeFlag = r.flag
                                            val targetIdx = com.reel.core.model.EpisodeMatcher.resolveResumeIndex(
                                                r.episodes, activeEpName, activeEpIndex
                                            ).coerceAtLeast(0)
                                            val ep = r.episodes.getOrNull(targetIdx) ?: r.episodes.firstOrNull()
                                            if (ep != null) {
                                                activeEpIndex = targetIdx
                                                activeEpName = ep.name
                                                activeUrl = ep.playUrl
                                            }
                                            drawerMode = null
                                        }
                                        .padding(12.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text(
                                        text = if (isAdSite) "${r.siteName} · 含广告" else r.siteName,
                                        color = when {
                                            selected -> ReelColors.Lamp
                                            isAdSite -> ReelColors.Faint
                                            else -> ReelColors.Dim
                                        },
                                        fontSize = 14.sp
                                    )
                                    r.latencyMs?.let { Text("${it}ms", color = ReelColors.Faint, fontSize = 12.sp) }
                                }
                            }
                        } else {
                            val eps: List<Episode> = currentRoutes.getOrNull(activeRouteIdx)?.episodes.orEmpty()
                            val useChunk = eps.size > 24
                            val chunkCount = if (useChunk) (eps.size + 19) / 20 else 1
                            val safeDrawerChunk = if (useChunk) drawerEpChunk.coerceIn(0, (chunkCount - 1).coerceAtLeast(0)) else 0
                            if (useChunk) {
                                item(key = "ep_drawer_chunks") {
                                    androidx.compose.foundation.lazy.LazyRow(
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                        modifier = Modifier.padding(bottom = 8.dp)
                                    ) {
                                        items(chunkCount) { cIdx ->
                                            val from = cIdx * 20 + 1
                                            val to = ((cIdx + 1) * 20).coerceAtMost(eps.size)
                                            val sel = cIdx == safeDrawerChunk
                                            Text(
                                                text = "$from-$to",
                                                fontSize = 11.5.sp,
                                                fontWeight = if (sel) FontWeight.Bold else FontWeight.Normal,
                                                color = if (sel) ReelColors.LampInk else ReelColors.Paper,
                                                modifier = Modifier
                                                    .background(if (sel) ReelColors.Lamp else ReelColors.Ink3, RoundedCornerShape(4.dp))
                                                    .clickable { drawerEpChunk = cIdx }
                                                    .padding(horizontal = 8.dp, vertical = 4.dp)
                                            )
                                        }
                                    }
                                }
                            }
                            val startOffset = if (useChunk) safeDrawerChunk * 20 else 0
                            val displayedEps = if (useChunk) eps.subList(startOffset, (startOffset + 20).coerceAtMost(eps.size)) else eps
                            itemsIndexed(displayedEps) { localIdx, ep ->
                                val listIdx = startOffset + localIdx
                                val selected = listIdx == activeEpIndex
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .background(
                                            if (selected) ReelColors.Lamp.copy(alpha = 0.12f) else Color.Transparent,
                                            RoundedCornerShape(4.dp)
                                        )
                                        .clickable {
                                            saveProgressNow()
                                            activeEpIndex = listIdx
                                            activeEpName = ep.name
                                            positionMs = 0L
                                            activeUrl = ep.playUrl
                                            drawerMode = null
                                        }
                                        .padding(12.dp)
                                ) {
                                    Text(ep.name, color = if (selected) ReelColors.Lamp else ReelColors.Dim, fontSize = 14.sp)
                                }
                            }
                        }
                    }
                    }
                }
            }
        }

        // N5: Clean Screenshot & Lamplit Film Postcard Dialog
        capturedBitmap?.let { bmp ->
            AlertDialog(
                onDismissRequest = { capturedBitmap = null },
                containerColor = ReelColors.Ink2,
                title = { Text("保存纯净截图", fontFamily = FontFamily.Serif, color = ReelColors.Paper) },
                text = { Text("可直接保存无 UI 原图，或生成带片名、时间码与暖琥珀边框的「掌灯胶片明信片」。", color = ReelColors.BodyText, fontSize = 13.5.sp) },
                dismissButton = {
                    TextButton(onClick = {
                        val ok = PlayerExtrasHelper.saveBitmapToGallery(context, bmp, "lamplit_frame")
                        Toast.makeText(context, if (ok) "已保存原图至相册 Lamplit 目录" else "保存失败", Toast.LENGTH_SHORT).show()
                        capturedBitmap = null
                    }) { Text("保存原图", color = ReelColors.Paper) }
                },
                confirmButton = {
                    Button(
                        onClick = {
                            val card = PlayerExtrasHelper.renderFilmPostcard(bmp, title, activeEpName, formatTime(positionMs))
                            val ok = PlayerExtrasHelper.saveBitmapToGallery(context, card, "lamplit_postcard")
                            Toast.makeText(context, if (ok) "已生成胶片明信片并保存至相册" else "保存失败", Toast.LENGTH_SHORT).show()
                            capturedBitmap = null
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = ReelColors.Lamp, contentColor = ReelColors.LampInk)
                    ) { Text("胶片明信片", fontWeight = FontWeight.Bold) }
                }
            )
        }

        // Mobile-data playback warning & Wi-Fi -> Cellular switch pause dialog
        cellularPromptMode?.let { mode ->
            val isSwitched = mode == "switched"
            val remainMs = if (durationMs > 0L) (durationMs - positionMs).coerceAtLeast(0L) else 0L
            val trafficMsg = formatConciseCellularMessage(
                isSwitched = isSwitched,
                durationMs = durationMs,
                remainMs = if (isSwitched) remainMs else durationMs
            )
            AlertDialog(
                onDismissRequest = {
                    if (isSwitched) cellularPromptMode = null else onBack()
                },
                containerColor = ReelColors.Ink2,
                title = {
                    Text(
                        text = if (isSwitched) "已切换至移动数据" else "正在使用移动数据",
                        fontFamily = FontFamily.Serif,
                        fontWeight = FontWeight.Bold,
                        color = ReelColors.Paper
                    )
                },
                text = {
                    Text(
                        text = trafficMsg,
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.Medium,
                        color = ReelColors.Lamp,
                        lineHeight = 20.sp
                    )
                },
                confirmButton = {
                    TextButton(onClick = {
                        cellularAllowed = true
                        cellularPromptMode = null
                        if (isSwitched) {
                            controller.exoPlayer?.play()
                            isPlaying = true
                        }
                    }) {
                        Text("继续播放", color = ReelColors.Lamp, fontWeight = FontWeight.Bold)
                    }
                },
                dismissButton = {
                    TextButton(onClick = {
                        cellularPromptMode = null
                        if (!isSwitched) onBack()
                    }) {
                        Text(if (isSwitched) "保持暂停" else "暂不播放", color = ReelColors.Dim)
                    }
                }
            )
        }
    }
}

private fun isWifiConnected(context: Context): Boolean {
    val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return false
    val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return false
    return caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
        caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
}

private fun isCellularOnlyConnected(context: Context): Boolean {
    val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return false
    val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return false
    return caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) &&
        !caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) &&
        !caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
}

private fun describeCurrentNetwork(context: Context): String {
    val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return "未知网络"
    val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return "无网络连接"
    return when {
        caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "Wi-Fi"
        caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "移动数据（流量）"
        caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "有线网络"
        else -> "其他网络"
    }
}

private fun formatConciseCellularMessage(isSwitched: Boolean, durationMs: Long, remainMs: Long): String {
    val effectiveMs = if (remainMs > 0L) remainMs else durationMs
    if (effectiveMs <= 0L) {
        return if (isSwitched) "已暂停播放，高清约消耗 0.9 – 1.3 GB / 小时" else "高清预计消耗约 0.9 – 1.3 GB / 小时"
    }
    val minutes = (effectiveMs / 60_000.0).coerceAtLeast(1.0)
    val lowMb = (minutes * 14.0).toInt().coerceAtLeast(10)
    val highMb = (minutes * 22.0).toInt().coerceAtLeast(lowMb + 10)
    fun fmt(mb: Int): String = if (mb >= 1024) "%.1f GB".format(mb / 1024.0) else "$mb MB"
    val range = "${fmt(lowMb)} – ${fmt(highMb)}"
    return if (isSwitched) "已暂停播放，剩余约消耗 $range 流量" else "本片预计消耗约 $range 流量"
}

private fun formatTime(ms: Long): String {
    val totalSec = (ms / 1000L).coerceAtLeast(0L)
    val h = totalSec / 3600
    val m = (totalSec % 3600) / 60
    val s = totalSec % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%02d:%02d".format(m, s)
}
