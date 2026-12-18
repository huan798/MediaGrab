package com.mediagrab.downloader.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.random.Random

/**
 * 按压反馈：按下时整体轻微缩小（0.96），松手回弹。
 * 用法：`Modifier.pressScale(interactionSource)`，同时把同一 [interactionSource] 传给 clickable/IconButton。
 */
@Composable
fun Modifier.pressScale(
    interactionSource: InteractionSource,
    pressedScale: Float = 0.96f,
): Modifier {
    val pressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) pressedScale else 1f,
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
        label = "pressScale",
    )
    return this.graphicsLayer {
        scaleX = scale
        scaleY = scale
    }
}

/**
 * 骨架屏微光：无限循环的斜向平移三段渐变（surfaceContainerHighest 基调 + White 30% 高光带）。
 */
@Composable
fun shimmerBrush(): Brush {
    val base = MaterialTheme.colorScheme.surfaceContainerHighest
    val highlight = Color.White.copy(alpha = 0.30f)
    val transition = rememberInfiniteTransition(label = "shimmer")
    val progress by transition.animateFloat(
        initialValue = -1f,
        targetValue = 2f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1200, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "shimmerProgress",
    )
    return Brush.linearGradient(
        colors = listOf(base, highlight, base),
        start = Offset(progress * 600f, 0f),
        end = Offset(progress * 600f + 300f, 300f),
    )
}

/**
 * 进度条流光叠层：透明基调 + 斜向移动高光带（保留底下 primary→tertiary 渐变不被遮盖）。
 */
@Composable
fun progressShineBrush(): Brush {
    val highlight = Color.White.copy(alpha = 0.45f)
    val transition = rememberInfiniteTransition(label = "progressShine")
    val progress by transition.animateFloat(
        initialValue = -0.6f,
        targetValue = 1.8f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1500, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "progressShineOffset",
    )
    return Brush.linearGradient(
        colors = listOf(Color.Transparent, highlight, Color.Transparent),
        start = Offset(progress * 700f, 0f),
        end = Offset(progress * 700f + 220f, 80f),
    )
}

/** 垃圾桶破碎飞散的单颗几何粒子参数 */
private data class ShatterParticle(
    val vx: Float,
    val vy: Float,
    val sizeDp: Float,
    val isShard: Boolean,
    val initialAngle: Float,
    val angularVel: Float,
    val color: Color,
)

private fun buildShatterParticles(seed: Int): List<ShatterParticle> {
    val rng = Random(seed)
    val palette = listOf(
        Color.White,
        Color.White,
        Color(0xFFEF4444),
        Color(0xFFDC2626),
        Color(0xFFFF6B4A),
        Color(0xFFFFCDD2),
    )
    return List(28) { idx ->
        val baseAngle = (idx.toFloat() / 28f) * (2f * PI.toFloat()) + (rng.nextFloat() - 0.5f) * 0.35f
        val speed = 70f + rng.nextFloat() * 165f
        // 叠加轻微向右爆裂惯性，契合向右继续拉扯的手势方向
        val vx = cos(baseAngle) * speed + 24f
        val vy = sin(baseAngle) * speed - 18f
        ShatterParticle(
            vx = vx,
            vy = vy,
            sizeDp = 3.2f + rng.nextFloat() * 5.4f,
            isShard = idx % 3 != 0,
            initialAngle = rng.nextFloat() * 360f,
            angularVel = (rng.nextFloat() - 0.5f) * 540f,
            color = palette[idx % palette.size],
        )
    }
}

/**
 * 二段式往右滑动删除容器（已下载条幅 & 历史记录条通用）：
 * - 第一段（0 ~ [revealWidth]）：向右拉出左侧红色垃圾桶按钮，松手停驻，点击垃圾桶触发 [onDelete]；
 * - 第二段（按住不松继续往右滑超过 [shatterThreshold]）：进入蓄力微颤放大，越过临界点瞬间触发重触感 +
 *   垃圾桶粒子破碎爆炸动效，条幅平滑回弹并自动弹出 [onDelete] 删除选择弹窗。
 */
@Composable
fun SwipeRevealDeleteBox(
    onDelete: () -> Unit,
    modifier: Modifier = Modifier,
    revealWidth: Dp = 76.dp,
    chargeStartWidth: Dp = 112.dp,
    shatterThreshold: Dp = 168.dp,
    actionShape: Shape = RoundedCornerShape(20.dp),
    content: @Composable () -> Unit,
) {
    val density = LocalDensity.current
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()

    val revealPx = with(density) { revealWidth.toPx() }
    val chargeStartPx = with(density) { chargeStartWidth.toPx() }
    val shatterPx = with(density) { shatterThreshold.toPx() }
    val gapPx = with(density) { 8.dp.toPx() }

    val offsetX = remember { Animatable(0f) }
    val shatterAnim = remember { Animatable(0f) }
    var isShattering by remember { mutableStateOf(false) }
    var shatteredInThisDrag by remember { mutableStateOf(false) }
    var revealHapticFired by remember { mutableStateOf(false) }
    var boxHeightPx by remember { mutableIntStateOf(0) }
    var burstCenterX by remember { mutableFloatStateOf(0f) }
    var burstSeed by remember { mutableIntStateOf(1) }
    val particles = remember(burstSeed) { buildShatterParticles(burstSeed) }

    // 二段蓄力期垃圾桶高频微颤相位
    val shakeTransition = rememberInfiniteTransition(label = "trashChargeShake")
    val shakeWave by shakeTransition.animateFloat(
        initialValue = -1f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 48, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "shakeWave",
    )

    val fraction = (offsetX.value / revealPx).coerceIn(0f, 1f)
    val chargeFraction = if (offsetX.value > chargeStartPx) {
        ((offsetX.value - chargeStartPx) / (shatterPx - chargeStartPx)).coerceIn(0f, 1f)
    } else 0f
    val isRevealed = !isShattering && offsetX.value > revealPx * 0.5f

    fun animateTo(target: Float) {
        scope.launch {
            offsetX.animateTo(
                targetValue = target,
                animationSpec = spring(
                    dampingRatio = 0.8f,
                    stiffness = Spring.StiffnessMedium,
                ),
            )
            if (target == 0f) revealHapticFired = false
        }
    }

    fun triggerShatterAndDelete() {
        if (isShattering) return
        shatteredInThisDrag = true
        isShattering = true
        burstSeed++
        burstCenterX = ((offsetX.value - gapPx).coerceAtLeast(revealPx - gapPx)) * 0.5f
        haptic.performHapticFeedback(HapticFeedbackType.LongPress)

        scope.launch {
            shatterAnim.snapTo(0f)
            // 并行：粒子爆散 400ms + 条幅微驻 95ms 后回弹 + 210ms 弹出选择框
            val particleJob = launch {
                shatterAnim.animateTo(
                    targetValue = 1f,
                    animationSpec = tween(durationMillis = 400, easing = LinearOutSlowInEasing),
                )
            }
            launch {
                delay(95)
                offsetX.animateTo(
                    targetValue = 0f,
                    animationSpec = spring(
                        dampingRatio = 0.82f,
                        stiffness = Spring.StiffnessMediumLow,
                    ),
                )
                revealHapticFired = false
            }
            delay(210)
            onDelete()
            particleJob.join()
            isShattering = false
            shatterAnim.snapTo(0f)
        }
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .onSizeChanged { boxHeightPx = it.height },
    ) {
        // 底层左侧：常规/蓄力态红色垃圾桶块
        if (offsetX.value > 1f && !isShattering) {
            val dynamicWidthDp = with(density) {
                (offsetX.value - gapPx).coerceAtLeast(revealPx - gapPx).toDp()
            }
            val currentWidth = if (offsetX.value > revealPx) dynamicWidthDp else (revealWidth - 8.dp)
            val iconScale = (0.55f + 0.45f * fraction) * (1f + 0.24f * chargeFraction)
            val shakeOffsetPx = with(density) { (2.5f * chargeFraction * shakeWave).dp.toPx() }
            val shakeRotation = 11f * chargeFraction * shakeWave
            val bgRed = if (chargeFraction > 0f) {
                Color(
                    red = 0.937f - 0.074f * chargeFraction,
                    green = 0.267f - 0.118f * chargeFraction,
                    blue = 0.267f - 0.118f * chargeFraction,
                    alpha = 1f,
                )
            } else {
                Color(0xFFEF4444)
            }
            val deleteInteraction = remember { MutableInteractionSource() }

            Box(
                modifier = Modifier
                    .matchParentSize()
                    .padding(end = 8.dp),
                contentAlignment = Alignment.CenterStart,
            ) {
                Box(
                    modifier = Modifier
                        .width(currentWidth)
                        .fillMaxHeight()
                        .graphicsLayer {
                            alpha = fraction
                            scaleX = 0.85f + 0.15f * fraction
                            scaleY = 0.85f + 0.15f * fraction
                        }
                        .pressScale(deleteInteraction)
                        .clip(actionShape)
                        .background(bgRed)
                        .clickable(
                            interactionSource = deleteInteraction,
                            indication = null,
                            enabled = offsetX.value > revealPx * 0.3f,
                        ) {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            animateTo(0f)
                            onDelete()
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Filled.Delete,
                        contentDescription = "删除",
                        tint = Color.White,
                        modifier = Modifier
                            .size(24.dp)
                            .graphicsLayer {
                                scaleX = iconScale
                                scaleY = iconScale
                                translationX = shakeOffsetPx
                                rotationZ = shakeRotation
                            },
                    )
                }
            }
        }

        // 粒子破碎爆炸层（在二段拉爆瞬间渲染冲击环与 28 颗飞散碎片）
        if (isShattering) {
            val t = shatterAnim.value
            Canvas(modifier = Modifier.matchParentSize()) {
                val cx = burstCenterX.coerceAtLeast(36.dp.toPx())
                val cy = if (boxHeightPx > 0) boxHeightPx * 0.5f else size.height * 0.5f
                val fade = (1f - t).coerceIn(0f, 1f)

                // 扩散冲击波细环
                drawCircle(
                    color = Color(0xFFEF4444).copy(alpha = fade * 0.55f),
                    radius = (14.dp.toPx() + 46.dp.toPx() * t),
                    center = Offset(cx, cy),
                    style = Stroke(width = (2.5f * fade).dp.toPx().coerceAtLeast(1f)),
                )

                // 飞散几何碎块与火星粒子
                val gravityPx = 180.dp.toPx()
                particles.forEach { p ->
                    val px = cx + p.vx.dp.toPx() * t
                    val py = cy + p.vy.dp.toPx() * t + 0.5f * gravityPx * t * t
                    val pSize = (p.sizeDp * (1f - 0.45f * t)).coerceAtLeast(1f).dp.toPx()
                    val pColor = p.color.copy(alpha = (fade * 1.1f).coerceIn(0f, 1f))
                    if (p.isShard) {
                        withTransform({
                            rotate(
                                degrees = p.initialAngle + p.angularVel * t,
                                pivot = Offset(px, py),
                            )
                        }) {
                            drawRoundRect(
                                color = pColor,
                                topLeft = Offset(px - pSize * 0.6f, py - pSize * 0.42f),
                                size = Size(pSize * 1.2f, pSize * 0.84f),
                                cornerRadius = CornerRadius(pSize * 0.22f, pSize * 0.22f),
                            )
                        }
                    } else {
                        drawCircle(
                            color = pColor,
                            radius = pSize * 0.5f,
                            center = Offset(px, py),
                        )
                    }
                }
            }
        }

        // 前景条幅主体：水平向右拖拽（一段停驻 / 二段拉爆破碎）
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .offset { IntOffset(offsetX.value.roundToInt(), 0) }
                .draggable(
                    orientation = Orientation.Horizontal,
                    state = rememberDraggableState { delta ->
                        if (shatteredInThisDrag || isShattering) return@rememberDraggableState
                        scope.launch {
                            val current = offsetX.value
                            // 第一段 1:1 跟手，超过 revealPx 进入 0.62 蓄力张力阻尼直至拉爆 shatterPx
                            val effectiveDelta = if (current >= revealPx && delta > 0f) {
                                delta * 0.62f
                            } else {
                                delta
                            }
                            val next = (current + effectiveDelta).coerceAtLeast(0f)

                            if (!revealHapticFired && next >= revealPx * 0.78f) {
                                revealHapticFired = true
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            } else if (next < revealPx * 0.35f) {
                                revealHapticFired = false
                            }

                            if (next >= shatterPx) {
                                offsetX.snapTo(shatterPx)
                                triggerShatterAndDelete()
                            } else {
                                offsetX.snapTo(next)
                            }
                        }
                    },
                    onDragStopped = { velocity ->
                        if (shatteredInThisDrag) {
                            shatteredInThisDrag = false
                            return@draggable
                        }
                        if (isShattering) return@draggable
                        val shouldOpen = when {
                            velocity > 350f -> true
                            velocity < -350f -> false
                            else -> offsetX.value >= revealPx * 0.4f
                        }
                        animateTo(if (shouldOpen) revealPx else 0f)
                    },
                ),
        ) {
            content()
            if (isRevealed) {
                Box(
                    modifier = Modifier
                        .matchParentSize()
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                        ) { animateTo(0f) }
                )
            }
        }
    }
}

/**
 * 未下载解析大卡片专用的「右滑直接消失」容器（底层无垃圾桶）：
 * - 按住向右滑动，卡片伴随透明度渐隐与轻微自然倾角向右平移；
 * - 超过卡片宽度 35% 或快速向右轻甩松手，直接飞出屏幕并回调 [onDismissed] 移除；
 * - [enabled] 为 false（例如正在下载中）时不响应侧滑消失，防止误触中断下载。
 */
@Composable
fun SwipeToDismissRightBox(
    onDismissed: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    content: @Composable () -> Unit,
) {
    if (!enabled) {
        Box(modifier = modifier.fillMaxWidth()) { content() }
        return
    }
    val density = LocalDensity.current
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val offsetX = remember { Animatable(0f) }
    var widthPx by remember { mutableIntStateOf(0) }
    var dismissing by remember { mutableStateOf(false) }
    val minFlingOffsetPx = with(density) { 42.dp.toPx() }

    val safeWidth = widthPx.coerceAtLeast(1).toFloat()
    val progress = (offsetX.value / safeWidth).coerceIn(0f, 1f)

    Box(
        modifier = modifier
            .fillMaxWidth()
            .onSizeChanged { widthPx = it.width }
            .graphicsLayer {
                translationX = offsetX.value
                alpha = (1f - progress * 0.92f).coerceIn(0f, 1f)
                rotationZ = progress * 2.2f
            }
            .draggable(
                orientation = Orientation.Horizontal,
                state = rememberDraggableState { delta ->
                    if (dismissing) return@rememberDraggableState
                    scope.launch {
                        val next = (offsetX.value + delta).coerceAtLeast(0f)
                        offsetX.snapTo(next)
                    }
                },
                onDragStopped = { velocity ->
                    if (dismissing) return@draggable
                    val shouldDismiss = offsetX.value >= safeWidth * 0.35f ||
                        (offsetX.value >= minFlingOffsetPx && velocity > 650f)
                    if (shouldDismiss) {
                        dismissing = true
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        scope.launch {
                            offsetX.animateTo(
                                targetValue = safeWidth * 1.15f,
                                animationSpec = tween(
                                    durationMillis = 190,
                                    easing = FastOutLinearInEasing,
                                ),
                            )
                            onDismissed()
                        }
                    } else {
                        scope.launch {
                            offsetX.animateTo(
                                targetValue = 0f,
                                animationSpec = spring(
                                    dampingRatio = 0.82f,
                                    stiffness = Spring.StiffnessMedium,
                                ),
                            )
                        }
                    }
                },
            ),
    ) {
        content()
    }
}
