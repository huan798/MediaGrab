package com.mediagrab.downloader.service

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.RingtoneManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.mediagrab.downloader.MainActivity
import com.mediagrab.downloader.R

/**
 * 识别态横幅通知（不保留常驻通知）：
 * - 无障碍检测到「复制链接」后弹出横幅「已识别到复制的链接」（可划走、点按自动消失）
 * - 用户点进 app 后由 MainActivity 清除
 *
 * MIUI 注意事项（社区实测结论）：
 * 1. channel 必须带声音/振动——MIUI 会抑制完全静音通知的横幅弹出
 * 2. builder 必须显式 setPriority(PRIORITY_MAX)，否则被 MIUI 当 DEFAULT 处理不抬头
 * 3. MIUI 的「悬浮通知」开关默认关闭且代码无法开启，设置页引导用户手动开启
 */
object QuickNotify {
    const val CHANNEL_HIT_ID = "quick_entry_hit_v3"
    private val CHANNEL_HIT_LEGACY_IDS =
        arrayOf("quick_entry_hit", "quick_entry_hit_v2", "quick_entry")
    const val NOTIFICATION_ID = 1001
    private const val REQUEST_CODE = 10

    /** 横幅是否正在展示；MainActivity 恢复时据此判断是否清除 */
    @Volatile
    var showingDetected: Boolean = false
        private set

    fun postDetected(context: Context) = post(context)

    fun cancel(context: Context) {
        NotificationManagerCompat.from(context).cancel(NOTIFICATION_ID)
        showingDetected = false
    }

    private fun post(context: Context) {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS)
            != PackageManager.PERMISSION_GRANTED
        ) return
        val nm = NotificationManagerCompat.from(context)
        ensureChannel(nm)
        val pi = PendingIntent.getActivity(
            context, REQUEST_CODE,
            Intent(context, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                .putExtra("from_copy", true),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val notification = NotificationCompat.Builder(context, CHANNEL_HIT_ID)
            .setSmallIcon(R.drawable.ic_quick_download)
            .setContentTitle("已识别到复制的链接")
            .setContentText("点此自动解析并下载")
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setDefaults(NotificationCompat.DEFAULT_ALL)
            .setAutoCancel(true)
            .setOngoing(false)
            .setContentIntent(pi)
            .build()
        runCatching { nm.notify(NOTIFICATION_ID, notification) }
        showingDetected = true
    }

    private fun ensureChannel(nm: NotificationManagerCompat) {
        if (Build.VERSION.SDK_INT < 26) return
        CHANNEL_HIT_LEGACY_IDS.forEach { nm.deleteNotificationChannel(it) }
        // channel 重要性创建后不可改，识别态固定走独立 HIGH channel
        NotificationChannel(CHANNEL_HIT_ID, "识别到链接", NotificationManager.IMPORTANCE_HIGH).apply {
            val attrs = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_NOTIFICATION)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build()
            setSound(
                RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION),
                attrs,
            )
            enableVibration(true)
        }.also { nm.createNotificationChannel(it) }
    }
}
