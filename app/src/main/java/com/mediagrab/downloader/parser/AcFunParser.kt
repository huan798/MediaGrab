package com.mediagrab.downloader.parser

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * AcFun 解析器（纯 OkHttp，免登录）。支持三类内容：
 * - 视频 `/v/ac<id>`：页面 `window.pageInfo = window.videoInfo = {...}` →
 *   `currentVideoInfo.ksPlayJson`（JSON 字符串）→ `adaptationSet[0].representation[]`
 *   全是 HLS m3u8（TS 分片，带 pkey 时效签名）
 * - 番剧 `/bangumi/aa<id>[_36188_<itemId>]`：同构页面 `window.pageInfo = window.bangumiData = {...}`
 *   （同样含 currentVideoInfo），标题取 bangumiTitle + episodeName
 * - 文章 `/a/ac<id>`（`/v/ac<id>` 也可能是文章）：`window.articleInfo` → `parts[].content`
 *   的 HTML 里 `<img src>` 图片直链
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

    private val BANGUMI_RE = Regex("acfun\\.cn/bangumi/([A-Za-z]{2}\\d+(?:_\\d+_\\d+)?)")
    /** 移动端番剧分享链接：m.acfun.cn/v/?ab=<bangumiId>_<itemId>（302 → /bangumi/aa<id>_0_<itemId>） */
    private val AC_AB_QS_RE = Regex("[?&]ab=(\\d+)(?:_(\\d+))?")
    private val ARTICLE_RE = Regex("acfun\\.cn/a/(?:ac)?(\\d+)")
    private val AC_PATH_RE = Regex("acfun\\.cn/v/(?:ac)?(\\d+)")
    private val AC_QS_RE = Regex("[?&]ac=(\\d+)")

    fun isAcFunLink(url: String): Boolean = url.contains("acfun.cn")

    fun extractAcfunId(text: String): String? =
        BANGUMI_RE.find(text)?.groupValues?.get(1)
            ?: AC_AB_QS_RE.find(text)?.let { m ->
                val bgm = m.groupValues[1]
                val item = m.groupValues[2]
                if (item.isBlank()) "aa$bgm" else "aa${bgm}_0_$item"
            }
            ?: ARTICLE_RE.find(text)?.groupValues?.get(1)
            ?: AC_PATH_RE.find(text)?.groupValues?.get(1)
            ?: AC_QS_RE.find(text)?.groupValues?.get(1)

    suspend fun parse(context: Context, link: String): ParseResult = withContext(Dispatchers.IO) {
        val url = cleanUrl(link.trim())
        BANGUMI_RE.find(url)?.let { m ->
            return@withContext parseBangumi(link, m.groupValues[1])
        }
        AC_AB_QS_RE.find(url)?.let { m ->
            val bgm = m.groupValues[1]
            val item = m.groupValues[2]
            val token = if (item.isBlank()) "aa$bgm" else "aa${bgm}_0_$item"
            return@withContext parseBangumi(link, token)
        }
        ARTICLE_RE.find(url)?.let { m ->
            val id = m.groupValues[1]
            return@withContext parseArticle(link, id, fetchPage("https://www.acfun.cn/a/ac$id"))
        }
        val id = AC_PATH_RE.find(url)?.groupValues?.get(1)
            ?: AC_QS_RE.find(url)?.groupValues?.get(1)
            ?: throw ParseException("未能从链接中提取 AcFun 内容 ID")
        val html = fetchPage("https://www.acfun.cn/v/ac$id")
        // /v/ac 既可能是视频也可能是文章（文章也能经 /v/ 打开）
        if (extractArticleInfo(html) != null) return@withContext parseArticle(link, id, html)
        val info = extractVideoInfo(html) ?: throw ParseException("AcFun 页面未返回视频数据（可能已删除）")
        buildVideoResult(link, "ac$id", info, isBangumi = false)
    }

    private fun parseBangumi(link: String, token: String): ParseResult {
        val html = fetchPage("https://www.acfun.cn/bangumi/$token")
        val info = extractVideoInfo(html)
            ?: throw ParseException("AcFun 番剧页未返回视频数据（可能已删除或需要登录）")
        return buildVideoResult(link, "ac$token", info, isBangumi = true)
    }

    private fun buildVideoResult(link: String, mediaId: String, info: JSONObject, isBangumi: Boolean): ParseResult {
        val media = extractMedia(info)
        if (media.variants.isEmpty()) {
            throw ParseException(
                if (isBangumi) "该 AcFun 番剧未取到播放地址（可能需要会员）" else "该 AcFun 视频未取到播放地址",
            )
        }
        val title = if (isBangumi) {
            listOf(info.optString("bangumiTitle"), info.optString("episodeName"))
                .filter { it.isNotBlank() }.joinToString(" ")
                .ifBlank { info.optString("title") }
                .ifBlank { "AcFun 番剧" }.take(60)
        } else {
            info.optString("title").ifBlank { "AcFun 视频" }.take(60)
        }
        val author = if (isBangumi) "" else info.optJSONObject("user")?.optString("name").orEmpty()
        val cover = media.covers.firstOrNull()
        return ParseResult(
            tweetUrl = link,
            title = title,
            author = author,
            thumbnailUrl = cover,
            posterUrl = cover,
            durationMs = media.durationMs,
            variants = media.variants,
            photos = emptyList(),
            mediaId = mediaId,
            videoCovers = media.covers,
        )
    }

    private fun parseArticle(link: String, id: String, html: String): ParseResult {
        val info = extractArticleInfo(html) ?: throw ParseException("AcFun 文章页面未返回数据（可能已删除）")
        val photos = extractArticlePhotos(info)
        if (photos.isEmpty()) throw ParseException("该 AcFun 文章不包含可下载的图片")
        val title = info.optString("title").ifBlank { "AcFun 文章" }.take(60)
        val author = info.optJSONObject("user")?.optString("name").orEmpty()
        val cover = info.optString("coverUrl").substringBefore('?').takeIf { it.isNotBlank() }
            ?: photos.first().url
        return ParseResult(
            tweetUrl = link,
            title = title,
            author = author,
            thumbnailUrl = cover,
            posterUrl = cover,
            durationMs = 0L,
            variants = emptyList(),
            photos = photos,
            mediaId = "ac$id",
            videoCovers = emptyList(),
        )
    }

    internal data class AcMedia(
        val variants: List<VideoVariant>,
        val covers: List<String>,
        val durationMs: Long,
    )

    /**
     * 从 HTML 抠页面主数据 JSON（括号配平，跳过字符串）。
     * 视频页锚点是 `window.pageInfo = window.videoInfo = {...}`，
     * 番剧页是 `window.pageInfo = window.bangumiData = {...}` → 统一锚 window.pageInfo，
     * 旧写法 window.videoInfo 作兜底；只接受含业务字段的 JSON。
     */
    internal fun extractVideoInfo(html: String): JSONObject? {
        for (marker in listOf("window.pageInfo", "window.videoInfo")) {
            var from = 0
            while (true) {
                val mi = html.indexOf(marker, from)
                if (mi < 0) break
                from = mi + marker.length
                val eq = html.indexOf('=', from)
                if (eq < 0 || eq - from > 80) continue
                val start = html.indexOf('{', eq)
                if (start < 0) continue
                val json = balancedObject(html, start) ?: continue
                val o = runCatching { JSONObject(json) }.getOrNull() ?: continue
                if (o.has("currentVideoInfo") || o.has("bangumiTitle") || o.has("title")) return o
            }
        }
        return null
    }

    /** 文章页 `window.articleInfo = {...}` */
    internal fun extractArticleInfo(html: String): JSONObject? {
        val mi = html.indexOf("window.articleInfo")
        if (mi < 0) return null
        val eq = html.indexOf('=', mi)
        if (eq < 0) return null
        val start = html.indexOf('{', eq)
        if (start < 0) return null
        val json = balancedObject(html, start) ?: return null
        val o = runCatching { JSONObject(json) }.getOrNull() ?: return null
        return if (o.has("articleId") || o.has("parts")) o else null
    }

    /** 文章正文 parts[].content（HTML）里的 `<img src>` 图片直链（按出现顺序去重） */
    internal fun extractArticlePhotos(article: JSONObject): List<PhotoItem> {
        val photos = mutableListOf<PhotoItem>()
        val seen = HashSet<String>()
        val imgRe = Regex("<img[^>]*?src\\s*=\\s*[\"']([^\"']+)[\"']", RegexOption.IGNORE_CASE)
        val parts = article.optJSONArray("parts") ?: return photos
        for (i in 0 until parts.length()) {
            val content = parts.optJSONObject(i)?.optString("content").orEmpty()
            for (m in imgRe.findAll(content)) {
                var u = m.groupValues[1].trim()
                if (u.startsWith("//")) u = "https:$u"
                if (!u.startsWith("http")) continue
                if (seen.add(u)) photos.add(PhotoItem(u))
            }
        }
        return photos
    }

    /** 括号配平截取一个 JSON 对象（跳过字符串内括号与转义） */
    private fun balancedObject(s: String, start: Int): String? {
        var depth = 0; var inStr = false; var esc = false
        for (i in start until s.length) {
            val c = s[i]
            if (esc) { esc = false; continue }
            if (c == '\\') { esc = true; continue }
            if (c == '"') { inStr = !inStr; continue }
            if (inStr) continue
            if (c == '{') depth++
            else if (c == '}') { depth--; if (depth == 0) return s.substring(start, i + 1) }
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
        if (covers.isEmpty()) bangumiCover(info)?.let { covers.add(it) }
        val duration = info.optLong("durationMillis", 0L).takeIf { it > 0 } ?: cv?.optLong("durationMillis", 0L) ?: 0L
        return AcMedia(variants, covers, duration)
    }

    /** 番剧封面：bangumiCoverImageV（去 ?imageView 参数）优先，其次 coverImgVInfo 内原始 cdn url */
    private fun bangumiCover(info: JSONObject): String? =
        info.optString("bangumiCoverImageV").substringBefore('?').takeIf { it.isNotBlank() }
            ?: info.optJSONObject("coverImgVInfo")?.optJSONObject("thumbnailImage")
                ?.optJSONArray("cdnUrls")?.optJSONObject(0)?.optString("url")?.substringBefore('?')
                ?.takeIf { it.isNotBlank() }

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
