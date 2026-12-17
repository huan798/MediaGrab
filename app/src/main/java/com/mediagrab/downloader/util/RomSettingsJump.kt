package com.mediagrab.downloader.util

/**
 * 国产 ROM 设置跳转：纯逻辑层（只依赖 Kotlin 标准库，**不 import android.\***，
 * 可在普通 JVM JUnit 下直接运行）。
 *
 * 职责：按 Build.MANUFACTURER / Build.VERSION.SDK_INT 维护厂商私有设置页候选表；
 * 真正的探测、Intent 构造与 startActivity 在 RomSettingsJumpAndroid.kt 中完成。
 *
 * 三级兜底由 Android 层执行：
 *   ① 厂商私有页（本文件给出的候选，按顺序逐个尝试）
 *   ② 标准 Settings 页（仅电池优化有：Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS）
 *   ③ 应用详情页（Settings.ACTION_APPLICATION_DETAILS_SETTINGS，所有 ROM 必有）
 */

/** extras 占位符：Android 层替换为当前应用包名（context.packageName）。 */
const val PLACEHOLDER_PACKAGE: String = "{package}"

/** extras 占位符：Android 层替换为当前应用名称（PackageManager.getApplicationLabel）。 */
const val PLACEHOLDER_LABEL: String = "{label}"

/**
 * 厂商私有设置页的跳转目标（纯数据模型）。
 *
 * - [Component]：显式 Activity 组件；Android 层先用
 *   `packageManager.getActivityInfo(ComponentName(pkg, cls), 0)` 探测存在性。
 * - [Action]：隐式 Action（可带限定包名 pkg）；Android 层用
 *   `Intent(action).setPackage(pkg)` + `resolveActivity(pm)` 探测存在性，
 *   并附加 `Intent.CATEGORY_DEFAULT`（魅族 SHOW_APPSEC 等隐式页需要）。
 *
 * [extras] 的 value 允许包含 [PLACEHOLDER_PACKAGE] / [PLACEHOLDER_LABEL] 占位符，
 * 由 Android 层通过 [resolveExtras] 统一替换后写入 Intent；
 * 不包含占位符的普通键值原样写入。
 */
sealed interface JumpTarget {
    val extras: Map<String, String>

    data class Component(
        val pkg: String,
        val cls: String,
        override val extras: Map<String, String> = emptyMap(),
    ) : JumpTarget

    data class Action(
        val action: String,
        val pkg: String? = null,
        override val extras: Map<String, String> = emptyMap(),
    ) : JumpTarget
}

/**
 * 把 extras 中的 [PLACEHOLDER_PACKAGE] / [PLACEHOLDER_LABEL] 占位符替换为真实值。
 * 纯字符串替换、不修改入参，便于 JVM 单测。
 */
fun resolveExtras(
    extras: Map<String, String>,
    packageName: String,
    appLabel: String,
): Map<String, String> = extras.mapValues { (_, value) ->
    value
        .replace(PLACEHOLDER_PACKAGE, packageName)
        .replace(PLACEHOLDER_LABEL, appLabel)
}

/** 厂商名归一化：去首尾空白 + 小写（Build.MANUFACTURER 实际大小写混杂，如 "Xiaomi"/"HUAWEI"/"iQOO"）。 */
private fun normalizeManufacturer(manufacturer: String): String = manufacturer.trim().lowercase()

/**
 * 匿名失败统计使用的品牌键：仅 [manufacturer] 去空白小写后的字符串（空值记 "unknown"）。
 * 不含任何设备标识 / 个人数据，用于拼 SharedPreferences key（如 "battery:xiaomi"）。
 */
fun manufacturerStatKey(manufacturer: String): String =
    normalizeManufacturer(manufacturer).ifEmpty { "unknown" }

/**
 * 自启动 / 后台启动管理页候选（按优先级从高到低）。
 *
 * @param manufacturer 传 `Build.MANUFACTURER`；大小写与首尾空白不敏感，支持子品牌：
 *   xiaomi/redmi/poco、huawei、honor、oppo/oneplus/realme、vivo/iqoo、meizu、samsung。
 * @param sdkInt 传 `Build.VERSION.SDK_INT`；用于区分 EMUI/MagicOS/ColorOS 等版本差异的候选顺序。
 * @return 厂商私有页候选；samsung 与未识别厂商返回空列表（Android 层直接走应用详情页兜底）。
 */
fun autostartCandidates(manufacturer: String, sdkInt: Int): List<JumpTarget> =
    when (normalizeManufacturer(manufacturer)) {
        "xiaomi", "redmi", "poco" -> xiaomiAutostartCandidates()
        "huawei" -> huaweiAutostartCandidates(sdkInt)
        "honor" -> honorAutostartCandidates(sdkInt)
        "oppo", "oneplus", "realme" -> oppoAutostartCandidates(sdkInt)
        "vivo", "iqoo" -> vivoAutostartCandidates()
        "meizu" -> meizuAutostartCandidates()
        "samsung" -> emptyList() // 三星无面向第三方的自启动管理页，走标准兜底
        else -> emptyList()
    }

/**
 * 省电策略 / 电池优化页候选（按优先级从高到低）。
 *
 * @param manufacturer 传 `Build.MANUFACTURER`；大小写与首尾空白不敏感，支持子品牌：
 *   xiaomi/redmi/poco、huawei、honor、oppo/oneplus/realme、vivo/iqoo、meizu、samsung。
 * @param sdkInt 传 `Build.VERSION.SDK_INT`；用于区分 HyperOS/MIUI、MagicOS、ColorOS 12+ 等候选差异。
 * @return 厂商私有页候选；未识别厂商返回空列表（Android 层走标准电池优化页 / 应用详情页兜底）。
 */
fun batteryCandidates(manufacturer: String, sdkInt: Int): List<JumpTarget> =
    when (normalizeManufacturer(manufacturer)) {
        "xiaomi", "redmi", "poco" -> xiaomiBatteryCandidates()
        "huawei" -> listOf(huaweiPowerManager)
        "honor" -> honorBatteryCandidates(sdkInt)
        "oppo", "oneplus", "realme" -> oppoBatteryCandidates(sdkInt)
        "vivo", "iqoo" -> vivoBatteryCandidates()
        "meizu" -> meizuBatteryCandidates()
        "samsung" -> samsungBatteryCandidates()
        else -> emptyList()
    }

// ---------------------------------------------------------------------------
// 自启动候选
// ---------------------------------------------------------------------------

// 小米 / Redmi / POCO（MIUI 与 HyperOS）
private fun xiaomiAutostartCandidates(): List<JumpTarget> = listOf(
    // MIUI/HyperOS 安全中心「自启动管理」列表页（社区多年通用首选：getActivity、juejin 2022、CSDN 保活清单）
    JumpTarget.Component(
        "com.miui.securitycenter",
        "com.miui.permcenter.autostart.AutoStartManagementActivity",
    ),
    // MIUI 权限编辑页隐式入口（「自启动管理」入口改版 / 首选被裁剪时兜底；extra_pkgname 指定本应用）
    JumpTarget.Action(
        "miui.intent.action.APP_PERM_EDITOR",
        pkg = "com.miui.securitycenter",
        extras = mapOf("extra_pkgname" to PLACEHOLDER_PACKAGE),
    ),
)

// 华为（EMUI / HarmonyOS）：按 SDK 版本调整候选优先顺序
private fun huaweiAutostartCandidates(sdkInt: Int): List<JumpTarget> {
    // EMUI 9+ / HarmonyOS（Android 9+）手机管家「应用启动管理」列表（真机验证最多）
    val startupNormal = JumpTarget.Component(
        "com.huawei.systemmanager",
        "com.huawei.systemmanager.startupmgr.ui.StartupNormalAppListActivity",
    )
    // EMUI 8（Android 8）手机管家「启动管理」（juejin 2022 适配表：sdk 26-27 优先）
    val startupAppControl = JumpTarget.Component(
        "com.huawei.systemmanager",
        "com.huawei.systemmanager.appcontrol.activity.StartupAppControlActivity",
    )
    // EMUI 4/5「受保护应用」（锁屏后继续运行白名单；旧版自启动入口）
    val protect = JumpTarget.Component(
        "com.huawei.systemmanager",
        "com.huawei.systemmanager.optimize.process.ProtectActivity",
    )
    // EMUI 5 及以下「开机启动」管理页（其它候选都不可用时的旧版兜底）
    val bootStart = JumpTarget.Component(
        "com.huawei.systemmanager",
        "com.huawei.systemmanager.optimize.bootstart.BootStartActivity",
    )
    return when {
        sdkInt >= 28 -> listOf(startupNormal, startupAppControl, protect, bootStart)
        sdkInt >= 26 -> listOf(startupAppControl, startupNormal, protect, bootStart)
        else -> listOf(protect, startupNormal, startupAppControl, bootStart)
    }
}

// 荣耀：新荣耀 MagicOS 用 com.hihonor.systemmanager，独立前（EMUI 时期）沿用 com.huawei.systemmanager
private fun honorAutostartCandidates(sdkInt: Int): List<JumpTarget> {
    // MagicOS 6+（Android 12+）系统管家「应用启动管理」列表（hihonor 新包名；MaaEnd issue / CSDN 2024 清单）
    val honorStartupNormal = JumpTarget.Component(
        "com.hihonor.systemmanager",
        "com.hihonor.systemmanager.startupmgr.ui.StartupNormalAppListActivity",
    )
    // 新荣耀 MagicOS 早期启动管理页（CSDN 2024 清单）
    val honorStartupAppControl = JumpTarget.Component(
        "com.hihonor.systemmanager",
        "com.hihonor.systemmanager.appcontrol.activity.StartupAppControlActivity",
    )
    // 老荣耀（EMUI）手机管家「应用启动管理」
    val huaweiStartupNormal = JumpTarget.Component(
        "com.huawei.systemmanager",
        "com.huawei.systemmanager.startupmgr.ui.StartupNormalAppListActivity",
    )
    // 老荣耀（EMUI 8）启动管理
    val huaweiStartupAppControl = JumpTarget.Component(
        "com.huawei.systemmanager",
        "com.huawei.systemmanager.appcontrol.activity.StartupAppControlActivity",
    )
    // 老荣耀（EMUI 4/5）受保护应用
    val huaweiProtect = JumpTarget.Component(
        "com.huawei.systemmanager",
        "com.huawei.systemmanager.optimize.process.ProtectActivity",
    )
    return if (sdkInt >= 31) {
        // MagicOS 6 起（Android 12+）优先尝试 hihonor 新包名
        listOf(
            honorStartupNormal,
            honorStartupAppControl,
            huaweiStartupNormal,
            huaweiStartupAppControl,
            huaweiProtect,
        )
    } else {
        listOf(
            huaweiStartupNormal,
            huaweiStartupAppControl,
            honorStartupNormal,
            honorStartupAppControl,
            huaweiProtect,
        )
    }
}

// OPPO / OnePlus / realme（ColorOS / realme UI）：三家共用 ColorOS 安全中心组件
private fun oppoAutostartCandidates(sdkInt: Int): List<JumpTarget> {
    // ColorOS 3-5 安全中心「自启动管理」（getActivity、juejin 2022、CSDN 高频验证）
    val colorosPermissionStartup = JumpTarget.Component(
        "com.coloros.safecenter",
        "com.coloros.safecenter.permission.startup.StartupAppListActivity",
    )
    // ColorOS 5.2+/6/7「自启动管理」（juejin 2022 适配表：sdk>=26 优先；腾讯云厂商清单同款）
    val colorosStartupApp = JumpTarget.Component(
        "com.coloros.safecenter",
        "com.coloros.safecenter.startupapp.StartupAppListActivity",
    )
    // 旧版 ColorOS 2.x/3.0 安全中心「自启动管理」（CSDN 2018/2024 清单）
    val oppoSafeStartup = JumpTarget.Component(
        "com.oppo.safe",
        "com.oppo.safe.permission.startup.StartupAppListActivity",
    )
    // ColorOS 12+（Android 12+）新安全中心包 com.oplus.safecenter 的启动管理列表（CSDN 2024 清单）
    val oplusStartup = JumpTarget.Component(
        "com.oplus.safecenter",
        "com.oplus.safecenter.startupapp.view.StartupAppListActivity",
    )
    // 旧版手机管家「耗电保护」页（含自启动 / 后台冻结入口；前几项失效时兜底）
    val oppoGuard = JumpTarget.Component(
        "com.coloros.oppoguardelf",
        "com.coloros.powermanager.fuelgaue.PowerUsageModelActivity",
    )
    return if (sdkInt >= 31) {
        listOf(colorosPermissionStartup, colorosStartupApp, oplusStartup, oppoSafeStartup, oppoGuard)
    } else {
        listOf(colorosPermissionStartup, colorosStartupApp, oppoSafeStartup, oppoGuard)
    }
}

// vivo / iQOO（Funtouch OS / OriginOS）：i管家与权限管理两套组件并存
private fun vivoAutostartCandidates(): List<JumpTarget> = listOf(
    // Funtouch OS 2.x/3.x i管家「加速白名单」（老版本自启动入口；社区长期验证）
    JumpTarget.Component("com.iqoo.secure", "com.iqoo.secure.ui.phoneoptimize.AddWhiteListActivity"),
    // Funtouch OS 3+/OriginOS「自启动管理」（juejin 2022 / CSDN 2024 清单主入口）
    JumpTarget.Component(
        "com.vivo.permissionmanager",
        "com.vivo.permissionmanager.activity.BgStartUpManagerActivity",
    ),
    // 部分 Funtouch 版本 i管家自启动页（CSDN 2024 清单；类名无 Activity 后缀）
    JumpTarget.Component("com.iqoo.secure", "com.iqoo.secure.ui.phoneoptimize.BgStartUpManager"),
    // Funtouch OS 权限页（内有自启动标签；juejin 2022 sdk>=26 备选）
    JumpTarget.Component(
        "com.vivo.permissionmanager",
        "com.vivo.permissionmanager.activity.PurviewTabActivity",
    ),
    // 旧版 i管家权限页（CSDN 2024 清单）
    JumpTarget.Component("com.iqoo.secure", "com.iqoo.secure.safeguard.PurviewTabActivity"),
)

// 魅族（Flyme）
private fun meizuAutostartCandidates(): List<JumpTarget> = listOf(
    // Flyme 安全中心「后台管理 / 自启动」隐式入口（魅族通用做法；packageName 指定本应用，部分版本需 DEFAULT 分类）
    JumpTarget.Action(
        "com.meizu.safe.security.SHOW_APPSEC",
        pkg = "com.meizu.safe",
        extras = mapOf("packageName" to PLACEHOLDER_PACKAGE),
    ),
    // Flyme 6/7 手机管家权限管理主页（SHOW_APPSEC 被改版/失效时进入「后台管理」）
    JumpTarget.Component("com.meizu.safe", "com.meizu.safe.permission.PermissionMainActivity"),
    // 旧版 Flyme 手机管家「后台管理」页（社区 2021/2024 清单）
    JumpTarget.Component("com.meizu.safe", "com.meizu.safe.permission.SmartBGActivity"),
)

// ---------------------------------------------------------------------------
// 省电策略 / 电池优化候选
// ---------------------------------------------------------------------------

// 小米 / Redmi / POCO：保留 MainActivity 现有两枚且顺序不变（均需 package_name、package_label）
private fun xiaomiBatteryCandidates(): List<JumpTarget> = listOf(
    // HyperOS 安全中心「省电策略」详情页（现有首选；真机实测直达，extras 需 package_name、package_label）
    JumpTarget.Component(
        "com.miui.securitycenter",
        "com.miui.powercenter.legacypowerrank.PowerDetailActivity",
        extras = mapOf(
            "package_name" to PLACEHOLDER_PACKAGE,
            "package_label" to PLACEHOLDER_LABEL,
        ),
    ),
    // MIUI 12-13 powerkeeper「应用智能省电」配置页（现有次选；extras 需 package_name、package_label）
    JumpTarget.Component(
        "com.miui.powerkeeper",
        "com.miui.powerkeeper.ui.HiddenAppsConfigActivity",
        extras = mapOf(
            "package_name" to PLACEHOLDER_PACKAGE,
            "package_label" to PLACEHOLDER_LABEL,
        ),
    ),
)

// 华为（EMUI 5-9）手机管家「省电管理 / 电池」页（StackOverflow / XDA 验证）
private val huaweiPowerManager = JumpTarget.Component(
    "com.huawei.systemmanager",
    "com.huawei.systemmanager.power.ui.HwPowerManagerActivity",
)

// 荣耀：新荣耀 MagicOS 用 hihonor 包，老荣耀用华为手机管家
private fun honorBatteryCandidates(sdkInt: Int): List<JumpTarget> {
    // MagicOS「电池 / 省电管理」页（CSDN 2024 耗电清单，hihonor 新包名同名 Activity）
    val honorPower = JumpTarget.Component(
        "com.hihonor.systemmanager",
        "com.hihonor.systemmanager.power.ui.HwPowerManagerActivity",
    )
    // 老荣耀（EMUI）手机管家省电管理页
    val huaweiPower = JumpTarget.Component(
        "com.huawei.systemmanager",
        "com.huawei.systemmanager.power.ui.HwPowerManagerActivity",
    )
    return if (sdkInt >= 31) listOf(honorPower, huaweiPower) else listOf(huaweiPower, honorPower)
}

// OPPO / OnePlus / realme（ColorOS）：oppoguardelf 老电池组件 + oplus.battery 新电池组件
private fun oppoBatteryCandidates(sdkInt: Int): List<JumpTarget> {
    // ColorOS 3-7 手机管家「应用耗电管理 / 耗电保护」页（社区验证最多；可设后台冻结/允许后台运行）
    val powerUsageModel = JumpTarget.Component(
        "com.coloros.oppoguardelf",
        "com.coloros.powermanager.fuelgaue.PowerUsageModelActivity",
    )
    // ColorOS 3-7「省电管理 / 耗电排行」页（CSDN 2024 耗电清单备选）
    val powerConsumption = JumpTarget.Component(
        "com.coloros.oppoguardelf",
        "com.coloros.powermanager.fuelgaue.PowerConsumptionActivity",
    )
    // ColorOS 12+（Android 12+）电池应用耗电管理页（CSDN 2024 清单；可能 not exported，startActivity 失败自动跳过）
    val oplusPowerControl = JumpTarget.Component(
        "com.oplus.battery",
        "com.oplus.powermanager.fuelgaue.PowerControlActivity",
    )
    return if (sdkInt >= 31) {
        listOf(powerUsageModel, powerConsumption, oplusPowerControl)
    } else {
        listOf(powerUsageModel, powerConsumption)
    }
}

// vivo / iQOO：后台高耗电管理 + i管家省电管理
private fun vivoBatteryCandidates(): List<JumpTarget> = listOf(
    // Funtouch/OriginOS「后台高耗电」管理页（juejin 2020 / CSDN 2024 清单；控制允许后台高耗电）
    JumpTarget.Component(
        "com.vivo.abe",
        "com.vivo.applicationbehaviorengine.ui.ExcessivePowerManagerActivity",
    ),
    // i管家「省电管理」页（CSDN 2024 耗电清单备选）
    JumpTarget.Component("com.iqoo.powersaving", "com.iqoo.powersaving.PowerSavingManagerActivity"),
)

// 魅族（Flyme）：待机耗电管理 + 安全中心兜底
private fun meizuBatteryCandidates(): List<JumpTarget> = listOf(
    // Flyme 手机管家「待机耗电管理」页（juejin 2020 保活清单；管理后台高耗电应用）
    JumpTarget.Component("com.meizu.safe", "com.meizu.safe.powerui.PowerAppPermissionActivity"),
    // Flyme 安全中心应用权限页（待机耗电页失效时兜底，内含后台管理入口）
    JumpTarget.Action(
        "com.meizu.safe.security.SHOW_APPSEC",
        pkg = "com.meizu.safe",
        extras = mapOf("packageName" to PLACEHOLDER_PACKAGE),
    ),
)

// 三星（One UI / 旧版 TouchWiz）：设备维护 → 电池
private fun samsungBatteryCandidates(): List<JumpTarget> = listOf(
    // One UI 设备维护「电池」页（StackOverflow 验证，com.samsung.android.lool 新包名）
    JumpTarget.Component(
        "com.samsung.android.lool",
        "com.samsung.android.sm.ui.battery.BatteryActivity",
    ),
    // 旧版三星设备维护「电池」页（StackOverflow 清单）
    JumpTarget.Component(
        "com.samsung.android.lool",
        "com.samsung.android.sm.battery.ui.BatteryActivity",
    ),
    // 国行旧版三星智能管理器电池页（com.samsung.android.sm_cn 包；juejin 2020 / CSDN 清单）
    JumpTarget.Component(
        "com.samsung.android.sm_cn",
        "com.samsung.android.sm.ui.battery.BatteryActivity",
    ),
)
