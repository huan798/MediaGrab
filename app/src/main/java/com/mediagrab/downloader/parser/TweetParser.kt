package com.mediagrab.downloader.parser

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.util.concurrent.TimeUnit
import java.util.regex.Pattern

/** 一档可下载的视频清晰度 */
data class VideoVariant(
    val quality: String,   // 显示用，如 "720p"
    val bitrate: Int,      // 排序用
    val url: String,       // mp4 直链；DASH 时为纯视频流地址
    val group: Int = 0,    // 所属视频序号（图集多视频时 0,1,2...；单视频恒为 0）
    val audioUrl: String? = null, // DASH 音频流地址；非空表示需要合成后再入库
    val isHls: Boolean = false,   // HLS(m3u8) 地址：预览走 ExoPlayer HLS，下载走 downloadHls
    val realBitrateBps: Int = 0,  // 真实码率（bps），未知或仅排序权重时为 0
)

/** 一张静态图片（已升级为原图直链） */
data class PhotoItem(
    val url: String,
    val width: Int = 0,    // 原始尺寸，用于卡片布局比例；拿不到就为 0
    val height: Int = 0,
)

/** 一条推文的解析结果 */
data class ParseResult(
    val tweetUrl: String,
    val title: String,          // 作者 + 推文文本摘要
    val author: String,
    val thumbnailUrl: String?,  // 封面图
    val posterUrl: String?,     // 播放器封面帧
    val durationMs: Long,
    val variants: List<VideoVariant>,
    val photos: List<PhotoItem> = emptyList(),
    val mediaId: String? = null, // 平台作品 ID（解析器已知时提供，供文件命名）
    val videoCovers: List<String> = emptyList(), // 按视频序号的封面图（多视频网格用）
) {
    val isSuccess: Boolean get() = variants.isNotEmpty() || photos.isNotEmpty()
}

class ParseException(message: String) : Exception(message)

/**
 * 纯客户端解析器：syndication 快通道 + 多通道并行兜底，无需登录/Cookie。
 * 可选接入 cobalt 兼容自定义后端作为第四通道。
 */
object TweetParser {

    /**
     * 内置公共 cobalt 实例（第四通道默认开启，无需任何配置）。
     * 实例来源 cobalt.directory，实测支持 X/Twitter 且无鉴权。
     * 通道只参与并行竞争，实例失效不影响其余通道。
     */
    private val DEFAULT_COBALT_BACKENDS = listOf("https://cobaltapi.cjs.nz")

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

    /** 把 pbs.twimg.com 媒体地址升级为原图（name=orig 拿无压缩原图） */
    private fun originalPhotoUrl(raw: String): String {
        val base = raw.substringBefore('?')
        return if (base.contains("pbs.twimg.com") || base.contains("ton.twimg.com")) {
            "$base?name=orig"
        } else raw
    }

    /**
     * 解析单条推文，全程无需登录/Cookie：
     *   快通道：X syndication 公开接口（cdn.syndication.twimg.com，覆盖公开普通推文）
     *   兜底通道【并行竞争，任一成功即返回】：
     *     - FxTwitter 公共 API（后端 Elongator 可拿到部分敏感/NSFW 内容）
     *     - VxTwitter 公共 API（NSFW 覆盖与 FxTwitter 互补）
     *     - cobalt 兼容后端（内置公共实例默认启用；设置里可另填自建后端叠加）
     */
    suspend fun parse(tweetUrl: String, cobaltBase: String? = null): ParseResult =
        withContext(Dispatchers.IO) {
            val tweetId = extractTweetId(tweetUrl)
                ?: throw ParseException("无法从链接中提取推文 ID：$tweetUrl")

            val errors = mutableListOf<String>()

            try {
                return@withContext parseBySyndication(tweetUrl, tweetId)
            } catch (e: Exception) {
                errors.add("syndication: ${e.message}")
            }

            // 兜底通道并行竞争：最先成功者胜出，其余取消（比串行快一倍以上）
            val attempts = mutableListOf(
                "fxtwitter" to { parseByFxtwitter(tweetUrl, tweetId) },
                "vxtwitter" to { parseByVxtwitter(tweetUrl, tweetId) },
            )
            // 内置 cobalt 公共实例：默认启用
            DEFAULT_COBALT_BACKENDS.forEach { base ->
                attempts.add("cobalt" to { parseByCobalt(tweetUrl, base) })
            }
            // 设置页自定义 cobalt 后端：额外叠加通道，与内置实例并行竞争
            cobaltBase?.takeIf { it.isNotBlank() }?.let {
                attempts.add("cobalt自定义" to { parseByCobalt(tweetUrl, it) })
            }

            coroutineScope {
                val pending = attempts
                    .map { (name, fn) -> name to async { runCatching { fn() } } }
                    .toMutableList()

                while (pending.isNotEmpty()) {
                    val (idx, result) = select<Pair<Int, Result<ParseResult>>> {
                        pending.forEachIndexed { i, (_, deferred) ->
                            deferred.onAwait { i to it }
                        }
                    }
                    val failedName = pending[idx].first
                    pending.removeAt(idx)

                    result.getOrNull()?.let { parsed ->
                        pending.forEach { (_, deferred) -> deferred.cancel() }
                        return@coroutineScope parsed
                    }
                    result.exceptionOrNull()?.let {
                        errors.add("$failedName: ${it.message}")
                    }
                }
                throw ParseException(
                    "所有解析通道均失败：${errors.joinToString("；")}" +
                        "（若推文已删除、受保护或强年龄限制，可能无法免登录获取）"
                )
            }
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
            .header("User-Agent", "MediaGrab/1.0")
            .build()

        val body = httpGet(request)
        return parseFxtwitterJson(tweetUrl, tweetId, body)
    }

    /** 通道 3：VxTwitter 公共 API（NSFW 覆盖与 FxTwitter 互补） */
    private fun parseByVxtwitter(tweetUrl: String, tweetId: String): ParseResult {
        val apiUrl = "https://api.vxtwitter.com/Twitter/status/$tweetId"
        val request = Request.Builder()
            .url(apiUrl)
            .header("User-Agent", "MediaGrab/1.0")
            .build()

        val body = httpGet(request)
        return parseVxtwitterJson(tweetUrl, tweetId, body)
    }

    /** 通道 4：cobalt 兼容自定义后端（github.com/imputnet/cobalt，设置里可配地址） */
    private fun parseByCobalt(tweetUrl: String, baseUrl: String): ParseResult {
        val base = baseUrl.trim().trimEnd('/')
        val payload = JSONObject().apply {
            put("url", tweetUrl)
            put("videoQuality", "max")
            put("filenameStyle", "basic")
        }
        val request = Request.Builder()
            .url("$base/")
            .header("Accept", "application/json")
            .header("Content-Type", "application/json")
            .post(payload.toString().toRequestBody("application/json".toMediaType()))
            .build()

        val body = httpGet(request)
        return parseCobaltJson(tweetUrl, body)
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

        // 多视频推文：所有视频媒体都收集，标签加"视频N·"前缀；单视频保持原有档位标签
        val videoItems = (0 until media.length()).mapNotNull { media.optJSONObject(it) }
            .filter {
                it.optString("type").contains("video") || it.optString("type") == "animated_gif"
            }
        val multi = videoItems.size > 1

        // 静态图片：全部收集，升级原图直链
        val photoItems = (0 until media.length()).mapNotNull { media.optJSONObject(it) }
            .filter { it.optString("type") == "photo" }
            .map { m ->
                val info = m.optJSONObject("original_info")
                val sizes = m.optJSONObject("sizes")?.optJSONObject("large")
                PhotoItem(
                    url = originalPhotoUrl(m.optString("media_url_https")),
                    width = info?.optInt("w", 0) ?: sizes?.optInt("w", 0) ?: 0,
                    height = info?.optInt("h", 0) ?: sizes?.optInt("h", 0) ?: 0,
                )
            }

        for ((idx, item) in videoItems.withIndex()) {
            val videoInfo = item.optJSONObject("video_info") ?: continue
            val durationMs = videoInfo.optLong("duration_millis", 0L)
            val poster = item.optString("media_url_https").ifBlank { null }
            val prefix = if (multi) "视频${idx + 1} · " else ""

            // 收集所有 mp4 直链，按码率降序
            val variants = videoInfo.optJSONArray("variants")
                ?.let { arr ->
                    (0 until arr.length()).mapNotNull { j ->
                        val v = arr.optJSONObject(j) ?: return@mapNotNull null
                        val contentType = v.optString("content_type")
                        val url = v.optString("url")
                        if (contentType != "video/mp4" || url.isBlank()) return@mapNotNull null
                        val br = v.optInt("bitrate", 0)
                        VideoVariant(
                            quality = "$prefix${parseQuality(url)}",
                            bitrate = br,
                            url = url,
                            realBitrateBps = br,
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
                    variants = variants,
                    photos = photoItems
                )
            }
        }
        if (photoItems.isNotEmpty()) {
            // 纯图片推文（或视频档位拿不到但图片可用）
            return ParseResult(
                tweetUrl = tweetUrl,
                title = title,
                author = author,
                thumbnailUrl = photoItems.first().url,
                posterUrl = null,
                durationMs = 0L,
                variants = emptyList(),
                photos = photoItems
            )
        }
        throw ParseException("推文中没有可下载的视频或图片（内容可能受限）")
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

        // 静态图片：photos 数组（带原始宽高）
        val photoItems = media.optJSONArray("photos")?.let { arr ->
            (0 until arr.length()).mapNotNull { i ->
                val p = arr.optJSONObject(i) ?: return@mapNotNull null
                val u = p.optString("url")
                if (u.isBlank()) null else PhotoItem(
                    url = originalPhotoUrl(u),
                    width = p.optInt("width", 0),
                    height = p.optInt("height", 0),
                )
            }
        }.orEmpty()

        if ((videos == null || videos.length() == 0)) {
            if (photoItems.isNotEmpty()) {
                // 纯图片推文
                return ParseResult(
                    tweetUrl = tweetUrl,
                    title = title,
                    author = author,
                    thumbnailUrl = photoItems.first().url,
                    posterUrl = null,
                    durationMs = 0L,
                    variants = emptyList(),
                    photos = photoItems
                )
            }
            throw ParseException("推文中没有可下载的媒体内容")
        }

        val multi = videos.length() > 1
        val variants = (0 until videos.length()).mapNotNull { i ->
            val v = videos.optJSONObject(i) ?: return@mapNotNull null
            val url = v.optString("url")
            if (url.isBlank()) return@mapNotNull null
            val height = v.optInt("height", 0)
            val label = if (height > 0) "${height}p" else "原始画质"
            val realBr = v.optInt("bitrate", 0)
            VideoVariant(
                quality = if (multi) "视频${i + 1} · $label" else label,
                bitrate = if (realBr > 0) realBr else height, // 无码率时用高度近似排序
                url = url,
                realBitrateBps = realBr,
            )
        }.sortedByDescending { it.bitrate }
            .distinctBy { it.url }

        val poster = videos.optJSONObject(0)?.optString("thumbnail_url")?.ifBlank { null }

        if (variants.isEmpty() && photoItems.isEmpty()) throw ParseException("视频直链为空")
        return ParseResult(
            tweetUrl = tweetUrl,
            title = title,
            author = author,
            thumbnailUrl = poster,
            posterUrl = poster,
            durationMs = 0L,
            variants = variants,
            photos = photoItems
        )
    }

    /**
     * 解析 VxTwitter API 返回的 JSON：
     * { user_name, user_screen_name, text, possibly_sensitive,
     *   media_extended: [{type, url, size:{width,height}, duration_millis}], mediaURLs: [...] }
     */
    fun parseVxtwitterJson(tweetUrl: String, tweetId: String, json: String): ParseResult {
        val root = JSONObject(json)

        val author = root.optString("user_name").ifBlank { root.optString("user_screen_name") }
        val text = root.optString("text").orEmpty().take(60)
        val title = if (text.isBlank()) "$author 的视频" else "$author：$text"
        val sensitive = root.optBoolean("possibly_sensitive", false)

        val media = root.optJSONArray("media_extended")
            ?: throw ParseException("接口未返回媒体内容")

        // 多视频推文：收集全部视频条目，图片跳过
        val videoEntries = (0 until media.length()).mapNotNull { media.optJSONObject(it) }
            .filter { it.optString("url").isNotBlank() && it.optString("type") != "photo" }
        val multi = videoEntries.size > 1

        // 静态图片
        val photoItems = (0 until media.length()).mapNotNull { media.optJSONObject(it) }
            .filter { it.optString("type") == "photo" && it.optString("url").isNotBlank() }
            .map { PhotoItem(originalPhotoUrl(it.optString("url"))) }

        val variants = videoEntries.mapIndexed { i, m ->
            val url = m.optString("url")
            val size = m.optJSONObject("size")
            val height = size?.optInt("height", 0) ?: 0
            val label = if (height > 0) "${height}p" else "原始画质"
            VideoVariant(
                quality = if (multi) "视频${i + 1} · $label" else label,
                bitrate = height, // 用高度近似排序
                url = url
            )
        }.sortedByDescending { it.bitrate }
            .distinctBy { it.url }

        if (variants.isEmpty() && photoItems.isNotEmpty()) {
            return ParseResult(
                tweetUrl = tweetUrl,
                title = title,
                author = author,
                thumbnailUrl = photoItems.first().url,
                posterUrl = null,
                durationMs = 0L,
                variants = emptyList(),
                photos = photoItems
            )
        }
        if (variants.isEmpty()) {
            throw ParseException(if (sensitive) "敏感内容未返回媒体" else "推文中没有可下载的媒体内容")
        }
        return ParseResult(
            tweetUrl = tweetUrl,
            title = title,
            author = author,
            thumbnailUrl = null,
            posterUrl = null,
            durationMs = media.optJSONObject(0)?.optLong("duration_millis", 0L) ?: 0L,
            variants = variants,
            photos = photoItems
        )
    }

    /** 从直链推算清晰度标签：匹配 URL 中的 宽x高（兼容 /video/WxH/ 与 /vid/avc1/WxH/ 两种路径） */
    private fun parseQuality(url: String): String {
        val m = Pattern.compile("(\\d{3,4})x(\\d{3,4})").matcher(url)
        if (m.find()) {
            return "${m.group(2)}p"
        }
        return "unknown"
    }

    /**
     * 解析 cobalt 兼容后端的 JSON 响应：
     *   {"status":"tunnel"/"redirect","url":"...mp4"}            单视频（后端已选最高画质）
     *   {"status":"picker","picker":[{"type":"video","url":..}]}  多视频
     *   {"status":"error","error":{"code":...}}
     */
    fun parseCobaltJson(tweetUrl: String, json: String): ParseResult {
        val root = JSONObject(json)
        val tweetId = extractTweetId(tweetUrl) ?: "video"
        val author = "推文 $tweetId"

        val IMAGE_EXT = Regex("""\.(jpe?g|png|webp|gif)(\?|$)""", RegexOption.IGNORE_CASE)

        return when (root.optString("status")) {
            "tunnel", "redirect", "stream" -> {
                val url = root.optString("url")
                if (url.isBlank()) throw ParseException("后端未返回媒体地址")
                // 后端返回图片直链时按图片处理（不套视频播放器）
                if (IMAGE_EXT.containsMatchIn(url)) {
                    ParseResult(
                        tweetUrl = tweetUrl,
                        title = author,
                        author = author,
                        thumbnailUrl = null,
                        posterUrl = null,
                        durationMs = 0L,
                        variants = emptyList(),
                        photos = listOf(PhotoItem(url)),
                    )
                } else {
                    ParseResult(
                        tweetUrl = tweetUrl,
                        title = author,
                        author = author,
                        thumbnailUrl = null,
                        posterUrl = null,
                        durationMs = 0L,
                        variants = listOf(VideoVariant("原画", 999999, url)),
                    )
                }
            }
            "picker" -> {
                val arr = root.optJSONArray("picker")
                    ?: throw ParseException("后端 picker 响应异常")
                val variants = (0 until arr.length()).mapNotNull { i ->
                    val item = arr.optJSONObject(i) ?: return@mapNotNull null
                    val url = item.optString("url")
                    if (url.isBlank() || item.optString("type") == "photo") return@mapNotNull null
                    VideoVariant("视频${i + 1}", 999999 - i, url)
                }
                val photos = (0 until arr.length()).mapNotNull { i ->
                    val item = arr.optJSONObject(i) ?: return@mapNotNull null
                    if (item.optString("type") == "photo") PhotoItem(item.optString("url")) else null
                }
                if (variants.isEmpty() && photos.isNotEmpty()) {
                    return ParseResult(
                        tweetUrl = tweetUrl,
                        title = author,
                        author = author,
                        thumbnailUrl = null,
                        posterUrl = null,
                        durationMs = 0L,
                        variants = emptyList(),
                        photos = photos,
                    )
                }
                if (variants.isEmpty()) throw ParseException("后端未返回可下载的媒体")
                ParseResult(
                    tweetUrl = tweetUrl,
                    title = author,
                    author = author,
                    thumbnailUrl = null,
                    posterUrl = null,
                    durationMs = 0L,
                    variants = variants,
                    photos = photos,
                )
            }
            "error" -> throw ParseException(
                "后端返回错误：${root.optJSONObject("error")?.optString("code") ?: "unknown"}"
            )
            else -> throw ParseException(
                "后端返回未知状态：${root.optString("status").ifBlank { "空" }}"
            )
        }
    }
}
