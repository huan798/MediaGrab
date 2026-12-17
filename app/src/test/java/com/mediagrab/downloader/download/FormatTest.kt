package com.mediagrab.downloader.download

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Format 纯逻辑层单测：不触碰任何 android.* 类，普通 JVM JUnit 直接运行。
 */
class FormatTest {

    private companion object {
        const val KB = 1024L
        const val MB = 1024L * 1024L
        const val GB = 1024L * 1024L * 1024L
    }

    // ------------------------------------------------------------------
    // formatBytes：B / KB / MB / GB 与边界
    // ------------------------------------------------------------------

    @Test
    fun zeroBytesIsZeroB() {
        assertEquals("0 B", formatBytes(0L))
    }

    @Test
    fun bytesBelowOneKbShowIntegerB() {
        assertEquals("1 B", formatBytes(1L))
        assertEquals("512 B", formatBytes(512L))
        assertEquals("1023 B", formatBytes(1023L))
    }

    @Test
    fun oneKbShowsOneDecimalKb() {
        assertEquals("1.0 KB", formatBytes(1024L))
        assertEquals("1.5 KB", formatBytes(1536L))
        assertEquals("10.0 KB", formatBytes(10L * 1024L))
        assertEquals("12.4 KB", formatBytes(13002342L / 1024L))
    }

    @Test
    fun kbToMbBoundary() {
        // 1048575 B = 1023.999 KB → 保留 1 位小数进位为 1024.0 KB（仍属 KB 区间）
        assertEquals("1024.0 KB", formatBytes(MB - 1L))
        assertEquals("1.0 MB", formatBytes(MB))
    }

    @Test
    fun mbBelowTenAndAtLeastTenBothKeepOneDecimal() {
        assertEquals("1.5 MB", formatBytes(1572864L))
        assertEquals("9.9 MB", formatBytes((9.9 * MB).toLong()))
        assertEquals("12.4 MB", formatBytes(13002342L))
    }

    @Test
    fun mbToGbBoundary() {
        assertEquals("1024.0 MB", formatBytes(GB - 1L))
        assertEquals("1.0 GB", formatBytes(GB))
    }

    @Test
    fun gbValuesKeepOneDecimal() {
        assertEquals("1.5 GB", formatBytes(1610612736L))
        assertEquals("3.0 GB", formatBytes(3221225472L))
        assertEquals("12.4 GB", formatBytes(13002342L * 1024L))
    }

    @Test
    fun negativeBytesTreatedAsZero() {
        assertEquals("0 B", formatBytes(-1L))
        assertEquals("0 B", formatBytes(-1024L))
        assertEquals("0 B", formatBytes(-GB))
        assertEquals("0 B", formatBytes(Long.MIN_VALUE))
    }

    @Test
    fun hugeBytesDoNotThrow() {
        val s = formatBytes(Long.MAX_VALUE)
        assertTrue("极大字节数应落到 GB 单位，实际：$s", s.endsWith(" GB"))
    }

    // ------------------------------------------------------------------
    // formatSpeed
    // ------------------------------------------------------------------

    @Test
    fun speedZeroOrNegativeIsEmptyString() {
        assertEquals("", formatSpeed(0L))
        assertEquals("", formatSpeed(-1L))
        assertEquals("", formatSpeed(-1024L * 1024L))
    }

    @Test
    fun speedPositiveAppendsPerSecond() {
        assertEquals("512 B/s", formatSpeed(512L))
        assertEquals("1.0 KB/s", formatSpeed(1024L))
        assertEquals("1.5 MB/s", formatSpeed(1572864L))
        assertEquals("12.4 MB/s", formatSpeed(13002342L))
        assertEquals("1.0 GB/s", formatSpeed(GB))
    }

    // ------------------------------------------------------------------
    // formatEta：null 场景
    // ------------------------------------------------------------------

    @Test
    fun etaReturnsNullWhenNoRemainingBytes() {
        assertNull(formatEta(0L, 1024L))
        assertNull(formatEta(-1L, 1024L))
        assertNull(formatEta(-1024L * 1024L, 1024L))
    }

    @Test
    fun etaReturnsNullWhenSpeedNotPositive() {
        assertNull(formatEta(1024L, 0L))
        assertNull(formatEta(1024L, -1L))
        assertNull(formatEta(1024L, -1024L * 1024L))
        assertNull(formatEta(0L, 0L))
    }

    // ------------------------------------------------------------------
    // formatEta：秒 / 分钟进位
    // ------------------------------------------------------------------

    @Test
    fun etaUnderOneMinuteShowsSeconds() {
        assertEquals("约 1 秒", formatEta(1L, 1L))
        assertEquals("约 5 秒", formatEta(5L, 1L))
        assertEquals("约 59 秒", formatEta(59L, 1L))
        assertEquals("约 7 秒", formatEta(10485760L, 1572864L)) // 10MB @ 1.5MB/s ≈ 6.67s → 向上取整 7s
    }

    @Test
    fun etaRoundsSecondsUp() {
        // 还有剩余字节就不能显示 0 秒
        assertEquals("约 1 秒", formatEta(1L, 1000L))
        assertEquals("约 2 秒", formatEta(1500L, 1000L))
        assertEquals("约 3 秒", formatEta(2001L, 1000L))
    }

    @Test
    fun etaAtSixtySecondsSwitchesToMinutes() {
        assertEquals("约 1 分 0 秒", formatEta(60L, 1L))
    }

    @Test
    fun etaSixtyOneSecondsIsOneMinuteOneSecond() {
        assertEquals("约 1 分 1 秒", formatEta(61L, 1L))
    }

    @Test
    fun etaLargeValuesUseMinutesOnly() {
        assertEquals("约 59 分 59 秒", formatEta(3599L, 1L))
        assertEquals("约 60 分 0 秒", formatEta(3600L, 1L))
    }

    @Test
    fun etaHugeValuesDoNotOverflow() {
        val eta = formatEta(Long.MAX_VALUE, 1L)
        assertTrue("极大剩余字节应正常格式化为分钟，实际：$eta", eta != null && eta.startsWith("约 ") && eta.endsWith(" 秒"))
    }

    // ------------------------------------------------------------------
    // 负值/异常输入容错
    // ------------------------------------------------------------------

    @Test
    fun allNegativeInputsTolerated() {
        assertEquals("0 B", formatBytes(-42L))
        assertEquals("", formatSpeed(-42L))
        assertNull(formatEta(-42L, -42L))
        assertNull(formatEta(-42L, 1000L))
        assertNull(formatEta(1000L, -42L))
    }
}
