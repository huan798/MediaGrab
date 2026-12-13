package com.xvideo.downloader.download

import android.app.DownloadManager
import android.content.Context
import android.net.Uri
import android.os.Environment
import com.xvideo.downloader.parser.VideoVariant

/**
 * 基于系统 DownloadManager 的视频下载。
 * - 保存到 公共 Movies/XVideoDownloader/ 目录
 * - 通知栏显示进度，支持断点续传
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
}
