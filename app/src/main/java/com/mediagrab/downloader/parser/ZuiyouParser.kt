package com.mediagrab.downloader.parser

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * 最右解析器（纯 OkHttp，免登录免 Cookie）。
 * 链路：share.izuiyou.com/hybrid/share/post?pid={id} 页面
 * `window.APP_INITIAL_STATE` → `sharePost.postDetail.post`。
 * - 图片帖：`imgs[].urls.origin.urls[0]`（http 升 https）
 * - 视频帖：`videos{id: {dur(秒), url}}`，对应 `imgs[].video == 1` 的图是封面不是图片
 * - 帖子不存在：`sharePost.postFailure` 有 ret/msg
 */
object ZuiyouParser {

    private const val UA =
        "Mozilla/5.0 (Linux; Android 13; SM-G991B) AppleWebKit/537.36 " +
            "(KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36"
    private const val REFERER = "https://www.izuiyou.com/"

    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .build()
    private val noRedirectClient = client.newBuilder().followRedirects(false).build()

    fun isZuiyouLink(url: String): Boolean =
        url.contains("izuiyou.com") || url.contains("xiaochuankeji.cn") || url.contains("zuiyou.com")

    fun extractPostId(text: String): String? =
        Regex("(?:/detail/|/post/)(\\d+)").find(text)?.groupValues?.get(1)
            ?: Regex("[?&]pid=(\\d+)").find(text)?.groupValues?.get(1)

    suspend fun parse(context: Context, link: String): ParseResult = withContext(Dispatchers.IO) {
        val url = cleanUrl(link.trim())
        val pid = extractPostId(url) ?: resolveShortLink(url)
            ?: throw ParseException("未能从链接中提取最右帖子 ID")
        val html = fetchPage("https://share.izuiyou.com/hybrid/share/post?pid=$pid")
        val res = extractPost(html)
        val post = res.post ?: throw ParseException(res.error)
        val media = extractMedia(post)
        if (media.variants.isEmpty() && media.photos.isEmpty()) {
            throw ParseException("该最右帖子为纯文字内容，没有可下载的视频或图片")
        }
        val content = post.optString("content").trim()
        val author = post.optJSONObject("member")?.optString("name").orEmpty().trim()
        val cover = media.covers.firstOrNull()
        ParseResult(
            tweetUrl = link,
            title = content.ifBlank { "最右" }.take(60),
            author = author,
            thumbnailUrl = cover,
            posterUrl = cover,
            durationMs = media.durationMs,
            variants = media.variants,
            photos = media.photos,
            mediaId = "zy$pid",
            videoCovers = if (media.variants.isNotEmpty()) media.covers else emptyList(),
        )
    }

    /** 短链 s.izuiyou.com/s/{code} 307 → share.xiaochuankeji.cn/hybrid/share/post?pid={id}（最多 4 跳）。 */
    private fun resolveShortLink(url: String): String? {
        var cur = url
        repeat(4) {
            try {
                val req = Request.Builder().url(cur)
                    .header("User-Agent", UA)
                    .build()
                noRedirectClient.newCall(req).execute().use { resp ->
                    val loc = resp.header("Location") ?: return null
                    cur = if (loc.startsWith("http")) loc else java.net.URI(cur).resolve(loc).toString()
                }
                extractPostId(cur)?.let { return it }
            } catch (e: Exception) {
                return null
            }
        }
        return null
    }

    internal data class ZyPostResult(val post: JSONObject?, val error: String)

    internal data class ZyMedia(
        val variants: List<VideoVariant>,
        val photos: List<PhotoItem>,
        val covers: List<String>,
        val durationMs: Long,
    )

    /** 抠 `window.APP_INITIAL_STATE = {...}`（括号配平，跳过字符串）。 */
    internal fun extractState(html: String): JSONObject? {
        val mi = html.indexOf("window.APP_INITIAL_STATE")
        if (mi < 0) return null
        val eq = html.indexOf('=', mi)
        if (eq < 0) return null
        val start = html.indexOf('{', eq)
        if (start < 0) return null
        val json = balancedObject(html, start) ?: return null
        return runCatching { JSONObject(json) }.getOrNull()
    }

    internal fun extractPost(html: String): ZyPostResult {
        val state = extractState(html) ?: return ZyPostResult(null, "最右页面未返回数据（可能已删除）")
        val sp = state.optJSONObject("sharePost") ?: return ZyPostResult(null, "最右页面未返回帖子数据")
        val failure = sp.optJSONObject("postFailure")
        if (failure != null && failure.optInt("ret", 0) != 0) {
            return ZyPostResult(null, failure.optString("msg").ifBlank { "最右帖子不存在或已删除" })
        }
        val post = sp.optJSONObject("postDetail")?.optJSONObject("post")
        if (post == null || post.length() == 0) {
            val msg = failure?.optString("msg").orEmpty()
            return ZyPostResult(null, msg.ifBlank { "最右帖子不存在或已删除" })
        }
        return ZyPostResult(post, "")
    }

    internal fun extractMedia(post: JSONObject): ZyMedia {
        val variants = mutableListOf<VideoVariant>()
        val covers = mutableListOf<String>()
        val photos = mutableListOf<PhotoItem>()
        val imgs = post.optJSONArray("imgs")
        val videos = post.optJSONObject("videos")

        var durationMs = 0L
        if (videos != null && videos.length() > 0) {
            val keys = videos.keys()
            var idx = 0
            while (keys.hasNext()) {
                val key = keys.next()
                val v = videos.optJSONObject(key) ?: continue
                val u = httpsify(v.optString("url"))
                if (u.isBlank()) continue
                val dur = v.optLong("dur", 0L)
                if (durationMs == 0L && dur > 0) durationMs = dur * 1000L
                variants.add(VideoVariant(quality = "原画", bitrate = 10_000_000, url = u, group = idx))
                findImgUrl(imgs, key)?.let { covers.add(it) }
                idx++
            }
        }
        if (imgs != null) {
            for (i in 0 until imgs.length()) {
                val img = imgs.optJSONObject(i) ?: continue
                val u = imgUrl(img) ?: continue
                val isVideoCover = img.optInt("video", 0) != 0
                if (variants.isNotEmpty()) {
                    if (covers.none { it == u }) covers.add(u)
                } else if (!isVideoCover) {
                    photos.add(PhotoItem(u, img.optInt("w", 0), img.optInt("h", 0)))
                } else if (covers.none { it == u }) {
                    covers.add(u)
                }
            }
        }
        if (covers.isEmpty() && photos.isNotEmpty()) covers.add(photos[0].url)
        return ZyMedia(variants, photos, covers, durationMs)
    }

    private fun findImgUrl(imgs: org.json.JSONArray?, id: String): String? {
        if (imgs == null) return null
        for (i in 0 until imgs.length()) {
            val img = imgs.optJSONObject(i) ?: continue
            if (img.optString("id") == id) return imgUrl(img)
        }
        return null
    }

    private fun imgUrl(img: JSONObject): String? {
        val urls = img.optJSONObject("urls") ?: return null
        val raw = urls.optJSONObject("origin")?.optJSONArray("urls")?.optString(0)
            ?.takeIf { it.isNotBlank() }
            ?: urls.optJSONObject("540")?.optJSONArray("urls")?.optString(0)?.takeIf { it.isNotBlank() }
            ?: urls.optJSONObject("360")?.optJSONArray("urls")?.optString(0)?.takeIf { it.isNotBlank() }
            ?: return null
        return httpsify(raw)
    }

    private fun balancedObject(s: String, start: Int): String? {
        var depth = 0
        var inStr = false
        var esc = false
        for (i in start until s.length) {
            val c = s[i]
            if (esc) { esc = false; continue }
            if (c == '\\') { esc = true; continue }
            if (c == '"') { inStr = !inStr; continue }
            if (inStr) continue
            if (c == '{') depth++
            else if (c == '}') {
                depth--
                if (depth == 0) return s.substring(start, i + 1)
            }
        }
        return null
    }

    private fun fetchPage(url: String): String {
        val req = Request.Builder().url(url)
            .header("User-Agent", UA)
            .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
            .header("Accept-Language", "zh-CN,zh;q=0.9")
            .header("Referer", REFERER)
            .build()
        return client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) throw ParseException("最右页面 HTTP ${resp.code}")
            resp.body?.string() ?: throw ParseException("最右页面返回空内容")
        }
    }

    private fun httpsify(url: String): String {
        val u = url.trim()
        return when {
            u.startsWith("//") -> "https:$u"
            u.startsWith("http://") -> "https://" + u.removePrefix("http://")
            else -> u
        }
    }

    private fun cleanUrl(link: String): String {
        val m = Regex("https?://[^\\s\\u4e00-\\u9fff]+").find(link)
        return m?.value ?: link
    }
}
