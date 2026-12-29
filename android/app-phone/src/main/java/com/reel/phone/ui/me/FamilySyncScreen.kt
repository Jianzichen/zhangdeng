package com.reel.phone.ui.me

import android.graphics.Bitmap
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions
import com.reel.core.data.sync.LanSyncEngine
import com.reel.core.data.sync.LanSyncUiState
import com.reel.core.data.sync.PeerTransferStatus
import com.reel.core.data.sync.SyncDeviceType
import com.reel.core.data.sync.SyncPeer
import com.reel.core.data.sync.SyncPhase
import com.reel.core.designsystem.theme.ReelColors
import com.reel.phone.ui.motion.lamplitStaggeredEntrance
import com.reel.phone.ui.sources.PortraitCaptureActivity
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import javax.inject.Inject

@HiltViewModel
class FamilySyncViewModel @Inject constructor(
    private val syncEngine: LanSyncEngine
) : ViewModel() {
    val state: StateFlow<LanSyncUiState> = syncEngine.uiState

    private val _qrPayload = MutableStateFlow<String?>(null)
    val qrPayload: StateFlow<String?> = _qrPayload.asStateFlow()

    private val _toast = MutableStateFlow<String?>(null)
    val toast: StateFlow<String?> = _toast.asStateFlow()

    init {
        refreshDiscovery()
    }

    fun refreshDiscovery() {
        viewModelScope.launch {
            syncEngine.refreshIdentityState()
            syncEngine.broadcastBeaconOnce()
            if (state.value.familyId.isNotBlank()) {
                _qrPayload.value = syncEngine.buildJoinQrPayload()
            }
        }
    }

    fun createFamilyGroup() {
        viewModelScope.launch {
            val (fid, _) = syncEngine.ensureFamilyGroupCreated()
            _qrPayload.value = syncEngine.buildJoinQrPayload()
            _toast.value = "已创建家庭组（家庭码 $fid），其他设备扫码即可加入"
        }
    }

    fun joinByQrOrCode(raw: String) {
        val parsed = syncEngine.parseJoinQrPayload(raw)
        if (parsed == null) {
            _toast.value = "未识别的家庭同步二维码或口令"
            return
        }
        joinManual(parsed.first, parsed.second)
    }

    fun joinManual(familyId: String, secret: String) {
        viewModelScope.launch {
            syncEngine.joinFamily(familyId, secret)
                .onSuccess { summary ->
                    _qrPayload.value = syncEngine.buildJoinQrPayload()
                    _toast.value = if (summary.totalChanges > 0) {
                        "已加入家庭组并同步 ${summary.totalChanges} 项数据"
                    } else {
                        "已加入家庭组 ${familyId.trim()}"
                    }
                }
                .onFailure { err ->
                    _toast.value = "加入失败：${err.message ?: "请检查家庭码与密钥"}"
                }
        }
    }

    fun leaveFamily() {
        viewModelScope.launch {
            syncEngine.leaveFamily()
            _qrPayload.value = null
            _toast.value = "已退出当前家庭同步组"
        }
    }

    fun setSyncEnabled(enabled: Boolean) {
        viewModelScope.launch { syncEngine.setSyncEnabled(enabled) }
    }

    fun invitePeer(peer: SyncPeer) {
        viewModelScope.launch {
            syncEngine.invitePeerToFamily(peer)
                .onSuccess {
                    _toast.value = "已向 ${peer.deviceName} 发送入组邀请，请在对方设备上点击确认"
                }
                .onFailure { err ->
                    _toast.value = "发送邀请失败：${err.message ?: "请确认对方已打开掌灯并升级到最新版本"}"
                }
        }
    }

    fun syncNow(overwriteSources: Boolean = false) {
        viewModelScope.launch {
            syncEngine.syncWithAllPeers(overwriteSources = overwriteSources)
                .onSuccess {
                    _toast.value = state.value.lastStatus.ifBlank { "同步完成" }
                }
                .onFailure { err ->
                    _toast.value = "同步失败：${err.message ?: "网络异常"}"
                }
        }
    }

    suspend fun exportBackupJson(): String = syncEngine.exportBackupJson()

    fun importBackupJson(rawJson: String) {
        viewModelScope.launch {
            syncEngine.importBackupJson(rawJson)
                .onSuccess { summary ->
                    _toast.value = "已恢复备份：观看进度 ${summary.historiesAddedOrUpdated}、追剧 ${summary.watchlistAddedOrUpdated}、影视源 ${summary.sourcesAddedOrUpdated}"
                }
                .onFailure { err ->
                    _toast.value = "备份解析失败：${err.message ?: "文件格式无效"}"
                }
        }
    }

    fun consumeToast() {
        _toast.value = null
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FamilySyncScreen(
    onBack: () -> Unit,
    backupOnly: Boolean = false,
    viewModel: FamilySyncViewModel = hiltViewModel()
) {
    val state by viewModel.state.collectAsState()
    val qrPayload by viewModel.qrPayload.collectAsState()
    val toast by viewModel.toast.collectAsState()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    val clipboard = androidx.compose.ui.platform.LocalClipboardManager.current

    var showQrSheet by remember { mutableStateOf(false) }
    var showOverflowMenu by remember { mutableStateOf(false) }
    var showManualJoinDialog by remember { mutableStateOf(false) }
    var showOverwriteConfirm by remember { mutableStateOf(false) }
    var showLeaveConfirm by remember { mutableStateOf(false) }
    var invitedPeerIds by remember { mutableStateOf<Set<String>>(emptySet()) }

    val qrScanner = rememberLauncherForActivityResult(ScanContract()) { result ->
        val raw = result.contents?.trim().orEmpty()
        if (raw.isNotBlank()) {
            viewModel.joinByQrOrCode(raw)
        }
    }

    val exportDocLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        if (uri != null) {
            scope.launch {
                val ok = runCatching {
                    val jsonText = viewModel.exportBackupJson()
                    withContext(Dispatchers.IO) {
                        context.contentResolver.openOutputStream(uri)?.use { out ->
                            out.write(jsonText.toByteArray(Charsets.UTF_8))
                        }
                    }
                }.isSuccess
                snackbar.showSnackbar(if (ok) "完整备份已导出" else "导出失败，请检查存储权限")
            }
        }
    }

    val importDocLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            scope.launch {
                val raw = runCatching {
                    withContext(Dispatchers.IO) {
                        context.contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }
                    }
                }.getOrNull()
                if (raw.isNullOrBlank()) {
                    snackbar.showSnackbar("读取备份文件失败")
                } else {
                    viewModel.importBackupJson(raw)
                }
            }
        }
    }

    LaunchedEffect(toast) {
        toast?.let {
            snackbar.showSnackbar(it)
            viewModel.consumeToast()
        }
    }

    val qrBitmap = remember(qrPayload) {
        qrPayload?.let { generateQrBitmap(it, 520) }
    }

    fun launchGroupQrScan() {
        val opts = ScanOptions().apply {
            setDesiredBarcodeFormats(ScanOptions.QR_CODE)
            setPrompt("扫描其他设备上的掌灯家庭同步二维码")
            setBeepEnabled(false)
            setCaptureActivity(PortraitCaptureActivity::class.java)
            setOrientationLocked(false)
        }
        qrScanner.launch(opts)
    }

    Scaffold(
        containerColor = ReelColors.Ink,
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(
                            text = if (backupOnly) "本地备份与恢复" else "家庭同步组",
                            fontFamily = FontFamily.Serif,
                            fontWeight = FontWeight.Bold,
                            fontSize = 20.sp,
                            color = ReelColors.Paper
                        )
                        if (!backupOnly && state.familyId.isNotBlank()) {
                            Text(
                                text = "家庭码 ${state.familyId} · ${if (state.enabled) "自动同步已开启" else "自动同步已暂停"}",
                                fontSize = 11.5.sp,
                                color = ReelColors.Dim
                            )
                        }
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回", tint = ReelColors.Paper)
                    }
                },
                actions = {
                    if (!backupOnly && state.familyId.isNotBlank()) {
                        IconButton(onClick = { showQrSheet = true }) {
                            Icon(Icons.Default.QrCode2, contentDescription = "入组二维码与口令", tint = ReelColors.Lamp)
                        }
                        Box {
                            IconButton(onClick = { showOverflowMenu = true }) {
                                Icon(Icons.Default.MoreVert, contentDescription = "更多操作", tint = ReelColors.Paper)
                            }
                            DropdownMenu(
                                expanded = showOverflowMenu,
                                onDismissRequest = { showOverflowMenu = false },
                                containerColor = ReelColors.Ink2
                            ) {
                                DropdownMenuItem(
                                    text = { Text(if (state.enabled) "暂停自动无感同步" else "开启自动无感同步", color = ReelColors.Paper) },
                                    leadingIcon = { Icon(Icons.Default.Sync, contentDescription = null, tint = ReelColors.Lamp) },
                                    onClick = {
                                        showOverflowMenu = false
                                        viewModel.setSyncEnabled(!state.enabled)
                                    }
                                )
                                DropdownMenuItem(
                                    text = { Text("刷新附近设备", color = ReelColors.Paper) },
                                    leadingIcon = { Icon(Icons.Default.Refresh, contentDescription = null, tint = ReelColors.Paper) },
                                    onClick = {
                                        showOverflowMenu = false
                                        viewModel.refreshDiscovery()
                                    }
                                )
                                HorizontalDivider(color = ReelColors.Line)
                                DropdownMenuItem(
                                    text = { Text("退出家庭组", color = ReelColors.LiveRed) },
                                    leadingIcon = { Icon(Icons.Default.LinkOff, contentDescription = null, tint = ReelColors.LiveRed) },
                                    onClick = {
                                        showOverflowMenu = false
                                        showLeaveConfirm = true
                                    }
                                )
                            }
                        }
                    } else if (!backupOnly) {
                        IconButton(onClick = viewModel::refreshDiscovery) {
                            Icon(Icons.Default.Refresh, contentDescription = "刷新局域网设备", tint = ReelColors.Lamp)
                        }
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
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp),
            modifier = Modifier
                .widthIn(max = 760.dp)
                .fillMaxSize()
        ) {
            if (!backupOnly) {
                // 1. Clean Hero Section (NO QR clutter, NO raw secret text on main screen)
                if (state.familyId.isBlank()) {
                    item(key = "sync_onboarding") {
                        Surface(
                            color = ReelColors.Ink2,
                            shape = RoundedCornerShape(16.dp),
                            border = BorderStroke(1.dp, ReelColors.Line),
                            modifier = Modifier.fillMaxWidth().lamplitStaggeredEntrance(0)
                        ) {
                            Column(
                                modifier = Modifier.padding(22.dp),
                                verticalArrangement = Arrangement.spacedBy(14.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(48.dp)
                                        .clip(CircleShape)
                                        .background(ReelColors.Lamp.copy(alpha = 0.14f)),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(Icons.Default.Devices, contentDescription = null, tint = ReelColors.Lamp, modifier = Modifier.size(26.dp))
                                }
                                Text(
                                    text = "局域网家庭无感同步",
                                    fontFamily = FontFamily.Serif,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 20.sp,
                                    color = ReelColors.Paper
                                )
                                Text(
                                    text = "同一 Wi-Fi 下，手机、Pad 与掌灯 TV 零账号双向同步观看进度、追剧、影视源与首页板块。",
                                    color = ReelColors.Dim,
                                    fontSize = 13.5.sp,
                                    lineHeight = 20.sp
                                )
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Button(
                                        onClick = viewModel::createFamilyGroup,
                                        shape = RoundedCornerShape(22.dp),
                                        colors = ButtonDefaults.buttonColors(containerColor = ReelColors.Lamp, contentColor = ReelColors.LampInk),
                                        modifier = Modifier.weight(1f).height(44.dp)
                                    ) {
                                        Text("创建家庭组", fontWeight = FontWeight.Bold)
                                    }
                                    FilledTonalButton(
                                        onClick = ::launchGroupQrScan,
                                        shape = RoundedCornerShape(22.dp),
                                        colors = ButtonDefaults.filledTonalButtonColors(containerColor = ReelColors.Ink3, contentColor = ReelColors.Paper),
                                        modifier = Modifier.weight(1f).height(44.dp)
                                    ) {
                                        Text("扫码加入")
                                    }
                                }
                                TextButton(
                                    onClick = { showManualJoinDialog = true },
                                    modifier = Modifier.align(Alignment.CenterHorizontally)
                                ) {
                                    Text("手动输入家庭码与密钥", color = ReelColors.Lamp, fontSize = 12.5.sp)
                                }
                            }
                        }
                    }
                } else {
                    item(key = "sync_hero") {
                        Column(
                            modifier = Modifier.fillMaxWidth().lamplitStaggeredEntrance(0),
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            FamilySyncStageHero(state = state)

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                val btnSpin = if (state.isSyncing) {
                                    val inf = rememberInfiniteTransition(label = "sync_btn_spin")
                                    inf.animateFloat(
                                        initialValue = 0f,
                                        targetValue = 360f,
                                        animationSpec = infiniteRepeatable(tween(850, easing = LinearEasing), RepeatMode.Restart),
                                        label = "sync_btn_angle"
                                    ).value
                                } else 0f
                                Button(
                                    onClick = { viewModel.syncNow(overwriteSources = false) },
                                    enabled = !state.isSyncing,
                                    shape = RoundedCornerShape(22.dp),
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = if (state.syncPhase == SyncPhase.SUCCESS) ReelColors.FastGreen else ReelColors.Lamp,
                                        contentColor = Color(0xFF16130F),
                                        disabledContainerColor = ReelColors.Lamp.copy(alpha = 0.65f),
                                        disabledContentColor = Color(0xFF16130F)
                                    ),
                                    modifier = Modifier.weight(1f).height(44.dp)
                                ) {
                                    AnimatedContent(
                                        targetState = state.syncPhase,
                                        transitionSpec = {
                                            (fadeIn(tween(140)) + scaleIn(initialScale = 0.86f)) togetherWith
                                                (fadeOut(tween(100)) + scaleOut(targetScale = 0.90f))
                                        },
                                        label = "sync_btn_content"
                                    ) { phase ->
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                                        ) {
                                            when (phase) {
                                                SyncPhase.SYNCING, SyncPhase.RECEIVING -> Icon(
                                                    Icons.Default.Sync,
                                                    contentDescription = null,
                                                    modifier = Modifier.size(16.dp).graphicsLayer { rotationZ = btnSpin }
                                                )
                                                SyncPhase.SUCCESS -> Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(16.dp))
                                                else -> Icon(Icons.Default.Sync, contentDescription = null, modifier = Modifier.size(16.dp))
                                            }
                                            Text(
                                                text = when (phase) {
                                                    SyncPhase.SYNCING -> if (state.syncOverwriteMode) "覆盖中…" else "同步中…"
                                                    SyncPhase.RECEIVING -> "接收中…"
                                                    SyncPhase.SUCCESS -> "已同步"
                                                    else -> "立即同步"
                                                },
                                                fontWeight = FontWeight.Bold,
                                                maxLines = 1
                                            )
                                        }
                                    }
                                }
                                FilledTonalButton(
                                    onClick = { showOverwriteConfirm = true },
                                    enabled = !state.isSyncing,
                                    shape = RoundedCornerShape(22.dp),
                                    colors = ButtonDefaults.filledTonalButtonColors(
                                        containerColor = ReelColors.Ink3,
                                        contentColor = ReelColors.Paper,
                                        disabledContainerColor = ReelColors.Ink3.copy(alpha = 0.6f),
                                        disabledContentColor = ReelColors.Dim
                                    ),
                                    modifier = Modifier.weight(1f).height(44.dp)
                                ) {
                                    Text(
                                        text = if (state.isSyncing && state.syncOverwriteMode) "覆盖中…" else "覆盖全屋源",
                                        fontWeight = FontWeight.Medium,
                                        maxLines = 1
                                    )
                                }
                            }

                            if (state.lastStatus.isNotBlank()) {
                                Text(
                                    text = state.lastStatus,
                                    color = ReelColors.Dim,
                                    fontSize = 12.sp,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.padding(horizontal = 4.dp)
                                )
                            }
                        }
                    }
                }

                // 2. Family Members (M3 grouped card with 56dp-indented dividers)
                val onlineIds = state.trustedPeers.map { it.deviceId }.toSet()
                val selfPeer = if (state.familyId.isNotBlank() && state.deviceId.isNotBlank()) {
                    SyncPeer(
                        deviceId = state.deviceId,
                        deviceName = state.deviceName.ifBlank { "当前设备" },
                        deviceType = state.deviceType,
                        familyId = state.familyId,
                        host = state.localIp.ifBlank { "未连 Wi-Fi" },
                        port = state.serverPort
                    )
                } else null
                val remoteGroupPeers = state.knownFamilyPeers.ifEmpty { state.trustedPeers }
                val memberPeers = buildList {
                    if (selfPeer != null) add(selfPeer to true)
                    remoteGroupPeers.forEach { add(it to false) }
                }

                if (memberPeers.isNotEmpty()) {
                    item(key = "family_members_group") {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(
                                text = "家庭成员（${memberPeers.size}）",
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
                                Column {
                                    memberPeers.forEachIndexed { idx, (peer, isSelf) ->
                                        PeerRowItem(
                                            peer = peer,
                                            trusted = true,
                                            isSelf = isSelf,
                                            isOnline = if (isSelf) true else peer.deviceId in onlineIds,
                                            transferStatus = if (isSelf) null else state.peerTransferStates[peer.deviceId]
                                        )
                                        if (idx < memberPeers.lastIndex) {
                                            HorizontalDivider(
                                                color = ReelColors.Line,
                                                modifier = Modifier.padding(start = 64.dp, end = 16.dp)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                // 3. Nearby Unpaired Devices (shown only when discovered)
                if (state.nearbyPeers.isNotEmpty()) {
                    item(key = "nearby_peers_group") {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(
                                text = "附近待入组设备（${state.nearbyPeers.size}）",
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
                                Column {
                                    state.nearbyPeers.forEachIndexed { idx, peer ->
                                        val isInvited = peer.deviceId in invitedPeerIds
                                        PeerRowItem(
                                            peer = peer,
                                            trusted = false,
                                            isSelf = false,
                                            isOnline = true,
                                            isInvitedRecently = isInvited,
                                            onInvite = if (state.familyId.isNotBlank()) {
                                                {
                                                    invitedPeerIds = invitedPeerIds + peer.deviceId
                                                    viewModel.invitePeer(peer)
                                                    scope.launch {
                                                        kotlinx.coroutines.delay(4_500L)
                                                        invitedPeerIds = invitedPeerIds - peer.deviceId
                                                    }
                                                }
                                            } else null
                                        )
                                        if (idx < state.nearbyPeers.lastIndex) {
                                            HorizontalDivider(
                                                color = ReelColors.Line,
                                                modifier = Modifier.padding(start = 64.dp, end = 16.dp)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            if (backupOnly) {
                item(key = "backup_card") {
                    Surface(
                        color = ReelColors.Ink2,
                        shape = RoundedCornerShape(16.dp),
                        border = BorderStroke(1.dp, ReelColors.Line),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(20.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Text(
                                text = "完整数据本地备份",
                                fontFamily = FontFamily.Serif,
                                fontWeight = FontWeight.Bold,
                                fontSize = 18.sp,
                                color = ReelColors.Paper
                            )
                            Text(
                                text = "将「继续观看、追剧、影视源配置与首页板块」打包导出为 JSON 文件，卸载重装或换新机时可一键恢复。",
                                color = ReelColors.Dim,
                                fontSize = 13.sp,
                                lineHeight = 19.sp
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                Button(
                                    onClick = {
                                        val stamp = SimpleDateFormat("yyyyMMdd-HHmm", Locale.getDefault()).format(Date())
                                        exportDocLauncher.launch("zhangdeng-backup-$stamp.json")
                                    },
                                    shape = RoundedCornerShape(22.dp),
                                    colors = ButtonDefaults.buttonColors(containerColor = ReelColors.Lamp, contentColor = ReelColors.LampInk),
                                    modifier = Modifier.weight(1f).height(44.dp)
                                ) {
                                    Text("导出备份", fontWeight = FontWeight.Bold, maxLines = 1)
                                }
                                FilledTonalButton(
                                    onClick = { importDocLauncher.launch(arrayOf("application/json", "text/plain", "*/*")) },
                                    shape = RoundedCornerShape(22.dp),
                                    colors = ButtonDefaults.filledTonalButtonColors(containerColor = ReelColors.Ink3, contentColor = ReelColors.Paper),
                                    modifier = Modifier.weight(1f).height(44.dp)
                                ) {
                                    Text("从文件恢复", maxLines = 1)
                                }
                            }
                        }
                    }
                }
            }
        }
        }
    }

    // Progressive Disclosure Bottom Sheet: QR Code, Family Code/Secret, Scan Other Group, Manual Join
    if (showQrSheet) {
        ModalBottomSheet(
            onDismissRequest = { showQrSheet = false },
            sheetMaxWidth = 540.dp,
            containerColor = ReelColors.Ink2,
            contentColor = ReelColors.Paper
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 24.dp, vertical = 8.dp)
                    .navigationBarsPadding(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Text(
                    text = "加入家庭同步组",
                    fontFamily = FontFamily.Serif,
                    fontWeight = FontWeight.Bold,
                    fontSize = 19.sp,
                    color = ReelColors.Paper
                )
                Text(
                    text = "其他设备打开掌灯「家庭同步组 → 扫码加入」对准下方二维码即可",
                    color = ReelColors.Dim,
                    fontSize = 12.5.sp
                )
                if (qrBitmap != null) {
                    Box(
                        modifier = Modifier
                            .size(196.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .background(Color.White)
                            .padding(10.dp)
                    ) {
                        Image(
                            bitmap = qrBitmap.asImageBitmap(),
                            contentDescription = "家庭同步二维码",
                            modifier = Modifier.fillMaxSize()
                        )
                    }
                }
                Surface(
                    color = ReelColors.Ink3,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column {
                            Text("家庭码：${state.familyId}", color = ReelColors.Lamp, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                            Text("密钥：${state.familySecret}", color = ReelColors.Dim, fontSize = 12.sp)
                        }
                        TextButton(
                            onClick = {
                                clipboard.setText(androidx.compose.ui.text.AnnotatedString("${state.familyId}:${state.familySecret}"))
                                scope.launch { snackbar.showSnackbar("已复制家庭口令") }
                            }
                        ) { Text("复制口令", color = ReelColors.Lamp, fontWeight = FontWeight.Bold) }
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    FilledTonalButton(
                        onClick = {
                            showQrSheet = false
                            launchGroupQrScan()
                        },
                        shape = RoundedCornerShape(22.dp),
                        colors = ButtonDefaults.filledTonalButtonColors(containerColor = ReelColors.Ink3, contentColor = ReelColors.Paper),
                        modifier = Modifier.weight(1f)
                    ) { Text("扫其他组") }
                    OutlinedButton(
                        onClick = {
                            showQrSheet = false
                            showManualJoinDialog = true
                        },
                        shape = RoundedCornerShape(22.dp),
                        modifier = Modifier.weight(1f)
                    ) { Text("手动输码", color = ReelColors.Paper) }
                }
                Spacer(Modifier.height(8.dp))
            }
        }
    }

    if (showManualJoinDialog) {
        var fidInput by remember { mutableStateOf("") }
        var secInput by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showManualJoinDialog = false },
            containerColor = ReelColors.Ink2,
            title = { Text("输入家庭码加入", color = ReelColors.Paper, fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = fidInput,
                        onValueChange = { fidInput = it },
                        label = { Text("6 位家庭码") },
                        singleLine = true
                    )
                    OutlinedTextField(
                        value = secInput,
                        onValueChange = { secInput = it },
                        label = { Text("家庭密钥") },
                        singleLine = true
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        viewModel.joinManual(fidInput, secInput)
                        showManualJoinDialog = false
                    }
                ) { Text("加入", color = ReelColors.Lamp, fontWeight = FontWeight.Bold) }
            },
            dismissButton = {
                TextButton(onClick = { showManualJoinDialog = false }) {
                    Text("取消", color = ReelColors.Dim)
                }
            }
        )
    }

    if (showOverwriteConfirm) {
        AlertDialog(
            onDismissRequest = { showOverwriteConfirm = false },
            containerColor = ReelColors.Ink2,
            title = { Text("以本机源覆盖全屋？", color = ReelColors.Paper, fontWeight = FontWeight.Bold) },
            text = {
                Text(
                    "将使用本机当前的全部影视源配置，覆盖替换同组内所有 Pad 与 TV 的影视源（继续观看与追剧仍按合并保留，不会丢失）。",
                    color = ReelColors.BodyText,
                    fontSize = 13.sp,
                    lineHeight = 19.sp
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showOverwriteConfirm = false
                        viewModel.syncNow(overwriteSources = true)
                    }
                ) { Text("确认覆盖", color = ReelColors.Lamp, fontWeight = FontWeight.Bold) }
            },
            dismissButton = {
                TextButton(onClick = { showOverwriteConfirm = false }) {
                    Text("取消", color = ReelColors.Dim)
                }
            }
        )
    }

    if (showLeaveConfirm) {
        AlertDialog(
            onDismissRequest = { showLeaveConfirm = false },
            containerColor = ReelColors.Ink2,
            title = { Text("退出家庭同步组？", color = ReelColors.Paper, fontWeight = FontWeight.Bold) },
            text = {
                Text(
                    "退出后本机本地数据全部保留，但不再与其他设备自动同步。",
                    color = ReelColors.BodyText,
                    fontSize = 13.sp
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showLeaveConfirm = false
                        viewModel.leaveFamily()
                    }
                ) { Text("确认退出", color = ReelColors.LiveRed, fontWeight = FontWeight.Bold) }
            },
            dismissButton = {
                TextButton(onClick = { showLeaveConfirm = false }) {
                    Text("取消", color = ReelColors.Dim)
                }
            }
        )
    }
}

@Composable
private fun PeerRowItem(
    peer: SyncPeer,
    trusted: Boolean,
    isSelf: Boolean = false,
    isOnline: Boolean = true,
    transferStatus: PeerTransferStatus? = null,
    isInvitedRecently: Boolean = false,
    onInvite: (() -> Unit)? = null
) {
    val icon = when (peer.deviceType) {
        SyncDeviceType.TV -> Icons.Default.Tv
        SyncDeviceType.TABLET -> Icons.Default.TabletAndroid
        SyncDeviceType.PHONE -> Icons.Default.PhoneAndroid
    }
    val isTransferring = transferStatus == PeerTransferStatus.TRANSFERRING
    val isDone = transferStatus == PeerTransferStatus.DONE
    val isFailed = transferStatus == PeerTransferStatus.FAILED

    val statusDotColor = if (isOnline) Color(0xFF4CAF50) else ReelColors.Faint
    val addressText = if (peer.port > 0 && peer.host.contains(".")) "${peer.host}:${peer.port}" else peer.host

    val sheenProgress = if (isTransferring) {
        val inf = rememberInfiniteTransition(label = "peer_sheen_${peer.deviceId}")
        inf.animateFloat(
            initialValue = -0.3f,
            targetValue = 1.3f,
            animationSpec = infiniteRepeatable(tween(1100, easing = LinearEasing), RepeatMode.Restart),
            label = "peer_sheen_t"
        ).value
    } else -1f

    val miniSpin = if (isTransferring) {
        val inf = rememberInfiniteTransition(label = "peer_spin_${peer.deviceId}")
        inf.animateFloat(
            initialValue = 0f,
            targetValue = 360f,
            animationSpec = infiniteRepeatable(tween(800, easing = LinearEasing), RepeatMode.Restart),
            label = "peer_spin_angle"
        ).value
    } else 0f

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .drawWithContent {
                drawContent()
                if (isTransferring && sheenProgress >= -0.3f) {
                    val centerX = size.width * sheenProgress
                    val bandW = size.width * 0.36f
                    drawRect(
                        brush = Brush.linearGradient(
                            colors = listOf(Color.Transparent, ReelColors.Lamp.copy(alpha = 0.14f), Color.Transparent),
                            start = Offset(centerX - bandW / 2f, 0f),
                            end = Offset(centerX + bandW / 2f, size.height)
                        )
                    )
                }
            }
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Box(
            modifier = Modifier
                .size(36.dp)
                .clip(CircleShape)
                .background(
                    when {
                        isDone -> ReelColors.FastGreen.copy(alpha = 0.16f)
                        isTransferring -> ReelColors.Lamp.copy(alpha = 0.20f)
                        else -> ReelColors.Ink3
                    }
                ),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                icon,
                contentDescription = null,
                tint = when {
                    isDone -> ReelColors.FastGreen
                    isTransferring -> ReelColors.Lamp
                    trusted && isOnline -> ReelColors.Lamp
                    else -> ReelColors.Dim
                },
                modifier = Modifier.size(19.dp)
            )
        }
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(
                    text = peer.deviceName,
                    color = if (isOnline) ReelColors.Paper else ReelColors.Dim,
                    fontWeight = FontWeight.Medium,
                    fontSize = 14.5.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false)
                )
                Box(
                    modifier = Modifier
                        .size(7.dp)
                        .clip(CircleShape)
                        .background(statusDotColor)
                )
            }
            Text(
                text = if (isSelf) "$addressText · 本机" else "$addressText · ${if (isOnline) "在线" else "离线"}",
                color = ReelColors.Dim,
                fontSize = 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        if (onInvite != null) {
            FilledTonalButton(
                onClick = onInvite,
                enabled = !isInvitedRecently,
                colors = ButtonDefaults.filledTonalButtonColors(
                    containerColor = ReelColors.Lamp.copy(alpha = 0.18f),
                    contentColor = ReelColors.Lamp,
                    disabledContainerColor = ReelColors.Ink3,
                    disabledContentColor = ReelColors.Dim
                ),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                modifier = Modifier.height(32.dp)
            ) {
                Text(
                    text = if (isInvitedRecently) "已邀请" else "邀请入组",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1
                )
            }
        } else {
            when (transferStatus) {
                PeerTransferStatus.TRANSFERRING -> Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Icon(Icons.Default.Sync, contentDescription = null, tint = ReelColors.Lamp, modifier = Modifier.size(14.dp).graphicsLayer { rotationZ = miniSpin })
                    Text("传输中", color = ReelColors.Lamp, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                }
                PeerTransferStatus.DONE -> Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(3.dp)
                ) {
                    Icon(Icons.Default.Check, contentDescription = null, tint = ReelColors.FastGreen, modifier = Modifier.size(14.dp))
                    Text("已同步", color = ReelColors.FastGreen, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                }
                PeerTransferStatus.FAILED -> Text("未连通", color = ReelColors.LiveRed, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                else -> if (isSelf) {
                    Text("当前", color = ReelColors.Lamp, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                }
            }
        }
    }
}

private fun generateQrBitmap(content: String, sizePx: Int): Bitmap? = runCatching {
    val hints = mapOf(
        EncodeHintType.CHARACTER_SET to "UTF-8",
        EncodeHintType.MARGIN to 1
    )
    val matrix = QRCodeWriter().encode(content, BarcodeFormat.QR_CODE, sizePx, sizePx, hints)
    val bmp = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.RGB_565)
    for (x in 0 until sizePx) {
        for (y in 0 until sizePx) {
            bmp.setPixel(x, y, if (matrix[x, y]) android.graphics.Color.BLACK else android.graphics.Color.WHITE)
        }
    }
    bmp
}.getOrNull()
