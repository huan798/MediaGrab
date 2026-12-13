package com.xvideo.downloader.parser

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.util.concurrent.TimeUnit
import java.util.regex.Pattern

/** 一档可下载的视频清晰度 */
data class VideoVariant(
    val quality: String,   // 显示用，如 "720p"
    val bitrate: Int,      // 排序用
    val url: String        // mp4 直链
)

/** 一条推文的解析结果 */
data class ParseResult(
    val tweetUrl: String,
    val title: String,          // 作者 + 推文文本摘要
    val author: String,
    val thumbnailUrl: String?,  // 封面图
    val posterUrl: String?,     // 播放器封面帧
    val durationMs: Long,
    val variants: List<VideoVariant>
) {
    val isSuccess: Boolean get() = variants.isNotEmpty()
}

class ParseException(message: String) : Exception(message)

/**
 * 纯客户端解析器，两级链路、无需登录/Cookie：
 *   1. X syndication 公开接口（cdn.syndication.twimg.com）
 *   2. FxTwitter 公共 API（api.fxtwitter.com，敏感/NSFW 内容兜底）
 */
object TweetParser {

    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .build()

    private val TWEET_ID = Pattern.compile("(?:status|statuses)/(\\d{5,25})")

    /** 从一段文本（可能是分享短链 x.com/...、twitter.com/... 或 t.co）提取推文 ID */
    fun extractTweetId(text: String): String? {
        val m = TWEET_ID.matcher(text)
        return if (m.find()) m.group(1) else null
    }

    /**
     * 解析单条推文。两级解析链路，全程无需登录/Cookie：
     *   1. X syndication 公开接口（快，覆盖公开普通推文）
     *   2. FxTwitter 公共 API（免 Key 免登录，其后端 Elongator 服务可拿到
     *      敏感/NSFW 内容，参考 github.com/FixTweet/FxTwitter 与 FixEmbed/elongator）
     */
    suspend fun parse(tweetUrl: String): ParseResult = withContext(Dispatchers.IO) {
        val tweetId = extractTweetId(tweetUrl)
            ?: throw ParseException("无法从链接中提取推文 ID：$tweetUrl")

        val errors = mutableListOf<String>()

        try {
            return@withContext parseBySyndication(tweetUrl, tweetId)
        } catch (e: Exception) {
            errors.add("syndication: ${e.message}")
        }

        try {
            return@withContext parseByFxtwitter(tweetUrl, tweetId)
        } catch (e: Exception) {
            errors.add("fxtwitter: ${e.message}")
        }

        throw ParseException(
            "两个解析通道均失败：${errors.joinToString("；")}" +
                "（若推文为 NSFW 或整账号年龄受限，可能无法免登录获取）"
        )
    }

    /** 通道 1：X syndication 公开接口 */
    private fun parseBySyndication(tweetUrl: String, tweetId: String): ParseResult {
        val apiUrl = "https://cdn.syndication.twimg.com/tweet-result?id=$tweetId&token=x"
        val request = Request.Builder()
            .url(apiUrl)
            .header("User-Agent", "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36")
            .header("Referer", "https://platform.twitter.com/")
            .build()

        val body = httpGet(request)
        return parseJson(tweetUrl, tweetId, body)
    }

    /** 通道 2：FxTwitter 公共 API（对敏感/NSFW 内容覆盖更好） */
    private fun parseByFxtwitter(tweetUrl: String, tweetId: String): ParseResult {
        val apiUrl = "https://api.fxtwitter.com/status/$tweetId"
        val request = Request.Builder()
            .url(apiUrl)
            .header("User-Agent", "XVideoDownloader/1.0")
            .build()

        val body = httpGet(request)
        return parseFxtwitterJson(tweetUrl, tweetId, body)
    }

    private fun httpGet(request: Request): String = try {
        client.newCall(request).execute().use { resp ->
            if (!resp.isSuccessful) throw ParseException("接口返回 HTTP ${resp.code}")
            resp.body?.string() ?: throw ParseException("接口返回空内容")
        }
    } catch (e: ParseException) {
        throw e
    } catch (e: Exception) {
        throw ParseException("网络请求失败（请确认代理已开启）：${e.message}")
    }

    /** 解析接口返回的 JSON（独立出来便于单元测试） */
    fun parseJson(tweetUrl: String, tweetId: String, json: String): ParseResult {
        val root = JSONObject(json)

        val author = root.optJSONObject("user")?.optString("name").orEmpty()
        val text = root.optString("text").orEmpty().take(60)
        val title = if (text.isBlank()) "$author 的视频" else "$author：$text"

        val media = root.optJSONArray("mediaDetails")
            ?: root.optJSONArray("media")
            ?: throw ParseException("该推文中没有检测到媒体内容")

        for (i in 0 until media.length()) {
            val item = media.optJSONObject(i) ?: continue
            if (!item.optString("type").contains("video") &&
                item.optString("type") != "animated_gif") continue

            val videoInfo = item.optJSONObject("video_info") ?: continue
            val durationMs = videoInfo.optLong("duration_millis", 0L)
            val poster = item.optString("media_url_https").ifBlank { null }

            // 收集所有 mp4 直链，按码率降序
            val variants = videoInfo.optJSONArray("variants")
                ?.let { arr ->
                    (0 until arr.length()).mapNotNull { j ->
                        val v = arr.optJSONObject(j) ?: return@mapNotNull null
                        val contentType = v.optString("content_type")
                        val url = v.optString("url")
                        if (contentType != "video/mp4" || url.isBlank()) return@mapNotNull null
                        VideoVariant(
                            quality = parseQuality(url),
                            bitrate = v.optInt("bitrate", 0),
                            url = url
                        )
                    }
                }
                .orEmpty()
                .sortedByDescending { it.bitrate }
                .distinctBy { it.bitrate }

            if (variants.isNotEmpty()) {
                return ParseResult(
                    tweetUrl = tweetUrl,
                    title = title,
                    author = author,
                    thumbnailUrl = poster,
                    posterUrl = poster,
                    durationMs = durationMs,
                    variants = variants
                )
            }
        }
        throw ParseException("推文中没有可下载的视频（可能是纯图片或内容受限）")
    }

    /**
     * 解析 FxTwitter API 返回的 JSON：
     * { code, message, tweet: { author: {name, screen_name}, text,
     *   media: { photos: [...], videos: [{url, thumbnail_url, width, height, duration}] } } }
     */
    fun parseFxtwitterJson(tweetUrl: String, tweetId: String, json: String): ParseResult {
        val root = JSONObject(json)
        val code = root.optInt("code", 0)
        val tweet = root.optJSONObject("tweet")
            ?: throw ParseException("接口返回异常（HTTP $code）：${root.optString("message")}")

        val author = tweet.optJSONObject("author")?.optString("name").orEmpty()
        val text = tweet.optString("text").orEmpty().take(60)
        val title = if (text.isBlank()) "$author 的视频" else "$author：$text"
        val sensitive = tweet.optBoolean("sensitive", false)

        val media = tweet.optJSONObject("media")
            ?: throw ParseException(
                if (sensitive) "推文为敏感内容但接口未返回媒体" else "推文中没有媒体内容"
            )

        val videos = media.optJSONArray("videos")
        if (videos == null || videos.length() == 0) {
            throw ParseException("推文中没有可下载的视频（可能是纯图片）")
        }

        val variants = (0 until videos.length()).mapNotNull { i ->
            val v = videos.optJSONObject(i) ?: return@mapNotNull null
            val url = v.optString("url")
            if (url.isBlank()) return@mapNotNull null
            val height = v.optInt("height", 0)
            VideoVariant(
                quality = if (height > 0) "${height}p" else "原始画质",
                bitrate = v.optInt("bitrate", height), // 无码率时用高度近似排序
                url = url
            )
        }.sortedByDescending { it.bitrate }
            .distinctBy { it.url }

        val poster = videos.optJSONObject(0)?.optString("thumbnail_url")?.ifBlank { null }

        if (variants.isEmpty()) throw ParseException("视频直链为空")
        return ParseResult(
            tweetUrl = tweetUrl,
            title = title,
            author = author,
            thumbnailUrl = poster,
            posterUrl = poster,
            durationMs = 0L,
            variants = variants
        )
    }

    /** 从直链文件名推算清晰度标签，如 /video/1280x720/... → 720p */
    private fun parseQuality(url: String): String {
        val m = Pattern.compile("/video/(\\d+)x(\\d+)/").matcher(url)
        if (m.find()) {
            val h = m.group(2)!!.toInt()
            return "${h}p"
        }
        // 兜底：按码率估算
        return "unknown"
    }
}
