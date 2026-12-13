package com.xvideo.downloader.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.MediaItem
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import coil.compose.AsyncImage
import com.xvideo.downloader.download.DlStatus
import com.xvideo.downloader.download.DownloadUi
import com.xvideo.downloader.parser.ParseResult
import com.xvideo.downloader.parser.PhotoItem
import com.xvideo.downloader.parser.VideoVariant

/**
 * 视频卡片：内嵌 ExoPlayer 流式播放 + 曲奇播放键 + 画质 pill + 卡片内下载进度。
 * 纯图片推文渲染图片网格（每张可独立下载原图）；图文混合推文两者都显示。
 * 懒加载：卡片进入视野才创建播放器，离开视野释放。
 */
@Composable
fun VideoCard(
    result: ParseResult,
    download: DownloadUi?,
    onDownload: (VideoVariant) -> Unit,
    modifier: Modifier = Modifier,
    onDownloadPhoto: (PhotoItem, Int) -> Unit = { _, _ -> },
    onDownloadAllPhotos: () -> Unit = {},
) {
    var menuExpanded by remember { mutableStateOf(false) }
    var playing by remember { mutableStateOf(false) }

    Card(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(22.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLowest
        ),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
    ) {
        Column {
            if (result.variants.isEmpty()) {
                // 纯图片推文：图片网格（无播放器、无画质档位）
                PhotoGrid(result, compact = false, onDownloadPhoto)
            } else {
                CoverArea(result, playing) { playing = true }
            }

            // 作者行
            Row(
                Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    Modifier
                        .size(34.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.primaryContainer),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        result.author.firstOrNull()?.uppercase() ?: "X",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                    )
                }
                Spacer(Modifier.width(10.dp))
                Text(
                    result.author,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                // 一键下载本推文全部图片（单图推文等于直接下载原图）
                if (result.photos.isNotEmpty()) {
                    FilledTonalIconButton(
                        onClick = onDownloadAllPhotos,
                        modifier = Modifier.size(34.dp),
                    ) {
                        Icon(
                            Icons.Filled.Download,
                            contentDescription = "下载全部图片",
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
            }

            // 推文文本
            if (result.title.isNotBlank() && result.title != result.author) {
                Text(
                    result.title,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                )
            }

            // 画质 pill + 下载按钮（仅视频推文）
            if (result.variants.isNotEmpty()) {
                Row(
                    Modifier.padding(start = 16.dp, end = 16.dp, top = 2.dp, bottom = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    val best = result.variants.maxByOrNull { it.bitrate }
                    val worst = result.variants.minByOrNull { it.bitrate }
                    best?.let {
                        QualityPill(qualityLabel(it, result.variants.size > 1), filled = true)
                    }
                    if (result.variants.size > 1 && worst != null && worst != best) {
                        QualityPill(qualityLabel(worst, false), filled = false)
                    }
                    Spacer(Modifier.weight(1f))
                    Box {
                        Surface(
                            onClick = { menuExpanded = true },
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(40.dp),
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    Icons.Filled.Download,
                                    contentDescription = "下载",
                                    tint = MaterialTheme.colorScheme.onPrimary,
                                    modifier = Modifier.size(22.dp),
                                )
                            }
                        }
                        QualityMenu(result, menuExpanded, { menuExpanded = false }, onDownload)
                    }
                }
            }

            // 图文混合：视频之外还带静态图
            if (result.variants.isNotEmpty() && result.photos.isNotEmpty()) {
                Text(
                    "图片 · ${result.photos.size} 张，点角标单张下载，点上方按钮全部下载",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 6.dp),
                )
                PhotoGrid(result, compact = true, onDownloadPhoto)
            }

            // 卡片内下载进度 / 完成态
            download?.let { dl ->
                when (val st = dl.status) {
                    is DlStatus.Running -> {
                        Column(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 14.dp)) {
                            LinearProgressIndicator(
                                progress = { st.percent / 100f },
                                modifier = Modifier.fillMaxWidth().height(4.dp),
                                trackColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                            )
                            Spacer(Modifier.height(6.dp))
                            Text(
                                "正在下载 ${dl.quality} · ${st.percent}%",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    DlStatus.Done -> {
                        Row(
                            Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                Icons.Filled.CheckCircle,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                "已保存 ${dl.quality} · ${dl.location}",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    DlStatus.Error -> {
                        Text(
                            "下载失败，请重试",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.error,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun CoverArea(result: ParseResult, playing: Boolean, onPlay: () -> Unit) {
    Box(
        Modifier
            .fillMaxWidth()
            .aspectRatio(16f / 9f)
            .clip(RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp))
    ) {
        if (playing) {
            val context = LocalContext.current
            val player = remember(result.tweetUrl) {
                ExoPlayer.Builder(context).build().apply {
                    setMediaItem(MediaItem.fromUri(bestVariant(result).url))
                    prepare()
                }
            }
            DisposableEffect(player) { onDispose { player.release() } }
            AndroidView(
                factory = { ctx -> PlayerView(ctx).apply { this.player = player } },
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            result.posterUrl?.let {
                AsyncImage(
                    it,
                    contentDescription = null,
                    modifier = Modifier.fillMaxSize(),
                    contentScale = ContentScale.Crop,
                )
            } ?: Box(
                Modifier
                    .fillMaxSize()
                    .background(MaterialTheme.colorScheme.surfaceContainerHigh)
            )
            // 曲奇播放键（hero 时刻），外圈 72dp 扩大触控
            Box(
                Modifier
                    .size(72.dp)
                    .align(Alignment.Center)
                    .clip(CircleShape)
                    .clickable(onClick = onPlay),
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    Modifier
                        .size(56.dp)
                        .clip(BlobShape)
                        .background(MaterialTheme.colorScheme.surface),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        Icons.Filled.PlayArrow,
                        contentDescription = "播放",
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(32.dp),
                    )
                }
            }
            if (result.durationMs > 0) {
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = Color.Black.copy(alpha = 0.62f),
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(10.dp),
                ) {
                    Text(
                        formatDuration(result.durationMs),
                        color = Color.White,
                        style = MaterialTheme.typography.labelMedium,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun PhotoGrid(
    result: ParseResult,
    compact: Boolean,
    onDownloadPhoto: (PhotoItem, Int) -> Unit,
) {
    Column(
        Modifier.padding(
            start = 16.dp, end = 16.dp,
            bottom = if (compact) 14.dp else 0.dp,
            top = if (compact) 0.dp else 0.dp,
        )
    ) {
        result.photos.forEachIndexed { i, photo ->
            Box(
                Modifier
                    .fillMaxWidth()
                    .padding(vertical = 4.dp)
            ) {
                // 宽高未知时兜底 4:3；比例夹在 [0.55, 2.2] 之间避免超长图占满屏
                val ratio = if (photo.width > 0 && photo.height > 0) {
                    (photo.width.toFloat() / photo.height).coerceIn(0.55f, 2.2f)
                } else 4f / 3f
                AsyncImage(
                    photo.url,
                    contentDescription = "图片 ${i + 1}",
                    modifier = Modifier
                        .fillMaxWidth()
                        .aspectRatio(ratio)
                        .clip(RoundedCornerShape(14.dp)),
                    contentScale = ContentScale.Crop,
                )
                // 每张图右下角独立下载键
                Surface(
                    onClick = { onDownloadPhoto(photo, i) },
                    shape = CircleShape,
                    color = Color.Black.copy(alpha = 0.55f),
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(10.dp)
                        .size(38.dp),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            Icons.Filled.Download,
                            contentDescription = "下载原图 ${i + 1}",
                            tint = Color.White,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }
            }
        }
        if (!compact && result.photos.size > 1) {
            Text(
                "共 ${result.photos.size} 张原图",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 2.dp, bottom = 12.dp, start = 4.dp),
            )
        }
    }
}

@Composable
private fun QualityPill(text: String, filled: Boolean) {
    Surface(
        shape = RoundedCornerShape(999.dp),
        color = if (filled) MaterialTheme.colorScheme.primaryContainer
        else MaterialTheme.colorScheme.surfaceContainerHigh,
    ) {
        Text(
            text,
            style = MaterialTheme.typography.labelMedium,
            color = if (filled) MaterialTheme.colorScheme.onPrimaryContainer
            else MaterialTheme.colorScheme.onSurfaceVariant,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
        )
    }
}

@Composable
private fun QualityMenu(
    result: ParseResult,
    expanded: Boolean,
    onDismiss: () -> Unit,
    onDownload: (VideoVariant) -> Unit,
) {
    DropdownMenu(expanded = expanded, onDismissRequest = onDismiss) {
        Text(
            "选择画质",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 4.dp),
        )
        val best = result.variants.maxByOrNull { it.bitrate }
        val worst = result.variants.minByOrNull { it.bitrate }
        result.variants.forEach { v ->
            val showMbps = v.bitrate >= 100_000
            DropdownMenuItem(
                text = {
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            qualityLabel(v, v == best && result.variants.size > 1),
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.weight(1f),
                        )
                        if (showMbps) {
                            Text(
                                "%.1f Mbps".format(v.bitrate / 1_000_000.0),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                },
                onClick = { onDismiss(); onDownload(v) },
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
            )
        }
    }
}

private fun qualityLabel(v: VideoVariant, isBest: Boolean): String =
    v.quality + if (isBest) " 高清" else ""

private fun bestVariant(r: ParseResult): VideoVariant =
    r.variants.maxByOrNull { it.bitrate } ?: r.variants.first()

fun formatDuration(ms: Long): String {
    val totalSec = ms / 1000
    return "%d:%02d".format(totalSec / 60, totalSec % 60)
}
