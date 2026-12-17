package com.mediagrab.downloader.parser

import android.content.Context
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * 好看视频解析器（纯 OkHttp，免登录免 Cookie）。
 * 链路：haokan.baidu.com/v?vid={id} 页面 `window.__PRELOADED_STATE__.curVideoMeta`
 * → `clarityUrl[]` 多档（标清/高清/超清/蓝光1080P）。
 * 注意：作者在 `source_name`（不是 author.name）；`html5_playurl` 是百家号页面地址，不是视频直链。
 */
object HaokanParser {

    private const val TAG = "HaokanParser"
    private const val UA =
        "Mozilla/5.0 (Linux; Android 13; SM-G991B) AppleWebKit/537.36 " +
            "(KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36"
    private const val REFERER = "https://haokan.baidu.com/"

    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .build()
    private val noRedirectClient = client.newBuilder().followRedirects(false).build()

    fun isHaokanLink(url: String): Boolean =
        url.contains("haokan.baidu.com") || url.contains("mr.baidu.com/r/")

    fun extractVid(text: String): String? =
        Regex("[?&]vid=(\\d+)").find(text)?.groupValues?.get(1)
            ?: Regex("/v/(\\d+)").find(text)?.groupValues?.get(1)

    suspend fun parse(context: Context, link: String): ParseResult = withContext(Dispatchers.IO) {
        val url = cleanUrl(link.trim())
        val vid = extractVid(url) ?: resolveShortLink(url)
            ?: throw ParseException("未能从链接中提取好看视频 ID")
        val html = fetchPage("https://haokan.baidu.com/v?vid=$vid")
        val root = extractState(html) ?: throw ParseException("好看视频页面未返回数据（可能已删除）")
        val cur = root.optJSONObject("curVideoMeta")
            ?: root.optJSONObject("content")?.optJSONObject("curVideoMeta")
            ?: throw ParseException("好看视频页面未返回视频数据")
        val media = extractMedia(cur)
        if (media.variants.isEmpty()) throw ParseException("该好看视频未取到播放地址")
        val title = cur.optString("title").ifBlank { cur.optString("seo_title") }
            .ifBlank { "好看视频" }.take(60)
        val author = cur.optString("source_name")
            .ifBlank { cur.optJSONObject("author")?.optString("name").orEmpty() }
        val cover = media.covers.firstOrNull()
        ParseResult(
            tweetUrl = link,
            title = title,
            author = author.trim(),
            thumbnailUrl = cover,
            posterUrl = cover,
            durationMs = media.durationMs,
            variants = media.variants,
            photos = emptyList(),
            mediaId = "hk$vid",
            videoCovers = media.covers,
        )
    }

    internal data class HkMedia(
        val variants: List<VideoVariant>,
        val covers: List<String>,
        val durationMs: Long,
    )

    /** 短链 mr.baidu.com/r/{code} 302 → haokan.baidu.com/v?vid={id}（最多 4 跳）。 */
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
                extractVid(cur)?.let { return it }
            } catch (e: Exception) {
                Log.w(TAG, "短链解析失败：${e.message}")
                return null
            }
        }
        return null
    }

    /** 抠 `window.__PRELOADED_STATE__ = {...}`（括号配平，跳过字符串）。 */
    internal fun extractState(html: String): JSONObject? {        for (marker in listOf("window.__PRELOADED_STATE__", "window.__INITIAL_STATE__")) {
            val mi = html.indexOf(marker)
            if (mi < 0) continue
            val eq = html.indexOf('=', mi)
            if (eq < 0) continue
            val start = html.indexOf('{', eq)
            if (start < 0) continue
            val json = balancedObject(html, start) ?: continue
            runCatching { JSONObject(json) }.getOrNull()?.let { return it }
        }
        return null
    }

    internal fun extractMedia(cur: JSONObject): HkMedia {
        val variants = mutableListOf<VideoVariant>()
        val seen = HashSet<String>()
        cur.optJSONArray("clarityUrl")?.let { arr ->
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val u = httpsify(o.optString("url"))
                if (u.isBlank() || !seen.add(u)) continue
                val key = o.optString("key")
                val rank = o.optInt("rank", i)
                val label = when (key) {
                    "sd" -> "标清"
                    "hd" -> "高清"
                    "sc" -> "超清"
                    "1080p" -> "1080P"
                    else -> o.optString("title").ifBlank { key.ifBlank { "清晰度${i + 1}" } }
                }
                variants.add(VideoVariant(quality = label, bitrate = (rank + 1) * 10_000_000, url = u))
            }
        }
        if (variants.isEmpty()) {
            val playurl = httpsify(cur.optString("playurl").ifBlank { cur.optString("dash_url") })
            if (playurl.contains(".mp4")) {
                variants.add(VideoVariant(quality = "原画", bitrate = 10_000_000, url = playurl))
            }
        }
        val covers = mutableListOf<String>()
        httpsify(cur.optString("poster").ifBlank { cur.optString("cover") })
            .takeIf { it.isNotBlank() }?.let { covers.add(it) }
        val durationMs = cur.optLong("duration", 0L) * 1000L
        return HkMedia(variants.sortedByDescending { it.bitrate }, covers, durationMs)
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
            if (!resp.isSuccessful) throw ParseException("好看视频页面 HTTP ${resp.code}")
            resp.body?.string() ?: throw ParseException("好看视频页面返回空内容")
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
