package com.reel.phone.ui.me

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.CleaningServices
import androidx.compose.material.icons.filled.Devices
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Tv
import androidx.compose.material.icons.filled.ViewAgenda
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import coil3.SingletonImageLoader
import com.reel.core.data.MediaRepository
import com.reel.core.data.sync.LanSyncEngine
import com.reel.core.database.prefs.ReelPreferences
import com.reel.core.designsystem.theme.ReelColors
import com.reel.phone.BuildConfig
import com.reel.phone.share.ShareAppBottomSheet
import com.reel.phone.ui.motion.LamplitMotion
import com.reel.phone.ui.motion.lamplitPressable
import com.reel.phone.ui.motion.lamplitStaggeredEntrance
import com.reel.phone.update.AppUpdateChecker
import com.reel.phone.update.AppUpdateInfo
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import javax.inject.Inject

data class SettingsUiState(
    val activeConfigName: String = "未导入",
    val familyGroupSummary: String = "局域网无感同步",
    val tmdbConfigured: Boolean = false,
    val enabledHomeSectionCount: Int = 9,
    val vodPrefetchEnabled: Boolean = true,
    val hlsAdFilterEnabled: Boolean = true,
    val adPenalizedSiteCount: Int = 0,
    val cacheSizeText: String = "0 MB",
    val checkingUpdate: Boolean = false,
    val downloadProgress: Int? = null,
    val updateStatusText: String? = null,
    val availableUpdate: AppUpdateInfo? = null,
    val message: String? = null
)

@HiltViewModel
class SettingsViewModel @Inject constructor(
    @ApplicationContext private val appContext: Context,
    private val repository: MediaRepository,
    private val prefs: ReelPreferences,
    private val updateChecker: AppUpdateChecker,
    private val lanSyncEngine: LanSyncEngine
) : ViewModel() {
    private val _cacheSizeText = MutableStateFlow("计算中…")
    private val _checkingUpdate = MutableStateFlow(false)
    private val _downloadProgress = MutableStateFlow<Int?>(null)
    private val _updateStatusText = MutableStateFlow<String?>(null)
    private val _availableUpdate = MutableStateFlow<AppUpdateInfo?>(null)
    private val _message = MutableStateFlow<String?>(null)

    val state: StateFlow<SettingsUiState> = combine(
        combine(repository.observeSourceConfigs(), lanSyncEngine.uiState) { cfgs, sync -> cfgs to sync },
        combine(prefs.tmdbApiKey, repository.observeHomeSectionPrefs(), prefs.vodPrefetchEnabled, prefs.hlsAdFilterEnabled, prefs.adSitePenalties) { key, homePrefs, prefetch, adFilter, adPenalties ->
            listOf(key, homePrefs, prefetch, adFilter, adPenalties.size)
        },
        _cacheSizeText,
        combine(_checkingUpdate, _availableUpdate, _downloadProgress) { checking, upd, prog -> Triple(checking, upd, prog) },
        combine(_updateStatusText, _message) { u, m -> u to m }
    ) { (cfgs, syncState), prefList, cacheText, (checking, upd, prog), (updateText, msg) ->
        val tmdbKey = prefList[0] as String
        @Suppress("UNCHECKED_CAST")
        val homePrefs = prefList[1] as List<com.reel.core.model.HomeSectionPref>
        val prefetch = prefList[2] as Boolean
        val adFilter = prefList[3] as Boolean
        val adSiteCount = prefList[4] as Int
        val enabled = cfgs.filter { it.isActive }
        val activeSummary = when {
            enabled.isEmpty() -> "未导入"
            enabled.size == 1 -> enabled.first().name
            else -> "已启用 ${enabled.size} 个源"
        }
        val familySummary = if (syncState.familyId.isNotBlank()) {
            "家庭码 ${syncState.familyId}"
        } else {
            "未加入"
        }
        SettingsUiState(
            activeConfigName = activeSummary,
            familyGroupSummary = familySummary,
            tmdbConfigured = tmdbKey.isNotBlank(),
            enabledHomeSectionCount = homePrefs.count { it.enabled },
            vodPrefetchEnabled = prefetch,
            hlsAdFilterEnabled = adFilter,
            adPenalizedSiteCount = adSiteCount,
            cacheSizeText = cacheText,
            checkingUpdate = checking,
            downloadProgress = prog,
            updateStatusText = updateText,
            availableUpdate = upd,
            message = msg
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), SettingsUiState())

    init {
        refreshCacheSize()
    }

    fun refreshCacheSize() {
        viewModelScope.launch {
            val bytes = withContext(Dispatchers.IO) { dirSize(appContext.cacheDir) }
            _cacheSizeText.value = formatSize(bytes)
        }
    }

    fun clearCache() {
        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                runCatching {
                    val loader = SingletonImageLoader.get(appContext)
                    loader.memoryCache?.clear()
                    loader.diskCache?.clear()
                }
                appContext.cacheDir.listFiles()?.forEach { it.deleteRecursively() }
                repository.clearTransientCaches()
            }
            refreshCacheSize()
            _message.value = "缓存已清理（已保留影视源、追剧与观看历史）"
        }
    }

    fun checkForUpdate() {
        if (_checkingUpdate.value) return
        viewModelScope.launch {
            _checkingUpdate.value = true
            _availableUpdate.value = null
            _updateStatusText.value = "正在从 GitHub 检查最新版本…"
            val result = updateChecker.checkLatest(BuildConfig.VERSION_NAME)
            _checkingUpdate.value = false
            result.onSuccess { upd ->
                if (upd != null) {
                    _availableUpdate.value = upd
                    _updateStatusText.value = "发现新版本 v${upd.latestVersion}"
                } else {
                    _updateStatusText.value = "当前已是最新版本（v${BuildConfig.VERSION_NAME}）"
                }
            }.onFailure { err ->
                val detail = err.message?.take(40)?.takeIf { it.isNotBlank() } ?: err.javaClass.simpleName
                _updateStatusText.value = "检查更新失败（$detail），请稍后重试"
            }
        }
    }

    fun downloadAndInstallUpdate(context: Context) {
        val upd = _availableUpdate.value ?: return
        if (_downloadProgress.value != null) return
        viewModelScope.launch {
            _downloadProgress.value = 0
            _updateStatusText.value = "正在应用内下载 v${upd.latestVersion}…"
            updateChecker.downloadAndInstall(context, upd) { pct ->
                _downloadProgress.value = pct
                _updateStatusText.value = if (pct >= 100) {
                    "下载完成，正在调起系统安装…"
                } else {
                    "应用内下载中 $pct%…"
                }
            }.onSuccess { launched ->
                _downloadProgress.value = null
                if (!launched) {
                    _updateStatusText.value = "安装包已就绪，请开启「允许安装未知应用」后返回再点立即更新"
                }
            }.onFailure { err ->
                _downloadProgress.value = null
                _updateStatusText.value = "下载失败：${err.message ?: "网络异常"}"
            }
        }
    }

    fun resetUpdateStatus() {
        if (_downloadProgress.value != null) return
        _updateStatusText.value = null
        _availableUpdate.value = null
    }

    fun toggleVodPrefetch() {
        viewModelScope.launch {
            val next = !state.value.vodPrefetchEnabled
            prefs.setVodPrefetchEnabled(next)
            _message.value = if (next) "已开启晚高峰多线程分片预取（遇限流自动降级）" else "已关闭多线程分片预取"
        }
    }

    fun toggleHlsAdFilter() {
        viewModelScope.launch {
            val next = !state.value.hlsAdFilterEnabled
            prefs.setHlsAdFilterEnabled(next)
            _message.value = if (next) "已开启智能过滤片源插播广告" else "已关闭智能过滤片源插播广告"
        }
    }

    fun clearAdSitePenalties() {
        viewModelScope.launch {
            repository.clearAdSitePenalties()
            _message.value = "已重置广告源降权名单"
        }
    }

    fun consumeMessage() {
        _message.value = null
    }

    private fun dirSize(dir: File?): Long {
        if (dir == null || !dir.exists()) return 0L
        return dir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
    }

    private fun formatSize(bytes: Long): String {
        val mb = bytes / (1024.0 * 1024.0)
        return if (mb < 0.1) "0 MB" else String.format("%.1f MB", mb)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    onBack: () -> Unit,
    onOpenSources: (initialTab: Int) -> Unit,
    onOpenHomeSections: () -> Unit,
    onOpenTvRemote: () -> Unit = {},
    onOpenFamilySync: () -> Unit = {},
    onOpenLocalBackup: () -> Unit = {},
    viewModel: SettingsViewModel = hiltViewModel()
) {
    val state by viewModel.state.collectAsState()
    val context = LocalContext.current
    val snackbar = remember { SnackbarHostState() }
    var confirmClearCache by remember { mutableStateOf(false) }
    var showAboutDialog by remember { mutableStateOf(false) }
    var showShareSheet by remember { mutableStateOf(false) }
    val uiScope = rememberCoroutineScope()

    LaunchedEffect(Unit) { viewModel.refreshCacheSize() }
    LaunchedEffect(state.message) {
        state.message?.let {
            snackbar.showSnackbar(it)
            viewModel.consumeMessage()
        }
    }

    Scaffold(
        containerColor = ReelColors.Ink,
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = "设置",
                        fontFamily = FontFamily.Serif,
                        fontWeight = FontWeight.Bold,
                        fontSize = 21.sp,
                        color = ReelColors.Paper
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回", tint = ReelColors.Paper)
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = ReelColors.Ink)
            )
        }
    ) { padding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(ReelColors.Ink)
                .padding(padding),
            contentAlignment = Alignment.TopCenter
        ) {
            LazyColumn(
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(18.dp),
                modifier = Modifier
                    .fillMaxHeight()
                    .fillMaxWidth()
                    .widthIn(max = 720.dp)
            ) {
                // Group 1: 内容与来源
                item(key = "group_content") {
                    SettingsSectionGroup(title = "内容与来源", modifier = Modifier.lamplitStaggeredEntrance(0)) {
                        SettingsRowCard(
                            icon = Icons.Default.Tune,
                            title = "影视源设置",
                            detail = state.activeConfigName,
                            onClick = { onOpenSources(0) }
                        )
                        SettingsGroupDivider()
                        SettingsRowCard(
                            icon = Icons.Default.Public,
                            title = "TMDB 元数据",
                            detail = if (state.tmdbConfigured) "已配置" else "未配置",
                            onClick = { onOpenSources(1) }
                        )
                        SettingsGroupDivider()
                        SettingsRowCard(
                            icon = Icons.Default.ViewAgenda,
                            title = "首页板块设置",
                            detail = "已开启 ${state.enabledHomeSectionCount} 个",
                            onClick = onOpenHomeSections
                        )
                    }
                }

                // Group 2: 多端与设备
                item(key = "group_devices") {
                    SettingsSectionGroup(title = "多端与设备", modifier = Modifier.lamplitStaggeredEntrance(1)) {
                        SettingsRowCard(
                            icon = Icons.Default.Devices,
                            title = "家庭同步组",
                            detail = state.familyGroupSummary,
                            onClick = onOpenFamilySync
                        )
                        SettingsGroupDivider()
                        SettingsRowCard(
                            icon = Icons.Default.Tv,
                            title = "连接掌灯 TV",
                            detail = "遥控与推送安装",
                            onClick = onOpenTvRemote
                        )
                        SettingsGroupDivider()
                        SettingsRowCard(
                            icon = Icons.Default.Sync,
                            title = "本地备份与恢复",
                            detail = ".json 导入导出",
                            onClick = onOpenLocalBackup
                        )
                    }
                }

                // Group 3: 播放与净化
                item(key = "group_playback") {
                    SettingsSectionGroup(title = "播放与净化", modifier = Modifier.lamplitStaggeredEntrance(2)) {
                        SettingsSwitchCard(
                            icon = Icons.Default.Speed,
                            title = "多线程分片预取",
                            subtitle = "晚高峰并发预拉视频分片，遇限流自动降级",
                            checked = state.vodPrefetchEnabled,
                            onToggle = { viewModel.toggleVodPrefetch() }
                        )
                        SettingsGroupDivider()
                        SettingsSwitchCard(
                            icon = Icons.Default.Tune,
                            title = "智能过滤片源插播广告",
                            subtitle = "本地识别并剔除 m3u8 中途插入的赌博/贴片广告",
                            checked = state.hlsAdFilterEnabled,
                            onToggle = { viewModel.toggleHlsAdFilter() }
                        )
                        if (state.adPenalizedSiteCount > 0) {
                            SettingsGroupDivider()
                            SettingsRowCard(
                                icon = Icons.Default.Tune,
                                title = "已降权广告源",
                                detail = "${state.adPenalizedSiteCount} 个 · 点击重置",
                                onClick = { viewModel.clearAdSitePenalties() }
                            )
                        }
                    }
                }

                // Group 4: 存储与关于
                item(key = "group_about") {
                    SettingsSectionGroup(title = "存储与关于", modifier = Modifier.lamplitStaggeredEntrance(3)) {
                        SettingsRowCard(
                            icon = Icons.Default.CleaningServices,
                            title = "清理缓存",
                            detail = state.cacheSizeText,
                            onClick = { confirmClearCache = true }
                        )
                        SettingsGroupDivider()
                        SettingsRowCard(
                            icon = Icons.Default.Share,
                            title = "推荐分享掌灯",
                            detail = "海报 / 链接",
                            onClick = { showShareSheet = true }
                        )
                        SettingsGroupDivider()
                        SettingsRowCard(
                            icon = Icons.Default.Info,
                            title = "关于与更新",
                            detail = "v${BuildConfig.VERSION_NAME}",
                            onClick = {
                                viewModel.resetUpdateStatus()
                                showAboutDialog = true
                            }
                        )
                    }
                }
            }
        }
    }

    if (showAboutDialog) {
        AlertDialog(
            onDismissRequest = { showAboutDialog = false },
            containerColor = ReelColors.Ink2,
            title = {
                Text("关于掌灯", fontFamily = FontFamily.Serif, fontWeight = FontWeight.Bold, color = ReelColors.Paper)
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "当前版本：v${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})",
                        color = ReelColors.Paper,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium
                    )
                    Text(
                        text = "静候好片，为你掌一盏放映灯。纯壳影音播放工具，不内置任何片源。",
                        color = ReelColors.Dim,
                        fontSize = 13.sp,
                        lineHeight = 19.sp
                    )
                    state.updateStatusText?.let { status ->
                        Spacer(Modifier.height(4.dp))
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            if (state.checkingUpdate) {
                                CircularProgressIndicator(
                                    color = ReelColors.Lamp,
                                    strokeWidth = 2.dp,
                                    modifier = Modifier.size(14.dp)
                                )
                            }
                            Text(
                                text = status,
                                color = if (state.checkingUpdate) ReelColors.Dim else ReelColors.Lamp,
                                fontSize = 12.5.sp
                            )
                        }
                    }
                    state.downloadProgress?.let { pct ->
                        LinearProgressIndicator(
                            progress = { (pct / 100f).coerceIn(0f, 1f) },
                            color = ReelColors.Lamp,
                            trackColor = ReelColors.Ink3,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    state.availableUpdate?.let { upd ->
                        if (upd.releaseNotes.isNotBlank()) {
                            Text(
                                text = upd.releaseNotes,
                                color = ReelColors.Dim,
                                fontSize = 12.sp,
                                lineHeight = 18.sp
                            )
                        }
                    }
                }
            },
            confirmButton = {
                val upd = state.availableUpdate
                val isDownloading = state.downloadProgress != null
                if (upd != null) {
                    TextButton(
                        enabled = !isDownloading,
                        onClick = { viewModel.downloadAndInstallUpdate(context) }
                    ) {
                        Text(
                            text = state.downloadProgress?.let { "下载中 $it%" } ?: "立即更新 v${upd.latestVersion}",
                            color = ReelColors.Lamp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                } else {
                    TextButton(
                        onClick = { viewModel.checkForUpdate() },
                        enabled = !state.checkingUpdate
                    ) {
                        Text(
                            if (state.checkingUpdate) "检查中…" else "检查更新",
                            color = ReelColors.Lamp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            },
            dismissButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton(
                        enabled = state.downloadProgress == null,
                        onClick = {
                            showAboutDialog = false
                            showShareSheet = true
                        }
                    ) {
                        Text("分享应用", color = ReelColors.Lamp)
                    }
                    TextButton(
                        enabled = state.downloadProgress == null,
                        onClick = { showAboutDialog = false }
                    ) {
                        Text("关闭", color = ReelColors.Dim)
                    }
                }
            }
        )
    }

    if (showShareSheet) {
        ShareAppBottomSheet(
            onDismiss = { showShareSheet = false },
            onFeedback = { msg -> uiScope.launch { snackbar.showSnackbar(msg) } }
        )
    }

    if (confirmClearCache) {
        AlertDialog(
            onDismissRequest = { confirmClearCache = false },
            containerColor = ReelColors.Ink2,
            title = { Text("清理本地缓存？", fontFamily = FontFamily.Serif, color = ReelColors.Paper) },
            text = {
                Text(
                    "将清理海报图片与临时聚合缓存（${state.cacheSizeText}），不会删除已导入的影视源、我追的剧、观看历史与离线视频。",
                    color = ReelColors.BodyText,
                    fontSize = 14.sp
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    viewModel.clearCache()
                    confirmClearCache = false
                }) { Text("确认清理", color = ReelColors.Lamp, fontWeight = FontWeight.Bold) }
            },
            dismissButton = {
                TextButton(onClick = { confirmClearCache = false }) { Text("取消", color = ReelColors.Dim) }
            }
        )
    }
}

@Composable
private fun SettingsSectionGroup(
    title: String,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit
) {
    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            text = title,
            color = ReelColors.Lamp.copy(alpha = 0.9f),
            fontSize = 12.5.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(start = 6.dp)
        )
        Surface(
            color = ReelColors.Ink2,
            shape = RoundedCornerShape(16.dp),
            border = BorderStroke(1.dp, ReelColors.Line),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(content = content)
        }
    }
}

@Composable
private fun SettingsGroupDivider() {
    HorizontalDivider(
        color = ReelColors.Line,
        modifier = Modifier.padding(start = 64.dp, end = 16.dp)
    )
}

@Composable
private fun SettingsRowCard(
    icon: ImageVector,
    title: String,
    detail: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val haptic = LocalHapticFeedback.current
    val chevronShiftPx by animateFloatAsState(
        targetValue = if (isPressed) 6f else 0f,
        animationSpec = LamplitMotion.TactileSpring,
        label = "settings_chevron_shift"
    )
    Row(
        modifier = modifier
            .fillMaxWidth()
            .background(if (isPressed) ReelColors.Ink3.copy(alpha = 0.6f) else androidx.compose.ui.graphics.Color.Transparent)
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                onClick = {
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    onClick()
                }
            )
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Box(
            modifier = Modifier
                .size(36.dp)
                .background(ReelColors.Ink3, androidx.compose.foundation.shape.CircleShape),
            contentAlignment = Alignment.Center
        ) {
            Icon(icon, contentDescription = null, tint = ReelColors.Lamp, modifier = Modifier.size(19.dp))
        }
        Text(title, fontSize = 15.sp, fontWeight = FontWeight.Medium, color = ReelColors.Paper, modifier = Modifier.weight(1f))
        Text(
            text = detail,
            fontSize = 12.sp,
            color = ReelColors.Dim,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.widthIn(max = 132.dp)
        )
        Icon(
            Icons.Default.ChevronRight,
            contentDescription = null,
            tint = if (isPressed) ReelColors.Lamp else ReelColors.Faint,
            modifier = Modifier
                .size(18.dp)
                .graphicsLayer { translationX = chevronShiftPx }
        )
    }
}

@Composable
private fun SettingsSwitchCard(
    icon: ImageVector,
    title: String,
    subtitle: String,
    checked: Boolean,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clickable(onClick = onToggle)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Box(
            modifier = Modifier
                .size(36.dp)
                .background(ReelColors.Ink3, androidx.compose.foundation.shape.CircleShape),
            contentAlignment = Alignment.Center
        ) {
            Icon(icon, contentDescription = null, tint = ReelColors.Lamp, modifier = Modifier.size(19.dp))
        }
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, fontSize = 15.sp, fontWeight = FontWeight.Medium, color = ReelColors.Paper, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(subtitle, fontSize = 12.sp, lineHeight = 17.sp, color = ReelColors.Dim, maxLines = 3, overflow = TextOverflow.Ellipsis)
        }
        Switch(
            checked = checked,
            onCheckedChange = { onToggle() },
            colors = SwitchDefaults.colors(
                checkedThumbColor = ReelColors.Ink,
                checkedTrackColor = ReelColors.Lamp,
                uncheckedThumbColor = ReelColors.Dim,
                uncheckedTrackColor = ReelColors.Ink3
            )
        )
    }
}
