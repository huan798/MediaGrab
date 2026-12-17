package com.mediagrab.downloader.service

import android.app.PendingIntent
import android.content.Intent
import android.os.Build
import android.service.quicksettings.TileService
import com.mediagrab.downloader.MainActivity

/**
 * 快捷设置磁贴：下拉状态栏快捷面板，点「视频下载」磁贴 → 跳转本应用
 * → 获得前台焦点后自动读取剪贴板解析（复用 MainActivity 现有逻辑）。
 * 磁贴本身不读剪贴板（Android 10+ 后台无权限），只做跳转入口。
 */
class QuickDownloadTileService : TileService() {

    override fun onClick() {
        super.onClick()
        val intent = Intent(this, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val pi = PendingIntent.getActivity(
                this, 0, intent,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            startActivityAndCollapse(pi)
        } else {
            @Suppress("DEPRECATION")
            startActivityAndCollapse(intent)
        }
    }
}
