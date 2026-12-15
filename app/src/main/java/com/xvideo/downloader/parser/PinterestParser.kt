package com.xvideo.downloader.parser

import android.content.Context
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URI
import java.net.URLEncoder
import java.net.URL
import java.util.concurrent.TimeUnit

/**
 * Pinterest 解析器（纯 OkHttp，无 WebView，免登录免 Cookie）。
 *
 * 主链路（gallery-dl / govd / pinterest-downloader 多项目同构）：
 * 1. pin.it 短链 → api.pinterest.com/url_shortener/<code>/redirect/ 302 拿真实 pin 地址
 * 2. 访问 pinterest.com 首页取匿名 Cookie（csrftoken + _pinterest_sess）
 * 3. PinResource API（field_set_key=detailed）拿完整 pin 数据：
 *    - 图片 pin：images.orig.url（i.pinimg.com/originals 原图，无 Referer 防盗链）
 *    - 视频：顶层 videos.video_list 或 story_pin_data.pages[].blocks[].video.video_list
 *      （Idea Pin 视频埋在 blocks 里，顶层 videos 常为空——实测 V_EXP7 即 720p 渐进式 MP4）
 * 4. 仅 HLS 的 pin：按 CDN 平行路径规则探测 MP4（/videos/hls/ ↔ /videos/720p/）
 *
 * 已知限制：免登录仅覆盖公开 pin（私密板无解）；机房 IP 拿不到完整数据（家宽/代理无影响）。
 */
object PinterestParser {

    private const val TAG = "PinterestParser"
    private const val UA =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
            "(KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36"
    private const val APP_VERSION = "e0b9130"

    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .build()

    private val PIN_ID_REGEX = Regex("\\d{8,}")
    private val PWS_DATA_REGEX =
        Regex("<script id=\"__PWS_DATA__\"[^>]*>(.*?)</script>", RegexOption.DOT_MATCHES_ALL)

    fun isPinterestLink(url: String): Boolean =
        url.contains("pinterest.") || Regex("pin\\.it/").containsMatchIn(url)

    /** 从链接或分享文本提取数字 Pin ID（slug 形如 /pin/bird-lover--1145110643587112231/ 取末段长数字） */
    fun extractPinId(text: String): String? {
        val seg = text.substringAfter("/pin/", "").substringBefore("?").substringBefore("#")
        if (seg.isNotEmpty()) {
            PIN_ID_REGEX.findAll(seg).lastOrNull()?.value?.let { return it }
        }
        return PIN_ID_REGEX.findAll(text).map { it.value }.lastOrNull()
    }

    suspend fun parse(context: Context, link: String): ParseResult = withContext(Dispatchers.IO) {
        val url = cleanUrl(link.trim())
        val resolved = resolveShortLink(url)
        val pinId = extractPinId(resolved)
            ?: throw ParseException("未能从链接中提取 Pin ID（仅支持单条 pin 链接）")

        val pin = try {
            fetchViaApi(pinId)
        } catch (e: Exception) {
            // 明确的服务端结论（pin 已删除等）直接告知，不做页面兜底
            if (e is ParseException && e.message?.contains("不存在或已删除") == true) throw e
            Log.w(TAG, "API 链路失败，回退页面解析：${e.message}")
            fetchViaPage(pinId)
                ?: throw ParseException(
                    if (e is ParseException) e.message ?: "未获取到 pin 内容" else "未获取到 pin 内容（网络异常或地区限制）",
                )
        }

        val title = (pin.optString("title").ifBlank {
            pin.optString("grid_title").ifBlank { pin.optString("seo_title").ifBlank { pin.optString("description") } }
        }).take(60).ifBlank { "Pinterest Pin" }
        val author = pin.optJSONObject("pinner")?.optString("username").orEmpty()
            .ifBlank { pin.optJSONObject("board")?.optString("name").orEmpty() }

        val photos = mutableListOf<PhotoItem>()
        val variants = mutableListOf<VideoVariant>()
        val covers = mutableListOf<String>()
        var durationMs = 0L

        // 1) 普通图片 pin：images.orig 原图
        pin.optJSONObject("images")?.optJSONObject("orig")?.let { orig ->
            addPhoto(photos, orig.optString("url"), orig.optInt("width", 0), orig.optInt("height", 0))
        }

        // 2) 视频：顶层 videos.video_list（渐进式 MP4 优先）
        durationMs = collectVideoVariants(pin.optJSONObject("videos"), variants, covers)

        // 3) Idea Pin：story_pin_data.pages[].blocks[]（图片页 + 视频页）
        pin.optJSONObject("story_pin_data")?.optJSONArray("pages")?.let { pages ->
            for (pi in 0 until pages.length()) {
                val page = pages.optJSONObject(pi) ?: continue
                page.optJSONObject("image")?.optJSONObject("images")?.let { imgs ->
                    val orig = imgs.optJSONObject("originals") ?: imgs.optJSONObject("736x")
                    orig?.let { addPhoto(photos, it.optString("url"), it.optInt("width", 0), it.optInt("height", 0)) }
                }
                page.optJSONArray("blocks")?.let { blocks ->
                    for (bi in 0 until blocks.length()) {
                        val block = blocks.optJSONObject(bi) ?: continue
                        val d = collectVideoVariants(block.optJSONObject("video"), variants, covers)
                        if (durationMs == 0L) durationMs = d
                        // 图片型 story block（block_type=2）：图片在 block.image.images
                        block.optJSONObject("image")?.optJSONObject("images")?.let { imgs ->
                            val orig = imgs.optJSONObject("originals") ?: imgs.optJSONObject("736x")
                            orig?.let { addPhoto(photos, it.optString("url"), it.optInt("width", 0), it.optInt("height", 0)) }
                        }
                    }
                }
            }
        }

        if (variants.isEmpty() && photos.isEmpty()) {
            throw ParseException("该 Pin 未包含可下载的图片或视频")
        }

        // 图片 URL 修复：originals .jpg 403 时（真实文件可能是 png/gif/webp）逐候选探测
        photos.forEachIndexed { i, p -> photos[i] = p.copy(url = fixImageUrl(p.url)) }

        val thumb = photos.firstOrNull()?.url
            ?: covers.firstOrNull()

        ParseResult(
            tweetUrl = link,
            title = title,
            author = author,
            thumbnailUrl = thumb,
            posterUrl = thumb,
            durationMs = durationMs,
            variants = variants,
            photos = photos,
            mediaId = "pin$pinId",
            videoCovers = covers,
        )
    }

    // ── 媒体收集 ────────────────────────────────────────────────

    private fun addPhoto(photos: MutableList<PhotoItem>, url: String, w: Int, h: Int) {
        if (url.isBlank() || photos.any { it.url == url }) return
        photos.add(PhotoItem(url, w, h))
    }

    /**
     * 图片 URL 修复（Pinterest CDN 已知行为，PinCrate/gallery-dl 同款结论）：
     * originals 直链 403 通常意味着扩展名与真实格式不符（接口下发 .jpg 实际是 .png/.gif/.webp），
     * 其次可能是该图没有 originals 原档 → 降档 736x/1200x。
     * 逐候选 Range 探测，返回第一个可用的 URL；全部失败则原样返回（交给下载层报错）。
     */
    private val imgUrlFixCache = HashMap<String, String>()

    private fun fixImageUrl(url: String): String {
        imgUrlFixCache[url]?.let { return it }
        val fixed = probeImageUrl(url) ?: url
        imgUrlFixCache[url] = fixed
        return fixed
    }

    private fun probeImageUrl(url: String): String? {
        val candidates = mutableListOf(url)
        val dotIdx = url.lastIndexOf('.')
        if (dotIdx > 0) {
            val base = url.substring(0, dotIdx)
            for (ext in listOf("png", "gif", "webp")) candidates.add("$base.$ext")
        }
        // 路径降档：originals → 736x → 1200x（保留原扩展名）
        val seg = Regex("/(originals|736x|1200x|564x|474x)/")
        for (dir in listOf("/736x/", "/1200x/")) {
            val down = seg.replace(url, dir)
            if (down != url && down !in candidates) candidates.add(down)
        }
        return candidates.firstOrNull { httpOk(it) }
    }

    /** Range 探测 URL 是否可用（非 403 即视为存在；连接立即关闭不消耗流量） */
    private fun httpOk(url: String): Boolean = try {
        val req = Request.Builder().url(url).header("User-Agent", UA)
            .header("Range", "bytes=0-99").build()
        client.newCall(req).execute().use { resp -> resp.code != 403 && resp.code < 400 }
    } catch (e: Exception) {
        false
    }

    /**
     * 从 video_list 质量码 map 选渐进式 MP4：
     * 实测 V_EXP7 = /720p/ 全片 MP4，V_EXP3~6 = expMp4 短变体（非全片），
     * 故按「路径含 720p/1080p 或键名 V_720P/V_1080P/V_EXP7」优先取一档。
     * 纯 HLS 时按 CDN 平行路径探测（/videos/hls/ ↔ /videos/<q>/）。
     * 返回时长（秒）。
     */
    private fun collectVideoVariants(
        videos: JSONObject?,
        variants: MutableList<VideoVariant>,
        covers: MutableList<String>,
    ): Long {
        if (videos == null) return 0L
        val list = videos.optJSONObject("video_list") ?: return 0L
        val entries = mutableListOf<Pair<String, JSONObject>>()
        val keys = list.keys()
        while (keys.hasNext()) {
            val k = keys.next()
            val v = list.optJSONObject(k) ?: continue
            if (v.optString("url").isNotBlank()) entries.add(k to v)
        }
        if (entries.isEmpty()) return 0L

        val mp4s = entries.filter { (_, v) ->
            val u = v.optString("url")
            !u.contains(".m3u8") && !u.contains("/hls/")
        }.sortedByDescending { (k, v) -> mp4Score(k, v.optString("url")) }

        if (mp4s.isNotEmpty()) {
            val (k, v) = mp4s.first()
            val w = v.optInt("width", 0)
            val h = v.optInt("height", 0)
            variants.add(
                VideoVariant(
                    // 竖屏（h>w）时 h 非标准画质档（如 640x1138），用分辨率字符串更诚实
                    quality = when (h) {
                        2160 -> "4K"
                        1440 -> "2K"
                        1080 -> "1080P"
                        720 -> "720P"
                        480 -> "480P"
                        else -> if (h > 0 && w > 0) "${w}×${h}" else "原画"
                    },
                    bitrate = (h.takeIf { it > 0 } ?: 720) * 10_000,
                    url = v.optString("url"),
                ),
            )
            covers.add(v.optString("thumbnail").takeIf { it.isNotBlank() } ?: v.optString("url"))
            return v.optLong("duration", 0L)
        }

        // 仅 HLS：平行路径探测
        val hls = entries.firstOrNull { (_, v) -> v.optString("url").contains(".m3u8") } ?: return 0L
        val m3u8 = hls.second.optString("url")
        val h = hls.second.optInt("height", 0)
        for (quality in listOf("1080p", "720p", "480p")) {
            val mp4Url = m3u8.replace("/hls/", "/$quality/").replace(".m3u8", ".mp4")
            if (probePlayable(mp4Url)) {
                variants.add(VideoVariant(quality = "${h}P", bitrate = h * 10_000, url = mp4Url))
                covers.add(hls.second.optString("thumbnail").takeIf { it.isNotBlank() } ?: mp4Url)
                return hls.second.optLong("duration", 0L)
            }
        }
        Log.w(TAG, "HLS 平行路径探测失败：$m3u8")
        return 0L
    }

    /** MP4 档位评分：全片档（720p/1080p 路径或 V_720P/V_1080P/V_EXP7 键）优先，其次按分辨率 */
    private fun mp4Score(key: String, url: String): Int {
        val fullQuality = url.contains("/720p/") || url.contains("/1080p/") ||
            key in setOf("V_720P", "V_1080P", "V_EXP7")
        return (if (fullQuality) 10_000 else 0) + key.length
    }

    /** 单字节 Range 探测 MP4 平行路径是否真实存在 */
    private fun probePlayable(url: String): Boolean = try {
        val req = Request.Builder().url(url).header("User-Agent", UA)
            .header("Range", "bytes=0-99").build()
        client.newCall(req).execute().use { resp ->
            (resp.code == 206 || resp.code == 200) &&
                resp.header("Content-Type")?.contains("video") == true
        }
    } catch (e: Exception) {
        Log.d(TAG, "探测失败 $url: ${e.message}")
        false
    }

    // ── 数据获取：API 主链路 + 页面兜底 ─────────────────────────

    /**
     * PinResource API（gallery-dl 同款）：
     * 先访问首页拿匿名 Cookie（csrftoken 等），再带全套头调 resource 接口。
     * 实测无 Referer/PWS-Handler 头会 403 "Invalid Resource Request"。
     */
    private fun fetchViaApi(pinId: String): JSONObject {
        val cookies = bootstrapCookies()
        val csrf = Regex("csrftoken=([^;]+)").find(cookies)?.groupValues?.get(1) ?: ""
        val data = URLEncoder.encode(
            """{"options":{"id":"$pinId","field_set_key":"detailed","fetch_visual_search_objects":false},"context":{}}""",
            "UTF-8",
        )
        val sourceUrl = URLEncoder.encode("/pin/$pinId/", "UTF-8")
        val req = Request.Builder()
            .url("https://www.pinterest.com/resource/PinResource/get/?source_url=$sourceUrl&data=$data")
            .header("User-Agent", UA)
            .header("Referer", "https://www.pinterest.com/pin/$pinId/")
            .header("X-Requested-With", "XMLHttpRequest")
            .header("X-APP-VERSION", APP_VERSION)
            .header("X-Pinterest-Source-Url", "/pin/$pinId/")
            .header("X-Pinterest-PWS-Handler", "www/pin/$pinId.js")
            .header("Accept", "application/json, text/javascript, */*, q=0.01")
            .header("X-CSRFToken", csrf)
            .header("Cookie", cookies)
            .build()
        val body = client.newCall(req).execute().use { resp ->
            if (resp.code == 404) throw ParseException("Pin 不存在或已删除")
            if (!resp.isSuccessful) throw ParseException("PinResource HTTP ${resp.code}")
            resp.body?.string() ?: throw ParseException("PinResource 返回空内容")
        }
        val root = JSONObject(body)
        val rr = root.optJSONObject("resource_response")
        rr?.optJSONObject("error")?.let { err ->
            if (err.optInt("api_error_code", 0) == 50 || err.optString("message") == "Pin not found.") {
                throw ParseException("Pin 不存在或已删除")
            }
            throw ParseException("Pinterest 接口错误：${err.optString("message")}")
        }
        if (root.optInt("code", -1) != 0 && rr == null) {
            throw ParseException("PinResource 返回异常：${root.optString("message")}")
        }
        val data0 = rr?.optJSONObject("data")
            ?: throw ParseException("PinResource 无 data")
        if (!hasMediaFeature(data0) && data0.optString("id") != pinId) {
            throw ParseException("PinResource 数据不完整")
        }
        return data0
    }

    /** 访问 pinterest.com 首页收集匿名 Cookie（name=value 拼接，供 API 请求使用） */
    private fun bootstrapCookies(): String = try {
        val req = Request.Builder().url("https://www.pinterest.com/")
            .header("User-Agent", UA).build()
        client.newCall(req).execute().use { resp ->
            resp.headers("Set-Cookie")
                .mapNotNull { c ->
                    val pair = c.split(";").firstOrNull()?.trim() ?: return@mapNotNull null
                    if (pair.contains("=")) pair else null
                }
                .distinct()
                .joinToString("; ")
        }
    } catch (e: Exception) {
        Log.w(TAG, "Cookie 引导失败：${e.message}")
        ""
    }

    /** 页面兜底：抓 pin 页解析 __PWS_DATA__（部分页面会把数据内嵌） */
    private fun fetchViaPage(pinId: String): JSONObject? {
        val html = fetchPage("https://www.pinterest.com/pin/$pinId/")
        val pws = PWS_DATA_REGEX.find(html)?.groupValues?.get(1) ?: return null
        val root = try { JSONObject(pws) } catch (e: Exception) { return null }
        return findPinObject(root, pinId)
    }

    private fun fetchPage(url: String): String {
        val req = Request.Builder().url(url).header("User-Agent", UA)
            .header("Accept", "text/html,application/xhtml+xml").build()
        return client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) throw ParseException("Pin 页面返回 HTTP ${resp.code}")
            resp.body?.string() ?: throw ParseException("页面返回空内容")
        }
    }

    // ── 短链与 URL 处理 ─────────────────────────────────────────

    /**
     * pin.it 短链解析：GET api.pinterest.com/url_shortener/<code>/redirect/ 读 Location
     * （gallery-dl 同款）；失败则逐跳跟随原链接 302。其余链接原样返回。
     */
    private fun resolveShortLink(url: String): String {
        val m = Regex("https?://pin\\.[a-z.]+/([A-Za-z0-9]+)").find(url) ?: return url
        val code = m.groupValues[1]
        try {
            val api = "https://api.pinterest.com/url_shortener/$code/redirect/"
            val conn = URL(api).openConnection() as HttpURLConnection
            conn.requestMethod = "GET"
            conn.instanceFollowRedirects = false
            conn.setRequestProperty("User-Agent", UA)
            conn.connectTimeout = 15_000
            conn.readTimeout = 15_000
            conn.connect()
            val loc = conn.getHeaderField("Location")
            conn.disconnect()
            if (!loc.isNullOrBlank()) return loc
        } catch (e: Exception) {
            Log.w(TAG, "短链 API 失败，改为跟随 302：${e.message}")
        }
        return try {
            var cur = url
            var hops = 0
            while (hops < 4) {
                val conn = URL(cur).openConnection() as HttpURLConnection
                conn.requestMethod = "GET"
                conn.instanceFollowRedirects = false
                conn.setRequestProperty("User-Agent", UA)
                conn.connectTimeout = 15_000
                conn.readTimeout = 15_000
                conn.connect()
                val code = conn.responseCode
                if (code in 300..399) {
                    val loc = conn.getHeaderField("Location")
                    conn.disconnect()
                    if (loc.isNullOrBlank()) break
                    cur = if (loc.startsWith("http")) loc
                    else URI(cur).resolve(loc).toString()
                    hops++
                    continue
                }
                conn.disconnect()
                break
            }
            cur
        } catch (_: Exception) {
            url
        }
    }

    /** 分享文本里抠 URL（忽略中文口令部分） */
    private fun cleanUrl(link: String): String {
        val m = Regex("https?://[^\\s\\u4e00-\\u9fff]+").find(link)
        return m?.value ?: link
    }

    // ── 页面 JSON 递归定位（页面兜底链路用） ─────────────────────

    private fun hasMediaFeature(o: JSONObject): Boolean =
        o.optJSONObject("images")?.optJSONObject("orig") != null ||
            o.optJSONObject("videos")?.optJSONObject("video_list") != null ||
            o.optJSONObject("story_pin_data") != null

    private fun findPinObject(root: JSONObject, pinId: String): JSONObject? {
        val direct = root.optJSONObject("props")
            ?.optJSONObject("initialReduxState")
            ?.optJSONObject("pins")
        if (direct != null) {
            direct.optJSONObject(pinId)?.let { return it }
            val keys = direct.keys()
            while (keys.hasNext()) {
                val v = direct.optJSONObject(keys.next()) ?: continue
                if (v.optString("id") == pinId) return v
            }
            val k2 = direct.keys()
            while (k2.hasNext()) {
                val v = direct.optJSONObject(k2.next()) ?: continue
                if (hasMediaFeature(v)) return v
            }
        }
        return scanTree(root, pinId, depth = 0)
    }

    private fun scanTree(o: Any?, pinId: String, depth: Int): JSONObject? {
        if (depth > 12) return null
        when (o) {
            is JSONObject -> {
                if (o.optString("id") == pinId && hasMediaFeature(o)) return o
                val keys = o.keys()
                while (keys.hasNext()) {
                    val v = o.opt(keys.next())
                    scanTree(v, pinId, depth + 1)?.let { return it }
                }
            }
            is JSONArray -> {
                for (i in 0 until o.length()) {
                    scanTree(o.opt(i), pinId, depth + 1)?.let { return it }
                }
            }
        }
        return null
    }
}
