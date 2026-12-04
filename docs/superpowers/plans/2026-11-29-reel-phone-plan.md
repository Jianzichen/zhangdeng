# 放映室（Reel）Android 手机版实施计划

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 构建并交付「放映室（Reel）」Android 手机版（Kotlin + Jetpack Compose + Media3），兼容影视仓 / TVBox 点播与直播源，还原 [phone.html](file:///e:/Antigravity/Video%20App/prototype/phone.html) 的视觉质感，同时将核心层模块化以便 Phase 2 直接复用至 Android TV 版。

**Architecture:** 采用多模块 Gradle 工程（`:core:model`、`:core:designsystem`、`:core:database`、`:core:source`、`:core:metadata`、`:core:live`、`:core:player`、`:core:data`、`:app-phone`），Hilt 注入、Room + DataStore 本地持久化、OkHttp + Kotlinx Serialization 网络层、Coil 3 图片加载、Media3 播放内核。

**Tech Stack:** Kotlin 2.0, Jetpack Compose (Material 3), AndroidX Media3 (ExoPlayer), Hilt, Room, DataStore, OkHttp, Retrofit, Kotlinx Serialization, Coil 3, QuickJS-Android, JUnit 5 / MockWebServer / Robolectric.

**Spec:** [2026-11-29-reel-phone-design.md](file:///e:/Antigravity/Video%20App/docs/superpowers/specs/2026-11-29-reel-phone-design.md)

## Global Constraints

- 最低系统版本：`minSdk = 26`（Android 8.0），`compileSdk = 35`，`targetSdk = 35`。
- 视觉 Token 严格对齐 `phone.html`：`ink=#16130F`、`ink2=#1F1B16`、`ink3=#2A251E`、`paper=#EFE7DA`、`dim=#A0968A`、`faint=#6C6358`、`lamp=#E9B872`、`lampInk=#2B1F0E`、`line=rgba(239,231,218,0.12)`；海报圆角 `4dp`，卡片 `6dp`，底部弹层 `22dp`。
- 不内置任何影视或直播资源，所有源均由用户导入。
- 第一阶段为纯本地 L1（无账号、无云同步、无社交评论、无弹幕、无离线下载）。
- TMDB API Key 不得硬编码进源码，通过 `local.properties` 或 App 内设置注入，且必须支持自定义镜像/反代 Base URL。
- 工程代码统一放在 `e:\Antigravity\Video App\android\` 下。

## Review Focus

1. **非标准 TVBox 配置 JSON**：含 `//` 或 `/* */` 注释、尾逗号、UTF-8 BOM 或多仓 `urls` 数组的配置，解析器需自动剥离注释并兼容单仓/多仓选择，不得抛出未捕获异常（由 Task 4 测试覆盖）。
2. **带防盗链 Header 的播放地址**：`url` 中附带自定义 `User-Agent` / `Referer` / `headers` JSON 时，需正确透传至 Media3 `DefaultHttpDataSource`（由 Task 6 测试覆盖）。
3. **TMDB 不可达或未配置 Key**：国内直连超时或 401 时，首页「新上线」、片库、搜索与播放必须仍可完整使用，不白屏不阻断（由 Task 5 测试覆盖）。
4. **TMDB 推荐片在用户源中无匹配线路**：详情页不能无限加载或崩溃，应明确显示「当前源暂无可播线路」并提供「重新搜源 / 管理源」入口（由 Task 7 测试覆盖）。
5. **直播单条流失效**：同一频道多条流需自动去重归组，当前流报错或超时后自动切下一条备用流，全部失败时给出清晰提示（由 Task 8 测试覆盖）。

---

## 文件与模块总览

```
e:\Antigravity\Video App\android\
├── settings.gradle.kts
├── build.gradle.kts
├── gradle/libs.versions.toml
├── core/
│   ├── model/         # 纯 Kotlin 领域模型（MediaItem, PlayRoute, LiveChannel 等）
│   ├── designsystem/  # Compose 色彩、字体、海报/剧照卡片、评分柱状图
│   ├── database/      # Room 实体/DAO/数据库 + DataStore 设置 + CSV 导出
│   ├── source/        # TVBox JSON 解析、Type 0/1/3/JS 适配器、聚合搜索、测速
│   ├── metadata/      # TitleCleaner、TMDB 客户端、缓存匹配、首页混合规则生成器
│   ├── live/          # M3U / TXT 直播源解析、XMLTV EPG 解析
│   ├── player/        # Media3 封装、跳过片头片尾状态机、字幕、DLNA 投屏
│   └── data/          # 统一 Repository（聚合 source + metadata + database + live）
└── app-phone/         # Jetpack Compose 手机端 UI（首页/详情/播放器/片库/搜索/直播/我的/源管理）
```

---

### Task 1: Android 工具链配置与多模块工程骨架（M0）

**Files:**
- Create: `android/settings.gradle.kts`
- Create: `android/build.gradle.kts`
- Create: `android/gradle.properties`
- Create: `android/gradle/libs.versions.toml`
- Create: `android/core/{model,designsystem,database,source,metadata,live,player,data}/build.gradle.kts`
- Create: `android/app-phone/build.gradle.kts`
- Create: `android/app-phone/src/main/AndroidManifest.xml`
- Create: `android/app-phone/src/main/java/com/reel/phone/ReelApplication.kt`
- Create: `android/app-phone/src/main/java/com/reel/phone/MainActivity.kt`

**Interfaces:**
- Produces: 可正常编译的多模块 Gradle 骨架，包名 `com.reel.phone`，各核心模块命名空间 `com.reel.core.<name>`。

- [ ] **Step 1: 安装并验证 JDK 17 与 Android CLI / SDK**
  - 使用 `winget install EclipseAdoptium.Temurin.17.JDK` 安装 JDK 17；安装 Google `android` CLI 并执行 `android sdk install platforms/android-35 build-tools/35.0.0 platform-tools`。
  - 验证：`java -version` 输出 17.x，`android info` 返回有效 SDK 路径。

- [ ] **Step 2: 创建根 Gradle 配置与版本目录 `gradle/libs.versions.toml`**
  - 锁定 Kotlin 2.0.21、AGP 8.7.3、Compose BOM、Media3 1.5.x、Hilt 2.52、Room 2.6.1、OkHttp 4.12、Coil 3、Kotlinx Serialization 1.7、JUnit 5 / MockWebServer。
  - 在 `local.properties` 中写入 `sdk.dir` 与可选 `TMDB_API_KEY`（加入 `.gitignore`）。

- [ ] **Step 3: 创建 8 个 `:core:*` 模块与 `:app-phone` 空壳入口**
  - 配置模块间依赖关系（`:core:model` 为纯 JVM Kotlin 库；`:app-phone` 启用 Compose + Hilt + `BuildConfig` 注入 `TMDB_API_KEY`）。
  - `MainActivity` 启动 `ReelApp()` 占位 Composable。

- [ ] **Step 4: 验证构建通过**
  - Run: `.\gradlew.bat :app-phone:assembleDebug`
  - Expected: `BUILD SUCCESSFUL`，生成 `app-phone/build/outputs/apk/debug/app-phone-debug.apk`。

- [ ] **Step 5: 提交骨架代码**
  - `git init`（如未初始化）并提交 `chore: bootstrap multi-module Android project`。

---

### Task 2: 领域模型与视觉设计系统（`:core:model` + `:core:designsystem`）

**Files:**
- Create: `android/core/model/src/main/java/com/reel/core/model/MediaModels.kt`
- Create: `android/core/model/src/main/java/com/reel/core/model/SourceModels.kt`
- Create: `android/core/model/src/main/java/com/reel/core/model/LiveModels.kt`
- Create: `android/core/model/src/main/java/com/reel/core/model/UserModels.kt`
- Test: `android/core/model/src/test/java/com/reel/core/model/MediaModelsTest.kt`
- Create: `android/core/designsystem/src/main/java/com/reel/core/designsystem/theme/ReelTheme.kt`
- Create: `android/core/designsystem/src/main/java/com/reel/core/designsystem/component/ReelCards.kt`
- Create: `android/core/designsystem/src/main/java/com/reel/core/designsystem/component/RatingDistribution.kt`

**Interfaces:**
- Produces:
  - `MediaItem(id, tmdbId, title, originalTitle, year, kind, region, director, runtimeMinutes, totalEpisodes, genres, posterUrl, backdropUrl, tagline, synopsis, externalRatings, ratingDist, cast, routes)`
  - `PlayRoute(siteKey, siteName, vodId, qualityTag, latencyMs, episodes: List<Episode>, headers: Map<String, String>)`
  - `Episode(index, name, playUrl, parseFlag, headers)`
  - `SourceConfig(id, name, url, spiderJar, sites, parses, lives, isActive, updatedAt)`
  - `LiveChannel(id, number, name, group, streams: List<String>, logoUrl)` / `EpgProgram(channelName, title, startEpochMs, endEpochMs)`
  - `ReelTheme`, `ReelColors`, `PosterCard`, `StillCard`, `RatingDistributionChart`, `SourceChip`

- [ ] **Step 1: 编写 `:core:model` 单元测试**
  - 测试 `MediaItem.formattedDuration()`（电影返回 `98 分钟`，剧集返回 `30 集`）及 `WatchHistory.remainingText()`（如 `剩 23 分钟` / `剩 1 小时 12 分`）。

- [ ] **Step 2: 运行测试确认失败**
  - Run: `.\gradlew.bat :core:model:test`
  - Expected: FAIL（类未定义）。

- [ ] **Step 3: 实现领域模型与 `:core:designsystem`**
  - 实现上述数据类与格式化扩展函数。
  - 实现 `ReelTheme`（严格使用 Global Constraints 中的 9 个色值、衬线标题与黑体正文字体族、等宽数字 `tnum`）及基础卡片/评分柱状图组件。

- [ ] **Step 4: 运行测试与编译检查**
  - Run: `.\gradlew.bat :core:model:test :core:designsystem:compileDebugKotlin`
  - Expected: PASS / BUILD SUCCESSFUL。

- [ ] **Step 5: 提交**
  - `feat(core): add domain models and Reel Compose design system`

---

### Task 3: 本地持久化层与 CSV 备份（`:core:database`）

**Files:**
- Create: `android/core/database/src/main/java/com/reel/core/database/ReelDatabase.kt`
- Create: `android/core/database/src/main/java/com/reel/core/database/entity/Entities.kt`
- Create: `android/core/database/src/main/java/com/reel/core/database/dao/Daos.kt`
- Create: `android/core/database/src/main/java/com/reel/core/database/prefs/ReelPreferences.kt`
- Create: `android/core/database/src/main/java/com/reel/core/database/export/DiaryCsvExporter.kt`
- Test: `android/core/database/src/test/java/com/reel/core/database/DiaryCsvExporterTest.kt`
- Test: `android/core/database/src/test/java/com/reel/core/database/ReelDatabaseTest.kt`

**Interfaces:**
- Consumes: `:core:model`
- Produces:
  - `HistoryDao`: `observeContinueWatching(limit)`, `upsert(WatchHistoryEntity)`, `getSkipConfig(mediaKey)`, `saveSkipConfig(mediaKey, introSec, outroSec)`
  - `DiaryDao`: `observeDiary()`, `upsert(DiaryEntryEntity)`, `observeYearStats(year)`
  - `WatchlistDao` / `CustomListDao` / `TmdbCacheDao`（含 30 天过期校验）/ `SourceConfigDao`
  - `ReelPreferences`: `activeConfigId`, `activeSiteKey`, `tmdbBaseUrl`, `tmdbImageBaseUrl`, `tmdbApiKey`, `doubanHotEnabled`
  - `DiaryCsvExporter.export(entries: List<DiaryEntry>): String`（兼容 Letterboxd CSV 列头 `Date,Name,Year,Rating,Review`）

- [ ] **Step 1: 编写 CSV 导出与 Room DAO 失败测试**
  - 测试 `DiaryCsvExporter` 正确转义含逗号、双引号、换行的短评，并输出 `Date,Name,Year,Rating,Review`。
  - 测试 `ReelDatabaseTest`（Robolectric 内存库）：写入播放进度后按 `updatedAt DESC` 查出继续观看；TMDB 缓存超过 30 天返回 `null`。

- [ ] **Step 2: 运行测试确认失败**
  - Run: `.\gradlew.bat :core:database:testDebugUnitTest`
  - Expected: FAIL。

- [ ] **Step 3: 实现 Room Entities、DAOs、DataStore 与 `DiaryCsvExporter`**
  - 提供 Hilt `@Module` 暴露 `ReelDatabase`、各 DAO 与 `ReelPreferences`。

- [ ] **Step 4: 运行测试验证通过**
  - Run: `.\gradlew.bat :core:database:testDebugUnitTest`
  - Expected: PASS。

- [ ] **Step 5: 提交**
  - `feat(database): add Room schema, DataStore preferences, and CSV exporter`

---

### Task 4: TVBox 配置解析与 Type 0/1 采集站适配（`:core:source`）

**Files:**
- Create: `android/core/source/src/main/java/com/reel/core/source/config/TvBoxConfigParser.kt`
- Create: `android/core/source/src/main/java/com/reel/core/source/adapter/VodAdapter.kt`
- Create: `android/core/source/src/main/java/com/reel/core/source/adapter/CmsJsonAdapter.kt`
- Create: `android/core/source/src/main/java/com/reel/core/source/adapter/CmsXmlAdapter.kt`
- Create: `android/core/source/src/main/java/com/reel/core/source/adapter/PlayUrlParser.kt`
- Create: `android/core/source/src/main/java/com/reel/core/source/aggregate/SourceAggregator.kt`
- Test: `android/core/source/src/test/java/com/reel/core/source/TvBoxConfigParserTest.kt`
- Test: `android/core/source/src/test/java/com/reel/core/source/CmsAdapterTest.kt`
- Test: `android/core/source/src/test/java/com/reel/core/source/SourceAggregatorTest.kt`

**Interfaces:**
- Consumes: `:core:model`
- Produces:
  - `TvBoxConfigParser.parse(rawText: String, sourceUrl: String): ParsedConfig`（返回 `SingleRepo(SourceConfig)` 或 `MultiRepo(List<RepoEntry>)`）
  - `VodAdapter`: `fetchHome(site)`, `fetchCategory(site, typeId, page)`, `fetchDetail(site, vodId)`, `search(site, keyword)`
  - `SourceAggregator`: `searchAll(sites, keyword): Flow<List<AggregatedVod>>`（最大并发 6、单站 5s 超时）、`pingSites(sites): Flow<Map<String, Int?>>`

- [ ] **Step 1: 编写配置解析、CMS 适配与聚合搜索的失败测试**
  - `TvBoxConfigParserTest`：含 `//` 注释、尾逗号、UTF-8 BOM 的单仓 JSON 成功解析；含 `urls` 数组的多仓 JSON 返回 `MultiRepo` 而非崩溃（覆盖 Review Focus #1）。
  - `CmsAdapterTest`（MockWebServer）：解析 Type 1 JSON 和 Type 0 XML 列表与详情；`PlayUrlParser` 正确拆分 `线路A$$$线路B` 与 `第1集$url1#第2集$url2`。
  - `SourceAggregatorTest`：模拟 1 个快站 + 1 个超时站（>5s），验证不阻塞整体结果且同名影片线路正确合并。

- [ ] **Step 2: 运行测试确认失败**
  - Run: `.\gradlew.bat :core:source:testDebugUnitTest`
  - Expected: FAIL。

- [ ] **Step 3: 实现 `TvBoxConfigParser`、`PlayUrlParser`、`CmsJsonAdapter`、`CmsXmlAdapter` 与 `SourceAggregator`**
  - 使用 `Semaphore(6)` + `withTimeoutOrNull(5_000L)` 控制并发与超时。

- [ ] **Step 4: 运行测试验证通过**
  - Run: `.\gradlew.bat :core:source:testDebugUnitTest`
  - Expected: PASS。

- [ ] **Step 5: 提交**
  - `feat(source): add TVBox config parser, Type 0/1 adapters, and concurrent aggregator`

---

### Task 5: 标题清洗、TMDB 匹配与首页混合规则（`:core:metadata`）

**Files:**
- Create: `android/core/metadata/src/main/java/com/reel/core/metadata/TitleCleaner.kt`
- Create: `android/core/metadata/src/main/java/com/reel/core/metadata/TmdbClient.kt`
- Create: `android/core/metadata/src/main/java/com/reel/core/metadata/DoubanClient.kt`
- Create: `android/core/metadata/src/main/java/com/reel/core/metadata/MetadataEnricher.kt`
- Create: `android/core/metadata/src/main/java/com/reel/core/metadata/HomeFeedGenerator.kt`
- Test: `android/core/metadata/src/test/java/com/reel/core/metadata/TitleCleanerTest.kt`
- Test: `android/core/metadata/src/test/java/com/reel/core/metadata/HomeFeedGeneratorTest.kt`

**Interfaces:**
- Consumes: `:core:model`, `:core:database` (`TmdbCacheDao`, `ReelPreferences`), `:core:source`
- Produces:
  - `TitleCleaner.clean(rawTitle: String): CleanedTitle(title, year, season)`
  - `MetadataEnricher.enrich(item: MediaItem): MediaItem`（优先读 30 天 Room 缓存，未命中再查 TMDB，失败原样回退）
  - `HomeFeedGenerator.loadHome(date: LocalDate, activeSite: SiteConfig?): HomeFeed`（包含 `todayFilm`, `featuredCollection`, `newArrivals`, `hiddenGems`）

- [ ] **Step 1: 编写标题清洗与首页混合规则失败测试**
  - `TitleCleanerTest`：`"花样年华 4K修复版 (2000)"` → `("花样年华", 2000, null)`；`"繁花 第一季 更新至08"` → `("繁花", null, 1)`；`"沙丘2.BD1080P中字"` → `("沙丘2", null, null)`。
  - `HomeFeedGeneratorTest`（MockWebServer）：
    - 同一 `LocalDate` 多次调用返回同一部 `todayFilm`。
    - 模拟 TMDB 401 / 超时时，`newArrivals` 仍正常返回主源数据且不抛异常（覆盖 Review Focus #3）。
    - 模拟豆瓣热门 403 时静默降级至 TMDB Trending。

- [ ] **Step 2: 运行测试确认失败**
  - Run: `.\gradlew.bat :core:metadata:testDebugUnitTest`
  - Expected: FAIL。

- [ ] **Step 3: 实现 `TitleCleaner`、`TmdbClient`、`DoubanClient`、`MetadataEnricher` 与 `HomeFeedGenerator`**
  - `TmdbClient` 每次请求读取 `ReelPreferences.tmdbBaseUrl` 与 `tmdbApiKey`，支持热切换镜像地址。
  - 内置 15 套 Discover 策展模板，按 `date.get(IsoFields.WEEK_OF_WEEK_BASED_YEAR)` 轮换。

- [ ] **Step 4: 运行测试验证通过**
  - Run: `.\gradlew.bat :core:metadata:testDebugUnitTest`
  - Expected: PASS。

- [ ] **Step 5: 提交**
  - `feat(metadata): add title cleaner, TMDB cache enricher, and hybrid home feed`

---

### Task 6: Media3 播放器内核与横屏播放页（`:core:player` + `:app-phone`）

**Files:**
- Create: `android/core/player/src/main/java/com/reel/core/player/HeaderExtractor.kt`
- Create: `android/core/player/src/main/java/com/reel/core/player/SkipIntroOutroPolicy.kt`
- Create: `android/core/player/src/main/java/com/reel/core/player/ReelPlayerController.kt`
- Create: `android/app-phone/src/main/java/com/reel/phone/player/PlayerActivity.kt`
- Create: `android/app-phone/src/main/java/com/reel/phone/player/PlayerScreen.kt`
- Test: `android/core/player/src/test/java/com/reel/core/player/HeaderExtractorTest.kt`
- Test: `android/core/player/src/test/java/com/reel/core/player/SkipIntroOutroPolicyTest.kt`

**Interfaces:**
- Consumes: `:core:model`, `:core:database` (`HistoryDao`), `:core:designsystem`
- Produces:
  - `HeaderExtractor.extract(rawUrl: String, routeHeaders: Map<String, String>): MediaRequest(cleanUrl, headers)`
  - `ReelPlayerController`: `play(MediaRequest, startPositionMs)`, `setSpeed(Float)`, `switchRoute(PlayRoute, Episode)`, `release()`
  - `PlayerActivity`（独立横屏 Activity，支持 `android:supportsPictureInPicture="true"`）

- [ ] **Step 1: 编写 Header 提取与跳过片头片尾策略失败测试**
  - `HeaderExtractorTest`：解析 `https://cdn.example/a.m3u8|Referer=https://ref.com&User-Agent=CustomUA` 并合并 `routeHeaders`（覆盖 Review Focus #2）。
  - `SkipIntroOutroPolicyTest`：设置片头 92 秒后，播放位置处于 0~90 秒时返回目标跳转 `92_000L`；用户手动拖回片头内时不重复触发死循环。

- [ ] **Step 2: 运行测试确认失败**
  - Run: `.\gradlew.bat :core:player:testDebugUnitTest`
  - Expected: FAIL。

- [ ] **Step 3: 实现 `HeaderExtractor`、`SkipIntroOutroPolicy`、`ReelPlayerController` 与 `PlayerScreen`**
  - 使用 Media3 `DefaultHttpDataSource.Factory().setDefaultRequestProperties(headers)` 透传防盗链 Header。
  - `PlayerScreen` 还原 `phone.html` 横屏播放页：3.5s 自动隐藏控制条、手势调亮度/音量/进度、跳过片头浮钮、倍速切换、右侧抽屉（线路/选集/字幕）、PiP 画中画按钮、每 5 秒同步进度到 `HistoryDao`。

- [ ] **Step 4: 运行测试与编译验证**
  - Run: `.\gradlew.bat :core:player:testDebugUnitTest :app-phone:compileDebugKotlin`
  - Expected: PASS / BUILD SUCCESSFUL。

- [ ] **Step 5: 提交**
  - `feat(player): add Media3 controller, header passthrough, skip policy, and landscape PlayerScreen`

---

### Task 7: 统一数据仓库与手机端核心页面（`:core:data` + `:app-phone`）

**Files:**
- Create: `android/core/data/src/main/java/com/reel/core/data/MediaRepository.kt`
- Create: `android/app-phone/src/main/java/com/reel/phone/navigation/ReelNavHost.kt`
- Create: `android/app-phone/src/main/java/com/reel/phone/ui/home/HomeScreen.kt`
- Create: `android/app-phone/src/main/java/com/reel/phone/ui/detail/DetailScreen.kt`
- Create: `android/app-phone/src/main/java/com/reel/phone/ui/detail/DetailViewModel.kt`
- Create: `android/app-phone/src/main/java/com/reel/phone/ui/library/LibraryScreen.kt`
- Create: `android/app-phone/src/main/java/com/reel/phone/ui/search/SearchScreen.kt`
- Create: `android/app-phone/src/main/java/com/reel/phone/ui/me/MeScreen.kt`
- Create: `android/app-phone/src/main/java/com/reel/phone/ui/sources/SourcesScreen.kt`
- Test: `android/app-phone/src/test/java/com/reel/phone/ui/detail/DetailViewModelTest.kt`

**Interfaces:**
- Consumes: `:core:model`, `:core:designsystem`, `:core:database`, `:core:source`, `:core:metadata`, `:core:player`
- Produces: 完整 4-Tab 导航 + 6 个核心页面（首页、详情、片库、搜索、我的、源管理）。

- [ ] **Step 1: 编写 `DetailViewModelTest` 失败测试**
  - 测试用户给影片打 4 星时，自动标记为「看过」并向 `DiaryDao` 写入今日记录。
  - 测试从 TMDB 推荐进入详情页且聚合搜源返回空列表时，UI 状态为 `RouteState.Empty` 并提供「重新搜源 / 管理源」操作，不崩溃不无限 loading（覆盖 Review Focus #4）。

- [ ] **Step 2: 运行测试确认失败**
  - Run: `.\gradlew.bat :app-phone:testDebugUnitTest`
  - Expected: FAIL。

- [ ] **Step 3: 实现 `MediaRepository`、导航骨架与 6 个核心页面**
  - 严格对齐 `phone.html` 的排版层级：首页竖排大标题头图 + 继续观看 + 本周专题 + 新上线 + 高分冷门榜单；详情页剧照渐隐 + 海报 + 评分分布 + 本地打分 + 选集与线路；片库三列海报 + 站点切换弹层；聚合搜索；我的（年度统计 + 按月分组日记 + CSV 导出入口）；源管理（URL/本地文件/扫码导入 + 测速）。

- [ ] **Step 4: 运行单元测试与 APK 构建**
  - Run: `.\gradlew.bat :app-phone:testDebugUnitTest :app-phone:assembleDebug`
  - Expected: PASS / BUILD SUCCESSFUL。

- [ ] **Step 5: 提交**
  - `feat(phone): implement Home, Detail, Library, Search, Me, and Sources screens`

---

### Task 8: 直播模块与 EPG 节目单（`:core:live` + `:app-phone`）

**Files:**
- Create: `android/core/live/src/main/java/com/reel/core/live/LivePlaylistParser.kt`
- Create: `android/core/live/src/main/java/com/reel/core/live/XmltvEpgParser.kt`
- Create: `android/core/live/src/main/java/com/reel/core/live/LiveStreamFailover.kt`
- Create: `android/app-phone/src/main/java/com/reel/phone/ui/live/LiveScreen.kt`
- Create: `android/app-phone/src/main/java/com/reel/phone/ui/live/LiveViewModel.kt`
- Test: `android/core/live/src/test/java/com/reel/core/live/LivePlaylistParserTest.kt`
- Test: `android/core/live/src/test/java/com/reel/core/live/XmltvEpgParserTest.kt`
- Test: `android/core/live/src/test/java/com/reel/core/live/LiveStreamFailoverTest.kt`

**Interfaces:**
- Consumes: `:core:model`, `:core:player`, `:core:designsystem`
- Produces:
  - `LivePlaylistParser.parse(content: String): List<LiveChannel>`（支持 M3U 与 TXT，同名频道多条流自动合并）
  - `XmltvEpgParser.parse(input: InputStream, nowEpochMs: Long): Map<String, ChannelEpg>`
  - `LiveStreamFailover`（记录当前频道流索引，失败自动返回下一条流或 `null`）

- [ ] **Step 1: 编写 M3U/TXT、XMLTV 与流故障切换失败测试**
  - `LivePlaylistParserTest`：解析含 `group-title` 的 M3U 和含 `#genre#` 的 TXT，同名频道 `CCTV-6` 的 3 条流合并为一个 `LiveChannel`。
  - `XmltvEpgParserTest`：给定当前时间戳，正确返回正在播节目、进度百分比与下一档节目。
  - `LiveStreamFailoverTest`：3 条流依次报错时自动切到第 2、第 3 条，全部失败后返回 `null` 触发提示（覆盖 Review Focus #5）。

- [ ] **Step 2: 运行测试确认失败**
  - Run: `.\gradlew.bat :core:live:testDebugUnitTest`
  - Expected: FAIL。

- [ ] **Step 3: 实现解析器、故障切换与 `LiveScreen`**
  - `LiveScreen` 还原 `phone.html` 直播页：上方 16:9 直播播放窗 + 正在播/下一档进度条 + 节目单弹层 + 分组 Tab + 频道列表 + 全屏按钮。

- [ ] **Step 4: 运行测试与构建**
  - Run: `.\gradlew.bat :core:live:testDebugUnitTest :app-phone:assembleDebug`
  - Expected: PASS / BUILD SUCCESSFUL。

- [ ] **Step 5: 提交**
  - `feat(live): add M3U/TXT playlist parser, XMLTV EPG, failover, and LiveScreen`

---

### Task 9: Type 3 Jar / JS 爬虫兼容与 DLNA 投屏（`:core:source` + `:core:player`）

**Files:**
- Create: `android/core/source/src/main/java/com/reel/core/source/spider/JarSpiderLoader.kt`
- Create: `android/core/source/src/main/java/com/reel/core/source/spider/JsSpiderLoader.kt`
- Create: `android/core/source/src/main/java/com/reel/core/source/spider/SpiderBridge.kt`
- Create: `android/core/player/src/main/java/com/reel/core/player/dlna/DlnaCaster.kt`
- Test: `android/core/source/src/test/java/com/reel/core/source/SpiderBridgeTest.kt`
- Test: `android/core/player/src/test/java/com/reel/core/player/dlna/DlnaCasterTest.kt`

**Interfaces:**
- Consumes: `:core:source` (`VodAdapter`), `:core:player`
- Produces:
  - `JarSpiderLoader`（基于隔离 `DexClassLoader`，兼容 CatVod `Spider` 协议；首次加载前在 UI 层弹出安全风险确认框）
  - `JsSpiderLoader`（基于 QuickJS）
  - `DlnaCaster`: `discoverDevices(): Flow<List<DlnaDevice>>`, `cast(device, url, title)`

- [ ] **Step 1: 编写 Spider 协议桥接与 DLNA SSDP/SOAP 失败测试**
  - `SpiderBridgeTest`：验证 Jar URL 校验（拒绝非 http/https/file 及空路径）与 CatVod 返回 JSON 到 `MediaItem` 的映射。
  - `DlnaCasterTest`：解析标准 SSDP `M-SEARCH` 响应提取 `LOCATION`，并校验 `SetAVTransportURI` SOAP XML 对 `&`、`"` 的转义。

- [ ] **Step 2: 运行测试确认失败**
  - Run: `.\gradlew.bat :core:source:testDebugUnitTest :core:player:testDebugUnitTest`
  - Expected: FAIL。

- [ ] **Step 3: 实现 `JarSpiderLoader`、`JsSpiderLoader` 与 `DlnaCaster` 并接入详情/播放页投屏按钮**

- [ ] **Step 4: 运行测试与构建**
  - Run: `.\gradlew.bat :core:source:testDebugUnitTest :core:player:testDebugUnitTest :app-phone:assembleDebug`
  - Expected: PASS / BUILD SUCCESSFUL。

- [ ] **Step 5: 提交**
  - `feat(source,player): add Type 3 Jar/JS spider loaders and DLNA casting`

---

### Task 10: R8 混淆规则、真机/模拟器冒烟验证与 Release APK（M4）

**Files:**
- Modify: `android/app-phone/build.gradle.kts`
- Create: `android/app-phone/proguard-rules.pro`

**Interfaces:**
- Produces: 可直接安装的签名 Release APK（`app-phone-release.apk`）。

- [ ] **Step 1: 配置 ProGuard / R8 混淆与保留规则**
  - 保留 Kotlinx Serialization `@Serializable` 类、Room 生成类、Media3 接口及 CatVod Spider 反射入口。

- [ ] **Step 2: 运行全量单元测试**
  - Run: `.\gradlew.bat testDebugUnitTest`
  - Expected: 所有模块测试 PASS。

- [ ] **Step 3: 构建 Release APK 并检查包体**
  - Run: `.\gradlew.bat :app-phone:assembleRelease`
  - Expected: `BUILD SUCCESSFUL`，生成签名 APK。

- [ ] **Step 4: 在 Android 模拟器或真机上启动并截图核对**
  - 使用 `android run` 部署到设备，用 `android screen capture` 检查首页、详情页、片库、直播、我的与源管理 6 个页面的实际渲染效果，对照 `phone.html` 修复任何字体、间距或裁剪偏差。

- [ ] **Step 5: 最终提交**
  - `chore(release): add R8 keep rules and verify release APK`
