package com.mediagrab.downloader

import android.Manifest
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccessibilityNew
import androidx.compose.material.icons.filled.BatteryStd
import androidx.compose.material.icons.filled.BrightnessAuto
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DarkMode
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.LightMode
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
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
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.luminance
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
import com.mediagrab.downloader.ui.AnimatedAppLogoHero
import com.mediagrab.downloader.ui.DeleteChoiceDialog
import com.mediagrab.downloader.ui.GithubMark
import com.mediagrab.downloader.ui.HistoryScreen
import com.mediagrab.downloader.ui.StarPromptDialog
import com.mediagrab.downloader.ui.StarPromptStore
import com.mediagrab.downloader.ui.SwipeToDismissRightBox
import com.mediagrab.downloader.ui.UpdateDialog
import com.mediagrab.downloader.ui.VideoCard
import com.mediagrab.downloader.ui.openGitHubRepo
import com.mediagrab.downloader.ui.pressScale
import com.mediagrab.downloader.ui.theme.AppTheme
import com.mediagrab.downloader.ui.theme.ThemeMode
import com.mediagrab.downloader.update.AppUpdater
import com.mediagrab.downloader.update.ReleaseInfo
import com.mediagrab.downloader.update.UpdateCheckResult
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
    latestUpdate: ReleaseInfo?,
    checkingUpdate: Boolean,
    upToDateChecked: Boolean,
    onCheckUpdate: () -> Unit,
    onOpenUpdateDialog: () -> Unit,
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

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        containerColor = MaterialTheme.colorScheme.background,
    ) {
        val versionName = remember { AppUpdater.currentVersionName(context) }
        Column(
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
                .padding(bottom = 24.dp),
        ) {
            Text(
                "设置",
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.ExtraBold,
            )
            Spacer(Modifier.height(2.dp))
            Text(
                "快捷下载与后台提醒配置",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(16.dp))

            SectionLabel("快捷下载")
            Spacer(Modifier.height(8.dp))
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLowest,
                shadowElevation = 2.dp,
            ) {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .padding(14.dp),
                ) {
                    // ① 复制链接自动提醒（无障碍）
                    SettingRow(
                        icon = Icons.Filled.AccessibilityNew,
                        title = "复制链接自动提醒",
                        desc = "复制后弹悬浮提醒 + 通知，点一下自动解析",
                        status = if (accessibilityOn) "已开启" else "未开启",
                        highlighted = accessibilityOn,
                    )
                    Row(Modifier.padding(start = 48.dp, top = 10.dp)) {
                        ActionButton("去开启无障碍服务", primary = true) {
                            context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                        }
                    }

                    HorizontalDivider(
                        Modifier.padding(vertical = 12.dp),
                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.65f),
                    )

                    // ② 后台保活（省电策略 + 自启动）
                    SettingRow(
                        icon = Icons.Filled.BatteryStd,
                        title = "后台保活",
                        desc = "省电策略设为「无限制」并打开「自启动」",
                        status = "建议设置",
                        highlighted = true,
                    )
                    Row(
                        Modifier.padding(start = 48.dp, top = 10.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        ActionButton("省电策略") { jumpBattery(context) }
                        ActionButton("自启动") { jumpAutostart(context) }
                    }

                    HorizontalDivider(
                        Modifier.padding(vertical = 12.dp),
                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.65f),
                    )

                    // ③ 横幅弹出通知（整行点击跳转通知通道设置）
                    SettingRow(
                        icon = Icons.Filled.Notifications,
                        title = "横幅弹出通知",
                        desc = "识别到链接时从顶部弹横幅提醒",
                        status = "需手动开启",
                        highlighted = false,
                        onClick = { openHitChannelSettings(context) },
                    )

                    HorizontalDivider(
                        Modifier.padding(vertical = 12.dp),
                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.65f),
                    )

                    // ④ 快捷设置磁贴
                    SettingRow(
                        icon = Icons.Filled.GridView,
                        title = "快捷设置磁贴",
                        desc = "下拉面板点「视频下载」磁贴",
                        status = "无需授权",
                        highlighted = false,
                    )
                }
            }

            Spacer(Modifier.height(16.dp))
            SectionLabel("版本与更新")
            Spacer(Modifier.height(8.dp))
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLowest,
                shadowElevation = 2.dp,
            ) {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .padding(14.dp),
                ) {
                    val hasNew = latestUpdate != null
                    val descText = when {
                        checkingUpdate -> "正在连接 GitHub 检查最新版本…"
                        hasNew -> "发现新版本 v${latestUpdate!!.versionName}，点击在线下载升级"
                        upToDateChecked -> "当前版本 v$versionName · 已是最新版本"
                        else -> "当前版本 v$versionName · 点击检查更新"
                    }
                    val pillText = when {
                        checkingUpdate -> "检查中…"
                        hasNew -> "新版本 v${latestUpdate!!.versionName}"
                        upToDateChecked -> "已是最新"
                        else -> "检查更新"
                    }
                    SettingRow(
                        icon = Icons.Filled.Download,
                        title = "应用更新",
                        desc = descText,
                        status = pillText,
                        highlighted = hasNew,
                        onClick = {
                            if (hasNew) {
                                onDismiss()
                                onOpenUpdateDialog()
                            } else if (!checkingUpdate) {
                                onCheckUpdate()
                            }
                        },
                    )
                }
            }

            Spacer(Modifier.height(14.dp))
            Text(
                "MediaGrab v$versionName",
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
        style = MaterialTheme.typography.labelMedium,
        fontWeight = FontWeight.ExtraBold,
        letterSpacing = 1.2.sp,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 4.dp),
    )
}

/** 设置面板里的一行：36dp tonal 图标容器 + 标题/说明 + 右侧状态 pill */
@Composable
private fun SettingRow(
    icon: ImageVector,
    title: String,
    desc: String,
    status: String,
    highlighted: Boolean,
    onClick: (() -> Unit)? = null,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .then(
                if (onClick != null) {
                    Modifier
                        .clip(RoundedCornerShape(12.dp))
                        .clickable(onClick = onClick)
                } else {
                    Modifier
                }
            ),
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
                modifier = Modifier.size(19.dp),
            )
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                title,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
            )
            Spacer(Modifier.height(2.dp))
            Text(
                desc,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(Modifier.width(10.dp))
        Surface(
            shape = RoundedCornerShape(999.dp),
            color = if (highlighted) MaterialTheme.colorScheme.primaryContainer
            else MaterialTheme.colorScheme.surfaceContainer,
            modifier = Modifier.padding(top = 2.dp),
        ) {
            Text(
                status,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Bold,
                color = if (highlighted) MaterialTheme.colorScheme.onPrimaryContainer
                else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
            )
        }
    }
}

/** 设置面板里的引导按钮：紧凑胶囊圆角；[primary] 为 true 时用品牌主色填充强调 */
@Composable
private fun ActionButton(
    text: String,
    primary: Boolean = false,
    onClick: () -> Unit,
) {
    val padding = PaddingValues(horizontal = 14.dp, vertical = 6.dp)
    if (primary) {
        Button(
            onClick = onClick,
            shape = CircleShape,
            contentPadding = padding,
            modifier = Modifier.defaultMinSize(minWidth = 1.dp, minHeight = 34.dp),
        ) {
            Text(text, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
        }
    } else {
        FilledTonalButton(
            onClick = onClick,
            shape = CircleShape,
            contentPadding = padding,
            modifier = Modifier.defaultMinSize(minWidth = 1.dp, minHeight = 34.dp),
        ) {
            Text(text, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
        }
    }
}

/** 顶栏图标按钮：带按压微缩反馈与可选新版本提醒圆点 */
@Composable
private fun TopBarAction(
    icon: ImageVector,
    contentDescription: String,
    showBadge: Boolean = false,
    onClick: () -> Unit,
) {
    val interactionSource = remember { MutableInteractionSource() }
    IconButton(
        onClick = onClick,
        interactionSource = interactionSource,
        modifier = Modifier.pressScale(interactionSource),
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(icon, contentDescription = contentDescription)
            if (showBadge) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .offset(x = 2.dp, y = (-2).dp)
                        .size(7.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.error),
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
    var showManualStarDialog by remember { mutableStateOf(false) }
    var deletingCard by remember { mutableStateOf<CardState.Success?>(null) }
    var parsedHistory by remember { mutableStateOf(setOf<String>()) }
    var historyLoaded by remember { mutableStateOf(false) }
    var latestUpdate by remember { mutableStateOf<ReleaseInfo?>(null) }
    var showUpdateDialog by remember { mutableStateOf(false) }
    var updateDialogFromAuto by remember { mutableStateOf(false) }
    var checkingUpdate by remember { mutableStateOf(false) }
    var upToDateChecked by remember { mutableStateOf(false) }

    fun triggerManualUpdateCheck() {
        if (checkingUpdate) return
        checkingUpdate = true
        scope.launch {
            when (val res = AppUpdater.checkForUpdate(context)) {
                is UpdateCheckResult.HasUpdate -> {
                    latestUpdate = res.info
                    upToDateChecked = false
                    showSettings = false
                    updateDialogFromAuto = false
                    showUpdateDialog = true
                }
                is UpdateCheckResult.UpToDate -> {
                    latestUpdate = null
                    upToDateChecked = true
                    Toast.makeText(context, "当前已是最新版本 v${res.currentVersion}", Toast.LENGTH_SHORT).show()
                }
                is UpdateCheckResult.Error -> {
                    Toast.makeText(context, res.message, Toast.LENGTH_SHORT).show()
                }
            }
            checkingUpdate = false
        }
    }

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

    fun dismissCardOnly(url: String) {
        cards = cards.filterNot { it.url == url }
        links = links.filterNot { it == url }
    }

    fun CardState.canBatchDownload(): Boolean =
        this is CardState.Success &&
            download?.status !is DlStatus.Running &&
            download?.status !is DlStatus.Done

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
        val now = System.currentTimeMillis()
        recordHistory(
            HistoryEntry(
                ids = ids, title = result.title.take(40), quality = quality,
                time = now, location = location, kind = kind,
                mediaUrl = v?.url ?: photos.first().url,
                thumbUrl = result.videoCovers.firstOrNull { it.isNotBlank() }
                    ?: result.posterUrl ?: photos.firstOrNull()?.url.orEmpty(),
                files = files,
            ),
        )
        setCard(
            card.url,
            card.copy(
                download = DownloadUi(
                    ids = ids,
                    quality = quality,
                    status = DlStatus.Running(0),
                    location = location,
                    files = files,
                    historyTime = now,
                ),
            ),
        )
    }

    // 一键下载所有尚未下载的解析卡片（正在下载中与已下载完成的均跳过，避免重复下载）
    fun downloadAll() {
        val targets = cards.filterIsInstance<CardState.Success>()
            .filter { it.canBatchDownload() }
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

    // 启动清理旧安装包缓存 + 静默检查 GitHub 最新正式版本
    LaunchedEffect(Unit) {
        AppUpdater.cleanupOldUpdateFiles(context)
        when (val res = AppUpdater.checkForUpdate(context)) {
            is UpdateCheckResult.HasUpdate -> {
                latestUpdate = res.info
                if (AppUpdater.shouldAutoCheckNow(context) &&
                    !AppUpdater.isVersionIgnored(context, res.info.versionName)
                ) {
                    AppUpdater.markAutoChecked(context)
                    updateDialogFromAuto = true
                    showUpdateDialog = true
                }
            }
            is UpdateCheckResult.UpToDate -> {
                latestUpdate = null
                upToDateChecked = true
            }
            is UpdateCheckResult.Error -> Unit
        }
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

    // 设置面板（快捷下载入口 + 版本检查更新）
    if (showSettings) {
        SettingsSheet(
            latestUpdate = latestUpdate,
            checkingUpdate = checkingUpdate,
            upToDateChecked = upToDateChecked,
            onCheckUpdate = { triggerManualUpdateCheck() },
            onOpenUpdateDialog = {
                updateDialogFromAuto = false
                showUpdateDialog = true
            },
            onDismiss = { showSettings = false },
        )
    }

    // 应用内在线更新弹窗
    val updateTarget = latestUpdate
    if (showUpdateDialog && updateTarget != null) {
        UpdateDialog(
            info = updateTarget,
            currentVersion = remember { AppUpdater.currentVersionName(context) },
            showIgnoreOption = updateDialogFromAuto,
            onIgnoreVersion = { AppUpdater.ignoreVersion(context, updateTarget.versionName) },
            onDismiss = { showUpdateDialog = false },
        )
    }

    // GitHub Star 弹窗（下载成功第 3 次首弹，之后按次数/时间节流）
    if (showStarPrompt) {
        StarPromptDialog(
            manualTrigger = false,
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

    // 顶栏 GitHub 图标主动点击：弹出「支持点 Star」弹窗（每次必弹，无「不再提示」）
    if (showManualStarDialog) {
        StarPromptDialog(
            manualTrigger = true,
            onDismiss = { showManualStarDialog = false },
            onOpenRepo = {
                openGitHubRepo(context)
                showManualStarDialog = false
            },
        )
    }

    // 主界面已下载紧凑条幅侧滑点击红色垃圾桶：弹窗二选一（仅移除卡片 / 同时删除本地文件）
    deletingCard?.let { target ->
        val titleText = target.result.title.ifBlank { target.result.author }.ifBlank { "已下载媒体" }
        DeleteChoiceDialog(
            title = "删除这条已下载内容",
            subtitle = titleText,
            option1Title = "仅移除卡片",
            option1Desc = "从当前列表移除，保留手机中已下载的文件",
            option2Title = "移除并删除文件",
            option2Desc = "同时删除手机存储中的文件与下载历史",
            onOption1 = {
                deletingCard = null
                cards = cards.filterNot { it.url == target.url }
                links = links.filterNot { it == target.url }
            },
            onOption2 = {
                deletingCard = null
                cards = cards.filterNot { it.url == target.url }
                links = links.filterNot { it == target.url }
                val dl = target.download
                if (dl != null) {
                    scope.launch {
                        val deleted = VideoDownloader.deleteFiles(dl.files)
                        if (dl.historyTime > 0L) {
                            DownloadHistory.remove(
                                context,
                                HistoryEntry(
                                    ids = dl.ids,
                                    title = target.result.title.take(40),
                                    quality = dl.quality,
                                    time = dl.historyTime,
                                    location = dl.location,
                                ),
                            )
                        }
                        snackbarHostState.showSnackbar("已删除记录与 $deleted 个文件")
                    }
                }
            },
            onDismiss = { deletingCard = null },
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

    val isDark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val pendingParseUrls = remember(links, input, cards) {
        (links + extractUrls(input))
            .filter { it.startsWith("http") }
            .distinct()
            .filter { u -> cards.none { it.url == u && it !is CardState.Failed } }
    }
    val hasBatchDownloadTargets = remember(cards) {
        cards.any { it.canBatchDownload() }
    }

    fun submitAndParse() {
        val fromInput = extractUrls(input)
        val allToParse = (links + fromInput).distinct()
        if (fromInput.isNotEmpty()) {
            links = allToParse
            input = ""
        }
        startParse(allToParse)
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            Column(
                Modifier
                    .fillMaxWidth()
                    .statusBarsPadding(),
            ) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(start = 20.dp, end = 8.dp, top = 6.dp, bottom = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        "MediaGrab",
                        style = MaterialTheme.typography.headlineMedium,
                        fontWeight = FontWeight.ExtraBold,
                    )
                    Spacer(Modifier.weight(1f))
                    // 顶栏图标顺序（左→右）：GitHub、主题切换、历史、设置
                    TopBarAction(GithubMark, "GitHub") { showManualStarDialog = true }
                    TopBarAction(
                        icon = when (themeMode) {
                            ThemeMode.SYSTEM -> Icons.Filled.BrightnessAuto
                            ThemeMode.LIGHT -> Icons.Filled.LightMode
                            ThemeMode.DARK -> Icons.Filled.DarkMode
                        },
                        contentDescription = "切换主题",
                    ) { onThemeModeChange(themeMode.next()) }
                    TopBarAction(Icons.Filled.History, "下载历史") { showHistory = true }
                    TopBarAction(
                        icon = Icons.Filled.Settings,
                        contentDescription = "设置",
                        showBadge = latestUpdate != null,
                    ) { showSettings = true }
                }

                // 顶部全宽极简胶囊输入框（去掉右侧加号，前置柔和链条微图标 + 按需浮现清空叉号）
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 14.dp, end = 14.dp, top = 6.dp, bottom = 8.dp),
                ) {
                    Surface(
                        shape = CircleShape,
                        color = if (isDark) {
                            MaterialTheme.colorScheme.surfaceContainerHigh
                        } else {
                            MaterialTheme.colorScheme.surfaceContainer
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp),
                    ) {
                        BasicTextField(
                            value = input,
                            onValueChange = { input = it },
                            singleLine = true,
                            textStyle = MaterialTheme.typography.bodyMedium.copy(
                                color = MaterialTheme.colorScheme.onSurface,
                                fontSize = 14.sp,
                                letterSpacing = 0.15.sp,
                            ),
                            cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
                            keyboardActions = KeyboardActions(onGo = { submitAndParse() }),
                            decorationBox = { innerTextField ->
                                Row(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .padding(start = 16.dp, end = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.Link,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.48f),
                                        modifier = Modifier.size(18.dp),
                                    )
                                    Spacer(Modifier.width(10.dp))
                                    Box(
                                        modifier = Modifier.weight(1f),
                                        contentAlignment = Alignment.CenterStart,
                                    ) {
                                        if (input.isEmpty()) {
                                            Text(
                                                text = "粘贴或输入分享链接…",
                                                style = MaterialTheme.typography.bodyMedium,
                                                fontSize = 14.sp,
                                                letterSpacing = 0.2.sp,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.50f),
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                        }
                                        innerTextField()
                                    }
                                    AnimatedVisibility(
                                        visible = input.isNotEmpty(),
                                        enter = fadeIn(),
                                        exit = fadeOut(),
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .size(28.dp)
                                                .clip(CircleShape)
                                                .clickable { input = "" },
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            Icon(
                                                imageVector = Icons.Filled.Close,
                                                contentDescription = "清空输入",
                                                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f),
                                                modifier = Modifier.size(16.dp),
                                            )
                                        }
                                    }
                                }
                            },
                        )
                    }
                }
            }
        },
        bottomBar = {
            // 底部纯白圆角悬浮托盘 Dock（1:1 等宽对称双胶囊：开始解析 / 全部下载）
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .imePadding()
                    .padding(start = 14.dp, end = 14.dp, top = 4.dp, bottom = 12.dp),
            ) {
                Surface(
                    shape = RoundedCornerShape(22.dp),
                    color = if (isDark) {
                        MaterialTheme.colorScheme.surfaceContainerHigh
                    } else {
                        MaterialTheme.colorScheme.surfaceContainerLowest
                    },
                    shadowElevation = 8.dp,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        val parseSource = remember { MutableInteractionSource() }
                        val canParse = !parsing && pendingParseUrls.isNotEmpty()
                        FilledTonalButton(
                            onClick = { submitAndParse() },
                            enabled = canParse,
                            shape = CircleShape,
                            interactionSource = parseSource,
                            colors = ButtonDefaults.filledTonalButtonColors(
                                containerColor = MaterialTheme.colorScheme.primaryContainer,
                                contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                                disabledContainerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f),
                                disabledContentColor = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.55f),
                            ),
                            contentPadding = PaddingValues(horizontal = 12.dp),
                            modifier = Modifier
                                .weight(1f)
                                .height(46.dp)
                                .pressScale(parseSource),
                        ) {
                            if (parsing) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(14.dp),
                                    strokeWidth = 2.dp,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.7f),
                                )
                                Spacer(Modifier.width(7.dp))
                            }
                            Text(
                                text = when {
                                    parsing -> "解析中…"
                                    pendingParseUrls.size > 1 -> "开始解析 · ${pendingParseUrls.size}"
                                    else -> "开始解析"
                                },
                                fontSize = 13.5.sp,
                                fontWeight = FontWeight.ExtraBold,
                                letterSpacing = 0.3.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }

                        val dlAllSource = remember { MutableInteractionSource() }
                        Button(
                            onClick = { downloadAll() },
                            enabled = hasBatchDownloadTargets,
                            shape = CircleShape,
                            interactionSource = dlAllSource,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = MaterialTheme.colorScheme.primary,
                                contentColor = MaterialTheme.colorScheme.onPrimary,
                                disabledContainerColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.42f),
                                disabledContentColor = MaterialTheme.colorScheme.onPrimary.copy(alpha = 0.72f),
                            ),
                            contentPadding = PaddingValues(horizontal = 12.dp),
                            modifier = Modifier
                                .weight(1f)
                                .height(46.dp)
                                .pressScale(dlAllSource),
                        ) {
                            Text(
                                text = "全部下载",
                                fontSize = 13.5.sp,
                                fontWeight = FontWeight.ExtraBold,
                                letterSpacing = 0.3.sp,
                                maxLines = 1,
                            )
                        }
                    }
                }
            }
        },
    ) { innerPadding ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .padding(horizontal = 14.dp),
        ) {
            if (cards.isEmpty()) {
                EmptyState(
                    pendingCount = pendingParseUrls.size,
                    modifier = Modifier.weight(1f),
                )
            } else {
                LazyColumn(
                    contentPadding = PaddingValues(top = 6.dp, bottom = 12.dp),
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
                                elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
                            ) {
                                Row(
                                    Modifier
                                        .fillMaxWidth()
                                        .padding(16.dp),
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
                            is CardState.Failed -> SwipeToDismissRightBox(
                                onDismissed = { dismissCardOnly(card.url) },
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
                                            .padding(14.dp),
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
                            }
                            is CardState.Success -> VideoCard(
                                result = card.result,
                                download = card.download,
                                platformLabel = platformOf(card.url),
                                onDownload = { variant ->
                                    downloadCard(card, variant)
                                },
                                onDownloadAllVideos = {
                                    downloadCard(card)
                                },
                                onDownloadEverything = { variant ->
                                    downloadCard(card, variant)
                                },
                                onDownloadPhoto = { photo, index ->
                                    val platform = platformOf(card.url)
                                    val mediaId = card.result.mediaId ?: fallbackMediaId(card.url)
                                    val id = VideoDownloader.downloadPhoto(
                                        context, mediaId, index, photo,
                                        platform = platform, title = card.result.title,
                                    )
                                    val now = System.currentTimeMillis()
                                    val fileList = listOf(
                                        HistoryFile(
                                            VideoDownloader.photoFileName(
                                                card.result.title, mediaId, index, photo.url, platform
                                            ),
                                            "Pictures/MediaGrab",
                                        )
                                    )
                                    recordHistory(
                                        HistoryEntry(
                                            ids = listOf(id),
                                            title = card.result.title.take(40),
                                            quality = "原图 · 第 ${index + 1} 张",
                                            time = now,
                                            location = "Pictures/MediaGrab",
                                            kind = "photo",
                                            mediaUrl = photo.url,
                                            thumbUrl = photo.url,
                                            files = fileList,
                                        )
                                    )
                                    setCard(
                                        card.url,
                                        card.copy(
                                            download = DownloadUi(
                                                id = id,
                                                quality = "原图",
                                                status = DlStatus.Running(0),
                                                location = "Pictures/MediaGrab",
                                                files = fileList,
                                                historyTime = now,
                                            )
                                        ),
                                    )
                                },
                                onDownloadAllPhotos = {
                                    downloadCard(card)
                                },
                                onRemoveCard = {
                                    deletingCard = card
                                },
                                onDismissBigCard = {
                                    dismissCardOnly(card.url)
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
private fun EmptyState(
    modifier: Modifier = Modifier,
    pendingCount: Int = 0,
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = 28.dp)
            .padding(bottom = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        AnimatedAppLogoHero(heroSize = 164.dp)
        Spacer(Modifier.height(12.dp))
        Text(
            text = if (pendingCount > 0) {
                "已就绪 $pendingCount 条链接"
            } else {
                "粘贴链接，即刻抓取"
            },
            fontSize = 17.sp,
            fontWeight = FontWeight.SemiBold,
            letterSpacing = 0.4.sp,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Spacer(Modifier.height(6.dp))
        Text(
            text = if (pendingCount > 0) {
                "点击下方「开始解析」提取媒体"
            } else {
                "复制分享链接切回应用可自动识别"
            },
            fontSize = 12.5.sp,
            letterSpacing = 0.2.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.62f),
            textAlign = TextAlign.Center,
        )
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
