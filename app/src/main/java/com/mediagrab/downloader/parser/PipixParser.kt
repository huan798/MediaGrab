package com.mediagrab.downloader.parser

import android.content.Context
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.net.URLDecoder
import java.util.concurrent.TimeUnit

/**
 * 皮皮虾解析器（纯 OkHttp，免登录免 Cookie）。
 * 链接：h5.pipix.com/s/{code} 短链 302 → /item/{id}；完整链接 /item/{id} 或 /ppx/item/{id}。
 * 数据：h5.pipix.com/ppx/item/{id}  SSR 页面 `<script id="RENDER_DATA">`（URL 编码 JSON）
 * → ppxItemDetail.item（video.video_download / content / author / cover）。
 */
object PipixParser {

    private const val TAG = "PipixParser"
    private const val UA =
        "Mozilla/5.0 (Linux; Android 13; SM-G991B) AppleWebKit/537.36 " +
            "(KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36"
    private const val REFERER = "https://h5.pipix.com/"

    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .build()
    private val noRedirectClient = client.newBuilder().followRedirects(false).build()

    fun isPipixLink(url: String): Boolean =
        url.contains("pipix.com") || url.contains("pipixia.com") || url.contains("hulushequ.com")

    fun extractItemId(text: String): String? =
        Regex("/ppx/item/(\\d+)").find(text)?.groupValues?.get(1)
            ?: Regex("/item/(\\d+)").find(text)?.groupValues?.get(1)

    suspend fun parse(context: Context, link: String): ParseResult = withContext(Dispatchers.IO) {
        val url = cleanUrl(link.trim())
        val itemId = extractItemId(url) ?: resolveShortLink(url)
            ?: throw ParseException("未能从链接中提取皮皮虾作品 ID")
        val html = fetchPage("https://h5.pipix.com/ppx/item/$itemId")
        val root = extractRenderData(html)
            ?: throw ParseException("皮皮虾页面未返回作品数据（可能已删除）")
        val item = root.optJSONObject("ppxItemDetail")?.optJSONObject("item")
            ?: throw ParseException("皮皮虾页面未返回作品数据（可能已删除）")
        val media = extractMedia(item)
        if (media.variants.isEmpty() && media.photos.isEmpty()) {
            throw ParseException("该皮皮虾作品不包含可下载的视频或图片")
        }
        val title = item.optString("content").trim()
            .ifBlank { item.optJSONObject("share")?.optString("title").orEmpty() }
            .ifBlank { "皮皮虾" }.take(60)
        val author = item.optJSONObject("author")?.optString("name").orEmpty().trim()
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
            mediaId = "ppx$itemId",
            videoCovers = if (media.variants.isNotEmpty()) media.covers else emptyList(),
        )
    }

    internal data class PxMedia(
        val variants: List<VideoVariant>,
        val photos: List<PhotoItem>,
        val covers: List<String>,
        val durationMs: Long,
    )

    /** 从 RENDER_DATA（URL 编码 JSON）里取 ppxItemDetail.item 媒体。 */
    internal fun extractMediaFromRender(root: JSONObject): PxMedia? =
        root.optJSONObject("ppxItemDetail")?.optJSONObject("item")?.let { extractMedia(it) }

    internal fun extractMedia(item: JSONObject): PxMedia {
        val variants = mutableListOf<VideoVariant>()
        val seen = HashSet<String>()
        var durationMs = 0L
        val video = item.optJSONObject("video")
        if (video != null) {
            val dur = video.optDouble("duration", 0.0)
            if (dur > 0) durationMs = (dur * 1000).toLong()
            val fallbackW = video.optInt("video_width", 0)
            val fallbackH = video.optInt("video_height", 0)
            for (key in listOf("video_high", "video_mid", "video_low", "video_download", "video_fallback")) {
                val v = video.optJSONObject(key) ?: continue
                val u = httpsify(v.optJSONArray("url_list")?.optJSONObject(0)?.optString("url").orEmpty())
                if (u.isBlank() || !seen.add(u)) continue
                val w = v.optInt("width", fallbackW)
                val h = v.optInt("height", fallbackH)
                val label = if (w > 0 && h > 0) "${minOf(w, h)}P" else "原画"
                variants.add(
                    VideoVariant(
                        quality = label,
                        bitrate = if (w > 0 && h > 0) w * h else 10_000_000,
                        url = u,
                    ),
                )
            }
        }
        val covers = mutableListOf<String>()
        item.optJSONObject("cover")?.optJSONArray("url_list")?.optJSONObject(0)?.optString("url")
            ?.takeIf { it.isNotBlank() }?.let { covers.add(httpsify(it)) }

        val photos = mutableListOf<PhotoItem>()
        if (variants.isEmpty()) {
            // 图文帖（item_type=1）：图片在 note.multi_image[]
            item.optJSONObject("note")?.optJSONArray("multi_image")?.let { multi ->
                for (i in 0 until multi.length()) {
                    val im = multi.optJSONObject(i) ?: continue
                    val u = im.optJSONArray("url_list")?.optJSONObject(0)?.optString("url").orEmpty()
                    if (u.isNotBlank()) photos.add(PhotoItem(httpsify(u), im.optInt("width", 0), im.optInt("height", 0)))
                }
            }
        }
        if (photos.isEmpty() && variants.isEmpty()) {
            val images = item.optJSONArray("images") ?: item.optJSONArray("imgs")
            if (images != null) {
                for (i in 0 until images.length()) {
                    val im = images.optJSONObject(i) ?: continue
                    val u = im.optJSONArray("url_list")?.optJSONObject(0)?.optString("url").orEmpty()
                    if (u.isNotBlank()) photos.add(PhotoItem(httpsify(u), im.optInt("width", 0), im.optInt("height", 0)))
                }
            }
        }
        if (covers.isEmpty() && photos.isNotEmpty()) covers.add(photos[0].url)
        return PxMedia(variants.sortedByDescending { it.bitrate }, photos, covers, durationMs)
    }

    /** 从 SSR 页面 HTML 抠 RENDER_DATA 的 URL 编码 JSON。 */
    internal fun extractRenderData(html: String): JSONObject? {
        val m = Regex(
            "<script[^>]*id=[\"']?RENDER_DATA[\"']?[^>]*>(.*?)</script>",
            RegexOption.DOT_MATCHES_ALL,
        ).find(html) ?: return null
        val raw = m.groupValues[1].trim()
        if (raw.isEmpty()) return null
        return try {
            JSONObject(URLDecoder.decode(raw, "UTF-8"))
        } catch (_: Exception) {
            try {
                JSONObject(raw)
            } catch (_: Exception) {
                null
            }
        }
    }

    /** 短链 /s/{code} 302 → Location 里的 /item/{id}（最多 4 跳）。 */
    private fun resolveShortLink(url: String): String? {
        var cur = url
        repeat(4) {
            try {
                val req = Request.Builder().url(cur).header("User-Agent", UA).build()
                noRedirectClient.newCall(req).execute().use { resp ->
                    val loc = resp.header("Location") ?: return null
                    cur = if (loc.startsWith("http")) loc else java.net.URI(cur).resolve(loc).toString()
                }
                extractItemId(cur)?.let { return it }
            } catch (e: Exception) {
                Log.w(TAG, "短链解析失败：${e.message}")
                return null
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
            if (!resp.isSuccessful) throw ParseException("皮皮虾页面 HTTP ${resp.code}")
            resp.body?.string() ?: throw ParseException("皮皮虾页面返回空内容")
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
