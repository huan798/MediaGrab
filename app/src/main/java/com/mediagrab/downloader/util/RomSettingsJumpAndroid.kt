package com.mediagrab.downloader.util

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.util.Log

/** 匿名失败统计的 SharedPreferences 文件名（仅本地，无网络、无设备标识）。 */
const val ROM_JUMP_STATS_PREFS: String = "rom_jump_stats"

/** 功能标识：自启动 / 后台启动管理。 */
const val FEATURE_AUTOSTART: String = "autostart"

/** 功能标识：省电策略 / 电池优化。 */
const val FEATURE_BATTERY: String = "battery"

private const val TAG = "RomSettingsJump"

/**
 * 跳转到本应用的「自启动 / 后台启动管理」页（三级兜底）：
 *   ① 按 [Build.MANUFACTURER] + [Build.VERSION.SDK_INT] 取 [autostartCandidates] 逐个尝试
 *      （显式组件先 getActivityInfo 探测；隐式 Action 先 resolveActivity 探测；存在才 startActivity）
 *   ② 自启动无标准系统页，跳过 ② 直接进入 ③
 *   ③ 最终兜底：ACTION_APPLICATION_DETAILS_SETTINGS（应用详情页，所有 ROM 必有）
 *
 * 每一步 startActivity 抛异常都会继续尝试下一个候选；全部失败时匿名记录一次失败并返回 false。
 * 不会抛出异常，可安全从 Compose 按钮点击（主线程）调用。
 *
 * @return true 表示已成功拉起某个设置页；false 表示三级兜底全部失败（已记录失败次数）。
 */
fun jumpAutostart(context: Context): Boolean = jumpRomSettings(
    context = context,
    feature = FEATURE_AUTOSTART,
    candidates = autostartCandidates(Build.MANUFACTURER, Build.VERSION.SDK_INT),
    standardAction = null,
)

/**
 * 跳转到本应用的「省电策略 / 电池优化」页（三级兜底）：
 *   ① 按 [Build.MANUFACTURER] + [Build.VERSION.SDK_INT] 取 [batteryCandidates] 逐个尝试
 *   ② 标准 Settings 页：Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS（先 resolve 探测）
 *   ③ 最终兜底：ACTION_APPLICATION_DETAILS_SETTINGS（应用详情页）
 *
 * 每一步 startActivity 抛异常都会继续尝试下一个候选；全部失败时匿名记录一次失败并返回 false。
 * 不会抛出异常，可安全从 Compose 按钮点击（主线程）调用。
 *
 * @return true 表示已成功拉起某个设置页；false 表示三级兜底全部失败（已记录失败次数）。
 */
fun jumpBattery(context: Context): Boolean = jumpRomSettings(
    context = context,
    feature = FEATURE_BATTERY,
    candidates = batteryCandidates(Build.MANUFACTURER, Build.VERSION.SDK_INT),
    standardAction = Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS,
)

/**
 * 匿名记录一次 ROM 设置跳转失败（仅本地 SharedPreferences，无网络、无个人数据、无设备标识）。
 * key 形如 "battery:xiaomi"（功能:厂商小写），value 为累计失败次数。
 */
fun recordFailure(context: Context, feature: String, manufacturer: String) {
    val featureKey = feature.trim().lowercase()
    val brandKey = manufacturerStatKey(manufacturer)
    val key = "$featureKey:$brandKey"
    runCatching {
        val appContext = context.applicationContext ?: context
        val prefs = appContext.getSharedPreferences(ROM_JUMP_STATS_PREFS, Context.MODE_PRIVATE)
        val count = prefs.getInt(key, 0) + 1
        prefs.edit().putInt(key, count).apply()
        Log.w(TAG, "ROM 设置跳转失败已记录: $key 累计=$count 次")
    }.onFailure {
        Log.w(TAG, "ROM 设置跳转失败记录写入异常: ${it.message}")
    }
}

private fun jumpRomSettings(
    context: Context,
    feature: String,
    candidates: List<JumpTarget>,
    standardAction: String?,
): Boolean {
    val appContext = context.applicationContext ?: context
    val pm = appContext.packageManager
    val packageName = appContext.packageName
    val appLabel = runCatching {
        pm.getApplicationLabel(appContext.applicationInfo).toString()
    }.getOrNull()?.takeIf { it.isNotBlank() } ?: packageName

    // 探测不到但（Android 11+ 可能因包可见性被隐藏）仍可尝试启动的候选，放到已探测候选之后兜底
    val unverified = ArrayList<Pair<JumpTarget, Intent>>()

    // ① 厂商私有页：先探测存在性，再 startActivity
    for (target in candidates) {
        val intent = buildTargetIntent(target, packageName, appLabel) ?: continue
        if (targetExists(pm, target, intent)) {
            if (startSafely(appContext, intent)) {
                Log.d(TAG, "$feature 命中厂商私有页: ${describe(target)}")
                return true
            }
            continue
        }
        // Android 11+ 包可见性会过滤 getActivityInfo / resolveActivity，可能把真实存在的厂商页误判为不存在；
        // 显式组件或 setPackage 的隐式 Intent 直接 startActivity 是安全的（不存在/未导出会抛异常并被捕获），
        // 故先在 R+ 上留存，等探测通过的候选都失败后再 best-effort 尝试。
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            unverified += target to intent
        }
    }
    for ((target, intent) in unverified) {
        if (startSafely(appContext, intent)) {
            Log.d(TAG, "$feature 命中厂商私有页(探测被包可见性过滤，直接启动成功): ${describe(target)}")
            return true
        }
    }

    // ② 标准 Settings 页（仅电池优化有标准入口；先 resolve 探测存在）
    if (standardAction != null) {
        val standard = Intent(standardAction).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val resolvable = runCatching { standard.resolveActivity(pm) != null }.getOrDefault(false)
        if (resolvable) {
            if (startSafely(appContext, standard)) {
                Log.d(TAG, "$feature 命中标准设置页: $standardAction")
                return true
            }
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            // 同样防止包可见性误判：标准 Action 明确、无副作用，best-effort 直接启动一次
            if (startSafely(appContext, standard)) {
                Log.d(TAG, "$feature 命中标准设置页(探测为 null，直接启动成功): $standardAction")
                return true
            }
        }
    }

    // ③ 最终兜底：应用详情页（ACTION_APPLICATION_DETAILS_SETTINGS）
    val details = Intent(
        Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
        Uri.parse("package:$packageName"),
    ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    if (startSafely(appContext, details)) {
        Log.d(TAG, "$feature 命中应用详情页兜底")
        return true
    }

    // 三级全部失败：匿名记录（仅品牌字符串 + 次数）
    Log.w(TAG, "$feature 全部候选跳转失败: manufacturer=${Build.MANUFACTURER} sdk=${Build.VERSION.SDK_INT}")
    recordFailure(appContext, feature, Build.MANUFACTURER)
    return false
}

/** 把纯数据 [JumpTarget] 转成可执行 Intent：替换 extras 占位符、补 FLAG_ACTIVITY_NEW_TASK。 */
private fun buildTargetIntent(target: JumpTarget, packageName: String, appLabel: String): Intent? {
    val extras = resolveExtras(target.extras, packageName, appLabel)
    return when (target) {
        is JumpTarget.Component -> {
            if (target.pkg.isBlank() || target.cls.isBlank()) return null
            Intent().setComponent(ComponentName(target.pkg, target.cls)).apply {
                extras.forEach { (key, value) -> putExtra(key, value) }
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        }
        is JumpTarget.Action -> {
            if (target.action.isBlank()) return null
            Intent(target.action).apply {
                if (!target.pkg.isNullOrBlank()) setPackage(target.pkg)
                // 魅族 SHOW_APPSEC 等隐式页需要 DEFAULT 分类才能被解析
                addCategory(Intent.CATEGORY_DEFAULT)
                extras.forEach { (key, value) -> putExtra(key, value) }
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        }
    }
}

/** 候选存在性探测：显式组件用 getActivityInfo；隐式 Action 用 resolveActivity。 */
private fun targetExists(pm: PackageManager, target: JumpTarget, intent: Intent): Boolean =
    runCatching {
        when (target) {
            is JumpTarget.Component -> pm.getActivityInfo(ComponentName(target.pkg, target.cls), 0)
            is JumpTarget.Action -> intent.resolveActivity(pm) ?: error("no activity")
        }
    }.isSuccess

private fun startSafely(context: Context, intent: Intent): Boolean =
    runCatching { context.startActivity(intent) }
        .onFailure { err ->
            Log.d(TAG, "startActivity 失败(${err.javaClass.simpleName}): ${describe(intent)}")
        }
        .isSuccess

private fun describe(target: JumpTarget): String = when (target) {
    is JumpTarget.Component -> "${target.pkg}/${target.cls}"
    is JumpTarget.Action -> target.pkg?.let { "${target.action} (pkg=$it)" } ?: target.action
}

private fun describe(intent: Intent): String = when {
    intent.component != null -> "${intent.component?.packageName}/${intent.component?.className}"
    intent.action != null -> "${intent.action} (pkg=${intent.getPackage()})"
    else -> intent.toString()
}
