package com.mediagrab.downloader.download

import android.app.DownloadManager
import android.content.ContentValues
import android.content.Context
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.Log
import com.mediagrab.downloader.parser.PhotoItem
import com.mediagrab.downloader.parser.VideoVariant
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

/**
 * 一次下载任务的 UI 状态。
 * ids 可含多个任务（如一键下载全部图片），进度与完成态在 UI 层聚合展示。
 */
data class DownloadUi(
    val ids: List<Long>,
    val quality: String,
    val status: DlStatus,
    val location: String = "Movies/MediaGrab",
    val files: List<HistoryFile> = emptyList(),
    val historyTime: Long = 0L,
) {
    constructor(
        id: Long, quality: String, status: DlStatus,
        location: String = "Movies/MediaGrab",
        files: List<HistoryFile> = emptyList(),
        historyTime: Long = 0L,
    ) : this(listOf(id), quality, status, location, files, historyTime)
}

sealed interface DlStatus {
    /**
     * 进行中：percent 0-100；downloadedBytes/totalBytes 为已下载/总字节（total 未知时为 0）；
     * speedBps 为按相邻两次采样估算的瞬时速度（字节/秒，首采样或无法估算时为 0）。
     * 后三个参数带默认值，既有调用点无需改动。
     */
    data class Running(
        val percent: Int,
        val downloadedBytes: Long = 0L,
        val totalBytes: Long = 0L,
        val speedBps: Long = 0L,
    ) : DlStatus
    data object Done : DlStatus
    data object Error : DlStatus
}

/**
 * 基于系统 DownloadManager 的视频/图片下载。
 * - 视频保存到 公共 Movies/MediaGrab/ 目录
 * - 图片保存到 公共 Pictures/MediaGrab/ 目录
 * - 通知栏显示进度，支持断点续传
 * - App 内卡片同步显示进度
 */
object VideoDownloader {

    private const val TAG = "VideoDownloader"

    /** DASH 合并监听协程域（与 UI 生命周期解耦，后台完成合成入库） */
    private val mergeScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /**
     * DASH 直连下载：MIUI 的 DownloadManager 底层是迅雷 XL 引擎，实测对
     * bilivideo CDN 的 m4s 流返回 HTTP/1.1 150 UNKNOW（HAS_NO_INDEX）必失败
     * （MP4 单文件不受影响）→ DASH 分轨改 OkHttp 直连，进度挂在合成 id 注册表。
     */
    private val dashJobs = ConcurrentHashMap<Long, DlStatus>()
    private val dashDoneBytes = ConcurrentHashMap<Long, Long>()
    private val nextSyntheticId = AtomicLong(-1)

    /**
     * 速度采样缓存：key = 聚合查询的 ids 拼串，value = (上次累计已下载字节, 上次采样时间戳 ms)。
     * ConcurrentHashMap 自身线程安全；聚合任务完成/失败时移除对应 key，避免陈旧样本影响下次下载。
     */
    private val speedSamples = ConcurrentHashMap<String, Pair<Long, Long>>()

    /** 相邻两次采样间隔超过该值视为断档（如息屏），本次采样只用于重置、不计算速度 */
    private const val SPEED_MAX_GAP_MS = 5_000L

    private val http = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .build()

    /**
     * 文件名净化：去除文件系统非法字符与 URI 特殊字符（# 会被 DownloadManager
     * 当成 fragment 截断路径，% 会干扰百分号编码）、压缩空白、限长；
     * 净化后为空回退 fallback（作品 ID）。
     */
    fun sanitizeFileName(raw: String, fallback: String, maxLen: Int = 40): String =
        raw
            .replace(Regex("[\\\\/:*?\"<>|\\r\\n\\t#%]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
            .trimEnd('.')
            .take(maxLen)
            .trim()
            .ifEmpty { fallback }

    /** 与 download() 一致的文件名（历史记录用）：平台_标题_画质 */
    fun videoFileName(title: String, mediaId: String, quality: String, platform: String = "X"): String =
        "${platform}_${sanitizeFileName(title, mediaId)}_${quality}.mp4"

    /** 与 downloadPhotos() 一致的图片扩展名 */
    fun photoExtension(nameOrUrl: String): String =
        Regex("""\.(jpe?g|png|webp)(\?|$)""", RegexOption.IGNORE_CASE)
            .find(nameOrUrl)?.groupValues?.get(1)?.lowercase()
            ?.replace("jpeg", "jpg") ?: "jpg"

    /** 与 downloadPhotos() 一致的图片文件名：平台_标题_序号 */
    fun photoFileName(title: String, mediaId: String, index: Int, url: String, platform: String = "X"): String =
        "${platform}_${sanitizeFileName(title, mediaId)}_${index + 1}.${photoExtension(url)}"

    /** 各平台 CDN 请求头：抖音需移动 UA + Referer，B 站强制 Referer 防盗链 */
    private fun platformHeaders(platform: String): Map<String, String> = when (platform) {
        "抖音" -> mapOf(
            "User-Agent" to "Mozilla/5.0 (Linux; Android 13; Pixel 7) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36",
            "Referer" to "https://www.douyin.com/",
        )
        "B站" -> mapOf(
            "User-Agent" to "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36",
            "Referer" to "https://www.bilibili.com/",
        )
        "小红书" -> mapOf(
            "User-Agent" to "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36",
            "Referer" to "https://www.xiaohongshu.com/",
        )
        "快手" -> mapOf(
            "User-Agent" to "Mozilla/5.0 (Linux; Android 12; Pixel 5) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36",
            "Referer" to "https://v.kuaishou.com/",
        )
        "微博" -> mapOf(
            "User-Agent" to "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36",
            "Referer" to "https://weibo.com/",
        )
        "AcFun" -> mapOf(
            "User-Agent" to "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36",
            "Referer" to "https://www.acfun.cn/",
        )
        "今日头条", "西瓜视频" -> mapOf(
            "User-Agent" to "Mozilla/5.0 (Linux; Android 13; SM-G991B) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36",
            "Referer" to "https://m.toutiao.com/",
        )
        "好看视频" -> mapOf(
            "User-Agent" to "Mozilla/5.0 (Linux; Android 13; SM-G991B) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36",
            "Referer" to "https://haokan.baidu.com/",
        )
        "最右" -> mapOf(
            "User-Agent" to "Mozilla/5.0 (Linux; Android 13; SM-G991B) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36",
            "Referer" to "https://www.izuiyou.com/",
        )
        "皮皮虾" -> mapOf(
            "User-Agent" to "Mozilla/5.0 (Linux; Android 13; SM-G991B) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36",
            "Referer" to "https://h5.pipix.com/",
        )
        "皮皮搞笑" -> mapOf(
            "User-Agent" to "Mozilla/5.0 (Linux; Android 13; SM-G991B) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36",
            "Referer" to "https://h5.ippzone.com/",
        )
        "微视" -> mapOf(
            "User-Agent" to "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36",
            "Referer" to "https://m.weishi.qq.com/",
        )
        "Pixiv" -> mapOf(
            "User-Agent" to "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36",
            "Referer" to "https://www.pixiv.net/",
        )
        "Pinterest" -> mapOf(
            "User-Agent" to "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36",
        )
        else -> emptyMap()
    }

    private fun DownloadManager.Request.applyPlatformHeaders(platform: String) {
        platformHeaders(platform).forEach { (k, v) -> addRequestHeader(k, v) }
    }

    /** 根据直链推断平台（历史记录重新下载用） */
    fun platformOf(url: String): String = when {
        url.contains("douyin") || url.contains("snssdk") || url.contains("iesdouyin") -> "抖音"
        url.contains("bilibili") || url.contains("b23.tv") || url.contains("hdslb") -> "B站"
        url.contains("xiaohongshu") || url.contains("xhscdn") -> "小红书"
        url.contains("pinterest") || url.contains("pinimg") -> "Pinterest"
        url.contains("kuaishou") || url.contains("chenzhongtech") || url.contains("gifshow") ||
            url.contains("kwimgs") || url.contains("kwaicdn") || url.contains("yximgs") -> "快手"
        url.contains("weibo") || url.contains("weibocdn") || url.contains("sinaimg") -> "微博"
        url.contains("acfun") -> "AcFun"
        url.contains("toutiao") || url.contains("ixigua") || url.contains("xigua") ||
            url.contains("toutiaovod") || url.contains("toutiaostatic") -> "今日头条"
        url.contains("bdstatic.com") || url.contains("haokan") -> "好看视频"
        url.contains("izuiyou") || url.contains("xiaochuankeji") || url.contains("zuiyou") -> "最右"
        url.contains("pipix") || url.contains("hulushequ") ||
            url.contains("ppxvod") || url.contains("ppx-sign") -> "皮皮虾"
        url.contains("ippzone") || url.contains("pipigx") || url.contains("szsttkj") -> "皮皮搞笑"
        url.contains("weishi") -> "微视"
        url.contains("pixiv") || url.contains("pximg.net") -> "Pixiv"
        else -> "X"
    }

    fun download(
        context: Context, mediaId: String, variant: VideoVariant,
        platform: String = "X", title: String = "",
    ): Long {
        val name = videoFileName(title, mediaId, variant.quality, platform)
        val dm = context.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
        val request = DownloadManager.Request(Uri.parse(variant.url)).apply {
            setTitle(name)
            setDescription("来自视频下载器")
            setMimeType("video/mp4")
            applyPlatformHeaders(platform)
            setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
            setDestinationInExternalPublicDir(
                Environment.DIRECTORY_MOVIES,
                "MediaGrab/$name"
            )
            setAllowedOverMetered(true)
            setAllowedOverRoaming(false)
        }
        return dm.enqueue(request)
    }

    /** 预览播放器等外部消费者：按链接/直链所属平台取 CDN 请求头 */
    fun requestHeadersForUrl(url: String): Map<String, String> = platformHeaders(platformOf(url))

    /**
     * 统一下载入口：普通单文件直下；DASH（audioUrl 非空）双流下载后无损合成入库；
     * HLS（isHls 或 .m3u8 链接）拉分片拼接 + TsMuxer 转封装入库。
     * 返回 DownloadManager 任务 id 列表（UI 进度聚合用）。
     */
    fun downloadIds(
        context: Context, mediaId: String, variant: VideoVariant,
        platform: String = "X", title: String = "",
    ): List<Long> =
        when {
            !variant.audioUrl.isNullOrBlank() -> downloadDash(context, mediaId, variant, platform, title)
            variant.isHls || variant.url.contains(".m3u8") ->
                downloadHls(context, variant, videoFileName(title, mediaId, variant.quality, platform), platform)
            // 头条/西瓜 CDN 与 Pinterest 一样会被 MIUI 迅雷引擎拒绝（XL 590/111155），改 OkHttp 直连
            platform == "Pinterest" || platform == "今日头条" || platform == "西瓜视频" -> listOf(
                downloadPinimgFile(
                    context, variant.url,
                    videoFileName(title, mediaId, variant.quality, platform),
                    isVideo = true, headers = platformHeaders(platform),
                ),
            )
            else -> listOf(download(context, mediaId, variant, platform, title))
        }

    /**
     * HLS(m3u8) 下载：拉播放列表 → 顺序下全部分片拼接成 .ts → TsMuxer 转封装 MP4 → 入库。
     * 进度/完成/失败挂 dashJobs 合成 id（与 DASH/Pinterest 直连同一套路）。
     * 转封装失败降级：把拼接好的 .ts 按原名（.mp4 后缀）入库（ExoPlayer 按内容嗅探可播）。
     */
    private fun downloadHls(
        context: Context, variant: VideoVariant, finalName: String, platform: String,
    ): List<Long> {
        val id = nextSyntheticId.getAndDecrement()
        dashJobs[id] = DlStatus.Running(0)
        val headers = platformHeaders(platform)
        val dir = File(context.getExternalFilesDir(null), "hls").apply { mkdirs() }
        val tsFile = File(dir, "${System.currentTimeMillis()}_${-id}.ts")
        val mp4File = File(dir, "${System.currentTimeMillis()}_${-id}_out.mp4")
        mergeScope.launch {
            try {
                val segments = parseHlsSegments(variant.url, headers)
                if (segments.isEmpty()) throw IOException("m3u8 无可用分片")
                tsFile.outputStream().use { os ->
                    var written = 0L
                    val buf = ByteArray(128 * 1024)
                    segments.forEachIndexed { idx, segUrl ->
                        val req = Request.Builder().url(segUrl)
                            .apply { headers.forEach { (k, v) -> header(k, v) } }.build()
                        http.newCall(req).execute().use { resp ->
                            if (!resp.isSuccessful) throw IOException("分片 HTTP ${resp.code}")
                            val input = resp.body?.byteStream() ?: throw IOException("分片空响应体")
                            input.use { ins ->
                                while (true) {
                                    val n = ins.read(buf)
                                    if (n < 0) break
                                    os.write(buf, 0, n)
                                    written += n
                                    val pct = (((idx * 100) + 50) / segments.size).coerceIn(0, 98)
                                    val estTotal = if (idx >= 1) written * segments.size / (idx + 1) else 0L
                                    dashJobs[id] = DlStatus.Running(
                                        percent = pct,
                                        downloadedBytes = written,
                                        totalBytes = if (estTotal >= written) estTotal else 0L,
                                    )
                                }
                            }
                        }
                        val pct = ((idx + 1) * 100 / segments.size).coerceIn(0, 99)
                        val estTotal = written * segments.size / (idx + 1)
                        dashJobs[id] = DlStatus.Running(
                            percent = pct,
                            downloadedBytes = written,
                            totalBytes = if (estTotal >= written) estTotal else written,
                        )
                    }
                    dashDoneBytes[id] = written
                }
                if (tsFile.length() <= 0L) throw IOException("分片内容为空")
                val remuxed = TsMuxer.remux(tsFile.absolutePath, mp4File.absolutePath)
                if (remuxed && mp4File.length() > 0) {
                    contributeToGallery(context, mp4File, finalName, isVideo = true)
                } else {
                    Log.w(TAG, "TS 转封装失败，降级保存 ts 原文件")
                    contributeToGallery(context, tsFile, finalName, isVideo = true)
                }
                dashJobs[id] = DlStatus.Done
            } catch (e: Exception) {
                Log.e(TAG, "HLS 下载失败：${e.message}")
                dashJobs[id] = DlStatus.Error
            } finally {
                tsFile.delete(); mp4File.delete()
            }
        }
        return listOf(id)
    }

    /** 拉 m3u8（主列表则取最高 BANDWIDTH 的变体再拉），返回分片绝对 URL 列表（跳过 # 行、相对地址解析） */
    private fun parseHlsSegments(playlistUrl: String, headers: Map<String, String>): List<String> {
        val text = httpGetText(playlistUrl, headers)
        val lines = text.lines().map { it.trim() }.filter { it.isNotEmpty() }
        if (lines.any { it.startsWith("#EXT-X-STREAM-INF") }) {
            val candidates = mutableListOf<Pair<Int, String>>() // bandwidth, url
            var pendingBw = 0
            for (line in lines) {
                if (line.startsWith("#EXT-X-STREAM-INF")) {
                    pendingBw = Regex("BANDWIDTH=(\\d+)").find(line)?.groupValues?.get(1)?.toIntOrNull() ?: 0
                } else if (!line.startsWith("#")) {
                    candidates.add(pendingBw to absUrl(playlistUrl, line))
                }
            }
            val best = candidates.maxByOrNull { it.first }?.second ?: return emptyList()
            return parseHlsSegments(best, headers)
        }
        return lines.filter { !it.startsWith("#") }.map { absUrl(playlistUrl, it) }
    }

    private fun httpGetText(url: String, headers: Map<String, String>): String {
        val req = Request.Builder().url(url)
            .apply { headers.forEach { (k, v) -> header(k, v) } }.build()
        http.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) throw IOException("HTTP ${resp.code}")
            return resp.body?.string() ?: throw IOException("空响应体")
        }
    }

    private fun absUrl(base: String, loc: String): String =
        if (loc.startsWith("http")) loc else java.net.URI(base).resolve(loc).toString()

    /**
     * Pinterest 直链 OkHttp 直下（绕开 MIUI 迅雷引擎）：
     * 实测 VPN 环境下 DownloadManager（XL 引擎）对 pinimg CDN 30s 连接超时
     * 返回 152 RESOURCE CONNECT ERROR，而 App 内 OkHttp 可达同一 URL
     * → 复用 DASH 的 httpDownload + MediaStore 入库路，进度挂在 dashJobs 注册表。
     */
    private fun downloadPinimgFile(
        context: Context, url: String, finalName: String, isVideo: Boolean,
        headers: Map<String, String>,
    ): Long {
        val id = nextSyntheticId.getAndDecrement()
        dashJobs[id] = DlStatus.Running(0)
        val dir = File(context.getExternalFilesDir(null), "direct").apply { mkdirs() }
        val ext = if (isVideo) "mp4" else photoExtension(finalName)
        val tmp = File(dir, "${System.currentTimeMillis()}_${-id}.$ext")
        mergeScope.launch {
            try {
                httpDownload(url, headers, tmp) { p, read, total ->
                    dashJobs[id] = DlStatus.Running(
                        percent = p,
                        downloadedBytes = read,
                        totalBytes = total,
                    )
                }
                dashDoneBytes[id] = tmp.length()
                if (tmp.length() > 0) contributeToGallery(context, tmp, finalName, isVideo)
                dashJobs[id] = DlStatus.Done
            } catch (e: Exception) {
                Log.e(TAG, "直连下载失败：${e.message}")
                dashJobs[id] = DlStatus.Error
            } finally {
                tmp.delete()
            }
        }
        return id
    }

    /**
     * DASH 双流下载（OkHttp 直连，绕开 MIUI 迅雷引擎）：视频轨 + 音频轨并行
     * 下到应用专属目录（免权限），完成后 MediaExtractor/MediaMuxer 无损合成，
     * 经 MediaStore 入库到 Movies/MediaGrab/，临时文件清理。
     * 进度用负数合成 id 挂在 dashJobs 注册表，queryStatus 优先查它。
     */
    private fun downloadDash(
        context: Context, mediaId: String, variant: VideoVariant,
        platform: String, title: String,
    ): List<Long> {
        val ts = System.currentTimeMillis()
        val dashDir = File(context.getExternalFilesDir(null), "dash").apply { mkdirs() }
        val vFile = File(dashDir, "${ts}_v.m4s")
        val aFile = File(dashDir, "${ts}_a.m4s")
        val finalName = videoFileName(title, mediaId, variant.quality, platform)
        val vId = nextSyntheticId.getAndDecrement()
        val aId = nextSyntheticId.getAndDecrement()
        dashJobs[vId] = DlStatus.Running(0)
        dashJobs[aId] = DlStatus.Running(0)
        val headers = platformHeaders(platform)

        mergeScope.launch {
            var outFile: File? = null
            try {
                coroutineScope {
                    val vJob = launch(Dispatchers.IO) {
                        httpDownload(variant.url, headers, vFile) { p, read, total ->
                            dashJobs[vId] = DlStatus.Running(
                                percent = p,
                                downloadedBytes = read,
                                totalBytes = total,
                            )
                        }
                        dashDoneBytes[vId] = vFile.length()
                    }
                    val aJob = launch(Dispatchers.IO) {
                        httpDownload(variant.audioUrl!!, headers, aFile) { p, read, total ->
                            dashJobs[aId] = DlStatus.Running(
                                percent = p,
                                downloadedBytes = read,
                                totalBytes = total,
                            )
                        }
                        dashDoneBytes[aId] = aFile.length()
                    }
                    vJob.join(); aJob.join()
                }
                outFile = File(dashDir, "${ts}_out.mp4")
                val merged = DashMuxer.remux(vFile.absolutePath, aFile.absolutePath, outFile.absolutePath)
                // 合成失败降级：视频轨单流本身是完整 fMP4，可直接播放
                val src = if (merged && outFile.length() > 0) outFile else vFile
                if (src.length() > 0) contributeToGallery(context, src, finalName)
                dashJobs[vId] = DlStatus.Done
                dashJobs[aId] = DlStatus.Done
            } catch (e: Exception) {
                Log.e(TAG, "DASH 下载/合成失败：${e.message}")
                dashJobs[vId] = DlStatus.Error
                dashJobs[aId] = DlStatus.Error
            } finally {
                vFile.delete(); aFile.delete(); outFile?.delete()
            }
        }
        return listOf(vId, aId)
    }

    /** OkHttp 流式下载（跟随重定向，带平台请求头，按已下字节回报百分比与真实字节数） */
    private fun httpDownload(
        url: String,
        headers: Map<String, String>,
        file: File,
        onProgress: (percent: Int, downloadedBytes: Long, totalBytes: Long) -> Unit,
    ) {
        val req = Request.Builder().url(url).apply {
            headers.forEach { (k, v) -> header(k, v) }
        }.build()
        http.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) throw IOException("HTTP ${resp.code}")
            val body = resp.body ?: throw IOException("空响应体")
            val total = body.contentLength().coerceAtLeast(0L)
            file.outputStream().use { out ->
                val buf = ByteArray(256 * 1024)
                var read = 0L
                val input = body.byteStream()
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    out.write(buf, 0, n)
                    read += n
                    val pct = if (total > 0L) ((read * 100L) / total).toInt().coerceIn(0, 99) else 0
                    onProgress(pct, read, total)
                }
            }
        }
    }

    /**
     * 把下载好的文件入库到公共目录（视频 Movies/MediaGrab、图片 Pictures/MediaGrab）：
     * Android 10+ 走 MediaStore 贡献（scoped storage 合规路径）；
     * 9 及以下直接写公共目录。入库后触发媒体扫描。
     */
    private fun contributeToGallery(context: Context, src: File, finalName: String, isVideo: Boolean = true) {
        val dirType = if (isVideo) Environment.DIRECTORY_MOVIES else Environment.DIRECTORY_PICTURES
        val mime = if (isVideo) "video/mp4" else "image/${photoExtension(finalName)}"
        val dir = Environment.getExternalStoragePublicDirectory(dirType)
        val target = File(dir, "MediaGrab/$finalName")
        try {
            if (Build.VERSION.SDK_INT >= 29) {
                val resolver = context.contentResolver
                val values = ContentValues().apply {
                    if (isVideo) {
                        put(MediaStore.Video.Media.DISPLAY_NAME, finalName)
                        put(MediaStore.Video.Media.MIME_TYPE, mime)
                        put(MediaStore.Video.Media.RELATIVE_PATH, dirType + "/MediaGrab")
                    } else {
                        put(MediaStore.Images.Media.DISPLAY_NAME, finalName)
                        put(MediaStore.Images.Media.MIME_TYPE, mime)
                        put(MediaStore.Images.Media.RELATIVE_PATH, dirType + "/MediaGrab")
                    }
                }
                val collection = if (isVideo) {
                    MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
                } else {
                    MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
                }
                val uri = resolver.insert(collection, values) ?: return
                resolver.openOutputStream(uri)?.use { out ->
                    src.inputStream().use { it.copyTo(out) }
                } ?: return
            } else {
                target.parentFile?.mkdirs()
                if (target.exists()) target.delete()
                src.copyTo(target, overwrite = true)
            }
            MediaScannerConnection.scanFile(context, arrayOf(target.absolutePath), arrayOf(mime), null)
        } catch (_: Exception) {
        }
    }

    /** 下载单张静态图片（原图），保存到 公共 Pictures/MediaGrab/ 目录 */
    fun downloadPhoto(
        context: Context, mediaId: String, index: Int, photo: PhotoItem,
        platform: String = "X", title: String = "",
    ): Long =
        downloadPhotos(context, mediaId, listOf(index to photo), platform, title).first()

    /**
     * 批量下载一组静态图片（一键下载原图全部）。
     * 返回每张图对应的 DownloadManager 任务 id（顺序与 photos 一致）。
     */
    fun downloadPhotos(
        context: Context,
        mediaId: String,
        photos: List<Pair<Int, PhotoItem>>,
        platform: String = "X",
        title: String = "",
    ): List<Long> {
        if (platform == "Pinterest" || platform == "Pixiv") {
            val headers = platformHeaders(platform)
            return photos.map { (index, photo) ->
                val name = photoFileName(title, mediaId, index, photo.url, platform)
                downloadPinimgFile(context, photo.url, name, isVideo = false, headers = headers)
            }
        }
        val dm = context.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
        return photos.map { (index, photo) ->
            val name = photoFileName(title, mediaId, index, photo.url, platform)
            val ext = photoExtension(name)
            val request = DownloadManager.Request(Uri.parse(photo.url)).apply {
                setTitle(name)
                setDescription("来自视频下载器")
                setMimeType("image/$ext")
                applyPlatformHeaders(platform)
                setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                setDestinationInExternalPublicDir(
                    Environment.DIRECTORY_PICTURES,
                    "MediaGrab/$name"
                )
                setAllowedOverMetered(true)
                setAllowedOverRoaming(false)
            }
            dm.enqueue(request)
        }
    }

    /** 历史记录中某个文件在本地的实际位置；文件不存在（已被删除）返回 null */
    fun localFile(file: HistoryFile): File? {
        val dirType = if (file.dir.startsWith("Movies")) Environment.DIRECTORY_MOVIES
        else Environment.DIRECTORY_PICTURES
        val f = File(
            Environment.getExternalStoragePublicDirectory(dirType),
            "MediaGrab/${file.name}"
        )
        return if (f.exists() && f.length() > 0) f else null
    }

    /** 删除历史记录对应的本地文件，返回成功删除的数量 */
    fun deleteFiles(files: List<HistoryFile>): Int = files.count { hf ->
        val dirType = if (hf.dir.startsWith("Movies")) Environment.DIRECTORY_MOVIES
        else Environment.DIRECTORY_PICTURES
        runCatching {
            File(
                Environment.getExternalStoragePublicDirectory(dirType),
                "MediaGrab/${hf.name}"
            ).delete()
        }.getOrDefault(false)
    }

    /** 重新下载：按历史记录里的直链与原名原目录重新入队（各平台自动带专用请求头）；HLS(m3u8) 走 HLS 管线 */
    fun redownload(context: Context, url: String, name: String, dir: String): Long {
        val dirType = if (dir.startsWith("Movies")) Environment.DIRECTORY_MOVIES
        else Environment.DIRECTORY_PICTURES
        val platform = platformOf(url)
        if (platform == "今日头条" || platform == "西瓜视频") {
            return downloadPinimgFile(
                context, url, name,
                isVideo = dirType == Environment.DIRECTORY_MOVIES,
                headers = platformHeaders(platform),
            )
        }
        if (url.contains(".m3u8") || url.contains("/hls/")) {
            return downloadHls(
                context,
                VideoVariant(quality = "", bitrate = 0, url = url, isHls = true),
                name,
                platform,
            ).first()
        }
        val mime = if (dirType == Environment.DIRECTORY_MOVIES) "video/mp4"
        else "image/${photoExtension(name)}"
        val dm = context.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
        val request = DownloadManager.Request(Uri.parse(url)).apply {
            setTitle(name)
            setDescription("来自视频下载器")
            setMimeType(mime)
            applyPlatformHeaders(platform)
            setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
            setDestinationInExternalPublicDir(dirType, "MediaGrab/$name")
            setAllowedOverMetered(true)
            setAllowedOverRoaming(false)
        }
        return dm.enqueue(request)
    }

    /** 查询单个下载任务状态（进度 0-100 / 完成 / 失败）；DASH 合成 id 走注册表 */
    fun queryStatus(context: Context, downloadId: Long): DlStatus {
        dashJobs[downloadId]?.let { return it }
        val dm = context.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
        val cursor = dm.query(DownloadManager.Query().setFilterById(downloadId))
        cursor.use { c ->
            if (c.moveToFirst()) {
                val status = c.getInt(c.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS))
                return when (status) {
                    DownloadManager.STATUS_SUCCESSFUL -> DlStatus.Done
                    DownloadManager.STATUS_FAILED -> DlStatus.Error
                    else -> {
                        val downloaded =
                            c.getLong(c.getColumnIndexOrThrow(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR))
                        val total =
                            c.getLong(c.getColumnIndexOrThrow(DownloadManager.COLUMN_TOTAL_SIZE_BYTES))
                        val pct = if (total > 0) ((downloaded * 100) / total).toInt() else 0
                        DlStatus.Running(
                            percent = pct.coerceIn(0, 100),
                            // total 可能为 -1（未知）等负值，统一按 0 容错；percent 仍用原始值计算保持语义不变
                            downloadedBytes = downloaded.coerceAtLeast(0L),
                            totalBytes = total.coerceAtLeast(0L),
                        )
                    }
                }
            }
        }
        return DlStatus.Error
    }

    /**
     * 聚合查询多个任务：任一失败→失败；全部完成→完成；否则显示平均进度（percent 语义与历史版本完全一致）。
     * 同时汇总各进行中任务的已下载/总字节，并按相邻两次采样的字节增量估算瞬时速度。
     */
    fun queryStatus(context: Context, ids: List<Long>): DlStatus {
        if (ids.isEmpty()) return DlStatus.Error
        var anyError = false
        var allDone = true
        var percentSum = 0
        var downloadedSum = 0L
        var totalSum = 0L
        for (id in ids) {
            when (val s = queryStatus(context, id)) {
                DlStatus.Error -> anyError = true
                DlStatus.Done -> {
                    percentSum += 100
                    val doneBytes = dashDoneBytes[id] ?: 0L
                    downloadedSum += doneBytes
                    totalSum += doneBytes
                }
                is DlStatus.Running -> {
                    allDone = false
                    percentSum += s.percent
                    downloadedSum += s.downloadedBytes
                    totalSum += s.totalBytes
                }
            }
        }
        val key = ids.joinToString(",")
        return when {
            anyError -> {
                speedSamples.remove(key)
                ids.forEach { dashDoneBytes.remove(it) }
                DlStatus.Error
            }
            allDone -> {
                speedSamples.remove(key)
                ids.forEach { dashDoneBytes.remove(it) }
                DlStatus.Done
            }
            else -> DlStatus.Running(
                percent = (percentSum / ids.size).coerceIn(0, 99),
                downloadedBytes = downloadedSum,
                totalBytes = totalSum,
                speedBps = sampleSpeedBps(key, downloadedSum),
            )
        }
    }

    /**
     * 瞬时速度（字节/秒）：与上次采样做差，Δbytes * 1000 / Δt(ms)。
     * - 首次采样、Δt<=0（时钟回拨或同毫秒内重复查询）、Δbytes<=0 → 0
     * - Δt > SPEED_MAX_GAP_MS（息屏等断档）→ 丢弃旧样本，以本次采样重置，本轮速度 0
     * 每次调用都写入本次采样；put 返回旧值，ConcurrentHashMap 保证并发安全。
     */
    private fun sampleSpeedBps(key: String, downloadedBytes: Long): Long {
        val now = System.currentTimeMillis()
        val prev = speedSamples.put(key, downloadedBytes to now) ?: return 0L
        val dt = now - prev.second
        if (dt <= 0L || dt > SPEED_MAX_GAP_MS) return 0L
        val delta = downloadedBytes - prev.first
        return if (delta > 0L) delta * 1000L / dt else 0L
    }
}
