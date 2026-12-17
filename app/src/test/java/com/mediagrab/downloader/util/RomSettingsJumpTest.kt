package com.mediagrab.downloader.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * RomSettingsJump 纯逻辑层单测：不触碰任何 android.* 类，普通 JVM JUnit 直接运行。
 */
class RomSettingsJumpTest {

    // ------------------------------------------------------------------
    // 小米 / Redmi / POCO
    // ------------------------------------------------------------------

    @Test
    fun xiaomiAutostartFirstIsAutoStartManagementActivity() {
        val brands = listOf("Xiaomi", "xiaomi", "XIAOMI", "Redmi", "redmi", "POCO", "poco", "  PocO  ")
        for (brand in brands) {
            for (sdk in listOf(26, 30, 33, 35)) {
                val list = autostartCandidates(brand, sdk)
                assertTrue("$brand 自启动候选不应为空", list.isNotEmpty())
                assertEquals(
                    JumpTarget.Component(
                        "com.miui.securitycenter",
                        "com.miui.permcenter.autostart.AutoStartManagementActivity",
                    ),
                    list.first(),
                )
            }
        }
    }

    @Test
    fun xiaomiAutostartSecondIsAppPermEditorActionWithPkgPlaceholder() {
        val list = autostartCandidates("Xiaomi", 34)
        assertTrue("小米自启动至少应有 2 条候选", list.size >= 2)
        val second = list[1]
        assertTrue("第二条应为隐式 Action", second is JumpTarget.Action)
        second as JumpTarget.Action
        assertEquals("miui.intent.action.APP_PERM_EDITOR", second.action)
        assertEquals("com.miui.securitycenter", second.pkg)
        assertEquals(mapOf("extra_pkgname" to PLACEHOLDER_PACKAGE), second.extras)
    }

    @Test
    fun xiaomiBatteryKeepsExistingTwoCandidatesInOrderWithExtrasPlaceholders() {
        for (brand in listOf("Xiaomi", "XIAOMI", "Redmi", "POCO")) {
            for (sdk in listOf(26, 30, 33, 34, 35)) {
                val list = batteryCandidates(brand, sdk)
                assertTrue("$brand 省电候选至少应保留现有 2 条", list.size >= 2)

                val first = list[0] as JumpTarget.Component
                assertEquals("com.miui.securitycenter", first.pkg)
                assertEquals("com.miui.powercenter.legacypowerrank.PowerDetailActivity", first.cls)
                assertEquals(
                    mapOf("package_name" to PLACEHOLDER_PACKAGE, "package_label" to PLACEHOLDER_LABEL),
                    first.extras,
                )

                val second = list[1] as JumpTarget.Component
                assertEquals("com.miui.powerkeeper", second.pkg)
                assertEquals("com.miui.powerkeeper.ui.HiddenAppsConfigActivity", second.cls)
                assertEquals(
                    mapOf("package_name" to PLACEHOLDER_PACKAGE, "package_label" to PLACEHOLDER_LABEL),
                    second.extras,
                )
            }
        }
    }

    @Test
    fun xiaomiSubBrandsShareSameCandidateLists() {
        for (sdk in listOf(26, 33, 35)) {
            assertEquals(autostartCandidates("Xiaomi", sdk), autostartCandidates("Redmi", sdk))
            assertEquals(autostartCandidates("Xiaomi", sdk), autostartCandidates("POCO", sdk))
            assertEquals(batteryCandidates("Xiaomi", sdk), batteryCandidates("Redmi", sdk))
            assertEquals(batteryCandidates("Xiaomi", sdk), batteryCandidates("POCO", sdk))
        }
    }

    // ------------------------------------------------------------------
    // 华为 / 荣耀
    // ------------------------------------------------------------------

    @Test
    fun huaweiAutostartOrderVariesBySdk() {
        val allTypes = setOf(
            "com.huawei.systemmanager.startupmgr.ui.StartupNormalAppListActivity",
            "com.huawei.systemmanager.appcontrol.activity.StartupAppControlActivity",
            "com.huawei.systemmanager.optimize.process.ProtectActivity",
        )
        for (sdk in listOf(23, 26, 27, 28, 30, 33, 35)) {
            val list = autostartCandidates("HUAWEI", sdk)
            assertTrue(list.size >= 3)
            assertTrue("HUAWEI 候选应全部指向 com.huawei.systemmanager", list.all { it is JumpTarget.Component && it.pkg == "com.huawei.systemmanager" })
            val classes = list.map { (it as JumpTarget.Component).cls }.toSet()
            assertTrue("sdk=$sdk 应包含三条核心启动管理候选: $classes", classes.containsAll(allTypes))
        }

        // Android 9+（EMUI 9+/HarmonyOS）首选应用启动管理列表
        assertEquals(
            "com.huawei.systemmanager.startupmgr.ui.StartupNormalAppListActivity",
            (autostartCandidates("huawei", 33).first() as JumpTarget.Component).cls,
        )
        assertEquals(
            "com.huawei.systemmanager.startupmgr.ui.StartupNormalAppListActivity",
            (autostartCandidates("Huawei", 28).first() as JumpTarget.Component).cls,
        )
        // Android 8（EMUI 8）首选启动管理 StartupAppControlActivity
        assertEquals(
            "com.huawei.systemmanager.appcontrol.activity.StartupAppControlActivity",
            (autostartCandidates("huawei", 26).first() as JumpTarget.Component).cls,
        )
        // 老 EMUI 首选受保护应用
        assertEquals(
            "com.huawei.systemmanager.optimize.process.ProtectActivity",
            (autostartCandidates("huawei", 23).first() as JumpTarget.Component).cls,
        )
        // 同一版本候选顺序确定且唯一
        assertEquals(autostartCandidates("huawei", 33), autostartCandidates("HUAWEI", 33))
    }

    @Test
    fun honorAutostartPrefersHihonorPackageOnMagicOs() {
        val newSdk = autostartCandidates("HONOR", 33)
        assertTrue(newSdk.isNotEmpty())
        val first = newSdk.first() as JumpTarget.Component
        assertEquals("com.hihonor.systemmanager", first.pkg)
        assertEquals("com.hihonor.systemmanager.startupmgr.ui.StartupNormalAppListActivity", first.cls)
        assertTrue(
            "新荣耀候选应包含 hihonor 启动管理页",
            newSdk.any {
                it is JumpTarget.Component &&
                    it.pkg == "com.hihonor.systemmanager" &&
                    it.cls == "com.hihonor.systemmanager.appcontrol.activity.StartupAppControlActivity"
            },
        )
        assertTrue(
            "新荣耀应保留华为包兜底（老荣耀机型）",
            newSdk.any { it is JumpTarget.Component && it.pkg == "com.huawei.systemmanager" },
        )

        // Android 11 及以下旧荣耀优先华为包
        val oldSdk = autostartCandidates("Honor", 30)
        val oldFirst = oldSdk.first() as JumpTarget.Component
        assertEquals("com.huawei.systemmanager", oldFirst.pkg)
        assertEquals("com.huawei.systemmanager.startupmgr.ui.StartupNormalAppListActivity", oldFirst.cls)
        assertTrue(oldSdk.any { it is JumpTarget.Component && it.pkg == "com.hihonor.systemmanager" })

        // 大小写不敏感
        assertEquals(newSdk, autostartCandidates("honor", 33))
        assertEquals(newSdk, autostartCandidates("  Honor ", 33))
    }

    @Test
    fun huaweiBatteryUsesPowerManagerActivity() {
        for (brand in listOf("huawei", "HUAWEI", "Huawei")) {
            val list = batteryCandidates(brand, 33)
            assertTrue(list.isNotEmpty())
            val first = list.first() as JumpTarget.Component
            assertEquals("com.huawei.systemmanager", first.pkg)
            assertEquals("com.huawei.systemmanager.power.ui.HwPowerManagerActivity", first.cls)
        }
    }

    @Test
    fun honorBatteryPrefersHihonorPackageOnNewSdk() {
        val newList = batteryCandidates("HONOR", 33)
        assertTrue(newList.size >= 2)
        val newFirst = newList.first() as JumpTarget.Component
        assertEquals("com.hihonor.systemmanager", newFirst.pkg)
        assertEquals("com.hihonor.systemmanager.power.ui.HwPowerManagerActivity", newFirst.cls)
        assertTrue(newList.any { it is JumpTarget.Component && it.pkg == "com.huawei.systemmanager" })

        val oldList = batteryCandidates("honor", 30)
        val oldFirst = oldList.first() as JumpTarget.Component
        assertEquals("com.huawei.systemmanager", oldFirst.pkg)
        assertEquals("com.huawei.systemmanager.power.ui.HwPowerManagerActivity", oldFirst.cls)
    }

    // ------------------------------------------------------------------
    // OPPO / OnePlus / realme
    // ------------------------------------------------------------------

    @Test
    fun oppoFamilyAutostartCandidatesAndOrder() {
        for (brand in listOf("OPPO", "oppo", "OnePlus", "oneplus", "ONEPLUS", "realme", "Realme", " realme ")) {
            val list = autostartCandidates(brand, 33)
            assertTrue("$brand 自启动候选不应为空", list.isNotEmpty())

            val first = list[0] as JumpTarget.Component
            assertEquals("com.coloros.safecenter", first.pkg)
            assertEquals("com.coloros.safecenter.permission.startup.StartupAppListActivity", first.cls)

            val second = list[1] as JumpTarget.Component
            assertEquals("com.coloros.safecenter", second.pkg)
            assertEquals("com.coloros.safecenter.startupapp.StartupAppListActivity", second.cls)

            assertTrue(
                "应包含旧版 com.oppo.safe 自启动页",
                list.any {
                    it is JumpTarget.Component &&
                        it.pkg == "com.oppo.safe" &&
                        it.cls == "com.oppo.safe.permission.startup.StartupAppListActivity"
                },
            )
            assertTrue(
                "应包含 com.coloros.oppoguardelf 兜底页",
                list.any {
                    it is JumpTarget.Component &&
                        it.pkg == "com.coloros.oppoguardelf" &&
                        it.cls == "com.coloros.powermanager.fuelgaue.PowerUsageModelActivity"
                },
            )
            // Android 12+ 增加 ColorOS 12+ 新安全中心包候选
            assertTrue(
                "sdk=33 应包含 com.oplus.safecenter 自启动候选",
                list.any { it is JumpTarget.Component && it.pkg == "com.oplus.safecenter" },
            )
        }

        // 子品牌复用 ColorOS 同一套候选
        for (sdk in listOf(26, 30, 33, 35)) {
            assertEquals(autostartCandidates("OPPO", sdk), autostartCandidates("OnePlus", sdk))
            assertEquals(autostartCandidates("OPPO", sdk), autostartCandidates("realme", sdk))
            assertEquals(batteryCandidates("OPPO", sdk), batteryCandidates("OnePlus", sdk))
            assertEquals(batteryCandidates("OPPO", sdk), batteryCandidates("realme", sdk))
        }
    }

    @Test
    fun oppoBatteryCandidatesAndOrder() {
        val old = batteryCandidates("OPPO", 30)
        assertEquals(2, old.size)
        val first = old[0] as JumpTarget.Component
        assertEquals("com.coloros.oppoguardelf", first.pkg)
        assertEquals("com.coloros.powermanager.fuelgaue.PowerUsageModelActivity", first.cls)
        val second = old[1] as JumpTarget.Component
        assertEquals("com.coloros.oppoguardelf", second.pkg)
        assertEquals("com.coloros.powermanager.fuelgaue.PowerConsumptionActivity", second.cls)

        val new = batteryCandidates("OnePlus", 33)
        assertTrue("Android 12+ 应增加 com.oplus.battery 耗电管理候选", new.size > old.size)
        assertTrue(
            new.any {
                it is JumpTarget.Component &&
                    it.pkg == "com.oplus.battery" &&
                    it.cls == "com.oplus.powermanager.fuelgaue.PowerControlActivity"
            },
        )
    }

    // ------------------------------------------------------------------
    // vivo / iQOO
    // ------------------------------------------------------------------

    @Test
    fun vivoFamilyAutostartCandidatesAndOrder() {
        for (brand in listOf("vivo", "VIVO", "iQOO", "iqoo", "IQOO", " iQoo ")) {
            val list = autostartCandidates(brand, 33)
            assertTrue(list.size >= 4)

            val first = list[0] as JumpTarget.Component
            assertEquals("com.iqoo.secure", first.pkg)
            assertEquals("com.iqoo.secure.ui.phoneoptimize.AddWhiteListActivity", first.cls)

            val second = list[1] as JumpTarget.Component
            assertEquals("com.vivo.permissionmanager", second.pkg)
            assertEquals(
                "com.vivo.permissionmanager.activity.BgStartUpManagerActivity",
                second.cls,
            )

            assertTrue(
                "应包含 vivo 权限管理 PurviewTabActivity 备选",
                list.any {
                    it is JumpTarget.Component &&
                        it.pkg == "com.vivo.permissionmanager" &&
                        it.cls == "com.vivo.permissionmanager.activity.PurviewTabActivity"
                },
            )
            assertTrue(
                "应包含 iQOO 管家自启动备选",
                list.any {
                    it is JumpTarget.Component &&
                        it.pkg == "com.iqoo.secure" &&
                        it.cls == "com.iqoo.secure.ui.phoneoptimize.BgStartUpManager"
                },
            )
        }
        assertEquals(autostartCandidates("vivo", 33), autostartCandidates("iQOO", 33))
        assertEquals(batteryCandidates("vivo", 33), batteryCandidates("iQOO", 33))
    }

    @Test
    fun vivoBatteryCandidates() {
        val list = batteryCandidates("vivo", 33)
        assertTrue(list.size >= 2)
        val first = list[0] as JumpTarget.Component
        assertEquals("com.vivo.abe", first.pkg)
        assertEquals(
            "com.vivo.applicationbehaviorengine.ui.ExcessivePowerManagerActivity",
            first.cls,
        )
        assertTrue(
            list.any {
                it is JumpTarget.Component &&
                    it.pkg == "com.iqoo.powersaving" &&
                    it.cls == "com.iqoo.powersaving.PowerSavingManagerActivity"
            },
        )
    }

    // ------------------------------------------------------------------
    // 魅族
    // ------------------------------------------------------------------

    @Test
    fun meizuAutostartStartsWithShowAppSecAction() {
        val list = autostartCandidates("Meizu", 33)
        assertTrue(list.size >= 2)
        val first = list.first()
        assertTrue("魅族首条应为隐式 Action", first is JumpTarget.Action)
        first as JumpTarget.Action
        assertEquals("com.meizu.safe.security.SHOW_APPSEC", first.action)
        assertEquals("com.meizu.safe", first.pkg)
        assertEquals(mapOf("packageName" to PLACEHOLDER_PACKAGE), first.extras)

        assertTrue(
            "应包含 PermissionMainActivity 兜底",
            list.any {
                it is JumpTarget.Component &&
                    it.pkg == "com.meizu.safe" &&
                    it.cls == "com.meizu.safe.permission.PermissionMainActivity"
            },
        )
        assertTrue(
            "应包含 SmartBGActivity 旧版兜底",
            list.any {
                it is JumpTarget.Component &&
                    it.pkg == "com.meizu.safe" &&
                    it.cls == "com.meizu.safe.permission.SmartBGActivity"
            },
        )
    }

    @Test
    fun meizuBatteryCandidates() {
        val list = batteryCandidates("MEIZU", 33)
        assertTrue(list.size >= 2)
        val first = list[0] as JumpTarget.Component
        assertEquals("com.meizu.safe", first.pkg)
        assertEquals("com.meizu.safe.powerui.PowerAppPermissionActivity", first.cls)
        val fallback = list[1] as JumpTarget.Action
        assertEquals("com.meizu.safe.security.SHOW_APPSEC", fallback.action)
        assertEquals("com.meizu.safe", fallback.pkg)
        assertEquals(mapOf("packageName" to PLACEHOLDER_PACKAGE), fallback.extras)
    }

    // ------------------------------------------------------------------
    // 三星 / 未识别厂商
    // ------------------------------------------------------------------

    @Test
    fun samsungAutostartIsEmpty() {
        for (sdk in listOf(26, 29, 30, 33, 35)) {
            assertTrue(autostartCandidates("samsung", sdk).isEmpty())
            assertTrue(autostartCandidates("SAMSUNG", sdk).isEmpty())
            assertTrue(autostartCandidates("Samsung", sdk).isEmpty())
        }
    }

    @Test
    fun samsungBatteryCandidates() {
        val list = batteryCandidates("Samsung", 33)
        assertTrue(list.size >= 2)
        val first = list[0] as JumpTarget.Component
        assertEquals("com.samsung.android.lool", first.pkg)
        assertEquals("com.samsung.android.sm.ui.battery.BatteryActivity", first.cls)
        assertTrue(
            "应包含旧版三星电池页兜底",
            list.any {
                it is JumpTarget.Component &&
                    it.pkg == "com.samsung.android.lool" &&
                    it.cls == "com.samsung.android.sm.battery.ui.BatteryActivity"
            },
        )
        assertTrue(
            "应包含国行 com.samsung.android.sm_cn 兜底",
            list.any {
                it is JumpTarget.Component && it.pkg == "com.samsung.android.sm_cn"
            },
        )
    }

    @Test
    fun unrecognizedManufacturersReturnEmptyLists() {
        val unknown = listOf("Unknown", "unknown", "motorola", "Motorola", "Lenovo", "Nokia", "", "   ", "360")
        for (brand in unknown) {
            for (sdk in listOf(26, 30, 33, 35)) {
                assertTrue("'$brand' 自启动应为空", autostartCandidates(brand, sdk).isEmpty())
                assertTrue("'$brand' 省电应为空", batteryCandidates(brand, sdk).isEmpty())
            }
        }
    }

    // ------------------------------------------------------------------
    // 通用校验
    // ------------------------------------------------------------------

    @Test
    fun allCandidatesAreWellFormedAndUniqueWithinList() {
        val packageRegex = Regex("^[a-z][a-z0-9_]*(\\.[a-z][a-z0-9_]*)+$")
        val classRegex = Regex("^[A-Za-z_][A-Za-z0-9_]*(\\.[A-Za-z_][A-Za-z0-9_]*)+$")
        val actionRegex = Regex("^[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z0-9_]+)+$")
        val brands = listOf(
            "Xiaomi", "Redmi", "POCO", "HUAWEI", "HONOR",
            "OPPO", "OnePlus", "realme", "vivo", "iQOO", "Meizu", "samsung", "Unknown", "motorola",
        )

        for (brand in brands) {
            for (sdk in listOf(-1, 0, 26, 28, 30, 31, 33, 35, 100)) {
                val lists = listOf(
                    "autostart" to autostartCandidates(brand, sdk),
                    "battery" to batteryCandidates(brand, sdk),
                )
                for ((feature, list) in lists) {
                    assertTrue("$brand/$sdk/$feature 不应有重复候选", list.distinct().size == list.size)
                    for (target in list) {
                        when (target) {
                            is JumpTarget.Component -> {
                                assertTrue("$brand/$feature pkg 非空: ${target.pkg}", target.pkg.isNotBlank())
                                assertTrue("$brand/$feature cls 非空: ${target.cls}", target.cls.isNotBlank())
                                assertTrue(
                                    "pkg 格式非法: ${target.pkg}",
                                    packageRegex.matches(target.pkg),
                                )
                                assertTrue(
                                    "cls 应为完整包路径风格: ${target.cls}",
                                    classRegex.matches(target.cls),
                                )
                                // 注意：Activity 类所在包不必与宿主包同名（如小米 com.miui.securitycenter 下的
                                // com.miui.permcenter.autostart.AutoStartManagementActivity），故只校验包路径格式
                                assertTrue(
                                    "$brand/$feature pkg 不应含空白",
                                    target.pkg.none { it.isWhitespace() },
                                )
                            }

                            is JumpTarget.Action -> {
                                assertTrue("$brand/$feature action 非空", target.action.isNotBlank())
                                assertTrue(
                                    "action 应含点号且格式合法: ${target.action}",
                                    target.action.contains('.') && actionRegex.matches(target.action),
                                )
                                assertTrue(
                                    "$brand/$feature action 不应含空白",
                                    target.action.none { it.isWhitespace() },
                                )
                                target.pkg?.let { pkg ->
                                    assertTrue("Action pkg 格式非法: $pkg", packageRegex.matches(pkg))
                                }
                            }
                        }
                        for ((key, value) in target.extras) {
                            assertTrue("extras key 不应为空", key.isNotBlank())
                            assertTrue("extras value 不应为空 ($key)", value.isNotBlank())
                        }
                    }
                }
            }
        }
    }

    @Test
    fun allRecognizedBrandsHaveExpectedCandidateAvailability() {
        val recognized = listOf(
            "Xiaomi", "Redmi", "POCO", "HUAWEI", "HONOR",
            "OPPO", "OnePlus", "realme", "vivo", "iQOO", "Meizu", "samsung",
        )
        for (brand in recognized) {
            assertTrue("$brand 省电候选不应为空", batteryCandidates(brand, 33).isNotEmpty())
            if (brand.equals("samsung", ignoreCase = true)) {
                assertTrue("$brand 自启动应为空（走标准兜底）", autostartCandidates(brand, 33).isEmpty())
            } else {
                assertTrue("$brand 自启动候选不应为空", autostartCandidates(brand, 33).isNotEmpty())
            }
        }
    }

    @Test
    fun resolveExtrasReplacesPlaceholdersWithoutMutatingInput() {
        val input = mapOf(
            "package_name" to PLACEHOLDER_PACKAGE,
            "package_label" to PLACEHOLDER_LABEL,
            "extra_pkgname" to PLACEHOLDER_PACKAGE,
            "plain" to "fixed",
        )
        val resolved = resolveExtras(input, "com.mediagrab.downloader", "MediaGrab")
        assertEquals("com.mediagrab.downloader", resolved["package_name"])
        assertEquals("MediaGrab", resolved["package_label"])
        assertEquals("com.mediagrab.downloader", resolved["extra_pkgname"])
        assertEquals("fixed", resolved["plain"])
        // 入参不被修改，占位符仍保留
        assertEquals(PLACEHOLDER_PACKAGE, input["package_name"])
        assertEquals(PLACEHOLDER_LABEL, input["package_label"])
        // 空 extras 仍为空
        assertTrue(resolveExtras(emptyMap(), "pkg", "label").isEmpty())
    }

    @Test
    fun manufacturerStatKeyOnlyKeepsLowercaseBrand() {
        assertEquals("xiaomi", manufacturerStatKey("Xiaomi"))
        assertEquals("xiaomi", manufacturerStatKey("  XIAOMI "))
        assertEquals("iqoo", manufacturerStatKey("iQOO"))
        assertEquals("realme", manufacturerStatKey("realme"))
        assertEquals("samsung", manufacturerStatKey("Samsung"))
        assertEquals("unknown", manufacturerStatKey(""))
        assertEquals("unknown", manufacturerStatKey("   "))
        // 统计 key 形如 "battery:xiaomi"（功能:厂商小写），不含任何设备标识
        assertEquals("battery:xiaomi", "battery:${manufacturerStatKey("Xiaomi")}")
        assertEquals("autostart:honor", "autostart:${manufacturerStatKey("HONOR")}")
    }

    @Test
    fun sdkParamDoesNotBreakStableBrands() {
        // 不区分版本的品牌（小米/vivo/魅族/三星）在不同 sdkInt 下候选完全一致
        for (brand in listOf("Xiaomi", "vivo", "Meizu", "samsung")) {
            val auto26 = autostartCandidates(brand, 26)
            val auto35 = autostartCandidates(brand, 35)
            assertEquals("$brand autostart 应与 sdk 无关", auto26, auto35)
            val battery26 = batteryCandidates(brand, 26)
            val battery35 = batteryCandidates(brand, 35)
            assertEquals("$brand battery 应与 sdk 无关", battery26, battery35)
            assertNotEquals("$brand 候选不应为空列表", 0, auto26.size + battery26.size)
        }
        // 反例确认：版本敏感品牌的顺序/条目确实随 sdk 变化
        assertNotEquals(autostartCandidates("HUAWEI", 26), autostartCandidates("HUAWEI", 33))
        assertNotEquals(autostartCandidates("HONOR", 30), autostartCandidates("HONOR", 33))
        assertNotEquals(batteryCandidates("OPPO", 30), batteryCandidates("OPPO", 33))
        assertFalse(autostartCandidates("HUAWEI", 26).isEmpty())
    }
}
