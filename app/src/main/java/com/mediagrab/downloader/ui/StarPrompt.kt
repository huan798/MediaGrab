package com.mediagrab.downloader.ui

import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.net.Uri
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog

// ───────────────────────────── 纯逻辑层（不依赖 android.*，可在普通 JVM 单测中运行） ─────────────────────────────

/** GitHub Star 弹窗的本地持久化状态。 */
data class StarPromptState(
    val successCount: Int = 0,
    val lastShownAtMs: Long = 0L,
    val lastShownSuccessCount: Int = 0,
    val shownOnce: Boolean = false,
    val dismissedForever: Boolean = false,
)

/**
 * 本地计数节流策略（方案 A）：
 * - 下载成功第 3 次首次弹窗；
 * - 首次弹窗后，每再成功 10 次、或距上次弹窗满 3 天，再次弹窗（任一满足即可）；
 * - 「不再提示」后永久关闭，计数照常累加。
 *
 * 约定：只在「下载成功」事件时调用 [onSuccess]；每次调用 successCount 恰好 +1，
 * 弹窗事件本身不额外计数、不重复触发（同一时刻多次调用只会按各自计数/时间规则判定）。
 */
object StarPromptPolicy {
    /** 第几次下载成功时首次弹窗。 */
    const val FIRST_SHOW_AT = 3

    /** 弹过一次后，每隔多少次下载成功再弹。 */
    const val RESHOW_EVERY_SUCCESSES = 10

    /** 弹过一次后，距上次弹窗满多久（毫秒）再弹。 */
    const val RESHOW_EVERY_MS = 3L * 24 * 60 * 60 * 1000

    /**
     * 记录一次下载成功，返回「新状态」与「此刻是否应弹窗」。
     *
     * 边界语义：
     * - 从未弹过：successCount 达到（>=）[FIRST_SHOW_AT] 即弹（恰好第 3 次弹）；
     * - 已弹过：增量达到（>=）[RESHOW_EVERY_SUCCESSES] 或 间隔达到（>=）[RESHOW_EVERY_MS] 即弹；
     * - 时钟回拨（nowMs < lastShownAtMs）：时间条件视为不满足，不弹且不崩；
     *   若此时靠成功次数触发弹窗，则 lastShownAtMs 以本次 nowMs 重新计时；
     * - dismissedForever：永远不弹，仅 successCount +1，其余字段不变；
     * - 弹窗时同步写入 shownOnce=true、lastShownAtMs=nowMs、lastShownSuccessCount=新 successCount。
     */
    fun onSuccess(state: StarPromptState, nowMs: Long): Pair<StarPromptState, Boolean> {
        val newCount = state.successCount + 1
        if (state.dismissedForever) {
            return state.copy(successCount = newCount) to false
        }
        val shouldShow = if (!state.shownOnce) {
            newCount >= FIRST_SHOW_AT
        } else {
            val enoughSuccesses = newCount - state.lastShownSuccessCount >= RESHOW_EVERY_SUCCESSES
            // 显式要求 nowMs >= lastShownAtMs：时钟回拨时时间条件不成立
            val enoughTime = nowMs >= state.lastShownAtMs &&
                nowMs - state.lastShownAtMs >= RESHOW_EVERY_MS
            enoughSuccesses || enoughTime
        }
        val next = if (shouldShow) {
            state.copy(
                successCount = newCount,
                lastShownAtMs = nowMs,
                lastShownSuccessCount = newCount,
                shownOnce = true,
            )
        } else {
            state.copy(successCount = newCount)
        }
        return next to shouldShow
    }
}

// ───────────────────────────── 存储层（普通 SharedPreferences，无需 DataStore） ─────────────────────────────

/**
 * Star 弹窗状态的本地存储。
 * 文件名：[PREFS_NAME]；键见各 KEY_* 常量。
 */
object StarPromptStore {
    const val PREFS_NAME = "star_prompt"
    const val KEY_SUCCESS_COUNT = "success_count"
    const val KEY_LAST_SHOWN_AT = "last_shown_at"
    const val KEY_LAST_SHOWN_COUNT = "last_shown_count"
    const val KEY_SHOWN_ONCE = "shown_once"
    const val KEY_DISMISSED_FOREVER = "dismissed_forever"

    private fun prefs(context: Context): SharedPreferences =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private fun read(prefs: SharedPreferences): StarPromptState = StarPromptState(
        successCount = prefs.getInt(KEY_SUCCESS_COUNT, 0),
        lastShownAtMs = prefs.getLong(KEY_LAST_SHOWN_AT, 0L),
        lastShownSuccessCount = prefs.getInt(KEY_LAST_SHOWN_COUNT, 0),
        shownOnce = prefs.getBoolean(KEY_SHOWN_ONCE, false),
        dismissedForever = prefs.getBoolean(KEY_DISMISSED_FOREVER, false),
    )

    private fun write(prefs: SharedPreferences, state: StarPromptState) {
        prefs.edit()
            .putInt(KEY_SUCCESS_COUNT, state.successCount)
            .putLong(KEY_LAST_SHOWN_AT, state.lastShownAtMs)
            .putInt(KEY_LAST_SHOWN_COUNT, state.lastShownSuccessCount)
            .putBoolean(KEY_SHOWN_ONCE, state.shownOnce)
            .putBoolean(KEY_DISMISSED_FOREVER, state.dismissedForever)
            .apply()
    }

    /**
     * 在「下载成功」时调用：读取状态 → 策略判定 → 写回 → 返回此刻是否应弹窗。
     * 注意：弹窗展示后无需再调用其他方法，策略在返回 true 时已记录本次弹窗时间与计数。
     */
    fun onDownloadSucceeded(context: Context, nowMs: Long = System.currentTimeMillis()): Boolean {
        val p = prefs(context)
        val (next, shouldShow) = StarPromptPolicy.onSuccess(read(p), nowMs)
        write(p, next)
        return shouldShow
    }

    /** 用户选择「不再提示」：永久关闭，仅置位 dismissed_forever，其余计数保留。 */
    fun dismissForever(context: Context) {
        prefs(context).edit().putBoolean(KEY_DISMISSED_FOREVER, true).apply()
    }
}

// ───────────────────────────── UI 层（Compose Material3） ─────────────────────────────

private const val GITHUB_REPO_URL = "https://github.com/huan798/MediaGrab"

private val SUPPORTED_PLATFORMS = listOf(
    "X", "抖音", "B站", "小红书", "快手", "微博", "AcFun", "Pinterest",
    "Pixiv", "头条", "西瓜", "好看", "最右", "皮皮虾", "皮皮搞笑", "微视",
)

/**
 * M3 Expressive 风格「关于与支持点 Star」弹窗：
 * - 顶栏 GitHub 图标主动点击时传入 [manualTrigger] = true：整合功能介绍、15+ 支持平台列表与点 Star 入口；
 * - 下载成功达阈值自动弹出时 [manualTrigger] = false：精简礼貌提示并保留「不再提示」。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun StarPromptDialog(
    onDismiss: () -> Unit,
    onOpenRepo: () -> Unit,
    onNeverShowAgain: () -> Unit = {},
    manualTrigger: Boolean = false,
) {
    val context = LocalContext.current
    val isDark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val cardBg = if (isDark) {
        MaterialTheme.colorScheme.surfaceContainerHigh
    } else {
        MaterialTheme.colorScheme.surfaceContainerLowest
    }
    val versionName = remember {
        runCatching {
            context.packageManager.getPackageInfo(context.packageName, 0).versionName
        }.getOrNull().orEmpty().ifBlank { "1.0.0" }
    }
    val starBtnSource = remember { MutableInteractionSource() }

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
                // 品牌矢量渐变 M+↓ 徽章
                BrandLogoBadge(size = 56.dp)

                Spacer(Modifier.height(12.dp))

                Text(
                    text = if (manualTrigger) "MediaGrab" else "喜欢 MediaGrab 吗？",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.ExtraBold,
                    textAlign = TextAlign.Center,
                )

                Spacer(Modifier.height(6.dp))

                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.72f),
                ) {
                    Text(
                        text = "v$versionName · 免费开源无广告",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                    )
                }

                Spacer(Modifier.height(14.dp))

                // 功能特性与 15+ 支持平台内嵌卡片（从原首屏优雅迁移至此）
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
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                    ) {
                        Text(
                            text = "免登录无水印抓取视频、图集与文章，支持多条链接并发解析、剪贴板自动识别与系统「分享」直达。",
                            style = MaterialTheme.typography.bodySmall,
                            lineHeight = 18.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(Modifier.height(10.dp))
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                            verticalArrangement = Arrangement.spacedBy(5.dp),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            SUPPORTED_PLATFORMS.forEach { name ->
                                Surface(
                                    shape = RoundedCornerShape(999.dp),
                                    color = if (isDark) {
                                        MaterialTheme.colorScheme.surfaceContainerHighest
                                    } else {
                                        MaterialTheme.colorScheme.surfaceContainerLowest
                                    },
                                ) {
                                    Text(
                                        text = name,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Medium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                                    )
                                }
                            }
                        }
                    }
                }

                Spacer(Modifier.height(14.dp))

                Text(
                    text = "如果它帮到了你，欢迎去 GitHub 点一颗 Star 支持项目持续维护！",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )

                Spacer(Modifier.height(16.dp))

                // 主色实心胶囊按钮：去 GitHub 点 Star
                Button(
                    onClick = onOpenRepo,
                    shape = CircleShape,
                    interactionSource = starBtnSource,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(46.dp)
                        .pressScale(starBtnSource),
                ) {
                    Icon(
                        imageVector = Icons.Filled.Star,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = "去 GitHub 点 Star",
                        fontSize = 14.sp,
                        fontWeight = FontWeight.ExtraBold,
                    )
                }

                Spacer(Modifier.height(6.dp))

                // 次级操作行
                Row(
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (!manualTrigger) {
                        TextButton(
                            onClick = onNeverShowAgain,
                            shape = CircleShape,
                        ) {
                            Text(
                                "不再提示",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    TextButton(
                        onClick = onDismiss,
                        shape = CircleShape,
                    ) {
                        Text(
                            text = if (manualTrigger) "关闭" else "稍后再说",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}

/** 用系统浏览器打开 MediaGrab 的 GitHub 仓库；无浏览器等异常静默忽略。 */
fun openGitHubRepo(context: Context) {
    val intent = Intent(Intent.ACTION_VIEW, Uri.parse(GITHUB_REPO_URL))
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    runCatching { context.startActivity(intent) }
}
