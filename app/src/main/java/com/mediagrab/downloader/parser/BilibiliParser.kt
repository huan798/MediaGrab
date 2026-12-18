package com.mediagrab.downloader.parser

import android.content.Context
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.net.URLEncoder
import java.security.MessageDigest
import java.util.TreeMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

/**
 * 哔哩哔哩解析器 —— 参考 SocialSisterYi/bilibili-API-collect：
 *
 * 视频流程（纯 OkHttp，无登录、无 Cookie 方案）：
 *   1. b23.tv 短链 302 解析出 BV 号（支持 ?p= 分P）
 *   2. x/web-interface/view 公开接口拿标题/封面/cid/分P/时长
 *   3. playurl（wbi 签名）两档 MP4 直链（durl，服务端已合成，DownloadManager 直下）：
 *      - platform=html5 + high_quality=1 → 720P（未登录可得的最高画质）
 *      - platform=pc + qn=32 → 360P 流畅档
 *   未登录 DASH 只有 480P（1080P 需登录 Cookie，按需求排除），故不采用 DASH。
 *
 * 图文动态（opus 相簿）流程：WebView 读 __INITIAL_STATE__ 递归收集
 * pictures 数组（图片直链）；若动态实为视频（archive）则递归走视频流程。
 */
object BilibiliParser {

    private const val TAG = "BilibiliParser"
    private const val DESKTOP_UA =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
            "(KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36"
    private const val REFERER = "https://www.bilibili.com/"

    /** wbi 参数重排表（bilibili-API-collect 官方常量） */
    private val MIXIN_KEY_ENC_TAB = intArrayOf(
        46, 47, 18, 2, 53, 8, 23, 32, 15, 50, 10, 31, 58, 3, 45, 35,
        27, 43, 5, 49, 33, 9, 42, 19, 29, 28, 14, 39, 12, 38, 41, 13,
        37, 48, 7, 16, 24, 55, 40, 61, 26, 17, 0, 1, 60, 51, 30, 4,
        22, 25, 54, 21, 56, 59, 6, 63, 57, 62, 11, 36, 20, 34, 44, 52,
    )

    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .build()

    private val opusMutex = Mutex()
    private val opusEngine = WebStateEngine(timeoutMs = 30_000)
    private val seq = AtomicLong(0)

    @Volatile private var wbiMixinKey: String? = null
    @Volatile private var wbiFetchedAt: Long = 0L
    @Volatile private var buvid3: String? = null

    fun isBilibiliLink(url: String): Boolean =
        url.contains("bilibili.com") || url.contains("b23.tv")

    /** 提取 BV 号 */
    fun extractBvid(text: String): String? =
        Regex("BV[0-9A-Za-z]{10}").find(text)?.value

    /** 提取图文动态/相簿 ID（opus 或 dynamic 页） */
    fun extractOpusId(text: String): String? =
        Regex("/(?:opus|dynamic)/([0-9]{10,})").find(text)?.groupValues?.get(1)

    fun isOpusLink(url: String): Boolean =
        url.contains("/opus/") || url.contains("/dynamic/")

    suspend fun parse(context: Context, link: String): ParseResult = withContext(Dispatchers.IO) {
        val url = resolveLink(link.trim())
        val bangumi = extractBangumi(url)
        when {
            bangumi != null -> parseBangumi(originLink = link, epId = bangumi.first, seasonId = bangumi.second)
            isOpusLink(url) -> parseOpus(context, link, url)
            extractBvid(url) != null -> parseVideo(link, url)
            else -> parseOpus(context, link, url)
        }
    }

    // ── 番剧/纪录片/综艺/影视（PGC）流程 ────────────────────────

    /**
     * PGC 专页链接 → (epId, seasonId)，二者至少有一个：
     *   b23.tv/ep271783 → 302 到 /bangumi/play/ep271783（单集入口）
     *   b23.tv/ss317366 → 302 到 /bangumi/play/ss317366（整季入口，电影/综艺分享常见格式）
     */
    fun extractBangumi(url: String): Pair<String?, String?>? {
        val ep = Regex("/bangumi/play/ep(\\d+)").find(url)?.groupValues?.get(1)
            ?: Regex("b23\\.tv/ep(\\d+)").find(url)?.groupValues?.get(1)
        val ss = Regex("/bangumi/play/ss(\\d+)").find(url)?.groupValues?.get(1)
            ?: Regex("b23\\.tv/ss(\\d+)").find(url)?.groupValues?.get(1)
        return if (ep != null || ss != null) Pair(ep, ss) else null
    }

    /**
     * 纪录片/番剧/综艺/影视（PGC）统一流程：
     *   1. pgc/view/web/season（ep_id / season_id 二选一）拿分集信息（标题/封面/cid）
     *   2. pgc/player/web/playurl 拿流。接口文档明确 ep_id 与 cid 二选一即可，
     *      实测无 cid 请求可用（单集影视/纪录片 episodes 常为空，无 cid 是唯一路径）。
     *   - 免费集：DASH 完整正片（按内容给档，最高 1080P）→ DASH 合成
     *   - 会员专享集：is_preview=1，未登录仅下发 6 分钟 360P 试看 durl →
     *     依旧可下载，画质标注「试看片段」明确告知
     */
    private fun parseBangumi(originLink: String, epId: String?, seasonId: String?): ParseResult {
        val seasonUrl = if (epId != null) {
            "https://api.bilibili.com/pgc/view/web/season?ep_id=$epId"
        } else {
            "https://api.bilibili.com/pgc/view/web/season?season_id=$seasonId"
        }
        val season = getJson(seasonUrl, REFERER, buvid())
        if (season.optInt("code") != 0) {
            throw ParseException("影视/纪录片信息获取失败（code=${season.optInt("code")}）")
        }
        val result = season.optJSONObject("result") ?: throw ParseException("接口返回异常")
        val seasonTitle = result.optString("title", "B站影视").take(40)
        val episodes = result.optJSONArray("episodes")

        // 定位目标分集：ep 入口优先精确匹配；ss 入口取第一集（正片）。
        // episodes 可能为空（单集电影/纪录片），此时走无 cid playurl 兜底
        var ep: JSONObject? = null
        if (episodes != null && episodes.length() > 0) {
            for (i in 0 until episodes.length()) {
                val e = episodes.optJSONObject(i) ?: continue
                if (epId == null || e.optLong("id", 0L).toString() == epId) { ep = e; break }
            }
            ep = ep ?: episodes.optJSONObject(0)
        }
        val targetEpId = ep?.optLong("id", 0L)?.takeIf { it > 0 }?.toString() ?: epId
        if (targetEpId == null) throw ParseException("未找到对应分集")
        val cid = ep?.optLong("cid", 0L)?.takeIf { it > 0 }
        if (ep?.optJSONObject("rights")?.optInt("area_limit", 0) == 1) {
            throw ParseException("该内容受地区版权限制，当前地区无法观看")
        }
        val epTitle = ep?.let {
            (it.optString("long_title", "").ifBlank { it.optString("title", "") }).take(25)
        } ?: ""
        val pic = httpsUrl(
            ep?.optString("cover", "")?.ifBlank { null }
                ?: result.optString("cover", "").ifBlank { null },
        )

        val play = getJson(
            "https://api.bilibili.com/pgc/player/web/playurl" +
                "?ep_id=$targetEpId" + (cid?.let { "&cid=$it" } ?: "") +
                "&qn=80&fnval=4048&fnver=0&fourk=1&try_look=1",
            REFERER, buvid(),
        )
        val playCode = play.optInt("code")
        if (playCode != 0) {
            val msg = play.optString("message", "")
            throw ParseException(
                when {
                    playCode == -10403 ->
                        if (msg.contains("地区")) "该内容受地区版权限制，当前地区无法观看"
                        else "会员专享内容，未登录无法获取（连试看片段也未下发）"
                    playCode == -404 -> "内容不存在或已下架"
                    else -> "播放地址获取失败（code=$playCode $msg）"
                },
            )
        }
        val res = play.optJSONObject("result") ?: throw ParseException("接口返回异常")
        val preview = res.optInt("is_preview", 0) == 1

        val variants = mutableListOf<VideoVariant>()

        // 免登录 1080P：PGC 接口匿名只下发 480P/360P（dash 仅 [16,32]），
        // 但番剧/纪录片每集有独立 aid，用 UGC playurl + try_look=1（avid+cid）可拿 1080P DASH
        // （实测免费/限免集 → dash [16,32,64,80]；会员专享集 UGC 返回 -404，只能 PGC 试看）
        if (!preview) {
            val epAid = ep?.optLong("aid", 0L)?.takeIf { it > 0L }
            if (epAid != null && cid != null) {
                try {
                    val ugc = getJson(
                        "https://api.bilibili.com/x/player/playurl" +
                            "?avid=$epAid&cid=$cid&qn=80&fnval=4048&fnver=0&fourk=1&try_look=1",
                        REFERER, buvid(),
                    )
                    if (ugc.optInt("code") == 0) {
                        dashVariant(ugc.optJSONObject("data")?.optJSONObject("dash"))?.let { variants.add(it) }
                    } else {
                        Log.w(TAG, "番剧 UGC try_look 未放行（code=${ugc.optInt("code")}）")
                    }
                } catch (e: Exception) {
                    Log.w(TAG, "番剧 UGC try_look 失败：${e.message}")
                }
            }
            // PGC 自身 DASH 兜底（免费集匿名仅 480P/360P）
            if (variants.isEmpty()) {
                dashVariant(res.optJSONObject("dash"))?.let { variants.add(it) }
            }
        }

        // durl（试看片段；或 DASH 不可用时的兜底）
        val durl = res.optJSONArray("durl")
        var previewMs = 0L
        if (durl != null && durl.length() > 0) {
            val seg0 = durl.optJSONObject(0)
            for (i in 0 until durl.length()) {
                previewMs += durl.optJSONObject(i)?.optLong("length", 0L) ?: 0L
            }
            val u = httpsUrl(
                pickUrl(seg0?.optString("url"), seg0?.optJSONArray("backup_url")).orEmpty(),
            ).orEmpty()
            if (u.isNotBlank()) {
                val q = res.optInt("quality", 0)
                val desc = when (q) {
                    32 -> "480P"
                    16 -> "360P"
                    6 -> "240P"
                    else -> "${q}P"
                }
                val label = if (preview) "试看片段（会员专享）$desc" else "${desc} MP4"
                variants.add(VideoVariant(quality = label, bitrate = q, url = u))
            }
        }

        if (variants.isEmpty()) throw ParseException("未能获取正片流（会员专享或风控限制）")
        val title = (seasonTitle + (if (epTitle.isNotBlank()) " $epTitle" else "")).take(60)
        return ParseResult(
            tweetUrl = originLink,
            title = title,
            author = result.optJSONObject("up_info")?.optString("uname", "").orEmpty(),
            thumbnailUrl = pic,
            posterUrl = pic,
            durationMs = if (preview) previewMs else ep?.optLong("duration", 0L) ?: 0L,
            variants = variants,
            mediaId = "ep$targetEpId",
            videoCovers = listOfNotNull(pic),
        )
    }

    // ── 视频流程 ────────────────────────────────────────────────

    private fun parseVideo(originLink: String, pageUrl: String): ParseResult {
        val bvid = extractBvid(pageUrl)
            ?: throw ParseException("未能从链接中提取 BV 号：$pageUrl")
        val page = Regex("[?&]p=(\\d+)").find(pageUrl)?.groupValues?.get(1)?.toIntOrNull() ?: 1

        // 元数据：标题/封面/分P/时长
        val view = getJson(
            "https://api.bilibili.com/x/web-interface/view?bvid=$bvid", REFERER, null,
        )
        if (view.optInt("code") != 0) {
            throw ParseException("视频不存在或已被下架（code=${view.optInt("code")}）")
        }
        val data = view.optJSONObject("data") ?: throw ParseException("接口返回异常")
        val title = data.optString("title", "B站视频").take(60)
        val author = data.optJSONObject("owner")?.optString("name", "").orEmpty()
        val pic = httpsUrl(data.optString("pic", "").ifBlank { null })
        val durationSec = data.optLong("duration", 0L)
        val pages = data.optJSONArray("pages")
        val cid = if (pages != null && page <= pages.length()) {
            pages.optJSONObject(page - 1)?.optLong("cid", 0L) ?: data.optLong("cid", 0L)
        } else data.optLong("cid", 0L)
        if (cid <= 0) throw ParseException("未能确定视频 cid")

        val variants = mutableListOf<VideoVariant>()

        // 第一优先：try_look DASH（yt-dlp/BBDown 同款免登录方案，最高 1080P）
        // 非 WBI 老接口 + try_look=1 + fnval=4048：匿名可拿 DASH 视频档 [16,32,64,80]
        try {
            val json = getJson(
                "https://api.bilibili.com/x/player/playurl" +
                    "?bvid=$bvid&cid=$cid&qn=80&fnval=4048&fnver=0&fourk=1&try_look=1",
                REFERER, buvid(),
            )
            if (json.optInt("code") == 0) {
                dashVariant(json.optJSONObject("data")?.optJSONObject("dash"))
                    ?.takeIf { it.bitrate > 20_000_000 + 32 } // 只在比 MP4 档更高时才有意义
                    ?.let { variants.add(it) }
            }
        } catch (e: Exception) {
            Log.w(TAG, "try_look DASH 获取失败：${e.message}")
        }

        // 两档 MP4 直链（durl）：720P 主档 + 360P 流畅档（未登录上限即 720P）
        for (highQuality in listOf(true, false)) {
            try {
                val json = getPlayUrlMp4(bvid, cid, highQuality)
                val data = json.optJSONObject("data") ?: continue
                val durl = data.optJSONArray("durl") ?: continue
                if (durl.length() == 0) continue
                val seg = durl.optJSONObject(0) ?: continue
                val u = httpsUrl(
                    pickUrl(seg.optString("url"), seg.optJSONArray("backup_url")).orEmpty(),
                ).orEmpty()
                if (u.isBlank()) continue
                val q = data.optInt("quality", 0)
                // 真实清晰度名（accept_description 与 accept_quality 对齐）
                var desc = when (q) {
                    64 -> "720P 高清"
                    32 -> "480P 清晰"
                    16 -> "360P 流畅"
                    else -> "${q}P"
                }
                data.optJSONArray("accept_quality")?.let { aq ->
                    data.optJSONArray("accept_description")?.let { ad ->
                        for (i in 0 until aq.length()) {
                            if (aq.optInt(i) == q) {
                                desc = ad.optString(i, desc).replace(" ", "")
                                break
                            }
                        }
                    }
                }
                val label = "$desc MP4"
                val segSize = seg.optLong("size", 0L)
                val segLenMs = seg.optLong("length", 0L)
                val mp4Bps = if (segSize > 0L && segLenMs > 0L) {
                    ((segSize * 8000L) / segLenMs).toInt()
                } else 0
                if (variants.none { it.quality == label }) {
                    variants.add(
                        VideoVariant(
                            quality = label,
                            bitrate = if (highQuality) 10_000_000 + q else q,
                            url = u,
                            realBitrateBps = mp4Bps,
                        ),
                    )
                }
            } catch (e: Exception) {
                Log.w(TAG, "MP4 档位获取失败（high=$highQuality）：${e.message}")
            }
        }

        if (variants.isEmpty()) throw ParseException("未能获取视频流（接口风控或网络受限）")
        return ParseResult(
            tweetUrl = originLink,
            title = title,
            author = author,
            thumbnailUrl = pic,
            posterUrl = pic,
            durationMs = durationSec * 1000L,
            variants = variants,
            mediaId = bvid,
            videoCovers = listOfNotNull(pic),
        )
    }

    /** wbi 签名 playurl 拿 MP4 直链（durl，服务端已合成）；失败降级旧接口（实测同样可用） */
    private fun getPlayUrlMp4(bvid: String, cid: Long, highQuality: Boolean): JSONObject {
        val params = TreeMap<String, String>().apply {
            put("bvid", bvid)
            put("cid", cid.toString())
            put("fnval", "0")
            put("fnver", "0")
            if (highQuality) {
                put("platform", "html5")
                put("high_quality", "1")
                put("qn", "80")
            } else {
                put("platform", "pc")
                put("qn", "32")
            }
        }
        return try {
            val signed = signWbi(params)
            getJson("https://api.bilibili.com/x/player/wbi/playurl?$signed", REFERER, buvid())
        } catch (e: Exception) {
            Log.w(TAG, "wbi 签名失败，降级旧接口：${e.message}")
            val extra = if (highQuality) "&platform=html5&high_quality=1&qn=80" else "&platform=pc&qn=32"
            getJson(
                "https://api.bilibili.com/x/player/playurl?bvid=$bvid&cid=$cid&fnval=0&fnver=0$extra",
                REFERER, buvid(),
            )
        }
    }

    /** wbi 签名：参数排序过滤 → 拼 mixin key → md5 → w_rid */
    private fun signWbi(params: TreeMap<String, String>): String {
        val mixinKey = mixinKey()
        val wts = System.currentTimeMillis() / 1000
        val all = TreeMap(params).apply { put("wts", wts.toString()) }
        val query = all.entries.joinToString("&") { (k, v) ->
            val cleaned = v.replace(Regex("[!'()*]"), "")
            "$k=${URLEncoder.encode(cleaned, "UTF-8")}"
        }
        val md5 = MessageDigest.getInstance("MD5")
            .digest("$query$mixinKey".toByteArray())
            .joinToString("") { "%02x".format(it) }
        return "$query&w_rid=$md5"
    }

    private fun mixinKey(): String {
        val cached = wbiMixinKey
        if (cached != null && System.currentTimeMillis() - wbiFetchedAt < 12 * 3600_000L) {
            return cached
        }
        val nav = getJson("https://api.bilibili.com/x/web-interface/nav", REFERER, null)
        val wbiImg = nav.optJSONObject("data")?.optJSONObject("wbi_img")
            ?: throw ParseException("无法获取 wbi key（nav 接口异常）")
        val imgKey = wbiImg.optString("img_url").substringBefore('?')
            .substringAfterLast('/').substringBefore('.')
        val subKey = wbiImg.optString("sub_url").substringBefore('?')
            .substringAfterLast('/').substringBefore('.')
        val merged = imgKey + subKey
        val mixin = MIXIN_KEY_ENC_TAB.take(32)
            .mapNotNull { merged.getOrNull(it) }
            .joinToString("")
        if (mixin.length < 32) throw ParseException("wbi key 格式异常")
        wbiMixinKey = mixin
        wbiFetchedAt = System.currentTimeMillis()
        return mixin
    }

    /** 访问 bilibili.com 首页拿访客 Cookie buvid3（playurl 风控需要） */
    private fun buvid(): String {
        buvid3?.let { return it }
        return try {
            val req = Request.Builder()
                .url("https://www.bilibili.com/")
                .header("User-Agent", DESKTOP_UA)
                .build()
            client.newCall(req).execute().use { resp ->
                val c = resp.headers("Set-Cookie")
                    .firstOrNull { it.startsWith("buvid3=") }
                    ?.substringAfter("buvid3=")?.substringBefore(';')
                if (!c.isNullOrBlank()) {
                    buvid3 = c
                    c
                } else ""
            }
        } catch (_: Exception) {
            ""
        }
    }

    // ── 图文动态流程 ────────────────────────────────────────────

    private suspend fun parseOpus(context: Context, originLink: String, pageUrl: String): ParseResult =
        opusMutex.withLock {
            val json = withContext(Dispatchers.Main) {
                suspendCancellableCoroutine { cont ->
                    opusEngine.parse(context, pageUrl, DESKTOP_UA, JS_OPUS_EXTRACT, ::acceptOpus) { r ->
                        if (cont.isActive) cont.resumeWith(Result.success(r))
                    }
                }
            }
            val root = JSONObject(json)
            root.optString("error", "").takeIf { it.isNotEmpty() }?.let { throw ParseException(it) }

            // 动态实为视频 → 递归走视频流程
            val bvid = root.optString("bvid", "").ifBlank { null }
            if (bvid != null) {
                return@withLock parseVideo(originLink, "https://www.bilibili.com/video/$bvid/")
            }

            val picArr = root.optJSONArray("pictures")
                ?: throw ParseException("未提取到图文动态的图片")
            val photos = (0 until picArr.length()).mapNotNull { picArr.optJSONObject(it) }
                .filter { it.optString("url").isNotBlank() }
                .map {
                    PhotoItem(
                        httpsUrl(it.optString("url")).orEmpty(),
                        it.optInt("w", 0),
                        it.optInt("h", 0),
                    )
                }
                .filter { it.url.isNotBlank() }
            if (photos.isEmpty()) throw ParseException("图文动态中没有可下载的图片")
            val opusId = extractOpusId(pageUrl) ?: "opus${seq.incrementAndGet()}"
            ParseResult(
                tweetUrl = originLink,
                title = root.optString("title", "B站图文动态").take(60),
                author = root.optString("author", ""),
                thumbnailUrl = photos.firstOrNull()?.url,
                posterUrl = null,
                durationMs = 0L,
                variants = emptyList(),
                photos = photos,
                mediaId = opusId,
            )
        }

    private fun acceptOpus(parsed: JSONObject): Boolean =
        (parsed.optJSONArray("pictures")?.length() ?: 0) > 0 || parsed.optString("bvid").isNotBlank()

    // ── 公用 ────────────────────────────────────────────────────

    /**
     * B 站图片/视频 CDN（hdslb.com / bilivideo.com）均完整支持 https，
     * 但接口常下发 http:// 直链——App 明文流量被系统拦截（封面不显示、下载失败），
     * 故统一升级协议。
     */
    private fun httpsUrl(u: String?): String? = u?.takeIf { it.isNotBlank() }?.let {
        if (it.startsWith("http://")) "https://" + it.substring(7) else it
    }

    /**
     * B 站偶发下发不可达的 CDN 主机（如 *.edge.mountaintoys.cn:4483，
     * http/https 均无法连接，实测存在）→ 从 baseUrl + backup_url 候选中
     * 优先挑 bilivideo.com 官方主机（实测 backup_url 均可达）。
     */
    private fun pickUrl(url: String?, backups: org.json.JSONArray?): String? {
        val cands = buildList {
            if (!url.isNullOrBlank()) add(url)
            if (backups != null) {
                for (i in 0 until backups.length()) {
                    val b = backups.optString(i)
                    if (!b.isNullOrBlank()) add(b)
                }
            }
        }
        return cands.firstOrNull {
            Regex("https?://[^/]*bilivideo\\.com/").containsMatchIn(it)
        } ?: cands.firstOrNull()
    }

    /**
     * 从 dash JSON 选流：视频取最高 qn（同档优先 AVC codecid=7 保证兼容性），
     * 音频取最高码率。返回 VideoVariant（audioUrl 非空 → 走合成链路）。
     */
    internal fun dashVariant(dash: JSONObject?): VideoVariant? {
        if (dash == null) return null
        val vids = dash.optJSONArray("video") ?: return null
        if (vids.length() == 0) return null
        var best: JSONObject? = vids.optJSONObject(0)
        for (i in 1 until vids.length()) {
            val cand = vids.optJSONObject(i) ?: continue
            val b = best ?: continue
            val better = (cand.optInt("id", 0) > b.optInt("id", 0)) ||
                (cand.optInt("id", 0) == b.optInt("id", 0) &&
                    cand.optInt("codecid", 0) == 7 && b.optInt("codecid", 0) != 7)
            if (better) best = cand
        }
        val b = best ?: return null
        val vUrl = httpsUrl(
            pickUrl(
                b.optString("baseUrl").ifBlank { b.optString("base_url") },
                b.optJSONArray("backup_url"),
            ).orEmpty(),
        ).orEmpty()
        if (vUrl.isBlank()) return null
        val auds = dash.optJSONArray("audio")
        var aBestObj: JSONObject? = null
        val aUrl = if (auds != null && auds.length() > 0) {
            var aBest: JSONObject? = auds.optJSONObject(0)
            for (i in 1 until auds.length()) {
                val c = auds.optJSONObject(i) ?: continue
                if (c.optLong("bandwidth", 0) > (aBest?.optLong("bandwidth", 0) ?: 0)) aBest = c
            }
            aBestObj = aBest
            aBest?.let {
                pickUrl(
                    it.optString("baseUrl").ifBlank { it.optString("base_url") },
                    it.optJSONArray("backup_url"),
                )
            }
        } else null
        val qn = b.optInt("id", 0)
        val desc = when (qn) {
            80 -> "1080P 高清"
            74 -> "720P60"
            64 -> "720P 高清"
            32 -> "480P 清晰"
            16 -> "360P 流畅"
            else -> "${qn}P"
        }
        val vBw = b.optInt("bandwidth", 0)
        val aBw = aBestObj?.optInt("bandwidth", 0) ?: 0
        val realBps = if (vBw > 0) vBw + aBw else 0
        return VideoVariant(
            quality = "$desc DASH",
            bitrate = 20_000_000 + qn,
            url = vUrl,
            audioUrl = httpsUrl(aUrl),
            realBitrateBps = realBps,
        )
    }

    /** b23.tv 短链跟随 302（HttpURLConnection 逐跳跟随） */
    private fun resolveLink(link: String): String {
        var url = link
        val m = Regex("https?://[^\\s\\u4e00-\\u9fff]+").find(url)
        if (m != null) url = m.value
        if (!url.startsWith("http")) {
            val bare = Regex("(?:b23\\.tv|bilibili\\.com)/[A-Za-z0-9/._?=&-]+").find(url)
            if (bare != null) url = "https://" + bare.value
        }
        if (url.contains("b23.tv")) {
            try {
                var current = url
                var hops = 0
                while (hops < 5) {
                    val conn = java.net.URL(current).openConnection() as java.net.HttpURLConnection
                    conn.requestMethod = "GET"
                    conn.instanceFollowRedirects = false
                    conn.setRequestProperty("User-Agent", DESKTOP_UA)
                    conn.connectTimeout = 15000
                    conn.readTimeout = 15000
                    conn.connect()
                    val code = conn.responseCode
                    if (code in 300..399) {
                        val loc = conn.getHeaderField("Location")
                        conn.disconnect()
                        if (loc.isNullOrEmpty()) break
                        current = if (loc.startsWith("http")) loc
                        else java.net.URI(current).resolve(loc).toString()
                        hops++
                        continue
                    }
                    conn.disconnect()
                    break
                }
                return current
            } catch (_: Exception) {}
        }
        return url
    }

    private fun getJson(url: String, referer: String?, cookie: String?): JSONObject {
        val b = Request.Builder().url(url).header("User-Agent", DESKTOP_UA)
        referer?.let { b.header("Referer", it) }
        if (!cookie.isNullOrBlank()) b.header("Cookie", "buvid3=$cookie")
        val req = b.build()
        val body = try {
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) throw ParseException("接口返回 HTTP ${resp.code}")
                resp.body?.string() ?: throw ParseException("接口返回空内容")
            }
        } catch (e: ParseException) {
            throw e
        } catch (e: Exception) {
            throw ParseException("网络请求失败：${e.message}")
        }
        return JSONObject(body)
    }

    // ── 提取脚本（B 站图文动态 / 相簿） ────────────────────────

    /** JS：递归收集 __INITIAL_STATE__ 里的图文动态图片（opus 相簿 / 动态） */
        private const val JS_OPUS_EXTRACT = """
            (function(){
                var out = { found: false, pictures: [], title: '', author: '', bvid: '' };
                try {
                    out.title = (document.title || '').replace(/\s*[-–]\s*哔哩哔哩.*$/, '').trim();
                    var st = window.__INITIAL_STATE__;
                    if (!st) return JSON.stringify(out);
                    var seen = [];
                    function pushPic(u, w, h) {
                        if (!u || u.indexOf('http') !== 0) return;
                        u = u.split('@')[0]; // 去掉 resize 后缀，取原图
                        for (var i = 0; i < seen.length; i++) if (seen[i] === u) return;
                        seen.push(u);
                        out.pictures.push({ url: u, w: w || 0, h: h || 0 });
                    }
                    function walk(obj, depth) {
                        if (depth > 12 || obj === null || typeof obj !== 'object') return;
                        if (obj.bvid && typeof obj.bvid === 'string' && !out.bvid) {
                            out.bvid = obj.bvid;
                            try { out.title = obj.title || out.title; } catch (e) {}
                            return;
                        }
                        var pics = obj.pictures || (obj.draw && obj.draw.items) ||
                                   (obj.major && obj.major.opus && obj.major.opus.pictures) ||
                                   (obj.major && obj.major.draw && obj.major.draw.items);
                        if (pics && pics.length) {
                            for (var i = 0; i < pics.length; i++) {
                                var p = pics[i];
                                pushPic(p.url || p.src || p.img, p.width, p.height);
                            }
                        }
                        for (var k in obj) {
                            var c = obj[k];
                            if (c && typeof c === 'object') walk(c, depth + 1);
                        }
                    }
                    walk(st, 0);
                    // 递归收集 UP 主昵称：owner.name / author.name
                    try {
                        var findOwner = function(o, d) {
                            if (d > 8 || o === null || typeof o !== 'object') return '';
                            if (o.owner && o.owner.name) return o.owner.name;
                            if (o.author && o.author.name) return o.author.name;
                            for (var k in o) {
                                if (o[k] && typeof o[k] === 'object') {
                                    var r = findOwner(o[k], d + 1);
                                    if (r) return r;
                                }
                            }
                            return '';
                        };
                        if (!out.author) out.author = findOwner(st, 0);
                    } catch (e) {}
                    if (out.pictures.length || out.bvid) out.found = true;
                } catch(e) { out.err = String(e && e.message || e); }
                return JSON.stringify(out);
            })()
        """
}
