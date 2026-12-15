package com.xvideo.downloader.download

import android.app.DownloadManager
import android.content.Context
import android.net.Uri
import android.os.Environment
import com.xvideo.downloader.parser.PhotoItem
import com.xvideo.downloader.parser.VideoVariant
import java.io.File

/**
 * 一次下载任务的 UI 状态。
 * ids 可含多个任务（如一键下载全部图片），进度与完成态在 UI 层聚合展示。
 */
data class DownloadUi(
    val ids: List<Long>,
    val quality: String,
    val status: DlStatus,
    val location: String = "Movies/XVideoDownloader",
) {
    constructor(
        id: Long, quality: String, status: DlStatus,
        location: String = "Movies/XVideoDownloader",
    ) : this(listOf(id), quality, status, location)
}

sealed interface DlStatus {
    data class Running(val percent: Int) : DlStatus
    data object Done : DlStatus
    data object Error : DlStatus
}

/**
 * 基于系统 DownloadManager 的视频/图片下载。
 * - 视频保存到 公共 Movies/XVideoDownloader/ 目录
 * - 图片保存到 公共 Pictures/XVideoDownloader/ 目录
 * - 通知栏显示进度，支持断点续传
 * - App 内卡片同步显示进度
 */
object VideoDownloader {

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
    private fun DownloadManager.Request.applyPlatformHeaders(platform: String) {
        when (platform) {
            "抖音" -> {
                addRequestHeader("User-Agent", "Mozilla/5.0 (Linux; Android 13; Pixel 7) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36")
                addRequestHeader("Referer", "https://www.douyin.com/")
            }
            "B站" -> {
                addRequestHeader("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36")
                addRequestHeader("Referer", "https://www.bilibili.com/")
            }
            "小红书" -> {
                addRequestHeader("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36")
                addRequestHeader("Referer", "https://www.xiaohongshu.com/")
            }
        }
    }

    /** 根据直链推断平台（历史记录重新下载用） */
    fun platformOf(url: String): String = when {
        url.contains("douyin") || url.contains("snssdk") || url.contains("iesdouyin") -> "抖音"
        url.contains("bilibili") || url.contains("b23.tv") || url.contains("hdslb") -> "B站"
        url.contains("xiaohongshu") || url.contains("xhscdn") -> "小红书"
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
                "XVideoDownloader/$name"
            )
            setAllowedOverMetered(true)
            setAllowedOverRoaming(false)
        }
        return dm.enqueue(request)
    }

    /** 下载单张静态图片（原图），保存到 公共 Pictures/XVideoDownloader/ 目录 */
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
                    "XVideoDownloader/$name"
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
            "XVideoDownloader/${file.name}"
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
                "XVideoDownloader/${hf.name}"
            ).delete()
        }.getOrDefault(false)
    }

    /** 重新下载：按历史记录里的直链与原名原目录重新入队（各平台自动带专用请求头） */
    fun redownload(context: Context, url: String, name: String, dir: String): Long {
        val dirType = if (dir.startsWith("Movies")) Environment.DIRECTORY_MOVIES
        else Environment.DIRECTORY_PICTURES
        val mime = if (dirType == Environment.DIRECTORY_MOVIES) "video/mp4"
        else "image/${photoExtension(name)}"
        val platform = platformOf(url)
        val dm = context.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
        val request = DownloadManager.Request(Uri.parse(url)).apply {
            setTitle(name)
            setDescription("来自视频下载器")
            setMimeType(mime)
            applyPlatformHeaders(platform)
            setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
            setDestinationInExternalPublicDir(dirType, "XVideoDownloader/$name")
            setAllowedOverMetered(true)
            setAllowedOverRoaming(false)
        }
        return dm.enqueue(request)
    }

    /** 查询单个下载任务状态（进度 0-100 / 完成 / 失败） */
    fun queryStatus(context: Context, downloadId: Long): DlStatus {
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
                        DlStatus.Running(pct.coerceIn(0, 100))
                    }
                }
            }
        }
        return DlStatus.Error
    }

    /** 聚合查询多个任务：任一失败→失败；全部完成→完成；否则显示平均进度 */
    fun queryStatus(context: Context, ids: List<Long>): DlStatus {
        if (ids.isEmpty()) return DlStatus.Error
        var anyError = false
        var allDone = true
        var percentSum = 0
        for (id in ids) {
            when (val s = queryStatus(context, id)) {
                DlStatus.Error -> anyError = true
                DlStatus.Done -> {}
                is DlStatus.Running -> {
                    allDone = false
                    percentSum += s.percent
                }
            }
        }
        return when {
            anyError -> DlStatus.Error
            allDone -> DlStatus.Done
            else -> DlStatus.Running(percentSum / ids.size)
        }
    }
}
