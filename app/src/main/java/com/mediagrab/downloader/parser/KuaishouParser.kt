package com.mediagrab.downloader.parser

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
