package com.mediagrab.downloader.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection

/**
 * M3E 风格的「曲奇」不规则圆角形：用于播放按钮与空状态插画，
 * 打破千篇一律的正圆，形成品牌化的 hero 时刻。
 */
val BlobShape = object : Shape {
    override fun createOutline(
        size: Size,
        layoutDirection: LayoutDirection,
        density: Density,
    ): Outline {
        val w = size.width
        val h = size.height
        fun pt(x: Float, y: Float) = Offset(x * w, y * h)
        val path = Path().apply {
            val start = pt(0.50f, 0.02f)
            moveTo(start.x, start.y)
            val c1 = pt(0.72f, 0.00f); val c2 = pt(0.93f, 0.15f); val p1 = pt(0.96f, 0.40f)
            cubicTo(c1.x, c1.y, c2.x, c2.y, p1.x, p1.y)
            val c3 = pt(0.99f, 0.66f); val c4 = pt(0.85f, 0.90f); val p2 = pt(0.58f, 0.96f)
            cubicTo(c3.x, c3.y, c4.x, c4.y, p2.x, p2.y)
            val c5 = pt(0.31f, 1.02f); val c6 = pt(0.07f, 0.86f); val p3 = pt(0.01f, 0.60f)
            cubicTo(c5.x, c5.y, c6.x, c6.y, p3.x, p3.y)
            val c7 = pt(-0.05f, 0.34f); val c8 = pt(0.20f, 0.04f)
            cubicTo(c7.x, c7.y, c8.x, c8.y, start.x, start.y)
            close()
        }
        return Outline.Generic(path)
    }
}
