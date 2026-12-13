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
 * 纯客户端解析器：走 X 公开 syndication 接口，无需登录。
 *
 * 接口：
 *   https://cdn.syndication.twimg.com/tweet-result?id=<tweetId>&token=x
 * 返回 JSON 中 video variants 位于 mediaDetails[].video_info.variants。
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

    /** 解析单条推文 */
    suspend fun parse(tweetUrl: String): ParseResult = withContext(Dispatchers.IO) {
        val tweetId = extractTweetId(tweetUrl)
            ?: throw ParseException("无法从链接中提取推文 ID：$tweetUrl")

        val apiUrl = "https://cdn.syndication.twimg.com/tweet-result?id=$tweetId&token=x"
        val request = Request.Builder()
            .url(apiUrl)
            .header("User-Agent", "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36")
            .header("Referer", "https://platform.twitter.com/")
            .build()

        val body = try {
            client.newCall(request).execute().use { resp ->
                if (!resp.isSuccessful) throw ParseException("接口返回 ${resp.code}")
                resp.body?.string() ?: throw ParseException("接口返回空内容")
            }
        } catch (e: ParseException) {
            throw e
        } catch (e: Exception) {
            throw ParseException("网络请求失败（可能需要代理才能访问 X）：${e.message}")
        }

        parseJson(tweetUrl, tweetId, body)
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
