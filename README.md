# MediaGrab

<p>
  <a href="https://github.com/huan798/MediaGrab/releases/latest">
    <img src="https://img.shields.io/github/v/release/huan798/MediaGrab?style=flat-square&color=4F46E5&label=Release" alt="Latest Release" />
  </a>
  <img src="https://img.shields.io/badge/Android-8.0%2B%20(API%2026%2B)-1A936F?style=flat-square" alt="Android 8.0+" />
  <img src="https://img.shields.io/badge/Kotlin-2.2%20%7C%20Compose%20M3-7C3AED?style=flat-square" alt="Kotlin & Compose" />
  <a href="LICENSE">
    <img src="https://img.shields.io/badge/License-Unlicense-64748B?style=flat-square" alt="License" />
  </a>
</p>

**MediaGrab** 是一款基于 **Jetpack Compose（Material 3 Expressive）** 构建的原生 Android 多平台媒体抓取与下载工具。支持 **15+ 主流短视频、社区与插画平台** 免登录无水印高画质解析，兼具流式在线预览、批量并发下载、剪贴板自动识别以及应用内一键在线升级。

---

## 核心特性

- **15+ 平台免登录直连解析**：全程无需填写账号或 Cookie，自动剥离分享口令中的冗余文案，提取无水印最高清视频流（MP4 / DASH 音视频自动混流 / HLS TS 转封装）、高清多图集与长文配图。
- **Material 3 Expressive 原生设计**：
  - 原生矢量呼吸动画首屏、无框胶囊输入栏与对称悬浮操作 Dock；
  - 实时渐变流光下载进度条（展示字节进度、瞬时网速与预计剩余时间）；
  - 下载完成后自动平滑收起为带缩略图的紧凑条幅，支持二段式右滑粒子破碎删除手势；
  - 完整适配浅色 / 深色 / 跟随系统三态主题。
- **四大快捷抓取入口**：
  1. **应用内自动识别**：复制分享链接切回 MediaGrab 即刻自动提取解析；
  2. **系统「分享」直达**：在其他 App 点击系统分享选择 MediaGrab，`singleTask` 实例复用即刻解析；
  3. **无障碍复制悬浮提醒**（可选）：检测到复制分享链接时弹出轻量悬浮提醒与横幅通知，点击直达下载；
  4. **快捷设置磁贴**：下拉系统控制中心点击「视频下载」磁贴一键唤起。
- **内置 Media3 全屏手势播放器**：
  - 支持在线流式预览（含 B 站 DASH 音视频双流同步播放、AcFun HLS m3u8）与本地已下载视频播放；
  - 支持单击显隐控制层、双击左/中/右分区快退/暂停/快进、左右滑动调节进度、上下滑动调节亮度与音量、**画面左右侧长按 `2.0x` 临时倍速播放** 及多档常驻倍速切换。
- **应用内在线检查更新**：
  - 启动静默检测或于「设置 → 应用更新」手动检查 GitHub 最新正式版；
  - 内置官方直连与国内加速镜像自动容灾下载器，校验签名与包完整性后直接拉起系统安装器无缝覆盖升级。

---

## 支持平台一览

| 平台 | 支持媒体类型 | 解析特性说明 |
|---|---|---|
| **抖音** | 视频 / 图集 | 免登录去水印高清直链，兼容 `v.douyin.com` 短链与口令文本 |
| **哔哩哔哩 (B站)** | 视频 (DASH / MP4) | 免登录支持多清晰度选择，DASH 音视频分流下载后本地无损混流为标准 MP4 |
| **小红书** | 视频 / 多图笔记 | 支持 `xhslink.com` 短链与网页链接，提取无水印原图与高清视频 |
| **X (原 Twitter)** | 视频 / GIF / 多图 | 双通道兜底（Syndication + FxTwitter 公共接口），支持多分辨率选择 |
| **快手** | 视频 / 图集 | 支持 `v.kuaishou.com` 短链免登录去水印提取 |
| **微博** | 视频 / 九宫格原图 | 支持移动端与网页端微博正文媒体提取，多清晰度可选 |
| **AcFun** | 视频 (HLS m3u8) | 支持多档画质 m3u8 预览，下载自动拉取分片并封装为本地 MP4 |
| **Pixiv** | 插画单图 / 多图作品 | 免登录提取原画级高清大图并自动携带鉴权 Referer 下载 |
| **Pinterest** | 视频 / 高清图片 | 支持 `pin.it` 短链与详情页高清源提取 |
| **今日头条 / 西瓜视频** | 视频 | 多清晰度视频源提取与文件大小预估 |
| **好看视频** | 视频 | 百度好看视频高清直链解析 |
| **最右** | 视频 / 动图 / 配图 | 帖子内嵌无水印视频与原图提取 |
| **皮皮虾** | 视频 / 图集 | 免登录提取无水印高清视频源 |
| **皮皮搞笑** | 视频 / 图片 | 帖子无水印原视频与配图解析 |
| **腾讯微视** | 视频 | 分享页无水印高清视频直链提取 |

---

## 下载安装

前往 [**GitHub Releases**](https://github.com/huan798/MediaGrab/releases/latest) 页面下载最新正式签名的 `MediaGrab-v*.apk` 安装包（要求 **Android 8.0 / API 26** 及以上设备）。

> 首次安装正式版后，后续版本更新可直接在应用内 **「设置 → 应用更新」** 一键下载并无缝覆盖升级。

---

## 本地构建与自定义签名

### 环境要求
- **JDK 17**（推荐 Temurin 17）
- **Android SDK**（`compileSdk 36`，`build-tools 35.0.0`）

### 编译调试包
```bash
./gradlew testDebugUnitTest assembleDebug
```

### 编译正式签名 Release 包
在项目根目录创建 `keystore.properties`（已被 `.gitignore` 忽略，切勿提交至公开仓库）：
```properties
storeFile=/path/to/your-release.jks
storePassword=YOUR_STORE_PASSWORD
keyAlias=YOUR_KEY_ALIAS
keyPassword=YOUR_KEY_PASSWORD
```
随后执行：
```bash
./gradlew assembleRelease
```
输出安装包位于 `app/build/outputs/apk/release/app-release.apk`（自动启用 V1 + V2 + V3 签名以及 R8 代码与资源压缩）。

### GitHub Actions 自动发版
仓库内置 [`.github/workflows/release.yml`](.github/workflows/release.yml) 自动化发版工作流。在仓库 `Settings → Secrets and variables → Actions` 配置以下 4 项加密密钥后：
- `KEYSTORE_BASE64`（`.jks` 文件的 Base64 编码文本）
- `KEYSTORE_PASSWORD`
- `KEY_ALIAS`
- `KEY_PASSWORD`

推送 `v*` 版本标签（例如 `git tag v1.0.0 && git push origin v1.0.0`）即可自动执行全量单元测试、正式签名打包并发布至 GitHub Releases。

---

## 工程结构

```text
MediaGrab/
├── .github/workflows/
│   └── release.yml                     # GitHub Actions 自动测试、签名与发版流水线
├── app/
│   ├── proguard-rules.pro              # R8 混淆与压缩保护规则
│   └── src/
│       ├── main/java/com/mediagrab/downloader/
│       │   ├── MainActivity.kt         # 主界面、剪贴板自动识别与设置面板
│       │   ├── MediaGrabApp.kt         # Application 全局初始化
│       │   ├── parser/                 # 15+ 平台免登录媒体解析器与 WebState 提取引擎
│       │   ├── download/               # 下载调度、DASH/TS 混流封装与历史持久化
│       │   ├── update/                 # GitHub Release 版本检测、多线路下载与覆盖安装
│       │   ├── service/                # 无障碍复制提醒服务与快捷设置磁贴服务
│       │   ├── ui/                     # M3 Expressive 组件库（矢量动效 Logo、卡片、全屏播放器、弹窗）
│       │   └── util/                   # 国产 ROM 省电策略与自启动设置页精准跳转
│       ├── debug/                      # 仅 Debug 构建包含的自动化测试辅助组件
│       └── test/                       # 各平台解析器、格式化、更新引擎与策略单元测试
├── gradle/wrapper/                     # Gradle 8.9 Wrapper
├── build.gradle.kts
├── settings.gradle.kts
└── LICENSE
```

---

## 免责声明

本项目完全开源免费、无任何广告与数据收集行为，仅供个人学习交流与合法媒体备份使用。下载内容版权归原作者及对应平台所有，请尊重创作者权益，切勿用于任何侵犯版权或商业牟利用途。
