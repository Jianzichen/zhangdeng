package com.reel.phone.ui.me

import android.annotation.SuppressLint
import android.net.Uri
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowLeft
import androidx.compose.material.icons.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Tv
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions
import com.reel.core.data.MediaRepository
import com.reel.core.designsystem.theme.ReelColors
import com.reel.core.model.SourceConfig
import com.reel.phone.ui.sources.PortraitCaptureActivity
import com.reel.phone.update.TvApkPushManager
import com.reel.phone.update.TvRemoteRelease
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.File
import java.net.Proxy
import java.util.concurrent.TimeUnit
import javax.inject.Inject

data class TvApkPushState(
    val checking: Boolean = false,
    val latestRelease: TvRemoteRelease? = null,
    val downloadedApkFile: File? = null,
    val stageText: String = "",
    val progressPct: Int? = null,
    val isWorking: Boolean = false,
    val errorText: String? = null
)

sealed interface TvConnectState {
    data object Idle : TvConnectState
    data class Connecting(val url: String) : TvConnectState
    data class Connected(val url: String) : TvConnectState
    data class Error(val url: String, val reason: String) : TvConnectState
}

@HiltViewModel
class TvRemoteConfigViewModel @Inject constructor(
    private val repository: MediaRepository,
    private val okHttpClient: OkHttpClient,
    private val lanSyncEngine: com.reel.core.data.sync.LanSyncEngine,
    private val tvApkPushManager: TvApkPushManager
) : ViewModel() {

    val syncState = lanSyncEngine.uiState

    private val _apkPushState = MutableStateFlow(TvApkPushState())
    val apkPushState: StateFlow<TvApkPushState> = _apkPushState.asStateFlow()

    fun checkLatestTvRelease() {
        if (_apkPushState.value.checking || _apkPushState.value.isWorking) return
        viewModelScope.launch {
            _apkPushState.update { it.copy(checking = true, errorText = null, stageText = "正在获取最新 TV 版安装包信息…") }
            tvApkPushManager.fetchLatestTvRelease()
                .onSuccess { rel ->
                    _apkPushState.update { it.copy(checking = false, latestRelease = rel, stageText = "已获取最新版本 v${rel.versionName}") }
                }
                .onFailure { err ->
                    _apkPushState.update { it.copy(checking = false, stageText = "", errorText = err.message ?: "获取版本失败") }
                }
        }
    }

    fun downloadLatestTvApk(autoPushToUrl: String? = null) {
        if (_apkPushState.value.isWorking) return
        viewModelScope.launch {
            _apkPushState.update { it.copy(isWorking = true, errorText = null, progressPct = 0, stageText = "正在查询最新 TV 版…") }
            val release = _apkPushState.value.latestRelease ?: tvApkPushManager.fetchLatestTvRelease().getOrElse { err ->
                _apkPushState.update { it.copy(isWorking = false, progressPct = null, stageText = "", errorText = err.message ?: "查询 TV 版本失败") }
                return@launch
            }
            _apkPushState.update { it.copy(latestRelease = release, stageText = "正在下载掌灯 TV v${release.versionName}…") }
            val apkFile = tvApkPushManager.downloadTvApk(release) { pct ->
                _apkPushState.update { it.copy(progressPct = pct, stageText = "正在下载掌灯 TV v${release.versionName}（$pct%）…") }
            }.getOrElse { err ->
                _apkPushState.update { it.copy(isWorking = false, progressPct = null, stageText = "", errorText = err.message ?: "下载失败") }
                return@launch
            }
            _apkPushState.update { it.copy(downloadedApkFile = apkFile, progressPct = 100, stageText = "TV v${release.versionName} 已下载就绪") }
            if (!autoPushToUrl.isNullOrBlank()) {
                pushApkFileToTvInternal(autoPushToUrl, apkFile)
            } else {
                _apkPushState.update { it.copy(isWorking = false, progressPct = null) }
                _message.value = "已下载掌灯 TV v${release.versionName}，连接电视后可一键推送安装"
            }
        }
    }

    fun pushApkFileToTv(tvBaseUrl: String, apkFile: File) {
        if (_apkPushState.value.isWorking) return
        viewModelScope.launch {
            _apkPushState.update { it.copy(isWorking = true, errorText = null, progressPct = 0) }
            pushApkFileToTvInternal(tvBaseUrl, apkFile)
        }
    }

    private suspend fun pushApkFileToTvInternal(tvBaseUrl: String, apkFile: File) {
        _apkPushState.update { it.copy(progressPct = 0, stageText = "正在推送安装包到电视…", errorText = null) }
        tvApkPushManager.pushApkToTv(tvBaseUrl, apkFile) { pct ->
            _apkPushState.update { it.copy(progressPct = pct, stageText = if (pct >= 100) "电视正在校验并调起安装界面…" else "正在推送到电视（$pct%）…") }
        }.onSuccess { msg ->
            _apkPushState.update { it.copy(isWorking = false, progressPct = null, stageText = msg, downloadedApkFile = apkFile) }
            _message.value = msg
        }.onFailure { err ->
            _apkPushState.update { it.copy(isWorking = false, progressPct = null, stageText = "", errorText = err.message ?: "推送失败") }
            _message.value = "推送安装包失败：${err.message ?: "请确认电视端已升级到支持推送的版本"}"
        }
    }

    fun sendRemoteKey(key: String) {
        val tv = lanSyncEngine.uiState.value.trustedPeers.firstOrNull {
            it.deviceType == com.reel.core.data.sync.SyncDeviceType.TV
        } ?: run {
            _message.value = "请先在「家庭设备同步」连接同一 Wi-Fi 的电视"
            return
        }
        viewModelScope.launch {
            lanSyncEngine.sendRemoteKey(tv, key).onFailure {
                _message.value = "遥控指令发送失败：${it.message}"
            }
        }
    }

    fun sendRemoteSearch(query: String) {
        val clean = query.trim()
        if (clean.isBlank()) return
        val tv = lanSyncEngine.uiState.value.trustedPeers.firstOrNull {
            it.deviceType == com.reel.core.data.sync.SyncDeviceType.TV
        } ?: run {
            _message.value = "请先在「家庭设备同步」连接同一 Wi-Fi 的电视"
            return
        }
        viewModelScope.launch {
            lanSyncEngine.sendRemoteSearch(tv, clean)
                .onSuccess { _message.value = "已推送搜索词「$clean」到 ${tv.deviceName}" }
                .onFailure { _message.value = "推送失败：${it.message}" }
        }
    }

    val phoneConfigs: StateFlow<List<SourceConfig>> = repository.observeSourceConfigs()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message.asStateFlow()

    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy.asStateFlow()

    private val _connectState = MutableStateFlow<TvConnectState>(TvConnectState.Idle)
    val connectState: StateFlow<TvConnectState> = _connectState.asStateFlow()
    private var probeJob: Job? = null

    private val probeClient: OkHttpClient by lazy {
        okHttpClient.newBuilder()
            .proxy(Proxy.NO_PROXY)
            .connectTimeout(3_500L, TimeUnit.MILLISECONDS)
            .readTimeout(3_500L, TimeUnit.MILLISECONDS)
            .build()
    }

    private val lanPushClient: OkHttpClient by lazy {
        okHttpClient.newBuilder()
            .proxy(Proxy.NO_PROXY)
            .connectTimeout(5_000L, TimeUnit.MILLISECONDS)
            .readTimeout(30_000L, TimeUnit.MILLISECONDS)
            .writeTimeout(15_000L, TimeUnit.MILLISECONDS)
            .build()
    }

    fun connectToTv(rawUrl: String) {
        val clean = rawUrl.trim().trimEnd('/')
        if (!clean.startsWith("http://", ignoreCase = true) && !clean.startsWith("https://", ignoreCase = true)) {
            _connectState.value = TvConnectState.Error(clean, "地址格式不正确，请扫描电视二维码或输入 http://IP:9978")
            return
        }
        probeJob?.cancel()
        _connectState.value = TvConnectState.Connecting(clean)
        probeJob = viewModelScope.launch {
            val probeResult = withContext(Dispatchers.IO) {
                runCatching {
                    val req = Request.Builder().url("$clean/api/state").get().build()
                    probeClient.newCall(req).execute().use { resp ->
                        if (!resp.isSuccessful) error("电视返回异常状态 HTTP ${resp.code}")
                        val body = resp.body?.string().orEmpty()
                        if (!body.contains("\"ok\"")) error("目标地址不是掌灯 TV 控制台")
                    }
                }
            }
            probeResult.onSuccess {
                _connectState.value = TvConnectState.Connected(clean)
            }.onFailure { err ->
                val detail = when {
                    err.message?.contains("timeout", ignoreCase = true) == true -> "连接超时（3.5s），请确认手机与电视连接在同一 Wi-Fi"
                    err.message?.contains("refused", ignoreCase = true) == true -> "电视控制台未启动，请在电视端重新点开扫码二维码"
                    err.message?.contains("unreachable", ignoreCase = true) == true -> "网络不可达，请确认手机未开启蜂窝数据/VPN 或隔离访客 Wi-Fi"
                    else -> err.message?.take(60)?.ifBlank { "无法连接电视" } ?: "无法连接电视"
                }
                _connectState.value = TvConnectState.Error(clean, detail)
            }
        }
    }

    fun cancelOrDisconnect() {
        probeJob?.cancel()
        _connectState.value = TvConnectState.Idle
    }

    fun reportWebDisconnect(url: String, reason: String) {
        if (_connectState.value is TvConnectState.Connected) {
            _connectState.value = TvConnectState.Error(url, reason)
        }
    }

    fun pushPhoneConfigToTv(tvBaseUrl: String, cfg: SourceConfig, onPushed: () -> Unit) {
        val base = tvBaseUrl.trimEnd('/')
        viewModelScope.launch {
            _busy.value = true
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val payload = JSONObject().apply {
                        put("name", cfg.name)
                        if (cfg.url.startsWith("http://", ignoreCase = true) || cfg.url.startsWith("https://", ignoreCase = true)) {
                            put("url", cfg.url)
                        } else {
                            // RB-11: Support 1-tap pushing locally imported JSON phone configs too!
                            val rawJson = repository.getSourceConfigRawJson(cfg.id)
                                ?: error("未找到本地配置内容，请在下方控制台选择本地 JSON 文件推送")
                            put("json", rawJson)
                        }
                    }
                    val req = Request.Builder()
                        .url("$base/api/vod")
                        .post(payload.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
                        .build()
                    lanPushClient.newCall(req).execute().use { resp ->
                        val body = resp.body?.string().orEmpty()
                        val json = runCatching { JSONObject(body) }.getOrNull()
                        if (!resp.isSuccessful || json?.optBoolean("ok", false) != true) {
                            error(json?.optString("error")?.ifBlank { "HTTP ${resp.code}" } ?: "HTTP ${resp.code}")
                        }
                        json.optString("message").ifBlank { "已推送「${cfg.name}」到电视" }
                    }
                }
            }
            _busy.value = false
            result.onSuccess { msg ->
                _message.value = msg
                onPushed()
            }.onFailure { err ->
                _message.value = "推送失败：${err.message ?: "无法连接电视"}"
            }
        }
    }

    fun consumeMessage() {
        _message.value = null
    }
}

@SuppressLint("SetJavaScriptEnabled")
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TvRemoteConfigScreen(
    onBack: () -> Unit,
    viewModel: TvRemoteConfigViewModel = hiltViewModel()
) {
    val phoneConfigs by viewModel.phoneConfigs.collectAsState()
    val message by viewModel.message.collectAsState()
    val syncState by viewModel.syncState.collectAsState()
    val connectState by viewModel.connectState.collectAsState()
    val apkPushState by viewModel.apkPushState.collectAsState()
    var remoteSearchInput by remember { mutableStateOf("") }
    var selectedMode by remember { mutableIntStateOf(0) } // 0=控制台, 1=无线遥控, 2=推送安装
    val busy by viewModel.busy.collectAsState()
    val snackbar = remember { SnackbarHostState() }
    val context = androidx.compose.ui.platform.LocalContext.current

    val tvUrl = (connectState as? TvConnectState.Connected)?.url
    val onlinePairedTv = syncState.trustedPeers.firstOrNull {
        it.deviceType == com.reel.core.data.sync.SyncDeviceType.TV && it.host.isNotBlank()
    }
    val cachedPairedTv = syncState.knownFamilyPeers.firstOrNull {
        it.deviceType == com.reel.core.data.sync.SyncDeviceType.TV && it.host.isNotBlank()
    }
    val pairedTv = onlinePairedTv ?: cachedPairedTv
    val effectiveTvTargetUrl = tvUrl ?: pairedTv?.let { "http://${it.host}:9978" }
    val targetTvLabel = when {
        tvUrl != null -> "已扫码连接 · ${tvUrl.removePrefix("http://").removePrefix("https://")}"
        onlinePairedTv != null -> "${onlinePairedTv.deviceName} · ${onlinePairedTv.host}:9978"
        cachedPairedTv != null -> "${cachedPairedTv.deviceName}（上次记录）· ${cachedPairedTv.host}:9978"
        else -> null
    }
    var manualInput by remember { mutableStateOf("") }
    var showSyncSheet by remember { mutableStateOf(false) }
    var webViewRef by remember { mutableStateOf<WebView?>(null) }
    var pendingFileCallback by remember { mutableStateOf<ValueCallback<Array<Uri>>?>(null) }

    val apkPickerLauncher = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null && effectiveTvTargetUrl != null) {
            val dest = File(context.cacheDir, "tv_updates").apply { mkdirs() }.let { File(it, "picked-tv.apk") }
            val copied = runCatching {
                context.contentResolver.openInputStream(uri)?.use { input ->
                    dest.outputStream().use { out -> input.copyTo(out) }
                }
                dest.exists() && dest.length() >= 500_000L
            }.getOrDefault(false)
            if (copied) {
                viewModel.pushApkFileToTv(effectiveTvTargetUrl, dest)
            }
        }
    }

    LaunchedEffect(Unit) {
        viewModel.checkLatestTvRelease()
    }

    val filePickerLauncher = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        pendingFileCallback?.onReceiveValue(if (uri != null) arrayOf(uri) else null)
        pendingFileCallback = null
    }

    val qrLauncher = rememberLauncherForActivityResult(ScanContract()) { result ->
        val raw = result.contents?.trim().orEmpty()
        if (raw.isNotBlank()) {
            manualInput = raw
            selectedMode = 0
            viewModel.connectToTv(raw)
        }
    }

    fun launchScanner() {
        val opts = ScanOptions().apply {
            setCaptureActivity(PortraitCaptureActivity::class.java)
            setOrientationLocked(true)
            setBeepEnabled(false)
            setPrompt("扫描电视端「掌灯 TV」二维码")
        }
        qrLauncher.launch(opts)
    }

    LaunchedEffect(message) {
        message?.let {
            snackbar.showSnackbar(it)
            viewModel.consumeMessage()
        }
    }

    val modeLabels = listOf("控制台", "无线遥控", "推送安装")

    Scaffold(
        containerColor = ReelColors.Ink,
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = "连接掌灯 TV",
                        fontFamily = FontFamily.Serif,
                        fontWeight = FontWeight.Bold,
                        fontSize = 20.sp,
                        color = ReelColors.Paper
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回", tint = ReelColors.Paper)
                    }
                },
                actions = {
                    if (selectedMode == 0 && tvUrl != null) {
                        TextButton(onClick = { showSyncSheet = true }) {
                            Icon(Icons.Default.CloudUpload, contentDescription = null, tint = ReelColors.Lamp, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("推送源", color = ReelColors.Lamp, fontWeight = FontWeight.SemiBold, fontSize = 13.5.sp)
                        }
                        IconButton(onClick = ::launchScanner) {
                            Icon(Icons.Default.QrCodeScanner, contentDescription = "重新扫码", tint = ReelColors.Paper)
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = ReelColors.Ink)
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(ReelColors.Ink)
                .padding(padding)
        ) {
            SingleChoiceSegmentedButtonRow(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp)
            ) {
                modeLabels.forEachIndexed { idx, label ->
                    SegmentedButton(
                        selected = selectedMode == idx,
                        onClick = { selectedMode = idx },
                        shape = SegmentedButtonDefaults.itemShape(index = idx, count = modeLabels.size),
                        colors = SegmentedButtonDefaults.colors(
                            activeContainerColor = ReelColors.Lamp.copy(alpha = 0.20f),
                            activeContentColor = ReelColors.Lamp,
                            inactiveContainerColor = ReelColors.Ink2,
                            inactiveContentColor = ReelColors.Dim,
                            activeBorderColor = ReelColors.Lamp.copy(alpha = 0.65f),
                            inactiveBorderColor = ReelColors.Line
                        )
                    ) {
                        Text(label, fontSize = 13.sp, fontWeight = if (selectedMode == idx) FontWeight.Bold else FontWeight.Medium)
                    }
                }
            }

            when (selectedMode) {
                1 -> {
                    // Dedicated M3 Wireless D-Pad Remote & Keyboard Search Push Tab
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState())
                            .padding(horizontal = 16.dp, vertical = 14.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(18.dp)
                    ) {
                        if (pairedTv == null) {
                            Surface(
                                color = ReelColors.Ink2,
                                shape = RoundedCornerShape(16.dp),
                                border = BorderStroke(1.dp, ReelColors.Line),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Text("未发现已入组的在线电视", fontFamily = FontFamily.Serif, fontWeight = FontWeight.Bold, fontSize = 17.sp, color = ReelColors.Paper)
                                    Text("请先在「设置 → 家庭同步组」邀请或扫码配对同一 Wi-Fi 的掌灯 TV，配对后即可在此使用无线方向键与键盘推搜。", color = ReelColors.Dim, fontSize = 13.sp, lineHeight = 19.sp)
                                }
                            }
                        } else {
                            Text("已配对：${pairedTv.deviceName}", color = ReelColors.Lamp, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)

                            // Tactile Circular D-Pad
                            Surface(
                                color = ReelColors.Ink2,
                                shape = CircleShape,
                                border = BorderStroke(1.dp, ReelColors.Line),
                                modifier = Modifier.size(216.dp)
                            ) {
                                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                    IconButton(
                                        onClick = { viewModel.sendRemoteKey("UP") },
                                        modifier = Modifier.align(Alignment.TopCenter).padding(top = 12.dp).size(52.dp)
                                    ) { Icon(Icons.Default.KeyboardArrowUp, contentDescription = "上", tint = ReelColors.Paper, modifier = Modifier.size(34.dp)) }
                                    IconButton(
                                        onClick = { viewModel.sendRemoteKey("DOWN") },
                                        modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 12.dp).size(52.dp)
                                    ) { Icon(Icons.Default.KeyboardArrowDown, contentDescription = "下", tint = ReelColors.Paper, modifier = Modifier.size(34.dp)) }
                                    IconButton(
                                        onClick = { viewModel.sendRemoteKey("LEFT") },
                                        modifier = Modifier.align(Alignment.CenterStart).padding(start = 12.dp).size(52.dp)
                                    ) { Icon(Icons.Default.KeyboardArrowLeft, contentDescription = "左", tint = ReelColors.Paper, modifier = Modifier.size(34.dp)) }
                                    IconButton(
                                        onClick = { viewModel.sendRemoteKey("RIGHT") },
                                        modifier = Modifier.align(Alignment.CenterEnd).padding(end = 12.dp).size(52.dp)
                                    ) { Icon(Icons.Default.KeyboardArrowRight, contentDescription = "右", tint = ReelColors.Paper, modifier = Modifier.size(34.dp)) }
                                    Surface(
                                        onClick = { viewModel.sendRemoteKey("OK") },
                                        color = ReelColors.Lamp,
                                        shape = CircleShape,
                                        modifier = Modifier.size(72.dp)
                                    ) {
                                        Box(contentAlignment = Alignment.Center) {
                                            Text("OK", color = ReelColors.LampInk, fontWeight = FontWeight.Black, fontSize = 18.sp)
                                        }
                                    }
                                }
                            }

                            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                FilledTonalButton(
                                    onClick = { viewModel.sendRemoteKey("BACK") },
                                    shape = RoundedCornerShape(22.dp),
                                    colors = ButtonDefaults.filledTonalButtonColors(containerColor = ReelColors.Ink2, contentColor = ReelColors.Paper)
                                ) {
                                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text("返回")
                                }
                                FilledTonalButton(
                                    onClick = { viewModel.sendRemoteKey("HOME") },
                                    shape = RoundedCornerShape(22.dp),
                                    colors = ButtonDefaults.filledTonalButtonColors(containerColor = ReelColors.Ink2, contentColor = ReelColors.Paper)
                                ) {
                                    Icon(Icons.Default.Home, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text("主页")
                                }
                                FilledTonalButton(
                                    onClick = { viewModel.sendRemoteKey("MENU") },
                                    shape = RoundedCornerShape(22.dp),
                                    colors = ButtonDefaults.filledTonalButtonColors(containerColor = ReelColors.Ink2, contentColor = ReelColors.Paper)
                                ) {
                                    Icon(Icons.Default.Menu, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text("菜单")
                                }
                            }

                            Surface(
                                color = ReelColors.Ink2,
                                shape = RoundedCornerShape(16.dp),
                                border = BorderStroke(1.dp, ReelColors.Line),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                    Text("手机键盘推搜", color = ReelColors.Paper, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                                        OutlinedTextField(
                                            value = remoteSearchInput,
                                            onValueChange = { remoteSearchInput = it },
                                            placeholder = { Text("输入片名直达电视搜索", color = ReelColors.Faint, fontSize = 12.5.sp) },
                                            leadingIcon = { Icon(Icons.Default.Search, contentDescription = null, tint = ReelColors.Dim, modifier = Modifier.size(18.dp)) },
                                            singleLine = true,
                                            modifier = Modifier.weight(1f)
                                        )
                                        Button(
                                            enabled = remoteSearchInput.isNotBlank(),
                                            onClick = {
                                                viewModel.sendRemoteSearch(remoteSearchInput)
                                                remoteSearchInput = ""
                                            },
                                            shape = RoundedCornerShape(22.dp),
                                            colors = ButtonDefaults.buttonColors(containerColor = ReelColors.Lamp, contentColor = ReelColors.LampInk),
                                            modifier = Modifier.height(48.dp)
                                        ) { Text("推送", fontWeight = FontWeight.Bold) }
                                    }
                                }
                            }
                        }
                    }
                }

                2 -> {
                    // Dedicated TV APK Download & Push Install Tab
                    Box(
                        modifier = Modifier.fillMaxSize(),
                        contentAlignment = Alignment.TopCenter
                    ) {
                        Column(
                            modifier = Modifier
                                .widthIn(max = 620.dp)
                                .fillMaxSize()
                                .verticalScroll(rememberScrollState())
                                .padding(horizontal = 16.dp, vertical = 14.dp),
                            verticalArrangement = Arrangement.spacedBy(14.dp)
                        ) {
                            TvApkPushCard(
                                state = apkPushState,
                                tvTargetUrl = effectiveTvTargetUrl,
                                targetTvLabel = targetTvLabel,
                                onOpenConsoleOrScan = {
                                    selectedMode = 0
                                    launchScanner()
                                },
                                onDownloadAndPush = { viewModel.downloadLatestTvApk(autoPushToUrl = effectiveTvTargetUrl) },
                                onDownloadOnly = { viewModel.downloadLatestTvApk(autoPushToUrl = null) },
                                onRepush = {
                                    val file = apkPushState.downloadedApkFile
                                    val target = effectiveTvTargetUrl
                                    if (file != null && target != null) viewModel.pushApkFileToTv(target, file)
                                },
                                onPickLocalApk = { apkPickerLauncher.launch("application/vnd.android.package-archive") }
                            )
                            Surface(
                                color = ReelColors.Ink2,
                                shape = RoundedCornerShape(16.dp),
                                border = BorderStroke(1.dp, ReelColors.Line),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Text("安全校验说明", color = ReelColors.Paper, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold)
                                    Text(
                                        "• 手机端下载时强制校验 com.reel.tv 包名、签名证书与 SHA-256。\n• TV 端采用流式写入（32KB 缓冲），防止低内存电视盒子 OOM。",
                                        color = ReelColors.Dim,
                                        fontSize = 12.sp,
                                        lineHeight = 19.sp
                                    )
                                }
                            }
                        }
                    }
                }

                else -> {
                    // Tab 0: Clean QR Connect + Web Console
                    when (val cs = connectState) {
                        is TvConnectState.Idle -> {
                            Box(
                                modifier = Modifier.fillMaxSize(),
                                contentAlignment = Alignment.TopCenter
                            ) {
                            Column(
                                modifier = Modifier
                                    .widthIn(max = 620.dp)
                                    .fillMaxSize()
                                    .verticalScroll(rememberScrollState())
                                    .padding(horizontal = 16.dp, vertical = 14.dp),
                                verticalArrangement = Arrangement.spacedBy(14.dp)
                            ) {
                                Surface(
                                    color = ReelColors.Ink2,
                                    shape = RoundedCornerShape(16.dp),
                                    border = BorderStroke(1.dp, ReelColors.Line)
                                ) {
                                    Column(
                                        modifier = Modifier.fillMaxWidth().padding(22.dp),
                                        verticalArrangement = Arrangement.spacedBy(12.dp)
                                    ) {
                                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                            Box(
                                                modifier = Modifier.size(44.dp).background(ReelColors.Lamp.copy(alpha = 0.14f), CircleShape),
                                                contentAlignment = Alignment.Center
                                            ) {
                                                Icon(Icons.Default.Tv, contentDescription = null, tint = ReelColors.Lamp, modifier = Modifier.size(24.dp))
                                            }
                                            Text("扫码配置电视端", fontFamily = FontFamily.Serif, fontWeight = FontWeight.Bold, fontSize = 19.sp, color = ReelColors.Paper)
                                        }
                                        Text(
                                            text = "同一 Wi-Fi 下扫描电视端「掌灯 TV」二维码，即可远程推送源、管理直播源与设置项。",
                                            color = ReelColors.Dim,
                                            fontSize = 13.5.sp,
                                            lineHeight = 20.sp
                                        )
                                        Button(
                                            onClick = ::launchScanner,
                                            colors = ButtonDefaults.buttonColors(containerColor = ReelColors.Lamp, contentColor = ReelColors.LampInk),
                                            shape = RoundedCornerShape(22.dp),
                                            modifier = Modifier.fillMaxWidth().height(46.dp)
                                        ) {
                                            Icon(Icons.Default.QrCodeScanner, contentDescription = null, modifier = Modifier.size(20.dp))
                                            Spacer(Modifier.width(8.dp))
                                            Text("扫码连接掌灯 TV", fontWeight = FontWeight.Bold, fontSize = 15.sp)
                                        }
                                    }
                                }

                                Surface(
                                    color = ReelColors.Ink2,
                                    shape = RoundedCornerShape(16.dp),
                                    border = BorderStroke(1.dp, ReelColors.Line)
                                ) {
                                    Column(
                                        modifier = Modifier.fillMaxWidth().padding(18.dp),
                                        verticalArrangement = Arrangement.spacedBy(10.dp)
                                    ) {
                                        Text("手动输入电视地址", color = ReelColors.Dim, fontSize = 12.5.sp, fontWeight = FontWeight.Medium)
                                        OutlinedTextField(
                                            value = manualInput,
                                            onValueChange = { manualInput = it },
                                            placeholder = { Text("http://192.168.100.27:9978", color = ReelColors.Faint) },
                                            singleLine = true,
                                            colors = OutlinedTextFieldDefaults.colors(
                                                focusedBorderColor = ReelColors.Lamp,
                                                unfocusedBorderColor = ReelColors.Line,
                                                focusedTextColor = ReelColors.Paper,
                                                unfocusedTextColor = ReelColors.Paper,
                                                focusedContainerColor = ReelColors.Ink3,
                                                unfocusedContainerColor = ReelColors.Ink3
                                            ),
                                            modifier = Modifier.fillMaxWidth()
                                        )
                                        FilledTonalButton(
                                            onClick = { viewModel.connectToTv(manualInput) },
                                            colors = ButtonDefaults.filledTonalButtonColors(containerColor = ReelColors.Ink3, contentColor = ReelColors.Lamp),
                                            shape = RoundedCornerShape(22.dp),
                                            modifier = Modifier.fillMaxWidth()
                                        ) {
                                            Text("连接电视", fontWeight = FontWeight.SemiBold)
                                        }
                                    }
                                }
                            }
                            }
                        }
                        is TvConnectState.Connecting -> {
                            Box(
                                modifier = Modifier.fillMaxSize().padding(24.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Surface(
                                    color = ReelColors.Ink2,
                                    shape = RoundedCornerShape(16.dp),
                                    border = BorderStroke(1.dp, ReelColors.Line),
                                    modifier = Modifier.widthIn(max = 420.dp).fillMaxWidth()
                                ) {
                                    Column(
                                        modifier = Modifier.padding(24.dp),
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                        verticalArrangement = Arrangement.spacedBy(14.dp)
                                    ) {
                                        CircularProgressIndicator(color = ReelColors.Lamp, strokeWidth = 2.5.dp, modifier = Modifier.size(32.dp))
                                        Text("正在连接掌灯 TV…", color = ReelColors.Paper, fontFamily = FontFamily.Serif, fontWeight = FontWeight.Bold, fontSize = 18.sp)
                                        Text(cs.url, color = ReelColors.Dim, fontSize = 12.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        Text("正在校验同一局域网连通性（最多 3.5 秒）", color = ReelColors.Faint, fontSize = 12.sp)
                                        OutlinedButton(onClick = { viewModel.cancelOrDisconnect() }, shape = RoundedCornerShape(22.dp)) {
                                            Text("取消", color = ReelColors.Paper)
                                        }
                                    }
                                }
                            }
                        }
                        is TvConnectState.Error -> {
                            Box(
                                modifier = Modifier.fillMaxSize().padding(24.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Surface(
                                    color = ReelColors.Ink2,
                                    shape = RoundedCornerShape(16.dp),
                                    border = BorderStroke(1.dp, ReelColors.LiveRed.copy(alpha = 0.45f)),
                                    modifier = Modifier.widthIn(max = 440.dp).fillMaxWidth()
                                ) {
                                    Column(
                                        modifier = Modifier.padding(22.dp),
                                        verticalArrangement = Arrangement.spacedBy(12.dp)
                                    ) {
                                        Text("无法连接掌灯 TV", color = ReelColors.Paper, fontFamily = FontFamily.Serif, fontWeight = FontWeight.Bold, fontSize = 19.sp)
                                        Text(cs.reason, color = ReelColors.LiveRed, fontSize = 13.5.sp, lineHeight = 20.sp)
                                        if (cs.url.isNotBlank()) {
                                            Text("目标地址：${cs.url}", color = ReelColors.Dim, fontSize = 12.sp)
                                        }
                                        Text(
                                            text = "排查建议：\n• 确认手机与电视连接同一个路由器 Wi-Fi（非访客网络）\n• 手机关闭 VPN 或临时关闭移动数据\n• 电视端打开「掌灯 TV → 扫码按钮」后再试",
                                            color = ReelColors.BodyText,
                                            fontSize = 12.5.sp,
                                            lineHeight = 20.sp
                                        )
                                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                            Button(
                                                onClick = { viewModel.connectToTv(cs.url) },
                                                colors = ButtonDefaults.buttonColors(containerColor = ReelColors.Lamp, contentColor = ReelColors.LampInk),
                                                shape = RoundedCornerShape(22.dp),
                                                modifier = Modifier.weight(1f)
                                            ) { Text("重试连接", fontWeight = FontWeight.Bold) }
                                            FilledTonalButton(
                                                onClick = ::launchScanner,
                                                colors = ButtonDefaults.filledTonalButtonColors(containerColor = ReelColors.Ink3, contentColor = ReelColors.Paper),
                                                shape = RoundedCornerShape(22.dp),
                                                modifier = Modifier.weight(1f)
                                            ) { Text("重新扫码") }
                                        }
                                        TextButton(onClick = { viewModel.cancelOrDisconnect() }, modifier = Modifier.align(Alignment.CenterHorizontally)) {
                                            Text("返回手动输入", color = ReelColors.Dim, fontSize = 12.5.sp)
                                        }
                                    }
                                }
                            }
                        }
                        is TvConnectState.Connected -> {
                            val activeUrl = cs.url
                            AndroidView(
                                factory = { ctx ->
                            WebView(ctx).apply {
                                setBackgroundColor(ReelColors.Ink.toArgb())
                                settings.javaScriptEnabled = true
                                settings.domStorageEnabled = true
                                webViewClient = object : WebViewClient() {
                                    override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean = false
                                    override fun onReceivedError(
                                        view: WebView?,
                                        request: WebResourceRequest?,
                                        error: WebResourceError?
                                    ) {
                                        if (request?.isForMainFrame == true) {
                                            viewModel.reportWebDisconnect(
                                                activeUrl,
                                                "与电视连接已断开（${error?.description ?: "网络异常"}），请确认处于同一 Wi-Fi"
                                            )
                                        }
                                    }
                                }
                                webChromeClient = object : WebChromeClient() {
                                    override fun onShowFileChooser(
                                        webView: WebView?,
                                        filePathCallback: ValueCallback<Array<Uri>>?,
                                        fileChooserParams: FileChooserParams?
                                    ): Boolean {
                                        pendingFileCallback?.onReceiveValue(null)
                                        pendingFileCallback = filePathCallback
                                        filePickerLauncher.launch("*/*")
                                        return true
                                    }
                                }
                                loadUrl(activeUrl)
                                webViewRef = this
                            }
                        },
                        update = { view ->
                            if (view.url != activeUrl) {
                                view.loadUrl(activeUrl)
                            }
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f)
                    )
                        }
                    }
                }
            }
        }
    }

    if (showSyncSheet && tvUrl != null) {
        AlertDialog(
            onDismissRequest = { showSyncSheet = false },
            containerColor = ReelColors.Ink2,
            titleContentColor = ReelColors.Paper,
            textContentColor = ReelColors.BodyText,
            title = {
                Text("同步手机影视源到电视", fontFamily = FontFamily.Serif, fontWeight = FontWeight.Bold)
            },
            text = {
                if (phoneConfigs.isEmpty()) {
                    Text("手机端暂未导入影视源，可在下方控制台直接粘贴链接推送。", color = ReelColors.Dim)
                } else {
                    LazyColumn(
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.heightIn(max = 320.dp)
                    ) {
                        items(phoneConfigs, key = { it.id }) { cfg ->
                            Surface(
                                color = ReelColors.Ink3,
                                shape = RoundedCornerShape(10.dp),
                                border = BorderStroke(1.dp, ReelColors.Line)
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 12.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(cfg.name, color = ReelColors.Paper, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        Text("${cfg.sites.size} 个站点", color = ReelColors.Dim, fontSize = 12.sp)
                                    }
                                    Button(
                                        enabled = !busy,
                                        onClick = {
                                            viewModel.pushPhoneConfigToTv(tvUrl!!, cfg) {
                                                showSyncSheet = false
                                                webViewRef?.evaluateJavascript("if(window.loadState) loadState(false);", null)
                                            }
                                        },
                                        colors = ButtonDefaults.buttonColors(
                                            containerColor = ReelColors.Lamp,
                                            contentColor = ReelColors.LampInk
                                        ),
                                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                                        shape = RoundedCornerShape(8.dp)
                                    ) {
                                        Text("推送", fontSize = 12.5.sp, fontWeight = FontWeight.Bold)
                                    }
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showSyncSheet = false }) {
                    Text("关闭", color = ReelColors.Lamp)
                }
            }
        )
    }
}

@Composable
private fun TvApkPushCard(
    state: TvApkPushState,
    tvTargetUrl: String?,
    targetTvLabel: String?,
    onOpenConsoleOrScan: () -> Unit,
    onDownloadAndPush: () -> Unit,
    onDownloadOnly: () -> Unit,
    onRepush: () -> Unit,
    onPickLocalApk: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        color = ReelColors.Ink2,
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.dp, ReelColors.Line),
        modifier = modifier.fillMaxWidth()
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = state.latestRelease?.let { "推送 TV 版更新 · 最新 v${it.versionName}" } ?: "下载并推送 TV 版 APK",
                    color = ReelColors.Lamp,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                if (state.checking) {
                    CircularProgressIndicator(color = ReelColors.Lamp, strokeWidth = 2.dp, modifier = Modifier.size(14.dp))
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = if (targetTvLabel != null) "目标电视：$targetTvLabel" else "未检测到已配对电视，请先扫码连接",
                    color = ReelColors.Dim,
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                TextButton(
                    enabled = !state.isWorking,
                    onClick = onOpenConsoleOrScan,
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                    modifier = Modifier.heightIn(min = 28.dp)
                ) {
                    Text(
                        if (targetTvLabel != null) "扫码换一台" else "扫码连接电视",
                        color = ReelColors.Lamp,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium
                    )
                }
            }
            if (state.stageText.isNotBlank()) {
                Text(state.stageText, color = ReelColors.BodyText, fontSize = 12.sp, lineHeight = 17.sp)
            }
            state.errorText?.let { err ->
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(err, color = ReelColors.LiveRed, fontSize = 12.sp, lineHeight = 17.sp)
                    TextButton(
                        enabled = !state.isWorking,
                        onClick = onOpenConsoleOrScan,
                        contentPadding = PaddingValues(horizontal = 0.dp, vertical = 2.dp),
                        modifier = Modifier.heightIn(min = 28.dp)
                    ) {
                        Text(
                            "扫码重连",
                            color = ReelColors.Lamp,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }
            state.progressPct?.let { pct ->
                LinearProgressIndicator(
                    progress = { (pct / 100f).coerceIn(0f, 1f) },
                    color = ReelColors.Lamp,
                    trackColor = ReelColors.Ink3,
                    modifier = Modifier.fillMaxWidth()
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                if (tvTargetUrl != null) {
                    Button(
                        enabled = !state.isWorking,
                        onClick = onDownloadAndPush,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = ReelColors.Lamp,
                            contentColor = ReelColors.LampInk,
                            disabledContainerColor = ReelColors.Lamp.copy(alpha = 0.45f),
                            disabledContentColor = ReelColors.LampInk.copy(alpha = 0.7f)
                        ),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                        shape = RoundedCornerShape(8.dp)
                    ) {
                        Text(
                            if (state.isWorking) "处理中…" else "下载并推送安装",
                            color = if (state.isWorking) ReelColors.LampInk.copy(alpha = 0.7f) else ReelColors.LampInk,
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    if (state.downloadedApkFile != null && !state.isWorking) {
                        OutlinedButton(
                            onClick = onRepush,
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                            shape = RoundedCornerShape(8.dp)
                        ) { Text("重推已下载包", color = ReelColors.Paper, fontSize = 12.sp) }
                    }
                    OutlinedButton(
                        enabled = !state.isWorking,
                        onClick = onPickLocalApk,
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                        shape = RoundedCornerShape(8.dp)
                    ) { Text("本地 APK", color = ReelColors.Dim, fontSize = 12.sp) }
                } else {
                    OutlinedButton(
                        enabled = !state.isWorking,
                        onClick = onDownloadOnly,
                        border = BorderStroke(1.dp, ReelColors.Lamp.copy(alpha = 0.5f)),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                        shape = RoundedCornerShape(8.dp)
                    ) {
                        Text(
                            if (state.downloadedApkFile != null) "已下载就绪（连接电视后可推送）"
                            else if (state.isWorking) "下载中…"
                            else "预下载最新 TV 版 APK",
                            color = ReelColors.Lamp,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }
        }
    }
}
