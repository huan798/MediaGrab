package com.mediagrab.downloader

import android.Manifest
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccessibilityNew
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.BatteryStd
import androidx.compose.material.icons.filled.BrightnessAuto
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.DarkMode
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.LightMode
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.mediagrab.downloader.download.DlStatus
import com.mediagrab.downloader.download.DownloadHistory
import com.mediagrab.downloader.download.DownloadUi
import com.mediagrab.downloader.download.HistoryEntry
import com.mediagrab.downloader.download.HistoryFile
import com.mediagrab.downloader.download.VideoDownloader
import com.mediagrab.downloader.parser.AcFunParser
import com.mediagrab.downloader.parser.BilibiliParser
import com.mediagrab.downloader.parser.DouyinParser
import com.mediagrab.downloader.parser.HaokanParser
import com.mediagrab.downloader.parser.KuaishouParser
import com.mediagrab.downloader.parser.PinterestParser
import com.mediagrab.downloader.parser.PipigxParser
import com.mediagrab.downloader.parser.PipixParser
import com.mediagrab.downloader.parser.PixivParser
import com.mediagrab.downloader.parser.ToutiaoParser
import com.mediagrab.downloader.parser.TweetParser
import com.mediagrab.downloader.parser.VideoVariant
import com.mediagrab.downloader.parser.WeiboParser
import com.mediagrab.downloader.parser.WeishiParser
import com.mediagrab.downloader.parser.XhsParser
import com.mediagrab.downloader.parser.ZuiyouParser
import com.mediagrab.downloader.service.CopyDetectService
import com.mediagrab.downloader.service.QuickNotify
import com.mediagrab.downloader.ui.BlobShape
import com.mediagrab.downloader.ui.GithubMark
import com.mediagrab.downloader.ui.HistoryScreen
import com.mediagrab.downloader.ui.StarPromptDialog
import com.mediagrab.downloader.ui.StarPromptStore
import com.mediagrab.downloader.ui.StarSettingsEntry
import com.mediagrab.downloader.ui.VideoCard
import com.mediagrab.downloader.ui.openGitHubRepo
import com.mediagrab.downloader.ui.pressScale
import com.mediagrab.downloader.ui.theme.AppTheme
import com.mediagrab.downloader.ui.theme.ThemeMode
import com.mediagrab.downloader.util.jumpAutostart
import com.mediagrab.downloader.util.jumpBattery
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

/** 悬浮提醒条/磁贴跳转进来：本次前台没发现链接时给出明确提示（单次标记） */
private var pendingFromCopy = false

class MainActivity : ComponentActivity() {

    // 分享进来的文本。launchMode=singleTask 时实例复用，后续分享经 onNewIntent 更新此状态，
    // 界面通过 LaunchedEffect(sharedText) 响应（不再像旧实现那样每次分享都新建任务）
    private val sharedTextState = mutableStateOf("")

    private val notifPermLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        sharedTextState.value = extractSharedText(intent)
        if (intent?.getBooleanExtra("from_copy", false) == true) pendingFromCopy = true

        // Android 13+ 通知运行时权限（识别态横幅通知需要）
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
            != PackageManager.PERMISSION_GRANTED
        ) {
            notifPermLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }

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
        if (intent.getBooleanExtra("from_copy", false)) pendingFromCopy = true
    }
}

private fun extractSharedText(intent: Intent?): String =
    if (intent?.action == Intent.ACTION_SEND) {
        intent.getStringExtra(Intent.EXTRA_TEXT).orEmpty()
    } else ""

/** 跳转本应用「识别到链接」通知通道设置页：MIUI 需手动开启「悬浮通知」才有横幅弹出 */
private fun openHitChannelSettings(context: Context) {
    runCatching {
        context.startActivity(
            Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
                .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                .putExtra(Settings.EXTRA_CHANNEL_ID, QuickNotify.CHANNEL_HIT_ID)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    }.onFailure {
        // 老系统不支持通道级跳转：退回应用通知设置
        context.startActivity(
            Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    }
}

/**
 * 设置面板：快捷下载入口。
 * - 复制链接自动提醒：无障碍服务监听抖音/X 的复制提示 → 悬浮提醒 + 横幅通知 → 点击跳回自动解析
 *   （Android 10 起后台读剪贴板被系统禁止，无障碍是被系统认可的正规路径之一）
 * - 后台保活 / 横幅通知：MIUI 相关开关引导
 * - 快捷设置磁贴：兜底入口，点击跳回本应用自动读剪贴板
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SettingsSheet(
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    var accessibilityOn by remember { mutableStateOf(CopyDetectService.systemEnabled(context)) }
    // 从系统设置页返回时刷新授权状态
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val obs = LifecycleEventObserver { _, e ->
            if (e == Lifecycle.Event.ON_RESUME) {
                accessibilityOn = CopyDetectService.systemEnabled(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(obs)
        onDispose { lifecycleOwner.lifecycle.removeObserver(obs) }
    }

    ModalBottomSheet(onDismissRequest = onDismiss) {
        val versionName = remember {
            runCatching {
                context.packageManager.getPackageInfo(context.packageName, 0).versionName
            }.getOrNull().orEmpty().ifBlank { "1.6.0" }
        }
        Column(
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp),
        ) {
            Text(
                "设置",
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold,
            )
            Spacer(Modifier.height(4.dp))
            Text(
                "快捷下载入口与关于",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(20.dp))

            SectionLabel("快捷下载")
            Spacer(Modifier.height(8.dp))
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
            ) {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                ) {
                    // ① 复制链接自动提醒（无障碍）
                    SettingRow(
                        icon = Icons.Filled.AccessibilityNew,
                        title = "复制链接自动提醒",
                        desc = "在抖音/X 里复制链接后弹出悬浮提醒并弹出通知，点一下自动解析。仅监听复制提示，不读取其他内容。注意：重装应用后需重新开启。",
                        status = if (accessibilityOn) "已开启" else "未开启",
                        enabled = accessibilityOn,
                    )
                    Spacer(Modifier.height(10.dp))
                    ActionButton("去开启无障碍服务", primary = true) {
                        context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                    }

                    HorizontalDivider(
                        Modifier.padding(vertical = 14.dp),
                        color = MaterialTheme.colorScheme.outlineVariant,
                    )

                    // ② 后台保活（省电策略 + 自启动）：进程被杀后无障碍服务会失效
                    SettingRow(
                        icon = Icons.Filled.BatteryStd,
                        title = "后台保活（省电策略 + 自启动）",
                        desc = "国产 ROM（小米/华为/OPPO/vivo 等）默认限制后台运行会杀进程，导致无障碍服务失效（悬浮条不再弹出）。请在省电策略里设为「无限制」，并打开「自启动」。",
                        status = "建议设置",
                        enabled = true,
                    )
                    Spacer(Modifier.height(10.dp))
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        ActionButton("去设置省电策略") { jumpBattery(context) }
                        ActionButton("去开启自启动") { jumpAutostart(context) }
                    }

                    HorizontalDivider(
                        Modifier.padding(vertical = 14.dp),
                        color = MaterialTheme.colorScheme.outlineVariant,
                    )

                    // ③ 横幅弹出通知：MIUI 的「悬浮通知」默认关闭，需手动开启
                    SettingRow(
                        icon = Icons.Filled.Notifications,
                        title = "横幅弹出通知",
                        desc = "识别到链接时从顶部弹横幅提醒。MIUI 默认关闭横幅弹出，需在通知分类里开启「悬浮通知」。",
                        status = "需手动开启",
                        enabled = true,
                    )
                    Spacer(Modifier.height(10.dp))
                    ActionButton("去开启横幅通知") { openHitChannelSettings(context) }

                    HorizontalDivider(
                        Modifier.padding(vertical = 14.dp),
                        color = MaterialTheme.colorScheme.outlineVariant,
                    )

                    // ④ 快捷设置磁贴（说明性条目）
                    SettingRow(
                        icon = Icons.Filled.GridView,
                        title = "快捷设置磁贴",
                        desc = "下拉快捷设置面板 → 编辑 → 添加「视频下载」磁贴，点击即解析剪贴板链接。",
                        status = "无需授权",
                        enabled = true,
                    )
                }
            }

            Spacer(Modifier.height(20.dp))
            SectionLabel("关于与支持")
            Spacer(Modifier.height(8.dp))
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
            ) {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                ) {
                    // GitHub Star 手动入口
                    StarSettingsEntry(onOpenRepo = { openGitHubRepo(context) })
                }
            }

            Spacer(Modifier.height(20.dp))
            Text(
                "MediaGrab v$versionName · 开源在 GitHub",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

/** 设置面板分组标签：小号全大写感 + 加宽字距 */
@Composable
private fun SectionLabel(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.labelLarge,
        letterSpacing = 1.sp,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

/** 设置面板里的一行：36dp tonal 图标容器 + 标题/说明 + 右侧状态 pill */
@Composable
private fun SettingRow(
    icon: ImageVector,
    title: String,
    desc: String,
    status: String,
    enabled: Boolean,
) {
    Row(
        Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.Top,
    ) {
        Box(
            Modifier
                .size(36.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(MaterialTheme.colorScheme.primaryContainer),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                icon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onPrimaryContainer,
                modifier = Modifier.size(20.dp),
            )
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                title,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Medium,
            )
            Text(
                desc,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(Modifier.width(10.dp))
        Surface(
            shape = RoundedCornerShape(999.dp),
            color = if (enabled) MaterialTheme.colorScheme.primaryContainer
            else MaterialTheme.colorScheme.surfaceContainerHigh,
        ) {
            Text(
                status,
                style = MaterialTheme.typography.labelMedium,
                color = if (enabled) MaterialTheme.colorScheme.onPrimaryContainer
                else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
            )
        }
    }
}

/** 设置面板里的引导按钮：pill 圆角；[primary] 为 true 时用品牌主色填充强调 */
@Composable
private fun ActionButton(
    text: String,
    primary: Boolean = false,
    onClick: () -> Unit,
) {
    if (primary) {
        Button(onClick = onClick, shape = CircleShape) { Text(text) }
    } else {
        FilledTonalButton(onClick = onClick, shape = CircleShape) { Text(text) }
    }
}

/** 顶栏图标按钮：带按压微缩反馈 */
@Composable
private fun TopBarAction(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
) {
    val interactionSource = remember { MutableInteractionSource() }
    IconButton(
        onClick = onClick,
        interactionSource = interactionSource,
        modifier = Modifier.pressScale(interactionSource),
    ) {
        Icon(icon, contentDescription = contentDescription)
    }
}

/** 单条解析卡片的状态 */
sealed interface CardState {
    val url: String

    data class Loading(override val url: String) : CardState
    data class Success(
        override val url: String,
        val result: com.mediagrab.downloader.parser.ParseResult,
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
    var showHistory by remember { mutableStateOf(false) }
    var showSettings by remember { mutableStateOf(false) }
    var showStarPrompt by remember { mutableStateOf(false) }
    var parsedHistory by remember { mutableStateOf(setOf<String>()) }
    var historyLoaded by remember { mutableStateOf(false) }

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
                // 按平台分流：抖音/B站/小红书走各自解析器（WebView 类解析内部自动排队），其余走 X 多通道并行
                val result = when {
                    DouyinParser.isDouyinLink(url) -> DouyinParser.parse(context, url)
                    BilibiliParser.isBilibiliLink(url) -> BilibiliParser.parse(context, url)
                    XhsParser.isXhsLink(url) -> XhsParser.parse(context, url)
                    PinterestParser.isPinterestLink(url) -> PinterestParser.parse(context, url)
                    KuaishouParser.isKuaishouLink(url) -> KuaishouParser.parse(context, url)
                    WeiboParser.isWeiboLink(url) -> WeiboParser.parse(context, url)
                    AcFunParser.isAcFunLink(url) -> AcFunParser.parse(context, url)
                    ToutiaoParser.isToutiaoLink(url) -> ToutiaoParser.parse(context, url)
                    HaokanParser.isHaokanLink(url) -> HaokanParser.parse(context, url)
                    ZuiyouParser.isZuiyouLink(url) -> ZuiyouParser.parse(context, url)
                    PipixParser.isPipixLink(url) -> PipixParser.parse(context, url)
                    PipigxParser.isPipigxLink(url) -> PipigxParser.parse(context, url)
                    WeishiParser.isWeishiLink(url) -> WeishiParser.parse(context, url)
                    PixivParser.isPixivLink(url) -> PixivParser.parse(context, url)
                    else -> TweetParser.parse(url, backend)
                }
                CardState.Success(url, result)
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
            // 多条链接并行解析；抖音解析内部有 Mutex 自动排队（WebView 一次只能跑一个）
            targets.map { url -> launch { parseOne(url) } }.forEach { it.join() }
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

    // 对一张解析成功的卡片发起下载：视频用给定画质（默认最高），图片全部下载原图。
    // 单视频卡 → 只下视频；纯图片卡 → 全部图片；混合卡 → 视频 + 全部图片
    fun downloadCard(card: CardState.Success, variant: VideoVariant? = null) {
        val result = card.result
        val hasVideo = result.variants.isNotEmpty()
        val photos = result.photos
        if (!hasVideo && photos.isEmpty()) return
        // 平台感知：平台前缀文件名 + 各平台 CDN 专用请求头，同一保存目录
        val platform = platformOf(card.url)
        val mediaId = result.mediaId ?: fallbackMediaId(card.url)
        // 每个视频组取最高画质；多视频且未指定画质时全部下载（图集动图一键全下）
        val groupBest = result.variants.groupBy { it.group }
            .map { (_, vs) -> vs.maxByOrNull { it.bitrate }!! }
            .sortedBy { it.group }
        val downloadVariants = when {
            !hasVideo -> emptyList()
            variant != null -> listOf(variant)
            groupBest.size > 1 -> groupBest
            else -> listOf(groupBest.first())
        }
        val v = downloadVariants.firstOrNull()
        val ids = mutableListOf<Long>()
        val files = mutableListOf<HistoryFile>()
        for (dv in downloadVariants) {
            ids += VideoDownloader.downloadIds(context, mediaId, dv, platform = platform, title = result.title)
            files += HistoryFile(
                VideoDownloader.videoFileName(result.title, mediaId, dv.quality, platform),
                "Movies/MediaGrab",
            )
        }
        if (photos.isNotEmpty()) {
            ids += VideoDownloader.downloadPhotos(
                context, mediaId, photos.mapIndexed { i, p -> i to p },
                platform = platform, title = result.title,
            )
            files += photos.mapIndexed { i, p ->
                HistoryFile(
                    VideoDownloader.photoFileName(result.title, mediaId, i, p.url, platform),
                    "Pictures/MediaGrab",
                )
            }
        }
        val quality = when {
            downloadVariants.size > 1 -> "${downloadVariants.size} 个视频"
            v != null && photos.isNotEmpty() -> "${v.quality} + 图片"
            v != null -> v.quality
            else -> "全部图片 ${photos.size} 张"
        }
        val location = when {
            v != null && photos.isNotEmpty() -> "Movies 与 Pictures/MediaGrab"
            v != null -> "Movies/MediaGrab"
            else -> "Pictures/MediaGrab"
        }
        val kind = if (v != null && photos.isNotEmpty()) "mixed"
        else if (v != null) "video" else "photo"
        recordHistory(
            HistoryEntry(
                ids = ids, title = result.title.take(40), quality = quality,
                time = System.currentTimeMillis(), location = location, kind = kind,
                mediaUrl = v?.url ?: photos.first().url,
                thumbUrl = result.videoCovers.firstOrNull { it.isNotBlank() }
                    ?: result.posterUrl ?: photos.firstOrNull()?.url.orEmpty(),
                files = files,
            ),
        )
        setCard(
            card.url,
            card.copy(download = DownloadUi(ids, quality, DlStatus.Running(0), location)),
        )
    }

    // 一键下载所有解析成功的卡片（正在下载中的跳过）
    fun downloadAll() {
        val targets = cards.filterIsInstance<CardState.Success>()
            .filter { it.download?.status !is DlStatus.Running }
        if (targets.isEmpty()) return
        targets.forEach { downloadCard(it) }
        scope.launch { snackbarHostState.showSnackbar("已开始下载 ${targets.size} 条解析结果") }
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
        if (found == null) {
            // 从悬浮提醒条/磁贴跳转进来但剪贴板里没有链接：给明确反馈
            if (pendingFromCopy) {
                pendingFromCopy = false
                scope.launch { snackbarHostState.showSnackbar("剪贴板中没有可下载的链接") }
            }
            return
        }
        pendingFromCopy = false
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
                snackbarHostState.showSnackbar("已自动解析剪贴板里的链接")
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
            if (event == Lifecycle.Event.ON_RESUME) {
                // 从「识别到链接」通知/悬浮条点进 app 后：通知恢复默认态
                if (QuickNotify.showingDetected) QuickNotify.cancel(context)
                checkClipboardForLinks()
            }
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

    // 设置面板（快捷下载入口）
    if (showSettings) {
        SettingsSheet(
            onDismiss = { showSettings = false },
        )
    }

    // GitHub Star 弹窗（下载成功第 3 次首弹，之后按次数/时间节流）
    if (showStarPrompt) {
        StarPromptDialog(
            onDismiss = { showStarPrompt = false },
            onOpenRepo = {
                openGitHubRepo(context)
                showStarPrompt = false
            },
            onNeverShowAgain = {
                StarPromptStore.dismissForever(context)
                showStarPrompt = false
            },
        )
    }

    // 下载进度轮询
    LaunchedEffect(Unit) {
        while (isActive) {
            delay(600)
            var changed = false
            var justDone = false
            val updated = cards.map { c ->
                if (c is CardState.Success && c.download?.status is DlStatus.Running) {
                    val st = VideoDownloader.queryStatus(context, c.download!!.ids)
                    if (st != c.download.status) {
                        changed = true
                        if (st is DlStatus.Done) justDone = true
                        c.copy(download = c.download.copy(status = st))
                    } else c
                } else c
            }
            if (changed) cards = updated
            if (justDone && StarPromptStore.onDownloadSucceeded(context)) showStarPrompt = true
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
                    "MediaGrab",
                    style = MaterialTheme.typography.headlineMedium,
                    fontWeight = FontWeight.Bold,
                )
                Spacer(Modifier.weight(1f))
                // 顶栏图标顺序（左→右）：GitHub、主题切换、历史、设置
                // GitHub 仓库：开源地址与 Star 入口
                TopBarAction(GithubMark, "GitHub") { openGitHubRepo(context) }
                // 主题循环切换：跟随系统 → 浅色 → 深色
                TopBarAction(
                    icon = when (themeMode) {
                        ThemeMode.SYSTEM -> Icons.Filled.BrightnessAuto
                        ThemeMode.LIGHT -> Icons.Filled.LightMode
                        ThemeMode.DARK -> Icons.Filled.DarkMode
                    },
                    contentDescription = "切换主题",
                ) { onThemeModeChange(themeMode.next()) }
                // 下载历史：查看之前发起的下载任务
                TopBarAction(Icons.Filled.History, "下载历史") { showHistory = true }
                // 设置：快捷下载入口（复制提醒无障碍/后台保活/横幅通知/磁贴）
                TopBarAction(Icons.Filled.Settings, "设置") { showSettings = true }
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
                                    // 单视频下载：复用统一下载逻辑（平台感知）
                                    downloadCard(card, variant)
                                },
                                onDownloadAllVideos = {
                                    // 多视频卡片一键全部下载：每组最高画质各下一条
                                    downloadCard(card)
                                },
                                onDownloadEverything = { variant ->
                                    // 混合推文一键下载全部：选中画质视频 + 全部图片
                                    downloadCard(card, variant)
                                },
                                onDownloadPhoto = { photo, index ->
                                    val platform = platformOf(card.url)
                                    val mediaId = card.result.mediaId ?: fallbackMediaId(card.url)
                                    val id = VideoDownloader.downloadPhoto(
                                        context, mediaId, index, photo,
                                        platform = platform, title = card.result.title,
                                    )
                                    recordHistory(
                                        HistoryEntry(
                                            ids = listOf(id),
                                            title = card.result.title.take(40),
                                            quality = "原图 · 第 ${index + 1} 张",
                                            time = System.currentTimeMillis(),
                                            location = "Pictures/MediaGrab",
                                            kind = "photo",
                                            mediaUrl = photo.url,
                                            thumbUrl = photo.url,
                                            files = listOf(
                                                HistoryFile(
                                                    VideoDownloader.photoFileName(
                                                        card.result.title, mediaId, index, photo.url, platform
                                                    ),
                                                    "Pictures/MediaGrab",
                                                )
                                            ),
                                        )
                                    )
                                    setCard(
                                        card.url,
                                        card.copy(
                                            download = DownloadUi(
                                                id, "原图", DlStatus.Running(0),
                                                location = "Pictures/MediaGrab",
                                            )
                                        ),
                                    )
                                },
                                onDownloadAllPhotos = {
                                    downloadCard(card)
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
                            if (links.isEmpty()) "粘贴视频/图片链接，可一次多条"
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

            // 解析按钮（最底部）+ 一键下载全部解析结果
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(top = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Button(
                    onClick = { startParse(links) },
                    enabled = !parsing && links.isNotEmpty(),
                    shape = CircleShape,
                    modifier = Modifier
                        .weight(1f)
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
                Button(
                    onClick = { downloadAll() },
                    enabled = cards.any { it is CardState.Success && it.download?.status !is DlStatus.Running },
                    shape = CircleShape,
                    contentPadding = PaddingValues(horizontal = 16.dp),
                    modifier = Modifier.height(48.dp),
                ) {
                    Icon(
                        Icons.Filled.Download,
                        contentDescription = "下载全部",
                        modifier = Modifier.size(20.dp),
                    )
                    Spacer(Modifier.width(6.dp))
                    Text("全部下载")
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
                .size(104.dp)
                .clip(BlobShape)
                .background(MaterialTheme.colorScheme.primaryContainer),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                Icons.Filled.PlayArrow,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onPrimaryContainer,
                modifier = Modifier.size(48.dp),
            )
        }
        Spacer(Modifier.height(20.dp))
        Text(
            "粘贴链接，开始下载",
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Bold,
        )
        Spacer(Modifier.height(8.dp))
        Text(
            "支持 15+ 平台的视频、图集与文章\n一次可粘贴多条，自动去重",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(16.dp))
        // 平台覆盖 chips：静态展示（与 isSupportedLink/platformOf 同步维护）
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier.fillMaxWidth(),
        ) {
            listOf(
                "X", "抖音", "B站", "小红书", "Pinterest", "快手", "微博", "AcFun",
                "头条", "西瓜", "好看", "最右", "皮皮虾", "皮皮搞笑", "微视", "Pixiv",
            ).forEach { name ->
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                ) {
                    Text(
                        name,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                    )
                }
            }
        }
        Spacer(Modifier.height(16.dp))
        Surface(
            shape = CircleShape,
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
        ) {
            Text(
                "从其他 App 点「分享」也能直接发到这里",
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
private val BARE_DOUYIN_REGEX = Regex("v\\.douyin\\.com/[A-Za-z0-9_-]+")
private val BARE_BILI_REGEX = Regex("b23\\.tv/[A-Za-z0-9]+")
private val BARE_XHS_REGEX = Regex("xhslink\\.com/[A-Za-z0-9]+")
private val BARE_PIN_REGEX = Regex("pin\\.it/[A-Za-z0-9]+")
private val BARE_KS_REGEX = Regex("v\\.kuaishou\\.com/[A-Za-z0-9_-]+")

/** 支持平台：X/Twitter、抖音、哔哩哔哩、小红书、Pinterest（持续扩充） */
private fun isSupportedLink(url: String): Boolean =
    url.contains("x.com") || url.contains("twitter.com") || url.contains("t.co") ||
        url.contains("douyin.com") || url.contains("iesdouyin.com") ||
        url.contains("bilibili.com") || url.contains("b23.tv") ||
        url.contains("xiaohongshu.com") || url.contains("xhslink.com") || url.contains("rednote.com") ||
        url.contains("pinterest.") || url.contains("pin.it") ||
        url.contains("kuaishou.com") || url.contains("chenzhongtech.com") || url.contains("gifshow.com") ||
        url.contains("weibo.com") || url.contains("weibo.cn") || url.contains("://t.cn/") ||
        url.contains("acfun.cn") ||
        url.contains("toutiao.com") || url.contains("ixigua.com") || url.contains("xigua.com") ||
        url.contains("haokan.baidu.com") || url.contains("mr.baidu.com/r/") ||
        url.contains("izuiyou.com") || url.contains("xiaochuankeji.cn") ||
        url.contains("pipix.com") || url.contains("pipixia.com") || url.contains("hulushequ.com") ||
        url.contains("ippzone.com") || url.contains("ippzone.net") || url.contains("pipigx.com") ||
        url.contains("weishi.qq.com") ||
        url.contains("pixiv.net")

fun extractUrls(text: String): List<String> {
    val withProto = URL_REGEX.findAll(text)
        .map { it.value.trimEnd(',', '，', ')', '）', '"', '\'', '/') }
        .filter(::isSupportedLink)
    // 抖音/B站/小红书分享文本可能是不带协议的短链
    val bare = BARE_DOUYIN_REGEX.findAll(text).map { "https://${it.value.trimEnd('/')}" } +
        BARE_BILI_REGEX.findAll(text).map { "https://${it.value.trimEnd('/')}" } +
        BARE_XHS_REGEX.findAll(text).map { "https://${it.value.trimEnd('/')}" } +
        BARE_PIN_REGEX.findAll(text).map { "https://${it.value.trimEnd('/')}" } +
        BARE_KS_REGEX.findAll(text).map { "https://${it.value.trimEnd('/')}" }
    return (withProto + bare).distinct().toList()
}

/** 卡片链接 → 平台标识（文件名前缀 + CDN 请求头） */
private fun platformOf(url: String): String = when {
    DouyinParser.isDouyinLink(url) -> "抖音"
    BilibiliParser.isBilibiliLink(url) -> "B站"
    XhsParser.isXhsLink(url) -> "小红书"
    PinterestParser.isPinterestLink(url) -> "Pinterest"
    KuaishouParser.isKuaishouLink(url) -> "快手"
    WeiboParser.isWeiboLink(url) -> "微博"
    AcFunParser.isAcFunLink(url) -> "AcFun"
    ToutiaoParser.isToutiaoLink(url) -> if (ToutiaoParser.isXiguaLink(url)) "西瓜视频" else "今日头条"
    HaokanParser.isHaokanLink(url) -> "好看视频"
    ZuiyouParser.isZuiyouLink(url) -> "最右"
    PipixParser.isPipixLink(url) -> "皮皮虾"
    PipigxParser.isPipigxLink(url) -> "皮皮搞笑"
    WeishiParser.isWeishiLink(url) -> "微视"
    PixivParser.isPixivLink(url) -> "Pixiv"
    else -> "X"
}

/** 卡片链接 → 兜底媒体 ID（解析器未返回 mediaId 时使用） */
private fun fallbackMediaId(url: String): String = when {
    DouyinParser.isDouyinLink(url) -> DouyinParser.extractMediaId(url) ?: "douyin"
    BilibiliParser.isBilibiliLink(url) -> BilibiliParser.extractBvid(url) ?: "bilibili"
    XhsParser.isXhsLink(url) -> XhsParser.extractNoteId(url) ?: "xhs"
    PinterestParser.isPinterestLink(url) -> PinterestParser.extractPinId(url)?.let { "pin$it" } ?: "pin"
    KuaishouParser.isKuaishouLink(url) -> KuaishouParser.extractKuaishouId(url) ?: "kuaishou"
    WeiboParser.isWeiboLink(url) -> WeiboParser.extractWeiboId(url) ?: "weibo"
    AcFunParser.isAcFunLink(url) -> AcFunParser.extractAcfunId(url) ?: "acfun"
    ToutiaoParser.isToutiaoLink(url) -> ToutiaoParser.extractItemId(url) ?: "toutiao"
    HaokanParser.isHaokanLink(url) -> HaokanParser.extractVid(url) ?: "haokan"
    ZuiyouParser.isZuiyouLink(url) -> ZuiyouParser.extractPostId(url) ?: "zuiyou"
    PipixParser.isPipixLink(url) -> PipixParser.extractItemId(url) ?: "pipix"
    PipigxParser.isPipigxLink(url) -> PipigxParser.extractPid(url) ?: "pipigx"
    WeishiParser.isWeishiLink(url) -> WeishiParser.extractFeedId(url) ?: "weishi"
    PixivParser.isPixivLink(url) -> PixivParser.extractIllustId(url) ?: "pixiv"
    else -> TweetParser.extractTweetId(url) ?: "media"
}

private fun urlLabel(url: String): String {
    val m = Regex("(?:x|twitter)\\.com/([^/]+)/status", RegexOption.IGNORE_CASE).find(url)
    return if (m != null) "${m.groupValues[1]} 的视频" else "${platformOf(url)} · ${url.take(20)}"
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
