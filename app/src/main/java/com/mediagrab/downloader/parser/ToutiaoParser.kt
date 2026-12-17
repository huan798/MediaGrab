package com.mediagrab.downloader.parser

import android.content.Context
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.net.URLDecoder
import java.util.Base64
import java.util.concurrent.TimeUnit
import kotlin.math.roundToLong

/**
 * 今日头条 / 西瓜视频解析器（纯 OkHttp，免登录免 Cookie）。
 * 链路：m.toutiao.com/article/{id}/ 页面 script#RENDER_DATA（URL 编码 JSON）
 * → articleInfo.playAuthTokenV2（base64 的 JSON，含 GetPlayInfoToken）
 * → GET vod.bytedanceapi.com/?{token} → Result.Data.PlayInfoList（多档 MP4）。
 * 西瓜视频已纯 SPA 无内嵌数据，同一 ID 在头条 article 页有完整数据，直接复用。
 */
object ToutiaoParser {

    private const val TAG = "ToutiaoParser"
    private const val UA =
        "Mozilla/5.0 (Linux; Android 13; SM-G991B) AppleWebKit/537.36 " +
            "(KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36"
    private const val REFERER = "https://m.toutiao.com/"

    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .build()
    private val noRedirectClient = client.newBuilder().followRedirects(false).build()

    fun isToutiaoLink(url: String): Boolean =
        url.contains("toutiao.com") || url.contains("ixigua.com") || url.contains("xigua.com")

    fun isXiguaLink(url: String): Boolean =
        url.contains("ixigua.com") || url.contains("xigua.com")

    /** 从任意头条/西瓜链接抽作品 ID（15~20 位纯数字，兜底路径段）。 */
    fun extractItemId(text: String): String? {
        Regex("(\\d{15,20})").find(text)?.let { return it.value }
        Regex("(?:/w/|/video/|/group/|/item/|/i)([0-9a-zA-Z_-]{10,})")
            .find(text)?.let { return it.groupValues[1] }
        return null
    }

    suspend fun parse(context: Context, link: String): ParseResult = withContext(Dispatchers.IO) {
        val url = cleanUrl(link.trim())
        val id = extractItemId(url) ?: resolveShortLink(url)
            ?: throw ParseException("未能从链接中提取头条作品 ID")
        var root: JSONObject? = null
        var saw404 = false
        for (cand in candidateUrls(id)) {
            val r = try {
                extractRenderData(fetchPage(cand))
            } catch (_: Exception) {
                null
            } ?: continue
            val type = r.optString("type")
            if (type == "404" || type == "error") {
                saw404 = true
                continue
            }
            if (r.optJSONObject("articleInfo") != null) {
                root = r
                break
            }
        }
        if (root == null) {
            throw ParseException(if (saw404) "头条页面不存在（404）" else "头条页面拉取失败（可能已删除）")
        }
        val meta = extractMeta(root) ?: throw ParseException("头条页面未返回内容数据")

        var variants: List<VideoVariant> = emptyList()
        var cover = meta.cover
        var durationMs = meta.durationMs
        if (meta.playTokenV2.isNotBlank()) {
            decodePlayAuthToken(meta.playTokenV2)?.let { token ->
                try {
                    val body = fetchJson("https://vod.bytedanceapi.com/?$token", REFERER)
                    val vod = parseVodResponse(body)
                    if (vod.variants.isNotEmpty()) variants = vod.variants
                    if (vod.cover.isNotBlank() && cover.isBlank()) cover = vod.cover
                    if (vod.durationMs > 0) durationMs = vod.durationMs
                } catch (e: Exception) {
                    Log.w(TAG, "VOD 查询失败：${e.message}")
                }
            }
        }

        val photos = meta.photos
        if (variants.isEmpty() && photos.isEmpty()) throw ParseException("该头条内容不包含可下载的视频或图片")
        val xigua = isXiguaLink(url)
        ParseResult(
            tweetUrl = link,
            title = meta.title.ifBlank { if (xigua) "西瓜视频" else "今日头条" }.take(60),
            author = meta.author,
            thumbnailUrl = cover.ifBlank { null },
            posterUrl = cover.ifBlank { null },
            durationMs = durationMs,
            variants = variants,
            photos = photos,
            mediaId = (if (xigua) "xg" else "tt") + id,
            videoCovers = if (variants.isNotEmpty() && cover.isNotBlank()) listOf(cover) else emptyList(),
        )
    }

    private fun candidateUrls(id: String): List<String> = listOf(
        "https://m.toutiao.com/article/$id/",
        "https://m.toutiao.com/video/$id/",
        "https://m.toutiao.com/w/$id/",
        "https://m.toutiao.com/i$id/",
        "https://m.toutiao.com/group/$id/",
        "https://m.toutiao.com/item/$id/",
    )

    /** 短链 m.toutiao.com/is/{code} 302 → /video/{id} 或 /article/{id}（最多 4 跳）。 */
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
                extractItemId(cur)?.let { return it }
            } catch (e: Exception) {
                Log.w(TAG, "短链解析失败：${e.message}")
                return null
            }
        }
        return null
    }

    internal data class TtMeta(
        val title: String,
        val author: String,
        val cover: String,
        val photos: List<PhotoItem>,
        val durationMs: Long,
        val playTokenV2: String,
    )

    internal data class TtVod(
        val variants: List<VideoVariant>,
        val cover: String,
        val durationMs: Long,
    )

    /** 从 HTML 抠 `<script id="RENDER_DATA">` 里 URL 编码的 JSON。 */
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

    /** articleInfo.playAuthTokenV2 → base64 解出 GetPlayInfoToken。 */
    internal fun decodePlayAuthToken(tokenV2: String): String? {
        if (tokenV2.isBlank()) return null
        return try {
            val dec = String(Base64.getDecoder().decode(tokenV2), Charsets.UTF_8)
            JSONObject(dec).optString("GetPlayInfoToken").ifBlank { null }
        } catch (_: Exception) {
            null
        }
    }

    internal fun extractMeta(root: JSONObject): TtMeta? {
        val ai = root.optJSONObject("articleInfo") ?: return null
        val threadBase = ai.optJSONObject("thread")?.optJSONObject("threadBase")

        var title = ai.optString("title").trim()
        if (title.isEmpty()) {
            val st = root.optJSONObject("seoTDK")?.optString("title").orEmpty()
            title = st.removeSuffix("-今日头条").trim()
        }
        if (title.isEmpty()) title = threadBase?.optString("title").orEmpty().trim()

        var author = ai.optJSONObject("mediaUser")?.let {
            it.optString("screenName").ifBlank { it.optString("name") }
        }.orEmpty().trim()
        if (author.isEmpty()) {
            author = threadBase?.optJSONObject("user")?.optJSONObject("info")?.optString("name").orEmpty().trim()
        }

        var cover = ai.optString("posterUrl").ifBlank { ai.optString("coverUrl") }
        if (cover.isBlank()) {
            cover = ai.optJSONObject("videoInfo")?.let {
                it.optString("posterUrl").ifBlank { it.optString("coverUrl") }
            }.orEmpty()
        }

        val photos = extractPhotos(ai, threadBase)
        val durationMs = ai.optLong("videoDuration", 0L) * 1000L
        val token = ai.optString("playAuthTokenV2")
        return TtMeta(title, author, httpsify(cover), photos, durationMs, token)
    }

    /** 微头条 threadImageList / threadBase 大图 / 文章正文 <img> → 图片列表（去重）。 */
    internal fun extractPhotos(ai: JSONObject, threadBase: JSONObject?): List<PhotoItem> {
        val seen = LinkedHashSet<String>()
        val out = mutableListOf<PhotoItem>()
        fun add(raw: String) {
            val u = httpsify(raw.trim())
            if (u.startsWith("https://") && seen.add(u)) out.add(PhotoItem(u))
        }
        ai.optJSONArray("threadImageList")?.let { arr ->
            for (i in 0 until arr.length()) {
                when (val v = arr.opt(i)) {
                    is String -> add(v)
                    is JSONObject -> add(v.optString("url"))
                }
            }
        }
        if (out.isEmpty()) {
            val lg = threadBase?.optJSONArray("largeImageList")
                ?: threadBase?.optJSONArray("originImageList")
            lg?.let { arr ->
                for (i in 0 until arr.length()) {
                    arr.optJSONObject(i)?.let { add(it.optString("url")) }
                }
            }
        }
        if (out.isEmpty()) {
            val content = ai.optString("content")
            val imgRe = Regex("<img[^>]*?src\\s*=\\s*[\"']([^\"']+)[\"']", RegexOption.IGNORE_CASE)
            for (m in imgRe.findAll(content)) {
                val u = m.groupValues[1]
                if (u.contains("toutiaoimg") || u.contains("byteimg") || u.contains("pstatp")) add(u)
            }
        }
        return out
    }

    /** VOD GetPlayInfo 响应 → 多档变体（按比特率降序）。Duration 为秒（可能带小数）。 */
    internal fun parseVodResponse(json: JSONObject): TtVod {
        val data = json.optJSONObject("Result")?.optJSONObject("Data") ?: json.optJSONObject("Data")
        if (data == null) return TtVod(emptyList(), "", 0L)
        val cover = httpsify(data.optString("CoverUrl"))
        val variants = mutableListOf<VideoVariant>()
        var durationMs = 0L
        val seen = HashSet<String>()
        data.optJSONArray("PlayInfoList")?.let { list ->
            for (i in 0 until list.length()) {
                val o = list.optJSONObject(i) ?: continue
                val u = httpsify(o.optString("MainPlayUrl").ifBlank { o.optString("BackupPlayUrl") })
                if (u.isBlank() || !seen.add(u)) continue
                val br = o.optLong("Bitrate", 0L).toInt()
                val w = o.optInt("Width", 0)
                val h = o.optInt("Height", 0)
                val d = o.optDouble("Duration", 0.0)
                if (durationMs == 0L && d > 0) durationMs = (d * 1000).roundToLong()
                val label = when {
                    h > 0 -> "${h}P"
                    br > 0 -> "${br / 1000}k"
                    else -> "原画"
                }
                variants.add(VideoVariant(quality = label, bitrate = if (br > 0) br else w * h, url = u))
            }
        }
        return TtVod(variants.sortedByDescending { it.bitrate }, cover, durationMs)
    }

    private fun fetchPage(url: String): String {
        val req = Request.Builder().url(url)
            .header("User-Agent", UA)
            .header("Accept", "text/html,application/json,*/*")
            .header("Accept-Language", "zh-CN,zh;q=0.9")
            .header("Referer", REFERER)
            .build()
        return client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) throw ParseException("头条页面 HTTP ${resp.code}")
            resp.body?.string() ?: throw ParseException("头条页面返回空内容")
        }
    }

    private fun fetchJson(url: String, referer: String): JSONObject {
        val req = Request.Builder().url(url)
            .header("User-Agent", UA)
            .header("Accept", "application/json,*/*")
            .header("Referer", referer)
            .build()
        return client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) throw ParseException("头条接口 HTTP ${resp.code}")
            val text = resp.body?.string() ?: throw ParseException("头条接口返回空内容")
            JSONObject(text)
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
