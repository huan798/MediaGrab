package com.mediagrab.downloader.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.keyframes
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import kotlin.math.hypot
import kotlin.math.min

/** 带独立顶点圆角半径的归一化多边形顶点 */
private data class RoundedVertex(val x: Float, val y: Float, val radius: Float)

/**
 * 将归一化顶点列表构建为每个转角拥有独立平滑相切圆角的闭合 [Path]。
 */
private fun buildVariableRoundedPath(
    vertices: List<RoundedVertex>,
    width: Float,
    height: Float,
    offsetY: Float = 0f,
): Path {
    val path = Path()
    val n = vertices.size
    if (n < 3) return path

    val pts = vertices.map { Offset(it.x * width, it.y * height + offsetY) }
    val scale = min(width, height)

    for (i in 0 until n) {
        val prev = pts[(i - 1 + n) % n]
        val curr = pts[i]
        val next = pts[(i + 1) % n]

        val v1x = prev.x - curr.x
        val v1y = prev.y - curr.y
        val len1 = hypot(v1x, v1y).coerceAtLeast(0.001f)

        val v2x = next.x - curr.x
        val v2y = next.y - curr.y
        val len2 = hypot(v2x, v2y).coerceAtLeast(0.001f)

        val cut = (vertices[i].radius * scale).coerceAtMost(min(len1, len2) * 0.48f)
        val start = Offset(curr.x + (v1x / len1) * cut, curr.y + (v1y / len1) * cut)
        val end = Offset(curr.x + (v2x / len2) * cut, curr.y + (v2y / len2) * cut)

        if (i == 0) {
            path.moveTo(start.x, start.y)
        } else {
            path.lineTo(start.x, start.y)
        }
        path.quadraticTo(curr.x, curr.y, end.x, end.y)
    }
    path.close()
    return path
}

/** MediaGrab 桌面图标 M 主体的 12 个精确几何控制点 */
private val M_VERTICES = listOf(
    RoundedVertex(0.140f, 0.205f, 0.115f), // 左上丰满圆肩
    RoundedVertex(0.358f, 0.205f, 0.055f), // 左肩内沿
    RoundedVertex(0.500f, 0.382f, 0.024f), // 上方中心 V 谷
    RoundedVertex(0.642f, 0.205f, 0.055f), // 右肩内沿
    RoundedVertex(0.860f, 0.205f, 0.115f), // 右上丰满圆肩
    RoundedVertex(0.860f, 0.795f, 0.066f), // 右下外脚
    RoundedVertex(0.662f, 0.795f, 0.050f), // 右下内脚
    RoundedVertex(0.662f, 0.662f, 0.014f), // 右内腋
    RoundedVertex(0.500f, 0.792f, 0.064f), // 下方中心 V 托底
    RoundedVertex(0.338f, 0.662f, 0.014f), // 左内腋
    RoundedVertex(0.338f, 0.795f, 0.050f), // 左下内脚
    RoundedVertex(0.140f, 0.795f, 0.066f), // 左下外脚
)

/** MediaGrab 桌面图标中央圆角向下箭头 ↓ 的 7 个精确几何控制点 */
private val ARROW_VERTICES = listOf(
    RoundedVertex(0.448f, 0.422f, 0.022f), // 箭杆左上
    RoundedVertex(0.552f, 0.422f, 0.022f), // 箭杆右上
    RoundedVertex(0.552f, 0.532f, 0.010f), // 右翼内拐角
    RoundedVertex(0.644f, 0.532f, 0.026f), // 右翼外尖
    RoundedVertex(0.500f, 0.684f, 0.032f), // 箭头底尖
    RoundedVertex(0.356f, 0.532f, 0.026f), // 左翼外尖
    RoundedVertex(0.448f, 0.532f, 0.010f), // 左翼内拐角
)

/**
 * 绘制 MediaGrab 矢量 M + 箭头核心图形（支持独立控制箭头位移与斜向流光相位）。
 */
private fun DrawScope.drawMediaGrabMark(
    arrowShiftPx: Float = 0f,
    sheenProgress: Float = -1f,
) {
    val w = size.width
    val h = size.height
    val mPath = buildVariableRoundedPath(M_VERTICES, w, h)

    // 1. M 主体青蓝 → 电光蓝 → 霓虹紫三段品牌渐变（还原 MM3 图标色阶）
    val brandGradient = Brush.linearGradient(
        colorStops = arrayOf(
            0.00f to Color(0xFF1CC8FF),
            0.46f to Color(0xFF3E5BFF),
            1.00f to Color(0xFFC238FF),
        ),
        start = Offset(w * 0.14f, h * 0.18f),
        end = Offset(w * 0.86f, h * 0.82f),
    )
    drawPath(path = mPath, brush = brandGradient)

    clipPath(mPath) {
        // 2. 原图标左上弧形玻璃折射切面高光
        val facetPath = Path().apply {
            moveTo(0f, 0f)
            lineTo(w, 0f)
            lineTo(w * 0.90f, h * 0.30f)
            cubicTo(
                w * 0.58f, h * 0.34f,
                w * 0.27f, h * 0.44f,
                w * 0.12f, h * 0.72f,
            )
            lineTo(0f, h * 0.72f)
            close()
        }
        drawPath(
            path = facetPath,
            brush = Brush.linearGradient(
                colors = listOf(
                    Color.White.copy(alpha = 0.22f),
                    Color.White.copy(alpha = 0.08f),
                ),
                start = Offset(w * 0.15f, h * 0.18f),
                end = Offset(w * 0.75f, h * 0.60f),
            ),
        )

        // 3. 动态柔和玻璃流光掠过
        if (sheenProgress in -0.4f..1.4f) {
            val sx = w * sheenProgress
            drawRect(
                brush = Brush.linearGradient(
                    colors = listOf(
                        Color.Transparent,
                        Color.White.copy(alpha = 0.24f),
                        Color.Transparent,
                    ),
                    start = Offset(sx - w * 0.22f, 0f),
                    end = Offset(sx + w * 0.22f, h * 0.55f),
                ),
            )
        }
    }

    // 4. 中央独立运动的圆角纯白下载箭头 ↓（带极轻微柔和底影增强立体感）
    val arrowShadowPath = buildVariableRoundedPath(
        ARROW_VERTICES, w, h, offsetY = arrowShiftPx + h * 0.012f
    )
    drawPath(path = arrowShadowPath, color = Color(0xFF1A1464).copy(alpha = 0.18f))

    val arrowPath = buildVariableRoundedPath(ARROW_VERTICES, w, h, offsetY = arrowShiftPx)
    drawPath(path = arrowPath, color = Color.White)
}

/**
 * 首屏专属动态品牌主角组件：
 * - 进场：M 主体弹性绽放 + 下载箭头从上方轻盈落位；
 * - 待机：青紫双色环境柔光呼吸 + 渐隐同心波纹环 + 无重力轻悬浮 + 下载箭头周期轻点 + 玻璃流光。
 */
@Composable
fun AnimatedAppLogoHero(
    modifier: Modifier = Modifier,
    heroSize: Dp = 156.dp,
) {
    val isDark = MaterialTheme.colorScheme.background.luminance() < 0.5f

    // 进场动画：图标弹性绽放 + 箭头落位
    val entranceScale = remember { Animatable(0.74f) }
    val entranceArrowOffset = remember { Animatable(-14f) }
    LaunchedEffect(Unit) {
        launch {
            entranceScale.animateTo(
                targetValue = 1f,
                animationSpec = spring(
                    dampingRatio = 0.68f,
                    stiffness = Spring.StiffnessMediumLow,
                ),
            )
        }
        launch {
            entranceArrowOffset.animateTo(
                targetValue = 0f,
                animationSpec = spring(
                    dampingRatio = 0.62f,
                    stiffness = Spring.StiffnessLow,
                ),
            )
        }
    }

    val infinite = rememberInfiniteTransition(label = "brandLogoHero")

    // 无重力上下微悬浮（±3.5dp）
    val floatY by infinite.animateFloat(
        initialValue = -3.5f,
        targetValue = 3.5f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 2800, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "floatY",
    )

    // 背景青紫柔光呼吸缩放
    val glowPulse by infinite.animateFloat(
        initialValue = 0.88f,
        targetValue = 1.08f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 3000, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "glowPulse",
    )

    // 缓慢向外扩散消散的能量细波纹（0 → 1）
    val ripplePhase by infinite.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 3400, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "ripplePhase",
    )

    // 中央下载箭头克制灵动的周期向下轻点回弹
    val arrowBounceDp by infinite.animateFloat(
        initialValue = 0f,
        targetValue = 0f,
        animationSpec = infiniteRepeatable(
            animation = keyframes {
                durationMillis = 2600
                0f at 0 using FastOutSlowInEasing
                3.6f at 520 using FastOutSlowInEasing
                -0.8f at 920 using FastOutSlowInEasing
                0f at 1300 using LinearEasing
                0f at 2600
            },
            repeatMode = RepeatMode.Restart,
        ),
        label = "arrowBounce",
    )

    // 玻璃斜切流光周期扫掠
    val sheenPhase by infinite.animateFloat(
        initialValue = -0.6f,
        targetValue = 2.2f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 3600, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "sheenPhase",
    )

    Box(
        modifier = modifier
            .size(heroSize)
            .graphicsLayer {
                scaleX = entranceScale.value
                scaleY = entranceScale.value
            },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val cx = size.width * 0.5f
            val cy = size.height * 0.5f
            val baseR = size.minDimension * 0.34f

            // 1. 背后的青蓝-紫粉双色呼吸环境柔光（Ambient Radial Glow）
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        Color(0xFF3E7BFF).copy(alpha = if (isDark) 0.26f else 0.16f),
                        Color(0xFFC238FF).copy(alpha = if (isDark) 0.14f else 0.08f),
                        Color.Transparent,
                    ),
                    center = Offset(cx, cy),
                    radius = baseR * 1.48f * glowPulse,
                ),
                radius = baseR * 1.48f * glowPulse,
                center = Offset(cx, cy),
            )

            // 2. 向外缓慢荡开渐隐的极细同心波纹环
            val rippleR = baseR * (0.86f + 0.56f * ripplePhase)
            val rippleAlpha = (1f - ripplePhase) * (if (isDark) 0.30f else 0.22f)
            drawCircle(
                brush = Brush.linearGradient(
                    colors = listOf(
                        Color(0xFF1CC8FF).copy(alpha = rippleAlpha),
                        Color(0xFFC238FF).copy(alpha = rippleAlpha),
                    ),
                ),
                radius = rippleR,
                center = Offset(cx, cy),
                style = Stroke(width = 1.5.dp.toPx()),
            )

            // 3. 悬浮的圆润自适应图标底座 + 1:1 原生矢量 M + 灵动下载箭头
            val cardSize = size.minDimension * 0.66f
            val cardLeft = (size.width - cardSize) * 0.5f
            val cardTop = (size.height - cardSize) * 0.5f + floatY.dp.toPx()
            val cardCorner = CornerRadius(cardSize * 0.26f, cardSize * 0.26f)

            // 柔和悬浮投影
            drawRoundRect(
                color = Color(0xFF3540B2).copy(alpha = if (isDark) 0.30f else 0.12f),
                topLeft = Offset(cardLeft, cardTop + 6.dp.toPx()),
                size = Size(cardSize, cardSize),
                cornerRadius = cardCorner,
            )

            // 图标温润底牌（对齐 adaptive icon #F3F1FE / 深色晶石暗底）
            drawRoundRect(
                color = if (isDark) Color(0xFF1E1F2B) else Color(0xFFF6F4FF),
                topLeft = Offset(cardLeft, cardTop),
                size = Size(cardSize, cardSize),
                cornerRadius = cardCorner,
            )
            // 极细高光描边
            drawRoundRect(
                color = if (isDark) Color.White.copy(alpha = 0.10f) else Color.White.copy(alpha = 0.85f),
                topLeft = Offset(cardLeft, cardTop),
                size = Size(cardSize, cardSize),
                cornerRadius = cardCorner,
                style = Stroke(width = 1.2.dp.toPx()),
            )

            // 在底牌内部绘制 1:1 矢量 M + 动态箭头
            withTransform({
                translate(left = cardLeft, top = cardTop)
            }) {
                // 临时缩放画布作用域至 cardSize x cardSize
                val inset = cardSize * 0.04f
                withTransform({
                    translate(left = inset, top = inset)
                    val s = (cardSize - inset * 2f) / size.width
                    scale(scaleX = s, scaleY = (cardSize - inset * 2f) / size.height, pivot = Offset.Zero)
                }) {
                    // 箭头位移换算回外层坐标系以保证比例一致
                    val scaleBack = size.height / (cardSize - inset * 2f)
                    val totalArrowShift = (entranceArrowOffset.value + arrowBounceDp).dp.toPx() * scaleBack
                    drawMediaGrabMark(
                        arrowShiftPx = totalArrowShift,
                        sheenProgress = sheenPhase,
                    )
                }
            }
        }
    }
}

/**
 * 紧凑静态版品牌图标徽章（用于 GitHub 关于与支持弹窗头部等场景，保持全应用品牌视觉一致）。
 */
@Composable
fun BrandLogoBadge(
    size: Dp = 54.dp,
    modifier: Modifier = Modifier,
) {
    val isDark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    Canvas(modifier = modifier.size(size)) {
        val corner = CornerRadius(this.size.width * 0.26f, this.size.height * 0.26f)
        drawRoundRect(
            color = if (isDark) Color(0xFF232433) else Color(0xFFF3F1FE),
            size = this.size,
            cornerRadius = corner,
        )
        drawMediaGrabMark()
    }
}
