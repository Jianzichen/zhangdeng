package com.reel.phone

import android.content.Intent
import android.content.pm.ActivityInfo
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.ui.Alignment
import kotlinx.coroutines.flow.drop
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import kotlinx.coroutines.launch
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import com.reel.core.data.MediaRepository
import com.reel.core.data.sync.LanSyncEngine
import com.reel.core.data.sync.SyncDeviceType
import com.reel.core.designsystem.theme.ReelColors
import com.reel.core.designsystem.theme.ReelTheme
import com.reel.core.model.WatchHistory
import com.reel.core.source.spider.SpiderOverlaySilencer
import com.reel.phone.navigation.ReelNavHost
import com.reel.phone.player.PlayerActivity
import com.reel.phone.share.SharedSourceBundleEntry
import com.reel.phone.share.SourceShareHelper
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.ui.text.style.TextOverflow
import com.reel.phone.ui.me.FamilySyncGlobalBanner
import com.reel.phone.update.AppUpdateChecker
import com.reel.phone.update.AppUpdateInfo
import android.widget.Toast
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject

@AndroidEntryPoint
class MainActivity : ComponentActivity() {
    @Inject
    lateinit var updateChecker: AppUpdateChecker

    @Inject
    lateinit var lanSyncEngine: LanSyncEngine

    @Inject
    lateinit var repository: MediaRepository

    private fun currentSyncDeviceType(): SyncDeviceType =
        if (resources.configuration.smallestScreenWidthDp >= 600) SyncDeviceType.TABLET else SyncDeviceType.PHONE

    private fun syncPhonePortraitPolicy() {
        val isLargeScreen = resources.configuration.smallestScreenWidthDp >= 600
        requestedOrientation = if (isLargeScreen) {
            ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        } else {
            ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        }
    }

    override fun onStart() {
        super.onStart()
        lanSyncEngine.start(currentSyncDeviceType())
    }

    override fun onResume() {
        super.onResume()
        syncPhonePortraitPolicy()
        lanSyncEngine.requestSilentSync()
        updateChecker.tryResumePendingInstall(this)
    }

    override fun onDestroy() {
        super.onDestroy()
        if (isFinishing) {
            lanSyncEngine.stop()
        }
    }

    private sealed interface PendingSharedImport {
        data class Url(val name: String, val url: String) : PendingSharedImport
        data class LocalJson(val name: String, val rawJson: String) : PendingSharedImport
        data class Bundle(val entries: List<SharedSourceBundleEntry>) : PendingSharedImport
    }

    private val pendingSharedImport = mutableStateOf<PendingSharedImport?>(null)
    private val pendingWidgetAction = mutableStateOf<Pair<String, String?>?>(null)

    private fun handleWidgetActionIntent(intent: Intent?) {
        if (intent == null) return
        val action = intent.getStringExtra(com.reel.phone.widget.ContinueWatchingWidgetProvider.EXTRA_WIDGET_ACTION)
            ?.takeIf { it.isNotBlank() } ?: return
        val mediaId = intent.getStringExtra(com.reel.phone.widget.ContinueWatchingWidgetProvider.EXTRA_WIDGET_MEDIA_ID)
        intent.removeExtra(com.reel.phone.widget.ContinueWatchingWidgetProvider.EXTRA_WIDGET_ACTION)
        intent.removeExtra(com.reel.phone.widget.ContinueWatchingWidgetProvider.EXTRA_WIDGET_MEDIA_ID)
        pendingWidgetAction.value = action to mediaId
    }

    private fun handleIncomingShareIntent(intent: Intent?) {
        if (intent == null || intent.action != Intent.ACTION_VIEW) return
        val data = intent.data ?: return
        val scheme = data.scheme.orEmpty().lowercase()
        if (scheme == SourceShareHelper.DEEP_LINK_SCHEME) {
            val rawUri = data.toString()
            val bundle = SourceShareHelper.parseBundleDeepLinkUri(rawUri)
            if (bundle != null) {
                pendingSharedImport.value = PendingSharedImport.Bundle(bundle)
                intent.data = null
                return
            }
            val parsed = SourceShareHelper.parseDeepLinkUri(rawUri)
            if (parsed != null) {
                pendingSharedImport.value = PendingSharedImport.Url(parsed.name, parsed.url)
                intent.data = null
            }
        } else if (scheme == "content" || scheme == "file") {
            val raw = runCatching {
                contentResolver.openInputStream(data)?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            }.getOrDefault("").trim()
            val bundle = SourceShareHelper.parseSharedBundleJson(raw)
            if (bundle != null) {
                pendingSharedImport.value = PendingSharedImport.Bundle(bundle)
                intent.data = null
                return
            }
            if (raw.startsWith("{") && (raw.contains("\"sites\"") || raw.contains("\"urls\""))) {
                val fileName = data.lastPathSegment?.substringAfterLast('/')
                    ?.removeSuffix(".json")
                    ?.ifBlank { "好友分享源" } ?: "好友分享源"
                pendingSharedImport.value = PendingSharedImport.LocalJson(fileName, raw)
                intent.data = null
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingShareIntent(intent)
        handleWidgetActionIntent(intent)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        handleIncomingShareIntent(intent)
        handleWidgetActionIntent(intent)
        syncPhonePortraitPolicy()
        // Always force dark transparent system bars regardless of device light/dark mode
        // Prevents Huawei/HarmonyOS, Xiaomi/HyperOS, OPPO, Vivo from drawing a white bottom bar
        // or rendering black status-bar icons on our dark #16130F theme.
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT)
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            window.isNavigationBarContrastEnforced = false
            @Suppress("DEPRECATION")
            window.isStatusBarContrastEnforced = false
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            window.attributes = window.attributes.apply {
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
        WindowCompat.getInsetsController(window, window.decorView).apply {
            isAppearanceLightStatusBars = false
            isAppearanceLightNavigationBars = false
        }
        setContent {
            ReelTheme {
                val updateState by updateChecker.updateState.collectAsState()
                val pendingInvite by lanSyncEngine.pendingIncomingInvite.collectAsState()
                val syncBanner by lanSyncEngine.syncBannerEvent.collectAsState()

                // Auto-refresh Home right after receiving newly synced sources from a family peer
                LaunchedEffect(Unit) {
                    lanSyncEngine.sourcesChangedTick.drop(1).collect {
                        repository.onSourcesSyncedFromPeer(BuildConfig.TMDB_API_KEY)
                    }
                }
                val updateScope = rememberCoroutineScope()

                // Silent startup update check (reused globally across Settings with 1-tap open)
                LaunchedEffect(Unit) {
                    updateChecker.checkInBackground(this@MainActivity, BuildConfig.VERSION_NAME, userInitiated = false)
                }

                // Receive LAN playback handoff from another family device (Phone / Pad / TV)
                LaunchedEffect(Unit) {
                    lanSyncEngine.incomingHandoff.collect { req ->
                        repository.saveWatchProgress(
                            WatchHistory(
                                mediaId = req.mediaId,
                                title = req.title,
                                posterUrl = req.posterUrl,
                                backdropUrl = req.backdropUrl,
                                siteKey = req.siteKey,
                                siteName = req.siteName,
                                vodId = req.vodId,
                                episodeIndex = req.episodeIndex,
                                episodeName = req.episodeName,
                                positionMs = req.positionMs,
                                durationMs = req.durationMs,
                                updatedAt = System.currentTimeMillis()
                            )
                        )
                        val media = repository.getMediaById(req.mediaId)
                        val route = media?.routes?.firstOrNull { it.siteKey == req.siteKey }
                            ?: media?.routes?.firstOrNull()
                        val epIdx = route?.let {
                            com.reel.core.model.EpisodeMatcher.resolveResumeIndex(it.episodes, req.episodeName, req.episodeIndex)
                        } ?: req.episodeIndex.coerceAtLeast(0)
                        val ep = route?.episodes?.getOrNull(epIdx)
                        if (route != null && ep != null && ep.playUrl.isNotBlank()) {
                            Toast.makeText(
                                this@MainActivity,
                                "已接力播放：${req.title}（来自 ${req.fromDeviceName}）",
                                Toast.LENGTH_SHORT
                            ).show()
                            PlayerActivity.launch(
                                context = this@MainActivity,
                                mediaId = req.mediaId,
                                title = req.title,
                                playUrl = ep.playUrl,
                                episodeName = ep.name,
                                episodeIndex = epIdx,
                                siteKey = route.siteKey,
                                siteName = route.siteName,
                                routeFlag = route.flag,
                                vodId = route.vodId,
                                startPositionMs = req.positionMs,
                                posterUrl = req.posterUrl?.takeIf { it.isNotBlank() } ?: media?.posterUrl,
                                backdropUrl = req.backdropUrl?.takeIf { it.isNotBlank() } ?: media?.backdropUrl
                            )
                        } else {
                            Toast.makeText(
                                this@MainActivity,
                                "收到 ${req.fromDeviceName} 接力：《${req.title}》，已置顶到继续观看",
                                Toast.LENGTH_LONG
                            ).show()
                        }
                    }
                }

                Box(Modifier.fillMaxSize()) {
                    ReelNavHost(
                        widgetAction = pendingWidgetAction.value,
                        onConsumeWidgetAction = { pendingWidgetAction.value = null }
                    )
                    FamilySyncGlobalBanner(
                        event = syncBanner,
                        onDismiss = lanSyncEngine::dismissSyncBanner,
                        modifier = Modifier.align(Alignment.TopCenter)
                    )
                    if (updateState.isBackgroundDownloading && updateState.downloadProgress != null && updateState.availableUpdate != null) {
                        com.reel.phone.update.BackgroundUpdateBanner(
                            version = updateState.availableUpdate!!.latestVersion,
                            progress = updateState.downloadProgress,
                            onClick = updateChecker::openUpdateSheet,
                            modifier = Modifier.align(Alignment.TopCenter)
                        )
                    }
                }

                pendingSharedImport.value?.let { shared ->
                    if (shared is PendingSharedImport.Bundle) {
                        var selectedIndices by remember(shared) { mutableStateOf(shared.entries.indices.toSet()) }
                        AlertDialog(
                            onDismissRequest = { pendingSharedImport.value = null },
                            containerColor = ReelColors.Ink2,
                            title = {
                                Text(
                                    text = "收到 ${shared.entries.size} 个好友分享源",
                                    fontFamily = FontFamily.Serif,
                                    fontWeight = FontWeight.Bold,
                                    color = ReelColors.Paper
                                )
                            },
                            text = {
                                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Text(
                                        "勾选要导入的影视源，确认后将一键导入并自动刷新首页：",
                                        color = ReelColors.Dim,
                                        fontSize = 12.sp
                                    )
                                    LazyColumn(modifier = Modifier.heightIn(max = 260.dp)) {
                                        itemsIndexed(shared.entries) { idx, item ->
                                            val checked = idx in selectedIndices
                                            Row(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .clickable {
                                                        selectedIndices = if (checked) selectedIndices - idx else selectedIndices + idx
                                                    },
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                Checkbox(
                                                    checked = checked,
                                                    onCheckedChange = { on ->
                                                        selectedIndices = if (on) selectedIndices + idx else selectedIndices - idx
                                                    },
                                                    colors = CheckboxDefaults.colors(
                                                        checkedColor = ReelColors.Lamp,
                                                        checkmarkColor = ReelColors.LampInk
                                                    )
                                                )
                                                Column(Modifier.weight(1f)) {
                                                    Text(item.name, color = ReelColors.Paper, fontSize = 13.5.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                                    Text(
                                                        text = if (item.rawJson.isNotBlank()) "本地 JSON 配置" else item.url,
                                                        color = ReelColors.Dim,
                                                        fontSize = 11.sp,
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis
                                                    )
                                                }
                                            }
                                        }
                                    }
                                    Text(
                                        "请确认来源可信后再导入（Type 3 爬虫源加载前会自动校验 MD5）。",
                                        color = ReelColors.Faint,
                                        fontSize = 11.sp,
                                        lineHeight = 16.sp
                                    )
                                }
                            },
                            confirmButton = {
                                TextButton(
                                    enabled = selectedIndices.isNotEmpty(),
                                    onClick = {
                                        val picked = shared.entries.filterIndexed { i, _ -> i in selectedIndices }
                                        pendingSharedImport.value = null
                                        updateScope.launch {
                                            var ok = 0
                                            var fail = 0
                                            picked.forEach { entry ->
                                                val res = runCatching {
                                                    if (entry.rawJson.isNotBlank()) {
                                                        repository.importConfigFromJson(entry.rawJson, entry.url.ifBlank { "share://${entry.name}" }, entry.name)
                                                    } else {
                                                        repository.importConfigFromUrl(entry.url, entry.name)
                                                    }
                                                }
                                                if (res.isSuccess) ok++ else fail++
                                            }
                                            if (ok > 0) {
                                                repository.acceptSpiderWarning()
                                                repository.launchHomeRefreshInBackground(BuildConfig.TMDB_API_KEY, forceRestart = true)
                                            }
                                            val msg = if (fail > 0) "已导入 $ok 个影视源，$fail 个导入失败" else "已批量导入全部 $ok 个影视源并刷新首页"
                                            Toast.makeText(this@MainActivity, msg, Toast.LENGTH_LONG).show()
                                        }
                                    }
                                ) {
                                    Text("一键导入 ${selectedIndices.size} 个", color = ReelColors.Lamp, fontWeight = FontWeight.Bold)
                                }
                            },
                            dismissButton = {
                                TextButton(onClick = { pendingSharedImport.value = null }) {
                                    Text("取消", color = ReelColors.Dim)
                                }
                            }
                        )
                    } else {
                        val displayName = when (shared) {
                            is PendingSharedImport.Url -> shared.name
                            is PendingSharedImport.LocalJson -> shared.name
                            is PendingSharedImport.Bundle -> ""
                        }
                        val detailText = when (shared) {
                            is PendingSharedImport.Url -> "地址：${shared.url}"
                            is PendingSharedImport.LocalJson -> "本地 JSON 配置文件（${shared.rawJson.length} 字符）"
                            is PendingSharedImport.Bundle -> ""
                        }
                        AlertDialog(
                            onDismissRequest = { pendingSharedImport.value = null },
                            containerColor = ReelColors.Ink2,
                            title = {
                                Text(
                                    text = "收到朋友分享的影视源",
                                    fontFamily = FontFamily.Serif,
                                    fontWeight = FontWeight.Bold,
                                    color = ReelColors.Paper
                                )
                            },
                            text = {
                                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Text(displayName, color = ReelColors.Lamp, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                                    Text(detailText, color = ReelColors.BodyText, fontSize = 12.5.sp, lineHeight = 18.sp)
                                    Text(
                                        "请确认来源可信后再导入（Type 3 爬虫源加载前会自动校验 MD5）。",
                                        color = ReelColors.Dim,
                                        fontSize = 11.5.sp,
                                        lineHeight = 17.sp
                                    )
                                }
                            },
                            confirmButton = {
                                TextButton(
                                    onClick = {
                                        pendingSharedImport.value = null
                                        updateScope.launch {
                                            runCatching {
                                                when (shared) {
                                                    is PendingSharedImport.Url -> repository.importConfigFromUrl(shared.url, shared.name)
                                                    is PendingSharedImport.LocalJson -> repository.importConfigFromJson(shared.rawJson, "share://${shared.name}", shared.name)
                                                    is PendingSharedImport.Bundle -> Unit
                                                }
                                                repository.acceptSpiderWarning()
                                                repository.launchHomeRefreshInBackground(BuildConfig.TMDB_API_KEY, forceRestart = true)
                                            }.onSuccess {
                                                Toast.makeText(this@MainActivity, "已导入影视源「$displayName」并刷新首页", Toast.LENGTH_LONG).show()
                                            }.onFailure { err ->
                                                Toast.makeText(this@MainActivity, "导入失败：${err.message ?: "请检查源格式"}", Toast.LENGTH_LONG).show()
                                            }
                                        }
                                    }
                                ) {
                                    Text("一键导入并启用", color = ReelColors.Lamp, fontWeight = FontWeight.Bold)
                                }
                            },
                            dismissButton = {
                                TextButton(onClick = { pendingSharedImport.value = null }) {
                                    Text("取消", color = ReelColors.Dim)
                                }
                            }
                        )
                    }
                }

                pendingInvite?.let { invite ->
                    AlertDialog(
                        onDismissRequest = { lanSyncEngine.consumeIncomingInvite() },
                        containerColor = ReelColors.Ink2,
                        title = {
                            Text(
                                text = "收到家庭同步组邀请",
                                fontFamily = FontFamily.Serif,
                                fontWeight = FontWeight.Bold,
                                color = ReelColors.Paper
                            )
                        },
                        text = {
                            Text(
                                text = "「${invite.fromDeviceName}」邀请本机加入家庭同步组（家庭码 ${invite.familyId}）。同意后将在同 Wi-Fi 下自动双向同步继续观看、追剧与影视源。",
                                color = ReelColors.BodyText,
                                fontSize = 13.5.sp,
                                lineHeight = 20.sp
                            )
                        },
                        confirmButton = {
                            TextButton(
                                onClick = {
                                    lanSyncEngine.consumeIncomingInvite()
                                    updateScope.launch {
                                        lanSyncEngine.acceptIncomingInvite(invite)
                                            .onSuccess { summary ->
                                                Toast.makeText(
                                                    this@MainActivity,
                                                    if (summary.totalChanges > 0) "已加入家庭组并同步 ${summary.totalChanges} 项数据" else "已加入家庭组 ${invite.familyId}",
                                                    Toast.LENGTH_LONG
                                                ).show()
                                            }
                                            .onFailure { err ->
                                                Toast.makeText(
                                                    this@MainActivity,
                                                    "加入失败：${err.message ?: "网络异常"}",
                                                    Toast.LENGTH_LONG
                                                ).show()
                                            }
                                    }
                                }
                            ) {
                                Text("同意加入", color = ReelColors.Lamp, fontWeight = FontWeight.Bold)
                            }
                        },
                        dismissButton = {
                            TextButton(onClick = { lanSyncEngine.consumeIncomingInvite() }) {
                                Text("拒绝", color = ReelColors.Dim)
                            }
                        }
                    )
                }

                if (updateState.showSheet && updateState.availableUpdate != null) {
                    com.reel.phone.update.AppUpdateSheet(
                        currentVersion = BuildConfig.VERSION_NAME,
                        state = updateState,
                        onPrimaryAction = { updateChecker.startDownloadOrInstall(this@MainActivity) },
                        onBackgroundDownload = updateChecker::moveDownloadToBackground,
                        onSkipVersion = updateChecker::skipCurrentVersion,
                        onDismiss = updateChecker::dismissSheet
                    )
                }
            }
        }
        SpiderOverlaySilencer.attach(this)
    }
}
