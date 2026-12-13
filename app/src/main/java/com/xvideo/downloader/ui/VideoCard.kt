package com.xvideo.downloader.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.MediaItem
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import coil.compose.AsyncImage
import com.xvideo.downloader.download.VideoDownloader
import com.xvideo.downloader.parser.ParseResult
import com.xvideo.downloader.parser.VideoVariant

/**
 * 视频卡片：内嵌 ExoPlayer 流式播放 + 右下角下载图标（弹分辨率菜单）。
 * 采用懒加载：卡片进入视野才创建播放器，离开视野释放，避免多视频同时解码。
 */
@Composable
fun VideoCard(result: ParseResult, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    var menuExpanded by remember { mutableStateOf(false) }
    var playing by remember { mutableStateOf(false) }

    Card(modifier = modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(result.title, style = MaterialTheme.typography.titleSmall, maxLines = 2)

            Box(
                Modifier
                    .fillMaxWidth()
                    .aspectRatio(16f / 9f)
            ) {
                if (playing) {
                    val player = remember {
                        ExoPlayer.Builder(context).build().apply {
                            setMediaItem(MediaItem.fromUri(bestVariant(result).url))
                            prepare()
                        }
                    }
                    DisposableEffect(player) {
                        onDispose { player.release() }
                    }
                    AndroidView(
                        factory = { ctx -> PlayerView(ctx).apply { this.player = player } },
                        modifier = Modifier.fillMaxSize()
                    )
                } else {
                    // 封面帧 + 播放按钮
                    result.posterUrl?.let {
                        AsyncImage(it, contentDescription = null, modifier = Modifier.fillMaxSize())
                    }
                    FilledIconButton(
                        onClick = { playing = true },
                        modifier = Modifier.align(Alignment.Center).size(56.dp)
                    ) {
                        Text("▶", style = MaterialTheme.typography.headlineSmall)
                    }
                }

                // 下载图标（右上角悬浮）
                FilledTonalIconButton(
                    onClick = { menuExpanded = true },
                    modifier = Modifier.align(Alignment.TopEnd).padding(6.dp)
                ) {
                    Text("⬇")
                }

                DropdownMenu(expanded = menuExpanded, onDismissRequest = { menuExpanded = false }) {
                    Text(
                        "选择分辨率",
                        style = MaterialTheme.typography.labelMedium,
                        modifier = Modifier.padding(horizontal = 12.dp)
                    )
                    result.variants.forEach { v ->
                        val meta = if (v.bitrate >= 1000) "  (${v.bitrate / 1000}kbps)" else ""
                        DropdownMenuItem(
                            text = { Text("${v.quality}$meta") },
                            onClick = {
                                menuExpanded = false
                                VideoDownloader.download(context, tweetIdOf(result), v)
                            }
                        )
                    }
                }
            }
        }
    }
}

private fun bestVariant(r: ParseResult): VideoVariant =
    r.variants.maxByOrNull { it.bitrate } ?: r.variants.first()

private fun tweetIdOf(r: ParseResult): String =
    com.xvideo.downloader.parser.TweetParser.extractTweetId(r.tweetUrl) ?: "video"
