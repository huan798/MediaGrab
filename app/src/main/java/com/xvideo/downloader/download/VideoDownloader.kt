package com.xvideo.downloader.download

import android.app.DownloadManager
import android.content.Context
import android.net.Uri
import android.os.Environment
import com.xvideo.downloader.parser.PhotoItem
import com.xvideo.downloader.parser.VideoVariant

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

    fun download(context: Context, tweetId: String, variant: VideoVariant): Long {
        val dm = context.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
        val request = DownloadManager.Request(Uri.parse(variant.url)).apply {
            setTitle("X视频_${tweetId}_${variant.quality}.mp4")
            setDescription("来自 X 视频下载器")
            setMimeType("video/mp4")
            setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
            setDestinationInExternalPublicDir(
                Environment.DIRECTORY_MOVIES,
                "XVideoDownloader/X视频_${tweetId}_${variant.quality}.mp4"
            )
            setAllowedOverMetered(true)
            setAllowedOverRoaming(false)
        }
        return dm.enqueue(request)
    }

    /** 下载单张静态图片（原图），保存到 公共 Pictures/XVideoDownloader/ 目录 */
    fun downloadPhoto(context: Context, tweetId: String, index: Int, photo: PhotoItem): Long =
        downloadPhotos(context, tweetId, listOf(index to photo)).first()

    /**
     * 批量下载一组静态图片（一键下载原图全部）。
     * 返回每张图对应的 DownloadManager 任务 id（顺序与 photos 一致）。
     */
    fun downloadPhotos(
        context: Context,
        tweetId: String,
        photos: List<Pair<Int, PhotoItem>>,
    ): List<Long> {
        val dm = context.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
        return photos.map { (index, photo) ->
            val ext = Regex("""\.(jpe?g|png|webp)(\?|$)""", RegexOption.IGNORE_CASE)
                .find(photo.url)?.groupValues?.get(1)?.lowercase()
                ?.replace("jpeg", "jpg") ?: "jpg"
            val name = "X图片_${tweetId}_${index + 1}.$ext"
            val request = DownloadManager.Request(Uri.parse(photo.url)).apply {
                setTitle(name)
                setDescription("来自 X 视频下载器")
                setMimeType("image/$ext")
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
