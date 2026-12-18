package com.mediagrab.downloader.ui

import android.content.Intent
import android.net.Uri
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Security
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.mediagrab.downloader.download.formatBytes
import com.mediagrab.downloader.download.formatEta
import com.mediagrab.downloader.download.formatSpeed
import com.mediagrab.downloader.update.ApkDownloadState
import com.mediagrab.downloader.update.AppUpdater
import com.mediagrab.downloader.update.ReleaseInfo
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.io.File

/**
 * M3 Expressive 应用内在线更新弹窗：
 * - 展示新版本日志与安装包体积
 * - App 内高速流式下载（直连 + 国内镜像自动容灾）与流光渐变实时进度条
 * - 下载完毕自动检测未知来源安装权限，授权返回后无缝自动拉起系统安装器覆盖升级
 */
@Composable
fun UpdateDialog(
    info: ReleaseInfo,
    currentVersion: String,
    showIgnoreOption: Boolean,
    onIgnoreVersion: () -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val isDark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val cardBg = if (isDark) {
        MaterialTheme.colorScheme.surfaceContainerHigh
    } else {
        MaterialTheme.colorScheme.surfaceContainerLowest
    }

    var state by remember(info.tagName) { mutableStateOf<ApkDownloadState>(ApkDownloadState.Idle) }
    var downloadJob by remember { mutableStateOf<Job?>(null) }

    fun proceedInstall(apkFile: File) {
        if (AppUpdater.canRequestPackageInstalls(context)) {
            state = ApkDownloadState.ReadyToInstall(apkFile, info)
            val ok = AppUpdater.launchApkInstaller(context, apkFile)
            if (!ok) {
                state = ApkDownloadState.Failed("调起系统安装器失败，可尝试从浏览器下载安装")
            }
        } else {
            state = ApkDownloadState.NeedInstallPermission(apkFile, info)
        }
    }

    fun startDownload() {
        downloadJob?.cancel()
        downloadJob = scope.launch {
            state = ApkDownloadState.Downloading(0L, info.apkSizeBytes, 0L)
            val result = AppUpdater.downloadUpdateApk(
                context = context,
                info = info,
                onProgress = { progress -> state = progress },
            )
            result.onSuccess { file ->
                proceedInstall(file)
            }.onFailure { err ->
                state = ApkDownloadState.Failed(err.message ?: "下载失败，请检查网络连接")
            }
        }
    }

    // 用户前往系统「允许安装未知应用」开关页开启后返回，自动感知并立即接力拉起安装器
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, state) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                val cur = state
                if (cur is ApkDownloadState.NeedInstallPermission &&
                    AppUpdater.canRequestPackageInstalls(context)
                ) {
                    proceedInstall(cur.apkFile)
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val isDownloading = state is ApkDownloadState.Downloading

    Dialog(
        onDismissRequest = {
            if (!isDownloading) {
                downloadJob?.cancel()
                onDismiss()
            }
        },
        properties = DialogProperties(
            dismissOnBackPress = !isDownloading,
            dismissOnClickOutside = !isDownloading,
        ),
    ) {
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
                BrandLogoBadge(size = 54.dp)

                Spacer(Modifier.height(12.dp))

                Text(
                    text = "发现新版本 v${info.versionName}",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.ExtraBold,
                    textAlign = TextAlign.Center,
                )

                Spacer(Modifier.height(6.dp))

                val sizeSuffix = if (info.apkSizeBytes > 0L) {
                    " · ${formatBytes(info.apkSizeBytes)}"
                } else {
                    ""
                }
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.75f),
                ) {
                    Text(
                        text = "当前 v$currentVersion → v${info.versionName}$sizeSuffix",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.padding(horizontal = 11.dp, vertical = 4.dp),
                    )
                }

                Spacer(Modifier.height(16.dp))

                when (val curState = state) {
                    is ApkDownloadState.Downloading -> {
                        DownloadProgressBlock(curState)
                    }

                    is ApkDownloadState.NeedInstallPermission -> {
                        PermissionHintBlock()
                    }

                    is ApkDownloadState.ReadyToInstall -> {
                        ReadyToInstallBlock()
                    }

                    is ApkDownloadState.Idle,
                    is ApkDownloadState.Failed -> {
                        ReleaseNotesBox(
                            notes = info.notes.ifBlank { "优化多平台解析稳定性与界面交互体验，推荐更新。" },
                            isDark = isDark,
                        )
                        if (curState is ApkDownloadState.Failed) {
                            Spacer(Modifier.height(10.dp))
                            ErrorBanner(curState.message)
                        }
                    }
                }

                Spacer(Modifier.height(18.dp))

                // 底部按钮区
                val primaryInteraction = remember { MutableInteractionSource() }
                when (val curState = state) {
                    is ApkDownloadState.Idle -> {
                        Button(
                            onClick = { startDownload() },
                            shape = CircleShape,
                            interactionSource = primaryInteraction,
                            contentPadding = PaddingValues(vertical = 12.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .pressScale(primaryInteraction),
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Download,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = "立即下载更新",
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.Bold,
                            )
                        }
                        Spacer(Modifier.height(6.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.Center,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            if (showIgnoreOption) {
                                TextButton(
                                    onClick = {
                                        onIgnoreVersion()
                                        onDismiss()
                                    },
                                ) {
                                    Text(
                                        "忽略此版本",
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                Spacer(Modifier.width(8.dp))
                            }
                            TextButton(onClick = onDismiss) {
                                Text("稍后再说")
                            }
                        }
                    }

                    is ApkDownloadState.Downloading -> {
                        FilledTonalButton(
                            onClick = {
                                downloadJob?.cancel()
                                state = ApkDownloadState.Idle
                            },
                            shape = CircleShape,
                            contentPadding = PaddingValues(vertical = 11.dp),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(
                                text = "取消下载",
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.Bold,
                            )
                        }
                    }

                    is ApkDownloadState.NeedInstallPermission -> {
                        Button(
                            onClick = { AppUpdater.openInstallPermissionSettings(context) },
                            shape = CircleShape,
                            interactionSource = primaryInteraction,
                            contentPadding = PaddingValues(vertical = 12.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .pressScale(primaryInteraction),
                        ) {
                            Text(
                                text = "去开启安装权限",
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.Bold,
                            )
                        }
                        Spacer(Modifier.height(4.dp))
                        TextButton(onClick = onDismiss) {
                            Text("稍后安装")
                        }
                    }

                    is ApkDownloadState.ReadyToInstall -> {
                        Button(
                            onClick = { proceedInstall(curState.apkFile) },
                            shape = CircleShape,
                            interactionSource = primaryInteraction,
                            contentPadding = PaddingValues(vertical = 12.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .pressScale(primaryInteraction),
                        ) {
                            Text(
                                text = "立即覆盖安装",
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.Bold,
                            )
                        }
                        Spacer(Modifier.height(4.dp))
                        TextButton(onClick = onDismiss) {
                            Text("关闭")
                        }
                    }

                    is ApkDownloadState.Failed -> {
                        Button(
                            onClick = { startDownload() },
                            shape = CircleShape,
                            interactionSource = primaryInteraction,
                            contentPadding = PaddingValues(vertical = 12.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .pressScale(primaryInteraction),
                        ) {
                            Text(
                                text = "重试下载",
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.Bold,
                            )
                        }
                        Spacer(Modifier.height(6.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.Center,
                        ) {
                            TextButton(
                                onClick = {
                                    runCatching {
                                        context.startActivity(
                                            Intent(Intent.ACTION_VIEW, Uri.parse(info.htmlUrl))
                                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                                        )
                                    }
                                },
                            ) {
                                Text("去浏览器下载")
                            }
                            Spacer(Modifier.width(8.dp))
                            TextButton(onClick = onDismiss) {
                                Text("关闭")
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ReleaseNotesBox(notes: String, isDark: Boolean) {
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = if (isDark) {
            MaterialTheme.colorScheme.surfaceContainer
        } else {
            MaterialTheme.colorScheme.surfaceContainerLow
        },
        border = BorderStroke(
            1.dp,
            MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f),
        ),
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 64.dp, max = 188.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 14.dp, vertical = 12.dp),
        ) {
            Text(
                text = "更新内容",
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.primary,
            )
            Spacer(Modifier.height(6.dp))
            Text(
                text = notes,
                style = MaterialTheme.typography.bodySmall,
                lineHeight = 19.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun DownloadProgressBlock(dl: ApkDownloadState.Downloading) {
    val rawFraction = if (dl.totalBytes > 0L) {
        (dl.downloadedBytes.toFloat() / dl.totalBytes.toFloat()).coerceIn(0f, 1f)
    } else {
        0.15f
    }
    val animatedFraction by animateFloatAsState(
        targetValue = rawFraction,
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
        label = "apkDlProgress",
    )
    val percent = if (dl.totalBytes > 0L) {
        (rawFraction * 100f).toInt().coerceIn(0, 100)
    } else {
        null
    }

    Surface(
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 14.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val speedStr = formatSpeed(dl.speedBytesPerSec)
                Text(
                    text = if (speedStr.isNotEmpty()) "下载中 · $speedStr" else "正在连接高速节点…",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f),
                )
                if (percent != null) {
                    Text(
                        text = "$percent%",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.ExtraBold,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            }

            Spacer(Modifier.height(10.dp))

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(10.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.surfaceContainerHighest),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(animatedFraction.coerceAtLeast(0.03f))
                        .fillMaxHeight()
                        .clip(CircleShape)
                        .background(
                            Brush.horizontalGradient(
                                listOf(
                                    MaterialTheme.colorScheme.primary,
                                    MaterialTheme.colorScheme.tertiary,
                                ),
                            ),
                        ),
                ) {
                    Box(
                        modifier = Modifier
                            .matchParentSize()
                            .background(progressShineBrush()),
                    )
                }
            }

            Spacer(Modifier.height(8.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val totalText = if (dl.totalBytes > 0L) {
                    "${formatBytes(dl.downloadedBytes)} / ${formatBytes(dl.totalBytes)}"
                } else {
                    "已下载 ${formatBytes(dl.downloadedBytes)}"
                }
                Text(
                    text = totalText,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
                if (dl.totalBytes > dl.downloadedBytes && dl.speedBytesPerSec > 0L) {
                    val eta = formatEta(dl.totalBytes - dl.downloadedBytes, dl.speedBytesPerSec)
                    if (!eta.isNullOrEmpty()) {
                        Text(
                            text = eta,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PermissionHintBlock() {
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = Icons.Filled.Security,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(24.dp),
            )
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    text = "安装包已下载完成",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold,
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = "首次在应用内升级需开启「允许安装未知应用」开关，开启后返回将自动弹出安装界面。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    lineHeight = 17.sp,
                )
            }
        }
    }
}

@Composable
private fun ReadyToInstallBlock() {
    val emerald = Color(0xFF1A936F)
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = emerald.copy(alpha = 0.12f),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = Icons.Filled.CheckCircle,
                contentDescription = null,
                tint = emerald,
                modifier = Modifier.size(24.dp),
            )
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    text = "新版本安装包已准备就绪",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold,
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = "已校验签名与包完整性，点击下方按钮即可直接覆盖安装。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun ErrorBanner(message: String) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.7f),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = Icons.Filled.ErrorOutline,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onErrorContainer,
                modifier = Modifier.size(18.dp),
            )
            Spacer(Modifier.width(8.dp))
            Text(
                text = message,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onErrorContainer,
            )
        }
    }
}
