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
