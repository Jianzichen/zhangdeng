<p align="center">
  <img src="assets/zhangdeng-icon.svg" width="96" height="96" alt="掌灯 Lamplit Logo" />
</p>

<h1 align="center">掌灯（Lamplit）</h1>

<p align="center">
  静候好片，为你掌一盏放映灯。<br/>
  一款极简暗调、纯净无广告的原生 Android 影视播放器（Kotlin + Jetpack Compose + Media3）。
</p>

<p align="center">
  <a href="https://github.com/Jianzichen/zhangdeng/releases/latest">
    <img src="https://img.shields.io/github/v/release/Jianzichen/zhangdeng?label=%E6%9C%80%E6%96%B0%E7%89%88%E6%9C%AC&color=E9B872&labelColor=16130F&style=flat-square" alt="最新版本" />
  </a>
  <a href="https://github.com/Jianzichen/zhangdeng/releases">
    <img src="https://img.shields.io/github/downloads/Jianzichen/zhangdeng/total?label=%E6%80%BB%E4%B8%8B%E8%BD%BD%E6%AC%A1%E6%95%B0&color=E9B872&labelColor=16130F&style=flat-square" alt="总下载次数" />
  </a>
  <img src="https://img.shields.io/badge/Android-8.0%2B-E9B872?labelColor=16130F&style=flat-square" alt="Android 8.0+" />
</p>

---

## 下载安装

- **直接下载最新 APK（v0.2.0）**：[zhangdeng-v0.2.0-release.apk](https://github.com/Jianzichen/zhangdeng/releases/download/v0.2.0/zhangdeng-v0.2.0-release.apk)
- **全部历史版本与更新日志**：[GitHub Releases](https://github.com/Jianzichen/zhangdeng/releases/latest)

> 系统要求：Android 8.0 及以上。安装后可在 **「我的 → 右上角设置 → 关于 → 检查更新」** 一键检测新版本。

## 免责声明
**掌灯为纯壳本地播放器工具，不内置、不提供、不托管任何影视片源或内容。** 所有影视源配置均由用户自行导入，请确保所导入的外部配置来源合法合规。

## 核心特性
- **纯净无广告**：无开屏广告、无弹窗、无强制登录，冷启动直达内容。
- **多方式导入源**：支持标准 JSON / MacCMS 影视源配置，提供剪贴板智能识别、离线竖屏扫码、本地文件导入。
- **首页高度自定义**：支持热播剧集、热播电影、动漫、少儿、短剧、全球热门（TMDB 优先 + 豆瓣免 Key 兜底），自由开关与调整板块顺序。
- **极速流式搜索**：本地缓存秒出 + 14 路并发在线流式搜索，自动拦截失效源站脏数据并按匹配度排序。
- **顺手播放体验**：
  - 右半屏长按 `2.0×` 快进、左半屏长按 `2.0×` 快退
  - 短剧默认竖屏 / 正片默认横屏 + 顶部一键切换横竖屏
  - 画中画（PiP）、断点续播、DLNA 客厅投屏、HLS（m3u8）离线缓存
- **追剧与历史**：支持「我追的剧」更新检测与系统通知提醒、「观看历史」全量管理。

## 目录结构
- `android/`：原生 Android 客户端源码（`:app-phone` + `:core:*` 多模块架构）
- `assets/`：掌灯矢量图标（SVG）
- `docs/`：产品与宣传文案

## 构建方式
```bash
cd android
./gradlew :app-phone:assembleRelease
```
输出 APK 位于 `android/app-phone/build/outputs/apk/release/zhangdeng-v0.2.0-release.apk`。
