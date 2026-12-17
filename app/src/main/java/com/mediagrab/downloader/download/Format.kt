package com.mediagrab.downloader.download

import java.util.Locale

/**
 * 下载进度展示用的纯 Kotlin 格式化工具（不依赖 android.*，JVM 单测可直接运行）。
 * 数值与单位之间统一使用一个半角空格，如 "12.4 MB"、"1.5 MB/s"、"约 1 分 5 秒"。
 */

private const val KB = 1024L
private const val MB = 1024L * 1024L
private const val GB = 1024L * 1024L * 1024L

/**
 * 字节数人类可读格式：
 * - 负值按 0 处理 → "0 B"
 * - < 1024 → "N B"（整数，不带小数）
 * - KB / MB / GB 一律保留 1 位小数：<10 如 "1.5 MB"，>=10 如 "12.4 MB"
 *   （统一位数，进度刷新时数值宽度稳定不跳动）
 */
fun formatBytes(bytes: Long): String {
    val v = if (bytes > 0L) bytes else 0L
    return when {
        v < KB -> "$v B"
        v < MB -> oneDecimal(v, KB) + " KB"
        v < GB -> oneDecimal(v, MB) + " MB"
        else -> oneDecimal(v, GB) + " GB"
    }
}

/** 固定 Locale.ROOT，保证小数点恒为 '.'，不受系统语言影响 */
private fun oneDecimal(bytes: Long, unit: Long): String =
    String.format(Locale.ROOT, "%.1f", bytes.toDouble() / unit.toDouble())

/**
 * 下载速度：formatBytes(bps) + "/s"，如 "1.5 MB/s"；
 * bps <= 0（尚无速度/未知）返回空串，由 UI 自行隐藏。
 */
fun formatSpeed(bps: Long): String = if (bps <= 0L) "" else formatBytes(bps) + "/s"

/**
 * 剩余时间估算：
 * - speedBps <= 0 或 remainingBytes <= 0 → null（不展示）
 * - 秒数向上取整（还有剩余字节就不显示 0 秒）
 * - < 60s → "约 N 秒"；>= 60s → "约 N 分 M 秒"
 */
fun formatEta(remainingBytes: Long, speedBps: Long): String? {
    if (remainingBytes <= 0L || speedBps <= 0L) return null
    val seconds = (remainingBytes - 1L) / speedBps + 1L
    return if (seconds < 60L) {
        "约 $seconds 秒"
    } else {
        "约 ${seconds / 60L} 分 ${seconds % 60L} 秒"
    }
}
