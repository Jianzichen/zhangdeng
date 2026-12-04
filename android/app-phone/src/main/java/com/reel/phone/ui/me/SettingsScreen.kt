package com.reel.phone.ui.me

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.CleaningServices
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.ViewAgenda
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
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
import com.reel.core.database.prefs.ReelPreferences
import com.reel.core.designsystem.theme.ReelColors
import com.reel.phone.BuildConfig
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import javax.inject.Inject

data class AppUpdateInfo(
    val latestVersion: String,
    val downloadUrl: String,
    val releaseNotes: String = ""
)

data class SettingsUiState(
    val activeConfigName: String = "未导入",
    val tmdbConfigured: Boolean = false,
    val enabledHomeSectionCount: Int = 9,
    val cacheSizeText: String = "0 MB",
    val checkingUpdate: Boolean = false,
    val updateStatusText: String? = null,
    val availableUpdate: AppUpdateInfo? = null,
    val message: String? = null
)

@HiltViewModel
class SettingsViewModel @Inject constructor(
    @ApplicationContext private val appContext: Context,
    private val repository: MediaRepository,
    private val prefs: ReelPreferences,
    private val okHttpClient: OkHttpClient
) : ViewModel() {
    private val _cacheSizeText = MutableStateFlow("计算中…")
    private val _checkingUpdate = MutableStateFlow(false)
    private val _updateStatusText = MutableStateFlow<String?>(null)
    private val _availableUpdate = MutableStateFlow<AppUpdateInfo?>(null)
    private val _message = MutableStateFlow<String?>(null)

    val state: StateFlow<SettingsUiState> = combine(
        repository.observeSourceConfigs(),
        combine(prefs.tmdbApiKey, repository.observeHomeSectionPrefs()) { key, homePrefs -> key to homePrefs },
        _cacheSizeText,
        combine(_checkingUpdate, _availableUpdate) { checking, upd -> checking to upd },
        combine(_updateStatusText, _message) { u, m -> u to m }
    ) { cfgs, (tmdbKey, homePrefs), cacheText, (checking, upd), (updateText, msg) ->
        val enabled = cfgs.filter { it.isActive }
        val activeSummary = when {
            enabled.isEmpty() -> "未导入"
            enabled.size == 1 -> enabled.first().name
            else -> "已启用 ${enabled.size} 个源"
        }
        SettingsUiState(
            activeConfigName = activeSummary,
            tmdbConfigured = tmdbKey.isNotBlank(),
            enabledHomeSectionCount = homePrefs.count { it.enabled },
            cacheSizeText = cacheText,
            checkingUpdate = checking,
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
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val req = Request.Builder()
                        .url("https://api.github.com/repos/Jianzichen/zhangdeng/releases/latest")
                        .header("Accept", "application/vnd.github+json")
                        .header("User-Agent", "zhangdeng-android/${BuildConfig.VERSION_NAME}")
                        .build()
                    okHttpClient.newCall(req).execute().use { resp ->
                        if (!resp.isSuccessful) error("HTTP ${resp.code}")
                        val body = resp.body?.string().orEmpty()
                        val obj = JSONObject(body)
                        val tag = obj.optString("tag_name", "").trim()
                        val htmlUrl = obj.optString("html_url", "https://github.com/Jianzichen/zhangdeng/releases")
                        val notes = obj.optString("body", "").trim()
                        var apkUrl = htmlUrl
                        val assets = obj.optJSONArray("assets")
                        if (assets != null) {
                            for (i in 0 until assets.length()) {
                                val a = assets.optJSONObject(i) ?: continue
                                if (a.optString("name", "").endsWith(".apk", ignoreCase = true)) {
                                    val dl = a.optString("browser_download_url", "")
                                    if (dl.isNotBlank()) {
                                        apkUrl = dl
                                        break
                                    }
                                }
                            }
                        }
                        Triple(tag, apkUrl, notes)
                    }
                }
            }
            _checkingUpdate.value = false
            result.onSuccess { (tag, apkUrl, notes) ->
                val remoteVer = tag.removePrefix("v").removePrefix("V")
                if (remoteVer.isNotBlank() && compareVersions(remoteVer, BuildConfig.VERSION_NAME) > 0) {
                    _availableUpdate.value = AppUpdateInfo(
                        latestVersion = remoteVer,
                        downloadUrl = apkUrl,
                        releaseNotes = notes.lines().take(5).joinToString("\n")
                    )
                    _updateStatusText.value = "发现新版本 v$remoteVer"
                } else {
                    _updateStatusText.value = "当前已是最新版本（v${BuildConfig.VERSION_NAME}）"
                }
            }.onFailure {
                _updateStatusText.value = "检查更新失败，请检查网络后重试"
            }
        }
    }

    fun resetUpdateStatus() {
        _updateStatusText.value = null
        _availableUpdate.value = null
    }

    private fun compareVersions(a: String, b: String): Int {
        val pa = a.split(".").map { it.takeWhile(Char::isDigit).toIntOrNull() ?: 0 }
        val pb = b.split(".").map { it.takeWhile(Char::isDigit).toIntOrNull() ?: 0 }
        val maxLen = maxOf(pa.size, pb.size)
        for (i in 0 until maxLen) {
            val va = pa.getOrElse(i) { 0 }
            val vb = pb.getOrElse(i) { 0 }
            if (va != vb) return va.compareTo(vb)
        }
        return 0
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

@Composable
fun SettingsScreen(
    onBack: () -> Unit,
    onOpenSources: (initialTab: Int) -> Unit,
    onOpenHomeSections: () -> Unit,
    viewModel: SettingsViewModel = hiltViewModel()
) {
    val state by viewModel.state.collectAsState()
    val context = LocalContext.current
    val snackbar = remember { SnackbarHostState() }
    var confirmClearCache by remember { mutableStateOf(false) }
    var showAboutDialog by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) { viewModel.refreshCacheSize() }
    LaunchedEffect(state.message) {
        state.message?.let {
            snackbar.showSnackbar(it)
            viewModel.consumeMessage()
        }
    }

    Scaffold(
        containerColor = ReelColors.Ink,
        snackbarHost = { SnackbarHost(snackbar) }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(ReelColors.Ink)
                .padding(padding)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回", tint = ReelColors.Paper)
                }
                Text(
                    text = "设置",
                    fontFamily = FontFamily.Serif,
                    fontWeight = FontWeight.Bold,
                    fontSize = 21.sp,
                    color = ReelColors.Paper
                )
            }

            LazyColumn(
                contentPadding = PaddingValues(horizontal = 20.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.weight(1f)
            ) {
                item {
                    SettingsRowCard(
                        icon = Icons.Default.Tune,
                        title = "影视源设置",
                        detail = state.activeConfigName,
                        onClick = { onOpenSources(0) }
                    )
                }
                item {
                    SettingsRowCard(
                        icon = Icons.Default.Public,
                        title = "TMDB 设置",
                        detail = if (state.tmdbConfigured) "已设置" else "未设置",
                        onClick = { onOpenSources(1) }
                    )
                }
                item {
                    SettingsRowCard(
                        icon = Icons.Default.ViewAgenda,
                        title = "首页板块设置",
                        detail = "已开启 ${state.enabledHomeSectionCount} 个",
                        onClick = onOpenHomeSections
                    )
                }
                item {
                    SettingsRowCard(
                        icon = Icons.Default.CleaningServices,
                        title = "清理缓存",
                        detail = state.cacheSizeText,
                        onClick = { confirmClearCache = true }
                    )
                }
                item {
                    SettingsRowCard(
                        icon = Icons.Default.Info,
                        title = "关于",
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
                if (upd != null) {
                    TextButton(
                        onClick = {
                            runCatching {
                                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(upd.downloadUrl)))
                            }
                        }
                    ) {
                        Text("下载 v${upd.latestVersion}", color = ReelColors.Lamp, fontWeight = FontWeight.Bold)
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
                TextButton(onClick = { showAboutDialog = false }) {
                    Text("关闭", color = ReelColors.Dim)
                }
            }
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
private fun SettingsRowCard(
    icon: ImageVector,
    title: String,
    detail: String,
    onClick: () -> Unit
) {
    Surface(
        onClick = onClick,
        color = ReelColors.Ink2,
        shape = RoundedCornerShape(10.dp),
        border = BorderStroke(1.dp, ReelColors.Line),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 15.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Icon(icon, contentDescription = null, tint = ReelColors.Lamp, modifier = Modifier.size(20.dp))
            Text(title, fontSize = 15.sp, fontWeight = FontWeight.Medium, color = ReelColors.Paper, modifier = Modifier.weight(1f))
            Text(
                text = detail,
                fontSize = 12.sp,
                color = ReelColors.Dim,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.widthIn(max = 140.dp)
            )
            Icon(Icons.Default.ChevronRight, contentDescription = null, tint = ReelColors.Faint, modifier = Modifier.size(18.dp))
        }
    }
}
