# 掌灯（Lamplit）Android TV 版 Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 在现有 `android/` 多模块工程中新增独立 `:app-tv` 模块（兼容至 Android 5.0 / API 21），复⽤ `:core:*` 打造面向客厅年轻人（追剧/影院音画）与老年人（极短路径电视直播）的掌灯 TV 版。

**Architecture:** 将 7 个 Android `:core:*` 库模块降级至 `minSdk = 21`（保持 `:app-phone` 为 `minSdk = 26` 不动），扩展 `:core:database`（独立直播源表与 TV 偏好）及 `:core:player`（HDMI 杜比/DTS 音频直通与人声增强），新建 `:app-tv`（`com.reel.tv`）采用 Jetpack Compose + `androidx.tv:tv-material`、内置局域网扫码推送 HTTP 服务与遥控器焦点体系。

**Tech Stack:** Kotlin 2.0.21, AGP 8.7.3, Jetpack Compose BOM 2024.12.01, `androidx.tv:tv-material`, Media3 1.5.1, Room 2.6.1, DataStore 1.1.1, Hilt 2.52, Coil 3.0.4, OkHttp 4.12.0, `desugar_jdk_libs`, ZXing `core`.

**Spec:** [2026-12-06-zhangdeng-tv-design.md](../specs/2026-12-06-zhangdeng-tv-design.md)

## Global Constraints

- `:app-tv` 与 7 个 Android `:core:*` 模块 `minSdk = 21`，`targetSdk = 35`；`:app-phone` 保持 `minSdk = 26` 不降级且编译与单测零回归。
- `:app-tv` 独立包名 `com.reel.tv`，输出 APK 命名 `zhangdeng-tv-v{versionName}-{buildType}.apk`。
- 视觉规范：暖黑底色 `#0F0E0D`、卡片 `#1A1917`、主文字 `#F2EEE8`、次文字 `#9A948C`、唯一强调色琥珀 `#E3A857`；焦点态 `1.05x` 缩放 + `2.5dp` 琥珀描边。
- 过扫安全区（Overscan）：主内容区保持左右 `48dp`、上下 `27dp` 安全边距。
- 老旧盒子性能约束：禁用实时高斯模糊（统一用渐变暗幕遮罩）；Coil 3 限制内存缓存与按目标尺寸解码。
- 明确不包含的功能：DLNA 投屏、画中画（PiP）、离线缓存下载、独立竖屏短剧刷流页；首页「短剧」板块默认关闭，可在设置开启。

## Review Focus

1. **老系统 HTTPS 与异常局域网上传**：Android 5.0–7.0 根证书过期或手机推送了畸形 JSON / 空 URL / 超大文件时，服务与网络层不得崩溃，需返回明确中文错误提示（由 Task 4、Task 5 测试覆盖）。
2. **独立直播源失效与回退**：当前激活的独立直播源被删除或本地上传的 M3U/TXT 文件丢失时，应优雅回退到当前 TVBox 内置 `lives` 或空态引导，不崩溃（由 Task 2 测试覆盖）。
3. **拼音首字母搜索边界**：输入 `QYN`、混合符号/英文或本地缓存为空时，绝不抛出异常，也不会把裸缩写当有效中文片名卡死，而是平滑展示扫码搜片引导（由 Task 7 测试覆盖）。
4. **点播自动切源防死循环**：某部剧所有线路均超时（8 秒）或播放失败时，每条线路最多尝试一次即停止自动切换，弹出手动选源提示（由 Task 9 测试覆盖）。
5. **直播数字键跳台与换台方向反转**：输入越界台号（如 `9999`）或频道列表为空时不越界崩溃；换台方向反转后首尾循环正确（由 Task 10 测试覆盖）。

---

### Task 1: `:core:*` 模块降至 `minSdk = 21` 与 API 26 兼容修复

**Files:**
- Modify: `android/gradle/libs.versions.toml`
- Modify: `android/core/designsystem/build.gradle.kts`
- Modify: `android/core/database/build.gradle.kts`
- Modify: `android/core/source/build.gradle.kts`
- Modify: `android/core/metadata/build.gradle.kts`
- Modify: `android/core/live/build.gradle.kts`
- Modify: `android/core/player/build.gradle.kts`
- Modify: `android/core/data/build.gradle.kts`
- Modify: `android/core/source/src/main/java/com/reel/core/source/adapter/CloudDriveClassifier.kt:64-72`
- Test: `android/core/source/src/test/java/com/reel/core/source/adapter/CloudDriveClassifierTest.kt`

**Interfaces:**
- Consumes: Okio `ByteString.Companion.decodeBase64` (已由 `libs.okhttp` 传递提供)
- Produces: 所有 `:core:*` Android 库支持被 `minSdk = 21` 与 `minSdk = 26` 的 App 模块共同依赖

- [ ] **Step 1: 为 `CloudDriveClassifier` 编写/补充 Base64 URL 识别单测**

在 `CloudDriveClassifierTest.kt` 新增测试 `classify_decodesBase64EncodedCloudUrlWithoutJavaUtilBase64()`，验证 `eyJ...` 编码的网盘链接（含非 4 字节对齐填充与非法 Base64 输入）均被正确分类且不抛异常。

- [ ] **Step 2: 替换 `CloudDriveClassifier.kt:70` 的 `java.util.Base64`**

将 `java.util.Base64.getDecoder().decode(b64)` 替换为 `okio.ByteString.Companion.run { b64.decodeBase64()?.utf8().orEmpty() }`，移除对 API 26 `java.util.Base64` 的依赖。

- [ ] **Step 3: 在 `libs.versions.toml` 添加 `desugar_jdk_libs` 及 TV 端所需依赖版本**

添加 `desugarJdkLibs = "2.1.4"`、`tvMaterial = "1.0.0"`、`zxingCore = "3.5.3"` 并在 `[libraries]` 注册 `desugar-jdk-libs`、`androidx-tv-material`、`zxing-core`。

- [ ] **Step 4: 将 7 个 Android `:core:*` 模块 `minSdk` 调整为 `21` 并为使用 `java.time.*` 的模块开启 Desugaring**

修改 `:core:designsystem`、`:core:database`、`:core:source`、`:core:metadata`、`:core:live`、`:core:player`、`:core:data` 的 `defaultConfig { minSdk = 21 }`；在 `:core:data`、`:core:live`、`:core:metadata` 的 `compileOptions` 中启用 `isCoreLibraryDesugaringEnabled = true` 并添加 `coreLibraryDesugaring(libs.desugar.jdk.libs)`。保持 `android/app-phone/build.gradle.kts` 的 `minSdk = 26` 不变。

- [ ] **Step 5: 运行全量核心单测与 `:app-phone` 编译验证零回归**

Run: `cd android; .\gradlew :core:source:testDebugUnitTest :core:live:testDebugUnitTest :core:metadata:testDebugUnitTest :core:data:testDebugUnitTest :app-phone:compileDebugKotlin`
Expected: BUILD SUCCESSFUL, 全部测试 PASS。

- [ ] **Step 6: Commit**

```bash
git add android/gradle/libs.versions.toml android/core/
git commit -m "chore(core): lower core modules minSdk to 21 with desugaring and API-21 Base64"
```

---

### Task 2: 共享独立直播源存储（Room v7）与 TV 偏好扩展

**Files:**
- Modify: `android/core/database/src/main/java/com/reel/core/database/entity/Entities.kt`
- Modify: `android/core/database/src/main/java/com/reel/core/database/dao/Daos.kt`
- Modify: `android/core/database/src/main/java/com/reel/core/database/ReelDatabase.kt`
- Modify: `android/core/database/src/main/java/com/reel/core/database/di/DatabaseModule.kt`
- Modify: `android/core/database/src/main/java/com/reel/core/database/prefs/ReelPreferences.kt`
- Modify: `android/core/data/src/main/java/com/reel/core/data/MediaRepository.kt`
- Test: `android/core/database/src/test/java/com/reel/core/database/LiveSourceMigrationTest.kt`
- Test: `android/core/data/src/test/java/com/reel/core/data/LiveSourceRepositoryTest.kt`

**Interfaces:**
- Produces:
  - `LiveSourceEntity(id: String, name: String, urlOrFilePath: String, epgUrl: String, isLocalFile: Boolean, updatedAt: Long)`
  - `LiveSourceDao` (`observeAll()`, `getById(id)`, `upsert(entity)`, `deleteById(id)`)
  - `ReelPreferences`: `launchDirectlyToLive`, `liveChannelUpIsNext`, `audioPassthroughEnabled`, `voiceEnhanceEnabled`, `lastLiveChannelUrl`, `favoriteLiveChannelUrls`, `activeLiveSourceId` + 对应 setter
  - `MediaRepository`: `observeLiveSources()`, `importLiveSourceUrl(name, url, epgUrl)`, `importLiveSourceContent(name, rawContent, epgUrl)`, `selectLiveSource(id: String?)`, `deleteLiveSource(id: String)`，并升级 `loadLiveChannels()` 优先读取当前激活独立源、缺失/失效时回退至 TVBox 配置 `lives`

- [ ] **Step 1: 编写失败测试覆盖 Room v6→v7 迁移与独立直播源失效回退**

在 `LiveSourceMigrationTest.kt` 验证 `MIGRATION_6_7` 建表成功且可读写 `LiveSourceEntity`；在 `LiveSourceRepositoryTest.kt` 验证：(a) 导入 URL 与本地内容后切换激活生效；(b) 删除当前激活源或本地文件被删时自动回退至 TVBox `lives` 而不崩溃（覆盖 Review Focus #2）。

- [ ] **Step 2: 运行测试确认失败**

Run: `cd android; .\gradlew :core:database:testDebugUnitTest :core:data:testDebugUnitTest --tests "*LiveSource*"`
Expected: FAIL（类与方法未定义）。

- [ ] **Step 3: 实现 `LiveSourceEntity`、`LiveSourceDao`、`MIGRATION_6_7` 与 `ReelPreferences` TV 项**

在 `Entities.kt`、`Daos.kt`、`ReelDatabase.kt`（`version = 7` + `MIGRATION_6_7`）、`DatabaseModule.kt` 注册表与 DAO；在 `ReelPreferences.kt` 添加 7 个 TV 偏好键及读写方法。

- [ ] **Step 4: 实现 `MediaRepository` 独立直播源管理与 `loadLiveChannels()` 回退逻辑**

本地上传的 M3U/TXT 内容保存至 `context.filesDir/live_sources/{id}.m3u`，读取前检查 `file.exists()`，若文件丢失或激活 ID 不存在则自动清空 `activeLiveSourceId` 并回退到 `getActiveConfig()?.lives?.firstOrNull()`。

- [ ] **Step 5: 运行测试确认全部通过**

Run: `cd android; .\gradlew :core:database:testDebugUnitTest :core:data:testDebugUnitTest`
Expected: BUILD SUCCESSFUL, 全部测试 PASS。

- [ ] **Step 6: Commit**

```bash
git add android/core/database/ android/core/data/
git commit -m "feat(core): add standalone live source storage (Room v7) and TV preferences"
```

---

### Task 3: `:core:player` HDMI 杜比/DTS 音频直通与人声增强

**Files:**
- Create: `android/core/player/src/main/java/com/reel/core/player/TvAudioCapabilities.kt`
- Modify: `android/core/player/src/main/java/com/reel/core/player/ReelPlayerController.kt`
- Test: `android/core/player/src/test/java/com/reel/core/player/TvAudioCapabilitiesTest.kt`

**Interfaces:**
- Produces:
  - `PlayerAudioOptions(passthroughEnabled: Boolean = true, voiceEnhanceEnabled: Boolean = false)`
  - `AudioTrackInfo(groupIndex: Int, trackIndex: Int, label: String, codecBadge: String, channels: Int, isSelected: Boolean, isPassthroughActive: Boolean)`
  - `ReelPlayerController.play(request, startPositionMs, audioOptions = PlayerAudioOptions(), onReady, onError)`（向后兼容旧签名）
  - `ReelPlayerController.getAudioTracks(): List<AudioTrackInfo>`、`selectAudioTrack(groupIndex: Int, trackIndex: Int)`、`setVoiceEnhance(enabled: Boolean)`、`formatAudioBadge(mimeType: String?, channelCount: Int, passthrough: Boolean): String`

- [ ] **Step 1: 编写失败测试验证音轨规格徽标与直通能力格式化**

在 `TvAudioCapabilitiesTest.kt` 验证 `formatAudioBadge` 对 `audio/eac3-joc`（`Dolby Atmos`）、`audio/eac3`（`DD+ 5.1`）、`audio/ac3`（`Dolby 5.1`）、`audio/vnd.dts`（`DTS`）、`audio/mp4a-latm`（`AAC 2.0`）的输出及直通后缀 `· 源码直通`。

- [ ] **Step 2: 运行测试确认失败**

Run: `cd android; .\gradlew :core:player:testDebugUnitTest --tests "*TvAudioCapabilitiesTest*"`
Expected: FAIL。

- [ ] **Step 3: 实现 `TvAudioCapabilities.kt` 并扩展 `ReelPlayerController.kt`**

在 `createPlayer` 中设置 `AudioAttributes`（`USAGE_MEDIA`、`CONTENT_TYPE_MOVIE`），根据 `audioOptions.passthroughEnabled` 配置 `DefaultRenderersFactory`（直通开启时允许 Media3 自动透传设备支持的 AC-3/E-AC-3/Atmos/DTS，关闭时强制解码输出 PCM）；使用 `android.media.audiofx.LoudnessEnhancer`（API 21+，用 `runCatching` 兼容部分魔改盒子不支持 AudioEffect 的情况）实现人声增强并在 `release()` 时释放；暴露多音轨枚举与切换方法。

- [ ] **Step 4: 运行测试并验证 `:app-phone` 无编译回归**

Run: `cd android; .\gradlew :core:player:testDebugUnitTest :app-phone:compileDebugKotlin`
Expected: BUILD SUCCESSFUL。

- [ ] **Step 5: Commit**

```bash
git add android/core/player/
git commit -m "feat(player): add HDMI Dolby/DTS passthrough, multi-audio track selection and voice boost"
```

---

### Task 4: `:app-tv` 模块骨架、Manifest、老系统 HTTPS 兜底与焦点基础组件

**Files:**
- Modify: `android/settings.gradle.kts`
- Create: `android/app-tv/build.gradle.kts`
- Create: `android/app-tv/proguard-rules.pro`
- Create: `android/app-tv/src/main/AndroidManifest.xml`
- Create: `android/app-tv/src/main/res/xml/file_paths.xml`
- Create: `android/app-tv/src/main/res/drawable/tv_banner.xml`
- Create: `android/app-tv/src/main/java/com/reel/tv/ReelTvApplication.kt`
- Create: `android/app-tv/src/main/java/com/reel/tv/MainTvActivity.kt`
- Create: `android/app-tv/src/main/java/com/reel/tv/di/TvNetworkModule.kt`
- Create: `android/app-tv/src/main/java/com/reel/tv/ui/components/TvFocusCard.kt`
- Create: `android/app-tv/src/main/java/com/reel/tv/ui/components/TvNavRail.kt`
- Test: `android/app-tv/src/test/java/com/reel/tv/di/TvTlsCompatTest.kt`

**Interfaces:**
- Consumes: `:core:designsystem` (`ReelTheme` 配色/字体 Token)、`:core:data`、`:core:player`
- Produces:
  - `TvDestination` 枚举：`SEARCH`, `HOME`, `LIVE`, `LIBRARY`, `FOLLOWS`, `SETTINGS`
  - `TvOverscanPadding` (`horizontal = 48.dp`, `vertical = 27.dp`)
  - `TvFocusCard`（`1.05x` 缩放 + `2.5dp` `#E3A857` 描边 + 无高斯模糊）
  - `TvNavRail`（左侧收起/展开式导航栏）

- [ ] **Step 1: 在 `settings.gradle.kts` 注册 `:app-tv` 并创建 `app-tv/build.gradle.kts` 与 Manifest**

配置 `applicationId = "com.reel.tv"`、`minSdk = 21`、`targetSdk = 35`、`isCoreLibraryDesugaringEnabled = true`、APK 输出名 `zhangdeng-tv-v${versionName}-${buildType.name}.apk`；Manifest 声明 `LEANBACK_LAUNCHER`、`android:banner="@drawable/tv_banner"`、`touchscreen required="false"`、`leanback required="false"`、`REQUEST_INSTALL_PACKAGES` 与 `FileProvider`。

- [ ] **Step 2: 编写并验证老系统（API 21–25）TLS 1.2 / 根证书兼容工厂单测**

在 `TvTlsCompatTest.kt` 验证自定义 `TrustManager` 合并系统默认证书与内置 ISRG Root X1 证书，且在 API 21–25 下启用 TLS 1.2 SocketFactory（覆盖 Review Focus #1 前半部分）。

- [ ] **Step 3: 实现 `ReelTvApplication`（低内存 Coil 3 配置）、`TvFocusCard`、`TvNavRail` 与 `MainTvActivity` 导航外壳**

Coil 3 配置 `memoryCache` 上限 `0.15`（低配盒子防 OOM）与 `crossfade(150)`；`MainTvActivity` 实现左侧可收起导航栏 + 全局返回键（深处先回顶/聚焦导航，顶层双击退出）+ 冷启动检查 `launchDirectlyToLive`。

- [ ] **Step 4: 编译 `:app-tv` 并运行单测**

Run: `cd android; .\gradlew :app-tv:assembleDebug :app-tv:testDebugUnitTest`
Expected: BUILD SUCCESSFUL，生成 `zhangdeng-tv-v*-debug.apk`。

- [ ] **Step 5: Commit**

```bash
git add android/settings.gradle.kts android/app-tv/
git commit -m "feat(tv): scaffold app-tv module with minSdk 21, TLS compat, and TV focus rail"
```

---

### Task 5: 局域网扫码推送服务（LAN QR Sync）

**Files:**
- Create: `android/app-tv/src/main/java/com/reel/tv/lan/TvLanSyncServer.kt`
- Create: `android/app-tv/src/main/java/com/reel/tv/lan/QrBitmapGenerator.kt`
- Create: `android/app-tv/src/main/java/com/reel/tv/ui/components/LanQrDialog.kt`
- Test: `android/app-tv/src/test/java/com/reel/tv/lan/TvLanSyncServerTest.kt`

**Interfaces:**
- Produces:
  - `sealed interface LanPushEvent { data class VodSourceUrl(val url: String); data class VodSourceJson(val name: String, val json: String); data class LiveSourceUrl(val name: String, val url: String, val epgUrl: String); data class LiveSourceContent(val name: String, val content: String, val epgUrl: String); data class SearchQuery(val keyword: String) }`
  - `TvLanSyncServer`: `start(port = 9978): String?`（返回 `http://<lan-ip>:<port>`）、`stop()`、`events: SharedFlow<LanPushEvent>`
  - `QrBitmapGenerator.generate(content: String, sizePx: Int): Bitmap`

- [ ] **Step 1: 编写失败测试覆盖 3 类推送端点与畸形/超大请求防御**

在 `TvLanSyncServerTest.kt` 启动本地随机端口服务，测试：(a) `GET /` 返回中文响应式网页；(b) `POST /api/vod`、`/api/live`、`/api/search` 正常发出对应 `LanPushEvent`；(c) 空 URL、非法 JSON、超过 5MB 请求体返回 HTTP `400/413` 中文错误信息且服务保持存活（覆盖 Review Focus #1 后半部分）。

- [ ] **Step 2: 运行测试确认失败**

Run: `cd android; .\gradlew :app-tv:testDebugUnitTest --tests "*TvLanSyncServerTest*"`
Expected: FAIL。

- [ ] **Step 3: 实现纯 Kotlin `ServerSocket` 轻量 HTTP 服务、`QrBitmapGenerator` 与 `LanQrDialog`**

使用单线程池协程处理 HTTP/1.1 请求（零重型依赖，支持 `application/json` 与 `text/plain` 表单提交，请求体上限 5MB），内置极简暖黑琥珀风格移动端网页，提供影视源/直播源/搜片三个 Tab；`LanQrDialog` 在组件 `DisposableEffect` 退出时自动 `stop()`。

- [ ] **Step 4: 运行测试确认全部通过**

Run: `cd android; .\gradlew :app-tv:testDebugUnitTest --tests "*TvLanSyncServerTest*"`
Expected: PASS。

- [ ] **Step 5: Commit**

```bash
git add android/app-tv/src/main/java/com/reel/tv/lan/ android/app-tv/src/main/java/com/reel/tv/ui/components/LanQrDialog.kt android/app-tv/src/test/
git commit -m "feat(tv): add lightweight LAN HTTP QR sync server for sources and search"
```

---

### Task 6: TV 首页（MUBI + Plex）与片库页

**Files:**
- Create: `android/app-tv/src/main/java/com/reel/tv/ui/home/TvHomeViewModel.kt`
- Create: `android/app-tv/src/main/java/com/reel/tv/ui/home/TvHomeScreen.kt`
- Create: `android/app-tv/src/main/java/com/reel/tv/ui/library/TvLibraryViewModel.kt`
- Create: `android/app-tv/src/main/java/com/reel/tv/ui/library/TvLibraryScreen.kt`
- Test: `android/app-tv/src/test/java/com/reel/tv/ui/home/TvHomeSectionPolicyTest.kt`

**Interfaces:**
- Consumes: `MediaRepository`（首页聚合、继续观看、片库分页）、`ReelPreferences`（`homeSectionPrefs`）、`TvFocusCard`、`LanQrDialog`
- Produces: `TvHomeScreen(onOpenDetail, onResumePlay, onOpenLive, onOpenLanImport)`、`TvLibraryScreen(onOpenDetail)`

- [ ] **Step 1: 编写失败测试验证 TV 端默认隐藏「短剧」板块且支持用户开启**

在 `TvHomeSectionPolicyTest.kt` 验证未自定义偏好时 `short_drama` 默认为 `enabled = false`，用户显式开启后出现在首页行列表中。

- [ ] **Step 2: 实现 `TvHomeViewModel` 与 `TvHomeScreen`**

顶部 MUBI 全宽 16:9 剧照 Hero（左侧渐变暗幕 + 衬线大标题 + 短评 + `[▶ 立即播放]` / `[查看详情]`）；第二行 Plex 样式「继续观看」（16:9 剧照 + 琥珀进度条）；下方横向海报行（焦点移动流畅、保持 `48dp` 左侧安全边距）；无源时展示扫码导入引导卡片。

- [ ] **Step 3: 实现 `TvLibraryViewModel` 与 `TvLibraryScreen`**

顶部横向筛选芯片栏（源站切换、分类筛选）+ 下方 5 列 2:3 海报网格与分页触底自动加载。

- [ ] **Step 4: 编译并运行单测**

Run: `cd android; .\gradlew :app-tv:testDebugUnitTest :app-tv:compileDebugKotlin`
Expected: BUILD SUCCESSFUL。

- [ ] **Step 5: Commit**

```bash
git add android/app-tv/src/main/java/com/reel/tv/ui/home/ android/app-tv/src/main/java/com/reel/tv/ui/library/ android/app-tv/src/test/
git commit -m "feat(tv): implement MUBI/Plex home screen and library grid"
```

---

### Task 7: TV 搜索页（拼音首字母离线联想 + 扫码推搜 + 流式结果）

**Files:**
- Create: `android/app-tv/src/main/java/com/reel/tv/ui/search/PinyinInitialMatcher.kt`
- Create: `android/app-tv/src/main/java/com/reel/tv/ui/search/TvSearchViewModel.kt`
- Create: `android/app-tv/src/main/java/com/reel/tv/ui/search/TvSearchScreen.kt`
- Test: `android/app-tv/src/test/java/com/reel/tv/ui/search/PinyinInitialMatcherTest.kt`

**Interfaces:**
- Consumes: `MediaRepository.searchStreaming()`、`TvLanSyncServer`（监听 `LanPushEvent.SearchQuery`）
- Produces: `PinyinInitialMatcher.match(query: String, candidates: List<String>, limit: Int = 8): List<String>`、`TvSearchScreen(onOpenDetail)`

- [ ] **Step 1: 编写失败测试覆盖拼音首字母联想与边界输入**

在 `PinyinInitialMatcherTest.kt` 验证：`QYN` 命中《庆余年》、`HYNH` 命中《花样年华》、大小写不敏感、含符号/数字/空列表输入不抛异常且返回空列表（覆盖 Review Focus #3）。

- [ ] **Step 2: 运行测试确认失败**

Run: `cd android; .\gradlew :app-tv:testDebugUnitTest --tests "*PinyinInitialMatcherTest*"`
Expected: FAIL。

- [ ] **Step 3: 实现 `PinyinInitialMatcher`（基于轻量 GB2312 首字母分区表，零重依赖）与 `TvSearchViewModel`/`TvSearchScreen`**

左侧布局：A–Z + 0–9 自绘 TV 键盘 + 拼音首字母候选词条 + 搜索历史 + 角落局域网扫码搜片小二维码；右侧布局：流式搜索结果海报网格（带源数量角标）。

- [ ] **Step 4: 运行测试并编译验证**

Run: `cd android; .\gradlew :app-tv:testDebugUnitTest :app-tv:compileDebugKotlin`
Expected: BUILD SUCCESSFUL。

- [ ] **Step 5: Commit**

```bash
git add android/app-tv/src/main/java/com/reel/tv/ui/search/ android/app-tv/src/test/
git commit -m "feat(tv): implement TV search with pinyin initial suggestions and LAN QR push"
```

---

### Task 8: TV 详情页（Letterboxd 风格）与「追剧 / 历史 / 收藏」页

**Files:**
- Create: `android/app-tv/src/main/java/com/reel/tv/ui/detail/TvDetailViewModel.kt`
- Create: `android/app-tv/src/main/java/com/reel/tv/ui/detail/TvDetailScreen.kt`
- Create: `android/app-tv/src/main/java/com/reel/tv/ui/follows/TvFollowsViewModel.kt`
- Create: `android/app-tv/src/main/java/com/reel/tv/ui/follows/TvFollowsScreen.kt`
- Test: `android/app-tv/src/test/java/com/reel/tv/ui/detail/EpisodeRangeChunkerTest.kt`

**Interfaces:**
- Consumes: `MediaRepository`（详情聚合、选集线路、追剧/想看/看过/历史记录）
- Produces: `TvDetailScreen(mediaId, onPlayEpisode, onOpenDetail)`、`TvFollowsScreen(onOpenDetail, onResumePlay)`、`chunkEpisodeRanges(total: Int, pageSize: Int = 20): List<IntRange>`

- [ ] **Step 1: 编写失败测试验证长剧集分组逻辑（`1–20`、`21–40`、`41–46`）**

在 `EpisodeRangeChunkerTest.kt` 验证 0 集、12 集、46 集、120 集时的分组边界。

- [ ] **Step 2: 实现 `TvDetailViewModel` 与 `TvDetailScreen`**

上半屏全宽渐隐剧照 + 左侧 2:3 海报 + 右侧片名、豆瓣/TMDB 评分、简介、动作按钮组（`立即播放/续播`、`追剧`、`想看`、`看过`）；下半屏线路切换标签 + 分组选集网格 + 演职员与相似影片横向行。

- [ ] **Step 3: 实现 `TvFollowsViewModel` 与 `TvFollowsScreen`**

顶部 3 个横向标签（我追的剧带更新角标 / 观看历史 / 想看与收藏），支持长按 OK 或菜单键移除单条记录。

- [ ] **Step 4: 编译并运行单测**

Run: `cd android; .\gradlew :app-tv:testDebugUnitTest :app-tv:compileDebugKotlin`
Expected: BUILD SUCCESSFUL。

- [ ] **Step 5: Commit**

```bash
git add android/app-tv/src/main/java/com/reel/tv/ui/detail/ android/app-tv/src/main/java/com/reel/tv/ui/follows/ android/app-tv/src/test/
git commit -m "feat(tv): implement Letterboxd-style detail screen and follows/history screen"
```

---

### Task 9: TV 点播播放器（遥控快捷键、自动切源、跳过片头片尾、音频直通与防烧屏）

**Files:**
- Create: `android/app-tv/src/main/java/com/reel/tv/player/VodRouteFailoverState.kt`
- Create: `android/app-tv/src/main/java/com/reel/tv/player/TvVodPlayerViewModel.kt`
- Create: `android/app-tv/src/main/java/com/reel/tv/player/TvVodPlayerActivity.kt`
- Test: `android/app-tv/src/test/java/com/reel/tv/player/VodRouteFailoverStateTest.kt`

**Interfaces:**
- Consumes: `ReelPlayerController`（含 `PlayerAudioOptions`、多音轨切换）、`SkipIntroOutroPolicy`、`MediaRepository`（保存续播进度）
- Produces: `TvVodPlayerActivity.createIntent(context, mediaId, routeIndex, episodeIndex)`、`VodRouteFailoverState`

- [ ] **Step 1: 编写失败测试覆盖自动切源防死循环逻辑**

在 `VodRouteFailoverStateTest.kt` 验证：3 条线路中第 0 条超时→切第 1 条→第 1 条失败→切第 2 条→第 2 条也失败时返回 `null`（终止自动切源、不循环，覆盖 Review Focus #4）。

- [ ] **Step 2: 运行测试确认失败**

Run: `cd android; .\gradlew :app-tv:testDebugUnitTest --tests "*VodRouteFailoverStateTest*"`
Expected: FAIL。

- [ ] **Step 3: 实现 `VodRouteFailoverState`、`TvVodPlayerViewModel` 与 `TvVodPlayerActivity`**

实现完整遥控按键映射：`OK` 暂停/播放、`左/右` 短按 10s / 长按连续加速、`下键` 弹出「选集 + 换线路」抽屉、`上键/菜单键` 弹出「音轨与杜比直通 / 人声增强 / 倍速 / 画面比例 / 一键设片头片尾」控制栏；集成 8 秒首帧超时自动切源、5 分钟暂停防烧屏暗化时钟、短剧竖屏画面居中暗边显示。

- [ ] **Step 4: 编译并运行单测**

Run: `cd android; .\gradlew :app-tv:testDebugUnitTest :app-tv:compileDebugKotlin`
Expected: BUILD SUCCESSFUL。

- [ ] **Step 5: Commit**

```bash
git add android/app-tv/src/main/java/com/reel/tv/player/ android/app-tv/src/test/
git commit -m "feat(tv): implement TV VOD player with D-pad shortcuts, auto-failover and Dolby audio controls"
```

---

### Task 10: TV 直播播放器（长辈友好）+ 设置页 + 应用内更新检查

**Files:**
- Create: `android/app-tv/src/main/java/com/reel/tv/ui/live/LiveChannelNavigator.kt`
- Create: `android/app-tv/src/main/java/com/reel/tv/ui/live/TvLiveViewModel.kt`
- Create: `android/app-tv/src/main/java/com/reel/tv/ui/live/TvLiveScreen.kt`
- Create: `android/app-tv/src/main/java/com/reel/tv/ui/settings/TvSettingsViewModel.kt`
- Create: `android/app-tv/src/main/java/com/reel/tv/ui/settings/TvSettingsScreen.kt`
- Create: `android/app-tv/src/main/java/com/reel/tv/update/TvUpdateChecker.kt`
- Test: `android/app-tv/src/test/java/com/reel/tv/ui/live/LiveChannelNavigatorTest.kt`
- Test: `android/app-tv/src/test/java/com/reel/tv/update/TvUpdateCheckerTest.kt`

**Interfaces:**
- Consumes: `MediaRepository`（独立直播源 + TVBox `lives`）、`LiveStreamFailover`、`XmltvEpgParser`、`ReelPlayerController`、`TvLanSyncServer`、`ReelPreferences`
- Produces: `TvLiveScreen`、`TvSettingsScreen`、`TvUpdateChecker.checkLatestTvRelease(currentVersionName)`、`TvUpdateChecker.downloadAndInstall(apkUrl, onProgress)`

- [ ] **Step 1: 编写失败测试覆盖直播换台方向反转、数字键越界保护与 TV Release 过滤**

在 `LiveChannelNavigatorTest.kt` 验证：上加下减 / 上减下加首尾循环、空列表与越界台号 `9999` 安全处理（覆盖 Review Focus #5）；在 `TvUpdateCheckerTest.kt` 验证从混合手机与 TV 附件的 `/releases` JSON 中精准选出最新 `zhangdeng-tv-*.apk`。

- [ ] **Step 2: 运行测试确认失败**

Run: `cd android; .\gradlew :app-tv:testDebugUnitTest --tests "*LiveChannelNavigatorTest*" --tests "*TvUpdateCheckerTest*"`
Expected: FAIL。

- [ ] **Step 3: 实现 `LiveChannelNavigator`、`TvLiveViewModel` 与 `TvLiveScreen`**

进入即全屏续播上次频道；支持 `上/下` 换台、`OK/左键` 呼出大字「常用收藏 / 分组 → 频道」双列抽屉 + 右侧 EPG、`长按 OK` 收藏置顶、`右键` 秒切备用直播源、`0–9` 数字键 1.5 秒防抖跳台。

- [ ] **Step 4: 实现 `TvSettingsViewModel`、`TvSettingsScreen` 与 `TvUpdateChecker`**

设置页收口：扫码导入影视源/直播源、直播源单选切换/删除、启动直达直播开关、换台方向、HDMI 音频直通与人声增强、首页板块定制（含默认关闭的短剧开关）、设备 API/音频能力诊断与一键检查更新（应用内下载 + `FileProvider` 安装 + 二维码兜底）。

- [ ] **Step 5: 全量编译与测试双端最终验证**

Run: `cd android; .\gradlew :core:source:testDebugUnitTest :core:database:testDebugUnitTest :core:player:testDebugUnitTest :core:data:testDebugUnitTest :app-phone:assembleDebug :app-tv:assembleDebug :app-tv:testDebugUnitTest`
Expected: BUILD SUCCESSFUL，双端 APK 均正常产出，所有单测 PASS。

- [ ] **Step 6: Commit**

```bash
git add android/app-tv/
git commit -m "feat(tv): implement elder-friendly live TV player, settings, and in-app TV updater"
```
