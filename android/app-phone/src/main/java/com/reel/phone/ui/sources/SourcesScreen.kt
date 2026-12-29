package com.reel.phone.ui.sources

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material3.*
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.reel.core.data.MediaRepository
import com.reel.core.database.prefs.ReelPreferences
import com.reel.core.designsystem.component.SectionHeader
import com.reel.core.designsystem.theme.ReelColors
import com.reel.core.model.*
import com.reel.phone.BuildConfig
import com.reel.phone.share.ShareChannel
import com.reel.phone.share.SharedSourceBundleEntry
import com.reel.phone.share.SharedSourcePayload
import com.reel.phone.share.SourceShareHelper
import androidx.compose.ui.graphics.asImageBitmap
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import javax.inject.Inject

data class SourcesUiState(
    val configs: List<SourceConfig> = emptyList(),
    val scanProgress: SiteScanProgress = SiteScanProgress(),
    val cooldownSites: Set<String> = emptySet(),
    val multiRepos: List<RepoEntry> = emptyList(),
    val tmdbBaseUrl: String = ReelPreferences.DEFAULT_TMDB_BASE_URL,
    val tmdbImageUrl: String = ReelPreferences.DEFAULT_TMDB_IMAGE_URL,
    val tmdbApiKey: String = "",
    val tmdbLoaded: Boolean = false,
    val spiderWarningAccepted: Boolean = false,
    val pendingJarAction: PendingJarAction? = null,
    val busy: Boolean = false,
    val message: String? = null,
    val spikeReport: String? = null
)

sealed interface PendingJarAction {
    data class ImportUrl(val url: String, val customName: String = "") : PendingJarAction
    data class ActivateConfig(val configId: String, val configName: String) : PendingJarAction
}

@HiltViewModel
class SourcesViewModel @Inject constructor(
    private val repository: MediaRepository,
    private val prefs: ReelPreferences
) : ViewModel() {
    private val _state = MutableStateFlow(SourcesUiState())
    val state: StateFlow<SourcesUiState> = _state.asStateFlow()
    private var scanJob: Job? = null

    init {
        viewModelScope.launch {
            repository.observeSourceConfigs().collect { list ->
                _state.update {
                    it.copy(
                        configs = list,
                        cooldownSites = repository.getCooldownSiteKeys()
                    )
                }
            }
        }
        viewModelScope.launch {
            repository.observeSpiderWarningAccepted().collect { accepted ->
                _state.update { it.copy(spiderWarningAccepted = accepted) }
            }
        }
        viewModelScope.launch {
            _state.update {
                it.copy(
                    tmdbBaseUrl = prefs.getTmdbBaseUrl(),
                    tmdbImageUrl = prefs.getTmdbImageBaseUrl(),
                    tmdbApiKey = prefs.getTmdbApiKey(),
                    tmdbLoaded = true
                )
            }
        }
    }

    fun importLocalJson(rawJson: String, fileName: String) {
        if (rawJson.isBlank()) {
            _state.update { it.copy(message = "所选文件内容为空") }
            return
        }
        viewModelScope.launch {
            _state.update { it.copy(busy = true, multiRepos = emptyList()) }
            runCatching { repository.importConfigFromJson(rawJson, "local://$fileName", fileName.removeSuffix(".json")) }
                .onSuccess { parsed ->
                    when (parsed) {
                        is ParsedConfig.SingleRepo -> {
                            val okCount = parsed.config.supportedSites().size
                            _state.update { it.copy(busy = false, message = "导入成功：$okCount 个可用站点（已启动后台体检）") }
                            repository.launchHomeRefreshInBackground(BuildConfig.TMDB_API_KEY)
                        }
                        is ParsedConfig.MultiRepo -> {
                            _state.update { it.copy(busy = false, multiRepos = parsed.repos, message = "检测到多仓文件，含 ${parsed.repos.size} 个子仓，请选择导入") }
                        }
                    }
                }
                .onFailure { e ->
                    _state.update { it.copy(busy = false, message = "本地文件解析失败：${e.message}") }
                }
        }
    }

    fun requestImportUrl(url: String, customName: String = "") {
        if (url.isBlank()) return
        if (!_state.value.spiderWarningAccepted) {
            _state.update { it.copy(pendingJarAction = PendingJarAction.ImportUrl(url, customName)) }
            return
        }
        importUrl(url, customName)
    }

    fun requestToggleConfig(cfg: SourceConfig, enabled: Boolean) {
        if (enabled) {
            val hasJar = cfg.sites.any { it.isJarSpider() }
            if (hasJar && !_state.value.spiderWarningAccepted) {
                _state.update { it.copy(pendingJarAction = PendingJarAction.ActivateConfig(cfg.id, cfg.name)) }
                return
            }
        }
        toggleConfig(cfg.id, enabled)
    }

    fun confirmSpiderWarning() {
        val action = _state.value.pendingJarAction
        _state.update { it.copy(pendingJarAction = null) }
        viewModelScope.launch {
            repository.acceptSpiderWarning()
            when (action) {
                is PendingJarAction.ImportUrl -> importUrl(action.url, action.customName)
                is PendingJarAction.ActivateConfig -> toggleConfig(action.configId, true)
                null -> Unit
            }
        }
    }

    fun dismissSpiderWarning() {
        _state.update { it.copy(pendingJarAction = null) }
    }

    private fun importUrl(url: String, customName: String = "") {
        if (url.isBlank()) return
        viewModelScope.launch {
            _state.update { it.copy(busy = true, multiRepos = emptyList()) }
            runCatching { repository.importConfigFromUrl(url, customName.trim().ifBlank { null }) }
                .onSuccess { parsed ->
                    when (parsed) {
                        is ParsedConfig.SingleRepo -> {
                            val okCount = parsed.config.supportedSites().size
                            val jsCount = parsed.config.sites.count { it.isJsSpider() }
                            val otherSkip = parsed.config.unsupportedSiteCount() - jsCount
                            val msg = buildString {
                                append("导入成功：$okCount 个可用站点（已启动后台体检）")
                                if (jsCount > 0) append("，$jsCount 个 JS 源暂不支持")
                                if (otherSkip > 0) append("，$otherSkip 个暂不支持")
                                if (parsed.config.lives.isNotEmpty()) append("，${parsed.config.lives.size} 个直播源")
                            }
                            _state.update {
                                it.copy(
                                    busy = false,
                                    scanProgress = SiteScanProgress(),
                                    cooldownSites = repository.getCooldownSiteKeys(),
                                    message = msg
                                )
                            }
                            // Immediately launch 20s home aggregation + playability health check in app-scoped background
                            repository.launchHomeRefreshInBackground(com.reel.phone.BuildConfig.TMDB_API_KEY)
                        }
                        is ParsedConfig.MultiRepo -> _state.update {
                            it.copy(busy = false, multiRepos = parsed.repos, message = "检测到多仓配置，请选择一个子仓导入")
                        }
                    }
                }
                .onFailure { err ->
                    _state.update { it.copy(busy = false, message = "导入失败：${err.message}") }
                }
        }
    }

    private fun toggleConfig(id: String, enabled: Boolean) {
        viewModelScope.launch {
            runCatching { repository.toggleConfigEnabled(id, enabled) }
                .onSuccess {
                    _state.update {
                        it.copy(
                            scanProgress = SiteScanProgress(),
                            cooldownSites = repository.getCooldownSiteKeys(),
                            message = if (enabled) "已启用该源（支持多源同时启用，CMS 优先 · Type 3 补漏）" else "已停用该源"
                        )
                    }
                }
                .onFailure { err -> _state.update { it.copy(message = err.message ?: "无法切换该配置") } }
        }
    }

    fun deleteConfig(config: SourceConfig) {
        viewModelScope.launch {
            runCatching { repository.deleteConfig(config.id) }
                .onSuccess { fallback ->
                    val msg = when {
                        fallback != null -> "已删除「${config.name}」，已自动切换至「${fallback.name}」"
                        else -> "已删除「${config.name}」"
                    }
                    _state.update {
                        it.copy(
                            scanProgress = if (config.isActive) SiteScanProgress() else it.scanProgress,
                            cooldownSites = repository.getCooldownSiteKeys(),
                            message = msg
                        )
                    }
                }
                .onFailure { err ->
                    _state.update { it.copy(message = "删除失败：${err.message}") }
                }
        }
    }

    fun startCompatibilityScan() {
        if (scanJob?.isActive == true) return
        scanJob = viewModelScope.launch {
            try {
                val finalState = repository.scanActiveSitesCompatibility { progress ->
                    _state.update {
                        it.copy(
                            scanProgress = progress,
                            cooldownSites = repository.getCooldownSiteKeys()
                        )
                    }
                }
                _state.update {
                    it.copy(
                        scanProgress = finalState,
                        cooldownSites = repository.getCooldownSiteKeys(),
                        message = "扫描完成：成功 ${finalState.succeeded} / 失败 ${finalState.failed} / JS 跳过 ${finalState.skippedJs}"
                    )
                }
            } catch (_: CancellationException) {
                _state.update {
                    it.copy(
                        scanProgress = it.scanProgress.copy(running = false, cancelled = true, currentSiteName = ""),
                        cooldownSites = repository.getCooldownSiteKeys(),
                        message = "已取消扫描（已完成 ${it.scanProgress.completed}/${it.scanProgress.total}）"
                    )
                }
            } catch (err: Throwable) {
                _state.update {
                    it.copy(
                        scanProgress = it.scanProgress.copy(running = false, currentSiteName = ""),
                        message = "扫描异常：${err.message}"
                    )
                }
            }
        }
    }

    fun cancelCompatibilityScan() {
        scanJob?.cancel()
    }

    fun buildScanReportText(): String {
        val p = _state.value.scanProgress
        val activeName = _state.value.configs.firstOrNull { it.isActive }?.name ?: "未知配置"
        return buildString {
            appendLine("=== 掌灯站点兼容扫描报告 ===")
            appendLine("配置: $activeName | 进度: ${p.completed}/${p.total} (cancelled=${p.cancelled})")
            appendLine("成功: ${p.succeeded} | 失败: ${p.failed} | JS跳过: ${p.skippedJs}")
            val topFails = p.failureTopCategories()
            if (topFails.isNotEmpty()) {
                appendLine("失败原因 Top 分类:")
                topFails.forEach { (cat, cnt) -> appendLine("  - ${cat.label}: $cnt") }
            }
            val missingApi = p.results.values.filter { it.category == SiteScanCategory.MISSING_HOST_API }
            if (missingApi.isNotEmpty()) {
                appendLine("宿主 API 缺失明细:")
                missingApi.forEach { appendLine("  - ${it.siteKey} (${it.api}): ${it.detail}") }
            }
            val localProxy = p.results.values.filter { it.category == SiteScanCategory.LOCAL_PROXY }
            if (localProxy.isNotEmpty()) {
                appendLine("依赖本地代理 (127.0.0.1:9978/proxy) 站点 (${localProxy.size}):")
                localProxy.forEach { appendLine("  - ${it.siteKey} | ${it.siteName}") }
            }
            val okSites = p.results.values.filter { it.category == SiteScanCategory.OK }.sortedBy { it.latencyMs ?: Int.MAX_VALUE }
            if (okSites.isNotEmpty()) {
                appendLine("正常站点 Top 15 (共 ${okSites.size}):")
                okSites.take(15).forEach {
                    appendLine("  - ${it.siteKey} | ${it.siteName} | ${it.api} | ${it.latencyMs ?: -1}ms | ${it.detail}")
                }
            }
        }
    }

    fun runType3Spike() {
        viewModelScope.launch {
            _state.update { it.copy(busy = true, spikeReport = null) }
            val report = runCatching { repository.runType3SpikeDiagnostic() }
                .getOrElse { "尖峰自检异常：${it.javaClass.name}: ${it.message}" }
            _state.update { it.copy(busy = false, spikeReport = report) }
        }
    }

    fun dismissSpikeReport() {
        _state.update { it.copy(spikeReport = null) }
    }

    fun saveTmdb(baseUrl: String, imageUrl: String, apiKey: String) {
        viewModelScope.launch {
            repository.updateTmdbSettings(baseUrl, imageUrl, apiKey)
            _state.update { it.copy(tmdbBaseUrl = baseUrl, tmdbImageUrl = imageUrl, tmdbApiKey = apiKey, message = "TMDB 配置已保存，返回首页自动刷新") }
        }
    }

    fun testTmdb(baseUrl: String, apiKey: String) {
        viewModelScope.launch {
            _state.update { it.copy(busy = true) }
            val res = repository.testTmdbConnection(baseUrl, apiKey)
            _state.update {
                it.copy(
                    busy = false,
                    message = res.getOrElse { e -> e.message ?: "连接失败" }
                )
            }
        }
    }

    suspend fun getRawJson(configId: String): String? = repository.getSourceConfigRawJson(configId)

    fun importSourceBundle(entries: List<SharedSourceBundleEntry>) {
        if (entries.isEmpty()) return
        viewModelScope.launch {
            _state.update { it.copy(busy = true, multiRepos = emptyList()) }
            var ok = 0
            var fail = 0
            entries.forEach { entry ->
                val res = runCatching {
                    if (entry.rawJson.isNotBlank()) {
                        repository.importConfigFromJson(
                            entry.rawJson,
                            entry.url.ifBlank { "share://${entry.name}" },
                            entry.name
                        )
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
            val msg = if (fail > 0) "已导入 $ok 个影视源，$fail 个失败" else "导入成功：已批量导入 $ok 个影视源并刷新首页"
            _state.update { it.copy(busy = false, message = msg) }
        }
    }

    suspend fun buildAllBundleEntries(): List<SharedSourceBundleEntry> =
        _state.value.configs.map { cfg ->
            val isHttp = cfg.url.startsWith("http://", true) || cfg.url.startsWith("https://", true)
            SharedSourceBundleEntry(
                name = cfg.name,
                url = if (isHttp) cfg.url else "",
                rawJson = if (!isHttp) repository.getSourceConfigRawJson(cfg.id).orEmpty() else ""
            )
        }.filter { it.url.isNotBlank() || it.rawJson.isNotBlank() }

    fun updateConfig(configId: String, newName: String, newUrl: String?) {
        viewModelScope.launch {
            _state.update { it.copy(busy = true) }
            runCatching { repository.updateSourceConfig(configId, newName, newUrl) }
                .onSuccess { shouldRefreshHome ->
                    val trimmed = newName.trim()
                    _state.update { it.copy(busy = false, message = "已更新「$trimmed」") }
                    if (shouldRefreshHome) {
                        repository.launchHomeRefreshInBackground(BuildConfig.TMDB_API_KEY, forceRestart = true)
                    }
                }
                .onFailure { err ->
                    _state.update { it.copy(busy = false, message = "保存失败：${err.message ?: "请检查名称或地址"}") }
                }
        }
    }

    fun consumeMessage() {
        _state.update { it.copy(message = null) }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SourcesScreen(
    onBack: () -> Unit,
    initialTab: Int = 0,
    viewModel: SourcesViewModel = hiltViewModel()
) {
    val state by viewModel.state.collectAsState()
    val snackbar = remember { SnackbarHostState() }
    val clipboard = LocalClipboardManager.current
    val context = LocalContext.current
    var activeTab by remember(initialTab) { mutableIntStateOf(initialTab.coerceIn(0, 1)) }
    var nameInput by remember { mutableStateOf("") }
    var urlInput by remember { mutableStateOf("") }
    var detectedClipUrl by remember { mutableStateOf<String?>(null) }
    var detectedSharedSource by remember { mutableStateOf<SharedSourcePayload?>(null) }
    var detectedSharedBundle by remember { mutableStateOf<List<SharedSourceBundleEntry>?>(null) }
    var pendingBundleConfirm by remember { mutableStateOf<List<SharedSourceBundleEntry>?>(null) }
    var showAddSheet by remember { mutableStateOf(false) }
    var showBatchShareSheet by remember { mutableStateOf(false) }
    var sitesExpanded by remember { mutableStateOf(false) }
    var pendingShareConfig by remember { mutableStateOf<SourceConfig?>(null) }
    var pendingShareRawJson by remember { mutableStateOf<String?>(null) }
    val uiScope = rememberCoroutineScope()
    var tmdbBase by remember(state.tmdbBaseUrl) { mutableStateOf(state.tmdbBaseUrl) }
    var tmdbImg by remember(state.tmdbImageUrl) { mutableStateOf(state.tmdbImageUrl) }
    var tmdbKey by remember(state.tmdbApiKey) { mutableStateOf(state.tmdbApiKey) }
    var pendingDelete by remember { mutableStateOf<SourceConfig?>(null) }
    var pendingEditConfig by remember { mutableStateOf<SourceConfig?>(null) }
    var siteFilter by remember { mutableStateOf("全部") }

    // Smart clipboard bundle / single shared source / URL detection
    LaunchedEffect(activeTab) {
        if (activeTab == 0) {
            val clip = clipboard.getText()?.text?.trim().orEmpty()
            val bundle = SourceShareHelper.parseSharedBundleText(clip)
            val shared = if (bundle == null) SourceShareHelper.parseSharedSourceText(clip) else null
            when {
                bundle != null -> {
                    detectedSharedBundle = bundle
                    detectedSharedSource = null
                    detectedClipUrl = null
                }
                shared != null && shared.url != urlInput -> {
                    detectedSharedBundle = null
                    detectedSharedSource = shared
                    detectedClipUrl = null
                }
                (clip.startsWith("http://", true) || clip.startsWith("https://", true)) &&
                    clip.length < 500 &&
                    clip != urlInput -> {
                    detectedSharedBundle = null
                    detectedSharedSource = null
                    detectedClipUrl = clip
                }
            }
        }
    }

    val qrLauncher = rememberLauncherForActivityResult(ScanContract()) { res ->
        val content = res.contents?.trim().orEmpty()
        val bundle = SourceShareHelper.parseSharedBundleText(content)
        if (bundle != null) {
            pendingBundleConfirm = bundle
            return@rememberLauncherForActivityResult
        }
        val shared = SourceShareHelper.parseSharedSourceText(content)
        if (shared != null) {
            nameInput = shared.name
            urlInput = shared.url
            showAddSheet = false
            viewModel.requestImportUrl(shared.url, shared.name)
        } else if (content.startsWith("http://", true) || content.startsWith("https://", true)) {
            urlInput = content
            showAddSheet = false
            viewModel.requestImportUrl(content, nameInput)
        }
    }

    val fileLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            val raw = runCatching {
                context.contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            }.getOrDefault("")
            val bundle = SourceShareHelper.parseSharedBundleJson(raw)
            if (bundle != null) {
                showAddSheet = false
                pendingBundleConfirm = bundle
            } else {
                val name = uri.lastPathSegment?.substringAfterLast('/')?.ifBlank { "本地配置" } ?: "本地配置"
                showAddSheet = false
                viewModel.importLocalJson(raw, name)
            }
        }
    }

    LaunchedEffect(state.message) {
        state.message?.let { msg ->
            if (msg.startsWith("导入成功")) {
                nameInput = ""
                urlInput = ""
                showAddSheet = false
            }
            snackbar.showSnackbar(msg)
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
                        if (activeTab == 0) "影视源设置" else "TMDB 元数据",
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
                    if (activeTab == 0 && state.configs.isNotEmpty()) {
                        IconButton(onClick = { showBatchShareSheet = true }) {
                            Icon(Icons.Default.Share, contentDescription = "批量分享全部源", tint = ReelColors.Lamp)
                        }
                        if (state.scanProgress.running) {
                            IconButton(onClick = { viewModel.cancelCompatibilityScan() }) {
                                Icon(Icons.Default.Close, contentDescription = "取消扫描", tint = ReelColors.LiveRed)
                            }
                        } else {
                            IconButton(
                                enabled = !state.busy,
                                onClick = { viewModel.startCompatibilityScan() }
                            ) {
                                Icon(Icons.Default.Speed, contentDescription = "站点测速", tint = ReelColors.Paper)
                            }
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = ReelColors.Ink)
            )
        },
        floatingActionButton = {
            if (activeTab == 0) {
                ExtendedFloatingActionButton(
                    onClick = { showAddSheet = true },
                    containerColor = ReelColors.Lamp,
                    contentColor = ReelColors.LampInk,
                    icon = { Icon(Icons.Default.Add, contentDescription = null) },
                    text = { Text("添加影视源", color = ReelColors.LampInk, fontWeight = FontWeight.Bold) }
                )
            }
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
            modifier = Modifier.widthIn(max = 760.dp).fillMaxSize(),
            contentPadding = PaddingValues(top = 8.dp, bottom = 96.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            if (activeTab == 0) {
                // Smart Clipboard Detection Banner (only visible when actionable)
                if (detectedSharedBundle != null) {
                    val bundle = detectedSharedBundle!!
                    item(key = "clip_bundle") {
                        Surface(
                            color = ReelColors.Lamp.copy(alpha = 0.14f),
                            shape = RoundedCornerShape(14.dp),
                            border = BorderStroke(1.dp, ReelColors.Lamp.copy(alpha = 0.55f)),
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp)
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Icon(Icons.Default.Share, contentDescription = null, tint = ReelColors.Lamp, modifier = Modifier.size(18.dp))
                                Column(Modifier.weight(1f)) {
                                    Text("检测到 ${bundle.size} 个好友分享的影视源", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = ReelColors.Lamp)
                                    Text(bundle.joinToString(" · ") { it.name }, fontSize = 11.5.sp, color = ReelColors.Dim, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                                TextButton(onClick = {
                                    detectedSharedBundle = null
                                    pendingBundleConfirm = bundle
                                }) { Text("批量导入", color = ReelColors.Lamp, fontWeight = FontWeight.Bold) }
                            }
                        }
                    }
                } else if (detectedSharedSource != null) {
                    val s = detectedSharedSource!!
                    item(key = "clip_single") {
                        Surface(
                            color = ReelColors.Lamp.copy(alpha = 0.14f),
                            shape = RoundedCornerShape(14.dp),
                            border = BorderStroke(1.dp, ReelColors.Lamp.copy(alpha = 0.55f)),
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp)
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Icon(Icons.Default.Share, contentDescription = null, tint = ReelColors.Lamp, modifier = Modifier.size(18.dp))
                                Column(Modifier.weight(1f)) {
                                    Text("检测到分享源：${s.name}", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = ReelColors.Lamp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(s.url, fontSize = 11.5.sp, color = ReelColors.Dim, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                                TextButton(onClick = {
                                    detectedSharedSource = null
                                    viewModel.requestImportUrl(s.url, s.name)
                                }) { Text("一键导入", color = ReelColors.Lamp, fontWeight = FontWeight.Bold) }
                            }
                        }
                    }
                } else if (detectedClipUrl != null) {
                    item(key = "clip_url") {
                        Surface(
                            color = ReelColors.Lamp.copy(alpha = 0.12f),
                            shape = RoundedCornerShape(14.dp),
                            border = BorderStroke(1.dp, ReelColors.Lamp.copy(alpha = 0.48f)),
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp)
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Icon(Icons.Default.ContentPaste, contentDescription = null, tint = ReelColors.Lamp, modifier = Modifier.size(18.dp))
                                Column(Modifier.weight(1f)) {
                                    Text("检测到剪贴板源地址", fontSize = 13.sp, fontWeight = FontWeight.Medium, color = ReelColors.Lamp)
                                    Text(detectedClipUrl!!, fontSize = 11.5.sp, color = ReelColors.Dim, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                                TextButton(onClick = {
                                    urlInput = detectedClipUrl!!
                                    detectedClipUrl = null
                                    showAddSheet = true
                                }) { Text("导入", color = ReelColors.Lamp, fontWeight = FontWeight.Bold) }
                            }
                        }
                    }
                }

                // Compatibility scan progress / summary card
                if (state.scanProgress.total > 0) {
                    val p = state.scanProgress
                    item(key = "scan_summary") {
                        Surface(
                            color = ReelColors.Ink2,
                            shape = RoundedCornerShape(14.dp),
                            border = BorderStroke(1.dp, ReelColors.Line),
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp)
                        ) {
                            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = when {
                                            p.running -> "站点测速中 (${p.completed}/${p.total})"
                                            p.cancelled -> "测速已取消 (${p.completed}/${p.total})"
                                            else -> "测速结果 (${p.completed}/${p.total})"
                                        },
                                        fontSize = 13.5.sp,
                                        fontWeight = FontWeight.Medium,
                                        color = ReelColors.Paper
                                    )
                                    if (!p.running) {
                                        TextButton(
                                            onClick = { clipboard.setText(AnnotatedString(viewModel.buildScanReportText())) },
                                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp)
                                        ) { Text("复制报告", fontSize = 12.sp, color = ReelColors.Lamp) }
                                    }
                                }
                                if (p.running && p.total > 0) {
                                    LinearProgressIndicator(
                                        progress = { p.completed.toFloat() / p.total.toFloat() },
                                        color = ReelColors.Lamp,
                                        trackColor = ReelColors.Ink3,
                                        modifier = Modifier.fillMaxWidth().height(3.dp)
                                    )
                                    if (p.currentSiteName.isNotBlank()) {
                                        Text("正在探活：${p.currentSiteName}", fontSize = 11.5.sp, color = ReelColors.Dim, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                }
                                Text("成功 ${p.succeeded}  ·  失败 ${p.failed}  ·  JS 跳过 ${p.skippedJs}", fontSize = 12.sp, color = ReelColors.Lamp)
                                val topFails = p.failureTopCategories()
                                if (topFails.isNotEmpty()) {
                                    Text(
                                        "失败分类：" + topFails.joinToString(" · ") { "${it.first.label} ${it.second}" },
                                        fontSize = 11.5.sp,
                                        color = ReelColors.Dim
                                    )
                                }
                            }
                        }
                    }
                }

                // Multi-repo picker if detected
                if (state.multiRepos.isNotEmpty()) {
                    item(key = "multi_repo_header") {
                        SectionHeader("选择子仓", "${state.multiRepos.size} 个")
                    }
                    items(state.multiRepos) { repo ->
                        Surface(
                            onClick = { viewModel.requestImportUrl(repo.url) },
                            color = ReelColors.Ink2,
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(1.dp, ReelColors.Line),
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp)
                        ) {
                            Column(Modifier.padding(14.dp)) {
                                Text(repo.name, color = ReelColors.Paper, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                                Text(repo.url, color = ReelColors.Faint, fontSize = 11.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }

                // Configuration-First Hero: Empty State OR Saved Source Cards
                if (state.configs.isEmpty()) {
                    item(key = "sources_empty") {
                        Surface(
                            color = ReelColors.Ink2,
                            shape = RoundedCornerShape(16.dp),
                            border = BorderStroke(1.dp, ReelColors.Line),
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp)
                        ) {
                            Column(
                                modifier = Modifier.padding(24.dp),
                                verticalArrangement = Arrangement.spacedBy(12.dp),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                Text(
                                    "还没有导入影视源",
                                    fontFamily = FontFamily.Serif,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 18.sp,
                                    color = ReelColors.Paper
                                )
                                Text(
                                    "掌灯为纯壳本地播放器，支持导入标准 JSON / MacCMS 影视源配置，也支持扫码或直接接收好友批量分享。",
                                    color = ReelColors.Dim,
                                    fontSize = 13.sp,
                                    lineHeight = 19.sp
                                )
                                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                                    Button(
                                        onClick = { showAddSheet = true },
                                        shape = RoundedCornerShape(22.dp),
                                        colors = ButtonDefaults.buttonColors(containerColor = ReelColors.Lamp, contentColor = ReelColors.LampInk),
                                        modifier = Modifier.weight(1f)
                                    ) { Text("添加源地址", fontWeight = FontWeight.Bold) }
                                    FilledTonalButton(
                                        onClick = {
                                            val opts = ScanOptions().apply {
                                                setCaptureActivity(PortraitCaptureActivity::class.java)
                                                setPrompt("对准影视源二维码扫描")
                                                setBeepEnabled(false)
                                                setOrientationLocked(true)
                                            }
                                            qrLauncher.launch(opts)
                                        },
                                        shape = RoundedCornerShape(22.dp),
                                        colors = ButtonDefaults.filledTonalButtonColors(containerColor = ReelColors.Ink3, contentColor = ReelColors.Paper),
                                        modifier = Modifier.weight(1f)
                                    ) { Text("扫码导入") }
                                }
                            }
                        }
                    }
                } else {
                    val enabledCount = state.configs.count { it.isActive }
                    item(key = "configs_header") {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = "已导入配置（$enabledCount / ${state.configs.size} 已启用）",
                                color = ReelColors.Lamp.copy(alpha = 0.9f),
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = if (enabledCount >= 2) "CMS 优先" else "支持多源同开",
                                color = ReelColors.Faint,
                                fontSize = 11.5.sp
                            )
                        }
                    }
                    items(state.configs, key = { it.id }) { cfg ->
                        val isZeroSite = cfg.sites.isEmpty() && cfg.lives.isEmpty()
                        Surface(
                            onClick = { if (!isZeroSite) viewModel.requestToggleConfig(cfg, !cfg.isActive) },
                            color = ReelColors.Ink2,
                            shape = RoundedCornerShape(16.dp),
                            border = BorderStroke(
                                1.dp,
                                when {
                                    isZeroSite -> ReelColors.LiveRed.copy(alpha = 0.65f)
                                    cfg.isActive -> ReelColors.Lamp.copy(alpha = 0.55f)
                                    else -> ReelColors.Line
                                }
                            ),
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp)
                        ) {
                            Column(Modifier.padding(horizontal = 16.dp, vertical = 14.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(Modifier.weight(1f)) {
                                        Text(
                                            cfg.name,
                                            fontSize = 15.5.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            color = ReelColors.Paper,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            cfg.url,
                                            fontSize = 11.5.sp,
                                            color = ReelColors.Faint,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.padding(top = 2.dp)
                                        )
                                    }
                                    Spacer(Modifier.width(8.dp))
                                    if (isZeroSite) {
                                        Text("无效", fontSize = 12.sp, color = ReelColors.LiveRed)
                                    } else {
                                        Switch(
                                            checked = cfg.isActive,
                                            onCheckedChange = { checked -> viewModel.requestToggleConfig(cfg, checked) },
                                            colors = SwitchDefaults.colors(
                                                checkedThumbColor = ReelColors.LampInk,
                                                checkedTrackColor = ReelColors.Lamp
                                            )
                                        )
                                    }
                                }
                                HorizontalDivider(color = ReelColors.Line, modifier = Modifier.padding(vertical = 10.dp))
                                val okCount = cfg.supportedSites().size
                                val jsCount = cfg.sites.count { it.isJsSpider() }
                                val skipCount = cfg.unsupportedSiteCount()
                                val summaryText = when {
                                    isZeroSite -> "0 个站点 · 无效配置，不可启用"
                                    jsCount > 0 -> "$okCount 可用 · $jsCount JS暂不支持 · ${cfg.lives.size} 直播"
                                    skipCount > 0 -> "$okCount 可用 · $skipCount 暂不支持 · ${cfg.lives.size} 直播"
                                    else -> "$okCount 个可用站点 · ${cfg.lives.size} 个直播源"
                                }
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text(
                                        summaryText,
                                        fontSize = 12.sp,
                                        color = when {
                                            isZeroSite -> ReelColors.LiveRed
                                            okCount == 0 && skipCount > 0 -> ReelColors.Lamp
                                            else -> ReelColors.Dim
                                        },
                                        modifier = Modifier.weight(1f)
                                    )
                                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                        IconButton(
                                            onClick = { pendingEditConfig = cfg },
                                            modifier = Modifier.size(32.dp)
                                        ) {
                                            Icon(Icons.Default.Edit, contentDescription = "编辑源", tint = ReelColors.Dim, modifier = Modifier.size(17.dp))
                                        }
                                        IconButton(
                                            onClick = {
                                                pendingShareConfig = cfg
                                                pendingShareRawJson = null
                                                uiScope.launch { pendingShareRawJson = viewModel.getRawJson(cfg.id) }
                                            },
                                            modifier = Modifier.size(32.dp)
                                        ) {
                                            Icon(Icons.Default.Share, contentDescription = "分享源", tint = ReelColors.Lamp, modifier = Modifier.size(17.dp))
                                        }
                                        IconButton(
                                            onClick = { pendingDelete = cfg },
                                            modifier = Modifier.size(32.dp)
                                        ) {
                                            Icon(Icons.Default.DeleteOutline, contentDescription = "删除配置", tint = ReelColors.Faint, modifier = Modifier.size(18.dp))
                                        }
                                    }
                                }
                            }
                        }
                    }

                    // Collapsible Site Health Details (Collapsed by default so screen stays calm & scannable)
                    val activeSites = state.configs.filter { it.isActive }.flatMap { it.sites }.distinctBy { it.key }
                    if (activeSites.isNotEmpty()) {
                        val cooldownCount = activeSites.count { it.key in state.cooldownSites }
                        val normalCount = activeSites.count { it.isSupportedInM2() && it.key !in state.cooldownSites }
                        item(key = "sites_collapse_card") {
                            Surface(
                                color = ReelColors.Ink2,
                                shape = RoundedCornerShape(16.dp),
                                border = BorderStroke(1.dp, ReelColors.Line),
                                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp)
                            ) {
                                Column {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clickable { sitesExpanded = !sitesExpanded }
                                            .padding(horizontal = 16.dp, vertical = 14.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Column(Modifier.weight(1f)) {
                                            Text("站点健康明细", fontSize = 14.5.sp, fontWeight = FontWeight.Medium, color = ReelColors.Paper)
                                            Text("共 ${activeSites.size} 个站点 · 正常 $normalCount · 冷却 $cooldownCount", fontSize = 12.sp, color = ReelColors.Dim)
                                        }
                                        Icon(
                                            if (sitesExpanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                                            contentDescription = if (sitesExpanded) "收起" else "展开",
                                            tint = ReelColors.Lamp
                                        )
                                    }
                                    AnimatedVisibility(visible = sitesExpanded) {
                                        val siteFilters = listOf("全部", "正常", "冷却中", "异常")
                                        val isErrorCategory: (SiteScanCategory?) -> Boolean = { cat ->
                                            cat != null && cat != SiteScanCategory.OK && cat != SiteScanCategory.JS_UNSUPPORTED && cat != SiteScanCategory.UNSUPPORTED_TYPE
                                        }
                                        val filteredSites = when (siteFilter) {
                                            "正常" -> activeSites.filter { it.key !in state.cooldownSites && !isErrorCategory(state.scanProgress.results[it.key]?.category) && it.isSupportedInM2() }
                                            "冷却中" -> activeSites.filter { it.key in state.cooldownSites }
                                            "异常" -> activeSites.filter { isErrorCategory(state.scanProgress.results[it.key]?.category) || !it.isSupportedInM2() }
                                            else -> activeSites
                                        }
                                        Column(modifier = Modifier.padding(bottom = 8.dp)) {
                                            Row(
                                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                                            ) {
                                                siteFilters.forEach { f ->
                                                    val selected = f == siteFilter
                                                    FilterChip(
                                                        selected = selected,
                                                        onClick = { siteFilter = f },
                                                        label = { Text(f, fontSize = 11.5.sp) },
                                                        colors = FilterChipDefaults.filterChipColors(
                                                            selectedContainerColor = ReelColors.Lamp.copy(alpha = 0.18f),
                                                            selectedLabelColor = ReelColors.Lamp,
                                                            containerColor = ReelColors.Ink3,
                                                            labelColor = ReelColors.Dim
                                                        )
                                                    )
                                                }
                                            }
                                            filteredSites.forEachIndexed { idx, site ->
                                                val scanRes = state.scanProgress.results[site.key]
                                                val isCooldown = site.key in state.cooldownSites
                                                Row(
                                                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                                ) {
                                                    Text(
                                                        site.name,
                                                        fontSize = 13.5.sp,
                                                        color = if (site.isSupportedInM2() && !isCooldown) ReelColors.Paper else ReelColors.Faint,
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis,
                                                        modifier = Modifier.weight(1f)
                                                    )
                                                    Text(
                                                        text = if (isCooldown) "异常 · 已冷却" else site.supportStatusLabel(),
                                                        fontSize = 11.sp,
                                                        color = if (isCooldown) ReelColors.LiveRed else if (site.isSupportedInM2()) ReelColors.Dim else ReelColors.Lamp
                                                    )
                                                    if (scanRes != null) {
                                                        Text(
                                                            text = if (scanRes.category == SiteScanCategory.OK) scanRes.latencyMs?.let { "${it}ms" } ?: "正常" else scanRes.category.label,
                                                            fontSize = 11.5.sp,
                                                            color = when (scanRes.category) {
                                                                SiteScanCategory.OK -> if ((scanRes.latencyMs ?: 0) < 1200) ReelColors.FastGreen else ReelColors.Dim
                                                                SiteScanCategory.JS_UNSUPPORTED, SiteScanCategory.LOCAL_PROXY -> ReelColors.Lamp
                                                                else -> ReelColors.LiveRed
                                                            }
                                                        )
                                                    }
                                                }
                                                if (idx < filteredSites.lastIndex) {
                                                    HorizontalDivider(color = ReelColors.Line, modifier = Modifier.padding(horizontal = 16.dp))
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                if (BuildConfig.DEBUG && state.configs.isNotEmpty()) {
                    item(key = "debug_spike") {
                        TextButton(
                            onClick = { viewModel.runType3Spike() },
                            enabled = !state.busy && !state.scanProgress.running,
                            modifier = Modifier.padding(horizontal = 16.dp)
                        ) {
                            Text(if (state.busy) "正在执行尖峰自检…" else "Type3 尖峰自检 (Debug)", color = ReelColors.Dim, fontSize = 12.sp)
                        }
                    }
                }
            } else {
                // TMDB Mirror / API Key Settings
                item(key = "tmdb_card") {
                    Surface(
                        color = ReelColors.Ink2,
                        shape = RoundedCornerShape(16.dp),
                        border = BorderStroke(1.dp, ReelColors.Line),
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp)
                    ) {
                        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            Text("TMDB 元数据与镜像", fontFamily = FontFamily.Serif, fontWeight = FontWeight.Bold, fontSize = 17.sp, color = ReelColors.Paper)
                            Text("用于高清剧照与每日推荐，不填亦可正常使用。", fontSize = 12.5.sp, color = ReelColors.Dim)
                            if (state.tmdbLoaded) {
                                OutlinedTextField(
                                    value = tmdbKey,
                                    onValueChange = { tmdbKey = it },
                                    label = { Text("TMDB API Key 或 Read Access Token") },
                                    singleLine = true,
                                    modifier = Modifier.fillMaxWidth()
                                )
                                OutlinedTextField(
                                    value = tmdbBase,
                                    onValueChange = { tmdbBase = it },
                                    label = { Text("API 镜像地址") },
                                    singleLine = true,
                                    modifier = Modifier.fillMaxWidth()
                                )
                                OutlinedTextField(
                                    value = tmdbImg,
                                    onValueChange = { tmdbImg = it },
                                    label = { Text("图片镜像地址") },
                                    singleLine = true,
                                    modifier = Modifier.fillMaxWidth()
                                )
                                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                                    Button(
                                        onClick = { viewModel.saveTmdb(tmdbBase, tmdbImg, tmdbKey) },
                                        shape = RoundedCornerShape(22.dp),
                                        colors = ButtonDefaults.buttonColors(containerColor = ReelColors.Lamp, contentColor = ReelColors.LampInk),
                                        modifier = Modifier.weight(1f)
                                    ) { Text("保存设置", fontWeight = FontWeight.Bold) }
                                    FilledTonalButton(
                                        onClick = { viewModel.testTmdb(tmdbBase, tmdbKey) },
                                        enabled = !state.busy,
                                        shape = RoundedCornerShape(22.dp),
                                        colors = ButtonDefaults.filledTonalButtonColors(containerColor = ReelColors.Ink3, contentColor = ReelColors.Paper),
                                        modifier = Modifier.weight(1f)
                                    ) { Text("测试连接") }
                                }
                            }
                        }
                    }
                }
            }
        }
        }
    }

    // M3 Bottom Sheet: Add Source (keeps main page uncluttered)
    if (showAddSheet) {
        ModalBottomSheet(
            onDismissRequest = { showAddSheet = false },
            sheetMaxWidth = 540.dp,
            containerColor = ReelColors.Ink2,
            contentColor = ReelColors.Paper
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 8.dp)
                    .navigationBarsPadding(),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text("添加影视源", fontFamily = FontFamily.Serif, fontWeight = FontWeight.Bold, fontSize = 19.sp, color = ReelColors.Paper)
                OutlinedTextField(
                    value = nameInput,
                    onValueChange = { nameInput = it },
                    label = { Text("源名称（可选）") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = urlInput,
                    onValueChange = { urlInput = it },
                    label = { Text("源地址") },
                    placeholder = { Text("https://…/config.json", color = ReelColors.Faint) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Button(
                    onClick = { viewModel.requestImportUrl(urlInput, nameInput) },
                    enabled = !state.busy && urlInput.isNotBlank(),
                    shape = RoundedCornerShape(22.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = ReelColors.Lamp, contentColor = ReelColors.LampInk),
                    modifier = Modifier.fillMaxWidth().height(46.dp)
                ) { Text("导入配置", fontWeight = FontWeight.Bold) }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                    FilledTonalButton(
                        onClick = {
                            val opts = ScanOptions().apply {
                                setCaptureActivity(PortraitCaptureActivity::class.java)
                                setPrompt("对准影视源或合集二维码扫描")
                                setBeepEnabled(false)
                                setOrientationLocked(true)
                            }
                            qrLauncher.launch(opts)
                        },
                        enabled = !state.busy,
                        shape = RoundedCornerShape(22.dp),
                        colors = ButtonDefaults.filledTonalButtonColors(containerColor = ReelColors.Ink3, contentColor = ReelColors.Paper),
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Default.QrCodeScanner, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("扫码导入")
                    }
                    FilledTonalButton(
                        onClick = { fileLauncher.launch(arrayOf("application/json", "text/plain", "*/*")) },
                        enabled = !state.busy,
                        shape = RoundedCornerShape(22.dp),
                        colors = ButtonDefaults.filledTonalButtonColors(containerColor = ReelColors.Ink3, contentColor = ReelColors.Paper),
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Default.FolderOpen, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("本地 JSON")
                    }
                }
                Text(
                    "支持标准 CMS（Type 0/1）与 Type 3 Jar 爬虫源，Jar 加载前自动校验 MD5。",
                    fontSize = 11.5.sp,
                    color = ReelColors.Faint
                )
                Spacer(Modifier.height(6.dp))
            }
        }
    }

    // M3 Bottom Sheet: Batch Share ALL Sources (Feature #4)
    if (showBatchShareSheet) {
        val httpPayloads = remember(state.configs) {
            state.configs.filter {
                it.url.startsWith("http://", true) || it.url.startsWith("https://", true)
            }.map { SharedSourcePayload(it.name, it.url) }
        }
        val batchQrBmp = remember(httpPayloads) {
            SourceShareHelper.generateBundleQrBitmap(httpPayloads, 460)
        }
        var bundleEntries by remember { mutableStateOf<List<SharedSourceBundleEntry>?>(null) }
        LaunchedEffect(state.configs) {
            bundleEntries = viewModel.buildAllBundleEntries()
        }
        ModalBottomSheet(
            onDismissRequest = { showBatchShareSheet = false },
            sheetMaxWidth = 540.dp,
            containerColor = ReelColors.Ink2,
            contentColor = ReelColors.Paper
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 8.dp)
                    .navigationBarsPadding(),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    text = "批量分享全部源（共 ${state.configs.size} 个）",
                    fontFamily = FontFamily.Serif,
                    fontWeight = FontWeight.Bold,
                    fontSize = 18.sp,
                    color = ReelColors.Paper
                )
                if (httpPayloads.isNotEmpty()) {
                    if (batchQrBmp != null) {
                        Text("好友用掌灯扫描这一个二维码，即可一次性勾选导入全部 ${httpPayloads.size} 个线上源。", fontSize = 12.5.sp, color = ReelColors.Dim)
                        Box(
                            modifier = Modifier
                                .size(184.dp)
                                .align(Alignment.CenterHorizontally)
                                .background(androidx.compose.ui.graphics.Color.White, RoundedCornerShape(12.dp))
                                .padding(8.dp)
                        ) {
                            Image(
                                bitmap = batchQrBmp.asImageBitmap(),
                                contentDescription = "批量分享二维码",
                                modifier = Modifier.fillMaxSize()
                            )
                        }
                    } else {
                        Text("线上源数量较多超出单码容量，请直接发送下方口令或 .json 合集文件。", fontSize = 12.5.sp, color = ReelColors.Dim)
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = {
                                val msg = SourceShareHelper.shareBundleText(context, httpPayloads, ShareChannel.WECHAT_FRIEND)
                                showBatchShareSheet = false
                                uiScope.launch { snackbar.showSnackbar(msg) }
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = ReelColors.Lamp, contentColor = ReelColors.LampInk),
                            modifier = Modifier.weight(1f)
                        ) { Text("微信口令", fontWeight = FontWeight.Bold, fontSize = 13.sp) }
                        FilledTonalButton(
                            onClick = {
                                val msg = SourceShareHelper.shareBundleText(context, httpPayloads, ShareChannel.QQ_FRIEND)
                                showBatchShareSheet = false
                                uiScope.launch { snackbar.showSnackbar(msg) }
                            },
                            colors = ButtonDefaults.filledTonalButtonColors(containerColor = ReelColors.Ink3, contentColor = ReelColors.Paper),
                            modifier = Modifier.weight(1f)
                        ) { Text("QQ 口令", fontSize = 13.sp) }
                        OutlinedButton(
                            onClick = {
                                clipboard.setText(AnnotatedString(SourceShareHelper.buildBundleShareText(httpPayloads)))
                                showBatchShareSheet = false
                                uiScope.launch { snackbar.showSnackbar("已复制 ${httpPayloads.size} 个源的批量导入口令") }
                            },
                            modifier = Modifier.weight(1f)
                        ) { Text("复制口令", color = ReelColors.Lamp, fontSize = 13.sp) }
                    }
                }
                if (!bundleEntries.isNullOrEmpty()) {
                    HorizontalDivider(color = ReelColors.Line)
                    Text("打包全部（含本地 JSON 源）发送 .json 合集文件：", fontSize = 12.sp, color = ReelColors.Dim)
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = {
                                val msg = SourceShareHelper.shareBundleJsonFile(context, bundleEntries!!, ShareChannel.WECHAT_FRIEND)
                                showBatchShareSheet = false
                                uiScope.launch { snackbar.showSnackbar(msg) }
                            },
                            modifier = Modifier.weight(1f)
                        ) { Text("微信发 .json 合集", color = ReelColors.Paper, fontSize = 12.sp) }
                        OutlinedButton(
                            onClick = {
                                val msg = SourceShareHelper.shareBundleJsonFile(context, bundleEntries!!, ShareChannel.SYSTEM_MORE)
                                showBatchShareSheet = false
                                uiScope.launch { snackbar.showSnackbar(msg) }
                            },
                            modifier = Modifier.weight(1f)
                        ) { Text("更多发送 .json", color = ReelColors.Lamp, fontSize = 12.sp) }
                    }
                }
                Spacer(Modifier.height(8.dp))
            }
        }
    }

    // Batch import confirmation dialog (from QR scan or local .json bundle)
    pendingBundleConfirm?.let { entries ->
        var selectedIndices by remember(entries) { mutableStateOf(entries.indices.toSet()) }
        AlertDialog(
            onDismissRequest = { pendingBundleConfirm = null },
            containerColor = ReelColors.Ink2,
            title = { Text("批量导入 ${entries.size} 个影视源", fontFamily = FontFamily.Serif, fontWeight = FontWeight.Bold, color = ReelColors.Paper) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("勾选需要导入的源：", color = ReelColors.Dim, fontSize = 12.sp)
                    LazyColumn(modifier = Modifier.heightIn(max = 260.dp)) {
                        items(entries.indices.toList()) { idx ->
                            val item = entries[idx]
                            val checked = idx in selectedIndices
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Checkbox(
                                    checked = checked,
                                    onCheckedChange = { on ->
                                        selectedIndices = if (on) selectedIndices + idx else selectedIndices - idx
                                    },
                                    colors = CheckboxDefaults.colors(checkedColor = ReelColors.Lamp, checkmarkColor = ReelColors.LampInk)
                                )
                                Column(Modifier.weight(1f)) {
                                    Text(item.name, color = ReelColors.Paper, fontSize = 13.5.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(if (item.rawJson.isNotBlank()) "本地 JSON 配置" else item.url, color = ReelColors.Dim, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(
                    enabled = selectedIndices.isNotEmpty(),
                    onClick = {
                        val picked = entries.filterIndexed { i, _ -> i in selectedIndices }
                        pendingBundleConfirm = null
                        viewModel.importSourceBundle(picked)
                    }
                ) { Text("一键导入 ${selectedIndices.size} 个", color = ReelColors.Lamp, fontWeight = FontWeight.Bold) }
            },
            dismissButton = {
                TextButton(onClick = { pendingBundleConfirm = null }) { Text("取消", color = ReelColors.Dim) }
            }
        )
    }

    // First-load Jar security confirmation dialog (Red Line #3 & Task 9)
    state.pendingJarAction?.let {
        AlertDialog(
            onDismissRequest = { viewModel.dismissSpiderWarning() },
            containerColor = ReelColors.Ink2,
            title = {
                Text(
                    "第三方 Jar 爬虫安全提示",
                    fontFamily = FontFamily.Serif,
                    fontWeight = FontWeight.Bold,
                    color = ReelColors.Paper
                )
            },
            text = {
                Text(
                    "Type 3 爬虫源需要动态加载配置中指定的第三方 Jar 代码。掌灯仅会加载你导入配置所指向的 Jar，并在加载前校验 MD5、按配置隔离运行且不申请敏感系统权限。\n\n请确认该配置来源可信后再继续。",
                    color = ReelColors.Dim,
                    fontSize = 13.5.sp,
                    lineHeight = 20.sp
                )
            },
            confirmButton = {
                TextButton(onClick = { viewModel.confirmSpiderWarning() }) {
                    Text("确认可信并继续", color = ReelColors.Lamp, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { viewModel.dismissSpiderWarning() }) {
                    Text("取消", color = ReelColors.Dim)
                }
            }
        )
    }

    pendingShareConfig?.let { cfg ->
        @OptIn(ExperimentalMaterial3Api::class)
        ModalBottomSheet(
            onDismissRequest = { pendingShareConfig = null },
            sheetMaxWidth = 540.dp,
            containerColor = ReelColors.Ink2,
            contentColor = ReelColors.Paper
        ) {
            val isHttpSource = cfg.url.startsWith("http://", ignoreCase = true) || cfg.url.startsWith("https://", ignoreCase = true)
            val qrBmp = remember(cfg.id, cfg.name, cfg.url, isHttpSource) {
                if (isHttpSource) SourceShareHelper.generateSourceQrBitmap(cfg.name, cfg.url, 420) else null
            }
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 8.dp)
                    .navigationBarsPadding(),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    text = "分享影视源 · ${cfg.name}",
                    fontFamily = FontFamily.Serif,
                    fontWeight = FontWeight.Bold,
                    fontSize = 18.sp,
                    color = ReelColors.Paper
                )
                if (isHttpSource) {
                    Text(
                        text = "好友用「掌灯」扫码或复制口令打开 App，即可一键导入该源。",
                        fontSize = 12.5.sp,
                        color = ReelColors.Dim
                    )
                    if (qrBmp != null) {
                        Box(
                            modifier = Modifier
                                .size(176.dp)
                                .align(Alignment.CenterHorizontally)
                                .background(androidx.compose.ui.graphics.Color.White, RoundedCornerShape(10.dp))
                                .padding(8.dp)
                        ) {
                            Image(
                                bitmap = qrBmp.asImageBitmap(),
                                contentDescription = "分享影视源二维码",
                                modifier = Modifier.fillMaxSize()
                            )
                        }
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = {
                                val msg = SourceShareHelper.shareSourceUrl(context, cfg.name, cfg.url, ShareChannel.WECHAT_FRIEND)
                                pendingShareConfig = null
                                uiScope.launch { snackbar.showSnackbar(msg) }
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = ReelColors.Lamp, contentColor = ReelColors.LampInk),
                            modifier = Modifier.weight(1f)
                        ) { Text("微信好友", fontWeight = FontWeight.Bold, fontSize = 13.sp) }
                        OutlinedButton(
                            onClick = {
                                val msg = SourceShareHelper.shareSourceUrl(context, cfg.name, cfg.url, ShareChannel.QQ_FRIEND)
                                pendingShareConfig = null
                                uiScope.launch { snackbar.showSnackbar(msg) }
                            },
                            modifier = Modifier.weight(1f)
                        ) { Text("QQ 好友", color = ReelColors.Paper, fontSize = 13.sp) }
                        OutlinedButton(
                            onClick = {
                                clipboard.setText(AnnotatedString(SourceShareHelper.buildShareText(cfg.name, cfg.url)))
                                pendingShareConfig = null
                                uiScope.launch { snackbar.showSnackbar("已复制一键导入口令") }
                            },
                            modifier = Modifier.weight(1f)
                        ) { Text("复制口令", color = ReelColors.Lamp, fontSize = 13.sp) }
                    }
                } else {
                    Text(
                        text = "该源为本地 JSON 配置，可直接发送 .json 文件给朋友；对方点击文件选择「用掌灯打开」即可一键导入。",
                        fontSize = 12.5.sp,
                        lineHeight = 18.sp,
                        color = ReelColors.Dim
                    )
                }
                if (pendingShareRawJson != null) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = {
                                val msg = SourceShareHelper.shareSourceJsonFile(context, cfg.name, pendingShareRawJson!!, ShareChannel.WECHAT_FRIEND)
                                pendingShareConfig = null
                                uiScope.launch { snackbar.showSnackbar(msg) }
                            },
                            modifier = Modifier.weight(1f)
                        ) { Text("发送 .json（微信）", color = ReelColors.Paper, fontSize = 12.sp) }
                        OutlinedButton(
                            onClick = {
                                val msg = SourceShareHelper.shareSourceJsonFile(context, cfg.name, pendingShareRawJson!!, ShareChannel.SYSTEM_MORE)
                                pendingShareConfig = null
                                uiScope.launch { snackbar.showSnackbar(msg) }
                            },
                            modifier = Modifier.weight(1f)
                        ) { Text("更多发送 .json", color = ReelColors.Lamp, fontSize = 12.sp) }
                    }
                }
                Spacer(Modifier.height(10.dp))
            }
        }
    }

    pendingEditConfig?.let { cfg ->
        val isHttp = cfg.url.startsWith("http://", ignoreCase = true) || cfg.url.startsWith("https://", ignoreCase = true)
        var editName by remember(cfg.id) { mutableStateOf(cfg.name) }
        var editUrl by remember(cfg.id) { mutableStateOf(cfg.url) }
        AlertDialog(
            onDismissRequest = { pendingEditConfig = null },
            containerColor = ReelColors.Ink2,
            title = {
                Text(
                    "编辑影视源",
                    fontFamily = FontFamily.Serif,
                    fontWeight = FontWeight.Bold,
                    color = ReelColors.Paper
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = editName,
                        onValueChange = { editName = it },
                        label = { Text("源名称") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    if (isHttp) {
                        OutlinedTextField(
                            value = editUrl,
                            onValueChange = { editUrl = it },
                            label = { Text("源地址") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        Text(
                            "仅改名称会立即生效并同步；修改地址后会自动重新拉取并解析配置。",
                            fontSize = 11.5.sp,
                            color = ReelColors.Dim,
                            lineHeight = 17.sp
                        )
                    } else {
                        Text(
                            "本地配置（${cfg.url}），仅支持修改名称。",
                            fontSize = 11.5.sp,
                            color = ReelColors.Dim,
                            lineHeight = 17.sp
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(
                    enabled = editName.trim().isNotBlank() && (!isHttp || editUrl.trim().isNotBlank()) && !state.busy,
                    onClick = {
                        viewModel.updateConfig(cfg.id, editName, if (isHttp) editUrl else null)
                        pendingEditConfig = null
                    }
                ) {
                    Text("保存", color = ReelColors.Lamp, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingEditConfig = null }) {
                    Text("取消", color = ReelColors.Dim)
                }
            }
        )
    }

    pendingDelete?.let { cfg ->
        AlertDialog(
            onDismissRequest = { pendingDelete = null },
            containerColor = ReelColors.Ink2,
            title = {
                Text(
                    "删除配置源",
                    fontFamily = FontFamily.Serif,
                    fontWeight = FontWeight.Bold,
                    color = ReelColors.Paper
                )
            },
            text = {
                val hint = if (cfg.isActive) {
                    "确定要删除当前正在使用的「${cfg.name}」吗？删除后将清理该源的首页缓存与 Jar 缓存，并自动切换到其他可用配置（如有）。"
                } else {
                    "确定要删除「${cfg.name}」吗？删除后将一并清理该配置的 Jar 缓存。"
                }
                Text(hint, color = ReelColors.Dim, fontSize = 14.sp, lineHeight = 20.sp)
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        viewModel.deleteConfig(cfg)
                        pendingDelete = null
                    }
                ) {
                    Text("删除", color = ReelColors.LiveRed, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingDelete = null }) {
                    Text("取消", color = ReelColors.Dim)
                }
            }
        )
    }

    state.spikeReport?.let { report ->
        AlertDialog(
            onDismissRequest = { viewModel.dismissSpikeReport() },
            containerColor = ReelColors.Ink2,
            title = {
                Text(
                    "Type3 尖峰自检报告",
                    fontFamily = FontFamily.Serif,
                    fontWeight = FontWeight.Bold,
                    color = ReelColors.Paper
                )
            },
            text = {
                Column(
                    modifier = Modifier
                        .heightIn(max = 420.dp)
                        .verticalScroll(rememberScrollState())
                ) {
                    Text(
                        text = report,
                        fontSize = 11.5.sp,
                        lineHeight = 17.sp,
                        color = ReelColors.Paper,
                        fontFamily = FontFamily.Monospace
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        clipboard.setText(AnnotatedString(report))
                        viewModel.dismissSpikeReport()
                    }
                ) {
                    Text("复制报告", color = ReelColors.Lamp, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { viewModel.dismissSpikeReport() }) {
                    Text("关闭", color = ReelColors.Dim)
                }
            }
        )
    }
}
