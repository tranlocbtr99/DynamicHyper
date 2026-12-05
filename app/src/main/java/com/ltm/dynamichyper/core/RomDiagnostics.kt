package com.ltm.dynamichyper.core

import android.app.NotificationManager
import android.app.usage.UsageStatsManager
import android.content.Context
import android.os.Build
import android.provider.Settings

/**
 * Thu thập thông tin ROM / môi trường để đưa vào đầu nhật ký chẩn đoán.
 * Mọi trường đều đọc an toàn: lỗi một trường không làm hỏng cả báo cáo.
 */
object RomDiagnostics {

    private const val XMSF_PACKAGE = "com.xiaomi.xmsf"
    private const val SHIZUKU_PACKAGE = "moe.shizuku.privileged.api"

    fun prop(key: String): String {
        try {
            val clazz = Class.forName("android.os.SystemProperties")
            val get = clazz.getDeclaredMethod("get", String::class.java, String::class.java)
            get.isAccessible = true
            val v = (get.invoke(null, key, "") as? String).orEmpty()
            if (v.isNotBlank()) return v
        } catch (_: Throwable) {
        }
        return try {
            val p = Runtime.getRuntime().exec(arrayOf("getprop", key))
            p.inputStream.bufferedReader().use { it.readLine()?.trim().orEmpty() }
        } catch (_: Throwable) {
            ""
        }
    }

    enum class RomVariant(val label: String) {
        CHINA("China ROM (CN)"),
        GLOBAL("Global ROM (MI)"),
        EEA("EEA / Châu Âu (EU)"),
        INDIA("India ROM (IN)"),
        INDONESIA("Indonesia ROM (ID)"),
        TAIWAN("Taiwan ROM (TW)"),
        RUSSIA("Russia ROM (RU)"),
        XIAOMI_EU("Xiaomi.eu"),
        CUSTOM_OTHER("Custom / Khác")
    }

    /**
     * Phân loại chính xác biến thể ROM từ các thuộc tính hệ thống (thuần túy, hỗ trợ unit-test đa ROM).
     */
    fun detectRomVariant(
        region: String,
        modDevice: String,
        incremental: String,
        display: String,
        fingerprint: String,
        buildHost: String
    ): RomVariant {
        val combined = "$incremental $display $fingerprint $buildHost".uppercase()
        val mod = modDevice.lowercase()
        val reg = region.trim().uppercase()

        if (combined.contains("XIAOMI.EU") || buildHost.contains("xiaomi.eu", ignoreCase = true) ||
            buildHost.contains("ingbrzy", ignoreCase = true)
        ) {
            return RomVariant.XIAOMI_EU
        }
        return when {
            combined.contains("EUXM") || mod.contains("_eea_") -> RomVariant.EEA
            combined.contains("INXM") || mod.contains("_in_") -> RomVariant.INDIA
            combined.contains("IDXM") || mod.contains("_id_") -> RomVariant.INDONESIA
            combined.contains("TWXM") || mod.contains("_tw_") -> RomVariant.TAIWAN
            combined.contains("RUXM") || mod.contains("_ru_") -> RomVariant.RUSSIA
            combined.contains("MIXM") || mod.endsWith("_global") -> RomVariant.GLOBAL
            combined.contains("CNXM") || reg == "CN" -> RomVariant.CHINA
            reg in setOf("VN", "US", "GB", "SG", "TH", "MY", "PH") -> RomVariant.GLOBAL
            else -> RomVariant.CUSTOM_OTHER
        }
    }

    fun currentRomVariant(): RomVariant = detectRomVariant(
        region = prop("ro.miui.region"),
        modDevice = prop("ro.product.mod_device"),
        incremental = prop("ro.build.version.incremental"),
        display = Build.DISPLAY.orEmpty(),
        fingerprint = Build.FINGERPRINT.orEmpty(),
        buildHost = Build.HOST.orEmpty()
    )

    fun isChinaRom(): Boolean = currentRomVariant() == RomVariant.CHINA

    fun isXmsfInstalled(context: Context): Boolean = isInstalled(context, XMSF_PACKAGE)

    private fun isInstalled(context: Context, pkg: String): Boolean = try {
        context.packageManager.getPackageUid(pkg, 0)
        true
    } catch (_: Throwable) {
        false
    }

    private inline fun <T> safe(block: () -> T): String = try {
        block().toString()
    } catch (e: Throwable) {
        "không đọc được (${e.javaClass.simpleName})"
    }

    /** Đường gửi mà app sẽ dùng với cấu hình hiện tại. */
    fun predictedPath(context: Context): String = when {
        !isXmsfInstalled(context) -> "trực tiếp (máy không có XMSF)"
        ShizukuEngine.hasShizukuPermission() -> "khóa XMSF vĩnh viễn (Shizuku đang bật)"
        ShizukuEngine.isIsolatedInCurrentBoot(context) -> "chế độ độc lập (XMSF đã khóa trong phiên boot này, Shizuku tắt)"
        ShizukuEngine.isOneTimeOptimizationActive(context) -> "chế độ độc lập sau khởi động lại (NetPolicy/AppOps, Shizuku tắt)"
        else -> "trực tiếp (chưa từng kích hoạt Shizuku)"
    }

    fun snapshot(context: Context): String {
        val sb = StringBuilder()
        val variant = currentRomVariant()
        val cn = variant == RomVariant.CHINA
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

        sb.append("--- ROM ---\n")
        sb.append("Biến thể ROM: ${variant.label} (Android SDK ${Build.VERSION.SDK_INT})\n")
        sb.append("Payload mode: ${com.ltm.dynamichyper.BuildConfig.PAYLOAD_MODE} • Phiên bản: ${com.ltm.dynamichyper.BuildConfig.VERSION_NAME} (${com.ltm.dynamichyper.BuildConfig.VERSION_CODE})\n")
        sb.append("ro.miui.region: ${prop("ro.miui.region").ifBlank { "(trống)" }}\n")
        sb.append("ro.product.mod_device: ${prop("ro.product.mod_device").ifBlank { "(trống)" }}\n")
        sb.append("ro.build.version.incremental: ${prop("ro.build.version.incremental").ifBlank { "(trống)" }}\n")
        sb.append("ro.mi.os.version.name: ${prop("ro.mi.os.version.name").ifBlank { "(trống)" }}\n")
        sb.append("ro.miui.ui.version.name: ${prop("ro.miui.ui.version.name").ifBlank { "(trống)" }}\n")
        sb.append("Tên thương mại: ${prop("ro.product.marketname").ifBlank { Build.MODEL }}\n")
        sb.append("persist.sys.feature.island (thô): ${prop("persist.sys.feature.island").ifBlank { "(trống)" }}\n")
        val rawProtocol = safe { Settings.System.getInt(context.contentResolver, "notification_focus_protocol", -1) }
        sb.append("notification_focus_protocol (Settings.System, -1 = chưa có): $rawProtocol\n")
        sb.append("Protocol app sẽ dùng: ${safe { FocusProtocolHelper.getFocusProtocolVersion(context) }}\n")

        sb.append("--- XMSF / Shizuku ---\n")
        sb.append("XMSF cài: ${isXmsfInstalled(context)}")
        sb.append(" • bật: ${safe { context.packageManager.getApplicationInfo(XMSF_PACKAGE, 0).enabled }}\n")
        val shizukuUid = ShizukuEngine.getShizukuUidSafe()
        val shizukuPriv = when (shizukuUid) {
            0 -> "Root (uid=0)"
            2000 -> "ADB Shell (uid=2000)"
            else -> "không chạy"
        }
        sb.append("Ứng dụng Shizuku cài: ${isInstalled(context, SHIZUKU_PACKAGE)}")
        sb.append(" • đang chạy: ${ShizukuEngine.isShizukuAvailable()}")
        sb.append(" • đã cấp quyền: ${ShizukuEngine.hasShizukuPermission()} ($shizukuPriv)\n")
        sb.append("Đã kích hoạt 1-chạm (chế độ độc lập): ${ShizukuEngine.isOneTimeOptimizationActive(context)}")
        sb.append(" • cùng chu kỳ boot: ${ShizukuEngine.isIsolatedInCurrentBoot(context)}")
        sb.append(" • bootCount hiện tại: ${ShizukuEngine.getCurrentBootCount(context)}\n")
        ShizukuEngine.lastXmsfReport?.let { rep ->
            sb.append("Báo cáo khóa XMSF gần nhất: ${rep.summary()}\n")
        }
        sb.append("Đường gửi dự kiến: ${predictedPath(context)}\n")

        sb.append("--- Thông báo ---\n")
        sb.append("Thông báo ứng dụng được bật: ${safe { nm.areNotificationsEnabled() }}\n")
        sb.append("Listener đang kết nối: ${ListenerWatchdog.isListenerConnected}\n")
        sb.append("Watchdog: ${ListenerWatchdog.snapshot()}\n")
        sb.append("Độ trễ notify gần nhất: ${ShizukuEngine.lastNotifyDelayMs}ms\n")
        val channel = try {
            nm.getNotificationChannel(FocusProtocolHelper.CHANNEL_ID)
        } catch (_: Throwable) {
            null
        }
        sb.append(
            "Kênh Focus: " + if (channel == null) "chưa tạo" else
                "importance=${channel.importance} (4 = HIGH), lockscreen=${channel.lockscreenVisibility}"
        ).append("\n")
        sb.append("Không làm phiền (1=tắt, 2=ưu tiên, 3=chặn hết, 4=báo thức): ${safe { nm.currentInterruptionFilter }}\n")
        sb.append(
            "Standby bucket (5=exempted, 10=active, 20=working, 30=frequent, 40=rare, 45=restricted, 50=never): " +
                safe {
                    (context.getSystemService(Context.USAGE_STATS_SERVICE) as UsageStatsManager).appStandbyBucket
                } + "\n"
        )

        val s = IslandProbe.stats.value
        sb.append("--- Dò đảo (đảo có sống sót sau khi gửi không) ---\n")
        sb.append("${s.summary()}\n")

        sb.append("--- Android 16 Live Updates ---\n")
        val canPromote = FocusProtocolHelper.canPostPromotedNotifications(context)
        val samplePromotable = safe {
            val sample = FocusProtocolHelper.buildFocusNotification(
                context = context,
                title = "Probe",
                content = "Sample",
                jsonParam = "{}",
                isOngoing = false,
                enablePromotedLiveUpdate = true
            )
            FocusProtocolHelper.isNotificationPromotable(sample)
        }
        sb.append("canPostPromotedNotifications (API 36+): $canPromote • sample hasPromotableCharacteristics: $samplePromotable\n")

        sb.append("--- Fix Thông Báo HyperOS ---\n")
        val pushHealth = safe {
            val h = NotificationFixEngine.checkPushHealth(context)
            "GMS=${h.gmsConnection}, DynamicHyperInMillet=${h.isDynamicHyperInMillet}, GmsInMillet=${h.isGmsInMillet}, milletCount=${h.milletAppCount}"
        }
        sb.append("Trạng thái Push/Millet: $pushHealth\n")

        sb.append("Gợi ý (suy đoán từ dữ kiện trên, KHÔNG phải kết luận): ${hint(context, cn, s, channel?.importance, canPromote)}\n")
        return sb.toString()
    }

    private fun hint(
        context: Context,
        cn: Boolean,
        s: IslandProbe.Stats,
        channelImportance: Int?,
        canPromote: Boolean
    ): String {
        val shizuku = ShizukuEngine.hasShizukuPermission()
        val isolatedSameBoot = ShizukuEngine.isIsolatedInCurrentBoot(context)
        return when {
            !ListenerWatchdog.isListenerConnected ->
                "Notification Listener CHƯA kết nối: đảo sẽ không hiển thị dù thông báo còn sống. Mở app hoặc chạy 'Sửa kết nối thông báo' để tự phục hồi."
            channelImportance != null && channelImportance < NotificationManager.IMPORTANCE_HIGH ->
                "Kênh thông báo bị hạ mức quan trọng, đảo có thể không bung. Đặt lại kênh về mức cao."
            Build.VERSION.SDK_INT >= 36 && cn && !canPromote ->
                "China ROM Android 16+ chưa cấp quyền POST_PROMOTED_NOTIFICATIONS (Live Updates). Hãy cấp quyền trong Cài đặt hoặc chạy Kích hoạt 1 lần qua Shizuku."
            s.probed == 0 ->
                "Chưa có phép dò nào. Bấm Test đảo hoặc nhận một thông báo rồi lấy lại nhật ký."
            s.lost > 0 && cn && !shizuku && !isolatedSameBoot ->
                "Đảo bị hệ thống xóa/gỡ trên China ROM khi chưa khóa XMSF trong phiên boot hiện tại. Hãy bật Shizuku kích hoạt 1 lần."
            s.lost > 0 && (shizuku || isolatedSameBoot) ->
                "Có ${s.lost}/${s.probed} thông báo bị đóng sớm trong khi ${s.alive} thông báo vẫn sống tốt. Kiểm tra xem thông báo gốc có bị thu hồi nhanh hay không."
            s.lost > 0 ->
                "Đảo bị hệ thống loại bỏ trên ROM không phải China. Cần thêm dữ liệu."
            else ->
                "${s.alive}/${s.probed} lần dò thấy thông báo còn sống (KHÔNG chứng minh đảo đã được vẽ) • ${s.superseded} lần dò bị thay thế • listener=${ListenerWatchdog.isListenerConnected}"
        }
    }
}
