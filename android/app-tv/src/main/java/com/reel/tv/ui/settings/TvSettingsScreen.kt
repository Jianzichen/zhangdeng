package com.reel.tv.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import com.reel.core.designsystem.theme.ReelColors
import com.reel.tv.ui.components.LanQrDialog
import com.reel.tv.ui.components.TvActionButton
import com.reel.tv.ui.components.TvOverscanPadding

@Composable
fun TvSettingsScreen(
    viewModel: TvSettingsViewModel = hiltViewModel()
) {
    val state by viewModel.uiState.collectAsState()
    var showLanDialog by remember { mutableStateOf(false) }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(ReelColors.Ink),
        contentPadding = PaddingValues(
            start = 24.dp,
            end = TvOverscanPadding.Horizontal,
            top = TvOverscanPadding.Vertical,
            bottom = 48.dp
        ),
        verticalArrangement = Arrangement.spacedBy(22.dp)
    ) {
        item {
            Text(
                text = "设置",
                color = ReelColors.Paper,
                fontFamily = FontFamily.Serif,
                fontWeight = FontWeight.Bold,
                fontSize = 26.sp
            )
            if (state.statusMessage.isNotBlank()) {
                Text(
                    text = state.statusMessage,
                    color = ReelColors.Lamp,
                    fontSize = 14.sp,
                    modifier = Modifier.padding(top = 6.dp)
                )
            }
        }

        // 1. Sources (LAN QR Sync)
        item {
            SettingsCard("源管理（手机扫码免打字）") {
                TvActionButton(
                    text = "📱 手机扫码导入影视源 / 直播源",
                    primary = true,
                    onClick = { showLanDialog = true }
                )
                if (state.vodConfigs.isNotEmpty()) {
                    Text("已导入影视源（点击切换激活）", color = ReelColors.Dim, fontSize = 13.sp)
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        items(state.vodConfigs, key = { it.id }) { cfg ->
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                TvActionButton(
                                    text = "${cfg.name} (${cfg.sites.size}站)",
                                    primary = cfg.isActive,
                                    onClick = { viewModel.activateVodConfig(cfg.id) }
                                )
                                TvActionButton(
                                    text = "删",
                                    onClick = { viewModel.deleteVodConfig(cfg.id) }
                                )
                            }
                        }
                    }
                }
                Text("直播源选择（单选生效）", color = ReelColors.Dim, fontSize = 13.sp)
                LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    item {
                        TvActionButton(
                            text = "TVBox 配置内置直播源",
                            primary = state.activeLiveSourceId == null,
                            onClick = { viewModel.selectLiveSource(null) }
                        )
                    }
                    items(state.liveSources, key = { it.id }) { live ->
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            TvActionButton(
                                text = live.name,
                                primary = state.activeLiveSourceId == live.id,
                                onClick = { viewModel.selectLiveSource(live.id) }
                            )
                            TvActionButton(
                                text = "删",
                                onClick = { viewModel.deleteLiveSource(live.id) }
                            )
                        }
                    }
                }
            }
        }

        // 2. Startup & Live TV (Elder-friendly)
        item {
            SettingsCard("启动与电视直播（长辈习惯）") {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    TvActionButton(
                        text = if (state.launchDirectlyToLive) "启动直达直播：已开启" else "启动直达直播：已关闭",
                        primary = state.launchDirectlyToLive,
                        onClick = viewModel::toggleLaunchDirectlyToLive
                    )
                    TvActionButton(
                        text = if (state.liveChannelUpIsNext) "换台方向：上键下一台" else "换台方向：上键上一台",
                        onClick = viewModel::toggleLiveChannelUpIsNext
                    )
                }
            }
        }

        // 3. Audio & Soundbar (Dolby / DTS)
        item {
            SettingsCard("声音与回音壁（杜比 / DTS）") {
                Text("当前设备音频能力：${state.deviceAudioSummary}", color = ReelColors.BodyText, fontSize = 14.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    TvActionButton(
                        text = if (state.audioPassthroughEnabled) "HDMI 音频源码直通：开" else "HDMI 音频源码直通：关",
                        primary = state.audioPassthroughEnabled,
                        onClick = viewModel::toggleAudioPassthrough
                    )
                    TvActionButton(
                        text = if (state.voiceEnhanceEnabled) "人声增强：开" else "人声增强：关",
                        primary = state.voiceEnhanceEnabled,
                        onClick = viewModel::toggleVoiceEnhance
                    )
                }
            }
        }

        // 4. Home sections (TV-isolated, Short Drama off by default)
        item {
            SettingsCard("首页板块定制（含短剧开关，独立于手机端）") {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    items(state.homeSections, key = { it.id }) { sec ->
                        TvActionButton(
                            text = "${if (sec.enabled) "✓" else "✕"} ${sec.title}",
                            primary = sec.enabled,
                            onClick = { viewModel.toggleHomeSection(sec.id) }
                        )
                    }
                }
            }
        }

        // 5. About & Update
        item {
            SettingsCard("关于与更新") {
                Text("系统环境：${state.deviceOsSummary}", color = ReelColors.Dim, fontSize = 14.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    TvActionButton(text = "检查新版本", onClick = viewModel::checkUpdate)
                    state.pendingUpdate?.let { rel ->
                        val label = state.downloadProgress?.let { "下载中 $it%" } ?: "立即安装 v${rel.versionName}"
                        TvActionButton(
                            text = label,
                            primary = true,
                            onClick = viewModel::installPendingUpdate
                        )
                    }
                }
            }
        }
    }

    if (showLanDialog) {
        LanQrDialog(
            statusMessage = state.statusMessage,
            onEvent = viewModel::handleLanEvent,
            onDismiss = { showLanDialog = false }
        )
    }
}

@Composable
private fun SettingsCard(
    title: String,
    content: @Composable () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(ReelColors.Ink2)
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text(
            text = title,
            color = ReelColors.Paper,
            fontFamily = FontFamily.Serif,
            fontWeight = FontWeight.Bold,
            fontSize = 18.sp
        )
        content()
    }
}
