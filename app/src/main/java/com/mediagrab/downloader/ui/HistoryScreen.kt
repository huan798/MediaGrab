package com.mediagrab.downloader.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.BrokenImage
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DeleteForever
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.media3.common.MediaItem
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import coil.compose.AsyncImage
import com.mediagrab.downloader.download.DlStatus
import com.mediagrab.downloader.download.DownloadHistory
import com.mediagrab.downloader.download.HistoryEntry
import com.mediagrab.downloader.download.HistoryFile
import com.mediagrab.downloader.download.VideoDownloader
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** 下载历史页：从主界面顶栏「历史」图标进入 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HistoryScreen(onBack: () -> Unit) {
    // 拦截系统侧滑返回手势与物理返回键，返回 App 主界面而非退出到桌面
    BackHandler(onBack = onBack)

    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }
    var entries by remember { mutableStateOf<List<HistoryEntry>>(emptyList()) }
    var loaded by remember { mutableStateOf(false) }
    // 每组任务 id 对应的实时状态（DownloadManager 任务完成后记录仍在，可查）
    var statuses by remember { mutableStateOf<Map<List<Long>, DlStatus>>(emptyMap()) }
    // 文件存在性签名变化时自增，强制行内 localFile 缓存刷新（重下完成/外部删除立即生效）
    var fileTick by remember { mutableStateOf(0) }
    var lastFileSig by remember { mutableStateOf("") }
    // 正在跟踪的重新下载任务 id，用于完成/失败提示
    var redownloadIds by remember { mutableStateOf<List<Long>?>(null) }

    var showClearDialog by remember { mutableStateOf(false) }
    var deletingEntry by remember { mutableStateOf<HistoryEntry?>(null) }
    var redownloadEntry by remember { mutableStateOf<HistoryEntry?>(null) }
    // 正在全屏浏览的记录（左右滑动切换全部媒体）
    var viewingEntry by remember { mutableStateOf<HistoryEntry?>(null) }

    fun notify(msg: String) {
        scope.launch { snackbarHostState.showSnackbar(msg) }
    }

    /** 点击某条记录：任一文件在 → 全屏浏览器（左右滑动切换）；全被删 → 弹「重新下载」确认 */
    fun openEntry(entry: HistoryEntry) {
        if (entry.files.isEmpty()) {
            notify("旧版本记录，无文件信息")
            return
        }
        val anyLocal = entry.files.any { VideoDownloader.localFile(it) != null }
        if (!anyLocal) {
            if (entry.mediaUrl.isNotBlank()) {
                redownloadEntry = entry
            } else {
                notify("文件已删除，且旧记录无下载信息")
            }
            return
        }
        viewingEntry = entry
    }

    fun doClear(alsoFiles: Boolean) {
        scope.launch {
            var deleted = 0
            if (alsoFiles) entries.forEach { deleted += VideoDownloader.deleteFiles(it.files) }
            DownloadHistory.clear(context)
            entries = emptyList()
            statuses = emptyMap()
            notify(if (alsoFiles) "已清除记录，删除 $deleted 个文件" else "已清除历史")
        }
    }

    fun doRemove(entry: HistoryEntry, alsoFiles: Boolean) {
        scope.launch {
            var deleted = 0
            if (alsoFiles) deleted = VideoDownloader.deleteFiles(entry.files)
            DownloadHistory.remove(context, entry)
            entries = DownloadHistory.list(context)
            notify(if (alsoFiles) "已删除记录与 $deleted 个文件" else "已删除记录")
        }
    }

    fun doRedownload(entry: HistoryEntry) {
        scope.launch {
            val file = entry.files.firstOrNull()
            if (file == null || entry.mediaUrl.isBlank()) return@launch
            val id = VideoDownloader.redownload(context, entry.mediaUrl, file.name, file.dir)
            DownloadHistory.updateIds(context, entry, listOf(id))
            entries = DownloadHistory.list(context)
            redownloadIds = listOf(id)
            notify("已重新开始下载，完成后会提示")
        }
    }

    LaunchedEffect(Unit) {
        entries = DownloadHistory.list(context)
        loaded = true
    }

    // 状态轮询：按 id 实时计算进度/完成态；文件存在性变化时刷新行缓存并提示重下结果
    LaunchedEffect(entries) {
        if (entries.isEmpty()) return@LaunchedEffect
        while (true) {
            val newStatuses =
                entries.associate { it.ids to VideoDownloader.queryStatus(context, it.ids) }
            statuses = newStatuses

            // 本地文件存在性签名：任一变化（重下落盘 / 用户在相册删除）→ 刷新行内缓存
            val sig = entries.joinToString("|") { e ->
                "${e.time}:${e.files.firstOrNull()?.let { VideoDownloader.localFile(it) != null }}"
            }
            if (sig != lastFileSig) {
                lastFileSig = sig
                fileTick++
            }

            // 重新下载结果跟踪：完成/失败弹提示
            redownloadIds?.let { ids ->
                when (val st = newStatuses[ids]) {
                    is DlStatus.Done -> {
                        redownloadIds = null
                        notify("重新下载完成")
                    }
                    is DlStatus.Error -> {
                        redownloadIds = null
                        notify("重新下载失败")
                    }
                    else -> {}
                }
            }
            delay(600)
        }
    }

    // ── 清空弹窗：给两种选择 ──
    if (showClearDialog) {
        DeleteChoiceDialog(
            title = "清空下载历史",
            subtitle = "共 ${entries.size} 条记录，选择清除范围",
            option1Title = "清除历史",
            option1Desc = "只删除下载记录",
            option2Title = "清除历史和储存",
            option2Desc = "同时删除已下载的文件",
            onOption1 = { showClearDialog = false; doClear(false) },
            onOption2 = { showClearDialog = false; doClear(true) },
            onDismiss = { showClearDialog = false },
        )
    }

    // ── 单条删除弹窗 ──
    deletingEntry?.let { entry ->
        DeleteChoiceDialog(
            title = "删除这条记录",
            subtitle = entry.title,
            option1Title = "删除记录",
            option1Desc = "只删除这条下载记录",
            option2Title = "删除记录和文件",
            option2Desc = "同时删除这条记录的文件",
            onOption1 = { deletingEntry = null; doRemove(entry, false) },
            onOption2 = { deletingEntry = null; doRemove(entry, true) },
            onDismiss = { deletingEntry = null },
        )
    }

    // ── 文件已被删除：提示重新下载 ──
    redownloadEntry?.let { entry ->
        AlertDialog(
            onDismissRequest = { redownloadEntry = null },
            title = { Text("文件已被删除") },
            text = { Text("本地文件已不存在，是否重新下载？") },
            confirmButton = {
                TextButton(onClick = {
                    redownloadEntry = null
                    doRedownload(entry)
                }) { Text("重新下载") }
            },
            dismissButton = {
                TextButton(onClick = { redownloadEntry = null }) { Text("取消") }
            },
        )
    }

    // ── 全屏媒体浏览器：单视频直接走现代控制层 PlayerDialog，多文件/图片走横滑 MediaViewerDialog ──
    viewingEntry?.let { entry ->
        val singleLocalVideo = entry.files.singleOrNull()
            ?.takeIf { it.name.endsWith(".mp4", ignoreCase = true) }
            ?.let { VideoDownloader.localFile(it) }
        if (singleLocalVideo != null) {
            PlayerDialog(
                title = entry.title,
                url = android.net.Uri.fromFile(singleLocalVideo).toString(),
                onDismiss = { viewingEntry = null },
            )
        } else {
            MediaViewerDialog(entry = entry, onDismiss = { viewingEntry = null })
        }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            Row(
                Modifier
                    .fillMaxWidth()
                    .statusBarsPadding()
                    .padding(start = 8.dp, end = 8.dp, top = 8.dp, bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                }
                Text(
                    "下载历史",
                    style = MaterialTheme.typography.headlineMedium,
                    fontWeight = FontWeight.Bold,
                )
                Spacer(Modifier.weight(1f))
                if (entries.isNotEmpty()) {
                    IconButton(onClick = { showClearDialog = true }) {
                        Icon(Icons.Filled.Delete, contentDescription = "清空历史")
                    }
                }
            }
        },
    ) { innerPadding ->
        if (entries.isEmpty()) {
            Box(
                Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .padding(24.dp),
                contentAlignment = Alignment.Center,
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Box(
                        Modifier
                            .size(96.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.surfaceContainerHigh),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            Icons.Filled.Download,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(40.dp),
                        )
                    }
                    Spacer(Modifier.height(16.dp))
                    Text(
                        if (loaded) "还没有下载记录\n下载视频或图片后会出现在这里"
                        else "加载中…",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                    )
                }
            }
        } else {
            LazyColumn(
                contentPadding = innerPadding,
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 16.dp),
            ) {
                items(entries, key = { "${it.time}_${it.ids.firstOrNull()}" }) { entry ->
                    HistoryRow(
                        entry = entry,
                        status = statuses[entry.ids],
                        fileTick = fileTick,
                        onOpen = { openEntry(entry) },
                        onDelete = { deletingEntry = entry },
                    )
                }
            }
        }
    }
}

/**
 * M3 Expressive 风格删除/清空选择弹窗：
 * 28dp 大圆角高对比卡片 + 顶部居中珊瑚红徽章 + 作品标题胶囊 + 两张分层动作卡 + 全宽取消胶囊。
 */
@Composable
internal fun DeleteChoiceDialog(
    title: String,
    subtitle: String,
    option1Title: String,
    option1Desc: String,
    option2Title: String,
    option2Desc: String,
    onOption1: () -> Unit,
    onOption2: () -> Unit,
    onDismiss: () -> Unit,
) {
    val isDark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val cardBg = if (isDark) {
        MaterialTheme.colorScheme.surfaceContainerHigh
    } else {
        MaterialTheme.colorScheme.surfaceContainerLowest
    }
    val badgeBg = if (isDark) Color(0xFF4C1D24) else Color(0xFFFFEBEE)
    val cancelSource = remember { MutableInteractionSource() }

    Dialog(onDismissRequest = onDismiss) {
        Surface(
            shape = RoundedCornerShape(28.dp),
            color = cardBg,
            shadowElevation = 14.dp,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 22.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                // 顶部居中珊瑚红图标徽章
                Box(
                    modifier = Modifier
                        .size(52.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .background(badgeBg),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Delete,
                        contentDescription = null,
                        tint = Color(0xFFEF4444),
                        modifier = Modifier.size(26.dp),
                    )
                }

                Spacer(Modifier.height(14.dp))

                // 居中大标题
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.ExtraBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    textAlign = TextAlign.Center,
                )

                if (subtitle.isNotBlank()) {
                    Spacer(Modifier.height(8.dp))
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = MaterialTheme.colorScheme.surfaceContainer,
                    ) {
                        Text(
                            text = subtitle,
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 5.dp),
                        )
                    }
                }

                Spacer(Modifier.height(18.dp))

                // 选项一：温和移除记录
                DeleteOptionCard(
                    icon = Icons.Outlined.Delete,
                    iconDesc = option1Title,
                    title = option1Title,
                    desc = option1Desc,
                    destructive = false,
                    isDark = isDark,
                    onClick = onOption1,
                )

                Spacer(Modifier.height(10.dp))

                // 选项二：同时删除本地文件（清透珊瑚红警示卡）
                DeleteOptionCard(
                    icon = Icons.Filled.DeleteForever,
                    iconDesc = option2Title,
                    title = option2Title,
                    desc = option2Desc,
                    destructive = true,
                    isDark = isDark,
                    onClick = onOption2,
                )

                Spacer(Modifier.height(14.dp))

                // 底部全宽取消胶囊
                Surface(
                    onClick = onDismiss,
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                    interactionSource = cancelSource,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(44.dp)
                        .pressScale(cancelSource),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Text(
                            text = "取消",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                }
            }
        }
    }
}

/** 弹窗里的分层选项卡片：40dp 圆角图标框 + 标题/说明 + 右侧箭头 + 按压微缩回弹 */
@Composable
private fun DeleteOptionCard(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    iconDesc: String,
    title: String,
    desc: String,
    destructive: Boolean,
    isDark: Boolean,
    onClick: () -> Unit,
) {
    val source = remember { MutableInteractionSource() }
    val containerBg = when {
        destructive && isDark -> Color(0xFF3A161B)
        destructive -> Color(0xFFFFF1F2)
        isDark -> MaterialTheme.colorScheme.surfaceContainerHighest
        else -> MaterialTheme.colorScheme.surfaceContainerLow
    }
    val borderStroke = if (destructive) {
        BorderStroke(1.dp, Color(0xFFEF4444).copy(alpha = if (isDark) 0.38f else 0.25f))
    } else {
        BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))
    }
    val iconBoxBg = if (destructive) {
        Color(0xFFEF4444).copy(alpha = if (isDark) 0.22f else 0.14f)
    } else {
        MaterialTheme.colorScheme.primaryContainer
    }
    val iconTint = if (destructive) {
        if (isDark) Color(0xFFFF8A80) else Color(0xFFDC2626)
    } else {
        MaterialTheme.colorScheme.onPrimaryContainer
    }
    val titleColor = if (destructive) {
        if (isDark) Color(0xFFFF8A80) else Color(0xFFDC2626)
    } else {
        MaterialTheme.colorScheme.onSurface
    }

    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(18.dp),
        color = containerBg,
        border = borderStroke,
        interactionSource = source,
        modifier = Modifier
            .fillMaxWidth()
            .pressScale(source),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 13.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(iconBoxBg),
                contentAlignment = Alignment.Center,
            ) {
                Icon(icon, iconDesc, tint = iconTint, modifier = Modifier.size(20.dp))
            }
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = titleColor,
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = desc,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(Modifier.width(6.dp))
            Icon(
                imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                contentDescription = null,
                tint = if (destructive) iconTint.copy(alpha = 0.7f)
                else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
                modifier = Modifier.size(20.dp),
            )
        }
    }
}

/**
 * 全屏媒体浏览器：横向滑动逐个查看一条记录的全部媒体。
 * 视频页当前页自动播放（滑走即释放），图片页全比例显示；顶部页码 + 右上关闭。
 * 某个文件被外部删除时该页显示占位，不影响其他页浏览。
 */
@Composable
internal fun MediaViewerDialog(entry: HistoryEntry, onDismiss: () -> Unit) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        val pagerState = rememberPagerState(pageCount = { entry.files.size })
        Box(
            Modifier
                .fillMaxSize()
                .background(Color.Black)
        ) {
            HorizontalPager(
                state = pagerState,
                modifier = Modifier.fillMaxSize(),
            ) { index ->
                ViewerPage(entry.files[index], isCurrent = pagerState.currentPage == index)
            }
            if (entry.files.size > 1) {
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = Color.Black.copy(alpha = 0.55f),
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .padding(top = 44.dp),
                ) {
                    Text(
                        "${pagerState.currentPage + 1} / ${entry.files.size}",
                        color = Color.White,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
                    )
                }
            }
            IconButton(
                onClick = onDismiss,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(12.dp)
                    .padding(top = 28.dp),
            ) {
                Icon(Icons.Filled.Close, contentDescription = "关闭", tint = Color.White)
            }
        }
    }
}

/** 浏览器单页：.mp4 → 视频（当前页播放），其他 → 图片，文件缺失 → 占位 */
@Composable
private fun ViewerPage(file: HistoryFile, isCurrent: Boolean) {
    val context = LocalContext.current
    val local = remember(file.name) { VideoDownloader.localFile(file) }
    when {
        local != null && file.name.endsWith(".mp4", true) -> {
            if (isCurrent) {
                val player = remember(file.name) {
                    ExoPlayer.Builder(context).build().apply {
                        setMediaItem(MediaItem.fromUri(android.net.Uri.fromFile(local)))
                        prepare()
                        playWhenReady = true
                    }
                }
                DisposableEffect(file.name) { onDispose { player.release() } }
                AndroidView(
                    factory = { ctx ->
                        PlayerView(ctx).apply {
                            this.player = player
                            useController = true
                        }
                    },
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                // 相邻页不创建播放器：黑底 + 播放图标占位
                Box(
                    Modifier
                        .fillMaxSize()
                        .background(Color.Black),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        Icons.Filled.PlayArrow,
                        contentDescription = null,
                        tint = Color.White.copy(alpha = 0.5f),
                        modifier = Modifier.size(48.dp),
                    )
                }
            }
        }
        local != null -> {
            AsyncImage(
                model = local,
                contentDescription = "图片预览",
                modifier = Modifier
                    .fillMaxSize()
                    .clickable(enabled = false) {},
                contentScale = ContentScale.Fit,
            )
        }
        else -> {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(
                        Icons.Filled.BrokenImage,
                        contentDescription = null,
                        tint = Color.White.copy(alpha = 0.6f),
                        modifier = Modifier.size(40.dp),
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(
                        "文件已删除",
                        color = Color.White.copy(alpha = 0.6f),
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
        }
    }
}

@Composable
private fun HistoryRow(
    entry: HistoryEntry,
    status: DlStatus?,
    fileTick: Int,
    onOpen: () -> Unit,
    onDelete: () -> Unit,
) {
    val timeText = remember(entry.time) {
        SimpleDateFormat("MM月dd日 HH:mm", Locale.CHINA).format(Date(entry.time))
    }
    // 主文件是否还在本地（决定点击行为与角标）；启动下载瞬间文件尚未落盘，按任务状态放宽判断。
    // fileTick 变化（重下落盘/外部删除）时强制重新检查，避免 remember 缓存过期
    val primaryFile = remember(entry.time, entry.title, fileTick) {
        entry.files.firstOrNull()?.let { VideoDownloader.localFile(it) }
    }
    val missing = entry.files.isNotEmpty() && primaryFile == null &&
        (status == null || status is DlStatus.Done || status is DlStatus.Error)

    SwipeRevealDeleteBox(
        onDelete = onDelete,
        actionShape = RoundedCornerShape(22.dp),
    ) {
        Card(
            shape = RoundedCornerShape(22.dp),
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surfaceContainerLowest
            ),
            elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
        ) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                // 方形媒体卡片：封面帧/图片缩略图，视频带播放键；点击放大播放或弹重下确认
                Box(
                    Modifier
                        .size(68.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                        .clickable(onClick = onOpen),
                    contentAlignment = Alignment.Center,
                ) {
                    if (entry.thumbUrl.isNotBlank() && !missing) {
                        AsyncImage(
                            entry.thumbUrl,
                            contentDescription = "媒体缩略图，点击查看",
                            modifier = Modifier.fillMaxSize(),
                            contentScale = ContentScale.Crop,
                        )
                        if (entry.kind != "photo") {
                            Box(
                                Modifier
                                    .size(28.dp)
                                    .clip(CircleShape)
                                    .background(Color.White.copy(alpha = 0.90f)),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    Icons.Filled.PlayArrow,
                                    contentDescription = null,
                                    tint = Color(0xFF4C5BD4),
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                        }
                    } else {
                        Icon(
                            if (missing) Icons.Filled.BrokenImage else Icons.Filled.Download,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(26.dp),
                        )
                    }
                }
                Spacer(Modifier.width(12.dp))
                Column(
                    Modifier
                        .weight(1f)
                        .clickable(onClick = onOpen),
                ) {
                    Text(
                        entry.title,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        buildString {
                            append(entry.quality)
                            append(" · ")
                            append(timeText)
                        },
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.height(4.dp))
                    val savedGreen = Color(0xFF1A936F)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (!missing && status !is DlStatus.Running && status !is DlStatus.Error) {
                            Icon(
                                Icons.Filled.CheckCircle,
                                contentDescription = null,
                                tint = savedGreen,
                                modifier = Modifier.size(15.dp),
                            )
                            Spacer(Modifier.width(4.dp))
                        }
                        Text(
                            when {
                                missing -> "文件已删除 · 点击重新下载"
                                status is DlStatus.Running -> "下载中 ${status.percent}%"
                                else -> "已保存 · ${entry.location}"
                            },
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = if (!missing && status !is DlStatus.Running) FontWeight.SemiBold else FontWeight.Normal,
                            color = when {
                                missing -> MaterialTheme.colorScheme.error
                                status is DlStatus.Running -> MaterialTheme.colorScheme.primary
                                else -> savedGreen
                            },
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (!missing && status is DlStatus.Running) {
                        Spacer(Modifier.height(6.dp))
                        LinearProgressIndicator(
                            progress = { status.percent / 100f },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(4.dp)
                                .clip(RoundedCornerShape(2.dp)),
                        )
                    }
                }
            }
        }
    }
}
