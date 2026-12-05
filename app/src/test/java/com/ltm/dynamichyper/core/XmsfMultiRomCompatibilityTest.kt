package com.ltm.dynamichyper.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class XmsfMultiRomCompatibilityTest {

    @Test
    fun detectRomVariant_classifiesAllMajorHyperOsRegionsAndCustomRoms() {
        assertEquals(
            RomDiagnostics.RomVariant.CHINA,
            RomDiagnostics.detectRomVariant("CN", "onyx", "OS2.0.105.0.VOLCNXM", "OS2.0.105.0.VOLCNXM", "Xiaomi/onyx/onyx:15", "pangu-build")
        )
        assertEquals(
            RomDiagnostics.RomVariant.GLOBAL,
            RomDiagnostics.detectRomVariant("VN", "onyx_global", "OS2.0.101.0.VOLMIXM", "OS2.0.101.0.VOLMIXM", "Xiaomi/onyx_global:15", "mi-build")
        )
        assertEquals(
            RomDiagnostics.RomVariant.EEA,
            RomDiagnostics.detectRomVariant("DE", "houji_eea_global", "OS2.0.5.0.VNCEUXM", "OS2.0.5.0.VNCEUXM", "Xiaomi/houji_eea:15", "mi-build")
        )
        assertEquals(
            RomDiagnostics.RomVariant.INDIA,
            RomDiagnostics.detectRomVariant("IN", "garnet_in_global", "OS1.0.14.0.UNRINXM", "OS1.0.14.0.UNRINXM", "Redmi/garnet_in:14", "mi-build")
        )
        assertEquals(
            RomDiagnostics.RomVariant.INDONESIA,
            RomDiagnostics.detectRomVariant("ID", "duchamp_id_global", "OS2.0.2.0.VNLIDXM", "OS2.0.2.0.VNLIDXM", "POCO/duchamp_id:15", "mi-build")
        )
        assertEquals(
            RomDiagnostics.RomVariant.TAIWAN,
            RomDiagnostics.detectRomVariant("TW", "aurora_tw_global", "OS2.0.4.0.VNATWXM", "OS2.0.4.0.VNATWXM", "Xiaomi/aurora_tw:15", "mi-build")
        )
        assertEquals(
            RomDiagnostics.RomVariant.RUSSIA,
            RomDiagnostics.detectRomVariant("RU", "vermeer_ru_global", "OS1.0.9.0.UNKRUXM", "OS1.0.9.0.UNKRUXM", "POCO/vermeer_ru:14", "mi-build")
        )
        assertEquals(
            RomDiagnostics.RomVariant.XIAOMI_EU,
            RomDiagnostics.detectRomVariant("CN", "onyx", "OS2.0.105.0.VOLCNXM", "xiaomi.eu_OS2.0.105.0", "Xiaomi/onyx:15", "xiaomi.eu-builder")
        )
    }

    @Test
    fun shouldApplyXmsfLock_protectsGlobalServicesWhenFocusWorks_andLocksChinaOrBlockedGlobal() {
        // China ROM luôn cần khóa XMSF
        assertTrue(ShizukuEngine.shouldApplyXmsfLock(RomDiagnostics.RomVariant.CHINA, canShowFocus = true, lostIslands = 0, forceLock = false))

        // Global / EEA / Xiaomi.eu khi Focus hoạt động tốt -> KHÔNG khóa XMSF để bảo toàn Mi Cloud / Mi Fitness
        assertFalse(ShizukuEngine.shouldApplyXmsfLock(RomDiagnostics.RomVariant.GLOBAL, canShowFocus = true, lostIslands = 0, forceLock = false))
        assertFalse(ShizukuEngine.shouldApplyXmsfLock(RomDiagnostics.RomVariant.GLOBAL, canShowFocus = null, lostIslands = 0, forceLock = false))
        assertFalse(ShizukuEngine.shouldApplyXmsfLock(RomDiagnostics.RomVariant.EEA, canShowFocus = true, lostIslands = 0, forceLock = false))
        assertFalse(ShizukuEngine.shouldApplyXmsfLock(RomDiagnostics.RomVariant.XIAOMI_EU, canShowFocus = true, lostIslands = 0, forceLock = false))

        // Global HyperOS 2.2/3 nếu bị chặn (canShowFocus == false hoặc IslandProbe thấy mất đảo) -> tự động khóa XMSF
        assertTrue(ShizukuEngine.shouldApplyXmsfLock(RomDiagnostics.RomVariant.GLOBAL, canShowFocus = false, lostIslands = 0, forceLock = false))
        assertTrue(ShizukuEngine.shouldApplyXmsfLock(RomDiagnostics.RomVariant.EEA, canShowFocus = true, lostIslands = 2, forceLock = false))
        assertTrue(ShizukuEngine.shouldApplyXmsfLock(RomDiagnostics.RomVariant.GLOBAL, canShowFocus = true, lostIslands = 0, forceLock = true))
    }

    @Test
    fun buildGrantCommandPlan_adaptsToAndroid13Through16AndRootVsShell() {
        // Android 13 (API 33) + ADB Shell (uid=2000): không có POST_PROMOTED_NOTIFICATIONS, không có setprop persist.sys
        val a13Shell = ShizukuEngine.buildGrantCommandPlan("com.ltm.dynamichyper", 10287, 1, sdkInt = 33, shizukuUid = 2000)
        assertFalse(a13Shell.any { it.contains("POST_PROMOTED_NOTIFICATIONS") })
        assertFalse(a13Shell.any { it.contains("setprop persist.sys.feature.island") })
        assertFalse(a13Shell.any { it.contains("set-chain3-enabled") })

        // Android 15 (API 35) + ADB Shell (uid=2000)
        val a15Shell = ShizukuEngine.buildGrantCommandPlan("com.ltm.dynamichyper", 10287, 2, sdkInt = 35, shizukuUid = 2000)
        assertFalse(a15Shell.any { it.contains("POST_PROMOTED_NOTIFICATIONS") })
        assertFalse(a15Shell.any { it.contains("setprop persist.sys.feature.island") })

        // Android 16 (API 36) + Root (uid=0): POST_PROMOTED_NOTIFICATIONS cấp qua appops
        // (đây là appop-permission, `pm grant` luôn ném SecurityException) + setprop persist.sys.feature.island
        val a16Root = ShizukuEngine.buildGrantCommandPlan("com.ltm.dynamichyper", 10287, 3, sdkInt = 36, shizukuUid = 0)
        assertTrue(a16Root.any { it == "cmd appops set com.ltm.dynamichyper POST_PROMOTED_NOTIFICATIONS allow" })
        assertFalse(a16Root.any { it.contains("pm grant com.ltm.dynamichyper android.permission.POST_PROMOTED_NOTIFICATIONS") })
        assertTrue(a16Root.any { it == "setprop persist.sys.feature.island true" })
        assertFalse(a16Root.any { it.contains("set-chain3-enabled") })
    }

    @Test
    fun classifyXmsfTier_andShellCleanSuccess_neverReportFalsePositiveNetworkLock() {
        // IPC firewall chain 9 thành công -> FULL
        assertEquals(
            ShizukuEngine.XmsfLockTier.FULL_LOCKED,
            ShizukuEngine.classifyXmsfTier(ipcFirewallOk = true, pkgNetOk = false, netPolicyOk = false, appOpsOk = false)
        )
        // OEM_DENY_3 (chain3) đã bật + deny bit được verify -> FULL (chặn cả Wi-Fi)
        assertEquals(
            ShizukuEngine.XmsfLockTier.FULL_LOCKED,
            ShizukuEngine.classifyXmsfTier(ipcFirewallOk = false, pkgNetOk = true, netPolicyOk = true, appOpsOk = true, chain3Ok = true)
        )
        // CHỈ set-package-networking-enabled (deny bit) mà chain3 chưa verify -> KHÔNG được FULL:
        // trên thiết bị thật, bit này vô hiệu khi chain disabled, Wi-Fi vẫn qua và XMSF xóa đảo.
        assertEquals(
            ShizukuEngine.XmsfLockTier.PARTIAL_BG_ONLY,
            ShizukuEngine.classifyXmsfTier(ipcFirewallOk = false, pkgNetOk = true, netPolicyOk = true, appOpsOk = true, chain3Ok = false)
        )
        assertEquals(
            ShizukuEngine.XmsfLockTier.PARTIAL_BG_ONLY,
            ShizukuEngine.classifyXmsfTier(ipcFirewallOk = false, pkgNetOk = false, netPolicyOk = true, appOpsOk = true)
        )
        assertEquals(
            ShizukuEngine.XmsfLockTier.FAILED,
            ShizukuEngine.classifyXmsfTier(ipcFirewallOk = false, pkgNetOk = false, netPolicyOk = false, appOpsOk = false)
        )

        // Parse output thật của `cmd connectivity get-*` (đã kiểm chứng trên onyx Android 17)
        assertTrue(ShizukuEngine.parseChain3Enabled("chain:enabled"))
        assertFalse(ShizukuEngine.parseChain3Enabled("chain:disabled"))
        assertTrue(ShizukuEngine.parseNetworkingDeny("com.xiaomi.xmsf:deny"))
        assertTrue(ShizukuEngine.parseNetworkingDeny("10207: deny"))
        assertFalse(ShizukuEngine.parseNetworkingDeny("com.xiaomi.xmsf:allow"))
        assertFalse(ShizukuEngine.parseNetworkingDeny("10207: allow"))

        assertTrue(ShizukuEngine.isShellCommandCleanSuccess(0, ""))
        assertFalse(ShizukuEngine.isShellCommandCleanSuccess(0, "java.lang.SecurityException: Permission Denial"))
        assertFalse(ShizukuEngine.isShellCommandCleanSuccess(0, "Unknown command: set-package-networking-enabled"))
        assertFalse(ShizukuEngine.isShellCommandCleanSuccess(255, ""))
    }
}
