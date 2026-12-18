package com.mediagrab.downloader

import android.content.BroadcastReceiver
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.util.Log

/**
 * 仅 Debug 源集包含：通过 adb 注入剪贴板内容，用于本地自动化测试剪贴板解析链路。
 * Release 正式安装包物理不包含此类与清单声明。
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
