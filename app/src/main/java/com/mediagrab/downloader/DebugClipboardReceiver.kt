package com.mediagrab.downloader

import android.content.BroadcastReceiver
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.util.Log

/**
 * 调试用：通过 adb 注入剪贴板内容，用于自动化测试剪贴板自动解析链路。
 * 仅在 debug 构建下生效：
 *   adb shell am broadcast -n com.mediagrab.downloader/.DebugClipboardReceiver --es text "https://x.com/..."
 */
class DebugClipboardReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val isDebug = (context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0
        if (!isDebug) return
        val text = intent.getStringExtra("text") ?: return
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("debug", text))
        Log.i("DebugClipboard", "clipboard set: $text")
    }
}
