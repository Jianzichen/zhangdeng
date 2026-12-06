# 掌灯（Lamplit）Android TV 版设计文档

> 日期：2026-12-06
> 阶段：Phase 2 — Android TV 版（基于现有 `:core:*` 核心层扩展独立 `:app-tv` 模块）
> 品牌规范与手机版参考：[方案-v0.md](../../方案-v0.md) · [2026-11-29-reel-phone-design.md](./2026-11-29-reel-phone-design.md)

---

## 1. 产品意图与目标（Intent & Why）

在客厅大屏场景下，打造一款**纯净无广告、不内置任何资源**的原生 Android TV 影视与直播播放器。同一台客厅电视往往同时服务两类核心人群：
- **年轻人**：爱追剧、看电影，需要聚合搜源、多线路自动容错、断点续播、按剧跳过片头片尾、以及接近影院的视觉与声画体验。
- **老年人**：主要看央视、卫视等电视直播，需要开机直达或极短路径进台、大字号清晰焦点、符合传统电视习惯的上下键/数字键换台。

视觉与信息架构延续掌灯手机端的三参考组合，并按 3 米客厅观看距离与遥控器操作重构：
- **Plex 骨架**：左侧可收起式导航栏、多源合并片库、「继续观看」无缝续播。
- **MUBI 首页质感**：顶部全宽剧照主推、衬线大标题、暖黑胶片底色（`#0F0E0D`）+ 琥珀强调色（`#E3A857`）、克制留白。
- **Letterboxd 详情页**：背景剧照渐隐、清晰评分与演职员信息、本地追剧/看过/想看记录与多线路选集。

### 目标（Goals）
1. **低版本高兼容**：TV 端（`:app-tv`）与公共核心层（`:core:*`）兼容至 **Android 5.0（API 21）**，覆盖市面上绝大多数存量老旧电视与电视盒子；同时 **`:app-phone` 保持 `minSdk = 26` 不降级**。
2. **极短路径的遥控器交互**：所有高频操作（进直播、换台、点播选集、切线路、快进退）控制在 1–2 步内完成，焦点清晰不丢失。
3. **免遥控器繁琐输入**：影视源、直播源配置与搜片全部支持**局域网扫码推送**（电视展示二维码，手机微信/浏览器打开即填，零额外 App 依赖）。
4. **释放客厅音响 / 回音壁潜力**：支持 Media3 HDMI 音频源码直通（Dolby Digital / DD+ / Atmos / DTS）与多音轨切换，并针对普通电视音响提供软解兜底与人声增强。

### 非目标（Non-Goals，V1 不做）
- **DLNA 投屏**：电视本身即是大屏播放终端，砍掉。
- **画中画（PiP）**：客厅沉浸观影不需要，砍掉。
- **离线缓存下载**：老电视盒子存储空间紧张（常见 8GB/16GB），砍掉。
- **独立竖屏短剧刷流页**：不适合横屏遥控器，砍掉（首页「短剧」横排板块保留能力但默认关闭，可在设置开启；搜索与片库正常包含短剧）。
- **重社交与云端账号同步**：继续保持纯本地 L1 架构，无登录墙。

### 反目标（Anti-Goals，出现即视为失败）
- 在电视上弹出系统默认难用的全屏软键盘让用户用方向键敲几十个字符的源 URL。
- 焦点框不明显、按方向键焦点“飞丢”、或在列表深处按一次返回键直接误退出 App。
- 在 1GB–2GB 内存的老盒子上因实时高斯模糊或原图解码导致明显掉帧、OOM 闪退。
- 老人想看央视直播要经过 4–5 层菜单，或遇到 AC-3/DTS 音轨直接静音无提示。

---

## 2. 技术约束与兼容性（Constraints）

| 约束维度 | 具体要求 |
|---|---|
| **最低系统版本** | `:app-tv` 与 7 个 Android `:core:*` 模块 `minSdk = 21`（Android 5.0），`targetSdk = 35`；`:app-phone` 保持 `minSdk = 26` 不动 |
| **独立包名与产物** | `applicationId = "com.reel.tv"`，输出文件名 `zhangdeng-tv-v{versionName}-{buildType}.apk`，可与手机版/其他应用独立安装 |
| **过扫安全区（Overscan）** | 兼容老电视 3%–5% 边缘裁切：全站主内容区保持左右 `48dp`、上下 `27dp` 安全边距 |
| **老旧硬件性能** | 禁用昂贵的实时高斯模糊（统一用多段线性渐变暗幕遮罩）；Coil 3 严格按控件尺寸降采样解码、限制内存缓存占比，防止低配盒子 OOM |
| **老系统 HTTPS 兼容** | Android 5.0–7.0 设备常因系统根证书过期（如 ISRG Root X1）导致访问 HTTPS 影视源/海报失败，需在 TV 端 OkHttp 网络层做兼容兜底 |
| **桌面入口与图标** | `AndroidManifest.xml` 声明 `android.intent.category.LEANBACK_LAUNCHER`、`android.software.leanback` (`required="false"` 兼容非标准盒子)、`android.hardware.touchscreen` (`required="false"`)，提供 `320×180` `android:banner` 与传统 `mipmap` PNG 图标 |

---

## 3. 技术方案与取舍（Approaches）

| 方案 | 做法 | 优点 | 代价 / 取舍 | 结论 |
|---|---|---|---|---|
| **方案 1：同仓新增 `:app-tv` + Compose for TV** | 7 个 `:core:*` 降至 `minSdk = 21`（修 1 处 `Base64` + 开 `desugaring`）；`:app-phone` 维持 `minSdk = 26`；新建 `:app-tv` 使用 Jetpack Compose + `androidx.tv:tv-material` | 与现有 Kotlin + Compose 栈一致；`:core:*` 零重复维护；最易还原 MUBI/Plex/Letterboxd 质感；双端独立 APK 互不污染体积 | 低内存老盒子上需严格控制重组与图片解码尺寸 | **已选定** |
| 方案 2：同仓新增 `:app-tv` + 传统 Leanback XML | `:core:*` 降到 21，`:app-tv` 使用传统 View + `androidx.leanback` | 极老盒子基础内存占用略低 | Leanback 已实质停更、模板感重，难以做出 MUBI/Letterboxd 质感，且无法复用 `:core:designsystem` | 淘汰 |
| 方案 3：单 APK 合并手机与 TV | 不拆模块，`:app-phone` 内按设备类型切 UI 并整体降到 `minSdk = 21` | 只维护一个 APK | 违背“手机端不降 `minSdk`”要求，且手机/TV 无关功能互相膨胀包体 | 淘汰 |

---

## 4. 模块架构与公共层改造

```mermaid
flowchart TB
  AppPhone[":app-phone (minSdk 26 · 手机 UI)"] --> CoreRepo[":core:data"]
  AppPhone --> CoreUI[":core:designsystem"]
  AppPhone --> CorePlayer[":core:player"]

  AppTv[":app-tv (minSdk 21 · Compose for TV + LAN 服务)"] --> CoreRepo
  AppTv --> CoreUI
  AppTv --> CorePlayer

  CoreRepo --> CoreSource[":core:source"]
  CoreRepo --> CoreMeta[":core:metadata"]
  CoreRepo --> CoreDB[":core:database"]
  CoreRepo --> CoreLive[":core:live"]
  CoreRepo --> CoreModel[":core:model"]
```

### 4.1 `:core:*` 最小化兼容改造（零回归影响 `:app-phone`）
1. **Gradle `minSdk` 与 Desugaring**：
   - 将 `:core:designsystem`、`:core:database`、`:core:source`、`:core:metadata`、`:core:live`、`:core:player`、`:core:data` 的 `defaultConfig.minSdk` 改为 `21`。
   - 为使用 `java.time.*` 的模块（`:core:data`、`:core:live`、`:core:metadata`）及 `:app-tv` 开启 `compileOptions { isCoreLibraryDesugaringEnabled = true }`，并在 `libs.versions.toml` 引入 `com.android.tools:desugar_jdk_libs`。
   - `:app-phone` 保持 `minSdk = 26` 不变，编译与单测全部验证通过。
2. **修复 1 处 API 26 `Base64` 调用**：
   - `android/core/source/.../CloudDriveClassifier.kt:70` 的 `java.util.Base64.getDecoder().decode(b64)` 替换为 Okio `b64.decodeBase64()?.toByteArray()`（OkHttp 已自带 Okio，纯 JVM 实现，不破坏现有单测）。
3. **扩展 `:core:database` 偏好设置与独立直播源表**：
   - `ReelPreferences` 新增 TV 端配置项：`launchDirectlyToLive: Boolean`（默认 `false`）、`liveChannelUpIsNext: Boolean`（默认 `true`，控制上键是下一台还是上一台）、`audioPassthroughEnabled: Boolean`（默认 `true`）、`voiceEnhanceEnabled: Boolean`（默认 `false`）、`lastLiveChannelUrl: String`、`favoriteLiveChannelUrls: Set<String>`、`activeLiveSourceId: String?`。
   - **独立直播源存储（我们的建议决策）**：在 `:core:database` 新增共享表 `LiveSourceEntity`（含 Room 增量迁移，字段含 `id / name / urlOrFilePath / epgUrl / isLocalFile / updatedAt`），并在 `:core:data` 补齐独立直播源的导入（URL / 本地上传 M3U·TXT）、列表读取、切换与删除 API。**与 TVBox 配置内 `lives` 的关系**：采用**单选激活**——用户可在「设置 → 直播源管理」中在独立导入的直播源与当前 TVBox 配置内置的 `lives` 之间任选其一作为当前直播源；未手动指定时默认使用当前激活 TVBox 配置的 `lives` 首位。
4. **扩展 `:core:player`（`ReelPlayerController`）**：
   - 增加可选 `PlayerAudioOptions(passthroughEnabled, voiceEnhanceEnabled)`，不影响手机端现有调用签名。

---

## 5. 信息架构与核心页面设计

### 5.1 全局导航：左侧可收起式导航栏（Plex 骨架）
- 导航项（6 项，从上到下）：**搜索 · 首页 · 直播 · 片库 · 追剧 · 设置**。
- **收起/展开行为**：焦点在左侧栏时展开显示「图标 + 文字 + 掌灯标识」；焦点右移进入内容区后，左侧栏自动收窄为细条（仅保留图标与当前项琥珀指示点），最大化大屏观影面积。
- **冷启动策略（已确认方式 A）**：
  - 默认进入「首页」，且「直播」紧邻首页下方，遥控器 2 步直达。
  - 若用户在设置中开启 **「启动直达直播」**，冷启动后直接全屏进入上次观看的直播频道（无历史时默认进入收藏首位或分组首位频道）。

```text
┌────────┬───────────────────────────────────────────────────┐
│ 掌灯   │  [ 顶部全宽剧照主推（MUBI 质感，渐变暗幕遮罩） ]     │
│        │  花样年华 · 王家卫 · 2000 · 豆瓣 8.8               │
│ 🔍 搜索 │  [ ▶ 立即播放 ]  [ 查看详情 ]                      │
│ 🏠 首页 ├───────────────────────────────────────────────────┤
│ 📺 直播 │  继续观看（16:9 剧照 + 底部琥珀进度条）             │
│ 🎬 片库 │  [▓▓▓░░]   [▓░░░░]   [▓▓▓▓░]                     │
│ ⭐ 追剧 ├───────────────────────────────────────────────────┤
│ ⚙ 设置 │  热播剧集 / 热播电影 / 动漫 / 少儿 / 全球热门 ...   │
└────────┴───────────────────────────────────────────────────┘
```

### 5.2 各页面要点
1. **首页（Home）**：
   - 顶部 **今日一片 / 主推剧照 Hero**（全宽 16:9 剧照 + 左侧渐变暗幕 + 衬线大标题 + 短评 + `[▶ 立即播放]` / `[详情]`）。
   - 第二行 **继续观看**（有播放记录时展示，16:9 剧照 + 进度条 + 集数，点击直接续播）。
   - 下方 **横向分类片单行**（复用 `:core:data` 首页聚合：热播剧集、热播电影、动漫、少儿、全球热门；**「短剧」板块默认关闭，可在「设置 → 首页板块定制」一键开启**）。
   - 若用户尚未导入任何影视源，顶部给出清晰的引导卡片，点击直接弹出「手机扫码导入源」界面。
2. **直播（Live TV）**：
   - 进入即全屏播放（默认续播上次频道），无多余中间列表页，路径最短。
   - 内置**收藏常用台**（置顶「常用收藏」分组，方便老人一眼找到 CCTV-1/5/6/13、本地卫视）。
   - 左侧滑出半透明大字「分组 → 频道」双列抽屉，右侧同步展示当前节目与下一档节目（复用 `:core:live` `XmltvEpgParser`）。
   - 支持单频道多源自动容错（复用 `:core:live` `LiveStreamFailover`）及右键手动秒切备用源。
3. **搜索（Search）**：
   - **左侧**：自绘极简 TV 键盘（支持字母全键盘 + **本地缓存/热门片库拼音首字母联想**，如输 `QYN` 命中本地缓存的《庆余年》候选词，选中中文片名后自动触发全网多源流式搜索；未命中本地缓存的冷门片名可直接扫角落的**局域网扫码搜片二维码**在手机输入中文推送，不额外打包沉重的离线拼音词库或依赖外部不稳定联想接口）+ 搜索历史快捷词。
   - **右侧**：复用 `:core:data` 本地缓存 + 多路并发流式搜索，实时展示带海报与源数量的匹配卡片，点击直达详情页。
4. **片库（Library）**：
   - 顶部横向筛选栏（影视源切换、大类/地区/年份/排序），下方自适应多列海报网格（保持 2:3 比例与稳定焦点记忆）。
5. **详情页（Detail · Letterboxd 风格）**：
   - 上半屏：全宽渐隐背景剧照 + 左侧海报 + 右侧片名、年份、评分（豆瓣/TMDB）、简介、主操作按钮组（`[▶ 立即播放/续播]`、`[追剧/已追]`、`[想看]`、`[看过]`、`[切换线路]`）。
   - 下半屏：多源线路标签 + 选集网格（长剧集自动按 20/50 集分组，如 `1–20`、`21–40`，避免遥控器按几十次右键）+ 演职员列表 + 相似影片。
6. **追剧（My / Follows）**：
   - 顶部横向标签切换：**我追的剧**（带更新角标） / **观看历史** / **想看与收藏**，支持菜单键/长按 OK 删除单条记录。
7. **设置（Settings）**：
   - **源管理（扫码导入）**：影视源与直播源扫码推送入口、已导入源切换/测速/删除。
   - **启动与直播**：启动直达直播开关、换台方向（上加下减 / 上减下加）。
   - **声音与播放**：HDMI 音频直通（杜比/DTS）开关、人声增强开关、默认画面比例。
   - **首页板块定制**：自由开关及调整首页板块顺序（含「短剧」板块，默认关闭）。
   - **关于与更新**：版本号、设备 Android API / 音频能力诊断信息、一键检查更新。
     - **更新检测与安装策略（我们的建议决策）**：请求 GitHub `Jianzichen/zhangdeng` 的 `/releases?per_page=15`，自动匹配最新包含 `zhangdeng-tv-*.apk` 附件的正式 Release（无论后续与手机版合发同一 Tag 还是单独发 `tv-v*` Tag 都能无缝兼容）；检测到新版本后支持**应用内下载进度条 + `FileProvider` 调起系统安装器**（兼容 API 21–35，并保留二维码/直链下载兜底）。

---

## 6. 遥控器交互规范（D-pad Contract）

### 6.1 视觉焦点与防误退
- **焦点态**：获得焦点的卡片缩放 `1.05x`，叠加 `2.5dp` 琥珀色（`#E3A857`）边框与轻柔外发光；未聚焦卡片略微降暗，3 米外一眼锁定当前位置。
- **焦点记忆**：从详情页返回首页/片库、或左右切换导航时，尽量恢复离开前的焦点位置。
- **全局返回键**：在首页/片库深处按一次「返回」，优先回到当前页顶部或聚焦左侧导航栏；在顶层再按一次才弹出轻提示「再按一次退出掌灯」，防止误退桌面。

### 6.2 点播播放器按键映射
| 按键 | 行为 |
|---|---|
| `OK / 确认` | 暂停 / 播放；暂停时自动显示底部极简进度条与当前片名/音轨规格 |
| `左 / 右` | 短按快退 / 快进 10 秒；长按连续加速拖动（带时间浮层预览） |
| `下键` | 直接弹出**「选集 + 换线路」快捷抽屉**（2 步完成切集或换源） |
| `上键` | 弹出**「音轨与音效 / 倍速 / 画面比例 / 跳过片头片尾」**快捷控制栏 |
| `菜单键` | 等同上键快捷控制栏 |
| `返回键` | 若抽屉/控制栏打开则先收起；否则弹出退出播放轻提示或按两次退出 |

- **自动切源容错**：起播超过 8 秒无首帧或遇到致命播放错误时，自动静默尝试同一部剧的下一条可用线路，并 Toast 轻提示「线路 A 超时，已切换至线路 B」。
- **按剧跳过片头片尾**：在快捷控制栏支持一键「将当前进度设为片头结束 / 片尾开始」（复用 `:core:player` `SkipIntroOutroPolicy`），同剧后续集数自动跳过。
- **防烧屏**：暂停超过 5 分钟自动降低画面亮度并显示极简时钟，按任意键恢复。

### 6.3 直播播放器按键映射（长辈优先）
| 按键 | 行为 |
|---|---|
| `上 / 下` | 直接换台（方向可在设置中反转，兼容不同老人习惯） |
| `OK / 左键` | 弹出左侧大字「常用收藏 / 分组 → 频道」双列抽屉 + 右侧 EPG 节目单 |
| `长按 OK`（频道列表内） | 收藏 / 取消收藏该频道（置顶至「常用收藏」） |
| `右键` | 一键切换当前频道的备用直播源 |
| `数字键 0–9` | 传统遥控器按频道号直接跳台（顶部放大显示输入数字，1.5 秒无后续输入自动跳转） |
| `返回键` | 收起抽屉；无抽屉时二次确认退出直播 |

---

## 7. 音频直通与音效增强（Dolby / Soundbar）

1. **HDMI 音频源码直通（Passthrough）**：
   - 在 `ReelPlayerController` 构建 `ExoPlayer` 时，通过 Media3 `AudioCapabilities.getCapabilities(context, audioAttributes, routedDevice)` 探测电视 / HDMI ARC / eARC 回音壁实际支持的编码格式。
   - 开启「音频直通」时，允许 Media3 直接透传 **AC-3（Dolby Digital）、E-AC-3（Dolby Digital Plus）、E-AC-3 JOC（Dolby Atmos）、DTS / DTS-HD** 原始码流给回音壁解码。
   - 在播放器控制栏清晰展示当前音轨规格徽标（如 `EAC3 5.1 · 源码直通`、`AAC 2.0`），并在多音轨片源中支持手动切换音轨（如国语 / 原声 / 5.1 声道）。
2. **老电视 / 普通双声道兜底与人声增强**：
   - 当设备不支持 AC-3 / E-AC-3 / DTS 硬件解码且未连回音壁时，关闭直通或启用软解输出为标准 PCM，避免“有画面没声音”。
   - 提供「人声增强」开关（基于 Android `LoudnessEnhancer` / `AudioTrack` 增益控制，API 21+ 可用），压低过大动态反差、提升夜间观影与老人听对白的清晰度。

---

## 8. 局域网扫码推送服务（LAN QR Sync）

电视端内嵌一个仅在对应页面打开时启动的**轻量级本地 HTTP 服务**（监听局域网 IP 随机/固定端口如 `9978`，页面退出自动关闭，零后台常驻耗电）：
- 电视端用纯二维码矩阵生成（如 ZXing `core`）直接绘制二维码并显示局域网地址（例如 `http://192.168.1.105:9978`）。
- 手机连接同一 Wi-Fi 后，用微信或任意浏览器扫码打开极简响应式网页，直接完成三类操作：
  1. **推送影视源**：粘贴 TVBox / MacCMS 配置 URL，或直接选择手机本地 JSON 文件上传。
  2. **推送直播源**：粘贴 M3U / TXT 直播源 URL，或上传本地列表文件。
  3. **推送搜片词**：输入片名点击发送，电视端搜索页立即触发流式搜索。
- 网页端推送成功后，电视端实时收到回调并自动解析/刷新，无需遥控器二次确认。

---

## 9. 留给实现阶段自主决定的细节（What's Left to the Builder）

以下实现细节无需再次请示，由实施计划与编码阶段按最佳实践决定：
- 局域网 HTTP 服务的具体实现选型（纯 Kotlin `ServerSocket` 极简路由 vs `NanoHTTPD` 等零重依赖方案，优先包体小且兼容 API 21）。
- 老系统 Android 5.0–7.0 HTTPS 根证书兜底的具体实现方式（如在 `:app-tv` 注入自定义 `TrustManager` / 附加 ISRG Root X1 证书或按需引入 `Conscrypt`）。
- Compose for TV 具体版本号选型（与现有 Compose BOM `2024.12.01` 兼容的最新稳定 `androidx.tv:tv-material`）。
- 首页/详情页/直播抽屉的具体字号、间距微调与动画曲线，只要满足 10-foot 可读性、48dp/27dp 过扫安全区及暖黑琥珀视觉规范即可。
- 音频软解兜底（如是否打包轻量 Media3 FFmpeg audio extension 或优先系统解码器探测）的打包体积权衡。
