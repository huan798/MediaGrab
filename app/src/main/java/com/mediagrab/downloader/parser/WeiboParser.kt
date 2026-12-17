package com.mediagrab.downloader.parser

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

        // 先按 URL 去重（同链多档名只保留先出现的），再按档名去重（保留先出现的 url），最后按清晰度分降序
        val seenUrl = HashSet<String>()
        val seenLabel = HashSet<String>()
        val scored = raw.filter { seenUrl.add(it.second) }
            .filter { seenLabel.add(it.first) }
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
        Regex("template=(\\d+)x(\\d+)").find(url)?.let {
            val w = it.groupValues[1].toIntOrNull() ?: 0
            val h = it.groupValues[2].toIntOrNull() ?: 0
            return minOf(w, h)
        }
        return when (label.uppercase()) {
            "HD" -> 600
            "SD" -> 300
            else -> 100
        }
    }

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
        val genText = client.newCall(genReq).execute().use { resp ->
            if (!resp.isSuccessful) throw ParseException("微博访客票据获取失败")
            resp.body?.string().orEmpty()
        }
        val start = genText.indexOf('{')
        val end = genText.lastIndexOf('}')
        if (start < 0 || end <= start) throw ParseException("微博访客票据获取失败")
        val genJson = genText.substring(start, end + 1)
        val data = runCatching { JSONObject(genJson).optJSONObject("data") }.getOrNull()
        val tid = data?.optString("tid").orEmpty()
        if (tid.isBlank()) throw ParseException("微博访客票据获取失败")

        val incUrl = "https://passport.weibo.com/visitor/visitor?a=incarnate&t=${URLEncoder.encode(tid, "UTF-8")}&w=2&c=095&gc=&cb=cross_domain&from=weibo&_rand=${Math.random()}"
        val incReq = Request.Builder().url(incUrl).header("User-Agent", UA)
            .header("Referer", "https://passport.weibo.com/visitor/visitor").build()
        var sub = data?.optString("sub").orEmpty()
        var subp = data?.optString("subp").orEmpty()
        client.newCall(incReq).execute().use { resp ->
            if (!resp.isSuccessful) throw ParseException("微博访客票据获取失败")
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

    private fun clearGuestCookie() {
        guestCookie = null
        guestCookieAt = 0L
    }

    private fun fetchComponentByFid(fid: String): JSONObject? {
        val page = "/tv/show/$fid"
        val oidJson = """{"Component_Play_Playinfo":{"oid":"$fid"}}"""
        fun call(cookie: String) = noRedirectClient.newCall(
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
            clearGuestCookie()
            resp = call(getGuestCookie())
            if (resp.code in 300..399) {
                resp.close()
                return null
            }
        }
        return resp.use {
            if (!it.isSuccessful) {
                clearGuestCookie()
                return null
            }
            val body = it.body?.string()
            val playinfo = body?.let { b ->
                runCatching { JSONObject(b) }.getOrNull()
                    ?.optJSONObject("data")?.optJSONObject("Component_Play_Playinfo")
            }
            if (playinfo == null || playinfo.optString("mid").isBlank()) {
                clearGuestCookie()
                return null
            }
            playinfo
        }
    }

    private fun cleanUrl(link: String): String {
        val m = Regex("https?://[^\\s\\u4e00-\\u9fff]+").find(link)
        return m?.value ?: link
    }
}
