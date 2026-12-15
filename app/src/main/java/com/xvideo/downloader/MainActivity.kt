package com.xvideo.downloader

import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.BrightnessAuto
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DarkMode
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.LightMode
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.xvideo.downloader.download.DlStatus
import com.xvideo.downloader.download.DownloadHistory
import com.xvideo.downloader.download.DownloadUi
import com.xvideo.downloader.download.HistoryEntry
import com.xvideo.downloader.download.HistoryFile
import com.xvideo.downloader.download.VideoDownloader
import com.xvideo.downloader.parser.TweetParser
import com.xvideo.downloader.ui.BlobShape
import com.xvideo.downloader.ui.HistoryScreen
import com.xvideo.downloader.ui.VideoCard
import com.xvideo.downloader.ui.theme.AppTheme
import com.xvideo.downloader.ui.theme.ThemeMode
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

private val Context.dataStore by preferencesDataStore(name = "settings")
private val KEY_THEME = stringPreferencesKey("theme_mode")
private val KEY_BACKEND = stringPreferencesKey("cobalt_backend")
private val KEY_PARSED_HISTORY = stringPreferencesKey("parsed_history")

private suspend fun readThemeMode(context: Context): ThemeMode =
    context.dataStore.data.first()[KEY_THEME]
        ?.let { runCatching { ThemeMode.valueOf(it) }.getOrNull() }
        ?: ThemeMode.SYSTEM

private suspend fun writeThemeMode(context: Context, mode: ThemeMode) {
    context.dataStore.edit { it[KEY_THEME] = mode.name }
}

private suspend fun readBackendUrl(context: Context): String =
    context.dataStore.data.first()[KEY_BACKEND].orEmpty()

private suspend fun writeBackendUrl(context: Context, value: String) {
    context.dataStore.edit { it[KEY_BACKEND] = value }
}

/** 已自动解析过的链接历史（持久化）：剪贴板里残留旧链接时不再反复触发解析 */
private suspend fun readParsedHistory(context: Context): Set<String> =
    context.dataStore.data.first()[KEY_PARSED_HISTORY]
        .orEmpty().split("\n").filter { it.isNotBlank() }.toSet()

private suspend fun addParsedHistory(context: Context, urls: Collection<String>) {
    if (urls.isEmpty()) return
    context.dataStore.edit { prefs ->
        val old = prefs[KEY_PARSED_HISTORY].orEmpty()
            .split("\n").filter { it.isNotBlank() }
        prefs[KEY_PARSED_HISTORY] = (old + urls).distinct().takeLast(200).joinToString("\n")
    }
}

class MainActivity : ComponentActivity() {

    // 分享进来的文本。launchMode=singleTask 时实例复用，后续分享经 onNewIntent 更新此状态，
    // 界面通过 LaunchedEffect(sharedText) 响应（不再像旧实现那样每次分享都新建任务）
    private val sharedTextState = mutableStateOf("")

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        sharedTextState.value = extractSharedText(intent)

        setContent {
            val activityContext = this
            val persistScope = rememberCoroutineScope()
            var themeMode by remember { mutableStateOf(ThemeMode.SYSTEM) }
            LaunchedEffect(Unit) { themeMode = readThemeMode(activityContext) }

            // 状态栏/导航栏图标颜色跟随「应用主题」而非系统主题（手动切深色时也不遮挡）
            val dark = when (themeMode) {
                ThemeMode.SYSTEM -> isSystemInDarkTheme()
                ThemeMode.LIGHT -> false
                ThemeMode.DARK -> true
            }
            DisposableEffect(dark) {
                enableEdgeToEdge(
                    statusBarStyle = SystemBarStyle.auto(
                        android.graphics.Color.TRANSPARENT,
                        android.graphics.Color.TRANSPARENT,
                    ) { dark },
                    navigationBarStyle = SystemBarStyle.auto(
                        android.graphics.Color.TRANSPARENT,
                        android.graphics.Color.TRANSPARENT,
                    ) { dark },
                )
                onDispose { }
            }

            AppTheme(mode = themeMode) {
                MainScreen(
                    sharedText = sharedTextState.value,
                    themeMode = themeMode,
                    onThemeModeChange = { mode ->
                        themeMode = mode
                        persistScope.launch { writeThemeMode(activityContext, mode) }
                    },
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        // X 再次分享到本应用：复用同一实例，只更新状态触发解析
        sharedTextState.value = extractSharedText(intent)
    }
}

private fun extractSharedText(intent: Intent?): String =
    if (intent?.action == Intent.ACTION_SEND) {
        intent.getStringExtra(Intent.EXTRA_TEXT).orEmpty()
    } else ""

/** 单条解析卡片的状态 */
sealed interface CardState {
    val url: String

    data class Loading(override val url: String) : CardState
    data class Success(
        override val url: String,
        val result: com.xvideo.downloader.parser.ParseResult,
        val download: DownloadUi? = null,
    ) : CardState
    data class Failed(override val url: String, val message: String) : CardState
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun MainScreen(
    sharedText: String,
    themeMode: ThemeMode,
    onThemeModeChange: (ThemeMode) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }

    var links by remember { mutableStateOf(listOf<String>()) }
    var input by remember { mutableStateOf("") }
    var cards by remember { mutableStateOf<List<CardState>>(emptyList()) }
    var parsing by remember { mutableStateOf(false) }
    var backendUrl by remember { mutableStateOf("") }
    var showSettings by remember { mutableStateOf(false) }
    var showHistory by remember { mutableStateOf(false) }
    var parsedHistory by remember { mutableStateOf(setOf<String>()) }
    var historyLoaded by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { backendUrl = readBackendUrl(context) }

    fun setCard(url: String, state: CardState) {
        cards = cards.toMutableList().also { list ->
            val idx = list.indexOfFirst { it.url == url }
            if (idx >= 0) list[idx] = state else list.add(state)
        }
    }

    suspend fun parseOne(url: String) {
        setCard(url, CardState.Loading(url))
        // 直接读 DataStore（有内存缓存）：剪贴板自动解析可能早于设置加载完成触发，
        // 用状态变量会读到空值而漏掉 cobalt 通道
        val backend = readBackendUrl(context).ifBlank { null }
        setCard(
            url,
            try {
                CardState.Success(url, TweetParser.parse(url, backend))
            } catch (e: Exception) {
                android.util.Log.e("XVD", "parse failed for $url", e)
                CardState.Failed(url, e.message ?: "解析失败")
            },
        )
    }

    fun startParse(urls: List<String>) {
        val targets = urls.filter { it.startsWith("http") }.distinct()
            .filter { u -> cards.none { it.url == u && it !is CardState.Failed } }
        if (targets.isEmpty()) return
        parsing = true
        scope.launch {
            targets.forEach { parseOne(it) }
            parsing = false
        }
    }

    fun addFromInput() {
        val found = extractUrls(input)
        if (found.isNotEmpty()) {
            links = (links + found).distinct()
            input = ""
        }
    }

    // 发起下载后写入历史记录（新记录排最前，最多保留 100 条）
    fun recordHistory(entry: HistoryEntry) {
        scope.launch { DownloadHistory.add(context, entry) }
    }

    // 剪贴板自动识别：发现未解析过的新 X 链接 → 直接自动解析。
    // 关键点：Android 10 起应用必须持有窗口焦点才能读剪贴板，ON_RESUME 时焦点往往还没到，
    // 所以挂双钩子——「窗口获得焦点」为主（可靠），ON_RESUME 为辅（部分机型可用）。
    // 另外：在 X 里点「复制链接」的瞬间系统不允许后台应用被唤醒，做不到全自动弹出；
    // 体验最优解是切回本应用的一瞬间自动识别并开始解析。
    fun checkClipboardForLinks() {
        // 关键：必须等解析历史加载完成再做去重判断，否则冷启动第一帧
        // 窗口焦点钩子先触发、历史还是空集合，去重必然失效
        if (!historyLoaded) return
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val text = cm.primaryClip?.getItemAt(0)?.text?.toString().orEmpty()
        val found = extractUrls(text).firstOrNull()
        if (found == null) return
        // 双重去重：本会话已加过 → 跳过；历史上自动解析过（含失败）→ 跳过。
        // 注意：这里必须直接读状态变量（即时生效）——rememberUpdatedState 要等重组
        // 才更新，在 LaunchedEffect 里同步调用会读到旧值，冷启动去重就会失效。
        if (links.none { it == found } && found !in parsedHistory) {
            links = (links + found).distinct()
            // 记入历史（成功或失败都记）：失败也记，避免每次开 app 都重试同一个死链接
            scope.launch {
                addParsedHistory(context, listOf(found))
                parsedHistory = readParsedHistory(context)
            }
            startParse(listOf(found))
            scope.launch {
                snackbarHostState.showSnackbar("已自动解析剪贴板里的 X 链接")
            }
        }
    }

    val lifecycleOwner = LocalLifecycleOwner.current
    val composeView = LocalView.current
    DisposableEffect(lifecycleOwner) {
        // 主钩子：窗口获得焦点（此时剪贴板必定可读）
        val focusListener = android.view.ViewTreeObserver.OnWindowFocusChangeListener { hasFocus ->
            if (hasFocus) checkClipboardForLinks()
        }
        composeView.viewTreeObserver.addOnWindowFocusChangeListener(focusListener)
        // 辅钩子：ON_RESUME
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) checkClipboardForLinks()
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            composeView.viewTreeObserver.removeOnWindowFocusChangeListener(focusListener)
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    // 历史加载完成后再主动补查一次剪贴板：焦点/ON_RESUME 钩子可能在加载完成前
    // 就触发过并被上面的门槛拦下，不补查会导致这次粘贴永远不被识别
    LaunchedEffect(Unit) {
        parsedHistory = readParsedHistory(context)
        historyLoaded = true
        checkClipboardForLinks()
    }

    // 分享进入（冷启动或已运行时 onNewIntent 更新 sharedText）：加入链接并自动解析
    LaunchedEffect(sharedText) {
        val found = extractUrls(sharedText)
        if (found.isNotEmpty()) {
            links = (links + found).distinct()
            startParse(found)
        }
    }

    // 下载历史页
    if (showHistory) {
        HistoryScreen(onBack = { showHistory = false })
        return
    }

    // 下载进度轮询
    LaunchedEffect(Unit) {
        while (isActive) {
            delay(600)
            var changed = false
            val updated = cards.map { c ->
                if (c is CardState.Success && c.download?.status is DlStatus.Running) {
                    val st = VideoDownloader.queryStatus(context, c.download!!.ids)
                    if (st != c.download.status) {
                        changed = true
                        c.copy(download = c.download.copy(status = st))
                    } else c
                } else c
            }
            if (changed) cards = updated
        }
    }

    if (showSettings) {
        // 注意：不能用这里新起的 rememberCoroutineScope——对话框关闭即被取消，写入会丢失
        var text by remember { mutableStateOf(backendUrl) }
        AlertDialog(
            onDismissRequest = { showSettings = false },
            title = { Text("解析设置") },
            text = {
                Column {
                    OutlinedTextField(
                        value = text,
                        onValueChange = { text = it },
                        singleLine = true,
                        label = { Text("cobalt 后端地址") },
                        placeholder = { Text("https://your-cobalt.example.com") },
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(
                        "cobalt 第四通道已内置公共实例，默认启用。" +
                            "这里可额外填一个自建或社区实例（见 instances.cobalt.best）" +
                            "叠加竞争，留空则只用内置。视频链接会发给该服务，请只用可信实例。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    backendUrl = text.trim()
                    showSettings = false
                    scope.launch { writeBackendUrl(context, backendUrl) }
                }) { Text("保存") }
            },
            dismissButton = {
                TextButton(onClick = { showSettings = false }) { Text("取消") }
            },
        )
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            Row(
                Modifier
                    .fillMaxWidth()
                    .statusBarsPadding()
                    .padding(start = 20.dp, end = 8.dp, top = 8.dp, bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    "下载",
                    style = MaterialTheme.typography.headlineMedium,
                    fontWeight = FontWeight.Bold,
                )
                Spacer(Modifier.weight(1f))
                // 下载历史：查看之前发起的下载任务
                IconButton(onClick = { showHistory = true }) {
                    Icon(Icons.Filled.History, contentDescription = "下载历史")
                }
                // 设置：cobalt 自定义后端（第四解析通道）
                IconButton(onClick = { showSettings = true }) {
                    Icon(Icons.Filled.Settings, contentDescription = "设置")
                }
                // 主题循环切换：跟随系统 → 浅色 → 深色
                IconButton(onClick = { onThemeModeChange(themeMode.next()) }) {
                    Icon(
                        when (themeMode) {
                            ThemeMode.SYSTEM -> Icons.Filled.BrightnessAuto
                            ThemeMode.LIGHT -> Icons.Filled.LightMode
                            ThemeMode.DARK -> Icons.Filled.DarkMode
                        },
                        contentDescription = "切换主题",
                    )
                }
            }
        },
        bottomBar = {},
    ) { innerPadding ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .imePadding()
                .padding(horizontal = 16.dp),
        ) {
            // 已添加的链接 chips
            if (links.isNotEmpty()) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                    modifier = Modifier.padding(bottom = 8.dp),
                ) {
                    links.forEach { url ->
                        Surface(
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        ) {
                            Row(
                                Modifier.padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Icon(
                                    Icons.Filled.Link,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(14.dp),
                                )
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    urlLabel(url),
                                    style = MaterialTheme.typography.labelMedium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.widthIn(max = 200.dp),
                                )
                                IconButton(
                                    onClick = { links = links - url },
                                    modifier = Modifier.size(30.dp),
                                ) {
                                    Icon(
                                        Icons.Filled.Close,
                                        contentDescription = "移除",
                                        modifier = Modifier.size(14.dp),
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // 内容区：空状态或解析卡片列表（占据剩余空间，输入/解析按钮固定在底部）
            if (links.isEmpty() && cards.isEmpty()) {
                EmptyState(Modifier.weight(1f))
            } else {
                Spacer(Modifier.height(12.dp))
                LazyColumn(
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.weight(1f),
                ) {
                    items(cards, key = { it.url }) { card ->
                        when (card) {
                            is CardState.Loading -> Card(
                                shape = RoundedCornerShape(22.dp),
                                colors = CardDefaults.cardColors(
                                    containerColor = MaterialTheme.colorScheme.surfaceContainerLowest
                                ),
                            ) {
                                Row(
                                    Modifier.padding(16.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    CircularProgressIndicator(
                                        Modifier.size(20.dp),
                                        strokeWidth = 2.5.dp,
                                    )
                                    Spacer(Modifier.width(12.dp))
                                    Text(
                                        "解析中 · ${urlLabel(card.url)}",
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                            is CardState.Failed -> Card(
                                shape = RoundedCornerShape(22.dp),
                                colors = CardDefaults.cardColors(
                                    containerColor = MaterialTheme.colorScheme.surfaceContainerLowest
                                ),
                            ) {
                                Row(
                                    Modifier.padding(14.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Box(
                                        Modifier
                                            .size(38.dp)
                                            .clip(CircleShape)
                                            .background(MaterialTheme.colorScheme.errorContainer),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Icon(
                                            Icons.Filled.ErrorOutline,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.onErrorContainer,
                                            modifier = Modifier.size(20.dp),
                                        )
                                    }
                                    Spacer(Modifier.width(12.dp))
                                    Column(Modifier.weight(1f)) {
                                        Text(
                                            "解析失败",
                                            style = MaterialTheme.typography.titleSmall,
                                            fontWeight = FontWeight.Medium,
                                        )
                                        Text(
                                            shortReason(card.message),
                                            style = MaterialTheme.typography.labelMedium,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                    Spacer(Modifier.width(8.dp))
                                    FilledTonalButton(
                                        onClick = { scope.launch { parseOne(card.url) } },
                                    ) { Text("重试") }
                                }
                            }
                            is CardState.Success -> VideoCard(
                                result = card.result,
                                download = card.download,
                                onDownload = { variant ->
                                    val tweetId =
                                        TweetParser.extractTweetId(card.url) ?: "video"
                                    val id = VideoDownloader.download(context, tweetId, variant)
                                    recordHistory(
                                        HistoryEntry(
                                            ids = listOf(id),
                                            title = urlLabel(card.url),
                                            quality = variant.quality,
                                            time = System.currentTimeMillis(),
                                            location = "Movies/XVideoDownloader",
                                            kind = "video",
                                            mediaUrl = variant.url,
                                            thumbUrl = card.result.posterUrl.orEmpty(),
                                            files = listOf(
                                                HistoryFile(
                                                    VideoDownloader.videoFileName(tweetId, variant.quality),
                                                    "Movies/XVideoDownloader",
                                                )
                                            ),
                                        )
                                    )
                                    setCard(
                                        card.url,
                                        card.copy(
                                            download = DownloadUi(
                                                id, variant.quality, DlStatus.Running(0),
                                                location = "Movies/XVideoDownloader",
                                            )
                                        ),
                                    )
                                },
                                onDownloadEverything = { variant ->
                                    // 混合推文一键下载全部：选中画质视频 + 全部图片，聚合进度
                                    val tweetId =
                                        TweetParser.extractTweetId(card.url) ?: "media"
                                    val videoId =
                                        VideoDownloader.download(context, tweetId, variant)
                                    val photoIds = VideoDownloader.downloadPhotos(
                                        context, tweetId,
                                        card.result.photos.mapIndexed { i, p -> i to p },
                                    )
                                    recordHistory(
                                        HistoryEntry(
                                            ids = listOf(videoId) + photoIds,
                                            title = urlLabel(card.url),
                                            quality = "${variant.quality} + 图片",
                                            time = System.currentTimeMillis(),
                                            location = "Movies 与 Pictures/XVideoDownloader",
                                            kind = "mixed",
                                            mediaUrl = variant.url,
                                            thumbUrl = card.result.posterUrl
                                                ?: card.result.photos.firstOrNull()?.url.orEmpty(),
                                            files = listOf(
                                                HistoryFile(
                                                    VideoDownloader.videoFileName(tweetId, variant.quality),
                                                    "Movies/XVideoDownloader",
                                                )
                                            ) + card.result.photos.mapIndexed { i, p ->
                                                HistoryFile(
                                                    VideoDownloader.photoFileName(tweetId, i, p.url),
                                                    "Pictures/XVideoDownloader",
                                                )
                                            },
                                        )
                                    )
                                    setCard(
                                        card.url,
                                        card.copy(
                                            download = DownloadUi(
                                                listOf(videoId) + photoIds,
                                                "全部", DlStatus.Running(0),
                                                location = "Movies 与 Pictures/XVideoDownloader",
                                            )
                                        ),
                                    )
                                },
                                onDownloadPhoto = { photo, index ->
                                    val tweetId =
                                        TweetParser.extractTweetId(card.url) ?: "photo"
                                    val id = VideoDownloader.downloadPhoto(
                                        context, tweetId, index, photo
                                    )
                                    recordHistory(
                                        HistoryEntry(
                                            ids = listOf(id),
                                            title = urlLabel(card.url),
                                            quality = "原图 · 第 ${index + 1} 张",
                                            time = System.currentTimeMillis(),
                                            location = "Pictures/XVideoDownloader",
                                            kind = "photo",
                                            mediaUrl = photo.url,
                                            thumbUrl = photo.url,
                                            files = listOf(
                                                HistoryFile(
                                                    VideoDownloader.photoFileName(tweetId, index, photo.url),
                                                    "Pictures/XVideoDownloader",
                                                )
                                            ),
                                        )
                                    )
                                    setCard(
                                        card.url,
                                        card.copy(
                                            download = DownloadUi(
                                                id, "原图", DlStatus.Running(0),
                                                location = "Pictures/XVideoDownloader",
                                            )
                                        ),
                                    )
                                },
                                onDownloadAllPhotos = {
                                    val photos = card.result.photos
                                    if (photos.isNotEmpty()) {
                                        val tweetId =
                                            TweetParser.extractTweetId(card.url) ?: "photo"
                                        val ids = VideoDownloader.downloadPhotos(
                                            context, tweetId,
                                            photos.mapIndexed { i, p -> i to p },
                                        )
                                        recordHistory(
                                            HistoryEntry(
                                                ids = ids,
                                                title = urlLabel(card.url),
                                                quality = "全部图片 ${photos.size} 张",
                                                time = System.currentTimeMillis(),
                                                location = "Pictures/XVideoDownloader",
                                                kind = "photo",
                                                mediaUrl = photos.first().url,
                                                thumbUrl = photos.first().url,
                                                files = photos.mapIndexed { i, p ->
                                                    HistoryFile(
                                                        VideoDownloader.photoFileName(tweetId, i, p.url),
                                                        "Pictures/XVideoDownloader",
                                                    )
                                                },
                                            )
                                        )
                                        setCard(
                                            card.url,
                                            card.copy(
                                                download = DownloadUi(
                                                    ids, "全部图片 ${photos.size} 张",
                                                    DlStatus.Running(0),
                                                    location = "Pictures/XVideoDownloader",
                                                )
                                            ),
                                        )
                                    }
                                },
                            )
                        }
                    }
                }
            }

            // 输入行（固定在屏幕底部，拇指易触达）
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = input,
                    onValueChange = { input = it },
                    singleLine = true,
                    shape = RoundedCornerShape(24.dp),
                    placeholder = {
                        Text(
                            if (links.isEmpty()) "粘贴 X 链接，可一次多条"
                            else "继续粘贴添加",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { addFromInput() }),
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(8.dp))
                FilledTonalIconButton(onClick = { addFromInput() }) {
                    Icon(Icons.Filled.Add, contentDescription = "添加")
                }
            }

            // 解析按钮（最底部，单手点击舒适）
            Button(
                onClick = { startParse(links) },
                enabled = !parsing && links.isNotEmpty(),
                shape = CircleShape,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 10.dp)
                    .height(48.dp),
            ) {
                Text(
                    when {
                        parsing -> "解析中…"
                        links.isEmpty() -> "粘贴链接后解析"
                        else -> "解析 ${links.size} 条链接"
                    }
                )
            }
        }
    }
}

@Composable
private fun EmptyState(modifier: Modifier = Modifier) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Box(
            Modifier
                .size(96.dp)
                .clip(BlobShape)
                .background(MaterialTheme.colorScheme.primaryContainer),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                Icons.Filled.PlayArrow,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onPrimaryContainer,
                modifier = Modifier.size(44.dp),
            )
        }
        Spacer(Modifier.height(20.dp))
        Text(
            "粘贴链接，开始下载",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
        )
        Spacer(Modifier.height(8.dp))
        Text(
            "支持 X / Twitter 的视频、动图与图片\n一次可粘贴多条，自动去重",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(16.dp))
        Surface(
            shape = CircleShape,
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
        ) {
            Text(
                "从 X App 点「分享」也能直接发到这里",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
            )
        }
    }
}

private fun ThemeMode.next(): ThemeMode =
    ThemeMode.entries[(ordinal + 1) % ThemeMode.entries.size]

private val URL_REGEX = Regex("https?://\\S+")

fun extractUrls(text: String): List<String> =
    URL_REGEX.findAll(text)
        .map { it.value.trimEnd(',', '，', ')', '）', '"', '\'') }
        .filter { it.contains("x.com") || it.contains("twitter.com") || it.contains("t.co") }
        .toList()
        .distinct()

private fun urlLabel(url: String): String {
    val m = Regex("(?:x|twitter)\\.com/([^/]+)/status", RegexOption.IGNORE_CASE).find(url)
    return if (m != null) "${m.groupValues[1]} 的视频" else url.take(24)
}

/** 面向人的失败原因：技术细节不进 UI */
private fun shortReason(message: String): String =
    if (message.contains("syndication") || message.contains("fxtwitter") ||
        message.contains("vxtwitter") || message.length > 24
    ) {
        "内容可能需要登录，或已被删除"
    } else {
        message
    }
