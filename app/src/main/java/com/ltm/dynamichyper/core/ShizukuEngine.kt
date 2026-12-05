package com.ltm.dynamichyper.core

import android.app.Notification
import android.content.Context
import android.content.pm.PackageManager
import android.provider.Settings
import android.util.Log
import androidx.core.app.NotificationManagerCompat
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import rikka.shizuku.Shizuku

/**
 * Điều phối quyền hạn cấp cao qua Shizuku.
 * Hỗ trợ cơ chế "Cấp 1 Lần — Hoạt Động Độc Lập Ngay Cả Khi Tắt Tùy Chọn Nhà Phát Triển":
 * - Sửa lỗi `Shizuku.newProcess` (dùng `getDeclaredMethod` cho phương thức private static trong Shizuku API 13.1.5
 *   kèm fallback qua `IShizukuService.newProcess` trực tiếp).
 * - Khóa mạng và đóng băng tiến trình `com.xiaomi.xmsf` ở cả 4 tầng (RAM Firewall Chain 9 & Chain 3,
 *   Persistent `/data/system/netpolicy.xml`, Persistent `/data/system/appops.xml`, Standby Bucket `restricted`
 *   và `am force-stop com.xiaomi.xmsf`).
 * - Nhờ các chính sách này được Android lưu trực tiếp trong `system_server` và trên đĩa `/data/system/`,
 *   ngay cả khi người dùng tắt hoàn toàn Gỡ lỗi không dây và tắt luôn công tắc "Tùy chọn nhà phát triển",
 *   `com.xiaomi.xmsf` vẫn bị chặn kết nối máy chủ (-300) và Đảo Động vẫn hoạt động 24/7!
 */
object ShizukuEngine {
    private const val TAG = "DynamicHyper:Shizuku"
    private const val PREFS_NAME = "shizuku_one_time_state"
    private const val KEY_ACTIVATED_EVER = "one_time_activated_ever"
    private const val KEY_ACTIVATED_BOOT_COUNT = "one_time_boot_count"
    private const val KEY_ACTIVATED_TIMESTAMP = "one_time_timestamp"

    private val notifyMutex = Mutex()
    private val postedActiveIds = java.util.concurrent.ConcurrentHashMap.newKeySet<Int>()

    @Volatile
    private var prewarmedThisProcess = false

    @Volatile
    var lastNotifyDelayMs: Long = -1L
        private set

    private val optimizing = java.util.concurrent.atomic.AtomicBoolean(false)

    /**
     * Làm nóng khóa XMSF trước lần gửi đầu tiên của process.
     *
     * `postNotificationSafely` giữ `notifyMutex` và chạy `applyXmsfBypass()` TRƯỚC khi notify.
     * Trên máy China, lần đầu có thể mất 2-8 giây (6 lệnh shell + force-stop XMSF), khiến người
     * dùng bấm Test/Đảo lần đầu tưởng app "liệt" rồi bấm lại. Prewarm lúc mở app/listener connect
     * để lần gửi thật gần như tức thời.
     */
    suspend fun prewarmXmsfBypass(context: Context) {
        if (prewarmedThisProcess) return
        if (!hasShizukuPermission()) return
        if (!RomDiagnostics.isXmsfInstalled(context)) {
            prewarmedThisProcess = true
            return
        }
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            notifyMutex.withLock {
                if (prewarmedThisProcess) return@withLock
                try {
                    if (!XmsfNetworkHelper.isBlockedInCurrentSession) {
                        applyXmsfBypass(context.applicationContext)
                    }
                } catch (t: Throwable) {
                    AppLogger.w(TAG, "Prewarm XMSF gặp lỗi: ${t.message}")
                } finally {
                    prewarmedThisProcess = true
                }
            }
        }
    }


    fun clearPostedActiveId(id: Int) {
        postedActiveIds.remove(id)
    }

    fun isPostedActive(id: Int): Boolean = postedActiveIds.contains(id)

    /** True nếu XMSF đã bị khóa đầy đủ (FULL_LOCKED) trong phiên này. */
    fun isXmsfLocked(): Boolean = lastXmsfReport?.tier == XmsfLockTier.FULL_LOCKED

    enum class ShizukuStatus {
        READY,
        NO_PERMISSION,
        NOT_RUNNING
    }

    fun getShizukuStatus(): ShizukuStatus {
        if (!isShizukuAvailable()) return ShizukuStatus.NOT_RUNNING
        return if (hasShizukuPermission()) ShizukuStatus.READY else ShizukuStatus.NO_PERMISSION
    }

    fun openShizukuApp(context: Context): Boolean {
        return try {
            val intent = context.packageManager.getLaunchIntentForPackage("moe.shizuku.privileged.api")
            if (intent != null) {
                intent.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                context.startActivity(intent)
                true
            } else {
                false
            }
        } catch (_: Throwable) {
            false
        }
    }

    fun isShizukuAvailable(): Boolean {
        return try {
            Shizuku.pingBinder()
        } catch (e: Throwable) {
            false
        }
    }

    fun hasShizukuPermission(): Boolean {
        return try {
            if (!isShizukuAvailable()) return false
            if (Shizuku.isPreV11()) return false
            Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
        } catch (e: Throwable) {
            false
        }
    }

    fun requestShizukuPermission(requestCode: Int = 1001) {
        try {
            if (isShizukuAvailable() && !hasShizukuPermission()) {
                Shizuku.requestPermission(requestCode)
            }
        } catch (e: Throwable) {
            Log.e(TAG, "Request Shizuku permission failed", e)
        }
    }

    fun getCurrentBootCount(context: Context): Int = try {
        Settings.Global.getInt(context.contentResolver, Settings.Global.BOOT_COUNT, -1)
    } catch (_: Throwable) {
        -1
    }

    /**
     * Ghi nhận đã kích hoạt Shizuku 1 lần thành công (kèm BOOT_COUNT hiện tại).
     */
    fun markOneTimeActivated(context: Context) {
        try {
            val bootCount = getCurrentBootCount(context)
            context.applicationContext
                .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putBoolean(KEY_ACTIVATED_EVER, true)
                .putInt(KEY_ACTIVATED_BOOT_COUNT, bootCount)
                .putLong(KEY_ACTIVATED_TIMESTAMP, System.currentTimeMillis())
                .apply()
            XmsfNetworkHelper.markBlockedInSession()
        } catch (e: Throwable) {
            Log.w(TAG, "Failed to persist one-time activation state: ${e.message}")
        }
    }

    /**
     * Kiểm tra xem máy đã từng được kích hoạt tối ưu hóa 1-chạm qua Shizuku hay chưa.
     */
    fun isOneTimeOptimizationActive(context: Context): Boolean {
        if (hasShizukuPermission()) return true
        return try {
            val sp = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            sp.getBoolean(KEY_ACTIVATED_EVER, false)
        } catch (_: Throwable) {
            false
        }
    }

    /**
     * Kiểm tra xem lần kích hoạt Shizuku gần nhất có nằm trong cùng chu kỳ khởi động máy (cùng BOOT_COUNT) hay không.
     */
    fun isIsolatedInCurrentBoot(context: Context): Boolean {
        return try {
            val sp = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            if (!sp.getBoolean(KEY_ACTIVATED_EVER, false)) return false
            val savedBoot = sp.getInt(KEY_ACTIVATED_BOOT_COUNT, -2)
            val currentBoot = getCurrentBootCount(context)
            savedBoot != -2 && savedBoot == currentBoot
        } catch (_: Throwable) {
            false
        }
    }

    fun getLastActivatedTimestamp(context: Context): Long = try {
        context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getLong(KEY_ACTIVATED_TIMESTAMP, 0L)
    } catch (_: Throwable) {
        0L
    }

    /**
     * Thực thi lệnh shell thông qua Shizuku Process an toàn.
     * LƯU Ý QUAN TRỌNG: Trong `rikka.shizuku:api:13.1.5`, hàm `Shizuku.newProcess` có phạm vi `private static`,
     * do đó BẮT BUỘC phải dùng `getDeclaredMethod("newProcess", ...)` với `isAccessible = true`
     * (thay vì `getMethod` vốn chỉ tìm hàm public và gây lỗi NoSuchMethodException trên Android 17).
     */
    fun execCommand(command: String, timeoutSeconds: Long = 8L): Pair<Int, String> {
        return try {
            val method = try {
                Shizuku::class.java.getDeclaredMethod(
                    "newProcess",
                    Array<String>::class.java,
                    Array<String>::class.java,
                    String::class.java
                )
            } catch (_: NoSuchMethodException) {
                Shizuku::class.java.getMethod(
                    "newProcess",
                    Array<String>::class.java,
                    Array<String>::class.java,
                    String::class.java
                )
            }
            method.isAccessible = true
            // Gộp stderr vào stdout (2>&1) và áp timeout linh hoạt để tuyệt đối không bị treo vô hạn
            val process = method.invoke(null, arrayOf("sh", "-c", "$command 2>&1"), null, null) as Process
            val output = StringBuilder()
            val readerThread = Thread {
                try {
                    process.inputStream.bufferedReader().use { reader ->
                        var line: String?
                        while (reader.readLine().also { line = it } != null) {
                            output.append(line).append("\n")
                        }
                    }
                } catch (_: Throwable) {}
            }
            readerThread.start()
            // LƯU Ý QUAN TRỌNG: KHÔNG dùng `process.waitFor(timeout, TimeUnit)` vì Java gọi vòng lặp `exitValue()`
            // và chỉ bắt `IllegalThreadStateException`, trong khi `ShizukuRemoteProcess.exitValue()` qua Binder IPC
            // ném `IllegalArgumentException: process hasn't exited`! Gọi trực tiếp `process.waitFor()` trên thread riêng.
            var exitCode = -1
            var waitError: Throwable? = null
            val waitThread = Thread {
                try {
                    exitCode = process.waitFor()
                } catch (t: Throwable) {
                    waitError = t
                }
            }
            waitThread.start()
            waitThread.join(timeoutSeconds * 1000L)
            if (waitThread.isAlive) {
                try { process.destroyForcibly() } catch (_: Throwable) {}
                waitThread.interrupt()
                readerThread.join(400)
                Log.w(TAG, "Shell command timed out (${timeoutSeconds}s): $command")
                return Pair(-1, "Command timed out")
            }
            readerThread.join(800)
            try { process.destroy() } catch (_: Throwable) {}
            if (waitError != null) {
                throw waitError!!
            }
            Pair(exitCode, output.toString().trim())
        } catch (e: Throwable) {
            val rootCause = (e as? java.lang.reflect.InvocationTargetException)?.targetException ?: e
            Log.e(TAG, "Failed to exec: $command", rootCause)
            AppLogger.e(TAG, "execCommand lỗi (${rootCause.javaClass.simpleName}): ${rootCause.message}")
            Pair(-1, rootCause.message ?: rootCause.javaClass.simpleName)
        }
    }

    enum class XmsfLockTier(val label: String) {
        FULL_LOCKED("Khóa mạng đầy đủ (Wi-Fi + 4G)"),
        PARTIAL_BG_ONLY("Chỉ hạn chế nền (chưa chặn được Wi-Fi)"),
        SKIPPED_GLOBAL_NOT_NEEDED("Bỏ qua an toàn trên ROM Global (Đảo hoạt động bình thường)"),
        NOT_NEEDED_NO_XMSF("Không có gói XMSF trên ROM"),
        FAILED("Không thể khóa trên ROM này")
    }

    data class XmsfBypassReport(
        val tier: XmsfLockTier,
        val romVariant: RomDiagnostics.RomVariant,
        val sdkInt: Int,
        val shizukuUid: Int,
        val xmsfUid: Int = -1,
        val ipcFirewallOk: Boolean = false,
        val ipcBackend: String = "none",
        val pkgNetOk: Boolean = false,
        val chain3Ok: Boolean = false,
        val bgNetOk: Boolean = false,
        val netPolicyOk: Boolean = false,
        val appOpsOk: Boolean = false,
        val forceStopOk: Boolean = false
    ) {
        fun summary(): String =
            "${tier.label} [ROM=${romVariant.name}, SDK=$sdkInt, shizukuUid=$shizukuUid, " +
                "ipcFw=$ipcFirewallOk($ipcBackend), pkgNet=$pkgNetOk, chain3=$chain3Ok, bgNet=$bgNetOk, netPolicy=$netPolicyOk, appOps=$appOpsOk, stop=$forceStopOk]"
    }

    @Volatile
    var lastXmsfReport: XmsfBypassReport? = null
        private set

    fun getShizukuUidSafe(): Int = try {
        if (isShizukuAvailable()) Shizuku.getUid() else -1
    } catch (_: Throwable) {
        -1
    }

    /**
     * Kiểm tra lệnh shell thực sự thành công (exitCode == 0 và không chứa lỗi SecurityException / Unknown command).
     */
    internal fun isShellCommandCleanSuccess(exitCode: Int, output: String): Boolean {
        if (exitCode != 0) return false
        val low = output.lowercase()
        return !low.contains("securityexception") &&
            !low.contains("unknown command") &&
            !low.contains("permission denial") &&
            !low.contains("error:") &&
            !low.contains("exception:")
    }

    /**
     * Chính sách thông minh theo ROM:
     * - China ROM: luôn cần khóa XMSF để chặn cloud whitelist xóa Đảo.
     * - Global / EEA / IN / ID / TW / RU / Xiaomi.eu: mặc định BỎ QUA khóa XMSF (bảo toàn Mi Cloud, Find Device, Mi Fitness)
     *   khi `canShowFocus != false` và chưa ghi nhận đảo bị xóa; chỉ tự khóa nếu `canShowFocus == false`, `lostIslands > 0` hoặc `forceLock == true`.
     */
    internal fun shouldApplyXmsfLock(
        romVariant: RomDiagnostics.RomVariant,
        canShowFocus: Boolean?,
        lostIslands: Int,
        forceLock: Boolean
    ): Boolean {
        if (forceLock) return true
        if (romVariant == RomDiagnostics.RomVariant.CHINA) return true
        if (canShowFocus == false) return true
        if (lostIslands > 0) return true
        return false
    }

    /**
     * Chỉ coi là FULL_LOCKED khi CÓ deny thật trên firewall (IPC chain 9 thành công, hoặc
     * OEM_DENY_3/chain3 đã bật + deny bit được verify bằng get-*).
     *
     * Lưu ý: `set-package-networking-enabled false` exit 0 chỉ đặt deny bit trong chain3 —
     * nếu chain chưa bật (`chain:disabled`) thì bit đó KHÔNG có tác dụng (xác nhận từ
     * `cmd connectivity help` trên thiết bị). `pkgNetOk` một mình không được tính là khóa đủ,
     * vì nó khiến Wi-Fi (unmetered) vẫn qua được: XMSF sống lại khi bật Wi-Fi và xóa đảo.
     */
    internal fun classifyXmsfTier(
        ipcFirewallOk: Boolean,
        pkgNetOk: Boolean,
        netPolicyOk: Boolean,
        appOpsOk: Boolean,
        chain3Ok: Boolean = false
    ): XmsfLockTier = when {
        ipcFirewallOk || chain3Ok -> XmsfLockTier.FULL_LOCKED
        netPolicyOk || appOpsOk || pkgNetOk -> XmsfLockTier.PARTIAL_BG_ONLY
        else -> XmsfLockTier.FAILED
    }

    /** Output mẫu: `chain:enabled` / `chain:disabled`. */
    internal fun parseChain3Enabled(output: String): Boolean =
        output.contains("chain:enabled")

    /** Output mẫu: `com.xiaomi.xmsf:deny`, `10207: deny`. */
    internal fun parseNetworkingDeny(output: String): Boolean =
        output.contains(":deny") || output.contains(": deny")

    /**
     * Tạo danh sách lệnh cấp quyền tương thích chuẩn từng phiên bản Android (13 / 14 / 15 / 16+)
     * và từng mức quyền Shizuku (Root uid=0 vs ADB Shell uid=2000).
     */
    internal fun buildGrantCommandPlan(
        packageName: String,
        myUid: Int,
        targetProtocol: Int,
        sdkInt: Int,
        shizukuUid: Int
    ): List<String> = buildList {
        add("cmd notification allow_listener $packageName/com.ltm.dynamichyper.service.DynamicNotificationService")
        add("dumpsys deviceidle whitelist +$packageName")
        add("am set-standby-bucket $packageName active")
        add("dumpsys greezer LM add $packageName")
        if (myUid > 0) {
            add("cmd netpolicy add restrict-background-whitelist $myUid")
        }
        // `persist.sys.*` chỉ ghi được khi Shizuku chạy quyền Root (uid=0); trên ADB Shell (uid=2000) SELinux luôn chặn
        if (shizukuUid == 0) {
            add("setprop persist.sys.feature.island true")
        }
        add("settings put system notification_focus_protocol $targetProtocol")
        add("cmd appops set $packageName RUN_IN_BACKGROUND allow")
        add("cmd appops set $packageName RUN_ANY_IN_BACKGROUND allow")
        add("cmd appops set $packageName START_FOREGROUND allow")
        add("cmd appops set $packageName 10008 allow")
        add("cmd appops set $packageName 10020 allow")
        add("cmd appops set $packageName 10021 allow")
        add("cmd appops set $packageName 10033 allow")
        add("cmd appops set $packageName 10042 allow")
        add("cmd appops set $packageName SYSTEM_ALERT_WINDOW allow")
        add("pm grant $packageName android.permission.POST_NOTIFICATIONS")
        add("pm grant $packageName android.permission.BLUETOOTH_CONNECT")
        add("pm grant $packageName android.permission.WRITE_SECURE_SETTINGS")
        // Quyền Promoted Live Updates chỉ tồn tại từ Android 16 (API 36 / HyperOS 3)
        // POST_PROMOTED_NOTIFICATIONS là appop-permission, cấp qua cmd appops set (không dùng pm grant)
        if (sdkInt >= 36) {
            add("cmd appops set $packageName POST_PROMOTED_NOTIFICATIONS allow")
        }
    }

    /**
     * Tự động áp dụng toàn bộ tối ưu hóa HyperOS chỉ với 1-chạm.
     * Sau khi hàm này chạy xong, người dùng có thể tắt Gỡ lỗi không dây và tắt cả Tùy chọn nhà phát triển.
     */
    fun applyOneTouchOptimizations(context: Context, forceXmsfLock: Boolean = false): Boolean {
        if (!optimizing.compareAndSet(false, true)) {
            Log.d(TAG, "applyOneTouchOptimizations đang chạy ở luồng khác -> bỏ qua lệnh gọi trùng")
            return true
        }
        try {
            val packageName = context.packageName
            val targetProtocol = FocusProtocolHelper.getFocusProtocolVersion(context)
            val sdkInt = android.os.Build.VERSION.SDK_INT
            val shizukuUid = getShizukuUidSafe()

            val myUid = try { context.packageManager.getPackageUid(packageName, 0) } catch (_: Throwable) { -1 }
            val commands = buildGrantCommandPlan(
                packageName = packageName,
                myUid = myUid,
                targetProtocol = targetProtocol,
                sdkInt = sdkInt,
                shizukuUid = shizukuUid
            )

            var successCount = 0
            for (cmd in commands) {
                val (code, out) = execCommand(cmd)
                Log.d(TAG, "Exec: $cmd -> code $code, out: $out")
                if (isShellCommandCleanSuccess(code, out)) {
                    successCount++
                } else {
                    AppLogger.w(TAG, "Bỏ qua lệnh không hỗ trợ trên ROM này: $cmd (exit=$code ${out.take(80)})")
                }
            }
            NotificationFixEngine.addToMilletNoRestrict(listOf(packageName))

            val xmsfOk = applyXmsfBypass(context, forceLock = forceXmsfLock)
            if (successCount > 0 || xmsfOk) {
                markOneTimeActivated(context)
                AppLogger.i(
                    TAG,
                    "✓ Đã kích hoạt Chế độ Độc Lập 1-Chạm ($successCount/${commands.size} lệnh thành công, " +
                        "XMSF=${lastXmsfReport?.tier?.name ?: xmsfOk})."
                )
            }
            return successCount > 0 || xmsfOk
        } finally {
            optimizing.set(false)
        }
    }

    /**
     * Khóa mạng và hạn chế nền `com.xiaomi.xmsf` tương thích đa ROM (Android 13–17, HyperOS 1–4):
     * - Tầng chặn Wi-Fi + 4G thật: bật `FIREWALL_CHAIN_OEM_DENY_3` (`set-chain3-enabled true`)
     *   TRƯỚC khi đặt deny bit (`set-package-networking-enabled false`) — theo `cmd connectivity help`,
     *   deny bit "has no effect if the chain is disabled". Thiếu bước này thì Wi-Fi (unmetered)
     *   vẫn qua được và XMSF xóa đảo mỗi khi bật Wi-Fi (đã xác minh trên onyx/OS4).
     * - Kèm tắt allow bit nền (`set-background-networking-enabled-for-uid <uid> false`).
     * - Tự động bỏ qua an toàn trên ROM Global/EEA/Xiaomi.eu nếu Focus Island đang chạy bình thường (`canShowFocus != false` & `lost == 0`).
     * - Chỉ báo FULL_LOCKED khi verify bằng `get-chain3-enabled`/`get-package-networking-enabled`
     *   thấy deny thật; không bao giờ báo thành công giả từ exit code.
     */
    fun applyXmsfBypass(context: Context, forceLock: Boolean = false): Boolean {
        val romVariant = RomDiagnostics.currentRomVariant()
        val sdkInt = android.os.Build.VERSION.SDK_INT
        val shizukuUid = getShizukuUidSafe()

        try {
            val pm = context.packageManager
            val xmsfUid = try {
                pm.getPackageUid("com.xiaomi.xmsf", 0)
            } catch (e: Exception) {
                lastXmsfReport = XmsfBypassReport(
                    tier = XmsfLockTier.NOT_NEEDED_NO_XMSF,
                    romVariant = romVariant,
                    sdkInt = sdkInt,
                    shizukuUid = shizukuUid
                )
                AppLogger.i(TAG, "Máy không có com.xiaomi.xmsf (${romVariant.label}) -> không cần khóa XMSF")
                markOneTimeActivated(context)
                return true
            }

            val canShowFocus = FocusProtocolHelper.canShowFocus(context)
            val lostIslands = IslandProbe.stats.value.lost
            if (!shouldApplyXmsfLock(romVariant, canShowFocus, lostIslands, forceLock)) {
                lastXmsfReport = XmsfBypassReport(
                    tier = XmsfLockTier.SKIPPED_GLOBAL_NOT_NEEDED,
                    romVariant = romVariant,
                    sdkInt = sdkInt,
                    shizukuUid = shizukuUid,
                    xmsfUid = xmsfUid
                )
                AppLogger.i(
                    TAG,
                    "✓ ROM ${romVariant.label} không chặn Đảo (canShowFocus=$canShowFocus, lost=$lostIslands) " +
                        "-> giữ nguyên XMSF để bảo toàn dịch vụ Xiaomi."
                )
                markOneTimeActivated(context)
                return true
            }

            // 1. Hook IPC ShizukuBinderWrapper trực tiếp (chỉ OEM_DENY_CHAIN = 9 + INetworkPolicyManager + forceStopPackage)
            var ipcFirewallOk = false
            var ipcNetPolicyOk = false
            var ipcForceStopOk = false
            var ipcBackend = "none"
            try {
                val hookRes = ShizukuHook.setPackageNetworkingDetailed(xmsfUid, false)
                ipcFirewallOk = hookRes.firewallChainOk
                ipcNetPolicyOk = hookRes.netPolicyOk
                ipcForceStopOk = hookRes.forceStopOk
                ipcBackend = hookRes.backendUsed
            } catch (e: Throwable) {
                AppLogger.w(TAG, "ShizukuHook IPC cảnh báo: ${e.message}")
            }

            // 2. Shell chặn mạng toàn phần (Wi-Fi + 4G) qua OEM_DENY_3 (chain 3):
            //    BẮT BUỘC bật chain trước — deny bit không có tác dụng khi chain disabled
            //    (lỗi cũ: chỉ gọi set-package-networking-enabled, exit 0 nhưng Wi-Fi vẫn qua).
            var pkgNetOk = false
            var chain3Ok = false
            var bgNetOk = false
            run {
                val (cChain, outChain) = execCommand("cmd connectivity set-chain3-enabled true")
                val chainCmdOk = isShellCommandCleanSuccess(cChain, outChain)
                val (c2, out2) = execCommand("cmd connectivity set-package-networking-enabled false com.xiaomi.xmsf")
                pkgNetOk = isShellCommandCleanSuccess(c2, out2)
                val (cBg, outBg) = execCommand("cmd connectivity set-background-networking-enabled-for-uid $xmsfUid false")
                bgNetOk = isShellCommandCleanSuccess(cBg, outBg)
                // Verify trạng thái thật bằng get-* thay vì tin exit code:
                //   get-chain3-enabled -> "chain:enabled" | "chain:disabled"
                //   get-package-networking-enabled -> "com.xiaomi.xmsf:deny"
                //   get-background-networking-enabled-for-uid -> "<uid>: deny"
                val (_, outChainState) = execCommand("cmd connectivity get-chain3-enabled")
                val (_, outPkgState) = execCommand("cmd connectivity get-package-networking-enabled com.xiaomi.xmsf")
                val (_, outBgState) = execCommand("cmd connectivity get-background-networking-enabled-for-uid $xmsfUid")
                chain3Ok = chainCmdOk && pkgNetOk && parseChain3Enabled(outChainState) && parseNetworkingDeny(outPkgState)
                bgNetOk = bgNetOk && parseNetworkingDeny(outBgState)
                AppLogger.i(
                    TAG,
                    "Chain3 verify: enabled=${parseChain3Enabled(outChainState)} ($outChainState), " +
                        "pkg=${outPkgState}, bg=${outBgState}, chain3Ok=$chain3Ok, bgNetOk=$bgNetOk"
                )
            }

            // 3. Ghi chính sách hạn chế nền bền vững xuống /data/system/netpolicy.xml & appops.xml
            val (cNet, outNet) = execCommand("cmd netpolicy add restrict-background-blacklist $xmsfUid")
            val (cBg1, outBg1) = execCommand("cmd appops set com.xiaomi.xmsf RUN_IN_BACKGROUND ignore")
            val (cBg2, outBg2) = execCommand("cmd appops set com.xiaomi.xmsf RUN_ANY_IN_BACKGROUND ignore")
            execCommand("cmd appops set com.xiaomi.xmsf WAKE_LOCK ignore")
            execCommand("am set-standby-bucket com.xiaomi.xmsf restricted")
            val (cStop, outStop) = execCommand("am force-stop com.xiaomi.xmsf")

            val netPolicyOk = ipcNetPolicyOk || isShellCommandCleanSuccess(cNet, outNet)
            val appOpsOk = isShellCommandCleanSuccess(cBg1, outBg1) || isShellCommandCleanSuccess(cBg2, outBg2)
            val forceStopOk = ipcForceStopOk || isShellCommandCleanSuccess(cStop, outStop)
            val tier = classifyXmsfTier(ipcFirewallOk, pkgNetOk, netPolicyOk, appOpsOk, chain3Ok)

            val report = XmsfBypassReport(
                tier = tier,
                romVariant = romVariant,
                sdkInt = sdkInt,
                shizukuUid = shizukuUid,
                xmsfUid = xmsfUid,
                ipcFirewallOk = ipcFirewallOk,
                ipcBackend = ipcBackend,
                pkgNetOk = pkgNetOk,
                chain3Ok = chain3Ok,
                bgNetOk = bgNetOk,
                netPolicyOk = netPolicyOk,
                appOpsOk = appOpsOk,
                forceStopOk = forceStopOk
            )
            lastXmsfReport = report

            when (tier) {
                XmsfLockTier.FULL_LOCKED -> {
                    markOneTimeActivated(context)
                    AppLogger.i(TAG, "✓ Đã khóa cứng XMSF đa tầng: ${report.summary()}")
                    return true
                }
                XmsfLockTier.PARTIAL_BG_ONLY -> {
                    markOneTimeActivated(context)
                    AppLogger.w(TAG, "⚠ Khóa XMSF mức nền (OEM_DENY_3/chain9 không khả dụng — Wi-Fi có thể vẫn qua được): ${report.summary()}")
                    return true
                }
                else -> {
                    AppLogger.e(TAG, "✗ Không khóa được XMSF trên ROM này: ${report.summary()}")
                    return false
                }
            }
        } catch (e: Throwable) {
            AppLogger.e(TAG, "Lỗi khi chạy applyXmsfBypass: ${e.message}", e)
        }
        return false
    }

    /**
     * Bật / Tắt chặn màn hình bung toàn màn hình khi cuộc gọi đến
     */
    fun setFullScreenCallBlocked(packageName: String, blocked: Boolean): Boolean {
        // Chặn full-screen call là tính năng PRO — không có license thì không được thực thi.
        if (blocked && !com.ltm.dynamichyper.billing.LicenseManager.hasAccess(
                com.ltm.dynamichyper.billing.ProFeature.ADVANCED_ISLANDS
            )
        ) {
            Log.w(TAG, "Từ chối bật chặn full-screen call: chưa có PRO")
            return false
        }
        val mode = if (blocked) "ignore" else "allow"
        val (code, _) = execCommand("cmd appops set $packageName USE_FULL_SCREEN_INTENT $mode")
        return code == 0
    }

    fun blockAllFullScreenCalls(blocked: Boolean): Boolean {
        val callApps = listOf(
            "com.zing.zalo",
            "com.facebook.orca",
            "org.telegram.messenger",
            "com.whatsapp"
        )
        var allSuccess = true
        for (pkg in callApps) {
            val s = setFullScreenCallBlocked(pkg, blocked)
            if (!s) allSuccess = false
        }
        Log.i(TAG, "Block all full screen calls ($blocked): $allSuccess")
        return allSuccess
    }

    /**
     * Thu hồi toàn bộ quyền đã cấp & khôi phục trạng thái hệ thống nguyên bản bằng 1 nút bấm duy nhất.
     */
    fun revokeAllGrantedPermissions(context: Context): Boolean {
        val packageName = context.packageName
        var usedShizuku = false

        try {
            NotificationManagerCompat.from(context).cancelAll()
            postedActiveIds.clear()
            context.applicationContext
                .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .clear()
                .apply()
        } catch (_: Throwable) {}

        if (hasShizukuPermission()) {
            usedShizuku = true
            try {
                val xmsfUid = try {
                    context.packageManager.getPackageUid("com.xiaomi.xmsf", 0)
                } catch (_: Exception) { -1 }

                if (xmsfUid > 0) {
                    try { ShizukuHook.setPackageNetworkingDetailed(xmsfUid, true) } catch (_: Throwable) {}
                    // Mở khóa đúng thứ tự ngược với applyXmsfBypass: xóa deny bit -> cho phép nền -> tắt chain3.
                    execCommand("cmd connectivity set-package-networking-enabled true com.xiaomi.xmsf")
                    execCommand("cmd connectivity set-background-networking-enabled-for-uid $xmsfUid true")
                    execCommand("cmd connectivity set-chain3-enabled false")
                    execCommand("cmd netpolicy remove restrict-background-blacklist $xmsfUid")
                    execCommand("cmd appops set com.xiaomi.xmsf RUN_IN_BACKGROUND allow")
                    execCommand("cmd appops set com.xiaomi.xmsf RUN_ANY_IN_BACKGROUND allow")
                    execCommand("cmd appops set com.xiaomi.xmsf WAKE_LOCK allow")
                    execCommand("am set-standby-bucket com.xiaomi.xmsf active")
                    lastXmsfReport = null
                }
            } catch (_: Throwable) {}

            blockAllFullScreenCalls(false)

            val revokeCommands = listOf(
                "cmd notification disallow_listener $packageName/com.ltm.dynamichyper.service.DynamicNotificationService",
                "dumpsys deviceidle whitelist -$packageName",
                "cmd appops set $packageName AUTO_START ignore",
                "cmd appops set $packageName 10008 ignore",
                "cmd appops set $packageName 10020 ignore",
                "cmd appops set $packageName 10021 ignore",
                "cmd appops set $packageName 10033 ignore",
                "cmd appops set $packageName SYSTEM_ALERT_WINDOW ignore",
                "pm revoke $packageName android.permission.BLUETOOTH_CONNECT",
                "pm revoke $packageName android.permission.POST_NOTIFICATIONS"
            )
            for (cmd in revokeCommands) {
                execCommand(cmd)
            }
            AppLogger.i(TAG, "✓ Đã thu hồi toàn bộ quyền hệ thống & khôi phục XMSF nguyên bản qua Shizuku")
        }

        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
            try {
                context.revokeSelfPermissionsOnKill(
                    listOf(
                        android.Manifest.permission.POST_NOTIFICATIONS,
                        android.Manifest.permission.BLUETOOTH_CONNECT
                    )
                )
            } catch (_: Throwable) {}
        }

        return usedShizuku
    }

    /**
     * Gửi thông báo Đảo Tiêu Điểm an toàn:
     * - Khi Shizuku đang bật: Nếu là lần đầu trong phiên (`!XmsfNetworkHelper.isBlockedInCurrentSession`),
     *   chạy ngay `applyXmsfBypass(context)` để khóa cả 4 tầng (RAM + Disk `/data/system/` + `force-stop` XMSF)
     *   để chuẩn bị sẵn sàng cho việc người dùng tắt Tùy chọn nhà phát triển bất cứ lúc nào.
     * - Khi người dùng đã tắt Tùy chọn nhà phát triển (`!hasShizukuPermission()`): Bắn trực tiếp 0ms,
     *   dựa trên chính sách khóa bền vững đã ghi xuống `/data/system/` từ trước.
     */
    suspend fun postNotificationSafely(
        context: Context,
        id: Int,
        notification: Notification,
        skipProbe: Boolean = false
    ) {
        val isOnlyAlertOnce = (notification.flags and Notification.FLAG_ONLY_ALERT_ONCE) != 0
        val alreadyActive = postedActiveIds.contains(id)

        if (alreadyActive && isOnlyAlertOnce && XmsfNetworkHelper.isBlockedInCurrentSession) {
            try {
                NotificationManagerCompat.from(context).notify(id, notification)
                if (!skipProbe) {
                    IslandProbe.track(context, id, "in-place update (0ms, XMSF đã khóa)")
                }
            } catch (se: SecurityException) {
                Log.w(TAG, "Thiếu quyền POST_NOTIFICATIONS khi bắn id=$id: ${se.message}")
            }
            return
        }

        val notifyStartedAt = android.os.SystemClock.elapsedRealtime()
        var path: String = ""
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            notifyMutex.withLock {
                val hasXmsf = RomDiagnostics.isXmsfInstalled(context)
                if (hasShizukuPermission()) {
                    val isolated = if (hasXmsf) {
                        if (!XmsfNetworkHelper.isBlockedInCurrentSession) {
                            applyXmsfBypass(context)
                        } else {
                            XmsfNetworkHelper.ensureXmsfBlocked(context)
                        }
                    } else {
                        true
                    }
                    if (isolated) {
                        markOneTimeActivated(context)
                    } else if (hasXmsf) {
                        AppLogger.w(TAG, "Khóa mạng XMSF thất bại (id=$id): đảo có thể bị XMSF xóa")
                    }
                    try {
                        NotificationManagerCompat.from(context).notify(id, notification)
                        postedActiveIds.add(id)
                    } catch (se: SecurityException) {
                        Log.w(TAG, "Thiếu quyền POST_NOTIFICATIONS (id=$id): ${se.message}")
                        return@withLock
                    }
                    Log.d(TAG, "✓ Đã bắn Focus Notification thành công (id=$id, keepBlocked=true)")
                    path = when {
                        !hasXmsf -> "direct (máy không có XMSF)"
                        isolated -> "đã khóa XMSF đa tầng bền vững (Shizuku đang bật)"
                        else -> "cách ly XMSF FAILED"
                    }
                } else {
                    try {
                        NotificationManagerCompat.from(context).notify(id, notification)
                        postedActiveIds.add(id)
                    } catch (se: SecurityException) {
                        Log.w(TAG, "Thiếu quyền POST_NOTIFICATIONS (id=$id): ${se.message}")
                        return@withLock
                    }
                    val sameBoot = isIsolatedInCurrentBoot(context)
                    val everActivated = isOneTimeOptimizationActive(context)
                    Log.d(TAG, "✓ Đã bắn Focus Notification ở chế độ độc lập (id=$id, sameBoot=$sameBoot, ever=$everActivated)")
                    path = when {
                        !hasXmsf -> "direct (máy không có XMSF)"
                        sameBoot -> "chế độ độc lập (XMSF đã khóa đa tầng, Tùy chọn nhà phát triển / Shizuku đã tắt)"
                        everActivated -> "chế độ độc lập sau khởi động lại (NetPolicy/AppOps, Shizuku tắt)"
                        else -> "hybrid Focus + Android 16 Promoted LiveUpdate (chưa từng kích hoạt Shizuku)"
                    }
                }
            }
        }
        if (path.isEmpty()) return
        lastNotifyDelayMs = android.os.SystemClock.elapsedRealtime() - notifyStartedAt
        Log.d(TAG, "notifyDelayMs=$lastNotifyDelayMs (id=$id, path=$path)")
        if (!skipProbe) {
            IslandProbe.track(context, id, path)
        }
    }
}
