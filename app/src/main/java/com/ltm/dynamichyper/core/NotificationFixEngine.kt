package com.ltm.dynamichyper.core

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import com.ltm.dynamichyper.data.PreferencesManager
import kotlinx.coroutines.flow.first

/**
 * Engine Fix Thông Báo Trễ trên HyperOS (Greezer / Millet / Doze / Autostart 10008 / NetPolicy).
 *
 * Nguyên tắc thiết kế:
 * - Mọi tính năng đều có thể TẮT và HOÀN TÁC THẬT SỰ (reversible): Core GMS, từng app, hoặc toàn bộ.
 * - Tuyệt đối loại trừ `com.xiaomi.xmsf` để bảo toàn cơ chế khóa XMSF bảo vệ Đảo Động trên China ROM.
 * - Gộp lệnh shell theo từng app (1 lần `sh -c`) và chỉ cập nhật `MILLET_NO_RESTRICT_APP` 1 lần/batch.
 */
object NotificationFixEngine {
    private const val TAG = "DynamicHyper:NotifFix"
    internal const val GMS_PACKAGE = "com.google.android.gms"
    internal const val GSF_PACKAGE = "com.google.android.gsf"
    private const val XMSF_PACKAGE = "com.xiaomi.xmsf"
    private const val MILLET_SETTING_KEY = "MILLET_NO_RESTRICT_APP"
    private const val LOCKED_APPS_SETTING_KEY = "locked_apps"
    private const val GAME_ALLOWLIST_KEY = "com.miui.game.allowlist"

    enum class PushConnectionState {
        CONNECTED,
        DISCONNECTED,
        NEEDS_SHIZUKU,
        UNKNOWN
    }

    data class PushHealthReport(
        val gmsConnection: PushConnectionState,
        val isDynamicHyperInMillet: Boolean?,
        val isGmsInMillet: Boolean?,
        val milletAppCount: Int,
        val frozenCount: Int = 0
    )

    data class BatchFixResult(
        val successCount: Int,
        val totalCount: Int,
        val coreGmsOk: Boolean,
        val shizukuAvailable: Boolean
    )

    /** Danh sách các app nhắn tin / email / gọi điện phổ biến để gợi ý chọn nhanh. */
    val SUGGESTED_MESSAGING_PACKAGES: Set<String> = linkedSetOf(
        "com.zing.zalo",
        "com.facebook.orca",
        "com.facebook.mlite",
        "org.telegram.messenger",
        "org.telegram.messenger.web",
        "org.thunderdog.challegram",
        "com.whatsapp",
        "com.whatsapp.w4b",
        "com.viber.voip",
        "com.discord",
        "com.google.android.gm",
        "com.microsoft.office.outlook",
        "com.microsoft.teams",
        "com.Slack",
        "com.instagram.android",
        "jp.naver.line.android",
        "com.kakao.talk",
        "com.skype.raider",
        "com.ss.android.lark"
    )

    /** Lọc ra các app nhắn tin phổ biến đang thực sự cài đặt trên máy. */
    fun getInstalledMessagingApps(context: Context): List<String> {
        val pm = context.packageManager
        return SUGGESTED_MESSAGING_PACKAGES.filter { pkg ->
            try {
                pm.getPackageInfo(pkg, 0)
                true
            } catch (_: Throwable) {
                false
            }
        }
    }

    /**
     * Tiện ích thuần (unit-testable) để gộp thêm package vào chuỗi `MILLET_NO_RESTRICT_APP`.
     * Luôn bảo toàn các package có sẵn của hệ thống và tuyệt đối loại trừ `com.xiaomi.xmsf`.
     */
    internal fun mergeMilletList(existingRaw: String?, toAdd: Collection<String>): String {
        val set = parseMilletList(existingRaw)
        for (pkg in toAdd) {
            val clean = pkg.trim()
            if (clean.isNotEmpty() && clean != XMSF_PACKAGE) {
                set.add(clean)
            }
        }
        set.remove(XMSF_PACKAGE)
        return set.joinToString(",")
    }

    /**
     * Tiện ích thuần (unit-testable) để gỡ package khỏi chuỗi `MILLET_NO_RESTRICT_APP`.
     */
    internal fun removeFromMilletList(existingRaw: String?, toRemove: Collection<String>): String {
        val set = parseMilletList(existingRaw)
        for (pkg in toRemove) {
            set.remove(pkg.trim())
        }
        set.remove(XMSF_PACKAGE)
        return set.joinToString(",")
    }

    internal fun parseMilletList(raw: String?): LinkedHashSet<String> {
        val result = LinkedHashSet<String>()
        if (raw.isNullOrBlank()) return result
        val cleaned = raw.trim()
        if (cleaned.equals("null", ignoreCase = true)) return result
        cleaned.split(",", ";", "\n", " ")
            .map { it.trim() }
            .filter { it.isNotEmpty() && !it.equals("null", ignoreCase = true) }
            .forEach { result.add(it) }
        return result
    }

    private fun readMilletRaw(): String? {
        if (!ShizukuEngine.hasShizukuPermission()) return null
        val (code, out) = ShizukuEngine.execCommand("settings get system $MILLET_SETTING_KEY")
        return if (code == 0) out.trim() else null
    }

    internal fun mergeGameAllowlist(existingRaw: String?, toAdd: Collection<String>): String {
        val set = LinkedHashSet<String>()
        if (!existingRaw.isNullOrBlank() && !existingRaw.trim().equals("null", true)) {
            existingRaw.trim().split("_").map { it.trim() }.filter { it.isNotEmpty() }.forEach { set.add(it) }
        }
        toAdd.map { it.trim() }.filter { it.isNotEmpty() && it != XMSF_PACKAGE }.forEach { set.add(it) }
        set.remove(XMSF_PACKAGE)
        return set.joinToString("_")
    }

    internal fun removeFromGameAllowlist(existingRaw: String?, toRemove: Collection<String>): String {
        val set = LinkedHashSet<String>()
        if (!existingRaw.isNullOrBlank() && !existingRaw.trim().equals("null", true)) {
            existingRaw.trim().split("_").map { it.trim() }.filter { it.isNotEmpty() }.forEach { set.add(it) }
        }
        toRemove.map { it.trim() }.forEach { set.remove(it) }
        set.remove(XMSF_PACKAGE)
        return set.joinToString("_")
    }

    private fun writeMilletList(value: String): Boolean {
        if (!ShizukuEngine.hasShizukuPermission()) return false
        val safeValue = value.replace("'", "")
        val (code, _) = ShizukuEngine.execCommand(
            "settings put system $MILLET_SETTING_KEY '$safeValue' >/dev/null 2>&1; " +
                "settings --user 0 put system $MILLET_SETTING_KEY '$safeValue' >/dev/null 2>&1; " +
                "content insert --uri content://settings/system --bind name:s:$MILLET_SETTING_KEY --bind value:s:'$safeValue' >/dev/null 2>&1; echo OK"
        )
        return code == 0
    }

    fun addToMilletNoRestrict(packages: Collection<String>): Boolean {
        val safePkgs = packages.filter { it.isNotBlank() && it != XMSF_PACKAGE }
        if (safePkgs.isEmpty() || !ShizukuEngine.hasShizukuPermission()) return false
        val current = readMilletRaw()
        val merged = mergeMilletList(current, safePkgs)
        val ok = writeMilletList(merged)
        // Đồng bộ khóa chống dọn RAM (locked_apps) & danh sách miễn trừ Game/System (com.miui.game.allowlist)
        try {
            val (_, lockedRaw) = ShizukuEngine.execCommand("settings get system $LOCKED_APPS_SETTING_KEY", timeoutSeconds = 3L)
            val mergedLocked = mergeMilletList(lockedRaw, safePkgs).replace("'", "")
            val (_, gameRaw) = ShizukuEngine.execCommand("settings get system $GAME_ALLOWLIST_KEY", timeoutSeconds = 3L)
            val mergedGame = mergeGameAllowlist(gameRaw, safePkgs).replace("'", "")
            ShizukuEngine.execCommand(
                "settings put system $LOCKED_APPS_SETTING_KEY '$mergedLocked' >/dev/null 2>&1; " +
                    "settings put system $GAME_ALLOWLIST_KEY '$mergedGame' >/dev/null 2>&1; echo OK",
                timeoutSeconds = 3L
            )
        } catch (_: Throwable) {}
        return ok
    }

    fun removeFromMilletNoRestrict(packages: Collection<String>): Boolean {
        val safePkgs = packages.filter { it.isNotBlank() }
        if (safePkgs.isEmpty() || !ShizukuEngine.hasShizukuPermission()) return false
        val current = readMilletRaw()
        val updated = removeFromMilletList(current, safePkgs)
        val ok = writeMilletList(updated)
        try {
            val (_, lockedRaw) = ShizukuEngine.execCommand("settings get system $LOCKED_APPS_SETTING_KEY", timeoutSeconds = 3L)
            val updatedLocked = removeFromMilletList(lockedRaw, safePkgs).replace("'", "")
            val (_, gameRaw) = ShizukuEngine.execCommand("settings get system $GAME_ALLOWLIST_KEY", timeoutSeconds = 3L)
            val updatedGame = removeFromGameAllowlist(gameRaw, safePkgs).replace("'", "")
            ShizukuEngine.execCommand(
                "settings put system $LOCKED_APPS_SETTING_KEY '$updatedLocked' >/dev/null 2>&1; " +
                    "settings put system $GAME_ALLOWLIST_KEY '$updatedGame' >/dev/null 2>&1; echo OK",
                timeoutSeconds = 3L
            )
        } catch (_: Throwable) {}
        return ok
    }

    data class FixResult(
        val ok: Boolean,
        val shizukuStatus: ShizukuEngine.ShizukuStatus,
        val detail: String = ""
    )

    /**
     * Bật Core GMS Fix: chuẩn tương đương Turbo Toolkit cho cả GMS, GSF (Google Services Framework)
     * và chính DynamicHyper (Doze whitelist, standby-bucket active, AppOps 10008/chạy nền, NetPolicy, Greezer, Millet).
     */
    fun applyCoreGmsFixDetailed(context: Context): FixResult {
        val st = ShizukuEngine.getShizukuStatus()
        if (st != ShizukuEngine.ShizukuStatus.READY) {
            return FixResult(false, st, if (st == ShizukuEngine.ShizukuStatus.NO_PERMISSION) "Chưa cấp quyền Shizuku cho Dynamic Hyper" else "Shizuku chưa chạy")
        }
        val selfPkg = context.packageName
        val corePackages = buildList {
            add(GMS_PACKAGE)
            if (isPackageInstalled(context, GSF_PACKAGE)) add(GSF_PACKAGE)
            add(selfPkg)
        }

        // 1. Lệnh chuẩn Android + AppOps 10008 (Tự khởi chạy) + NetPolicy cho toàn bộ gói lõi
        val coreCmd = buildString {
            for (pkg in corePackages) {
                val uid = resolveUid(context, pkg)
                append("dumpsys deviceidle whitelist +$pkg >/dev/null 2>&1; ")
                append("am set-standby-bucket $pkg active >/dev/null 2>&1; ")
                append("cmd appops set $pkg RUN_IN_BACKGROUND allow >/dev/null 2>&1; ")
                append("cmd appops set $pkg RUN_ANY_IN_BACKGROUND allow >/dev/null 2>&1; ")
                append("cmd appops set $pkg WAKE_LOCK allow >/dev/null 2>&1; ")
                append("cmd appops set $pkg START_FOREGROUND allow >/dev/null 2>&1; ")
                append("cmd appops set $pkg 10008 allow >/dev/null 2>&1; ")
                if (uid > 0) {
                    append("cmd netpolicy add restrict-background-whitelist $uid >/dev/null 2>&1; ")
                }
            }
            append("echo OK")
        }
        val (coreCode, coreOut) = ShizukuEngine.execCommand(coreCmd, timeoutSeconds = 6L)

        // 2. Lệnh HyperOS Greezer (chạy riêng với timeout 3s để không bao giờ làm hỏng lệnh chuẩn)
        val greezerCmd = buildString {
            append("dumpsys greezer IM GMS disable >/dev/null 2>&1; ")
            for (pkg in corePackages) {
                append("dumpsys greezer LM add $pkg >/dev/null 2>&1; ")
            }
            append("echo OK")
        }
        ShizukuEngine.execCommand(greezerCmd, timeoutSeconds = 3L)

        // 3. Cập nhật MILLET_NO_RESTRICT_APP, locked_apps, com.miui.game.allowlist
        val milletOk = addToMilletNoRestrict(corePackages)
        val ok = coreCode == 0 || milletOk
        AppLogger.i(TAG, "applyCoreGmsFixDetailed(pkgs=$corePackages): ok=$ok (core=$coreCode, millet=$milletOk, out=${coreOut.take(80)})")
        return FixResult(ok, st, if (ok) "OK" else coreOut.ifBlank { "Lỗi thực thi shell (code=$coreCode)" })
    }

    /**
     * Tắt / Hoàn tác Core GMS Fix về mặc định của hệ thống (bao gồm cả GMS và GSF).
     */
    fun revertCoreGmsFixDetailed(context: Context): FixResult {
        val st = ShizukuEngine.getShizukuStatus()
        if (st != ShizukuEngine.ShizukuStatus.READY) {
            return FixResult(false, st, if (st == ShizukuEngine.ShizukuStatus.NO_PERMISSION) "Chưa cấp quyền Shizuku cho Dynamic Hyper" else "Shizuku chưa chạy")
        }
        val revertTargets = buildList {
            add(GMS_PACKAGE)
            if (isPackageInstalled(context, GSF_PACKAGE)) add(GSF_PACKAGE)
        }
        val revertCmd = buildString {
            for (pkg in revertTargets) {
                val uid = resolveUid(context, pkg)
                append("dumpsys deviceidle whitelist -$pkg >/dev/null 2>&1; ")
                append("am set-standby-bucket $pkg working_set >/dev/null 2>&1; ")
                append("cmd appops set $pkg RUN_IN_BACKGROUND default >/dev/null 2>&1; ")
                append("cmd appops set $pkg RUN_ANY_IN_BACKGROUND default >/dev/null 2>&1; ")
                append("cmd appops set $pkg WAKE_LOCK default >/dev/null 2>&1; ")
                append("cmd appops set $pkg START_FOREGROUND default >/dev/null 2>&1; ")
                append("cmd appops set $pkg 10008 default >/dev/null 2>&1; ")
                if (uid > 0) {
                    append("cmd netpolicy remove restrict-background-whitelist $uid >/dev/null 2>&1; ")
                }
            }
            append("echo OK")
        }
        val (coreCode, coreOut) = ShizukuEngine.execCommand(revertCmd, timeoutSeconds = 6L)
        ShizukuEngine.execCommand("dumpsys greezer IM GMS enable >/dev/null 2>&1; echo OK", timeoutSeconds = 3L)
        val milletOk = removeFromMilletNoRestrict(revertTargets)
        val ok = coreCode == 0 || milletOk
        AppLogger.i(TAG, "revertCoreGmsFixDetailed(pkgs=$revertTargets): ok=$ok (core=$coreCode, millet=$milletOk)")
        return FixResult(ok, st, if (ok) "OK" else coreOut.ifBlank { "Lỗi thực thi shell (code=$coreCode)" })
    }

    private fun isPackageInstalled(context: Context, packageName: String): Boolean {
        return try {
            context.packageManager.getPackageInfo(packageName, 0)
            true
        } catch (_: Throwable) {
            false
        }
    }

    /**
     * Bật Core GMS Fix: miễn trừ Google Play Services & DynamicHyper khỏi HyperOS Greezer/Millet/Doze.
     */
    fun applyCoreGmsFix(context: Context): Boolean = applyCoreGmsFixDetailed(context).ok

    /**
     * Tắt / Hoàn tác Core GMS Fix: khôi phục Greezer/Doze/Millet mặc định cho GMS
     * (vẫn giữ DynamicHyper trong danh sách bảo vệ riêng của app).
     */
    fun revertCoreGmsFix(context: Context): Boolean = revertCoreGmsFixDetailed(context).ok

    private fun resolveUid(context: Context, packageName: String): Int {
        return try {
            context.packageManager.getPackageUid(packageName, 0)
        } catch (_: Throwable) {
            -1
        }
    }

    private fun buildApplySingleShell(packageName: String, uid: Int): String = buildString {
        append("dumpsys deviceidle whitelist +$packageName >/dev/null 2>&1; ")
        append("am set-standby-bucket $packageName active >/dev/null 2>&1; ")
        append("cmd appops set $packageName RUN_IN_BACKGROUND allow >/dev/null 2>&1; ")
        append("cmd appops set $packageName RUN_ANY_IN_BACKGROUND allow >/dev/null 2>&1; ")
        append("cmd appops set $packageName WAKE_LOCK allow >/dev/null 2>&1; ")
        append("cmd appops set $packageName START_FOREGROUND allow >/dev/null 2>&1; ")
        append("cmd appops set $packageName 10008 allow >/dev/null 2>&1; ")
        if (uid > 0) {
            append("cmd netpolicy add restrict-background-whitelist $uid >/dev/null 2>&1; ")
        }
        append("dumpsys greezer LM add $packageName >/dev/null 2>&1; ")
        append("echo OK")
    }

    private fun buildRevertSingleShell(packageName: String, uid: Int): String = buildString {
        append("dumpsys deviceidle whitelist -$packageName >/dev/null 2>&1; ")
        append("am set-standby-bucket $packageName working_set >/dev/null 2>&1; ")
        append("cmd appops set $packageName RUN_IN_BACKGROUND default >/dev/null 2>&1; ")
        append("cmd appops set $packageName RUN_ANY_IN_BACKGROUND default >/dev/null 2>&1; ")
        append("cmd appops set $packageName WAKE_LOCK default >/dev/null 2>&1; ")
        append("cmd appops set $packageName START_FOREGROUND default >/dev/null 2>&1; ")
        append("cmd appops set $packageName 10008 default >/dev/null 2>&1; ")
        if (uid > 0) {
            append("cmd netpolicy remove restrict-background-whitelist $uid >/dev/null 2>&1; ")
        }
        append("echo OK")
    }

    /** Bật Fix thông báo tức thì cho 1 ứng dụng cụ thể (FREE: Messenger & Zalo; PRO: toàn bộ). */
    fun applyForPackage(context: Context, packageName: String, updateMillet: Boolean = true): Boolean {
        if (packageName.isBlank() || packageName == XMSF_PACKAGE) return false
        if (!com.ltm.dynamichyper.billing.LicenseManager.canFixNotificationFor(packageName)) {
            AppLogger.w(TAG, "applyForPackage($packageName) bị chặn: cần gói PRO")
            return false
        }
        if (!ShizukuEngine.hasShizukuPermission()) return false
        val uid = resolveUid(context, packageName)
        val (code, _) = ShizukuEngine.execCommand(buildApplySingleShell(packageName, uid))
        if (updateMillet) {
            addToMilletNoRestrict(listOf(packageName))
        }
        AppLogger.i(TAG, "applyForPackage($packageName, uid=$uid) -> code=$code")
        return code == 0
    }

    /** Hoàn tác 1 ứng dụng về chế độ tiết kiệm pin mặc định của HyperOS. */
    fun revertForPackage(context: Context, packageName: String, updateMillet: Boolean = true): Boolean {
        if (packageName.isBlank() || packageName == XMSF_PACKAGE) return false
        if (!ShizukuEngine.hasShizukuPermission()) return false
        val uid = resolveUid(context, packageName)
        val (code, _) = ShizukuEngine.execCommand(buildRevertSingleShell(packageName, uid))
        if (updateMillet) {
            removeFromMilletNoRestrict(listOf(packageName))
        }
        AppLogger.i(TAG, "revertForPackage($packageName, uid=$uid) -> code=$code")
        return code == 0
    }

    /** Áp dụng hàng loạt (tối ưu: chỉ đọc/ghi MILLET_NO_RESTRICT_APP 1 lần duy nhất). */
    fun applyBatch(context: Context, packages: Collection<String>, includeCoreGms: Boolean = true): BatchFixResult {
        if (!ShizukuEngine.hasShizukuPermission()) {
            return BatchFixResult(0, packages.size, coreGmsOk = false, shizukuAvailable = false)
        }
        val safePkgs = packages
            .filter { it.isNotBlank() && it != XMSF_PACKAGE && com.ltm.dynamichyper.billing.LicenseManager.canFixNotificationFor(it) }
            .distinct()
        val coreOk = if (includeCoreGms) applyCoreGmsFix(context) else true
        var okCount = 0
        for (pkg in safePkgs) {
            if (applyForPackage(context, pkg, updateMillet = false)) {
                okCount++
            }
        }
        val toAddMillet = buildList {
            add(context.packageName)
            if (includeCoreGms) {
                add(GMS_PACKAGE)
                if (isPackageInstalled(context, GSF_PACKAGE)) add(GSF_PACKAGE)
            }
            addAll(safePkgs)
        }
        addToMilletNoRestrict(toAddMillet)
        return BatchFixResult(okCount, safePkgs.size, coreGmsOk = coreOk, shizukuAvailable = true)
    }

    /** Hoàn tác toàn bộ danh sách app (và tùy chọn hoàn tác cả Core GMS Fix). */
    fun revertAll(context: Context, packages: Collection<String>, revertCoreGms: Boolean = false): BatchFixResult {
        if (!ShizukuEngine.hasShizukuPermission()) {
            return BatchFixResult(0, packages.size, coreGmsOk = false, shizukuAvailable = false)
        }
        val safePkgs = packages.filter { it.isNotBlank() && it != XMSF_PACKAGE && it != context.packageName }.distinct()
        var okCount = 0
        for (pkg in safePkgs) {
            if (revertForPackage(context, pkg, updateMillet = false)) {
                okCount++
            }
        }
        val coreOk = if (revertCoreGms) revertCoreGmsFix(context) else true
        val toRemove = buildList {
            addAll(safePkgs)
            if (revertCoreGms) {
                add(GMS_PACKAGE)
                add(GSF_PACKAGE)
            }
        }
        removeFromMilletNoRestrict(toRemove)
        return BatchFixResult(okCount, safePkgs.size, coreGmsOk = coreOk, shizukuAvailable = true)
    }

    /** Tự phục hồi (Auto-Heal) các cấu hình Fix mà người dùng đang bật (gọi sau Boot/OTA). */
    suspend fun applyAllSaved(context: Context, prefs: PreferencesManager): BatchFixResult {
        val coreEnabled = prefs.isNotifFixCoreGmsEnabled.first()
        val savedPackages = prefs.notifFixPackages.first()
        if (!coreEnabled && savedPackages.isEmpty()) {
            return BatchFixResult(0, 0, coreGmsOk = true, shizukuAvailable = ShizukuEngine.hasShizukuPermission())
        }
        val result = applyBatch(context, savedPackages, includeCoreGms = coreEnabled)
        if (result.shizukuAvailable && (result.coreGmsOk || result.successCount > 0)) {
            prefs.setNotifFixLastApplied(System.currentTimeMillis())
        }
        return result
    }

    /** Kiểm tra trạng thái kết nối sống của Google Push (FCM/GCM) và danh sách Millet. */
    fun checkPushHealth(context: Context): PushHealthReport {
        if (!ShizukuEngine.hasShizukuPermission()) {
            return PushHealthReport(
                gmsConnection = PushConnectionState.NEEDS_SHIZUKU,
                isDynamicHyperInMillet = null,
                isGmsInMillet = null,
                milletAppCount = 0
            )
        }
        val (_, gcmOut) = ShizukuEngine.execCommand(
            "dumpsys activity service $GMS_PACKAGE/.gcm.GcmService 2>/dev/null | grep -m1 'Is client connected'"
        )
        val connState = when {
            gcmOut.contains("true", ignoreCase = true) -> PushConnectionState.CONNECTED
            gcmOut.contains("false", ignoreCase = true) -> PushConnectionState.DISCONNECTED
            else -> PushConnectionState.UNKNOWN
        }
        val milletSet = parseMilletList(readMilletRaw())
        val (_, fzOut) = ShizukuEngine.execCommand(
            "dumpsys greezer 2>/dev/null | grep -c 'FZ uid ='",
            timeoutSeconds = 3L
        )
        val frozenCount = fzOut.trim().toIntOrNull() ?: 0
        return PushHealthReport(
            gmsConnection = connState,
            isDynamicHyperInMillet = milletSet.contains(context.packageName),
            isGmsInMillet = milletSet.contains(GMS_PACKAGE),
            milletAppCount = milletSet.size,
            frozenCount = frozenCount
        )
    }

    /** Gửi nhịp tim nhẹ để giữ kết nối Google Push (chỉ chạy khi user tự bật Heartbeat). */
    fun sendPushHeartbeat(context: Context) {
        try {
            context.sendBroadcast(Intent("com.google.android.intent.action.GTALK_HEARTBEAT"))
            context.sendBroadcast(Intent("com.google.android.intent.action.MCS_HEARTBEAT"))
        } catch (_: Throwable) {
        }
    }

    /** Mở trang Tự khởi chạy ẩn của Xiaomi/HyperOS (fallback khi không dùng Shizuku). */
    fun openMiuiAutoStartSettings(context: Context) {
        val intent = Intent().apply {
            component = ComponentName(
                "com.miui.securitycenter",
                "com.miui.permcenter.autostart.AutoStartManagementActivity"
            )
            flags = Intent.FLAG_ACTIVITY_NEW_TASK
        }
        try {
            context.startActivity(intent)
        } catch (_: Throwable) {
            openAppDetailsSettings(context, context.packageName)
        }
    }

    /** Mở trang Cài đặt Pin ẩn của HyperOS (Xóa bộ nhớ đệm khi khóa máy / Tiết kiệm pin). */
    fun openMiuiPowerSettings(context: Context) {
        val intent = Intent().apply {
            component = ComponentName(
                "com.miui.powercenter",
                "com.miui.powercenter.PowerSettings"
            )
            flags = Intent.FLAG_ACTIVITY_NEW_TASK
        }
        try {
            context.startActivity(intent)
        } catch (_: Throwable) {
            openAppDetailsSettings(context, context.packageName)
        }
    }

    /** Mở trang Chi tiết ứng dụng để chỉnh Pin/Tự khởi chạy thủ công. */
    fun openAppDetailsSettings(context: Context, packageName: String) {
        val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
            data = Uri.parse("package:$packageName")
            flags = Intent.FLAG_ACTIVITY_NEW_TASK
        }
        try {
            context.startActivity(intent)
        } catch (_: Throwable) {
        }
    }
}
