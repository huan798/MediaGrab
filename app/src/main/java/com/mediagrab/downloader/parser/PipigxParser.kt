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
 * 皮皮搞笑解析器（纯 OkHttp，免登录免 Cookie）。
 * 链路：h5.ippzone.com/pp/post/{pid} 为 SPA；数据走公开接口
 * POST https://h5.ippzone.com/ppapi/share/fetch_content  body {"pid":<pid>,"mid":null,"type":"post"}
 * → data.post.videos{thumb: {dur(秒), url, qualities[{resolution, urls[{url}]}]}} / imgs[]。
 */
object PipigxParser {

    private const val UA =
        "Mozilla/5.0 (Linux; Android 13; SM-G991B) AppleWebKit/537.36 " +
            "(KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36"
    private const val API = "https://h5.ippzone.com/ppapi/share/fetch_content"

    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .build()

    fun isPipigxLink(url: String): Boolean =
        url.contains("ippzone.com") || url.contains("ippzone.net") || url.contains("pipigx.com")

    fun extractPid(text: String): String? =
        Regex("/pp/post/(\\d+)").find(text)?.groupValues?.get(1)
            ?: Regex("/post/(\\d+)").find(text)?.groupValues?.get(1)
            ?: Regex("[?&]pid=(\\d+)").find(text)?.groupValues?.get(1)

    suspend fun parse(context: Context, link: String): ParseResult = withContext(Dispatchers.IO) {
        val url = cleanUrl(link.trim())
        val pid = extractPid(url) ?: throw ParseException("未能从链接中提取皮皮搞笑帖子 ID")
        val json = fetchContent(pid)
        val res = extractPost(json)
        val post = res.post ?: throw ParseException(res.error)
        val media = extractMedia(post)
        if (media.variants.isEmpty() && media.photos.isEmpty()) {
            throw ParseException("该皮皮搞笑帖子不包含可下载的视频或图片")
        }
        val content = post.optString("content").trim()
        val author = post.optJSONObject("member")?.optString("name").orEmpty().trim()
        val cover = media.covers.firstOrNull()
        ParseResult(
            tweetUrl = link,
            title = content.ifBlank { "皮皮搞笑" }.take(60),
            author = author,
            thumbnailUrl = cover,
            posterUrl = cover,
            durationMs = media.durationMs,
            variants = media.variants,
            photos = media.photos,
            mediaId = "ppg$pid",
            videoCovers = if (media.variants.isNotEmpty()) media.covers else emptyList(),
        )
    }

    internal data class PpgPostResult(val post: JSONObject?, val error: String)

    internal data class PpgMedia(
        val variants: List<VideoVariant>,
        val photos: List<PhotoItem>,
        val covers: List<String>,
        val durationMs: Long,
    )

    internal fun extractPost(json: JSONObject): PpgPostResult {
        val ret = json.optInt("ret", 0)
        val post = json.optJSONObject("data")?.optJSONObject("post")
        if (ret != 1 || post == null || post.length() == 0) {
            return PpgPostResult(null, json.optString("msg").ifBlank { "皮皮搞笑帖子不存在或已删除" })
        }
        return PpgPostResult(post, "")
    }

    internal fun extractMedia(post: JSONObject): PpgMedia {
        val variants = mutableListOf<VideoVariant>()
        val covers = mutableListOf<String>()
        val photos = mutableListOf<PhotoItem>()
        var durationMs = 0L

        val videos = post.optJSONObject("videos")
        if (videos != null) {
            val keys = videos.keys()
            var idx = 0
            while (keys.hasNext()) {
                val key = keys.next()
                val v = videos.optJSONObject(key) ?: continue
                val dur = v.optLong("dur", 0L)
                if (durationMs == 0L && dur > 0) durationMs = dur * 1000L

                val added = mutableListOf<VideoVariant>()
                v.optJSONArray("qualities")?.let { qualities ->
                    for (i in 0 until qualities.length()) {
                        val q = qualities.optJSONObject(i) ?: continue
                        val resolution = q.optInt("resolution", 0)
                        val u = httpsify(q.optJSONArray("urls")?.optJSONObject(0)?.optString("url").orEmpty())
                        if (u.isBlank()) continue
                        val label = if (resolution > 0) "${resolution}P" else "原画"
                        added.add(
                            VideoVariant(
                                quality = label,
                                bitrate = if (resolution > 0) resolution * 10_000 else 10_000_000,
                                url = u,
                                group = idx,
                            ),
                        )
                    }
                }
                if (added.isEmpty()) {
                    val u = httpsify(v.optString("url"))
                    if (u.isNotBlank()) {
                        added.add(VideoVariant(quality = "原画", bitrate = 10_000_000, url = u, group = idx))
                    }
                }
                if (added.isNotEmpty()) {
                    variants.addAll(added.sortedByDescending { it.bitrate }.distinctBy { it.quality })
                    v.optJSONArray("cover_urls")?.optString(0)?.takeIf { it.isNotBlank() }
                        ?.let { covers.add(httpsify(it)) }
                    idx++
                }
            }
        }

        post.optJSONArray("imgs")?.let { imgs ->
            for (i in 0 until imgs.length()) {
                val img = imgs.optJSONObject(i) ?: continue
                val u = pickImgUrl(img) ?: continue
                val isVideo = img.optInt("video", 0) != 0
                if (variants.isNotEmpty() || isVideo) {
                    if (covers.none { it == u }) covers.add(u)
                } else {
                    photos.add(PhotoItem(u, img.optInt("w", 0), img.optInt("h", 0)))
                }
            }
        }
        if (covers.isEmpty() && photos.isNotEmpty()) covers.add(photos[0].url)
        return PpgMedia(variants, photos, covers, durationMs)
    }

    private fun pickImgUrl(img: JSONObject): String? {
        val urls = img.optJSONObject("urls") ?: return null
        val preferred = listOf("origin", "src", "1080", "720", "540", "540_webp", "360", "360_webp", "mini_program")
        for (k in preferred) {
            val u = urls.optJSONObject(k)?.optJSONArray("urls")?.optString(0).orEmpty()
            if (u.isNotBlank()) return httpsify(u)
        }
        val keys = urls.keys()
        while (keys.hasNext()) {
            val u = urls.optJSONObject(keys.next())?.optJSONArray("urls")?.optString(0).orEmpty()
            if (u.isNotBlank()) return httpsify(u)
        }
        return null
    }

    private fun fetchContent(pid: String): JSONObject {
        val body = "{\"pid\":$pid,\"mid\":null,\"type\":\"post\"}"
        val req = Request.Builder().url(API)
            .header("User-Agent", UA)
            .header("Origin", "https://h5.ippzone.com")
            .header("Referer", "https://h5.ippzone.com/pp/post/$pid")
            .header("Accept", "application/json,*/*")
            .post(body.toRequestBody("text/plain;charset=UTF-8".toMediaType()))
            .build()
        return client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) throw ParseException("皮皮搞笑接口 HTTP ${resp.code}")
            val text = resp.body?.string() ?: throw ParseException("皮皮搞笑接口返回空内容")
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
