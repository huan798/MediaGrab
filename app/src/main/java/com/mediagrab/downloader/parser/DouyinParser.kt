package com.mediagrab.downloader.parser

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.util.LinkedHashMap
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 抖音解析器 —— 移植自 huan798/douyin-downloader 安卓版（WebView 自然加载 + detail 捕获）。
 *
 * 抖音 web 接口需要 a_bogus + x-secsdk-web-signature 等动态签名，
 * 无法在 Kotlin 侧独立生成。方案：WebView 完全自然加载完整视频页
 * （不注入、不拦截主文档，避免破坏页面），页面自身 JS 会带着正确
 * 签名发起 aweme/detail 请求；shouldInterceptRequest 仅观察请求
 * URL（返回 null 不影响页面），数据渲染到 DOM/JS 状态后轮询提取。
 *
 * 对外暴露挂起函数 parse()：Mutex 串行排队（WebView 一次只能跑一个），
 * 输出映射到通用 ParseResult，与 X 解析共用同一套卡片/下载 UI。
 */
object DouyinParser {

    private const val TAG = "DouyinParser"

    /** WebView 一次只能跑一个解析，多条抖音链接自动排队 */
    private val mutex = Mutex()

    private val engine = DouyinWebEngine()

    /** 判断链接是否为抖音（含短链 v.douyin.com 与 iesdouyin.com 分享页） */
    fun isDouyinLink(url: String): Boolean =
        url.contains("douyin.com") || url.contains("iesdouyin.com")

    /** 从链接/分享文本提取作品 ID（供文件命名） */
    fun extractMediaId(text: String): String? {
        val patterns = listOf(
            Regex("/video/(\\d+)"),
            Regex("/share/video/(\\d+)"),
            Regex("/note/(\\d+)"),
            Regex("/slides/(\\d+)"),
            Regex("/share/(?:note|slides)/(\\d+)"),
            Regex("item_ids=(\\d+)"),
            Regex("aweme_id=(\\d+)"),
            Regex("item_id=(\\d+)"),
        )
        for (p in patterns) {
            p.find(text)?.let { return it.groupValues[1] }
        }
        return null
    }

    /**
     * 解析抖音作品（视频/图集），挂起直到完成。
     * must be called on a coroutine; WebView 部分自动切主线程。
     */
    suspend fun parse(context: Context, link: String): ParseResult = mutex.withLock {
        val json = withContext(Dispatchers.Main) {
            kotlinx.coroutines.suspendCancellableCoroutine { cont ->
                engine.parse(context, link) { result ->
                    if (cont.isActive) cont.resumeWith(Result.success(result))
                }
            }
        }
        mapResult(link, json)
    }

    // ── JSON → ParseResult 映射 ─────────────────────────────────────

    /** 引擎输出 JSON（videoId/title/author/coverUrl/qualities/mediaItems/allowDownload...）映射为通用 ParseResult */
    fun mapResult(link: String, json: String): ParseResult {
        val root = JSONObject(json)
        root.optString("error", "").takeIf { it.isNotEmpty() }?.let {
            throw ParseException(it.removePrefix("解析失败："))
        }

        val author = root.optString("author", "")
        val title = buildString {
            append(root.optString("title", "抖音作品").take(60))
            if (!root.optBoolean("allowDownload", true)) {
                val reason = root.optString("preventReason", "")
                append(if (reason.isNotEmpty()) "（作者限制下载：$reason）" else "（作者已关闭下载）")
            }
        }

        val cover = root.optString("coverUrl", "").ifBlank { null }
        val durationMs = root.optLong("durationSec", 0L) * 1000L
        val mediaId = root.optString("videoId", "").ifBlank {
            extractMediaId(link) ?: "douyin"
        }

        val mediaItems = root.optJSONArray("mediaItems") ?: JSONArray()
        val videoItems = (0 until mediaItems.length()).mapNotNull { mediaItems.optJSONObject(it) }
            .filter { it.optString("type") == "video" && it.optString("url").isNotBlank() }
        // 每个视频的封面（图集动图项 = 对应静态展示图；单视频 = 顶层封面）
        val videoCovers = videoItems.map { it.optString("cover", "").ifBlank { "" } }
        val photos = (0 until mediaItems.length()).mapNotNull { mediaItems.optJSONObject(it) }
            .filter { it.optString("type") == "image" && it.optString("url").isNotBlank() }
            .map { PhotoItem(url = it.optString("url")) }

        // 多视频（图集夹带动态视频）：与 X 多视频推文同一约定，加「视频N · 」前缀
        val multi = videoItems.size > 1
        val variants = videoItems.flatMapIndexed { vi, item ->
            val qArr = item.optJSONArray("qualities") ?: JSONArray()
            val list = (0 until qArr.length()).mapNotNull { j ->
                val q = qArr.optJSONObject(j) ?: return@mapNotNull null
                val url = q.optString("url")
                val label = q.optString("label", "原画")
                if (url.isBlank()) null
                else VideoVariant(
                    quality = if (multi) "视频${vi + 1} · $label" else label,
                    bitrate = Regex("(\\d{3,4})p").find(label)?.groupValues?.get(1)?.toIntOrNull() ?: 0,
                    url = url,
                    group = vi,
                )
            }.sortedByDescending { it.bitrate }.distinctBy { it.url }
            if (list.isEmpty()) {
                // 无档位信息时至少保留主地址
                listOf(VideoVariant(if (multi) "视频${vi + 1} · 原画" else "原画", 999999, item.optString("url"), vi))
            } else list
        }

        if (variants.isEmpty() && photos.isEmpty()) {
            throw ParseException("未提取到可下载的视频或图片")
        }

        val posterFallback = videoCovers.firstOrNull { it.isNotEmpty() } ?: photos.firstOrNull()?.url
        return ParseResult(
            tweetUrl = link,
            title = title,
            author = author,
            thumbnailUrl = cover ?: posterFallback,
            posterUrl = cover ?: posterFallback,
            durationMs = durationMs,
            variants = variants,
            photos = photos,
            mediaId = mediaId,
            videoCovers = videoCovers,
        )
    }
}

/**
 * WebView 解析引擎（移植自 douyin-downloader-ui 安卓版，回调式）。
 * 完成时回调一段 JSON；失败回调 {"error": "..."}。
 */
class DouyinWebEngine {

    private val active = AtomicBoolean(false)
    private var pendingCb: ((String) -> Unit)? = null
    private var capturedDetailUrl: String? = null
    private var pendingSharePageUrl: String? = null
    /** 短链接重定向最终落地页（douyin.com/note|video/<id>），供桌面版重试直接使用 */
    private var resolvedPageUrl: String? = null
    /**
     * 移动分享页的解析结果备份。移动 reflow 接口会把实况照片/动图的视频字段剥掉，
     * 检测到「纯图文无视频」时用桌面版页面重试；桌面版失败则回退此结果。
     */
    private var mobileFallbackInfo: String? = null

    @SuppressLint("SetJavaScriptEnabled")
    fun parse(context: Context, link: String, onResult: (String) -> Unit) {
        Handler(Looper.getMainLooper()).post {
            if (!active.compareAndSet(false, true)) {
                onResult(JSONObject().put("error", "解析失败：已有任务进行中，请稍候").toString())
                return@post
            }
            pendingCb = onResult
            pendingSharePageUrl = null
            resolvedPageUrl = null
            mobileFallbackInfo = null
            Thread {
                // 先解析出视频 ID：短链接跟随重定向，完整链接直接提取
                val videoId = resolveVideoId(link)
                Handler(Looper.getMainLooper()).post {
                    if (!active.get()) return@post
                    if (videoId.isNullOrEmpty()) {
                        fail("解析失败：未能从链接中提取视频 ID，请确认链接有效")
                        return@post
                    }
                    parseAttempt(context, videoId, onResult, attempt = 0)
                }
            }.start()
        }
    }

    /** 从分享文本/链接中解析出视频 ID（短链接跟随重定向获取真实地址） */
    private fun resolveVideoId(link: String): String? {
        var url = link.trim()
        // 从分享文本中提取真实链接（遇空白或中文停止）
        val m = Regex("https?://[^\\s\\u4e00-\\u9fff]+").find(url)
        if (m != null) url = m.value
        // 无协议短链：v.douyin.com/xxx
        if (!url.startsWith("http")) {
            val bare = Regex("v\\.douyin\\.com/[A-Za-z0-9_-]+").find(url)
            if (bare != null) url = "https://" + bare.value
        }

        // 直接提取（完整链接含数字 ID）
        DouyinParser.extractMediaId(url)?.let { return it }

        // 短链接：手动跟随 302 重定向获取真实页面地址
        // （Android HttpURLConnection 的 conn.url 在 connect() 后仍是原始 URL，
        //   必须显式读取 Location 头逐跳跟随）
        if (url.contains("v.douyin.com")) {
            try {
                var current = url
                var hops = 0
                while (hops < MAX_REDIRECTS) {
                    val conn = URL(current).openConnection() as HttpURLConnection
                    conn.requestMethod = "GET"
                    conn.setRequestProperty("User-Agent", DESKTOP_UA)
                    conn.setRequestProperty("Accept", "text/html,application/xhtml+xml,*/*")
                    conn.instanceFollowRedirects = false
                    conn.connectTimeout = 15000
                    conn.readTimeout = 15000
                    conn.connect()
                    val code = conn.responseCode
                    Log.i(TAG, "短链接响应码: $code 当前URL: $current")
                    if (code in 300..399) {
                        val loc = conn.getHeaderField("Location")
                        conn.disconnect()
                        if (loc.isNullOrEmpty()) return null
                        current = if (loc.startsWith("http")) loc
                        else java.net.URI(current).resolve(loc).toString()
                        if (current.contains("iesdouyin.com/share/")) {
                            pendingSharePageUrl = current
                        }
                        hops++
                        continue
                    }
                    // 非重定向（200 页面）：读取 HTML 尝试提取视频 ID
                    if (code == 200) {
                        resolvedPageUrl = current
                        val body = readBody(conn)
                        conn.disconnect()
                        Log.i(TAG, "短链接返回 200 页面, HTML 长度: ${body?.length ?: -1}")
                        DouyinParser.extractMediaId(current)?.let { return it }
                        if (body != null) {
                            extractVideoIdFromHtml(body)?.let { return it }
                        }
                        return null
                    }
                    conn.disconnect()
                    return null
                }
            } catch (e: Exception) {
                Log.e(TAG, "短链接解析失败: ${e.message}")
            }
        }
        return null
    }

    /** 读取响应体（限制大小防止 OOM） */
    private fun readBody(conn: HttpURLConnection): String? {
        return try {
            val input = conn.inputStream
            val reader = BufferedReader(InputStreamReader(input, "UTF-8"))
            val sb = StringBuilder()
            val buf = CharArray(8192)
            var total = 0
            while (true) {
                val n = reader.read(buf)
                if (n < 0) break
                total += n
                if (total > 300_000) break
                sb.append(buf, 0, n)
            }
            reader.close()
            sb.toString()
        } catch (e: Exception) {
            Log.e(TAG, "读取响应体失败: ${e.message}")
            null
        }
    }

    /** 从 HTML 页面中提取视频 ID（og:url / RENDER_DATA / 内嵌 URL） */
    private fun extractVideoIdFromHtml(html: String): String? {
        Regex("<meta[^>]*property=[\"']og:url[\"'][^>]*content=[\"']([^\"']+)[\"']")
            .find(html)?.let { m ->
                DouyinParser.extractMediaId(m.groupValues[1])?.let { return it }
            }
        Regex("<script\\s+id=[\"']RENDER_DATA[\"'][^>]*>([^<]+)</script>")
            .find(html)?.let { m ->
                val raw = m.groupValues[1]
                try {
                    DouyinParser.extractMediaId(java.net.URLDecoder.decode(raw, "UTF-8"))?.let { return it }
                } catch (_: Exception) {}
                try {
                    val decoded = String(
                        android.util.Base64.decode(raw, android.util.Base64.DEFAULT),
                        Charsets.UTF_8,
                    )
                    DouyinParser.extractMediaId(decoded)?.let { return it }
                } catch (_: Exception) {}
            }
        Regex("https?://[^\"'\\s]*(?:/video/|/share/video/|item_ids=|aweme_id=)(\\d+)")
            .find(html)?.let { return it.groupValues[1] }
        return null
    }

    private fun finish(json: String) {
        if (!active.compareAndSet(true, false)) return
        val cb = pendingCb
        pendingCb = null
        capturedDetailUrl = null
        Handler(Looper.getMainLooper()).post { cb?.invoke(json) }
    }

    private fun fail(msg: String) {
        Log.e(TAG, "解析失败: $msg")
        finish(JSONObject().put("error", msg).toString())
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun parseAttempt(
        context: Context,
        videoId: String,
        onResult: (String) -> Unit,
        attempt: Int,
        desktop: Boolean = false,
    ) {
        val mainHandler = Handler(Looper.getMainLooper())
        var wv: WebView? = null
        var attemptAlive = true
        var timeoutTask: Runnable? = null

        fun cleanup() {
            if (!attemptAlive) return
            attemptAlive = false
            timeoutTask?.let { mainHandler.removeCallbacks(it) }
            try {
                (wv?.parent as? ViewGroup)?.removeView(wv)
                wv?.removeAllViews()
                wv?.destroy()
            } catch (_: Exception) {}
            wv = null
        }

        /** 桌面版失败时回退移动分享页结果；两者都无结果才算失败 */
        fun finishWithFallback() {
            val fallback = mobileFallbackInfo
            cleanup()
            if (fallback != null) {
                Log.i(TAG, "桌面版解析未获取到动图数据，回退移动分享页结果")
                finish(fallback)
            } else {
                fail("解析失败：页面无响应，请检查网络后重试")
            }
        }

        wv = WebView(context.applicationContext).apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.databaseEnabled = true
            settings.loadsImagesAutomatically = true
            settings.userAgentString = if (desktop) DESKTOP_UA else MOBILE_UA
            settings.cacheMode = WebSettings.LOAD_NO_CACHE
            CookieManager.getInstance().setAcceptCookie(true)
            CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
        }

        val root = (context as? Activity)?.findViewById<ViewGroup>(android.R.id.content)
        root?.addView(wv, ViewGroup.LayoutParams(1, 1))

        wv!!.webViewClient = object : WebViewClient() {

            override fun shouldOverrideUrlLoading(
                view: WebView?,
                request: WebResourceRequest?,
            ): Boolean {
                val scheme = request?.url?.scheme ?: return false
                return scheme != "http" && scheme != "https"
            }

            /** 仅观察 detail 请求 URL（诊断用）。不拦截、不重放——
             *  重放签名会失效返回 HTML；让页面自己请求并渲染，我们从 DOM/JS 状态提取 */
            override fun shouldInterceptRequest(
                view: WebView?,
                request: WebResourceRequest?,
            ): WebResourceResponse? {
                val u = request?.url?.toString() ?: return null
                if (
                    (u.contains("aweme/v1/web/aweme/detail") ||
                        u.contains("/web/api/v2/aweme/iteminfo/")) &&
                    capturedDetailUrl == null
                ) {
                    capturedDetailUrl = u
                    Log.i(TAG, "捕获到视频信息请求 URL: ${u.take(180)}")
                }
                return null
            }

            override fun onReceivedError(
                view: WebView?,
                request: WebResourceRequest?,
                error: WebResourceError?,
            ) {
                Log.e(TAG, "onReceivedError: code=${error?.errorCode} desc=${error?.description} url=${request?.url}")
            }

            override fun onRenderProcessGone(
                view: WebView?,
                detail: RenderProcessGoneDetail?,
            ): Boolean {
                Log.e(TAG, "onRenderProcessGone: $detail")
                if (!active.get() || !attemptAlive) return true
                if (desktop && mobileFallbackInfo != null) {
                    finishWithFallback()
                    return true
                }
                if (attempt < MAX_ATTEMPTS) {
                    Handler(Looper.getMainLooper()).post {
                        cleanup()
                        parseAttempt(context, videoId, onResult, attempt + 1, desktop)
                    }
                    return true
                }
                fail("解析失败：页面渲染进程崩溃（内存不足），请重试")
                return true
            }
        }

        // 轮询等待页面渲染，提取视频数据（页面自身请求成功渲染，数据在 DOM/JS 状态中）
        pollExtract(wv, 0, desktop) { parsed ->
            if (!attemptAlive || !active.get()) return@pollExtract
            cleanup()
            val info = infoFromParsed(parsed)
            if (info != null && !desktop && mobileFallbackInfo == null && isImageOnly(info)) {
                // 移动 reflow 数据剥离了实况/动图的视频字段 → 用桌面版页面重试
                mobileFallbackInfo = info.toString()
                Log.i(TAG, "图文作品未提取到动图视频，改用桌面版页面重试")
                parseAttempt(context, videoId, onResult, 0, desktop = true)
                return@pollExtract
            }
            if (info != null) {
                if (desktop) mergeCoversFromFallback(info)
                finishWithQualityProbe(info)
            } else {
                fail("解析失败：页面渲染完成但未提取到视频数据")
            }
        }

        // 兜底超时：附上页面诊断信息帮助定位
        val timeoutMs = when {
            desktop -> 45000L
            attempt == 0 -> 90000L
            else -> 80000L
        }
        timeoutTask = Runnable {
            if (!active.get() || !attemptAlive) return@Runnable
            if (desktop) {
                Log.w(TAG, "桌面版页面超时（可能被登录墙拦截），回退移动分享页结果")
                finishWithFallback()
                return@Runnable
            }
            val url = capturedDetailUrl
            if (url != null) {
                cleanup()
                fail("解析失败：接口请求超时")
                return@Runnable
            }
            // 未捕获到 detail 请求 → 读取页面状态诊断
            val target = wv
            if (target == null) {
                cleanup()
                fail("解析失败：页面已关闭，请重试")
                return@Runnable
            }
            target.evaluateJavascript(JS_DIAG) { result ->
                if (!attemptAlive || !active.get()) return@evaluateJavascript
                val diag = try {
                    if (result != "null" && !result.isNullOrBlank()) {
                        val d = JSONObject(result)
                        "标题=${d.optString("title", "?")} body=${d.optLong("bodyLen", -1)} video=${d.optInt("videoCnt", -1)}"
                    } else "页面无响应"
                } catch (_: Exception) { "诊断解析失败" }
                Log.e(TAG, "超时诊断: $diag")
                cleanup()
                fail("解析失败：未能捕获到视频信息接口（可能被风控或链接无效）[$diag]")
            }
            // WebView 渲染进程无响应时 evaluateJavascript 可能不回调，确保任务仍能结束。
            mainHandler.postDelayed({
                if (attemptAlive && active.get()) {
                    cleanup()
                    fail("解析失败：页面无响应，请检查网络后重试")
                }
            }, 3000L)
        }
        mainHandler.postDelayed(timeoutTask!!, timeoutMs)

        // 移动分享页会由抖音自身的 sec-sdk 为新版 iteminfo 接口生成签名；
        // 桌面版页面则由 web 前端为 /aweme/v1/web/aweme/detail/ 生成签名（其图集带实况视频字段）。
        val startUrl = if (desktop) {
            resolvedPageUrl?.takeIf { it.contains("douyin.com/note/") || it.contains("douyin.com/slides/") || it.contains("douyin.com/video/") }
                ?: "https://www.douyin.com/video/$videoId"
        } else {
            pendingSharePageUrl
                ?.takeIf { it.startsWith("https://www.iesdouyin.com/share/") }
                ?: "https://www.iesdouyin.com/share/video/$videoId/"
        }
        wv!!.loadUrl(startUrl)
    }

    /** 轮询提取页面渲染出的视频数据（最多 ~90s，500ms 间隔；覆盖整个超时周期） */
    private fun pollExtract(
        wv: WebView?,
        tick: Int,
        desktop: Boolean = false,
        onExtracted: (JSONObject) -> Unit,
    ) {
        if (!active.get()) return
        if (tick > 180) return
        wv?.evaluateJavascript(JS_EXTRACT) { raw ->
            if (!active.get()) return@evaluateJavascript
            if (raw == "null" || raw.isNullOrBlank()) {
                Handler(Looper.getMainLooper()).postDelayed({ pollExtract(wv, tick + 1, desktop, onExtracted) }, 500)
                return@evaluateJavascript
            }
            val parsed = try {
                JSONObject(raw)
            } catch (_: Exception) {
                Handler(Looper.getMainLooper()).postDelayed({ pollExtract(wv, tick + 1, desktop, onExtracted) }, 500)
                return@evaluateJavascript
            }
            val videoSrc = parsed.optString("videoSrc", "")
            val hasDetail = parsed.has("detailJson") && !parsed.isNull("detailJson")
            // 占位宣传视频（douyinstatic.com/uuu_*.mp4）不能当作作品地址
            val contentVideos = parsed.optJSONArray("videoList")?.let { vl ->
                (0 until vl.length()).mapNotNull { vl.optString(it).takeIf { s -> s.startsWith("http") } }
                    .filter { !it.contains("douyinstatic.com") }
            } ?: emptyList()
            // 桌面模式：完整 aweme_detail 或页面渲染出的实况视频元素均可；
            // 移动分享页：detail 或页面主播放器地址
            val accept = hasDetail || contentVideos.isNotEmpty() ||
                (videoSrc.isNotEmpty() && !videoSrc.contains("douyinstatic.com"))
            if (accept) {
                onExtracted(parsed)
            } else {
                Handler(Looper.getMainLooper()).postDelayed({ pollExtract(wv, tick + 1, desktop, onExtracted) }, 500)
            }
        }
    }

    /** 从页面提取数据构建输出 JSON；提取不到返回 null */
    private fun infoFromParsed(parsed: JSONObject): JSONObject? {
        val detailJson = parsed.optString("detailJson", "")
        if (detailJson.isNotEmpty()) {
            try {
                // JS_EXTRACT 返回的 detailJson 本身就是 aweme_detail；兼容旧格式的外层包装。
                val root = JSONObject(detailJson)
                val detail = root.optJSONObject("aweme_detail") ?: root
                Log.i(TAG, "从页面状态提取到 aweme_detail")
                return buildInfo(detail)
            } catch (_: Exception) {}
        }
        // 兜底：页面渲染的 video 元素地址（无水印）+ 页面标题。
        // 桌面版实况/动图页面会把动图视频渲染成 video 元素，可能有多个（多实况图集）
        val videoSrc = parsed.optString("videoSrc", "")
        val videoUrls = mutableListOf<String>()
        parsed.optJSONArray("videoList")?.let { vl ->
            for (i in 0 until vl.length()) {
                val s = vl.optString(i, "")
                if (s.startsWith("http") && !s.contains("douyinstatic.com") && videoUrls.none { it == s }) {
                    videoUrls.add(s.replace("playwm", "play"))
                }
            }
        }
        if (videoUrls.isEmpty() && videoSrc.isNotEmpty() && !videoSrc.contains("douyinstatic.com")) {
            videoUrls.add(videoSrc.replace("playwm", "play"))
        }
        if (videoUrls.isNotEmpty()) {
            Log.i(TAG, "从 video 元素提取到 ${videoUrls.size} 个视频地址: ${videoUrls.first().take(80)}")
            val posterList = parsed.optJSONArray("posterList")
            val mediaItems = JSONArray()
            videoUrls.forEachIndexed { idx, u ->
                val resolution = resolutionOfUrl(u)
                val label = if (resolution > 0) "${resolution}p" else "当前画质"
                val itemQ = JSONArray().put(JSONObject().put("label", label).put("url", u))
                val poster = posterList?.optString(idx, "") ?: ""
                val item = JSONObject().put("type", "video").put("url", u).put("qualities", itemQ)
                if (poster.isNotBlank()) item.put("cover", poster)
                mediaItems.put(item)
            }
            val page = parsed.optString("title", "抖音视频").replace(Regex("\\s*[-–]\\s*抖音\\s*$"), "")
            return JSONObject().apply {
                put("videoId", "")
                put("title", page)
                put("author", parsed.optString("author", ""))
                put("durationSec", 0)
                put("coverUrl", parsed.optString("coverUrl", "").ifEmpty { JSONObject.NULL })
                put("playUrl", videoUrls.first())
                put("qualities", mediaItems.optJSONObject(0)?.optJSONArray("qualities") ?: JSONArray())
                put("mediaItems", mediaItems)
                put("allowDownload", true)
                put("preventReason", JSONObject.NULL)
            }
        }
        return null
    }

    /** 输出结果是否为纯图文（没有任何视频条目）——用于判断是否需要桌面版重试拿实况/动图 */
    private fun isImageOnly(info: JSONObject): Boolean {
        val media = info.optJSONArray("mediaItems") ?: return false
        for (i in 0 until media.length()) {
            if (media.optJSONObject(i)?.optString("type") == "video") return false
        }
        return true
    }

    /**
     * 桌面版动图视频缺封面时（video 元素无 poster 属性），用移动版图集静态图按序补齐。
     * 图集动图与静态图一一对应，索引天然对齐；封面只影响网格预览与历史缩略图。
     */
    private fun mergeCoversFromFallback(info: JSONObject) {
        val media = info.optJSONArray("mediaItems") ?: return
        var missing = false
        for (i in 0 until media.length()) {
            val item = media.optJSONObject(i) ?: continue
            if (item.optString("type") == "video" && item.optString("cover", "").isBlank()) {
                missing = true
                break
            }
        }
        if (!missing) return
        val fallback = mobileFallbackInfo ?: return
        try {
            val fb = JSONObject(fallback).optJSONArray("mediaItems") ?: return
            val imageUrls = (0 until fb.length()).mapNotNull { fb.optJSONObject(it) }
                .filter { it.optString("type") == "image" }
                .map { it.optString("url") }
                .filter { it.isNotBlank() }
            if (imageUrls.isEmpty()) return
            var vi = 0
            for (i in 0 until media.length()) {
                val item = media.optJSONObject(i) ?: continue
                if (item.optString("type") == "video" && item.optString("cover", "").isBlank()) {
                    imageUrls.getOrNull(vi)?.let { item.put("cover", it) }
                    vi++
                }
            }
            Log.i(TAG, "用移动版图集静态图补齐动图封面（${minOf(vi, imageUrls.size)} 个）")
        } catch (_: Exception) {}
    }

    // ── 构建输出 JSON ───────────────────────────────────────────────

    private fun buildInfo(detail: JSONObject): JSONObject {
        Log.i(TAG, "aweme_detail 顶层字段: ${detail.keys().asSequence().toList().joinToString(",")}")
        val video = detail.optJSONObject("video") ?: JSONObject()
        val playAddr = video.optJSONObject("play_addr") ?: JSONObject()
        val urlList = playAddr.optJSONArray("url_list") ?: JSONArray()

        val mainUrl = if (urlList.length() > 0) {
            urlList.getString(0).replace("playwm", "play")
        } else ""

        val title = detail.optString("desc", "抖音视频")
        val author = detail.optJSONObject("author")?.optString("nickname", "") ?: ""
        val coverList = video.optJSONObject("cover")?.optJSONArray("url_list") ?: JSONArray()
        val coverUrl = if (coverList.length() > 0) coverList.getString(0) else ""
        Log.i(
            TAG,
            "aweme_detail: aweme_type=${detail.optString("aweme_type", "?")} " +
                "images=${detail.optJSONArray("images")?.length() ?: detail.optJSONObject("image_post_info")?.optJSONArray("images")?.length() ?: 0}",
        )
        val durationMs = detail.optLong("duration", 0L)
        val durationSec = (durationMs / 1000).toInt()
        val vc = detail.optJSONObject("video_control") ?: JSONObject()
        val allowDownload = vc.optBoolean("allow_download", true)
        val di = vc.optJSONObject("download_info") ?: JSONObject()
        val fi = di.optJSONObject("fail_info") ?: JSONObject()
        val preventReason = fi.optString("reason", "") ?: ""
        val hasImages = (detail.optJSONArray("images")?.length() ?: 0) > 0 ||
            (detail.optJSONObject("image_post_info")?.optJSONArray("images")?.length() ?: 0) > 0
        val qualities = if (hasImages) JSONArray() else buildQualities(video, mainUrl)
        val mediaItems = buildMediaItems(detail, video, mainUrl, qualities, coverUrl)

        return JSONObject().apply {
            put("videoId", detail.optString("aweme_id", ""))
            put("title", title)
            put("author", author)
            put("durationSec", durationSec)
            put("coverUrl", coverUrl)
            put("qualities", qualities)
            put("mediaItems", mediaItems)
            put("allowDownload", allowDownload)
            put("preventReason", if (preventReason.isNotEmpty()) preventReason else JSONObject.NULL)
        }
    }

    private fun buildQualities(video: JSONObject, mainUrl: String): JSONArray {
        val cands = LinkedHashMap<Int, String>()
        if (mainUrl.isNotEmpty()) {
            val mainRes = resolutionOfAddress(video.optJSONObject("play_addr"), mainUrl)
            cands.putIfAbsent(mainRes, mainUrl)
        }

        val bitRates = video.optJSONArray("bit_rate") ?: JSONArray()
        for (i in 0 until bitRates.length()) {
            val br = bitRates.optJSONObject(i) ?: continue
            val brList = br.optJSONObject("play_addr")?.optJSONArray("url_list") ?: continue
            if (brList.length() == 0) continue
            val addr = br.optJSONObject("play_addr") ?: JSONObject()
            val url = brList.getString(0).replace("playwm", "play")
            var res = resolutionOfAddress(addr, url)
            if (res <= 0) {
                val name = br.optString("gear_name", "")
                res = Regex("(?:^|_)(360|480|540|720|1080|1440|2160)(?:_|$)")
                    .find(name)?.groupValues?.get(1)?.toIntOrNull() ?: 0
            }
            if (res <= 0) continue
            cands.putIfAbsent(res, url)
        }

        if (cands.isEmpty()) {
            return if (mainUrl.isNotEmpty()) {
                JSONArray().put(JSONObject().put("label", "当前画质").put("url", mainUrl))
            } else JSONArray()
        }

        if (cands.containsKey(0) && cands.size > 1) {
            cands.remove(0)
        }

        val sorted = cands.keys.sortedDescending()
        val arr = JSONArray()
        for (res in sorted) {
            arr.put(JSONObject().put("label", "${res}p").put("url", cands[res]))
        }
        return arr
    }

    /**
     * 移动分享页通常只暴露当前 720p 地址，但 aweme 播放接口仍支持 ratio 档位。
     * 用 HEAD 比较真实 Content-Length，只保留实际返回不同文件的清晰度。
     */
    private fun finishWithQualityProbe(info: JSONObject) {
        val media = info.optJSONArray("mediaItems") ?: JSONArray()
        val first = media.optJSONObject(0)
        val url = first?.optString("url", "") ?: ""
        val current = info.optJSONArray("qualities") ?: JSONArray()
        if (
            first?.optString("type") != "video" ||
            current.length() > 1 ||
            !url.contains("aweme.snssdk.com/aweme/v1/play/") ||
            !url.contains("ratio=")
        ) {
            finish(info.toString())
            return
        }

        Thread {
            val variants = listOf(1080, 720, 540)
            val uniqueLengths = HashSet<Long>()
            val probed = JSONArray()
            for (resolution in variants) {
                val candidate = Regex("([?&]ratio=)[^&]+").replace(url) { match ->
                    "${match.groupValues[1]}${resolution}p"
                }
                var conn: HttpURLConnection? = null
                try {
                    conn = URL(candidate).openConnection() as HttpURLConnection
                    conn.requestMethod = "HEAD"
                    conn.instanceFollowRedirects = true
                    conn.setRequestProperty("User-Agent", MOBILE_UA)
                    conn.setRequestProperty("Referer", "https://www.douyin.com/")
                    conn.connectTimeout = 12000
                    conn.readTimeout = 12000
                    conn.connect()
                    val size = conn.contentLengthLong
                    if (conn.responseCode in 200..299 && size > 0 && uniqueLengths.add(size)) {
                        probed.put(
                            JSONObject().put("label", "${resolution}p").put("url", candidate)
                                .put("sizeBytes", size),
                        )
                    }
                } catch (e: Exception) {
                    Log.w(TAG, "探测 ${resolution}p 失败: ${e.message}")
                } finally {
                    try { conn?.disconnect() } catch (_: Exception) {}
                }
            }
            if (probed.length() > 0) {
                info.put("qualities", probed)
                first?.put("qualities", probed)
            }
            finish(info.toString())
        }.start()
    }

    private fun resolutionOfUrl(url: String): Int {
        val patterns = listOf(
            Regex("(?:definition|ratio)=(\\d{3,4})[pP]?"),
            Regex("[?&]quality=(\\d{3,4})[pP]?"),
        )
        for (pattern in patterns) {
            pattern.find(url)?.groupValues?.get(1)?.toIntOrNull()?.let { return it }
        }
        return 0
    }

    private fun resolutionOfAddress(address: JSONObject?, url: String): Int {
        val width = address?.optInt("width", 0) ?: 0
        val height = address?.optInt("height", 0) ?: 0
        val shortEdge = if (width > 0 && height > 0) minOf(width, height) else maxOf(width, height)
        return if (shortEdge > 0) shortEdge else resolutionOfUrl(url)
    }

    /** 统一输出视频、图集和图集中夹带的视频素材。coverUrl 为顶层封面（单视频时用） */
    private fun buildMediaItems(
        detail: JSONObject,
        video: JSONObject,
        mainUrl: String,
        qualities: JSONArray,
        coverUrl: String = "",
    ): JSONArray {
        val result = JSONArray()
        val images = detail.optJSONArray("images")
            ?: detail.optJSONObject("image_post_info")?.optJSONArray("images")
            ?: JSONArray()
        // 图文作品的顶层 video 常常只是背景音乐包装地址，不能当成视频素材。
        if (images.length() == 0 && mainUrl.isNotEmpty()) {
            val mainItem = JSONObject().put("type", "video").put("url", mainUrl)
                .put("qualities", qualities)
            if (coverUrl.isNotBlank()) mainItem.put("cover", coverUrl)
            result.put(mainItem)
        }
        for (i in 0 until images.length()) {
            val image = images.optJSONObject(i) ?: continue
            // 静态展示图：既做图片原图，也做同项动图/实况的封面
            val candidates = listOf(
                image.optJSONArray("url_list"),
                image.optJSONArray("download_url_list"),
                image.optJSONObject("display_image")?.optJSONArray("url_list"),
                image.optJSONObject("origin_image")?.optJSONArray("url_list"),
            )
            var imageUrl = ""
            for (urls in candidates) {
                if (urls != null && urls.length() > 0) {
                    imageUrl = urls.optString(0)
                    if (imageUrl.isNotEmpty()) break
                }
            }
            if (imageUrl.isEmpty()) imageUrl = image.optString("url", "")

            val nestedVideo = image.optJSONObject("video")
                ?: image.optJSONObject("clip_video")
                ?: image.optJSONObject("video_info")
                ?: image.optJSONObject("dynamic_video")
                ?: image.optJSONObject("image_video")
            if (nestedVideo != null) {
                val nestedUrl = videoUrlFrom(nestedVideo)
                if (nestedUrl.isNotEmpty()) {
                    val nestedQualities = buildQualities(nestedVideo, nestedUrl)
                    result.put(
                        JSONObject().put("type", "video").put("url", nestedUrl)
                            .put("cover", imageUrl)
                            .put("qualities", nestedQualities),
                    )
                    continue
                }
            }
            // 兜底：实况/动图的 play_addr 可能藏在任意嵌套层级
            // （如 video.dynamic_video.dynamic_video_list[*].play_addr），递归查找
            val liveUrl = findLiveVideoUrl(image)
            if (liveUrl.isNotEmpty()) {
                Log.i(TAG, "图集第 ${i + 1} 项为动图/实况，提取到视频地址: ${liveUrl.take(90)}")
                result.put(
                    JSONObject().put("type", "video").put("url", liveUrl)
                        .put("cover", imageUrl)
                        .put("qualities", JSONArray()),
                )
                continue
            }
            // 未能提取视频：确认一下图集 item 顶层有哪些字段（帮助排查新型动图结构）
            Log.i(TAG, "图集第 ${i + 1} 项未发现动图视频，字段: ${image.keys().asSequence().toList().joinToString(",")}")

            if (imageUrl.isNotEmpty()) {
                result.put(JSONObject().put("type", "image").put("url", imageUrl))
            }
        }
        return result
    }

    /**
     * 从视频对象提取可下载地址。兼容两种输入：
     * 1. 视频包装对象（video/clip_video，内含 play_addr）
     * 2. play_addr 地址对象本身（url_list / uri）
     * url_list 为空时用 uri（video_id）拼官方 play 接口直链（302 到 CDN）。
     */
    private fun videoUrlFrom(videoObj: JSONObject): String {
        val candidates = listOf(
            videoObj,
            videoObj.optJSONObject("play_addr"),
            videoObj.optJSONObject("play_addr_lowbr"),
            videoObj.optJSONObject("download_addr"),
        )
        for (addr in candidates) {
            if (addr == null) continue
            val urls = addr.optJSONArray("url_list") ?: JSONArray()
            for (j in 0 until urls.length()) {
                val u = urls.optString(j)
                if (u.isNotBlank()) return u.replace("playwm", "play")
            }
            val uri = addr.optString("uri")
            if (uri.length > 8) {
                return "https://www.iesdouyin.com/aweme/v1/play/?video_id=$uri&ratio=720p&line=0"
            }
        }
        return ""
    }

    /**
     * 在图集 item 内递归查找实况照片/动图的视频地址。
     * 抖音把动图视频放在 image 下的多层结构里（video / dynamic_video.dynamic_video_list[*]），
     * 各版本接口层级不稳定，只认「play_addr 类对象」本身：凡名字为 play_addr* / download_addr
     * 且带 url_list 或 uri 的对象都视为视频地址，避免漏抓。
     */
    private fun findLiveVideoUrl(obj: JSONObject, depth: Int = 0): String {
        if (depth > 8) return ""
        for (key in obj.keys()) {
            val child = obj.opt(key) ?: continue
            if (child !is JSONObject) continue
            if (key.startsWith("play_addr") || key == "download_addr") {
                videoUrlFrom(child).let { if (it.isNotEmpty()) return it }
            }
            findLiveVideoUrl(child, depth + 1).let { if (it.isNotEmpty()) return it }
        }
        return ""
    }

    companion object {
        private const val TAG = "DouyinWebEngine"
        private const val DESKTOP_UA =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
                "(KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36"
        const val MOBILE_UA =
            "Mozilla/5.0 (Linux; Android 13; Pixel 7) AppleWebKit/537.36 " +
                "(KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36"
        private const val MAX_ATTEMPTS = 1
        private const val MAX_REDIRECTS = 5

        /** JS：读取页面状态诊断（标题/body 长度/video 数） */
        private const val JS_DIAG = """
            (function(){
                try {
                    return {
                        title: (document.title || '').substring(0, 40),
                        bodyLen: document.body ? document.body.innerHTML.length : -1,
                        videoCnt: document.querySelectorAll('video').length
                    };
                } catch(e) { return {err: String(e && e.message || e)}; }
            })()
        """

        /** JS：从页面 DOM 和 JS 状态提取视频数据。
         *  抖音页面自己请求 detail 成功后会渲染 video 元素并存储状态。
         *  优先从全局状态找 aweme_detail JSON，其次用 video 元素地址兜底。 */
        private const val JS_EXTRACT = """
            (function(){
                var out = { videoSrc: '', title: '', author: '', coverUrl: '', detailJson: null, videoList: [], posterList: [] };
                try {
                    // 向上找 video 元素所在容器内的静态预览图（图集动图每格都带 img 预览）
                    function findPoster(el) {
                        var p = el;
                        for (var d = 0; d < 6 && p; d++) {
                            if (p.querySelector) {
                                var img = p.querySelector('img');
                                if (img && img.src && img.src.indexOf('http') === 0 && img.src.indexOf('douyinstatic') < 0) return img.src;
                            }
                            p = p.parentElement;
                        }
                        return '';
                    }
                    var v = document.querySelector('video');
                    if (v) {
                        out.videoSrc = v.currentSrc || v.src || '';
                        out.coverUrl = v.poster || findPoster(v);
                    }
                    // 桌面版实况/动图页面把动图视频渲染成 video 元素，收集全部地址与封面
                    var vids = document.querySelectorAll('video');
                    for (var vi = 0; vi < vids.length && vi < 12; vi++) {
                        var s = vids[vi].currentSrc || vids[vi].src || '';
                        if (s) { out.videoList.push(s); out.posterList.push(vids[vi].poster || findPoster(vids[vi])); }
                    }
                } catch(e) {}
                try { out.title = document.title || ''; } catch(e) {}
                // 从可能的全局状态对象中递归寻找 aweme_detail
                var candidates = [];
                try {
                    if (window.SSR_RENDER_DATA) candidates.push(window.SSR_RENDER_DATA);
                    if (window._ROUTER_DATA) candidates.push(window._ROUTER_DATA);
                    if (window.abTestData) candidates.push(window.abTestData);
                    if (window.EXPOSE_DATA) candidates.push(window.EXPOSE_DATA);
                    // React 页面把完整作品对象保存在 Fiber/props 中，DOM 只暴露当前播放档位。
                    var nodes = [document.getElementById('root'), document.querySelector('video')];
                    for (var ni = 0; ni < nodes.length; ni++) {
                        var node = nodes[ni];
                        if (!node) continue;
                        var keys = Object.getOwnPropertyNames(node);
                        for (var ki = 0; ki < keys.length; ki++) {
                            if (keys[ki].indexOf('__reactProps__') === 0 || keys[ki].indexOf('__reactFiber__') === 0) {
                                candidates.push(node[keys[ki]]);
                            }
                        }
                    }
                } catch(e) {}
                var seen = typeof WeakSet !== 'undefined' ? new WeakSet() : null;
                function findDetail(obj, depth) {
                    if (depth > 14 || obj === null || typeof obj !== 'object') return null;
                    try {
                        if (seen) {
                            if (seen.has(obj)) return null;
                            seen.add(obj);
                        }
                        if (obj.aweme_detail && typeof obj.aweme_detail === 'object') {
                            return JSON.stringify(obj.aweme_detail);
                        }
                        if (obj.aweme_id && obj.video && typeof obj.video === 'object') {
                            return JSON.stringify(obj);
                        }
                        if (Array.isArray(obj.item_list) && obj.item_list.length &&
                            (obj.item_list[0].video || obj.item_list[0].images || obj.item_list[0].image_post_info)) {
                            return JSON.stringify(obj.item_list[0]);
                        }
                        for (var k in obj) {
                            var r = findDetail(obj[k], depth + 1);
                            if (r) return r;
                        }
                    } catch(e) {}
                    return null;
                }
                for (var i = 0; i < candidates.length; i++) {
                    var d = findDetail(candidates[i], 0);
                    if (d) { out.detailJson = d; break; }
                }
                // 提取作者昵称（页面常见元素）
                try {
                    var authorEl = document.querySelector('[data-e2e="video-author-name"], [class*="author"][class*="name"], [class*="nickname"]');
                    if (authorEl) out.author = authorEl.innerText || '';
                } catch(e) {}
                return out;
            })()
        """
    }
}
