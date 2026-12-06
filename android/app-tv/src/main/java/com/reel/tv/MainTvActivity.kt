package com.reel.tv

import android.os.Bundle
import android.view.KeyEvent
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.LocalContext
import com.reel.core.database.prefs.ReelPreferences
import com.reel.core.designsystem.theme.ReelColors
import com.reel.core.designsystem.theme.ReelTheme
import com.reel.tv.player.TvVodPlayerActivity
import com.reel.tv.ui.components.TvDestination
import com.reel.tv.ui.components.TvNavRail
import com.reel.tv.ui.detail.TvDetailScreen
import com.reel.tv.ui.follows.TvFollowsScreen
import com.reel.tv.ui.home.TvHomeScreen
import com.reel.tv.ui.library.TvLibraryScreen
import com.reel.tv.ui.live.TvLiveScreen
import com.reel.tv.ui.search.TvSearchScreen
import com.reel.tv.ui.settings.TvSettingsScreen
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.flow.first
import javax.inject.Inject

@AndroidEntryPoint
class MainTvActivity : ComponentActivity() {

    @Inject lateinit var prefs: ReelPreferences

    private var activeScreenKeyHandler: ((KeyEvent) -> Boolean)? = null
    private var globalBackHandler: (() -> Boolean)? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            ReelTheme {
                TvAppRoot(
                    prefs = prefs,
                    registerScreenKeyHandler = { activeScreenKeyHandler = it },
                    registerGlobalBackHandler = { globalBackHandler = it },
                    onExitApp = { finish() }
                )
            }
        }
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (activeScreenKeyHandler?.invoke(event) == true) return true
        if (event.action == KeyEvent.ACTION_DOWN && event.keyCode == KeyEvent.KEYCODE_BACK) {
            if (globalBackHandler?.invoke() == true) return true
        }
        return super.dispatchKeyEvent(event)
    }
}

@Composable
private fun TvAppRoot(
    prefs: ReelPreferences,
    registerScreenKeyHandler: (((KeyEvent) -> Boolean)?) -> Unit,
    registerGlobalBackHandler: (() -> Boolean) -> Unit,
    onExitApp: () -> Unit
) {
    val context = LocalContext.current
    var destination by remember { mutableStateOf(TvDestination.HOME) }
    var detailMediaId by remember { mutableStateOf<String?>(null) }
    var lastBackPressMs by remember { mutableLongStateOf(0L) }
    val railFocusRequester = remember { FocusRequester() }

    LaunchedEffect(Unit) {
        if (prefs.launchDirectlyToLive.first()) {
            destination = TvDestination.LIVE
        }
    }

    LaunchedEffect(destination, detailMediaId) {
        registerGlobalBackHandler {
            if (detailMediaId != null) {
                detailMediaId = null
                true
            } else if (destination != TvDestination.HOME) {
                destination = TvDestination.HOME
                runCatching { railFocusRequester.requestFocus() }
                true
            } else {
                val now = System.currentTimeMillis()
                if (now - lastBackPressMs < 2_000L) {
                    onExitApp()
                } else {
                    lastBackPressMs = now
                    runCatching { railFocusRequester.requestFocus() }
                    Toast.makeText(context, "再按一次返回退出掌灯", Toast.LENGTH_SHORT).show()
                }
                true
            }
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(ReelColors.Ink)
    ) {
        when {
            detailMediaId != null -> {
                TvDetailScreen(
                    mediaId = detailMediaId!!,
                    onPlayEpisode = { mediaId, routeIdx, epIdx ->
                        context.startActivity(TvVodPlayerActivity.createIntent(context, mediaId, routeIdx, epIdx))
                    },
                    onBack = { detailMediaId = null }
                )
            }
            destination == TvDestination.LIVE -> {
                TvLiveScreen(
                    registerKeyHandler = registerScreenKeyHandler,
                    onExitLive = { destination = TvDestination.HOME }
                )
            }
            else -> {
                Row(modifier = Modifier.fillMaxSize()) {
                    TvNavRail(
                        selected = destination,
                        onSelect = { destination = it },
                        railFocusRequester = railFocusRequester
                    )
                    Box(modifier = Modifier.weight(1f)) {
                        when (destination) {
                            TvDestination.HOME -> TvHomeScreen(
                                onOpenDetail = { detailMediaId = it },
                                onResumePlay = { hist ->
                                    context.startActivity(
                                        TvVodPlayerActivity.createIntent(
                                            context,
                                            hist.mediaId,
                                            0,
                                            hist.episodeIndex ?: 0
                                        )
                                    )
                                },
                                onOpenLive = { destination = TvDestination.LIVE }
                            )
                            TvDestination.SEARCH -> TvSearchScreen(
                                onOpenDetail = { detailMediaId = it }
                            )
                            TvDestination.LIBRARY -> TvLibraryScreen(
                                onOpenDetail = { detailMediaId = it }
                            )
                            TvDestination.FOLLOWS -> TvFollowsScreen(
                                onOpenDetail = { detailMediaId = it },
                                onResumePlay = { hist ->
                                    context.startActivity(
                                        TvVodPlayerActivity.createIntent(
                                            context,
                                            hist.mediaId,
                                            0,
                                            hist.episodeIndex ?: 0
                                        )
                                    )
                                }
                            )
                            TvDestination.SETTINGS -> TvSettingsScreen()
                            TvDestination.LIVE -> Unit
                        }
                    }
                }
            }
        }
    }
}
