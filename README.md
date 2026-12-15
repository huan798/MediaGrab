# XVideoDownloader

X（原 Twitter）视频下载器 Android App。

## 功能

- 输入多条推文分享链接（每行一个），批量解析
- 从 X App「分享」到本应用：`singleTask` 复用同一实例，分享多少次也只有一个后台任务
- 解析结果以内嵌视频卡片展示，可直接流式播放（Media3 ExoPlayer）
- 每条视频卡片带下载图标，点击弹出分辨率选择菜单
- 选择分辨率后通过系统 DownloadManager 下载（通知栏进度、断点续传）
- 输入框与解析按钮固定在屏幕底部，单手点击更舒适
- 顶栏「历史」图标：查看之前的下载任务（实时进度/完成态，可一键清空记录）
  - 每条记录带方形媒体缩略图（视频封面/图片），点击全屏播放视频或查看原图
  - 顶部垃圾桶：清除历史 / 清除历史和储存；每条记录右侧垃圾桶：仅针对该条
  - 本地文件被删除后，点击该条会提示是否重新下载
- 解析链路两级兜底，全程免登录、无需 Cookie：
  1. X 公开 syndication 接口（普通公开推文）
  2. FxTwitter 公共 API（`api.fxtwitter.com`，其服务端可解析敏感/NSFW 内容）

## 技术栈

- Kotlin + Jetpack Compose（Material 3）
- Media3 ExoPlayer 播放
- OkHttp 网络请求
- 系统 DownloadManager 下载
- minSdk 26（Android 8.0）

## 构建

需 JDK 17 + Android SDK（命令行版即可，无需 Android Studio）：

```
./gradlew assembleDebug
```

SDK 与 JDK 均建议安装在 D 盘（本机 C 盘空间紧张）。

## 目录结构

```
app/src/main/java/com/xvideo/downloader/
├── MainActivity.kt        # 入口 + Compose 界面（singleTask 复用、历史入口）
├── parser/
│   └── TweetParser.kt     # syndication 接口解析推文视频与分辨率
├── download/
│   ├── VideoDownloader.kt # DownloadManager 封装
│   └── DownloadHistory.kt # 下载历史持久化（DataStore + JSON）
└── ui/
    ├── VideoCard.kt       # 视频卡片（播放器 + 下载菜单）
    └── HistoryScreen.kt   # 下载历史页
```
