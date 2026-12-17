package com.mediagrab.downloader.service

import android.accessibilityservice.AccessibilityService
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.Log
import android.view.Gravity
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.widget.TextView
import com.mediagrab.downloader.MainActivity

/**
 * 复制链接提醒服务（无障碍）。
 *
 * Android 10 起后台应用读不到剪贴板，也无源监听「复制」动作；但复制链接时
 * 抖音/X 等会弹出系统 Toast（如「链接已复制」「Link copied」），Toast 会产生
 * 全局无障碍事件（typeNotificationStateChanged）。
 *
 * 链路：检测到复制提示 → 悬浮条提醒（需悬浮窗权限）→ 点击跳回本应用
 * → 获得前台焦点后合法读取剪贴板 → 自动解析（复用 MainActivity 现有逻辑）。
 *
 * 权限说明：本服务仅监听通知类事件、不读取窗口内容；被系统绑定的无障碍服务
 * 属于后台启动 Activity 的豁免类别，跳转合法。
 */
class CopyDetectService : AccessibilityService() {

    companion object {
        private const val TAG = "CopyDetect"
        /** 重复提示去抖：3 秒内的连续复制只提醒一次（太长会让用户觉得"没反应"） */
        private const val DEBOUNCE_MS = 3_000L
        private const val AUTO_DISMISS_MS = 6_000L

        /** 服务是否已连接（进程内绑定状态） */
        @Volatile
        var isRunning: Boolean = false
            private set

        /**
         * 读取系统设置里的真实开关状态（设置页展示用）。
         * 比 isRunning 可靠：不依赖本进程绑定时机，MIUI 上也能反映实际状态。
         */
        fun systemEnabled(context: Context): Boolean {
            val cn = android.content.ComponentName(context, CopyDetectService::class.java)
            val expected = setOf(cn.flattenToString(), cn.flattenToShortString())
            val enabled = Settings.Secure.getString(
                context.contentResolver,
                Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
            ) ?: return false
            return enabled.split(':').any { it.trim() in expected }
        }

        private var lastToastAt = 0L
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private var floatingBar: TextView? = null
    private var dismissTask: Runnable? = null

    override fun onServiceConnected() {
        super.onServiceConnected()
        isRunning = true
        Log.i(TAG, "无障碍服务已连接")
    }

    override fun onUnbind(intent: Intent?): Boolean {
        isRunning = false
        removeFloatingBar()
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        isRunning = false
        removeFloatingBar()
        super.onDestroy()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null || event.eventType != AccessibilityEvent.TYPE_NOTIFICATION_STATE_CHANGED) return
        val cd = event.contentDescription?.toString().orEmpty()
        val text = event.text?.joinToString(" ").orEmpty() + " " + cd
        Log.d(TAG, "收到通知事件（来源=${event.packageName}，文本=[$text]）")
        // 两类触发源：
        // 1. 抖音等应用自己的复制 Toast（文本含「复制/拷贝/copied」）
        // 2. X（Twitter）等走系统剪贴板气泡的应用不产生 Toast 事件，
        //    但 MIUI 的智能剪贴板服务（com.xiaomi.aicr）会发出空文本通知事件，
        //    实测与复制动作一一对应，作为 MIUI 上的通用复制信号（点进去后读剪贴板校验）
        val src = event.packageName?.toString().orEmpty()
        val hit = text.contains("复制") || text.contains("拷贝") ||
            text.contains("copied", ignoreCase = true) ||
            src == "com.xiaomi.aicr"
        if (!hit) return
        val now = System.currentTimeMillis()
        if (now - lastToastAt < DEBOUNCE_MS) return
        lastToastAt = now
        Log.i(TAG, "检测到复制提示（来源=$src）")
        showFloatingBar()
        // 弹出横幅通知；用户点进 app 后由 MainActivity 取消
        QuickNotify.postDetected(this)
    }

    override fun onInterrupt() {}

    /** 悬浮提醒条：底部居中，点击跳转本应用，6 秒自动消失 */
    private fun showFloatingBar() {
        removeFloatingBar()
        val wm = getSystemService(WINDOW_SERVICE) as WindowManager
        val density = resources.displayMetrics.density
        fun dp(v: Int) = (v * density).toInt()

        val bar = TextView(this).apply {
            text = "检测到复制链接 · 点此下载"
            setTextColor(Color.WHITE)
            textSize = 14f
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(20), dp(12), dp(20), dp(12))
            background = GradientDrawable().apply {
                cornerRadius = dp(28).toFloat()
                setColor(0xEE101014.toInt())
                setStroke(dp(1), 0x33FFFFFF)
            }
            elevation = dp(4).toFloat()
        }

        // 关键：用 TYPE_ACCESSIBILITY_OVERLAY（无障碍服务专属悬浮层），
        // 不需要悬浮窗权限，且不受 MIUI 对第三方应用后台悬浮窗的限制。
        // 普通 TYPE_APPLICATION_OVERLAY 在 MIUI 上 addView 成功但经常不渲染。
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            y = dp(220)
        }

        fun dismiss() {
            mainHandler.removeCallbacks(dismissTask ?: return)
            removeFloatingBar()
        }

        bar.setOnClickListener {
            dismiss()
            val intent = Intent(this, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                putExtra("from_copy", true)
            }
            startActivity(intent)
        }

        runCatching { wm.addView(bar, params) }
            .onSuccess {
                floatingBar = bar
                dismissTask = Runnable { removeFloatingBar() }
                mainHandler.postDelayed(dismissTask!!, AUTO_DISMISS_MS)
            }
            .onFailure { Log.w(TAG, "悬浮条添加失败: ${it.message}") }
    }

    private fun removeFloatingBar() {
        val bar = floatingBar ?: return
        floatingBar = null
        dismissTask?.let { mainHandler.removeCallbacks(it) }
        dismissTask = null
        runCatching {
            (getSystemService(WINDOW_SERVICE) as WindowManager).removeView(bar)
        }
    }
}
