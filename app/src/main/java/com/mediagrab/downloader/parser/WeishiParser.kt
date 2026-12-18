package com.mediagrab.downloader.parser

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * 微视解析器（纯 OkHttp，免登录免 Cookie）。
 * 链接：weishi.qq.com/webshare/{id}、m.weishi.qq.com/vise/share/index.html?id={id}、
 * h5.weishi.qq.com/weishi/feed/{id} 均取 feedid。
 * 数据：POST api.weishi.qq.com/.../WSH5GetPlayPage → rsp_body.feeds[0]
 * （feed_desc / poster.nick / video.duration(ms) / video_spec_urls 多档 MP4）。
 */
object WeishiParser {

    private const val UA =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
            "(KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
    private const val API =
        "https://api.weishi.qq.com/trpc.weishi.weishi_h5_proxy.weishi_h5_proxy/WSH5GetPlayPage?_csrf="

    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .build()
    private val noRedirectClient = client.newBuilder().followRedirects(false).build()

    fun isWeishiLink(url: String): Boolean = url.contains("weishi.qq.com")

    fun extractFeedId(text: String): String? =
        Regex("/(?:webshare|feed)/([A-Za-z0-9]+)").find(text)?.groupValues?.get(1)
            ?: Regex("[?&]id=([A-Za-z0-9]+)").find(text)?.groupValues?.get(1)

    suspend fun parse(context: Context, link: String): ParseResult = withContext(Dispatchers.IO) {
        val url = cleanUrl(link.trim())
        val id = extractFeedId(url) ?: resolveShortLink(url)
            ?: throw ParseException("未能从链接中提取微视作品 ID")
        val root = fetchPlayPage(id)
        val feed = root.optJSONObject("rsp_body")?.optJSONArray("feeds")?.optJSONObject(0)
            ?: throw ParseException("微视作品不存在或已删除")
        val media = extractMedia(feed)
        if (media.variants.isEmpty()) throw ParseException("该微视作品未取到播放地址")
        val title = feed.optString("feed_desc").ifBlank { feed.optString("feed_desc_withat") }
            .ifBlank { feed.optString("wording") }.ifBlank { "微视" }.take(60)
        val author = feed.optJSONObject("poster")?.optString("nick").orEmpty().trim()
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
            mediaId = "ws$id",
            videoCovers = media.covers,
        )
    }

    /** 短链 video.weishi.qq.com/{code} 302 → isee.weishi.qq.com/.../share/index.html?...&id={feedId}（最多 4 跳）。 */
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
                extractFeedId(cur)?.let { return it }
            } catch (e: Exception) {
                return null
            }
        }
        return null
    }

    internal data class WsMedia(
        val variants: List<VideoVariant>,
        val covers: List<String>,
        val durationMs: Long,
    )

    internal fun extractMedia(feed: JSONObject): WsMedia {
        val durationMs = feed.optJSONObject("video")?.optLong("duration", 0L) ?: 0L
        val durationSec = if (durationMs > 0) durationMs / 1000.0 else 1.0

        // 同清晰度多规格（H.264/H.265、不同转码路径）：优先 H.264（videoCoding==1），再取体积大的
        data class Best(val variant: VideoVariant, val area: Int, val size: Long, val h264: Boolean)
        val bestByLabel = LinkedHashMap<String, Best>()
        feed.optJSONObject("video_spec_urls")?.let { specs ->
            val keys = specs.keys()
            while (keys.hasNext()) {
                val s = specs.optJSONObject(keys.next()) ?: continue
                val u = httpsify(s.optString("url"))
                if (u.isBlank()) continue
                val w = s.optInt("width", 0)
                val h = s.optInt("height", 0)
                val size = s.optString("size").toLongOrNull() ?: 0L
                val coding = s.optInt("videoCoding", 0)
                val label = qualityLabel(w, h)
                val realBr = if (size > 0 && durationMs > 0) ((size * 8) / durationSec).toInt() else 0
                val bitrate = if (size > 0) ((size * 8) / durationSec).toInt() else w * h
                val cand = Best(VideoVariant(label, bitrate, u, realBitrateBps = realBr), w * h, size, coding == 1)
                val cur = bestByLabel[label]
                if (cur == null ||
                    (cand.h264 && !cur.h264) ||
                    (cand.h264 == cur.h264 && (cand.area > cur.area || (cand.area == cur.area && cand.size > cur.size)))
                ) {
                    bestByLabel[label] = cand
                }
            }
        }
        val variants = bestByLabel.values.map { it.variant }.sortedByDescending { it.bitrate }.toMutableList()
        if (variants.isEmpty()) {
            val fallback = httpsify(feed.optString("video_url"))
            if (fallback.isNotBlank()) {
                val v = feed.optJSONObject("video")
                variants.add(
                    VideoVariant(
                        quality = qualityLabel(v?.optInt("width", 0) ?: 0, v?.optInt("height", 0) ?: 0),
                        bitrate = 10_000_000,
                        url = fallback,
                    ),
                )
            }
        }

        val covers = mutableListOf<String>()
        feed.optJSONObject("video_cover")?.optJSONObject("static_cover")?.optString("url")
            ?.takeIf { it.isNotBlank() }?.let { covers.add(httpsify(it)) }
        if (covers.isEmpty()) {
            feed.optJSONArray("images")?.optJSONObject(0)?.optString("url")
                ?.takeIf { it.isNotBlank() }?.let { covers.add(httpsify(it)) }
        }
        return WsMedia(variants, covers, durationMs)
    }

    internal fun qualityLabel(w: Int, h: Int): String {
        val short = if (w > 0 && h > 0) minOf(w, h) else maxOf(w, h)
        return when {
            short >= 2160 -> "4K"
            short >= 1440 -> "2K"
            short >= 1080 -> "1080P"
            short >= 720 -> "720P"
            short >= 540 -> "540P"
            short >= 480 -> "480P"
            short >= 360 -> "360P"
            short > 0 -> "${short}P"
            else -> "原画"
        }
    }

    private fun fetchPlayPage(id: String): JSONObject {
        val body = JSONObject().apply {
            put("req_header", JSONObject())
            put(
                "req_body",
                JSONObject().apply {
                    put("feedid", id)
                    put("recommendtype", 0)
                    put("datalvl", "all")
                    put("_weishi_mapExt", JSONObject().put("need264", "1"))
                },
            )
        }.toString()
        val req = Request.Builder().url(API)
            .header("User-Agent", UA)
            .header("Content-Type", "application/json")
            .header("Origin", "https://m.weishi.qq.com")
            .header("Referer", "https://m.weishi.qq.com/")
            .post(body.toRequestBody("application/json".toMediaType()))
            .build()
        return client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) throw ParseException("微视接口 HTTP ${resp.code}")
            val text = resp.body?.string() ?: throw ParseException("微视接口返回空内容")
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
