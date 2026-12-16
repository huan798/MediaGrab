# 快手 + 微博 + AcFun 解析下载 实施计划

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 为 XVideoDownloader 新增快手、微博、AcFun 三平台解析与下载（含微博图集、快手图集、AcFun HLS 视频），沿用现有「粘链接→解析→选画质→下载」体验。

**Architecture:** 每平台一个 `XxxParser.kt`（纯 OkHttp + org.json，免登录；核心 JSON 处理抽成 `internal` 纯函数供 JVM 单测）。`MainActivity` 负责链接识别/路由/平台名；`VideoDownloader` 负责平台请求头与下载。AcFun 只能拿到 HLS（m3u8），新增 `downloadHls` + `TsMuxer`（TS 拼接后 MediaExtractor/MediaMuxer 转 MP4），并加 `media3-exoplayer-hls` 让卡片内 ExoPlayer 能直接预览 m3u8。

**Tech Stack:** Kotlin、OkHttp 4.12、org.json、Media3 ExoPlayer（新增 hls 模块）、MediaExtractor/MediaMuxer（复用 DashMuxer 思路）、JUnit 4 JVM 单测（`junit:junit:4.13.2` 已在依赖里）。

**Spec:** 本文档 §1「需求与实测基线」（2026-12-16 由 PC 实测三个平台接口得出）。

## 全局约束（每个任务隐含包含）

- 版本号惯例：每次提交都要递增 `versionCode`/`versionName`（当前 6 / "1.3.1" → 本次 7 / "1.4.0"）。
- 三平台均为**纯 HTTP、免登录、免 Cookie**（微博 fid 链接例外：自动获取访客票据，仅内存缓存 1 小时）。
- 不改动现有 5 个平台（X / 抖音 / B站 / 小红书 / Pinterest）的既有行为；`VideoVariant` 只能加带默认值的字段。
- 单测是纯 JSON 函数测试（不触网）；端到端用真机验证。
- 构建命令（Git Bash，项目根目录 `D:\XVideoDownloader`）：
  ```bash
  export JAVA_HOME="/c/Program Files/Eclipse Adoptium/jdk-17.0.17.10-hotspot" ANDROID_HOME=/d/android-sdk GRADLE_USER_HOME=/d/gradle-home
  /d/gradle/gradle-8.9/bin/gradle.bat --no-daemon :app:testDebugUnitTest :app:assembleDebug
  ```
- 真机（小米13，用户已开 Clash Meta 时也能访问国内站）：
  - 安装（同签名覆盖安装，数据保留）：`adb -s 10.0.0.121:41621 install -r app/build/outputs/apk/debug/app-debug.apk`
  - 触发解析（**同一链接文本不会重复触发**，换链接或点卡片「重试」）：`adb -s 10.0.0.121:41621 shell "am start -a android.intent.action.SEND -t text/plain --es android.intent.extra.TEXT '<link>' -n com.xvideo.downloader/.MainActivity"`
  - 截图：`adb -s 10.0.0.121:41621 exec-out screencap -p > /tmp/s.png`（用 Read 看图）；UI 找按钮：`uiautomator dump /sdcard/ui.xml` + `exec-out cat`。
- 手机息屏（Dozing）时 DNS 会失败；测试前确认 `dumpsys power | grep mWakefulness` 为 `Awake`，否则请用户解锁。
- 不改 `README.md`、不提交 `docs/` 以外的杂项（`.qoder-credits/` 不入库）。

---

## 1. 需求与实测基线（2026-12-16 PC 实测）

### 1.1 快手（免登录，纯 HTTP）

- **链接形态**（`extractKuaishouId` 都要能取到 id）：
  - `https://v.kuaishou.com/<code>` 短链 → GET/HEAD 302 → `Location: https://c.kuaishou.com/fw/photo/<photoId>?cc=...&shareToken=...`
  - `https://www.kuaishou.com/short-video/<photoId>`（<photoId> 可直接拼 `/fw/photo/<id>` 解析，实测通过）
  - `https://www.kuaishou.com/f/<code>` 分享码 → 302 → `/short-video/<photoId>`
  - `https://v.m.chenzhongtech.com/fw/photo/<photoId>`、`https://c.kuaishou.com/fw/photo/<photoId>`、`https://m.gifshow.com/fw/photo/<photoId>`
  - query 里的 `photoId=<id>`
- **请求**：`GET https://v.m.chenzhongtech.com/fw/photo/<photoId>`
  - **UA 必须安卓 Chrome Mobile**（实测 `Mozilla/5.0 (Linux; Android 12; Pixel 5) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36` 返回带数据的 64KB 页面；iPhone UA 返回 `window.INIT_STATE = {}` 空数据）
  - `Referer: https://v.kuaishou.com/`（实测带不带都行，带上）
- **页面数据**：HTML 内 `window.INIT_STATE = { ... }`（JSON，括号配平提取）。
  - 外层 key 做了字符混淆（如 `tusjoh...`），**但 value 里的 `photo` 对象 key 是明文** → 遍历 `init.keys()`，取第一个 `init.optJSONObject(k)?.optJSONObject("photo") != null` 的 photo。
- **photo 字段**（实测样本 `short-video/3xi3ri8nkj32njk`，photoId 5194620910750811989）：
  - `photoId`、`caption`（标题/文案）、`userName`（作者，注意去掉 `\u3164` 占位符）、`userId`、`duration`（毫秒，如 14600）、`timestamp`（毫秒）
  - `mainMvUrls: [{url}]` → 无水印 mp4 主链（多 CDN 冗余）
  - `manifest.adaptationSet[].representation[]` → 多清晰度 mp4：`{url, backupUrl[], qualityType("720p"), width, height, fileSize}`
  - `coverUrls: [{url}]` → 封面；`headUrl` 头像
  - 图集：`ext_params.atlas: {cdnList:[{cdn}], list:[路由字符串]}` → 图片直链 = `https://<cdn>/<route>`（YunX 实现，**尚未实测，E2E 时验证**）
- **下载**：CDN（kwaicdn/kwimgs）不校验 Referer（Range 206 实测）。走现有 DownloadManager 路径即可。`platformHeaders("快手")` 带移动 UA + Referer。

### 1.2 微博（免登录，纯 HTTP）

- **链接形态**（`extractWeiboId`）：
  - `https://m.weibo.cn/status/<mid>`、`https://m.weibo.cn/detail/<mid>`、`https://m.weibo.cn/2/detail/<mid>`（取末段）
  - `https://weibo.com/<uid>/<bid>`（bid 为 base62，`statuses/show?id=` 直接接受，实测 200 ok:1）
  - `https://video.weibo.com/show?fid=1034:<hex|数字>`、`https://weibo.com/tv/show/<fid>`（**fid**，走 component 通道）
  - `https://t.cn/<code>`（短链：**GET** 才给 302，HEAD 不跳）
- **主请求**：`GET https://m.weibo.cn/statuses/show?id=<mid|bid>`
  - headers：`User-Agent`（桌面 Chrome：`Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36`）、`Referer: https://m.weibo.cn/`、`X-Requested-With: XMLHttpRequest`
  - **不要带 Cookie**（带访客 SUB cookie 会返回精简版，page_info 丢失）
  - 返回 `{"ok":1,"data":{...}}`；`ok:0` 时读 `errno`/`msg`：`20101` 或含「不存在/已删除」→ 不存在；含「可见/权限/频繁/稍后」等 → 对应提示。
- **字段**（实测 mid 5339931342014513，ok:1）：
  - `data.page_info.type == "video"`；`page_info.media_info.{stream_url_hd, stream_url, duration(秒 float, 如 11.215)}`
  - `page_info.urls`：`{"mp4_720p_mp4": "...", "mp4_hd_mp4": "...", "mp4_ld_mp4": "..."}`（实测 keys 存在）
  - `page_info.page_pic.url` 封面、`page_info.page_title`
  - 图集/图片：`data.pics[]`（`large.url` + `large.geo.{width,height}`）与 `data.pic_infos{}`（同上结构）两处都读、按 url 去重
  - `data.user.screen_name` 作者；`data.text`（含 HTML，需清标签 `<br>`→换行 + 去实体）
  - 视频 URL 常带 `?template=720x1280...` 可取宽高（可选）。
- **fid 链接通道**（`video.weibo.com/show?fid=...`）：
  1. 访客票据：`POST https://passport.weibo.com/visitor/genvisitor2`，body `cb=gen_callback&fp={"os":"1","browser":"Chrome131,0,0,0","fonts":"undefined","screenInfo":"1920*1080*24","plugins":""}`（x-www-form-urlencoded）→ 取 JSONP 花括号内容里 `data.tid`
  2. `GET https://passport.weibo.com/visitor/visitor?a=incarnate&t=<tid>&w=2&c=095&gc=&cb=cross_domain&from=weibo&_rand=<rand>`，headers 带 `Referer: https://passport.weibo.com/visitor/visitor` → 从 `Set-Cookie` 取 `SUB`、`SUBP`
  3. `POST https://weibo.com/tv/api/component?page=<urlencoded /tv/show/<fid>>`，body `data={"Component_Play_Playinfo":{"oid":"<fid>"}}`（x-www-form-urlencoded），headers 带 `Referer: https://video.weibo.com/show?fid=<fid>`、`Cookie: SUB=..; SUBP=..` → `data.Component_Play_Playinfo.{mid, urls{ "高清 1080P": url, "高清 720P": ..., "标清 480P": ... }, duration_time(秒), cover_image}`；302 → 清票据重取重试一次
  4. 再用 `mid` 调 `statuses/show` 拿元数据
  - 访客票据内存缓存 1 小时（`guestCookie` + 时间戳）
- **下载**：微博 CDN 不校验 Referer（allparse 实测 206）。`platformHeaders("微博")` 带 UA + `Referer: https://weibo.com/`。走 DownloadManager 路径。

### 1.3 AcFun（免登录，纯 HTTP，**只有 HLS**）

- **链接形态**（`extractAcfunId`）：
  - `https://www.acfun.cn/v/ac<id>`（如 ac47125398）
  - `https://m.acfun.cn/v/?ac=<id>`（302 到 www）
  - 允许尾部 `_<p>` 分P 后缀（只取当前/第一 P）
- **请求**：`GET https://www.acfun.cn/v/ac<id>`
  - headers：桌面 Chrome UA（`Mozilla/5.0 (Windows NT 10.0; Win64; x64) ... Chrome/131.0.0.0 Safari/537.36`）+ `Referer: https://www.acfun.cn/`（实测 200，39KB HTML）
- **页面数据**：`window.pageInfo = window.videoInfo = { ... }`（JSON；从 `window.videoInfo` 后第一个 `=` 再找 `{` 做括号配平）
- **字段**（实测 ac47125398）：
  - `title`、`description`、`coverUrl`、`dougaId`、`createTimeMillis`、`durationMillis`（如 82014）
  - `user.name` 作者（如「小师妹下山咯」）、`user.id`
  - `currentVideoInfo.ksPlayJson`：**JSON 字符串**（个别版本是对象）→ 再解析 → `adaptationSet[0].representation[]`，每项 `{qualityLabel("2160P"/"1080P60"/"1080P"/"720P60"/"720P"/"540P"/"360P"), qualityType, width, height, frameRate, url(.m3u8), backupUrl[], maxBitrate, avgBitrate, codecs}`
  - `videoList[]` 是分P 列表（不展开，只用 `currentVideoInfo` 当前 P）
- **播放地址是 HLS m3u8**（TS 分片，`#EXT-X-VERSION:3`、`#EXTINF:5.0`、`.ts?pkey=...`，分片 URL 在 playlist 里是绝对地址；通用处理时相对地址也要相对 playlist URL 解析）。
  - 需要 `VideoVariant.isHls = true`
  - 预览：加依赖 `androidx.media3:media3-exoplayer-hls:1.4.1`，`ExoPlayer.Builder(context).build()` 的 DefaultMediaSourceFactory 会自动识别 HLS
  - 下载：新增 `downloadHls`（OkHttp 拉 m3u8 → 顺序下全部分片拼接成 .ts → `TsMuxer.remux` 转 MP4 → MediaStore 入库）；进度挂 `dashJobs` 合成 id（复用现有合成 id 机制）

---

## 2. 文件结构

**新建**

| 文件 | 职责 |
|---|---|
| `app/src/main/java/com/xvideo/downloader/parser/KuaishouParser.kt` | 快手解析（链接识别/ID 提取/短链 302/INIT_STATE 抠 photo/媒体映射） |
| `app/src/main/java/com/xvideo/downloader/parser/WeiboParser.kt` | 微博解析（ID 提取/t.cn 展开/statuses-show/fid 访客票据+component/媒体映射） |
| `app/src/main/java/com/xvideo/downloader/parser/AcFunParser.kt` | AcFun 解析（ID 提取/页面 videoInfo/ksPlayJson → HLS variants） |
| `app/src/main/java/com/xvideo/downloader/download/TsMuxer.kt` | MPEG-TS → MP4 无损转封装（MediaExtractor+MediaMuxer，跨轨拷贝） |
| `app/src/test/java/com/xvideo/downloader/parser/KuaishouParserTest.kt` | 快手纯 JSON 单测 |
| `app/src/test/java/com/xvideo/downloader/parser/WeiboParserTest.kt` | 微博纯 JSON 单测 |
| `app/src/test/java/com/xvideo/downloader/parser/AcFunParserTest.kt` | AcFun 纯 JSON 单测 |

**修改**

| 文件 | 改动 |
|---|---|
| `app/src/main/java/com/xvideo/downloader/parser/TweetParser.kt` | `VideoVariant` 末尾加 `val isHls: Boolean = false` |
| `app/src/main/java/com/xvideo/downloader/MainActivity.kt` | `parseOne` 加 3 个路由分支；`isSupportedLink` 加域；`extractUrls` 加 `BARE_KS_REGEX`；`platformOf`/`fallbackMediaId` 加 3 平台 |
| `app/src/main/java/com/xvideo/downloader/download/VideoDownloader.kt` | `platformHeaders` 加 3 平台；`platformOf(url)` 加 3 平台 CDN 域名；`downloadIds` 加 `isHls` 分支 + `downloadHls`；`contributeToGallery` 已支持图片（无需再改） |
| `app/build.gradle.kts` | 加 `implementation("androidx.media3:media3-exoplayer-hls:1.4.1")`；版本升 `versionCode = 7` / `versionName = "1.4.0"` |

---

## 3. 任务拆解（TDD，逐步提交）

### Task 1: 公共基础 — `VideoVariant.isHls` + HLS 预览依赖

**Files:**
- Modify: `app/src/main/java/com/xvideo/downloader/parser/TweetParser.kt:17-23`
- Modify: `app/build.gradle.kts`（dependencies 末尾 + versionCode/versionName）

**Interfaces:**
- Produces: `VideoVariant(..., val isHls: Boolean = false)`（后续 AcFun/下载任务用）
- Produces: classpath 上 `media3-exoplayer-hls:1.4.1`（ExoPlayer 自动支持 m3u8）

- [ ] **Step 1: 改 `VideoVariant`**

```kotlin
data class VideoVariant(
    val quality: String,   // 显示用，如 "720p"
    val bitrate: Int,      // 排序用
    val url: String,       // mp4 直链；DASH 时为纯视频流地址
    val group: Int = 0,    // 所属视频序号（图集多视频时 0,1,2...；单视频恒为 0）
    val audioUrl: String? = null, // DASH 音频流地址；非空表示需要 ffmpeg 合成后再入库
    val isHls: Boolean = false,   // HLS(m3u8) 地址：预览走 ExoPlayer HLS，下载走 downloadHls
)
```

- [ ] **Step 2: 改 `app/build.gradle.kts`**

```kotlin
// 播放
implementation("androidx.media3:media3-exoplayer:1.4.1")
implementation("androidx.media3:media3-exoplayer-hls:1.4.1")   // 新增：AcFun m3u8 预览
implementation("androidx.media3:media3-ui:1.4.1")
```
```kotlin
versionCode = 7
versionName = "1.4.0"
```

- [ ] **Step 3: 跑现有单测确认没回归**

```bash
export JAVA_HOME="/c/Program Files/Eclipse Adoptium/jdk-17.0.17.10-hotspot" ANDROID_HOME=/d/android-sdk GRADLE_USER_HOME=/d/gradle-home
/d/gradle/gradle-8.9/bin/gradle.bat --no-daemon :app:testDebugUnitTest
```
Expected: BUILD SUCCESSFUL，`PinterestMediaTest` 7 用例 pass。

- [ ] **Step 4: Commit**

```bash
git add app/src/main/java/com/xvideo/downloader/parser/TweetParser.kt app/build.gradle.kts
git commit -m "基础：VideoVariant加isHls标记+引入media3-exoplayer-hls(AcFun m3u8预览)；v1.4.0起步"
```

---

### Task 2: 快手解析器 `KuaishouParser.kt`

**Files:**
- Create: `app/src/main/java/com/xvideo/downloader/parser/KuaishouParser.kt`
- Test: `app/src/test/java/com/xvideo/downloader/parser/KuaishouParserTest.kt`

**Interfaces:**
- Produces: `object KuaishouParser`
  - `fun isKuaishouLink(url: String): Boolean`
  - `fun extractKuaishouId(text: String): String?`
  - `suspend fun parse(context: Context, link: String): ParseResult`
  - `internal fun extractPhoto(html: String): JSONObject?`（纯函数：抠 INIT_STATE 里的 photo）
  - `internal data class KsMedia(photos: List<PhotoItem>, variants: List<VideoVariant>, covers: List<String>, durationMs: Long)`
  - `internal fun extractMedia(photo: JSONObject): KsMedia`（纯函数）
- Consumes: `ParseResult/VideoVariant/PhotoItem/ParseException`（TweetParser.kt）

- [ ] **Step 1: 先写失败测试 `KuaishouParserTest.kt`**

```kotlin
package com.xvideo.downloader.parser

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class KuaishouParserTest {

    private fun photoJson(extra: String = ""): JSONObject = JSONObject(
        """
        {
          "photoId": "5194620910750811989",
          "caption": "今日 #立冬 微寒",
          "userName": "央视频\u3164",
          "duration": 14600,
          "timestamp": 1793980826273,
          "mainMvUrls": [{"url": "https://v23-3.kwaicdn.com/main_720p.mp4"}],
          "manifest": {"adaptationSet": [{"representation": [
            {"url": "https://v23-3.kwaicdn.com/a_720p.mp4", "qualityType": "720p", "width": 720, "height": 1280, "fileSize": 3403227},
            {"url": "https://v23-3.kwaicdn.com/b_720p.mp4", "qualityType": "720p", "width": 720, "height": 1280, "fileSize": 1811820}
          ]}]},
          "coverUrls": [{"url": "https://p2.a.yximgs.com/cover.jpg"}]
          $extra
        }
        """.trimIndent()
    )

    @Test fun linkMatch() {
        assertTrue(KuaishouParser.isKuaishouLink("https://v.kuaishou.com/5hFdnB"))
        assertTrue(KuaishouParser.isKuaishouLink("https://www.kuaishou.com/short-video/3xi3ri8nkj32njk"))
        assertTrue(KuaishouParser.isKuaishouLink("https://v.m.chenzhongtech.com/fw/photo/3xi3ri8nkj32njk"))
        assertTrue(!KuaishouParser.isKuaishouLink("https://example.com/fw/photo/x"))
    }

    @Test fun extractIdForms() {
        assertEquals("3xi3ri8nkj32njk", KuaishouParser.extractKuaishouId("https://www.kuaishou.com/short-video/3xi3ri8nkj32njk?authorId=x"))
        assertEquals("3x3nx2kzg3ve9ie", KuaishouParser.extractKuaishouId("https://v.m.chenzhongtech.com/fw/photo/3x3nx2kzg3ve9ie?cc=share_copylink"))
        assertEquals("3xzjbmsi3btw33k", KuaishouParser.extractKuaishouId("https://www.kuaishou.com/f/?photoId=3xzjbmsi3btw33k"))
        assertEquals("5hFdnB", KuaishouParser.extractKuaishouId("https://v.kuaishou.com/5hFdnB"))
    }

    @Test fun extractPhotoFromInitStateHtml() {
        val html = "<html><script>window.INIT_STATE = {\"tusjoh.0t\": {\"photo\": {\"photoId\": \"1\", \"caption\": \"c\"}}}</script></html>"
        val photo = KuaishouParser.extractPhoto(html)
        assertEquals("1", photo?.optString("photoId"))
        assertEquals(null, KuaishouParser.extractPhoto("<html>no data</html>"))
    }

    @Test fun videoMedia_picksBestRepresentationPerQuality() {
        val m = KuaishouParser.extractMedia(photoJson())
        assertEquals(1, m.variants.size)
        assertEquals("https://v23-3.kwaicdn.com/a_720p.mp4", m.variants[0].url) // 同 720p 取 fileSize 大的
        assertEquals("720P", m.variants[0].quality)
        assertEquals(14600L, m.durationMs)
        assertEquals(listOf("https://p2.a.yximgs.com/cover.jpg"), m.covers)
        assertTrue(m.photos.isEmpty())
    }

    @Test fun atlasMedia_buildsPhotoUrls() {
        val p = JSONObject("""{"photoId":"1","ext_params":{"atlas":{"cdnList":[{"cdn":"p2.a.yximgs.com"}],"list":["a.jpg","b.jpg"]}}}""")
        val m = KuaishouParser.extractMedia(p)
        assertEquals(listOf("https://p2.a.yximgs.com/a.jpg", "https://p2.a.yximgs.com/b.jpg"), m.photos.map { it.url })
    }
}
```

- [ ] **Step 2: 跑测试确认失败（没有 KuaishouParser）**

```bash
/d/gradle/gradle-8.9/bin/gradle.bat --no-daemon :app:testDebugUnitTest --tests "com.xvideo.downloader.parser.KuaishouParserTest"
```
Expected: 编译失败（Unresolved reference: KuaishouParser）。

- [ ] **Step 3: 实现 `KuaishouParser.kt`**

```kotlin
package com.xvideo.downloader.parser

import android.content.Context
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.net.URI
import java.util.concurrent.TimeUnit

/**
 * 快手解析器（纯 OkHttp，免登录免 Cookie）。
 * 链路：短链 302 取 photoId → 移动分享页（必须安卓 Chrome Mobile UA，
 * iPhone UA 实测返回空 INIT_STATE）→ HTML 内 window.INIT_STATE →
 * 遍历 value 找含 photo 的对象（外层 key 有字符混淆，photo 内部 key 明文）。
 */
object KuaishouParser {

    private const val TAG = "KuaishouParser"
    private const val UA =
        "Mozilla/5.0 (Linux; Android 12; Pixel 5) AppleWebKit/537.36 " +
            "(KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36"
    private const val REFERER = "https://v.kuaishou.com/"

    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .build()
    private val noRedirectClient = client.newBuilder().followRedirects(false).build()

    private val FwPhotoRegex = Regex("/fw/photo/([A-Za-z0-9_-]+)")
    private val ShortVideoRegex = Regex("/short-video/([A-Za-z0-9_-]+)")
    private val PhotoIdQsRegex = Regex("[?&]photoId=([A-Za-z0-9_-]+)")
    private val ShortHostRegex = Regex("https?://v\\.kuaishou\\.com/([A-Za-z0-9_-]+)")
    private val NeedsResolveRegex = Regex("https?://v\\.kuaishou\\.com/|kuaishou\\.com/f/")

    fun isKuaishouLink(url: String): Boolean =
        url.contains("kuaishou.com") || url.contains("chenzhongtech.com") || url.contains("gifshow.com")

    /** 从链接/分享文本取作品 id；v.kuaishou.com/<code> 与 /f/<code> 返回分享码（需 302 解析） */
    fun extractKuaishouId(text: String): String? {
        FwPhotoRegex.find(text)?.let { return it.groupValues[1] }
        ShortVideoRegex.find(text)?.let { return it.groupValues[1] }
        PhotoIdQsRegex.find(text)?.let { return it.groupValues[1] }
        ShortHostRegex.find(text)?.let { return it.groupValues[1] }
        return null
    }

    suspend fun parse(context: Context, link: String): ParseResult = withContext(Dispatchers.IO) {
        val url = cleanUrl(link.trim())
        val id = extractKuaishouId(url) ?: throw ParseException("未能从链接中提取快手作品 ID")
        val photoId = if (NeedsResolveRegex.containsMatchIn(url)) (resolveShortLink(url) ?: id) else id
        val html = fetchPage("https://v.m.chenzhongtech.com/fw/photo/$photoId")
        val photo = extractPhoto(html) ?: throw ParseException("快手页面未返回作品数据（可能已删除或改版）")
        val media = extractMedia(photo)
        if (media.variants.isEmpty() && media.photos.isEmpty()) throw ParseException("该快手作品未包含可下载的媒体")

        val title = photo.optString("caption").ifBlank { "快手作品" }.take(60)
        val author = photo.optString("userName").replace("\u3164", "").trim()
        val cover = media.covers.firstOrNull()
        ParseResult(
            tweetUrl = link,
            title = title,
            author = author,
            thumbnailUrl = cover,
            posterUrl = cover,
            durationMs = media.durationMs,
            variants = media.variants,
            photos = media.photos,
            mediaId = "ks" + photo.optString("photoId").ifBlank { photoId },
            videoCovers = media.covers,
        )
    }

    internal data class KsMedia(
        val photos: List<PhotoItem>,
        val variants: List<VideoVariant>,
        val covers: List<String>,
        val durationMs: Long,
    )

    /** 从页面 HTML 抠出 window.INIT_STATE 里的 photo 对象（纯 JSON 处理，单测覆盖） */
    internal fun extractPhoto(html: String): JSONObject? {
        val marker = "window.INIT_STATE"
        val mi = html.indexOf(marker)
        if (mi < 0) return null
        val eq = html.indexOf('=', mi)
        val start = html.indexOf('{', eq)
        if (start < 0) return null
        val end = balancedEnd(html, start) ?: return null
        val init = runCatching { JSONObject(html.substring(start, end)) }.getOrNull() ?: return null
        val keys = init.keys()
        while (keys.hasNext()) {
            val v = init.optJSONObject(keys.next()) ?: continue
            v.optJSONObject("photo")?.let { return it }
        }
        return null
    }

    /** 括号配平（跳过字符串内的括号与转义） */
    internal fun balancedEnd(s: String, start: Int): Int? {
        var depth = 0; var inStr = false; var esc = false
        for (i in start until s.length) {
            val c = s[i]
            if (esc) { esc = false; continue }
            if (c == '\\') { esc = true; continue }
            if (c == '"') { inStr = !inStr; continue }
            if (inStr) continue
            if (c == '{') depth++
            else if (c == '}') { depth--; if (depth == 0) return i + 1 }
        }
        return null
    }

    internal fun extractMedia(photo: JSONObject): KsMedia {
        val variants = mutableListOf<VideoVariant>()
        // manifest 多清晰度（adaptationSet[].representation[]）：同 quality 取 fileSize 最大的一条
        val reps = mutableListOf<JSONObject>()
        photo.optJSONObject("manifest")?.optJSONArray("adaptationSet")?.let { sets ->
            for (i in 0 until sets.length()) {
                val arr = sets.optJSONObject(i)?.optJSONArray("representation") ?: continue
                for (j in 0 until arr.length()) arr.optJSONObject(j)?.let { reps.add(it) }
            }
        }
        val bestByQuality = LinkedHashMap<String, JSONObject>()
        reps.filter { it.optString("url").isNotBlank() }
            .sortedWith(compareByDescending<JSONObject> { it.optInt("height", 0) }.thenByDescending { it.optLong("fileSize", 0L) })
            .forEach { r ->
                val q = qualityLabel(r)
                if (!bestByQuality.containsKey(q)) bestByQuality[q] = r
            }
        bestByQuality.forEach { (q, r) ->
            variants.add(VideoVariant(quality = q, bitrate = r.optInt("height", 0) * 10_000, url = r.optString("url")))
        }
        // 无 manifest 时退回 mainMvUrls（无水印主链）
        if (variants.isEmpty()) {
            photo.optJSONArray("mainMvUrls")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val u = arr.optJSONObject(i)?.optString("url").orEmpty()
                    if (u.isNotBlank()) {
                        variants.add(VideoVariant(quality = "原画", bitrate = 10_000_000, url = u))
                        break
                    }
                }
            }
        }
        val covers = mutableListOf<String>()
        photo.optJSONArray("coverUrls")?.let { arr ->
            for (i in 0 until arr.length()) {
                val u = arr.optJSONObject(i)?.optString("url").orEmpty()
                if (u.isNotBlank()) { covers.add(u); break }
            }
        }
        val photos = mutableListOf<PhotoItem>()
        photo.optJSONObject("ext_params")?.optJSONObject("atlas")?.let { atlas ->
            val cdn = atlas.optJSONArray("cdnList")?.optJSONObject(0)?.optString("cdn").orEmpty()
            val list = atlas.optJSONArray("list")
            if (cdn.isNotBlank() && list != null) {
                for (i in 0 until list.length()) {
                    val route = list.optString(i)
                    if (route.isNotBlank()) photos.add(PhotoItem("https://$cdn/$route"))
                }
            }
        }
        return KsMedia(photos, variants, covers, photo.optLong("duration", 0L))
    }

    private fun qualityLabel(r: JSONObject): String {
        val qt = r.optString("qualityType")
        if (qt.isNotBlank()) return qt.uppercase()
        val w = r.optInt("width", 0); val h = r.optInt("height", 0)
        return if (w > 0 && h > 0) "${w}×${h}" else "原画"
    }

    /** 短链 302 解析：GET 不跟随，取 Location 里的 /fw/photo/<id> 或 /short-video/<id> */
    private fun resolveShortLink(url: String): String? = try {
        val req = Request.Builder().url(url).header("User-Agent", UA).header("Referer", REFERER).build()
        noRedirectClient.newCall(req).execute().use { resp ->
            val loc = resp.header("Location") ?: return null
            val abs = if (loc.startsWith("http")) loc else java.net.URI(url).resolve(loc).toString()
            val m = FwPhotoRegex.find(abs) ?: ShortVideoRegex.find(abs) ?: PhotoIdQsRegex.find(abs)
            m?.groupValues?.get(1)
        }
    } catch (e: Exception) {
        Log.w(TAG, "短链解析失败：${e.message}")
        null
    }

    private fun fetchPage(url: String): String {
        val req = Request.Builder().url(url)
            .header("User-Agent", UA)
            .header("Referer", REFERER)
            .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
            .header("Accept-Language", "zh-CN,zh;q=0.9")
            .build()
        return client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) throw ParseException("快手页面 HTTP ${resp.code}")
            resp.body?.string() ?: throw ParseException("快手页面返回空内容")
        }
    }

    private fun cleanUrl(link: String): String {
        val m = Regex("https?://[^\\s\\u4e00-\\u9fff]+").find(link)
        return m?.value ?: link
    }
}
```
- [ ] **Step 4: 跑测试确认通过**

```bash
/d/gradle/gradle-8.9/bin/gradle.bat --no-daemon :app:testDebugUnitTest --tests "com.xvideo.downloader.parser.KuaishouParserTest"
```
Expected: 5 用例 PASS。

- [ ] **Step 5: Commit**

```bash
git add app/src/main/java/com/xvideo/downloader/parser/KuaishouParser.kt app/src/test/java/com/xvideo/downloader/parser/KuaishouParserTest.kt
git commit -m "新增快手解析器：短链302取photoId+安卓UA分享页INIT_STATE→photo(免登录)；manifest多清晰度+mainMvUrls+图集atlas；单测覆盖"
```

---

### Task 3: 微博解析器 `WeiboParser.kt`

**Files:**
- Create: `app/src/main/java/com/xvideo/downloader/parser/WeiboParser.kt`
- Test: `app/src/test/java/com/xvideo/downloader/parser/WeiboParserTest.kt`

**Interfaces:**
- Produces: `object WeiboParser`
  - `fun isWeiboLink(url: String): Boolean`
  - `fun extractWeiboId(text: String): String?`
  - `suspend fun parse(context: Context, link: String): ParseResult`
  - `internal data class WbMedia(photos: List<PhotoItem>, variants: List<VideoVariant>, covers: List<String>, durationMs: Long)`
  - `internal fun extractMedia(data: JSONObject, playinfo: JSONObject? = null): WbMedia`（纯函数；`data` = statuses/show 的 `data`；`playinfo` = component 的 `Component_Play_Playinfo`）
  - `internal fun cleanText(html: String): String`
- Consumes: `ParseResult/VideoVariant/PhotoItem/ParseException`

- [ ] **Step 1: 写失败测试 `WeiboParserTest.kt`**

```kotlin
package com.xvideo.downloader.parser

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WeiboParserTest {

    private val ua = "https://m.weibo.cn/status/5339931342014513"

    @Test fun linkAndIdForms() {
        assertTrue(WeiboParser.isWeiboLink(u))
        assertEquals("5339931342014513", WeiboParser.extractWeiboId(u))
        assertEquals("5357208410000267", WeiboParser.extractWeiboId("https://m.weibo.cn/detail/5357208410000267"))
        assertEquals("5356869863344787", WeiboParser.extractWeiboId("https://m.weibo.cn/2/detail/5356869863344787"))
        assertEquals("RgKNo8s49", WeiboParser.extractWeiboId("https://weibo.com/3161347567/RgKNo8s49"))
        assertEquals("1034:633c288cc043d0ca7808030f1157da64", WeiboParser.extractWeiboId("https://video.weibo.com/show?fid=1034:633c288cc043d0ca7808030f1157da64"))
        assertEquals("1034:5339930738753551", WeiboParser.extractWeiboId("https://weibo.com/tv/show/1034:5339930738753551"))
        assertEquals("AX0CCdCG", WeiboParser.extractWeiboId("https://t.cn/AX0CCdCG"))
    }

    @Test fun videoShow_picksStreamsSorted() {
        val data = JSONObject(
            """
            {
              "text": "【视频】<a href=\"x\">标题</a><br/>第二行",
              "user": {"screen_name": "AKB48通讯社"},
              "page_info": {
                "type": "video",
                "page_title": "标题",
                "page_pic": {"url": "//i0.sinaimg.cn/cover.jpg"},
                "media_info": {"duration": 11.215, "stream_url_hd": "https://f.video.weibocdn.com/hd.mp4?x=1", "stream_url": "https://f.video.weibocdn.com/sd.mp4?x=1"},
                "urls": {"mp4_720p_mp4": "https://f.video.weibocdn.com/720.mp4?x=1", "mp4_hd_mp4": "https://f.video.weibocdn.com/hd2.mp4?x=1", "mp4_ld_mp4": "https://f.video.weibocdn.com/ld.mp4?x=1"}
              }
            }
            """.trimIndent()
        )
        val m = WeiboParser.extractMedia(data)
        assertEquals(4, m.variants.size)
        assertEquals("720P", m.variants[0].quality)
        assertEquals("https://f.video.weibocdn.com/720.mp4?x=1", m.variants[0].url)
        assertEquals(11215L, m.durationMs)
        assertEquals(listOf("https://i0.sinaimg.cn/cover.jpg"), m.covers)
        assertTrue(m.photos.isEmpty())
        assertEquals("【视频】标题\n第二行", WeiboParser.cleanText(data.optString("text")))
    }

    @Test fun componentUrls_addHigherVariants() {
        val data = JSONObject("""{"page_info":{"type":"video","urls":{"mp4_720p_mp4":"https://cdn/720.mp4"}}}""")
        val playinfo = JSONObject("""{"urls":{"高清 1080P":"https://cdn/1080.mp4","高清 720P":"https://cdn/720b.mp4","标清 480P":"https://cdn/480.mp4"},"duration_time":62.9,"cover_image":"http://i0/cover.jpg"}""")
        val m = WeiboParser.extractMedia(data, playinfo)
        assertEquals("1080P", m.variants[0].quality)
        assertEquals("https://cdn/1080.mp4", m.variants[0].url)
        assertTrue(m.variants.any { it.quality == "480P" })
        assertEquals(62900L, m.durationMs)
    }

    @Test fun album_picsAndPicInfosDedup() {
        val data = JSONObject(
            """
            {
              "pics": [{"large": {"url": "https://wx1.sinaimg.cn/large/a.jpg", "geo": {"width": 1080, "height": 1440}}}],
              "pic_infos": {
                "p1": {"large": {"url": "https://wx1.sinaimg.cn/large/a.jpg", "geo": {"width": 1080, "height": 1440}}},
                "p2": {"large": {"url": "https://wx2.sinaimg.cn/large/b.jpg"}}
              }
            }
            """.trimIndent()
        )
        val m = WeiboParser.extractMedia(data)
        assertEquals(listOf("https://wx1.sinaimg.cn/large/a.jpg", "https://wx2.sinaimg.cn/large/b.jpg"), m.photos.map { it.url })
        assertEquals(1080, m.photos[0].width)
        assertTrue(m.variants.isEmpty())
    }
}
```

- [ ] **Step 2: 跑测试确认失败**（Unresolved reference: WeiboParser）

- [ ] **Step 3: 实现 `WeiboParser.kt`**

```kotlin
package com.xvideo.downloader.parser

import android.content.Context
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.net.URI
import java.net.URLEncoder
import java.util.concurrent.TimeUnit
import kotlin.math.roundToLong

/**
 * 微博解析器（纯 OkHttp；statuses/show 匿名可取，不带 Cookie）。
 * - 普通博文/视频：GET m.weibo.cn/statuses/show?id=<mid|bid>
 * - fid 视频页（video.weibo.com/show?fid=1034:xxx）：访客票据(SUB/SUBP) + weibo.com/tv/api/component 换 mid + 多档直链
 * - t.cn 短链：GET 不跟随取 Location
 */
object WeiboParser {

    private const val TAG = "WeiboParser"
    private const val UA =
        "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/537.36 " +
            "(KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"

    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .build()
    private val noRedirectClient = client.newBuilder().followRedirects(false).build()

    private val FID_RE = Regex("^\\d+:(?:[\\da-f]{32}|\\d{16,})$")
    private val FID_QS_RE = Regex("[?&]fid=([^&]+)")
    private val TV_SHOW_RE = Regex("/tv/show/([^/?#]+)")
    private val STATUS_RE = Regex("/(?:status|detail)/([A-Za-z0-9]{8,20})")
    private val UID_BID_RE = Regex("weibo\\.com/(\\d+)/([A-Za-z0-9]{8,20})")
    private val TCN_RE = Regex("https?://t\\.cn/([A-Za-z0-9]+)")

    fun isWeiboLink(url: String): Boolean =
        url.contains("weibo.com") || url.contains("weibo.cn") || url.contains("://t.cn/")

    /** fid（1034:xxx 含冒号）/ mid（数字）/ bid（base62）/ t.cn code */
    fun extractWeiboId(text: String): String? {
        FID_QS_RE.find(text)?.let { return it.groupValues[1] }
        TV_SHOW_RE.find(text)?.let { return it.groupValues[1] }
        STATUS_RE.find(text)?.let { return it.groupValues[1] }
        UID_BID_RE.find(text)?.let { return it.groupValues[2] }
        TCN_RE.find(text)?.let { return it.groupValues[1] }
        return null
    }

    suspend fun parse(context: Context, link: String): ParseResult = withContext(Dispatchers.IO) {
        var url = cleanUrl(link.trim())
        if (url.contains("://t.cn/")) url = expandShortLink(url) ?: throw ParseException("t.cn 短链解析失败")
        var id = extractWeiboId(url) ?: throw ParseException("未能从链接中提取微博内容 ID")

        var playinfo: JSONObject? = null
        if (FID_RE.matches(id)) {
            playinfo = fetchComponentByFid(id)
            id = playinfo?.optString("mid").orEmpty()
            if (id.isBlank()) throw ParseException("微博视频页未返回视频信息")
        }
        val data = fetchShow(id)
        val media = extractMedia(data, playinfo)
        if (media.variants.isEmpty() && media.photos.isEmpty()) throw ParseException("该微博不包含可下载的视频或图片")

        val text = cleanText(data.optString("text"))
        val title = text.lineSequence().firstOrNull { it.isNotBlank() }?.take(60)
            ?: data.optJSONObject("page_info")?.optString("page_title")?.take(60)
            ?: "微博"
        val author = data.optJSONObject("user")?.optString("screen_name").orEmpty()
        val cover = media.covers.firstOrNull()
        ParseResult(
            tweetUrl = link,
            title = title,
            author = author,
            thumbnailUrl = cover,
            posterUrl = cover,
            durationMs = media.durationMs,
            variants = media.variants,
            photos = media.photos,
            mediaId = "wb$id",
            videoCovers = media.covers,
        )
    }

    internal data class WbMedia(
        val photos: List<PhotoItem>,
        val variants: List<VideoVariant>,
        val covers: List<String>,
        val durationMs: Long,
    )

    internal fun extractMedia(data: JSONObject, playinfo: JSONObject? = null): WbMedia {
        val pageInfo = data.optJSONObject("page_info")
        val mi = pageInfo?.optJSONObject("media_info")

        // 收集全部候选视频流：component(中文键) → page_info.urls(英文键) → stream_url(_hd)
        val raw = mutableListOf<Pair<String, String>>()  // label to url
        playinfo?.optJSONObject("urls")?.let { urls ->
            for (k in urls.keys()) {
                val u = urls.optString(k)
                if (u.isNotBlank()) raw.add(componentRatio(k) to absUrl(u))
            }
        }
        pageInfo?.optJSONObject("urls")?.let { urls ->
            for (k in urls.keys()) {
                val u = urls.optString(k)
                if (u.isNotBlank()) raw.add(showRatio(k) to absUrl(u))
            }
        }
        mi?.optString("stream_url_hd")?.takeIf { it.isNotBlank() }?.let { raw.add("HD" to absUrl(it)) }
        mi?.optString("stream_url")?.takeIf { it.isNotBlank() }?.let { raw.add("SD" to absUrl(it)) }

        // 按档名去重（保留先出现的 url），再按清晰度分降序
        val seenLabel = HashSet<String>()
        val scored = raw.filter { seenLabel.add(it.first) }
            .map { (label, u) -> Triple(label, u, scoreOf(label, u)) }
            .sortedByDescending { it.third }
        val variants = scored.map { (label, u, score) ->
            VideoVariant(quality = label, bitrate = score * 10_000, url = u)
        }

        val covers = mutableListOf<String>()
        pageInfo?.optJSONObject("page_pic")?.optString("url")?.takeIf { it.isNotBlank() }?.let { covers.add(absUrl(it)) }
        playinfo?.optString("cover_image")?.takeIf { it.isNotBlank() }?.let { covers.add(absUrl(it)) }

        val photos = mutableListOf<PhotoItem>()
        val seenPic = HashSet<String>()
        fun addPic(url: String?, geo: JSONObject?) {
            val u = absUrl(url.orEmpty())
            if (u.isBlank() || !seenPic.add(u)) return
            photos.add(PhotoItem(u, geo?.optString("width")?.toIntOrNull() ?: 0, geo?.optString("height")?.toIntOrNull() ?: 0))
        }
        data.optJSONArray("pics")?.let { arr ->
            for (i in 0 until arr.length()) {
                val large = arr.optJSONObject(i)?.optJSONObject("large")
                addPic(large?.optString("url"), large?.optJSONObject("geo"))
            }
        }
        data.optJSONObject("pic_infos")?.let { infos ->
            for (k in infos.keys()) {
                val large = infos.optJSONObject(k)?.optJSONObject("large")
                addPic(large?.optString("url"), large?.optJSONObject("geo"))
            }
        }

        val durationMs = ((mi?.optDouble("duration", 0.0) ?: 0.0).takeIf { it > 0.0 }
            ?: (playinfo?.optDouble("duration_time", 0.0) ?: 0.0)) .times(1000).roundToLong()
        return WbMedia(photos, variants, covers, if (durationMs > 0) durationMs else 0L)
    }
```

其余纯函数：

```kotlin
    internal fun cleanText(html: String): String =
        html.replace(Regex("<br\\s*/?>", RegexOption.IGNORE_CASE), "\n")
            .replace(Regex("<[^>]+>"), "")
            .replace("&nbsp;", " ").replace("&amp;", "&").replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"")
            .lines().map { it.trim() }.filter { it.isNotEmpty() }.joinToString("\n")

    private fun absUrl(u: String): String = if (u.startsWith("//")) "https:$u" else u

    /** component 中文键：高清 1080P → 1080P */
    private fun componentRatio(key: String): String =
        Regex("(\\d+)\\s*[Pp]").find(key)?.groupValues?.get(1)?.let { "${it}P" } ?: key.trim()

    /** show 英文键：mp4_720p_mp4 → 720P；mp4_hd_mp4 → HD；mp4_ld_mp4 → LD */
    private fun showRatio(key: String): String =
        key.removePrefix("mp4_").removeSuffix("_mp4").uppercase()

    private fun scoreOf(label: String, url: String): Int {
        Regex("(\\d{3,4})[Pp]").find(label)?.groupValues?.get(1)?.toIntOrNull()?.let { return it }
        Regex("template=(\\d+)x(\\d+)").find(url)?.let { return it.groupValues[2].toIntOrNull() ?: 0 }
        return when (label.uppercase()) {
            "HD" -> 600
            "SD" -> 300
            else -> 100
        }
    }
```

网络部分：

```kotlin
    private fun fetchShow(id: String): JSONObject {
        val req = Request.Builder()
            .url("https://m.weibo.cn/statuses/show?id=$id")
            .header("User-Agent", UA)
            .header("Referer", "https://m.weibo.cn/")
            .header("X-Requested-With", "XMLHttpRequest")
            .build()
        val body = client.newCall(req).execute().use { resp ->
            if (resp.code == 403 || resp.code == 418 || resp.code == 429) throw ParseException("微博接口风控拦截（HTTP ${resp.code}）")
            if (!resp.isSuccessful) throw ParseException("微博接口 HTTP ${resp.code}")
            resp.body?.string() ?: throw ParseException("微博接口返回空内容")
        }
        val root = runCatching { JSONObject(body) }.getOrNull()
            ?: throw ParseException("微博接口返回非 JSON（可能需要登录）")
        if (root.optInt("ok", 0) != 1) {
            val msg = root.optString("msg")
            val errno = root.optString("errno")
            throw ParseException(
                when {
                    errno == "20101" || msg.contains("不存在") || msg.contains("已删除") -> "微博内容不存在或已删除"
                    msg.contains("频繁") || msg.contains("稍后") -> "微博接口风控（$msg）"
                    else -> "微博接口错误：${msg.ifBlank { "未知" }}"
                }
            )
        }
        return root.optJSONObject("data") ?: throw ParseException("微博接口无 data")
    }

    private fun expandShortLink(url: String): String? = try {
        val req = Request.Builder().url(url).header("User-Agent", UA).build()
        noRedirectClient.newCall(req).execute().use { resp ->
            val loc = resp.header("Location") ?: return null
            if (loc.startsWith("http")) loc else URI(url).resolve(loc).toString()
        }
    } catch (e: Exception) {
        Log.w(TAG, "t.cn 展开失败：${e.message}")
        null
    }

    // ── fid 视频页：访客票据 + component ─────────────────────────────

    private var guestCookie: String? = null
    private var guestCookieAt = 0L

    private fun getGuestCookie(): String {
        val now = System.currentTimeMillis()
        guestCookie?.let { if (now - guestCookieAt < 3_600_000L) return it }
        val fp = """{"os":"1","browser":"Chrome131,0,0,0","fonts":"undefined","screenInfo":"1920*1080*24","plugins":""}"""
        val genReq = Request.Builder().url("https://passport.weibo.com/visitor/genvisitor2")
            .header("User-Agent", UA)
            .post(FormBody.Builder().add("cb", "gen_callback").add("fp", fp).build())
            .build()
        val genText = client.newCall(genReq).execute().use { it.body?.string().orEmpty() }
        val genJson = genText.substring(genText.indexOf('{'), genText.lastIndexOf('}') + 1)
        val data = runCatching { JSONObject(genJson).optJSONObject("data") }.getOrNull()
        val tid = data?.optString("tid").orEmpty()
        if (tid.isBlank()) throw ParseException("微博访客票据获取失败")

        val incUrl = "https://passport.weibo.com/visitor/visitor?a=incarnate&t=${URLEncoder.encode(tid, "UTF-8")}&w=2&c=095&gc=&cb=cross_domain&from=weibo&_rand=${Math.random()}"
        val incReq = Request.Builder().url(incUrl).header("User-Agent", UA)
            .header("Referer", "https://passport.weibo.com/visitor/visitor").build()
        var sub = data?.optString("sub").orEmpty()
        var subp = data?.optString("subp").orEmpty()
        client.newCall(incReq).execute().use { resp ->
            for (line in resp.headers("Set-Cookie")) {
                val pair = line.substringBefore(';')
                val idx = pair.indexOf('=')
                if (idx <= 0) continue
                when (pair.substring(0, idx)) {
                    "SUB" -> sub = pair.substring(idx + 1)
                    "SUBP" -> subp = pair.substring(idx + 1)
                }
            }
        }
        if (sub.isBlank() || subp.isBlank()) throw ParseException("微博访客票据获取失败")
        return "SUB=$sub; SUBP=$subp".also { guestCookie = it; guestCookieAt = now }
    }

    private fun fetchComponentByFid(fid: String): JSONObject? {
        val page = "/tv/show/$fid"
        val oidJson = """{"Component_Play_Playinfo":{"oid":"$fid"}}"""
        fun call(cookie: String) = client.newCall(
            Request.Builder()
                .url("https://weibo.com/tv/api/component?page=${URLEncoder.encode(page, "UTF-8")}")
                .header("User-Agent", UA)
                .header("Referer", "https://video.weibo.com/show?fid=$fid")
                .header("Cookie", cookie)
                .post(FormBody.Builder().add("data", oidJson).build())
                .build()
        ).execute()
        var resp = call(getGuestCookie())
        if (resp.code in 300..399) {
            resp.close()
            guestCookie = null
            resp = call(getGuestCookie())
        }
        resp.use {
            if (!it.isSuccessful) return null
            val body = it.body?.string() ?: return null
            return runCatching { JSONObject(body) }.getOrNull()
                ?.optJSONObject("data")?.optJSONObject("Component_Play_Playinfo")
        }
    }

    private fun cleanUrl(link: String): String {
        val m = Regex("https?://[^\\s\\u4e00-\\u9fff]+").find(link)
        return m?.value ?: link
    }
}
```

- [ ] **Step 4: 跑测试确认通过**

```bash
/d/gradle/gradle-8.9/bin/gradle.bat --no-daemon :app:testDebugUnitTest --tests "com.xvideo.downloader.parser.WeiboParserTest"
```
Expected: 4 用例 PASS。

- [ ] **Step 5: Commit**

```bash
git add app/src/main/java/com/xvideo/downloader/parser/WeiboParser.kt app/src/test/java/com/xvideo/downloader/parser/WeiboParserTest.kt
git commit -m "新增微博解析器：statuses/show匿名JSON(mid/bid通用,视频多档mp4+图集pics/pic_infos)+t.cn短链GET展开+fid走访客票据tV/api/component换mid与中文键档位；单测覆盖"
```

---

### Task 4: AcFun 解析器 `AcFunParser.kt`

**Files:**
- Create: `app/src/main/java/com/xvideo/downloader/parser/AcFunParser.kt`
- Test: `app/src/test/java/com/xvideo/downloader/parser/AcFunParserTest.kt`

**Interfaces:**
- Produces: `object AcFunParser`
  - `fun isAcFunLink(url: String): Boolean`
  - `fun extractAcfunId(text: String): String?`
  - `suspend fun parse(context: Context, link: String): ParseResult`
  - `internal data class AcMedia(variants: List<VideoVariant>, covers: List<String>, durationMs: Long)`
  - `internal fun extractVideoInfo(html: String): JSONObject?`（纯函数）
  - `internal fun extractMedia(info: JSONObject): AcMedia`（纯函数；`variants` 全部 `isHls = true`）
- Consumes: `ParseResult/VideoVariant/ParseException`

- [ ] **Step 1: 写失败测试 `AcFunParserTest.kt`**

```kotlin
package com.xvideo.downloader.parser

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AcFunParserTest {

    private val sampleInfo = JSONObject(
        """
        {
          "title": "听说…穿旗袍的女子都很香",
          "description": "desc",
          "coverUrl": "https://tx-free-imgs.acfun.cn/cover.jpeg",
          "dougaId": "47125398",
          "durationMillis": 82014,
          "user": {"id": "72127948", "name": "小师妹下山咯"},
          "currentVideoInfo": {
            "durationMillis": 82014,
            "ksPlayJson": "{\"adaptationSet\":[{\"representation\":[
              {\"qualityLabel\":\"1080P\",\"qualityType\":\"1080p\",\"width\":1920,\"height\":1080,\"url\":\"https://tx-safety-video.acfun.cn/1080.m3u8?pkey=1\"},
              {\"qualityLabel\":\"720P\",\"qualityType\":\"720p\",\"width\":1280,\"height\":720,\"url\":\"https://tx-safety-video.acfun.cn/720.m3u8?pkey=1\"},
              {\"qualityLabel\":\"360P\",\"qualityType\":\"360p\",\"width\":640,\"height\":360,\"url\":\"https://tx-safety-video.acfun.cn/360.m3u8?pkey=1\"}
            ]}]}"
          }
        }
        """.trimIndent()
    )

    @Test fun linkAndIdForms() {
        assertTrue(AcFunParser.isAcFunLink("https://www.acfun.cn/v/ac47125398"))
        assertEquals("47125398", AcFunParser.extractAcfunId("https://www.acfun.cn/v/ac47125398"))
        assertEquals("47125398", AcFunParser.extractAcfunId("https://m.acfun.cn/v/?ac=47125398"))
        assertEquals(null, AcFunParser.extractAcfunId("https://example.com/x"))
    }

    @Test fun extractVideoInfoFromHtml() {
        val html = "<html><script>window.pageInfo = window.videoInfo = {\"title\":\"t\",\"currentVideoInfo\":{}}</script></html>"
        val info = AcFunParser.extractVideoInfo(html)
        assertNotNull(info)
        assertEquals("t", info!!.optString("title"))
        assertEquals(null, AcFunParser.extractVideoInfo("<html>nothing</html>"))
    }

    @Test fun media_allHlsVariantsSorted() {
        val m = AcFunParser.extractMedia(sampleInfo)
        assertEquals(3, m.variants.size)
        assertEquals("1080P", m.variants[0].quality)
        assertEquals("https://tx-safety-video.acfun.cn/1080.m3u8?pkey=1", m.variants[0].url)
        assertTrue(m.variants.all { it.isHls })
        assertEquals("360P", m.variants[2].quality)
        assertEquals(82014L, m.durationMs)
        assertEquals(listOf("https://tx-free-imgs.acfun.cn/cover.jpeg"), m.covers)
    }

    @Test fun ksPlayJsonAsObjectAlsoWorks() {
        val info = JSONObject("""{"currentVideoInfo":{"ksPlayJson":{"adaptationSet":[{"representation":[{"qualityLabel":"720P","height":720,"url":"https://x/720.m3u8"}]}]}}}""")
        val m = AcFunParser.extractMedia(info)
        assertEquals(1, m.variants.size)
        assertEquals("https://x/720.m3u8", m.variants[0].url)
    }
}
```

- [ ] **Step 2: 跑测试确认失败**

- [ ] **Step 3: 实现 `AcFunParser.kt`**

```kotlin
package com.xvideo.downloader.parser

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * AcFun 解析器（纯 OkHttp，免登录）。
 * 页面 window.videoInfo → currentVideoInfo.ksPlayJson(JSON 字符串) →
 * adaptationSet[0].representation[] 全是 HLS m3u8（TS 分片，带 pkey 时效签名）。
 */
object AcFunParser {

    private const val UA =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
            "(KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
    private const val REFERER = "https://www.acfun.cn/"

    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .build()

    private val AC_PATH_RE = Regex("acfun\\.cn/v/(?:ac)?(\\d+)")
    private val AC_QS_RE = Regex("[?&]ac=(\\d+)")

    fun isAcFunLink(url: String): Boolean = url.contains("acfun.cn")

    fun extractAcfunId(text: String): String? =
        AC_PATH_RE.find(text)?.groupValues?.get(1) ?: AC_QS_RE.find(text)?.groupValues?.get(1)

    suspend fun parse(context: Context, link: String): ParseResult = withContext(Dispatchers.IO) {
        val url = cleanUrl(link.trim())
        val id = extractAcfunId(url) ?: throw ParseException("未能从链接中提取 AcFun 视频 ID")
        val html = fetchPage("https://www.acfun.cn/v/ac$id")
        val info = extractVideoInfo(html) ?: throw ParseException("AcFun 页面未返回视频数据（可能已删除）")
        val media = extractMedia(info)
        if (media.variants.isEmpty()) throw ParseException("该 AcFun 视频未取到播放地址")

        val title = info.optString("title").ifBlank { "AcFun 视频" }.take(60)
        val author = info.optJSONObject("user")?.optString("name").orEmpty()
        val cover = media.covers.firstOrNull()
        ParseResult(
            tweetUrl = link,
            title = title,
            author = author,
            thumbnailUrl = cover,
            posterUrl = cover,
            durationMs = media.durationMs,
            variants = media.variants,
            photos = emptyList(),
            mediaId = "ac$id",
            videoCovers = media.covers,
        )
    }

    internal data class AcMedia(
        val variants: List<VideoVariant>,
        val covers: List<String>,
        val durationMs: Long,
    )

    /** 从 HTML 抠 window.videoInfo 的 JSON 对象（括号配平，跳过字符串） */
    internal fun extractVideoInfo(html: String): JSONObject? {
        val mi = html.indexOf("window.videoInfo")
        if (mi < 0) return null
        val eq = html.indexOf('=', mi)
        val start = html.indexOf('{', eq)
        if (start < 0) return null
        var depth = 0; var inStr = false; var esc = false
        for (i in start until html.length) {
            val c = html[i]
            if (esc) { esc = false; continue }
            if (c == '\\') { esc = true; continue }
            if (c == '"') { inStr = !inStr; continue }
            if (inStr) continue
            if (c == '{') depth++
            else if (c == '}') { depth--; if (depth == 0) return runCatching { JSONObject(html.substring(start, i + 1)) }.getOrNull() }
        }
        return null
    }

    internal fun extractMedia(info: JSONObject): AcMedia {
        val variants = mutableListOf<VideoVariant>()
        val cv = info.optJSONObject("currentVideoInfo")
        val play = cv?.optJSONObject("ksPlayJson")
            ?: cv?.optString("ksPlayJson")?.let { runCatching { JSONObject(it) }.getOrNull() }
        val reps = play?.optJSONArray("adaptationSet")?.optJSONObject(0)?.optJSONArray("representation")
        if (reps != null) {
            val seen = HashSet<String>()
            (0 until reps.length()).mapNotNull { reps.optJSONObject(it) }
                .filter { it.optString("url").isNotBlank() }
                .sortedByDescending { it.optInt("height", 0) }
                .forEach { r ->
                    val u = r.optString("url")
                    if (!seen.add(u)) return@forEach
                    val h = r.optInt("height", 0)
                    val label = r.optString("qualityLabel").ifBlank { if (h > 0) "${h}P" else "原画" }
                    variants.add(VideoVariant(quality = label, bitrate = h * 10_000, url = u, isHls = true))
                }
        }
        val covers = mutableListOf<String>()
        info.optString("coverUrl").takeIf { it.isNotBlank() }?.let { covers.add(it) }
        val duration = info.optLong("durationMillis", 0L).takeIf { it > 0 } ?: cv?.optLong("durationMillis", 0L) ?: 0L
        return AcMedia(variants, covers, duration)
    }

    private fun fetchPage(url: String): String {
        val req = Request.Builder().url(url)
            .header("User-Agent", UA)
            .header("Referer", REFERER)
            .header("Accept-Language", "zh-CN,zh;q=0.9")
            .build()
        return client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) throw ParseException("AcFun 页面 HTTP ${resp.code}")
            resp.body?.string() ?: throw ParseException("AcFun 页面返回空内容")
        }
    }

    private fun cleanUrl(link: String): String {
        val m = Regex("https?://[^\\s\\u4e00-\\u9fff]+").find(link)
        return m?.value ?: link
    }
}
```

- [ ] **Step 4: 跑测试确认通过**（4 用例 PASS）

- [ ] **Step 5: Commit**

```bash
git add app/src/main/java/com/xvideo/downloader/parser/AcFunParser.kt app/src/test/java/com/xvideo/downloader/parser/AcFunParserTest.kt
git commit -m "新增AcFun解析器：页面window.videoInfo→ksPlayJson(JSON字符串)多档HLS variants(isHls=true)；单测覆盖"
```

---

### Task 5: MainActivity 接线（链接识别/路由/平台名/兜底ID）

**Files:**
- Modify: `app/src/main/java/com/xvideo/downloader/MainActivity.kt`（488-493 路由、1072-1096 链接识别与提取、1099-1114 平台名与兜底 ID）

- [ ] **Step 1: `parseOne` 的 when 分支（第 487-493 行）加 3 个平台**

```kotlin
                val result = when {
                    DouyinParser.isDouyinLink(url) -> DouyinParser.parse(context, url)
                    BilibiliParser.isBilibiliLink(url) -> BilibiliParser.parse(context, url)
                    XhsParser.isXhsLink(url) -> XhsParser.parse(context, url)
                    PinterestParser.isPinterestLink(url) -> PinterestParser.parse(context, url)
                    KuaishouParser.isKuaishouLink(url) -> KuaishouParser.parse(context, url)
                    WeiboParser.isWeiboLink(url) -> WeiboParser.parse(context, url)
                    AcFunParser.isAcFunLink(url) -> AcFunParser.parse(context, url)
                    else -> TweetParser.parse(url, backend)
                }
```

- [ ] **Step 2: `isSupportedLink`（1079-1084 行）加域名**

```kotlin
private fun isSupportedLink(url: String): Boolean =
    url.contains("x.com") || url.contains("twitter.com") || url.contains("t.co") ||
        url.contains("douyin.com") || url.contains("iesdouyin.com") ||
        url.contains("bilibili.com") || url.contains("b23.tv") ||
        url.contains("xiaohongshu.com") || url.contains("xhslink.com") || url.contains("rednote.com") ||
        url.contains("pinterest.") || url.contains("pin.it") ||
        url.contains("kuaishou.com") || url.contains("chenzhongtech.com") || url.contains("gifshow.com") ||
        url.contains("weibo.com") || url.contains("weibo.cn") || url.contains("://t.cn/") ||
        url.contains("acfun.cn")
```

- [ ] **Step 3: 无协议短链（1073-1076 行）加快手**

```kotlin
private val BARE_KS_REGEX = Regex("v\\.kuaishou\\.com/[A-Za-z0-9_-]+")
```
在 `extractUrls` 的 `bare` 拼接里加：
```kotlin
        BARE_KS_REGEX.findAll(text).map { "https://${it.value.trimEnd('/')}" }
```

- [ ] **Step 4: `platformOf`（1099-1105 行）与 `fallbackMediaId`（1108-1114 行）**

```kotlin
private fun platformOf(url: String): String = when {
    DouyinParser.isDouyinLink(url) -> "抖音"
    BilibiliParser.isBilibiliLink(url) -> "B站"
    XhsParser.isXhsLink(url) -> "小红书"
    PinterestParser.isPinterestLink(url) -> "Pinterest"
    KuaishouParser.isKuaishouLink(url) -> "快手"
    WeiboParser.isWeiboLink(url) -> "微博"
    AcFunParser.isAcFunLink(url) -> "AcFun"
    else -> "X"
}

private fun fallbackMediaId(url: String): String = when {
    DouyinParser.isDouyinLink(url) -> DouyinParser.extractMediaId(url) ?: "douyin"
    BilibiliParser.isBilibiliLink(url) -> BilibiliParser.extractBvid(url) ?: "bilibili"
    XhsParser.isXhsLink(url) -> XhsParser.extractNoteId(url) ?: "xhs"
    PinterestParser.isPinterestLink(url) -> PinterestParser.extractPinId(url)?.let { "pin$it" } ?: "pin"
    KuaishouParser.isKuaishouLink(url) -> KuaishouParser.extractKuaishouId(url) ?: "kuaishou"
    WeiboParser.isWeiboLink(url) -> WeiboParser.extractWeiboId(url) ?: "weibo"
    AcFunParser.isAcFunLink(url) -> AcFunParser.extractAcfunId(url) ?: "acfun"
    else -> TweetParser.extractTweetId(url) ?: "media"
}
```

- [ ] **Step 5: 编译 + 单测**

```bash
/d/gradle/gradle-8.9/bin/gradle.bat --no-daemon :app:testDebugUnitTest
```
Expected: BUILD SUCCESSFUL，全部用例 PASS。

- [ ] **Step 6: Commit**

```bash
git add app/src/main/java/com/xvideo/downloader/MainActivity.kt
git commit -m "MainActivity接入快手/微博/AcFun：路由+链接识别(含v.kuaishou.com无协议短链与t.cn)+平台名+兜底ID"
```

---

### Task 6: VideoDownloader — 三平台请求头 + CDN 域名识别

**Files:**
- Modify: `app/src/main/java/com/xvideo/downloader/download/VideoDownloader.kt`（`platformHeaders` 105-122 行；`platformOf` 129-135 行）

- [ ] **Step 1: `platformHeaders` 增加三平台分支（插在 `"Pinterest" ->` 之前）**

```kotlin
        "快手" -> mapOf(
            "User-Agent" to "Mozilla/5.0 (Linux; Android 12; Pixel 5) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36",
            "Referer" to "https://v.kuaishou.com/",
        )
        "微博" -> mapOf(
            "User-Agent" to "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36",
            "Referer" to "https://weibo.com/",
        )
        "AcFun" -> mapOf(
            "User-Agent" to "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36",
            "Referer" to "https://www.acfun.cn/",
        )
```

- [ ] **Step 2: `platformOf(url)` 增加 CDN 域名识别（`else -> "X"` 之前）**

```kotlin
        url.contains("kuaishou") || url.contains("chenzhongtech") || url.contains("gifshow") ||
            url.contains("kwimgs") || url.contains("kwaicdn") || url.contains("yximgs") -> "快手"
        url.contains("weibo") || url.contains("weibocdn") || url.contains("sinaimg") -> "微博"
        url.contains("acfun") -> "AcFun"
```

- [ ] **Step 3: 编译**

```bash
/d/gradle/gradle-8.9/bin/gradle.bat --no-daemon :app:compileDebugKotlin
```
Expected: BUILD SUCCESSFUL。

- [ ] **Step 4: Commit**

```bash
git add app/src/main/java/com/xvideo/downloader/download/VideoDownloader.kt
git commit -m "下载器平台头与CDN识别：快手(移动UA)/微博/AcFun(Referer)三平台"
```

---

### Task 7: AcFun HLS 下载 — `TsMuxer.kt` + `downloadHls`

**Files:**
- Create: `app/src/main/java/com/xvideo/downloader/download/TsMuxer.kt`
- Modify: `app/src/main/java/com/xvideo/downloader/download/VideoDownloader.kt`（`downloadIds` 163-177 行；新增 `downloadHls`/`parseHlsSegments`/`httpGetText`）

**Interfaces:**
- Produces: `object TsMuxer { fun remux(tsPath: String, outPath: String): Boolean }`
- Produces: `VideoDownloader.downloadIds` 对 `variant.isHls || url.contains(".m3u8")` 走 `downloadHls(...): List<Long>`（返回合成 id，进度/完成/失败挂 `dashJobs`，UI 的 `queryStatus` 已优先查它）

- [ ] **Step 1: 新建 `TsMuxer.kt`（照 DashMuxer 的 MediaExtractor/MediaMuxer 路子，但单文件多轨）**

```kotlin
package com.xvideo.downloader.download

import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import java.nio.ByteBuffer

/**
 * MPEG-TS → MP4 无损转封装（单文件，视频+音频轨一起搬）。
 * AcFun 的 HLS 分片拼接成 .ts 后用它转成标准 MP4；失败调用方降级。
 */
object TsMuxer {

    fun remux(tsPath: String, outPath: String): Boolean {
        val ex = MediaExtractor()
        var muxer: MediaMuxer? = null
        try {
            ex.setDataSource(tsPath)
            val trackMap = HashMap<Int, Int>() // extractor track → muxer track
            muxer = MediaMuxer(outPath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            for (i in 0 until ex.trackCount) {
                val fmt = ex.getTrackFormat(i)
                val mime = fmt.getString(MediaFormat.KEY_MIME) ?: continue
                if (!mime.startsWith("video/") && !mime.startsWith("audio/")) continue
                ex.selectTrack(i)
                trackMap[i] = muxer.addTrack(fmt)
            }
            if (trackMap.isEmpty()) return false
            muxer.start()
            val buf = ByteBuffer.allocate(2 * 1024 * 1024)
            val info = MediaCodec.BufferInfo()
            while (true) {
                buf.clear()
                val size = ex.readSampleData(buf, 0)
                if (size < 0) break
                val dst = trackMap[ex.sampleTrackIndex]
                if (dst != null) {
                    info.offset = 0
                    info.size = size
                    info.presentationTimeUs = ex.sampleTime
                    info.flags = ex.sampleFlags
                    muxer.writeSampleData(dst, buf, info)
                }
                ex.advance()
            }
            muxer.stop()
            return true
        } catch (_: Exception) {
            return false
        } finally {
            runCatching { muxer?.release() }
            runCatching { ex.release() }
        }
    }
}
```

- [ ] **Step 2: `VideoDownloader.downloadIds` 加 HLS 分支**

```kotlin
    fun downloadIds(
        context: Context, mediaId: String, variant: VideoVariant,
        platform: String = "X", title: String = "",
    ): List<Long> =
        when {
            !variant.audioUrl.isNullOrBlank() -> downloadDash(context, mediaId, variant, platform, title)
            variant.isHls || variant.url.contains(".m3u8") -> downloadHls(context, mediaId, variant, platform, title)
            platform == "Pinterest" -> listOf(
                downloadPinimgFile(
                    context, variant.url,
                    videoFileName(title, mediaId, variant.quality, platform),
                    isVideo = true, headers = platformHeaders(platform),
                ),
            )
            else -> listOf(download(context, mediaId, variant, platform, title))
        }
```

- [ ] **Step 3: 新增 `downloadHls` 及两个小工具（放在 `downloadPinimgFile` 附近）**

```kotlin
    /**
     * HLS(m3u8) 下载：拉播放列表 → 顺序下全部分片拼接成 .ts → TsMuxer 转封装 MP4 → 入库。
     * 进度/完成/失败挂 dashJobs 合成 id（与 DASH/Pinterest 直连同一套路）。
     * 转封装失败降级：把拼接好的 .ts 按原名（.mp4 后缀）入库（ExoPlayer 按内容嗅探可播）。
     */
    private fun downloadHls(
        context: Context, mediaId: String, variant: VideoVariant,
        platform: String, title: String,
    ): List<Long> {
        val id = nextSyntheticId.getAndDecrement()
        dashJobs[id] = DlStatus.Running(0)
        val headers = platformHeaders(platform)
        val finalName = videoFileName(title, mediaId, variant.quality, platform)
        val dir = File(context.getExternalFilesDir(null), "hls").apply { mkdirs() }
        val tsFile = File(dir, "${System.currentTimeMillis()}_${-id}.ts")
        val mp4File = File(dir, "${System.currentTimeMillis()}_${-id}_out.mp4")
        mergeScope.launch {
            try {
                val segments = parseHlsSegments(variant.url, headers)
                if (segments.isEmpty()) throw IOException("m3u8 无可用分片")
                tsFile.outputStream().use { os ->
                    segments.forEachIndexed { idx, segUrl ->
                        val req = Request.Builder().url(segUrl)
                            .apply { headers.forEach { (k, v) -> header(k, v) } }.build()
                        http.newCall(req).execute().use { resp ->
                            if (!resp.isSuccessful) throw IOException("分片 HTTP ${resp.code}")
                            resp.body?.byteStream()?.use { it.copyTo(os) } ?: throw IOException("分片空响应体")
                        }
                        dashJobs[id] = DlStatus.Running(((idx + 1) * 100 / segments.size).coerceIn(0, 99))
                    }
                }
                val remuxed = TsMuxer.remux(tsFile.absolutePath, mp4File.absolutePath)
                if (remuxed && mp4File.length() > 0) {
                    contributeToGallery(context, mp4File, finalName, isVideo = true)
                } else {
                    Log.w(TAG, "TS 转封装失败，降级保存 ts 原文件")
                    contributeToGallery(context, tsFile, finalName, isVideo = true)
                }
                dashJobs[id] = DlStatus.Done
            } catch (e: Exception) {
                Log.e(TAG, "HLS 下载失败：${e.message}")
                dashJobs[id] = DlStatus.Error
            } finally {
                tsFile.delete(); mp4File.delete()
            }
        }
        return listOf(id)
    }

    /** 拉 m3u8（主列表则取最高 BANDWIDTH 的变体再拉），返回分片绝对 URL 列表（跳过 # 行、相对地址解析） */
    private fun parseHlsSegments(playlistUrl: String, headers: Map<String, String>): List<String> {
        val text = httpGetText(playlistUrl, headers)
        val lines = text.lines().map { it.trim() }.filter { it.isNotEmpty() }
        if (lines.any { it.startsWith("#EXT-X-STREAM-INF") }) {
            val candidates = mutableListOf<Pair<Int, String>>() // bandwidth, url
            var pendingBw = 0
            for (line in lines) {
                if (line.startsWith("#EXT-X-STREAM-INF")) {
                    pendingBw = Regex("BANDWIDTH=(\\d+)").find(line)?.groupValues?.get(1)?.toIntOrNull() ?: 0
                } else if (!line.startsWith("#")) {
                    candidates.add(pendingBw to absUrl(playlistUrl, line))
                }
            }
            val best = candidates.maxByOrNull { it.first }?.second ?: return emptyList()
            return parseHlsSegments(best, headers)
        }
        return lines.filter { !it.startsWith("#") }.map { absUrl(playlistUrl, it) }
    }

    private fun httpGetText(url: String, headers: Map<String, String>): String {
        val req = Request.Builder().url(url)
            .apply { headers.forEach { (k, v) -> header(k, v) } }.build()
        http.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) throw IOException("HTTP ${resp.code}")
            return resp.body?.string() ?: throw IOException("空响应体")
        }
    }

    private fun absUrl(base: String, loc: String): String =
        if (loc.startsWith("http")) loc else java.net.URI(base).resolve(loc).toString()
```

- [ ] **Step 4: 编译 + 全量单测**

```bash
/d/gradle/gradle-8.9/bin/gradle.bat --no-daemon :app:testDebugUnitTest :app:assembleDebug
```
Expected: BUILD SUCCESSFUL；单测全 PASS；APK 产出 `app/build/outputs/apk/debug/app-debug.apk`。

- [ ] **Step 5: Commit**

```bash
git add app/src/main/java/com/xvideo/downloader/download/TsMuxer.kt app/src/main/java/com/xvideo/downloader/download/VideoDownloader.kt
git commit -m "AcFun HLS下载：m3u8分片顺序拼接ts+TsMuxer(MediaExtractor/MediaMuxer)转MP4入库，进度挂dashJobs；转封装失败降级保存ts"
```

---

### Task 8: 真机端到端验证 + 收尾提交

**Files:** 无代码改动（验证 + 视结果修复）

**测试链接（2026-12-16 实测可用）：**
- 微博视频：`https://m.weibo.cn/status/5339931342014513`（AKB48通讯社，11.2s）
- AcFun：`https://www.acfun.cn/v/ac47125398`（「听说…穿旗袍的女子都很香」，82s）
- 快手：`https://www.kuaishou.com/short-video/3xi3ri8nkj32njk`（央视频「今日立冬…」，14.6s）
- 待补：微博图集 / 快手图集 / 微博 fid 链接 / 快手 v.kuaishou.com 短链（向用户要一条真实分享链接；或在网上找公开样本）

- [ ] **Step 1: 装新包**

```bash
adb -s 10.0.0.121:41621 install -r /d/XVideoDownloader/app/build/outputs/apk/debug/app-debug.apk
```
（同 debug 签名 → 覆盖安装，`download_history`/`settings` 数据保留）

- [ ] **Step 2: 唤醒确认**（`dumpsys power | grep mWakefulness` 必须 `Awake`，息屏 DNS 会失败）

- [ ] **Step 3: 逐平台触发解析并截图核对**

```bash
ADB="adb -s 10.0.0.121:41621"
$ADB logcat -c
$ADB shell "am start -a android.intent.action.SEND -t text/plain --es android.intent.extra.TEXT 'https://www.acfun.cn/v/ac47125398' -n com.xvideo.downloader/.MainActivity"
sleep 12
$ADB logcat -d | grep -E "Parser|XVD" | tail -5
$ADB exec-out screencap -p > /tmp/t1.png   # Read 看图：应为视频卡片（多档画质下拉、时长 1:22）
```
同样方式触发微博（`m.weibo.cn/status/5339931342014513`）和快手（`short-video/3xi3ri8nkj32njk`）：
- 微博：视频卡片（作者 AKB48通讯社、0:11、多档画质：720P 等）
- 快手：视频卡片（作者 央视频、0:14、画质 720P）
- 失败时看 `XVD` 日志里的 ParseException 消息定位。

- [ ] **Step 4: 点下载按钮，核对落盘**

用 `uiautomator dump` 找卡片「下载」按钮 bounds → `input tap` → 等 8~15s → 检查：
```bash
MSYS_NO_PATHCONV=1 adb -s 10.0.0.121:41621 shell "ls -lt /sdcard/Movies/XVideoDownloader/ | head -5"
```
预期新增：
- `微博_AKB48通讯社..._720P.mp4` 之类（微博 `<platform>_<title>_<quality>.mp4`）
- `AcFun_听说…_1080P.mp4`（或最高档；若走 TS 降级也应存在）
- `快手_今日..._720P.mp4`
点开历史/卡片播放（或截屏）确认可播；如 AcFun 播放异常，检查 ExoPlayer 是否加载了 HLS 模块，并确认下载文件经 MediaExtractor 可读。

- [ ] **Step 5: 验证通过后提交版本收尾**

```bash
git add -A ':!.qoder-credits'   # 或按实际改动 git add 具体文件
git commit -m "快手/微博/AcFun三平台解析下载端到端验证通过；v1.4.0"
git push origin main
```

---

## 4. 风险与限制（写代码时留意）

1. **快手 UA 敏感**：安卓 Chrome Mobile UA 有效；iPhone UA 实测 `INIT_STATE = {}`。若以后失效，换 UA 或看分享页 JS 接口。
2. **快手图集 `ext_params.atlas` 未实测**：实现后需找一条真实图集分享链接验证；拿不到就只出视频（不影响主流程）。
3. **微博 fid 链接**：`weibo.com/tv/api/component` 需访客票据，302 要清缓存重试；失败时给出明确提示「需登录」。
4. **微博图集无样本**：drop-in 代码已按 `pics[]` + `pic_infos{}` 双读去重，需找一条图集链接验证。
5. **AcFun MediaExtractor 对 TS 的兼容**：AOSP 有 MPEG2TSExtractor（H.264/HEVC/AAC）；若真机转封装失败，降级路径是直接保存拼接后的 .ts（名字仍是 .mp4）。E2E 必须确认产物可播；不行再调。
6. **AcFun 分P/`videoList`**：本期只解析当前页对应的 `currentVideoInfo`（主视频），不展开其他分P。
7. **微博直接流可能带 `template=WxH`**：scoreOf 用它兜底排序；无该参数时按标签（720P/HD/SD）给分。
8. **短链识别**：`t.cn` 只在 `://t.cn/` 才纳入（避免 `content.cn` 之类误匹配）；快手无协议分享文本用 `BARE_KS_REGEX`。
9. **单测不触网**：解析器把纯 JSON 处理放 `internal` 函数（`extractMedia`/`extractPhoto`/`extractVideoInfo` 等）。
