package com.xvideo.downloader.service

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.xvideo.downloader.MainActivity
import com.xvideo.downloader.R

/**
 * 快捷入口常驻通知（两种状态）：
 * - 默认态：中性文案「点此解析剪贴板链接」，平时一直挂着
 * - 识别态：无障碍检测到「复制链接」提示后，通知变为「已识别到链接」
 *   （用独立高优先级 channel，位置更显眼，但静默不打扰）
 * - 用户点进 app 后由 MainActivity 恢复默认态
 *
 * MainActivity 与 CopyDetectService 共用本对象。
 */
object QuickNotify {
    /** 默认态 channel：重要性 MIN，安静地挂在通知栏 */
    private const val CHANNEL_IDLE = "quick_entry"

    /**
     * 识别态 channel：重要性 HIGH → 横幅弹出（heads-up）。
     * MIUI 注意事项（社区实测结论）：
     * 1. channel 必须带声音/振动——MIUI 会抑制完全静音通知的横幅弹出
     * 2. MIUI 的「悬浮通知」开关默认关闭且代码无法开启，需引导用户手动开
     *    （设置页跳转用 CHANNEL_HIT_ID）
     * id 带 v3：旧版本通道重要性创建后不可改，换新 id 才生效。
     */
    const val CHANNEL_HIT_ID = "quick_entry_hit_v3"
    private val CHANNEL_HIT_LEGACY_IDS =
        arrayOf("quick_entry_hit", "quick_entry_hit_v2")

    const val NOTIFICATION_ID = 1001
    private const val REQUEST_CODE = 10

    /** 通知当前是否处于「识别到链接」状态；MainActivity 恢复默认态前据此判断 */
    @Volatile
    var showingDetected: Boolean = false
        private set

    fun postDefault(context: Context) = post(context, detected = false)

    fun postDetected(context: Context) = post(context, detected = true)

    fun cancel(context: Context) {
        NotificationManagerCompat.from(context).cancel(NOTIFICATION_ID)
        showingDetected = false
    }

    private fun post(context: Context, detected: Boolean) {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS)
            != PackageManager.PERMISSION_GRANTED
        ) return
        val nm = NotificationManagerCompat.from(context)
        if (Build.VERSION.SDK_INT >= 26) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL_IDLE, "快捷入口", NotificationManager.IMPORTANCE_MIN),
            )
            // 清理旧版本通道
            CHANNEL_HIT_LEGACY_IDS.forEach { nm.deleteNotificationChannel(it) }
            // 识别态通道：HIGH + 声音/振动（MIUI 会抑制静音通知的横幅弹出）
            NotificationChannel(CHANNEL_HIT_ID, "识别到链接", NotificationManager.IMPORTANCE_HIGH).apply {
                val attrs = android.media.AudioAttributes.Builder()
                    .setUsage(android.media.AudioAttributes.USAGE_NOTIFICATION)
                    .setContentType(android.media.AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build()
                setSound(
                    android.media.RingtoneManager.getDefaultUri(android.media.RingtoneManager.TYPE_NOTIFICATION),
                    attrs,
                )
                enableVibration(true)
            }.also { nm.createNotificationChannel(it) }
        }
        val pi = PendingIntent.getActivity(
            context, REQUEST_CODE,
            Intent(context, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                .putExtra("from_copy", true),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val builder = NotificationCompat.Builder(context, if (detected) CHANNEL_HIT_ID else CHANNEL_IDLE)
            .setSmallIcon(R.drawable.ic_quick_download)
            .setOngoing(true)
            .setContentIntent(pi)
        if (detected) {
            builder.setContentTitle("已识别到复制的链接")
            builder.setContentText("点此自动解析并下载")
            // MIUI 实测：不显式设 PRIORITY_HIGH/MAX 会被当 DEFAULT 处理，横幅不弹出
            builder.setPriority(NotificationCompat.PRIORITY_MAX)
            builder.setCategory(NotificationCompat.CATEGORY_MESSAGE)
            builder.setDefaults(NotificationCompat.DEFAULT_ALL)
        } else {
            builder.setContentTitle("点此解析剪贴板链接")
            builder.setContentText("从抖音/X 复制链接后，点这里快速解析下载")
        }
        runCatching { nm.notify(NOTIFICATION_ID, builder.build()) }
        showingDetected = detected
    }
}
