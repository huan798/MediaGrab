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
import androidx.compose.material.icons.filled.LightMode
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.PlayArrow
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
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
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
import com.xvideo.downloader.download.DownloadUi
import com.xvideo.downloader.download.VideoDownloader
import com.xvideo.downloader.parser.TweetParser
import com.xvideo.downloader.ui.BlobShape
import com.xvideo.downloader.ui.VideoCard
import com.xvideo.downloader.ui.theme.AppTheme
import com.xvideo.downloader.ui.theme.ThemeMode
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

private val Context.dataStore by preferencesDataStore(name = "settings")
private val KEY_THEME = stringPreferencesKey("theme_mode")

private suspend fun readThemeMode(context: Context): ThemeMode =
    context.dataStore.data.first()[KEY_THEME]
        ?.let { runCatching { ThemeMode.valueOf(it) }.getOrNull() }
        ?: ThemeMode.SYSTEM

private suspend fun writeThemeMode(context: Context, mode: ThemeMode) {
    context.dataStore.edit { it[KEY_THEME] = mode.name }
}

class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // 从其他 App「分享」链接进来时，预填链接
        val sharedText = if (intent?.action == Intent.ACTION_SEND) {
            intent.getStringExtra(Intent.EXTRA_TEXT).orEmpty()
        } else ""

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
                    initialUrls = extractUrls(sharedText),
                    themeMode = themeMode,
                    onThemeModeChange = { mode ->
                        themeMode = mode
                        persistScope.launch { writeThemeMode(activityContext, mode) }
                    },
                )
            }
        }
    }
}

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
    initialUrls: List<String>,
    themeMode: ThemeMode,
    onThemeModeChange: (ThemeMode) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }

    var links by remember { mutableStateOf(initialUrls.distinct()) }
    var input by remember { mutableStateOf("") }
    var cards by remember { mutableStateOf<List<CardState>>(emptyList()) }
    var parsing by remember { mutableStateOf(false) }
    var clipboardUrl by remember { mutableStateOf<String?>(null) }

    // 供生命周期观察器读取最新状态
    val currentClipboardUrl by rememberUpdatedState(clipboardUrl)
    val currentLinks by rememberUpdatedState(links)

    fun setCard(url: String, state: CardState) {
        cards = cards.toMutableList().also { list ->
            val idx = list.indexOfFirst { it.url == url }
            if (idx >= 0) list[idx] = state else list.add(state)
        }
    }

    suspend fun parseOne(url: String) {
        setCard(url, CardState.Loading(url))
        setCard(
            url,
            try {
                CardState.Success(url, TweetParser.parse(url))
            } catch (e: Exception) {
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

    // 剪贴板自动识别：回到前台时读一次，发现 X 链接就弹提示条（Android 10+ 前台读取合法）
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                val text = cm.primaryClip?.getItemAt(0)?.text?.toString().orEmpty()
                val found = extractUrls(text).firstOrNull()
                if (found == null) {
                    clipboardUrl = null
                } else if (found != currentClipboardUrl && currentLinks.none { it == found }) {
                    clipboardUrl = found
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    // 下载进度轮询
    LaunchedEffect(Unit) {
        while (isActive) {
            delay(600)
            var changed = false
            val updated = cards.map { c ->
                if (c is CardState.Success && c.download?.status is DlStatus.Running) {
                    val st = VideoDownloader.queryStatus(context, c.download!!.id)
                    if (st != c.download.status) {
                        changed = true
                        c.copy(download = c.download.copy(status = st))
                    } else c
                } else c
            }
            if (changed) cards = updated
        }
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
        bottomBar = {
            clipboardUrl?.let { url ->
                Surface(
                    color = MaterialTheme.colorScheme.inverseSurface,
                    contentColor = MaterialTheme.colorScheme.inverseOnSurface,
                    shape = RoundedCornerShape(16.dp),
                    shadowElevation = 6.dp,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                ) {
                    Row(
                        Modifier.padding(horizontal = 14.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(Icons.Filled.Link, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(10.dp))
                        Text(
                            "发现 X 链接",
                            style = MaterialTheme.typography.bodyMedium,
                            maxLines = 1,
                            modifier = Modifier.weight(1f),
                        )
                        TextButton(
                            onClick = {
                                clipboardUrl = null
                                links = (links + url).distinct()
                                startParse(listOf(url))
                            },
                            colors = ButtonDefaults.textButtonColors(
                                contentColor = MaterialTheme.colorScheme.inversePrimary,
                            ),
                        ) { Text("立即解析") }
                        TextButton(
                            onClick = { clipboardUrl = null },
                            colors = ButtonDefaults.textButtonColors(
                                contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                            ),
                        ) { Text("忽略") }
                    }
                }
            }
        },
    ) { innerPadding ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(innerPadding)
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

            // 输入行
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

            // 解析按钮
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
                                    setCard(
                                        card.url,
                                        card.copy(
                                            download = DownloadUi(id, variant.quality, DlStatus.Running(0))
                                        ),
                                    )
                                },
                            )
                        }
                    }
                }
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
            "支持 X / Twitter 的分享链接\n一次可粘贴多条，自动去重",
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
