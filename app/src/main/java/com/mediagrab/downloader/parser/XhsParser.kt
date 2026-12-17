package com.mediagrab.downloader.parser

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.atomic.AtomicLong

/**
 * 小红书解析器 —— 参考 JoeanAmier/XHS-Downloader 的解析原理：
 * WebView 加载分享页（短链 xhslink.com 自动 302，xsec_token 风控参数原样保留），
 * 从 window.__INITIAL_STATE__.note.noteDetailMap 提取作品数据：
 *   - 图集：imageList[]（urlDefault 优先，原图直链）
 *   - 图集里的实况照片 LivePhoto：image.livePhoto=true + stream.h264[0].masterUrl（MP4）
 *   - 视频：video.media.stream.h264[0].masterUrl（MP4 直链，web 端流本身无水印）
 *   - LivePhoto 同时保留静态图与实况视频（各下一份）
 * 不使用 Cookie 登录方案。
 */
object XhsParser {

    private const val TAG = "XhsParser"

    private val mutex = Mutex()
    private val engine = WebStateEngine(timeoutMs = 30_000)
    private val seq = AtomicLong(0)

    fun isXhsLink(url: String): Boolean =
        url.contains("xiaohongshu.com") || url.contains("xhslink.com") || url.contains("rednote.com")

    /** 从链接/分享文本提取作品 ID（供文件命名） */
    fun extractNoteId(text: String): String? {
        for (p in listOf(
            Regex("/explore/([0-9a-f]{16,32})"),
            Regex("/discovery/item/([0-9a-f]{16,32})"),
            Regex("[?&]noteId=([0-9a-f]{16,32})"),
            Regex("xiaohongshu\\.com/(?:explore|discovery/item)/([0-9a-fA-F]{16,32})"),
        )) {
            p.find(text)?.let { return it.groupValues[1] }
        }
        return null
    }

    suspend fun parse(context: Context, link: String): ParseResult = mutex.withLock {
        val url = resolveLink(link.trim())
        val json = withContext(Dispatchers.Main) {
            suspendCancellableCoroutine { cont ->
                engine.parse(context, url, MOBILE_UA, JS_EXTRACT, ::accept) { result ->
                    if (cont.isActive) cont.resumeWith(Result.success(result))
                }
            }
        }
        mapResult(link, url, json)
    }

    /**
     * 短链 xhslink.com 跟随 302 拿落地页完整地址（保留 xsec_token 参数）。
     * 注意：必须全程用移动端 UA —— 桌面 UA 访问 /discovery/item 会被服务端
     * 再 302 到 /login，把登录页地址交给 WebView 导致解析超时。
     */
    private fun resolveLink(link: String): String {
        var url = link
        val m = Regex("https?://[^\\s\\u4e00-\\u9fff]+").find(url)
        if (m != null) url = m.value
        if (!url.startsWith("http")) {
            val bare = Regex("(?:xhslink\\.com|xiaohongshu\\.com)/[A-Za-z0-9/._?=&-]+").find(url)
            if (bare != null) url = "https://" + bare.value
        }
        if (url.contains("xhslink.com")) {
            try {
                var current = url
                var hops = 0
                while (hops < 5) {
                    val conn = URL(current).openConnection() as HttpURLConnection
                    conn.requestMethod = "GET"
                    conn.instanceFollowRedirects = false
                    conn.setRequestProperty("User-Agent", MOBILE_UA)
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
                if (current != url) return current
            } catch (_: Exception) {}
        }
        return url
    }

    /** 提取脚本命中条件：拿到图集或视频数据 */
    private fun accept(parsed: JSONObject): Boolean =
        (parsed.optJSONArray("images")?.length() ?: 0) > 0 || parsed.optString("videoUrl").isNotBlank()

    private fun mapResult(originLink: String, pageUrl: String, json: String): ParseResult {
        val root = JSONObject(json)
        root.optString("error", "").takeIf { it.isNotEmpty() }?.let {
            throw ParseException(it)
        }

        val author = root.optString("author", "")
        val title = root.optString("title", "小红书笔记").take(60).ifBlank { "小红书笔记" }
        val noteId = root.optString("noteId", "").ifBlank { extractNoteId(pageUrl) ?: "xhs" }
        val cover = root.optString("cover", "").ifBlank { null }

        // 图集（LivePhoto 项同时产出静态图 + 实况视频，各下一份）
        val imgArr = root.optJSONArray("images")
        val photos = mutableListOf<PhotoItem>()
        data class VItem(val url: String, val cover: String)
        val videoItems = mutableListOf<VItem>()
        if (imgArr != null) {
            for (i in 0 until imgArr.length()) {
                val im = imgArr.optJSONObject(i) ?: continue
                val u = im.optString("url")
                if (u.isNotBlank()) photos.add(PhotoItem(u, im.optInt("w", 0), im.optInt("h", 0)))
                val liveUrl = im.optString("liveUrl")
                if (im.optBoolean("live") && liveUrl.isNotBlank()) {
                    videoItems.add(VItem(liveUrl, u))
                }
            }
        }

        // 视频笔记
        val mainVideo = root.optString("videoUrl", "")
        if (mainVideo.isNotBlank()) {
            videoItems.add(0, VItem(mainVideo, cover ?: photos.firstOrNull()?.url ?: ""))
        }

        val multi = videoItems.size > 1
        val variants = videoItems.mapIndexed { idx, item ->
            val label = when {
                videoItems.size == 1 -> "原画"
                mainVideo.isNotBlank() && idx == 0 -> "视频原画"
                else -> "实况${if (mainVideo.isNotBlank()) idx else idx + 1}"
            }
            VideoVariant(
                quality = if (multi) "视频${idx + 1} · $label" else label,
                bitrate = 100 - idx, // 同一笔记内保持产出顺序
                url = item.url,
                group = idx,
            )
        }

        if (variants.isEmpty() && photos.isEmpty()) {
            throw ParseException("未提取到可下载的视频或图片（笔记可能需要登录查看）")
        }

        val videoCovers = videoItems.map { it.cover }

        return ParseResult(
            tweetUrl = originLink,
            title = title,
            author = author,
            thumbnailUrl = cover ?: photos.firstOrNull()?.url,
            posterUrl = cover ?: photos.firstOrNull()?.url,
            durationMs = root.optLong("duration", 0L) * 1000L,
            variants = variants,
            photos = photos,
            mediaId = noteId,
            videoCovers = videoCovers,
        )
    }

    // ── 常量与提取脚本 ──────────────────────────────────────────

    /**
     * 移动端 UA 是免登录成败的关键（GitHub 多项目实测结论）：
     * 同一短链，桌面 UA 无 Cookie → 服务端 302 到 /login 登录页空壳；
     * 移动 UA → 200 完整 SSR 笔记页（__INITIAL_STATE__ 含全部媒体数据）。
     */
    private const val MOBILE_UA =
        "Mozilla/5.0 (Linux; Android 14; M2012K11AC Build/UKQ1.230917.001; wv) " +
            "AppleWebKit/537.36 (KHTML, like Gecko) Version/4.0 Chrome/120.0.0.0 Mobile Safari/537.36"

    /** JS：读取 window.__INITIAL_STATE__ 的笔记数据（PC 版 + 移动版 H5 双路径兼容） */
        private const val JS_EXTRACT = """
            (function(){
                var out = { found: false };
                try {
                    // CDN 直链统一升级 https：masterUrl/imageList 常返回 http://，
                    // Android 9+ 明文流量被系统拦截，https 实测 CDN 完全支持
                    var sec = function(u) { return u ? String(u).replace('http://', 'https://') : u; };
                    if (location.href.indexOf('/login') > -1) {
                        out.error = '小红书跳转登录页（风控），请稍后重试或换链接';
                        return JSON.stringify(out);
                    }
                    var st = window.__INITIAL_STATE__;
                    if (!st) return JSON.stringify(out);
                    var n = null;
                    // 路径1：PC 桌面版 note.noteDetailMap[id].note
                    var map = st.note && st.note.noteDetailMap;
                    if (map) {
                        var cur = st.note.currentNoteId || st.note.firstNoteId || '';
                        if (cur && map[cur] && map[cur].note) n = map[cur].note;
                        if (!n) {
                            for (var k in map) {
                                if (map[k] && map[k].note && map[k].note.noteId) { n = map[k].note; break; }
                            }
                        }
                    }
                    // 路径2：移动版 H5 noteData.data.noteData
                    if (!n && st.noteData && st.noteData.data && st.noteData.data.noteData) {
                        n = st.noteData.data.noteData;
                    }
                    if (!n) return JSON.stringify(out);
                    var hasData = (n.imageList && n.imageList.length) ||
                                  (n.video && n.video.media) || n.noteId;
                    if (!hasData) return JSON.stringify(out);
                    out.found = true;
                    out.noteId = n.noteId || '';
                    out.title = ((n.title || n.desc || '') + '').substring(0, 80);
                    out.author = n.user ? (n.user.nickname || n.user.nickName || '') : '';
                    out.duration = n.video && n.video.capa ? (n.video.capa.duration || 0) : 0;
                    var imgs = [];
                    if (n.imageList) {
                        for (var i = 0; i < n.imageList.length; i++) {
                            var im = n.imageList[i];
                            var u = im.urlDefault || im.url || '';
                            if (!u && im.infoList && im.infoList.length) {
                                u = im.infoList[im.infoList.length - 1].url || '';
                            }
                            var item = { url: sec(u), w: im.width || 0, h: im.height || 0,
                                         live: !!im.livePhoto, liveUrl: '' };
                            if (im.stream && im.stream.h264 && im.stream.h264.length) {
                                item.liveUrl = sec(im.stream.h264[0].masterUrl) || '';
                            }
                            imgs.push(item);
                        }
                    }
                    out.images = imgs;
                    out.videoUrl = '';
                    out.cover = '';
                    if (n.video && n.video.media && n.video.media.stream) {
                        var s = n.video.media.stream;
                        var pick = function(arr) {
                            if (!arr || !arr.length) return '';
                            var best = arr[0];
                            for (var j = 1; j < arr.length; j++) {
                                if ((arr[j].qualityType || 0) > (best.qualityType || 0)) best = arr[j];
                            }
                            return best.masterUrl || best.videoUrl || '';
                        };
                        out.videoUrl = sec(pick(s.h264)) || sec(pick(s.h265)) || sec(s.masterUrl) || '';
                        if (n.video.image) out.cover = sec(n.video.image.firstUrl) || '';
                    }
                    // 封面兜底：第一张图 / cover 字段
                    if (!out.cover && n.cover && (n.cover.urlDefault || n.cover.url)) {
                        out.cover = sec(n.cover.urlDefault || n.cover.url);
                    }
                    if (!out.cover && imgs.length) out.cover = imgs[0].url;
                } catch(e) { out.err = String(e && e.message || e); }
                return JSON.stringify(out);
            })()
        """
}
