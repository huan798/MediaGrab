package com.mediagrab.downloader.parser

import android.content.Context
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * Pixiv 插画/图集解析器（纯 OkHttp，匿名免 Cookie）。
 * 链路：www.pixiv.net/ajax/illust/{id}（元数据）+ /ajax/illust/{id}/pages（每页原图）。
 * 未登录仅能拿公开作品（部分 R-18/受限作品需登录 Cookie，接口会报错并给出提示）。
 * 原图在 i.pximg.net，下载与预览都必须带 Referer: https://www.pixiv.net/。
 */
object PixivParser {

    private const val TAG = "PixivParser"
    private const val UA =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
            "(KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
    private const val REFERER = "https://www.pixiv.net/"

    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .build()

    fun isPixivLink(url: String): Boolean = url.contains("pixiv.net")

    fun extractIllustId(text: String): String? =
        Regex("/artworks/(\\d+)").find(text)?.groupValues?.get(1)
            ?: Regex("/i/(\\d+)").find(text)?.groupValues?.get(1)
            ?: Regex("[?&]illust_id=(\\d+)").find(text)?.groupValues?.get(1)

    suspend fun parse(context: Context, link: String): ParseResult = withContext(Dispatchers.IO) {
        val url = cleanUrl(link.trim())
        val id = extractIllustId(url) ?: throw ParseException("未能从链接中提取 Pixiv 作品 ID")
        val ajax = fetchJson("https://www.pixiv.net/ajax/illust/$id")
        if (ajax.optBoolean("error", false)) {
            throw ParseException(pixivErrorMessage(ajax.optString("message")))
        }
        val body = ajax.optJSONObject("body") ?: throw ParseException("Pixiv 未返回作品数据")
        if (body.optInt("illustType", 0) == 2) throw ParseException("Pixiv 动图（ugoira）暂不支持下载")

        var photos = emptyList<PhotoItem>()
        try {
            val pages = fetchJson("https://www.pixiv.net/ajax/illust/$id/pages")
            if (!pages.optBoolean("error", false)) photos = extractPages(pages)
        } catch (e: Exception) {
            Log.w(TAG, "pages 接口失败：${e.message}")
        }
        if (photos.isEmpty()) {
            val orig = httpsify(body.optJSONObject("urls")?.optString("original").orEmpty())
            if (orig.isNotBlank()) {
                photos = listOf(PhotoItem(orig, body.optInt("width", 0), body.optInt("height", 0)))
            }
        }
        if (photos.isEmpty()) throw ParseException("该 Pixiv 作品未取到原图")

        val title = body.optString("illustTitle").ifBlank { "Pixiv 作品" }.take(60)
        val author = body.optString("userName").trim()
        val cover = httpsify(body.optJSONObject("urls")?.optString("regular").orEmpty())
            .ifBlank { photos.first().url }
        ParseResult(
            tweetUrl = link,
            title = title,
            author = author,
            thumbnailUrl = cover,
            posterUrl = cover,
            durationMs = 0L,
            variants = emptyList(),
            photos = photos,
            mediaId = "pxv$id",
            videoCovers = emptyList(),
        )
    }

    /** /ajax/illust/{id}/pages 响应 → 每页原图。 */
    internal fun extractPages(pagesJson: JSONObject): List<PhotoItem> {
        val arr = pagesJson.optJSONArray("body") ?: return emptyList()
        val out = mutableListOf<PhotoItem>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val orig = httpsify(o.optJSONObject("urls")?.optString("original").orEmpty())
            if (orig.isBlank()) continue
            out.add(PhotoItem(orig, o.optInt("width", 0), o.optInt("height", 0)))
        }
        return out
    }

    internal fun pixivErrorMessage(msg: String): String {
        val m = msg.trim()
        return when {
            m.isEmpty() -> "Pixiv 作品不存在或已删除（未登录仅支持公开作品）"
            m.contains("login", true) || m.contains("ログイン") || m.contains("登录") ->
                "该 Pixiv 作品需要登录后查看，未登录仅支持公开作品"
            else -> "Pixiv：$m"
        }
    }

    private fun fetchJson(url: String): JSONObject {
        val req = Request.Builder().url(url)
            .header("User-Agent", UA)
            .header("Referer", REFERER)
            .header("Accept", "application/json,*/*")
            .header("Accept-Language", "zh-CN,zh;q=0.9")
            .build()
        return client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) throw ParseException("Pixiv 接口 HTTP ${resp.code}")
            val text = resp.body?.string() ?: throw ParseException("Pixiv 接口返回空内容")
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
