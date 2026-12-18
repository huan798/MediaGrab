package com.mediagrab.downloader.ui

import android.app.Activity
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.FastForward
import androidx.compose.material.icons.filled.Forward10
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Replay10
import androidx.compose.material.icons.filled.ScreenRotation
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.MergingMediaSource
import androidx.media3.ui.PlayerView
import kotlinx.coroutines.delay
import java.util.Locale

/** 双击提示 pill 的内容（seq 保证连续同文案也能重新计时） */
private data class SeekHint(val label: String, val seq: Int)

/**
 * 现代全屏播放器（Material 3 Expressive 风格）：
 * - ExoPlayer + PlayerView 只负责画面渲染，控制层全部由 Compose 绘制（固定黑白半透明，不走主题色）
 * - 单击切换控制层显隐；双击左/右 1/3 快退/快进 10 秒，中间双击播放/暂停
 * - 播放中 3 秒无操作自动隐藏控制层，暂停时保持可见
 */
// PlayerView / setShowBuffering 属 media3 不稳定 API，按 AndroidX 方式 opt-in
@androidx.annotation.OptIn(UnstableApi::class)
@Composable
fun PlayerDialog(
    title: String,
    url: String,
    headers: Map<String, String> = emptyMap(),
    audioUrl: String? = null,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val configuration = LocalConfiguration.current
    val haptic = LocalHapticFeedback.current

    // 播放器实例：同时兼容 http(s)（带平台请求头）与 file:// 本地视频；DASH 音视频分离流自动 MergingMediaSource 合流
    val exoPlayer = remember(url, audioUrl) {
        val httpFactory = DefaultHttpDataSource.Factory()
            .setDefaultRequestProperties(headers)
            .setAllowCrossProtocolRedirects(true)
        val dataSourceFactory = DefaultDataSource.Factory(context, httpFactory)
        val mediaSourceFactory = DefaultMediaSourceFactory(dataSourceFactory)
        ExoPlayer.Builder(context)
            .setMediaSourceFactory(mediaSourceFactory)
            .build()
            .apply {
                if (!audioUrl.isNullOrBlank() && !url.startsWith("file:")) {
                    val vSource = mediaSourceFactory.createMediaSource(MediaItem.fromUri(url))
                    val aSource = mediaSourceFactory.createMediaSource(MediaItem.fromUri(audioUrl))
                    setMediaSource(MergingMediaSource(vSource, aSource))
                } else {
                    setMediaItem(MediaItem.fromUri(url))
                }
                prepare()
                playWhenReady = true
            }
    }
    DisposableEffect(exoPlayer) {
        val activity = context as? Activity
        onDispose {
            exoPlayer.release()
            // 若在横屏态直接关闭弹窗，自动恢复默认方向，避免主界面锁死在横屏
            if (activity != null &&
                activity.requestedOrientation != ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            ) {
                activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            }
        }
    }

    var controlsVisible by remember { mutableStateOf(true) }
    var isPlaying by remember { mutableStateOf(true) }
    var position by remember { mutableStateOf(0L) }
    var duration by remember { mutableStateOf(0L) }
    var isDragging by remember { mutableStateOf(false) }
    var speed by remember { mutableStateOf(1f) }
    val currentSpeed by rememberUpdatedState(speed)
    var isLongPressSpeed by remember { mutableStateOf(false) }
    var controlsTick by remember { mutableIntStateOf(0) }
    var hint by remember { mutableStateOf<SeekHint?>(null) }
    var hintSeq by remember { mutableIntStateOf(0) }

    // 500ms 轮询播放状态与进度（拖动进度条时跳过 position 覆盖）
    LaunchedEffect(exoPlayer) {
        while (true) {
            val ended = exoPlayer.playbackState == Player.STATE_ENDED
            isPlaying = exoPlayer.playWhenReady && !ended
            duration = exoPlayer.duration.coerceAtLeast(0L)
            if (!isDragging) position = exoPlayer.currentPosition.coerceAtLeast(0L)
            delay(500)
        }
    }

    // 播放中 3 秒无操作自动隐藏控制层；暂停或拖动时保持可见
    LaunchedEffect(controlsVisible, isPlaying, isDragging, controlsTick) {
        if (controlsVisible && isPlaying && !isDragging) {
            delay(3000)
            controlsVisible = false
        }
    }

    // 双击提示 pill 1 秒后消失
    LaunchedEffect(hint) {
        if (hint != null) {
            delay(1000)
            hint = null
        }
    }

    val togglePlayPause: () -> Unit = {
        if (exoPlayer.playWhenReady && exoPlayer.playbackState != Player.STATE_ENDED) {
            exoPlayer.pause()
        } else {
            // 播完后再点播放：从头重播
            if (exoPlayer.playbackState == Player.STATE_ENDED) exoPlayer.seekTo(0L)
            exoPlayer.play()
        }
        isPlaying = exoPlayer.playWhenReady && exoPlayer.playbackState != Player.STATE_ENDED
        if (!isPlaying) controlsVisible = true
        controlsTick++
    }

    val seekBy: (Long) -> Unit = { deltaMs ->
        var target = exoPlayer.currentPosition + deltaMs
        if (target < 0L) target = 0L
        val dur = exoPlayer.duration
        if (dur > 0L && target > dur) target = dur
        exoPlayer.seekTo(target)
        position = target
        controlsTick++
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
        ),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black)
        ) {
            // 画面层：PlayerView 仅渲染，不使用自带控制器
            AndroidView(
                factory = { ctx ->
                    PlayerView(ctx).apply {
                        this.player = exoPlayer
                        useController = false
                        setShowBuffering(PlayerView.SHOW_BUFFERING_NEVER)
                    }
                },
                update = { view -> view.player = exoPlayer },
                modifier = Modifier.fillMaxSize(),
            )

            // 手势层：单击切换控制层；双击分区快退/快进/播放暂停；长按左/右侧 1/3 临时 2.0x 倍速播放
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .pointerInput(exoPlayer) {
                        detectTapGestures(
                            onPress = {
                                try {
                                    tryAwaitRelease()
                                } finally {
                                    if (isLongPressSpeed) {
                                        isLongPressSpeed = false
                                        exoPlayer.setPlaybackSpeed(currentSpeed)
                                    }
                                }
                            },
                            onLongPress = { offset ->
                                val w = size.width.toFloat()
                                if (offset.x < w / 3f || offset.x > w * 2f / 3f) {
                                    isLongPressSpeed = true
                                    controlsVisible = false
                                    if (exoPlayer.playbackState == Player.STATE_ENDED) {
                                        exoPlayer.seekTo(0L)
                                    }
                                    if (!exoPlayer.playWhenReady) {
                                        exoPlayer.play()
                                    }
                                    exoPlayer.setPlaybackSpeed(2.0f)
                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                }
                            },
                            onTap = { controlsVisible = !controlsVisible },
                            onDoubleTap = { offset ->
                                val w = size.width.toFloat()
                                when {
                                    offset.x < w / 3f -> {
                                        seekBy(-10_000L)
                                        hint = SeekHint("-10s", ++hintSeq)
                                    }
                                    offset.x > w * 2f / 3f -> {
                                        seekBy(10_000L)
                                        hint = SeekHint("+10s", ++hintSeq)
                                    }
                                    else -> {
                                        togglePlayPause()
                                        val paused = !exoPlayer.playWhenReady
                                        hint = SeekHint(if (paused) "已暂停" else "播放", ++hintSeq)
                                    }
                                }
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            },
                        )
                    }
            )

            // 控制层
            AnimatedVisibility(
                visible = controlsVisible,
                enter = fadeIn(),
                exit = fadeOut(),
                modifier = Modifier.fillMaxSize(),
            ) {
                Box(Modifier.fillMaxSize()) {
                    // 顶部渐变 scrim
                    Box(
                        Modifier
                            .align(Alignment.TopCenter)
                            .fillMaxWidth()
                            .height(140.dp)
                            .background(
                                Brush.verticalGradient(
                                    listOf(Color.Black.copy(alpha = 0.65f), Color.Transparent)
                                )
                            )
                    )
                    // 底部渐变 scrim
                    Box(
                        Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .height(240.dp)
                            .background(
                                Brush.verticalGradient(
                                    listOf(Color.Transparent, Color.Black.copy(alpha = 0.72f))
                                )
                            )
                    )
                    // 控制内容按安全区避让状态栏/导航栏
                    Box(
                        Modifier
                            .fillMaxSize()
                            .windowInsetsPadding(WindowInsets.safeDrawing)
                    ) {
                        // 顶部栏：返回 + 单行标题
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = 4.dp, end = 16.dp, top = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            IconButton(onClick = onDismiss) {
                                Icon(
                                    Icons.AutoMirrored.Filled.ArrowBack,
                                    contentDescription = "返回",
                                    tint = Color.White,
                                )
                            }
                            Text(
                                text = title,
                                color = Color.White,
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            Spacer(Modifier.width(8.dp))
                        }

                        // 中央控制：±10 秒 + 74dp 播放/暂停（深色半透明底衬 + 细白描边，黑白画面均清晰）
                        Row(
                            modifier = Modifier.align(Alignment.Center),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(28.dp),
                        ) {
                            CircleControlButton(
                                onClick = { seekBy(-10_000L) },
                                size = 44.dp,
                                containerColor = Color.Black.copy(alpha = 0.45f),
                                borderColor = Color.White.copy(alpha = 0.22f),
                            ) {
                                Icon(
                                    Icons.Filled.Replay10,
                                    contentDescription = "后退 10 秒",
                                    tint = Color.White,
                                    modifier = Modifier.size(24.dp),
                                )
                            }
                            CircleControlButton(
                                onClick = togglePlayPause,
                                size = 74.dp,
                                containerColor = Color.Black.copy(alpha = 0.50f),
                                borderColor = Color.White.copy(alpha = 0.32f),
                            ) {
                                Icon(
                                    imageVector = if (isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                                    contentDescription = if (isPlaying) "暂停" else "播放",
                                    tint = Color.White,
                                    modifier = Modifier.size(34.dp),
                                )
                            }
                            CircleControlButton(
                                onClick = { seekBy(10_000L) },
                                size = 44.dp,
                                containerColor = Color.Black.copy(alpha = 0.45f),
                                borderColor = Color.White.copy(alpha = 0.22f),
                            ) {
                                Icon(
                                    Icons.Filled.Forward10,
                                    contentDescription = "前进 10 秒",
                                    tint = Color.White,
                                    modifier = Modifier.size(24.dp),
                                )
                            }
                        }

                        // 底部控制：时间行 + 进度条 + 播放/倍速/旋转
                        Column(
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp)
                                .padding(bottom = 8.dp),
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 4.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text(
                                    text = fmt(position),
                                    color = Color.White,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Medium,
                                )
                                Text(
                                    text = fmt(duration),
                                    color = Color.White.copy(alpha = 0.8f),
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Medium,
                                )
                            }
                            PlayerSlider(
                                positionMs = position,
                                durationMs = duration,
                                onSeek = { ms ->
                                    isDragging = true
                                    position = ms
                                    controlsTick++
                                },
                                onSeekFinished = {
                                    exoPlayer.seekTo(position)
                                    isDragging = false
                                    controlsTick++
                                },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(top = 2.dp),
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                IconButton(onClick = togglePlayPause) {
                                    Icon(
                                        imageVector = if (isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                                        contentDescription = if (isPlaying) "暂停" else "播放",
                                        tint = Color.White,
                                        modifier = Modifier.size(26.dp),
                                    )
                                }
                                // 倍速 pill：1.0x → 1.25x → 1.5x → 2.0x 循环
                                TextButton(
                                    onClick = {
                                        val next = when (speed) {
                                            1f -> 1.25f
                                            1.25f -> 1.5f
                                            1.5f -> 2f
                                            else -> 1f
                                        }
                                        speed = next
                                        exoPlayer.setPlaybackSpeed(next)
                                        controlsTick++
                                    },
                                    shape = RoundedCornerShape(999.dp),
                                    colors = ButtonDefaults.textButtonColors(
                                        containerColor = Color.White.copy(alpha = 0.12f),
                                        contentColor = Color.White,
                                    ),
                                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 0.dp),
                                ) {
                                    Text(
                                        text = speedLabel(speed),
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.SemiBold,
                                    )
                                }
                                Spacer(Modifier.weight(1f))
                                // 横竖屏切换
                                IconButton(
                                    onClick = {
                                        val activity = context as? Activity
                                        val landscape =
                                            configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
                                        activity?.requestedOrientation = if (landscape) {
                                            ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
                                        } else {
                                            ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                                        }
                                        controlsTick++
                                    },
                                ) {
                                    Icon(
                                        Icons.Filled.ScreenRotation,
                                        contentDescription = if (
                                            configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
                                        ) {
                                            "退出横屏"
                                        } else {
                                            "横屏播放"
                                        },
                                        tint = Color.White,
                                        modifier = Modifier.size(22.dp),
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // 长按左/右侧 2.0x 倍速播放指示胶囊（顶部安全区居中 + 双箭头呼吸脉冲）
            AnimatedVisibility(
                visible = isLongPressSpeed,
                enter = fadeIn(),
                exit = fadeOut(),
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .windowInsetsPadding(WindowInsets.safeDrawing)
                    .padding(top = 18.dp),
            ) {
                val pulseTransition = rememberInfiniteTransition(label = "fastForwardPulse")
                val arrowShift by pulseTransition.animateFloat(
                    initialValue = -2f,
                    targetValue = 3f,
                    animationSpec = infiniteRepeatable(
                        animation = tween(durationMillis = 480, easing = LinearEasing),
                        repeatMode = RepeatMode.Reverse,
                    ),
                    label = "arrowShift",
                )
                val arrowAlpha by pulseTransition.animateFloat(
                    initialValue = 0.55f,
                    targetValue = 1f,
                    animationSpec = infiniteRepeatable(
                        animation = tween(durationMillis = 480, easing = LinearEasing),
                        repeatMode = RepeatMode.Reverse,
                    ),
                    label = "arrowAlpha",
                )
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(Color.Black.copy(alpha = 0.68f))
                        .border(1.dp, Color.White.copy(alpha = 0.20f), RoundedCornerShape(999.dp))
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Icon(
                        imageVector = Icons.Filled.FastForward,
                        contentDescription = null,
                        tint = Color(0xFF9F92FF),
                        modifier = Modifier
                            .size(18.dp)
                            .graphicsLayer {
                                translationX = arrowShift
                                alpha = arrowAlpha
                            },
                    )
                    Text(
                        text = "2.0x 倍速播放中",
                        color = Color.White,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }

            // 双击提示 pill（-10s / +10s / 播放暂停），1 秒后自动消失
            hint?.let { h ->
                Box(
                    modifier = Modifier
                        .align(Alignment.Center)
                        .clip(RoundedCornerShape(999.dp))
                        .background(Color.Black.copy(alpha = 0.68f))
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                ) {
                    Text(
                        text = h.label,
                        color = Color.White,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                    )
                }
            }
        }
    }
}

/** 圆形控制按钮：按压时 spring 缩放到 0.94 */
@Composable
private fun CircleControlButton(
    onClick: () -> Unit,
    size: Dp,
    containerColor: Color,
    modifier: Modifier = Modifier,
    borderColor: Color? = null,
    content: @Composable () -> Unit,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.94f else 1f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessMediumLow,
        ),
        label = "circleControlScale",
    )
    Box(
        modifier = modifier
            .size(size)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .clip(CircleShape)
            .background(containerColor)
            .then(
                if (borderColor != null) {
                    Modifier.border(1.dp, borderColor, CircleShape)
                } else {
                    Modifier
                }
            )
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        content()
    }
}

/** 自绘进度条：4dp 轨道 + 12dp 圆形滑块；按下即定位，拖动实时预览，松手后 seek */
@Composable
private fun PlayerSlider(
    positionMs: Long,
    durationMs: Long,
    onSeek: (Long) -> Unit,
    onSeekFinished: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val enabled = durationMs > 0L
    val fraction = if (enabled) {
        (positionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
    } else {
        0f
    }
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(36.dp)
            .semantics { progressBarRangeInfo = ProgressBarRangeInfo(fraction, 0f..1f) }
            .pointerInput(enabled, durationMs) {
                if (!enabled) return@pointerInput
                val thumbPx = 12.dp.toPx()
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    fun fractionAt(x: Float): Float {
                        val usable = (size.width - thumbPx).coerceAtLeast(1f)
                        return ((x - thumbPx / 2f) / usable).coerceIn(0f, 1f)
                    }
                    down.consume()
                    onSeek((fractionAt(down.position.x) * durationMs).toLong())
                    drag(down.id) { change ->
                        onSeek((fractionAt(change.position.x) * durationMs).toLong())
                        change.consume()
                    }
                    onSeekFinished()
                }
            },
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val thumbRadius = 6.dp.toPx()
            val trackHeight = 4.dp.toPx()
            val cy = size.height / 2f
            val startX = thumbRadius
            val trackWidth = (size.width - thumbRadius * 2f).coerceAtLeast(1f)
            val top = cy - trackHeight / 2f
            val corner = CornerRadius(trackHeight / 2f, trackHeight / 2f)
            // 未播放轨道
            drawRoundRect(
                color = Color.White.copy(alpha = 0.28f),
                topLeft = Offset(startX, top),
                size = Size(trackWidth, trackHeight),
                cornerRadius = corner,
            )
            // 已播放轨道（方案 1 预览稿品牌紫蓝 #7C6BFF）
            val activeWidth = trackWidth * fraction
            if (activeWidth > 0f) {
                drawRoundRect(
                    color = Color(0xFF7C6BFF),
                    topLeft = Offset(startX, top),
                    size = Size(activeWidth, trackHeight),
                    cornerRadius = corner,
                )
            }
            // 滑块
            drawCircle(
                color = Color.White,
                radius = thumbRadius,
                center = Offset(startX + activeWidth, cy),
            )
        }
    }
}

/** 毫秒 → mm:ss（超过 1 小时显示 h:mm:ss） */
private fun fmt(ms: Long): String {
    val totalSec = ms.coerceAtLeast(0L) / 1000L
    val h = totalSec / 3600L
    val m = (totalSec % 3600L) / 60L
    val s = totalSec % 60L
    return if (h > 0L) {
        String.format(Locale.US, "%d:%02d:%02d", h, m, s)
    } else {
        String.format(Locale.US, "%02d:%02d", m, s)
    }
}

private fun speedLabel(speed: Float): String = when (speed) {
    1f -> "1.0x"
    1.25f -> "1.25x"
    1.5f -> "1.5x"
    else -> "2.0x"
}
