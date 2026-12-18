package com.mediagrab.downloader.ui

import android.net.Uri
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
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
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil.compose.AsyncImage
import com.mediagrab.downloader.download.DlStatus
import com.mediagrab.downloader.download.DownloadUi
import com.mediagrab.downloader.download.HistoryEntry
import com.mediagrab.downloader.download.VideoDownloader
import com.mediagrab.downloader.download.formatBytes
import com.mediagrab.downloader.download.formatEta
import com.mediagrab.downloader.download.formatSpeed
import com.mediagrab.downloader.parser.ParseResult
import com.mediagrab.downloader.parser.PhotoItem
import com.mediagrab.downloader.parser.VideoVariant

/**
 * 媒体卡片：
 * - 视频：封面 + 曲奇播放键，点击弹浮窗播放器（完整比例，不再裁切）
 * - 图片：方形缩略图三列网格（每张角标可单张下载），点击弹大图浮窗（完整比例）
 * - 作者行右侧一键下载全部图片；卡片内同步下载进度
 */
@Composable
fun VideoCard(
    result: ParseResult,
    download: DownloadUi?,
    onDownload: (VideoVariant) -> Unit,
    modifier: Modifier = Modifier,
    platformLabel: String = "",
    onDownloadPhoto: (PhotoItem, Int) -> Unit = { _, _ -> },
    onDownloadAllPhotos: () -> Unit = {},
    onDownloadEverything: (VideoVariant) -> Unit = {},
    onDownloadAllVideos: () -> Unit = {},
    onRemoveCard: () -> Unit = {},
    onDismissBigCard: () -> Unit = {},
) {
    var menuExpanded by remember { mutableStateOf(false) }
    var playing by remember { mutableStateOf<VideoVariant?>(null) }
    var playingLocalUri by remember { mutableStateOf<String?>(null) }
    var viewingHistoryEntry by remember { mutableStateOf<HistoryEntry?>(null) }
    var photoPreviewIndex by remember { mutableStateOf(-1) }
    val multiVideo = result.variants.groupBy { it.group }.size > 1
    val isDone = download?.status is DlStatus.Done

    AnimatedContent(
        targetState = isDone,
        transitionSpec = { fadeIn() togetherWith fadeOut() },
        label = "cardDoneTransition",
        modifier = modifier.fillMaxWidth(),
    ) { doneState ->
        if (doneState && download != null) {
            DownloadedStripCard(
                result = result,
                download = download,
                platformLabel = platformLabel,
                onOpen = {
                    val localFiles = download.files.mapNotNull { hf ->
                        VideoDownloader.localFile(hf)?.let { hf to it }
                    }
                    when {
                        // 单视频优先直接用现代全屏 PlayerDialog 播放本地已合成文件
                        result.variants.isNotEmpty() && !multiVideo && result.photos.isEmpty() -> {
                            val localMp4 = localFiles.firstOrNull { (_, f) ->
                                f.name.endsWith(".mp4", ignoreCase = true)
                            }?.second
                            if (localMp4 != null) {
                                playingLocalUri = Uri.fromFile(localMp4).toString()
                            } else {
                                playing = bestVariant(result)
                            }
                        }
                        // 已落盘的多图/多视频/图文混合：打开全屏横滑浏览器
                        localFiles.isNotEmpty() -> {
                            viewingHistoryEntry = HistoryEntry(
                                ids = download.ids,
                                title = result.title.ifBlank { result.author },
                                quality = download.quality,
                                time = download.historyTime,
                                location = download.location,
                                kind = when {
                                    result.variants.isNotEmpty() && result.photos.isNotEmpty() -> "mixed"
                                    result.variants.isNotEmpty() -> "video"
                                    else -> "photo"
                                },
                                files = download.files,
                            )
                        }
                        // 本地文件已被外部移走：兜底在线全屏预览
                        result.variants.isNotEmpty() -> playing = bestVariant(result)
                        result.photos.isNotEmpty() -> photoPreviewIndex = 0
                    }
                },
                onDelete = onRemoveCard,
            )
        } else {
            SwipeToDismissRightBox(
                enabled = download?.status !is DlStatus.Running,
                onDismissed = onDismissBigCard,
            ) {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(28.dp),
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.surfaceContainerLowest
                    ),
                    elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
                ) {
        Column {
            when {
                // 多视频（图集夹带动图等）：方形网格，每个视频一格
                multiVideo ->
                    MultiVideoGrid(
                        result,
                        onPlay = { playing = it },
                        onDownloadOne = { onDownload(it) },
                    )
                // 纯图片推文：单张 → 全宽大图（与视频封面同布局）；多张 → 方形网格
                result.variants.isEmpty() -> {
                    if (result.photos.size == 1) {
                        SinglePhotoArea(result, onDownloadPhoto) { photoPreviewIndex = it }
                    } else {
                        PhotoGrid(result, compact = false, onDownloadPhoto) { photoPreviewIndex = it }
                    }
                }
                // 图文混合推文：视频与图片统一方形网格并列
                result.photos.isNotEmpty() ->
                    MixedGrid(
                        result, onDownloadPhoto,
                        onDownloadVideo = { onDownload(bestVariant(result)) },
                        onOpenPhoto = { photoPreviewIndex = it },
                        onPlayVideo = { playing = bestVariant(result) },
                    )
                // 纯视频推文：大封面
                else -> CoverArea(result) { playing = bestVariant(result) }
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

            // 分辨率选择（左）+ 下载按钮（右）
            // - 有视频：左侧弹菜单选画质（默认最高），右侧按所选画质下载（混合推文连带全部图片）
            // - 纯图片：左侧显示张数 pill，右侧一键下载全部原图
            when {
                // 多视频：左侧「N 个视频」pill，右侧一键全部下载
                multiVideo -> {
                    Row(
                        Modifier.padding(start = 16.dp, end = 16.dp, top = 2.dp, bottom = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Surface(
                            shape = RoundedCornerShape(999.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        ) {
                            Text(
                                "${result.variants.groupBy { it.group }.size} 个视频",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Medium,
                                color = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                            )
                        }
                        Spacer(Modifier.weight(1f))
                        DownloadPill("全部下载", "下载全部视频", onDownloadAllVideos)
                    }
                }
                result.variants.isNotEmpty() -> {
                    val mixed = result.photos.isNotEmpty()
                    var selected by remember(result) {
                        mutableStateOf(result.variants.maxByOrNull { it.bitrate }!!)
                    }
                    val chipSource = remember { MutableInteractionSource() }
                    Row(
                        Modifier.padding(start = 16.dp, end = 16.dp, top = 2.dp, bottom = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Box {
                            Surface(
                                onClick = { menuExpanded = true },
                                shape = RoundedCornerShape(999.dp),
                                color = MaterialTheme.colorScheme.primaryContainer,
                                contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                                interactionSource = chipSource,
                                modifier = Modifier.pressScale(chipSource),
                            ) {
                                Row(
                                    Modifier.padding(start = 12.dp, end = 8.dp, top = 6.dp, bottom = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                                ) {
                                    Text(
                                        qualityLabel(selected, selected == result.variants.maxByOrNull { it.bitrate } && result.variants.size > 1),
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.Bold,
                                    )
                                    Icon(
                                        Icons.Filled.ArrowDropDown,
                                        contentDescription = "选择分辨率",
                                        modifier = Modifier.size(18.dp),
                                    )
                                }
                            }
                            QualityMenu(
                                result, selected, menuExpanded,
                                { menuExpanded = false },
                                { selected = it; menuExpanded = false },
                            )
                        }
                        Spacer(Modifier.weight(1f))
                        DownloadPill(
                            text = if (mixed) "下载全部" else "下载",
                            contentDescription = if (mixed) "下载全部（视频+图片）" else "下载",
                            onClick = {
                                if (mixed) onDownloadEverything(selected) else onDownload(selected)
                            },
                        )
                    }
                }
                result.photos.isNotEmpty() -> {
                    Row(
                        Modifier.padding(start = 16.dp, end = 16.dp, top = 2.dp, bottom = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Surface(
                            shape = RoundedCornerShape(999.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        ) {
                            Text(
                                "原图 · ${result.photos.size} 张",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Medium,
                                color = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                            )
                        }
                        Spacer(Modifier.weight(1f))
                        DownloadPill("下载全部", "下载全部图片", onDownloadAllPhotos)
                    }
                }
            }

            // 卡片内下载进度 / 完成态
            download?.let { dl ->
                when (val st = dl.status) {
                    is DlStatus.Running -> {
                        val progress by animateFloatAsState(
                            targetValue = (st.percent / 100f).coerceIn(0f, 1f),
                            animationSpec = spring(
                                stiffness = Spring.StiffnessMediumLow,
                                dampingRatio = 0.85f,
                            ),
                            label = "dlProgress",
                        )
                        Surface(
                            shape = RoundedCornerShape(18.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerHigh,
                            modifier = Modifier
                                .padding(start = 16.dp, end = 16.dp, bottom = 14.dp)
                                .fillMaxWidth(),
                        ) {
                            Column(Modifier.padding(horizontal = 14.dp, vertical = 12.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    val speed = formatSpeed(st.speedBps)
                                    Text(
                                        if (speed.isNotBlank()) "下载中 · $speed" else "下载中",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.weight(1f),
                                    )
                                    Text(
                                        "${st.percent}%",
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.Bold,
                                        color = MaterialTheme.colorScheme.primary,
                                    )
                                }
                                Spacer(Modifier.height(8.dp))
                                // 进度条：主色→第三色渐变 + 流光，宽度 Spring 推进
                                Box(
                                    Modifier
                                        .fillMaxWidth()
                                        .height(10.dp)
                                        .clip(RoundedCornerShape(999.dp))
                                        .background(MaterialTheme.colorScheme.surfaceContainerHighest)
                                ) {
                                    Box(
                                        Modifier
                                            .fillMaxWidth(progress)
                                            .height(10.dp)
                                            .clip(RoundedCornerShape(999.dp))
                                            .background(
                                                Brush.horizontalGradient(
                                                    listOf(
                                                        MaterialTheme.colorScheme.primary,
                                                        MaterialTheme.colorScheme.tertiary,
                                                    )
                                                )
                                            )
                                    ) {
                                        Box(Modifier.fillMaxSize().background(progressShineBrush()))
                                    }
                                }
                                Spacer(Modifier.height(8.dp))
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        if (st.totalBytes > 0) {
                                            "已下载 ${formatBytes(st.downloadedBytes)} / ${formatBytes(st.totalBytes)}"
                                        } else {
                                            "已下载 ${formatBytes(st.downloadedBytes)}"
                                        },
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.weight(1f),
                                    )
                                    formatEta(
                                        (st.totalBytes - st.downloadedBytes).coerceAtLeast(0),
                                        st.speedBps,
                                    )?.let {
                                        Text(
                                            it,
                                            style = MaterialTheme.typography.labelMedium,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                }
                            }
                        }
                    }
                    DlStatus.Done -> Unit
                    DlStatus.Error -> {
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = MaterialTheme.colorScheme.errorContainer,
                            modifier = Modifier
                                .padding(start = 16.dp, end = 16.dp, bottom = 14.dp)
                                .fillMaxWidth(),
                        ) {
                            Row(
                                Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Icon(
                                    Icons.Filled.ErrorOutline,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onErrorContainer,
                                    modifier = Modifier.size(18.dp),
                                )
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    "下载失败，请重试",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onErrorContainer,
                                )
                            }
                        }
                    }
                }
            }
        }
                }
            }
        }
    }

    // 大图浮窗：完整比例显示，点空白/关闭键退出，可顺手下载原图
    if (photoPreviewIndex >= 0 && photoPreviewIndex < result.photos.size) {
        val photo = result.photos[photoPreviewIndex]
        Dialog(
            onDismissRequest = { photoPreviewIndex = -1 },
            properties = DialogProperties(usePlatformDefaultWidth = false),
        ) {
            Box(
                Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.92f))
            ) {
                AsyncImage(
                    photo.url,
                    contentDescription = "大图预览",
                    modifier = Modifier
                        .fillMaxSize()
                        .clickable { photoPreviewIndex = -1 },
                    contentScale = ContentScale.Fit,
                )
                IconButton(
                    onClick = { photoPreviewIndex = -1 },
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(12.dp)
                        .padding(top = 28.dp),
                ) {
                    Icon(
                        Icons.Filled.Close,
                        contentDescription = "关闭",
                        tint = Color.White,
                    )
                }
                Surface(
                    onClick = { onDownloadPhoto(photo, photoPreviewIndex) },
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(20.dp)
                        .padding(bottom = 24.dp)
                        .size(48.dp),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            Icons.Filled.Download,
                            contentDescription = "下载原图",
                            tint = MaterialTheme.colorScheme.onPrimary,
                            modifier = Modifier.size(24.dp),
                        )
                    }
                }
            }
        }
    }

    // 全屏播放器（在线流，含 DASH 音视频合流）：现代控制层 + 手势
    playing?.let { pv ->
        PlayerDialog(
            title = result.title.ifBlank { result.author },
            url = pv.url,
            headers = VideoDownloader.requestHeadersForUrl(result.tweetUrl),
            audioUrl = pv.audioUrl,
            onDismiss = { playing = null },
        )
    }

    // 全屏播放器（本地已下载好的 MP4 文件，秒开免流量）
    playingLocalUri?.let { localUri ->
        PlayerDialog(
            title = result.title.ifBlank { result.author },
            url = localUri,
            onDismiss = { playingLocalUri = null },
        )
    }

    // 全屏多文件/图片查看器（从已下载紧凑条幅点击进入）
    viewingHistoryEntry?.let { entry ->
        MediaViewerDialog(
            entry = entry,
            onDismiss = { viewingHistoryEntry = null },
        )
    }
}

/**
 * 已下载完成紧凑预览条幅（对齐方案 1 · 原生 M3 Expressive）：
 * - 前方方形圆角预览卡片（点击全屏观看）；
 * - 中间标题 + 平台/画质/大小元信息 + 翠绿色「已保存」弹跳勾选行 + 右侧「打开」小胶囊；
 * - 往右滑动拉出左侧红色垃圾桶按钮，点击删除。
 */
@Composable
private fun DownloadedStripCard(
    result: ParseResult,
    download: DownloadUi,
    platformLabel: String,
    onOpen: () -> Unit,
    onDelete: () -> Unit,
) {
    var popped by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { popped = true }
    val checkScale by animateFloatAsState(
        targetValue = if (popped) 1f else 0.4f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessMediumLow,
        ),
        label = "stripDonePop",
    )

    val savedBytes = remember(download.files) {
        download.files.sumOf { VideoDownloader.localFile(it)?.length() ?: 0L }
    }
    val sizeLabel = if (savedBytes > 0L) formatBytes(savedBytes) else ""
    val previewUrl = result.posterUrl
        ?: result.thumbnailUrl
        ?: result.videoCovers.firstOrNull { it.isNotBlank() }
        ?: result.photos.firstOrNull()?.url
    val hasVideo = result.variants.isNotEmpty()
    val savedGreen = Color(0xFF1A936F)

    SwipeRevealDeleteBox(
        onDelete = onDelete,
        actionShape = RoundedCornerShape(22.dp),
    ) {
        Card(
            shape = RoundedCornerShape(22.dp),
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surfaceContainerLowest,
            ),
            elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onOpen)
                    .padding(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                // 前方方形预览卡片（68dp x 68dp，圆角 14dp）
                Box(
                    modifier = Modifier
                        .size(68.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(MaterialTheme.colorScheme.surfaceContainerHigh),
                    contentAlignment = Alignment.Center,
                ) {
                    if (!previewUrl.isNullOrBlank()) {
                        AsyncImage(
                            model = previewUrl,
                            contentDescription = "点击全屏观看",
                            modifier = Modifier.fillMaxSize(),
                            contentScale = ContentScale.Crop,
                        )
                    }
                    if (hasVideo) {
                        Box(
                            modifier = Modifier
                                .size(28.dp)
                                .clip(CircleShape)
                                .background(Color.White.copy(alpha = 0.92f)),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = Icons.Filled.PlayArrow,
                                contentDescription = "全屏播放",
                                tint = Color(0xFF4C5BD4),
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    } else if (result.photos.size > 1) {
                        Surface(
                            shape = RoundedCornerShape(999.dp),
                            color = Color.Black.copy(alpha = 0.58f),
                            modifier = Modifier
                                .align(Alignment.BottomEnd)
                                .padding(4.dp),
                        ) {
                            Text(
                                "${result.photos.size}P",
                                color = Color.White,
                                style = MaterialTheme.typography.labelSmall,
                                modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp),
                            )
                        }
                    }
                }

                Spacer(Modifier.width(12.dp))

                // 右侧信息列
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = result.title.ifBlank { result.author }.ifBlank { "已下载媒体" },
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = buildList {
                            if (platformLabel.isNotBlank()) add(platformLabel)
                            if (download.quality.isNotBlank()) add(download.quality)
                            if (sizeLabel.isNotBlank()) add(sizeLabel)
                        }.joinToString(" · "),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.height(6.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            imageVector = Icons.Filled.CheckCircle,
                            contentDescription = null,
                            tint = savedGreen,
                            modifier = Modifier
                                .size(16.dp)
                                .graphicsLayer {
                                    scaleX = checkScale
                                    scaleY = checkScale
                                },
                        )
                        Spacer(Modifier.width(5.dp))
                        Text(
                            text = if (sizeLabel.isNotBlank()) "已保存 · $sizeLabel" else "已保存",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                            color = savedGreen,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        Surface(
                            onClick = onOpen,
                            shape = RoundedCornerShape(999.dp),
                            color = MaterialTheme.colorScheme.primaryContainer,
                            contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                        ) {
                            Text(
                                text = "打开",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CoverArea(result: ParseResult, onPlay: () -> Unit) {
    Box(
        Modifier
            .fillMaxWidth()
            .aspectRatio(16f / 9f)
            .clip(RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp))
    ) {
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
        // Hero 播放键：CircleShape + pressScale 按压反馈，点击弹全屏播放器
        val playSource = remember { MutableInteractionSource() }
        val playPressed by playSource.collectIsPressedAsState()
        val playScale by animateFloatAsState(
            targetValue = if (playPressed) 0.9f else 1f,
            animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
            label = "playScale",
        )
        Box(
            Modifier
                .size(72.dp)
                .align(Alignment.Center)
                .graphicsLayer {
                    scaleX = playScale
                    scaleY = playScale
                }
                .clip(CircleShape)
                .clickable(interactionSource = playSource, indication = null, onClick = onPlay),
            contentAlignment = Alignment.Center,
        ) {
            Surface(
                shape = CircleShape,
                color = Color.White.copy(alpha = 0.92f),
                shadowElevation = 6.dp,
                modifier = Modifier.size(56.dp),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        Icons.Filled.PlayArrow,
                        contentDescription = "播放",
                        tint = Color(0xFF4C5BD4),
                        modifier = Modifier.size(32.dp),
                    )
                }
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

/** 图文混合：视频格 + 图片格统一方形网格，一行 3 个并列 */
@Composable
private fun MixedGrid(
    result: ParseResult,
    onDownloadPhoto: (PhotoItem, Int) -> Unit,
    onDownloadVideo: () -> Unit,
    onOpenPhoto: (Int) -> Unit,
    onPlayVideo: () -> Unit,
) {
    Column(Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) {
        // 索引 0 = 视频，其余为图片（photoIndex = i - 1）
        val cells = List(1 + result.photos.size) { it }
        cells.chunked(3).forEach { row ->
            Row(
                Modifier.fillMaxWidth().padding(vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                row.forEach { i ->
                    Box(
                        Modifier
                            .weight(1f)
                            .aspectRatio(1f)
                            .clip(RoundedCornerShape(12.dp)),
                    ) {
                        if (i == 0) {
                            VideoCell(result, onPlayVideo, onDownloadVideo)
                        } else {
                            val photo = result.photos[i - 1]
                            Box(
                                Modifier
                                    .fillMaxSize()
                                    .clickable { onOpenPhoto(i - 1) }
                            ) {
                                AsyncImage(
                                    photo.url,
                                    contentDescription = "图片 ${i}，点击查看大图",
                                    modifier = Modifier.fillMaxSize(),
                                    contentScale = ContentScale.Crop,
                                )
                                Surface(
                                    onClick = { onDownloadPhoto(photo, i - 1) },
                                    shape = CircleShape,
                                    color = Color.Black.copy(alpha = 0.55f),
                                    modifier = Modifier
                                        .align(Alignment.BottomEnd)
                                        .padding(6.dp)
                                        .size(26.dp),
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Icon(
                                            Icons.Filled.Download,
                                            contentDescription = "下载原图 ${i}",
                                            tint = Color.White,
                                            modifier = Modifier.size(14.dp),
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
                repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

/** 多视频方形网格：每个视频一格（封面 + 播放键 + 序号角标 + 下载角标），点主体弹浮窗播放 */
@Composable
private fun MultiVideoGrid(
    result: ParseResult,
    onPlay: (VideoVariant) -> Unit,
    onDownloadOne: (VideoVariant) -> Unit,
) {
    val groups = result.variants.groupBy { it.group }.toSortedMap().entries.toList()
    Column(Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) {
        groups.chunked(3).forEach { row ->
            Row(
                Modifier.fillMaxWidth().padding(vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                row.forEach { (group, variants) ->
                    val best = variants.maxByOrNull { it.bitrate } ?: variants.first()
                    val cover = result.videoCovers.getOrNull(group)?.takeIf { it.isNotEmpty() }
                    Box(
                        Modifier
                            .weight(1f)
                            .aspectRatio(1f)
                            .clip(RoundedCornerShape(12.dp))
                            .clickable { onPlay(best) }
                    ) {
                        if (cover != null) {
                            AsyncImage(
                                cover,
                                contentDescription = "视频 ${group + 1}，点击播放",
                                modifier = Modifier.fillMaxSize(),
                                contentScale = ContentScale.Crop,
                            )
                        } else {
                            Box(
                                Modifier
                                    .fillMaxSize()
                                    .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                            )
                        }
                        // 序号角标（左上）
                        Surface(
                            shape = RoundedCornerShape(999.dp),
                            color = Color.Black.copy(alpha = 0.55f),
                            modifier = Modifier
                                .align(Alignment.TopStart)
                                .padding(6.dp),
                        ) {
                            Text(
                                "${group + 1}",
                                color = Color.White,
                                style = MaterialTheme.typography.labelSmall,
                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 1.dp),
                            )
                        }
                        // 播放键（居中）
                        Box(
                            Modifier
                                .size(36.dp)
                                .align(Alignment.Center)
                                .clip(CircleShape)
                                .background(Color.Black.copy(alpha = 0.55f)),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                Icons.Filled.PlayArrow,
                                contentDescription = null,
                                tint = Color.White,
                                modifier = Modifier.size(22.dp),
                            )
                        }
                        // 下载角标（右下）：单发该视频最高画质
                        Surface(
                            onClick = { onDownloadOne(best) },
                            shape = CircleShape,
                            color = Color.Black.copy(alpha = 0.55f),
                            modifier = Modifier
                                .align(Alignment.BottomEnd)
                                .padding(6.dp)
                                .size(26.dp),
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    Icons.Filled.Download,
                                    contentDescription = "下载视频 ${group + 1}",
                                    tint = Color.White,
                                    modifier = Modifier.size(14.dp),
                                )
                            }
                        }
                    }
                }
                // 补齐空位，保持每格等宽
                repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

/** 网格里的视频格：海报 + 居中播放键 + 时长角标（左下）+ 下载角标（右下），点主体弹浮窗播放 */
@Composable
private fun VideoCell(result: ParseResult, onPlay: () -> Unit, onDownload: () -> Unit) {
    Box(
        Modifier
            .fillMaxSize()
            .clickable(onClick = onPlay)
    ) {
        result.posterUrl?.let {
            AsyncImage(
                it,
                contentDescription = "视频，点击播放",
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Crop,
            )
        } ?: Box(
            Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.surfaceContainerHigh)
        )
        Box(
            Modifier
                .size(36.dp)
                .align(Alignment.Center)
                .clip(CircleShape)
                .background(Color.Black.copy(alpha = 0.55f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                Icons.Filled.PlayArrow,
                contentDescription = null,
                tint = Color.White,
                modifier = Modifier.size(22.dp),
            )
        }
        if (result.durationMs > 0) {
            Surface(
                shape = RoundedCornerShape(999.dp),
                color = Color.Black.copy(alpha = 0.62f),
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(6.dp),
            ) {
                Text(
                    formatDuration(result.durationMs),
                    color = Color.White,
                    style = MaterialTheme.typography.labelSmall,
                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp),
                )
            }
        }
        // 下载角标：直接下载最高画质视频（选画质走下方画质菜单）
        Surface(
            onClick = onDownload,
            shape = CircleShape,
            color = Color.Black.copy(alpha = 0.55f),
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(6.dp)
                .size(26.dp),
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    Icons.Filled.Download,
                    contentDescription = "下载视频",
                    tint = Color.White,
                    modifier = Modifier.size(14.dp),
                )
            }
        }
    }
}

/** 单图推文：全宽大图（与视频封面同布局），点击看大图，右下角下载角标 */
@Composable
private fun SinglePhotoArea(
    result: ParseResult,
    onDownloadPhoto: (PhotoItem, Int) -> Unit,
    onOpenPreview: (Int) -> Unit,
) {
    val photo = result.photos[0]
    Box(
        Modifier
            .fillMaxWidth()
            .aspectRatio(16f / 9f)
            .clip(RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp))
            .clickable { onOpenPreview(0) },
    ) {
        AsyncImage(
            photo.url,
            contentDescription = "图片，点击查看大图",
            modifier = Modifier.fillMaxSize(),
            contentScale = ContentScale.Crop,
        )
        Surface(
            onClick = { onDownloadPhoto(photo, 0) },
            shape = CircleShape,
            color = Color.Black.copy(alpha = 0.55f),
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(10.dp)
                .size(30.dp),
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    Icons.Filled.Download,
                    contentDescription = "下载原图",
                    tint = Color.White,
                    modifier = Modifier.size(16.dp),
                )
            }
        }
    }
}

/** 方形缩略图网格：一行 3 个，点缩略图看大图，角标单张下载 */
@Composable
private fun PhotoGrid(
    result: ParseResult,
    compact: Boolean,
    onDownloadPhoto: (PhotoItem, Int) -> Unit,
    onOpenPreview: (Int) -> Unit,
) {
    Column(
        Modifier.padding(
            start = 16.dp, end = 16.dp,
            bottom = if (compact) 14.dp else 0.dp,
        )
    ) {
        result.photos.chunked(3).forEachIndexed { rowIndex, row ->
            Row(
                Modifier.fillMaxWidth().padding(vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                row.forEachIndexed { colIndex, photo ->
                    val index = rowIndex * 3 + colIndex
                    Box(
                        Modifier
                            .weight(1f)
                            .aspectRatio(1f)
                            .clip(RoundedCornerShape(12.dp))
                            .clickable { onOpenPreview(index) }
                    ) {
                        AsyncImage(
                            photo.url,
                            contentDescription = "图片 ${index + 1}，点击查看大图",
                            modifier = Modifier.fillMaxSize(),
                            contentScale = ContentScale.Crop,
                        )
                        Surface(
                            onClick = { onDownloadPhoto(photo, index) },
                            shape = CircleShape,
                            color = Color.Black.copy(alpha = 0.55f),
                            modifier = Modifier
                                .align(Alignment.BottomEnd)
                                .padding(6.dp)
                                .size(26.dp),
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    Icons.Filled.Download,
                                    contentDescription = "下载原图 ${index + 1}",
                                    tint = Color.White,
                                    modifier = Modifier.size(14.dp),
                                )
                            }
                        }
                    }
                }
                // 补齐空位，保持每格等宽
                repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
        if (!compact && result.photos.size > 1) {
            Text(
                "共 ${result.photos.size} 张原图，点图看大图",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 4.dp, bottom = 12.dp, start = 4.dp),
            )
        }
    }
}

@Composable
private fun QualityMenu(
    result: ParseResult,
    selected: VideoVariant,
    expanded: Boolean,
    onDismiss: () -> Unit,
    onSelect: (VideoVariant) -> Unit,
) {
    DropdownMenu(expanded = expanded, onDismissRequest = onDismiss) {
        Text(
            "选择分辨率",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 4.dp),
        )
        val best = result.variants.maxByOrNull { it.bitrate }
        result.variants.forEach { v ->
            val showMbps = v.realBitrateBps >= 100_000
            DropdownMenuItem(
                text = {
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            qualityLabel(v, v == best && result.variants.size > 1),
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = if (v == selected) FontWeight.Bold else FontWeight.Normal,
                            modifier = Modifier.weight(1f),
                        )
                        if (showMbps) {
                            Spacer(Modifier.width(16.dp))
                            Text(
                                "%.1f Mbps".format(v.realBitrateBps / 1_000_000.0),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                },
                leadingIcon = {
                    if (v == selected) {
                        Icon(
                            Icons.Filled.Check,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                },
                onClick = { onSelect(v) },
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
            )
        }
    }
}

/** 主色胶囊下载按钮：图标 + 文案，按压微缩 + 轻触感反馈 */
@Composable
private fun DownloadPill(text: String, contentDescription: String, onClick: () -> Unit) {
    val source = remember { MutableInteractionSource() }
    val haptic = LocalHapticFeedback.current
    Surface(
        onClick = {
            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            onClick()
        },
        shape = RoundedCornerShape(999.dp),
        color = MaterialTheme.colorScheme.primary,
        contentColor = MaterialTheme.colorScheme.onPrimary,
        interactionSource = source,
        modifier = Modifier.pressScale(source),
    ) {
        Row(
            Modifier.padding(start = 14.dp, end = 16.dp, top = 9.dp, bottom = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Icon(
                Icons.Filled.Download,
                contentDescription = contentDescription,
                modifier = Modifier.size(18.dp),
            )
            Text(text, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
        }
    }
}

private fun qualityLabel(v: VideoVariant, isBest: Boolean): String =
    if (isBest && !v.quality.contains("高清")) "${v.quality} 高清" else v.quality

private fun bestVariant(r: ParseResult): VideoVariant =
    r.variants.maxByOrNull { it.bitrate } ?: r.variants.first()

fun formatDuration(ms: Long): String {
    val totalSec = ms / 1000
    return "%d:%02d".format(totalSec / 60, totalSec % 60)
}
