package com.ltm.dynamichyper.feature.islands

import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.ltm.dynamichyper.MainActivity
import com.ltm.dynamichyper.R
import com.ltm.dynamichyper.core.AppLogger
import com.ltm.dynamichyper.core.FocusProtocolHelper
import com.ltm.dynamichyper.core.NativeIslandTracker
import com.ltm.dynamichyper.core.ShizukuEngine
import com.ltm.dynamichyper.data.PreferencesManager
import com.ltm.dynamichyper.feature.weather.WeatherManager
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap

/**
 * Quản lý Đảo Chờ 24/7 (Idle Island) cho Dynamic Hyper.
 * - Hoạt động 24/7 trên cả Màn hình chính (`islandProperty = 1`) lẫn Màn hình khóa (`islandProperty = 0`).
 * - Áp dụng bộ máy trạng thái `handleScreenStateChanged()` & `collapseToAppropriateState()`:
 *   Khi khóa màn hình (`isPhoneLocked == true`), ưu tiên thu gọn về Đảo Chờ (`id=9999`, `islandProperty = 0`)
 *   và vượt qua các blocker phụ (`notif`, `charging`, `ringer`, `bluetooth`).
 * - Có cơ chế Self-Healing (tự phục hồi mỗi 10 giây nếu bị SystemUI ẩn do kéo thanh thông báo `TempHidden`).
 */
class IdleIslandManager(
    private val context: Context,
    private val scope: CoroutineScope,
    private val prefs: PreferencesManager
) {
    companion object {
        const val IDLE_ISLAND_ID = 9999
        private const val PIC_IDLE_DOT = "idle_dot"
        private const val PIC_IDLE_SMALL = "idle_small"
        private const val PIC_IDLE_LEFT = "idle_left"
        private const val PIC_HIDDEN = "hidden_pixel"
        private const val REASSERT_DELAY_MS = 450L
        private const val TAG = "DynamicHyper_Idle"

        // Chỉ các blocker khẩn cấp thực sự đang diễn ra (cuộc gọi, quay màn hình, dẫn đường) mới chặn Đảo Chờ trên Màn hình khóa
        private val CRITICAL_LOCKSCREEN_BLOCKERS = setOf("call", "record", "nav")

        /** Danh sách toàn bộ 6 kiểu Đảo Chờ sống 120fps thuộc gói PRO (100% không cần root). */
        val PRO_ANIMATED_STYLES: List<String> = listOf(
            "weather",
            "battery_temp",
            "ram_usage",
            "system_perf",
            "network_speed",
            "clock_alarm"
        )

        fun isProAnimatedStyle(style: String?): Boolean = style != null && style in PRO_ANIMATED_STYLES

        @Volatile
        private var instance: IdleIslandManager? = null

        @Volatile
        private var lastDispatchedWidgetText: String = ""

        @Volatile
        var isPhoneLocked: Boolean = false
            private set

        private val activeBlockers = ConcurrentHashMap.newKeySet<String>()

        fun getInstance(): IdleIslandManager? = instance

        fun setBlockerStatic(tag: String, active: Boolean) {
            if (active) activeBlockers.add(tag) else activeBlockers.remove(tag)
            instance?.onBlockersChanged()
        }

        fun getActiveBlockersSnapshot(): Set<String> = activeBlockers.toSet()

        /**
         * Trên màn hình khóa (`isPhoneLocked == true`), học theo `DynamicBar.handleScreenStateChanged()`:
         * Luôn ưu tiên hiển thị Đảo Chờ (Minimal) trừ khi đang có cuộc gọi / quay màn hình / dẫn đường.
         */
        fun shouldSuppressIdle(onLockscreen: Boolean = isPhoneLocked): Boolean {
            if (onLockscreen) {
                return activeBlockers.any { it in CRITICAL_LOCKSCREEN_BLOCKERS }
            }
            return activeBlockers.isNotEmpty() || NativeIslandTracker.hasFresh()
        }

        fun reassertStatic(force: Boolean = true, delayMs: Long = REASSERT_DELAY_MS) {
            instance?.reassert(force = force, delayMs = delayMs)
        }

        fun showIdleIsland(context: Context, width: Int, style: String = "minimal", force: Boolean = true) {
            instance?.reassert(force = force, delayMs = 100L) ?: dispatchDirect(context, width, style, force = force)
        }

        fun hideIdleIsland(context: Context) {
            try {
                com.ltm.dynamichyper.core.IslandProbe.cancelTrack(IDLE_ISLAND_ID)
                ShizukuEngine.clearPostedActiveId(IDLE_ISLAND_ID)
                NotificationManagerCompat.from(context).cancel(IDLE_ISLAND_ID)
                LiquidIslandStateBus.clearAllIdle()
                com.ltm.dynamichyper.service.IdleIslandTileService.requestTileUpdate(context)
            } catch (e: Exception) {
                Log.e(TAG, "Error hiding idle island: ${e.message}")
            }
        }

        fun updateIdleIslandWidth(context: Context, width: Int) {
            val inst = instance
            if (inst != null) {
                inst.updateWidthInternal(width)
            } else {
                dispatchDirect(context, width, "minimal", force = true)
            }
        }

        fun updateStyle(context: Context, style: String) {
            instance?.updateStyleInternal(style) ?: dispatchDirect(context, 10, style, force = true)
        }

        fun resetCache() {
            lastDispatchedWidgetText = ""
            instance?.isShowing = false
        }

        fun dispatchDirect(
            context: Context,
            width: Int,
            style: String = "minimal",
            force: Boolean = false,
            forceLockscreenState: Boolean? = null
        ) {
            try {
                val isLocked = forceLockscreenState ?: (isPhoneLocked || FocusProtocolHelper.isKeyguardLocked(context))
                isPhoneLocked = isLocked

                if (shouldSuppressIdle(onLockscreen = isLocked)) {
                    val remaining = NativeIslandTracker.remainingYieldMs()
                    Log.d(TAG, "Tạm hoãn Đảo Chờ: blockers=$activeBlockers, isLocked=$isLocked, nativeYield=${remaining}ms")
                    return
                }

                // Chỉ gửi Đảo Chờ khi XMSF đã khóa xong (tránh gửi sớm -> bị xóa sau 1.5s).
                // Ngoại lệ: force=true từ user action (bật/tắt setting) vẫn cho phép gửi.
                if (!force && !com.ltm.dynamichyper.core.ShizukuEngine.isXmsfLocked()) {
                    val tierName = com.ltm.dynamichyper.core.ShizukuEngine.lastXmsfReport?.tier?.name ?: "null"
                    Log.d(TAG, "Hoãn Đảo Chờ: XMSF chưa khóa xong (tier=$tierName)")
                    return
                }

                val effectiveWidth = if (width > 0) width else 10
                val sidePad = computeMinimalSidePad(effectiveWidth, resolvePadChar())

                // Bảo vệ tầng Service: toàn bộ 6 kiểu Đảo Chờ sống 120fps yêu cầu gói PRO
                val hasAnimatedPro = com.ltm.dynamichyper.billing.LicenseManager.hasAccess(
                    com.ltm.dynamichyper.billing.ProFeature.ANIMATED_IDLE_STYLES
                )
                val effectiveStyle = if (!hasAnimatedPro && isProAnimatedStyle(style)) {
                    "minimal"
                } else {
                    style
                }

                WeatherManager.bindContext(context)
                val weather = WeatherManager.currentData
                val temp = IdleIslandRenderer.getBatteryTemperature(context)
                val ramGb = IdleIslandRenderer.getUsedRamGb(context)
                val (customText, customIconKey, customAccent) = IdleIslandRenderer.getCustomIdleConfig(context)

                // Thông tin hiển thị trên thẻ bung mở rộng (Expanded Card) và thông số ngắn bên phải viên thuốc
                val (notifTitle, notifContent, pillRightText, highlightColor) = when (effectiveStyle) {
                    "weather" -> Quad(
                        "${weather.iconEmoji} ${weather.temp}°C • ${weather.condition} • ${weather.city}",
                        "Cảm giác ${weather.apparentTemp}°C • Ẩm ${weather.humidity}% • ${weather.tempMin}°–${weather.tempMax}°C",
                        "${weather.temp}°C",
                        "#FFD60A"
                    )
                    "battery_temp" -> Quad(
                        "Pin ${temp}°C • ${if (temp < 38) "Mát mẻ" else if (temp <= 42) "Ấm" else "Nóng"}",
                        "${IdleIslandRenderer.getBatteryPowerSummary(context)} • Thời tiết ${weather.temp}°C",
                        "${temp}°C",
                        if (temp < 38) "#30D158" else if (temp <= 42) "#FF9F0A" else "#FF453A"
                    )
                    "ram_usage" -> Quad(
                        "RAM đang dùng $ramGb GB",
                        IdleIslandRenderer.getRamDetailSummary(context),
                        "${ramGb}G",
                        "#00F2FE"
                    )
                    "system_perf" -> {
                        val hz = HardwareTelemetryProvider.readRefreshRateHz(context)
                        val cores = HardwareTelemetryProvider.readCpuCores()
                        val maxGhz = (cores.maxOfOrNull { it.curMhz } ?: 0) / 1000f
                        val label = if (maxGhz > 0.1f) String.format(java.util.Locale.US, "%.1fG", maxGhz) else "${hz}Hz"
                        Quad(
                            "CPU ${String.format(java.util.Locale.US, "%.2f GHz", maxGhz)} • ${hz}Hz",
                            "Pin ${temp}°C • RAM $ramGb GB",
                            label,
                            "#FF9F0A"
                        )
                    }
                    "network_speed" -> {
                        val net = HardwareTelemetryProvider.readNetworkSpeed(context, measurePing = false)
                        val down = HardwareTelemetryProvider.formatSpeedCompact(net.rxBytesPerSec)
                        val up = HardwareTelemetryProvider.formatSpeedCompact(net.txBytesPerSec)
                        val pillNet = if (net.rxBytesPerSec < 1024L && net.txBytesPerSec < 1024L) "0K/s" else down
                        Quad(
                            "${net.networkType} • ↓$down • ↑$up",
                            "Chạm để xem tốc độ mạng & Ping trực tiếp",
                            pillNet,
                            "#38BDF8"
                        )
                    }
                    "clock_alarm" -> {
                        val clk = HardwareTelemetryProvider.readClockAndAlarm(context)
                        Quad(
                            "${clk.timeMain} • ${clk.dateText}",
                            clk.nextAlarmText?.let { "Báo thức kế tiếp: $it" } ?: "Chưa đặt báo thức",
                            clk.timeMain,
                            "#A78BFA"
                        )
                    }
                    "green_dot" -> Quad(
                        "Đảo Chờ • ${temp}°C",
                        "Pin ${temp}°C • RAM $ramGb GB • ${weather.temp}°C",
                        "",
                        "#30D158"
                    )
                    "custom" -> Quad(
                        customText,
                        "Đảo Chờ Tùy Chỉnh • Pin ${temp}°C",
                        customText,
                        customAccent
                    )
                    else -> Quad(
                        "Đảo Chờ • ${temp}°C",
                        "Pin ${temp}°C • RAM $ramGb GB • ${weather.temp}°C",
                        "",
                        "#0A84FF"
                    )
                }

                val hideShadeCard = com.ltm.dynamichyper.billing.LicenseManager.hasAccess(
                    com.ltm.dynamichyper.billing.ProFeature.HIDE_IDLE_SHADE_AND_TILE
                )
                val jsonParam = buildIdleJson(
                    style = effectiveStyle,
                    sidePad = sidePad,
                    pillRightText = pillRightText,
                    notifTitle = notifTitle,
                    notifContent = notifContent,
                    highlightColor = highlightColor,
                    isLocked = isLocked,
                    showInNotificationShade = !hideShadeCard
                )

                val dotBmp = if (effectiveStyle == "custom") {
                    IdleIslandRenderer.renderCustomIconBitmap(context, customIconKey, customAccent, 64)
                } else {
                    IdleIslandRenderer.renderIdleDotBitmap(context, effectiveStyle)
                }
                val smallBmp = if (effectiveStyle == "minimal") FocusProtocolHelper.HIDDEN_PIXEL_BITMAP else dotBmp
                val bigWidgetBmp = if (effectiveStyle == "custom") {
                    IdleIslandRenderer.renderCustomIconBitmap(context, customIconKey, customAccent, 96)
                } else {
                    IdleIslandRenderer.renderBigWidgetIcon(context, effectiveStyle)
                }
                val pics = mapOf(
                    PIC_IDLE_DOT to dotBmp,
                    PIC_IDLE_SMALL to smallBmp,
                    PIC_IDLE_LEFT to bigWidgetBmp,
                    PIC_HIDDEN to FocusProtocolHelper.HIDDEN_PIXEL_BITMAP
                )

                val isAnimatedStyle = isProAnimatedStyle(effectiveStyle)
                val contentIntent = if (isAnimatedStyle) {
                    val broadcastIntent = Intent(context, LiquidExpandBroadcastReceiver::class.java).apply {
                        action = LiquidExpandOverlayController.ACTION_SHOW_LIQUID_EXPAND
                        putExtra(LiquidIslandExpandActivity.EXTRA_STYLE, effectiveStyle)
                    }
                    PendingIntent.getBroadcast(
                        context,
                        IDLE_ISLAND_ID,
                        broadcastIntent,
                        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                    )
                } else {
                    val tapIntent = Intent(context, MainActivity::class.java).apply {
                        flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
                    }
                    PendingIntent.getActivity(
                        context,
                        IDLE_ISLAND_ID,
                        tapIntent,
                        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                    )
                }

                val currentText = "$effectiveStyle|$notifTitle|$notifContent|$effectiveWidth|$isLocked|$hideShadeCard"
                val stillActive = ShizukuEngine.isPostedActive(IDLE_ISLAND_ID)
                if (!force && lastDispatchedWidgetText == currentText && instance?.isShowing == true) {
                    return
                }
                // Khi force=true: chỉ bắn lại nếu nội dung thực sự đổi HOẶC thông báo 9999 đã không còn active.
                // Tránh superseded dồn dập khi MainActivity/OverviewTab/LicenseManager gọi force=true cùng lúc.
                if (force && stillActive && lastDispatchedWidgetText == currentText) {
                    Log.d(TAG, "force=true nhưng nội dung không đổi và id=9999 vẫn active -> bỏ qua bắn đè")
                    return
                }
                lastDispatchedWidgetText = currentText

                if (force) {
                    ShizukuEngine.clearPostedActiveId(IDLE_ISLAND_ID)
                }

                val tickerText = if (effectiveStyle == "minimal" || effectiveStyle == "green_dot") "" else pillRightText
                val notification = FocusProtocolHelper.buildFocusNotification(
                    context = context,
                    title = notifTitle,
                    content = notifContent,
                    smallIconRes = R.drawable.ic_stat_dynamic_hyper,
                    jsonParam = jsonParam,
                    pics = pics,
                    isOngoing = true,
                    onlyAlertOnce = true,
                    isSilent = true,
                    priority = NotificationCompat.PRIORITY_HIGH,
                    contentIntent = contentIntent,
                    enablePromotedLiveUpdate = false,
                    largeIcon = bigWidgetBmp,
                    keepIslandOnLockscreen = true,
                    notificationId = IDLE_ISLAND_ID,
                    forceLockscreenProperty = isLocked,
                    tickerOverride = tickerText
                )

                FocusProtocolHelper.postNotificationSafely(
                    context = context,
                    id = IDLE_ISLAND_ID,
                    notification = notification,
                    shouldCancel = { shouldSuppressIdle(onLockscreen = isLocked) }
                )
                instance?.isShowing = true
                val idleKind = when (effectiveStyle) {
                    "weather" -> LiquidIslandStateBus.IslandKind.IDLE_WEATHER
                    "battery_temp" -> LiquidIslandStateBus.IslandKind.IDLE_BATTERY
                    "ram_usage" -> LiquidIslandStateBus.IslandKind.IDLE_RAM
                    "system_perf" -> LiquidIslandStateBus.IslandKind.IDLE_SYSTEM_PERF
                    "network_speed" -> LiquidIslandStateBus.IslandKind.IDLE_NETWORK
                    "clock_alarm" -> LiquidIslandStateBus.IslandKind.IDLE_CLOCK
                    else -> LiquidIslandStateBus.IslandKind.IDLE_MINIMAL
                }
                LiquidIslandStateBus.publish(
                    LiquidIslandStateBus.IslandSnapshot(
                        kind = idleKind,
                        title = notifTitle,
                        subtitle = notifContent,
                        accentHex = highlightColor
                    )
                )
                IslandTapInterceptor.sync(context)
                AppLogger.i(TAG, "Đã gửi Đảo Chờ 24/7 (style=$effectiveStyle, hideShade=$hideShadeCard, width=$effectiveWidth, isLocked=$isLocked)")
            } catch (e: Exception) {
                Log.e(TAG, "Error direct dispatch: ${e.message}")
                AppLogger.e(TAG, "Lỗi gửi thông báo Đảo Chờ: ${e.message}", e)
            }
        }

        private data class Quad(
            val title: String,
            val content: String,
            val pillRightText: String,
            val highlightColor: String
        )

        /**
         * Chọn ký tự đệm có độ rộng thật nhưng không hiển thị, dò tại runtime theo font hệ thống.
         * - \u2800 (Braille blank), \u2007 (figure space), \u00A0 (NBSP) đều KHÔNG bị `trim()` (chỉ cắt <= U+0020).
         * - \u2009 (thin space) cũ đã bị loại vì vừa là whitespace vừa quá mảnh trên FocusPlugin.
         */
        internal fun resolvePadChar(): String {
            val candidates = listOf("\u2800", "\u2007", "\u00A0")
            return try {
                val paint = android.graphics.Paint()
                candidates.firstOrNull { c -> c.trim().isNotEmpty() && paint.measureText(c) > 0.5f } ?: "\u2800"
            } catch (_: Throwable) {
                "\u2800"
            }
        }

        /**
         * Tính khoảng đệm vô hình cho Đảo Chờ (chữ là thứ FocusPlugin dùng để nới rộng viên thuốc).
         *
         * Hiệu chuẩn thực tế trên HyperOS 4.0 / Android 17 (Redmi 25053RT47C):
         * - Viên thuốc luôn rộng tối thiểu ~580px và FocusPlugin chỉ nới ra khi text vượt
         *   vùng đệm sẵn có (~4 ký tự) -> đệm 0..4 ký tự cho ra cùng một kích thước.
         * - Các mốc có tác dụng thật: 5 -> ~607px, 6 -> ~672px, 7 -> ~735px, 8 -> ~768px (chạm
         *   giới hạn bề rộng thanh trạng thái, thêm ký tự cũng không rộng hơn).
         * Vì vậy trải đều 5 mức 0/5/6/7/8 khắp thanh trượt 2..18 để vùng nào kéo cũng đổi kích thước,
         * thay vì dồn hiệu ứng vào nửa cuối thang.
         */
        internal fun computeMinimalSidePad(width: Int, padChar: String = "\u2800"): String {
            val effectiveWidth = if (width > 0) width else 6
            val count = when {
                effectiveWidth <= 4 -> 0
                effectiveWidth <= 7 -> 5
                effectiveWidth <= 10 -> 6
                effectiveWidth <= 14 -> 7
                else -> 8
            }
            return if (count == 0) "" else padChar.repeat(count)
        }

        private fun buildIdleJson(
            style: String,
            sidePad: String,
            pillRightText: String,
            notifTitle: String,
            notifContent: String,
            highlightColor: String,
            isLocked: Boolean,
            showInNotificationShade: Boolean = true
        ): String {
            val isMinimal = style == "minimal"
            val isGreenDot = style == "green_dot"

            // Luôn gắn picInfo hợp lệ cho cả trạng thái mở khóa & khóa màn hình để HyperOS FocusPlugin
            // không bao giờ fallback sang viên thuốc mặc định hiện smallIcon + "Dynamic..."
            val leftPic = if (isMinimal) "miui.focus.pic_$PIC_HIDDEN" else "miui.focus.pic_$PIC_IDLE_DOT"
            val leftTitle = if (isMinimal) sidePad else ""

            val leftInfo = JSONObject().apply {
                put("type", 1)
                put("picInfo", JSONObject().apply {
                    put("type", 1)
                    put("pic", leftPic)
                })
                put("textInfo", JSONObject().apply {
                    put("title", leftTitle)
                    put("content", "")
                    put("showHighlightColor", false)
                })
            }

            val rightTitle = when {
                pillRightText.isNotBlank() -> pillRightText
                isMinimal || isGreenDot -> sidePad
                else -> ""
            }
            val bigIslandArea = JSONObject().apply {
                put("imageTextInfoLeft", leftInfo)
                // Luôn gắn imageTextInfoRight (dù rỗng) để HyperOS FocusPlugin không fallback
                // sang viên thuốc mặc định. Khi width <= 4 thì rightTitle = "" nhưng vẫn cần picInfo.
                put("imageTextInfoRight", JSONObject().apply {
                    put("type", 1)
                    // Nhánh A/B P4: chỉ bật khi build với -PpayloadMode=rootTruePicInfo.
                    if (com.ltm.dynamichyper.BuildConfig.PAYLOAD_MODE == "rootTruePicInfo") {
                        put("picInfo", JSONObject().apply {
                            put("type", 1)
                            put("pic", "miui.focus.pic_$PIC_HIDDEN")
                        })
                    }
                    put("textInfo", JSONObject().apply {
                        put("title", rightTitle)
                        put("content", "")
                        put("showHighlightColor", pillRightText.isNotBlank())
                    })
                })
            }

            val paramIsland = JSONObject().apply {
                put("islandProperty", if (isLocked) 0 else 1)
                put("islandPriority", 3) // Ngang hàng thông báo thường để tự khôi phục ngay sau khi gạt ẩn viên thuốc thông báo
                put("islandTimeout", 86400000)
                put("islandOrder", false)
                put("dismissIsland", false)
                put("maxSize", false)
                put("needCloseAnimation", true)
                put("expandedTime", 0)
                put("highlightColor", highlightColor)
                put("bigIslandArea", bigIslandArea)
                put("smallIslandArea", JSONObject().apply {
                    put("picInfo", JSONObject().apply {
                        put("type", 1)
                        put("pic", if (isMinimal) "miui.focus.pic_$PIC_HIDDEN" else "miui.focus.pic_$PIC_IDLE_SMALL")
                    })
                })
            }

            val tickerValue = if (isMinimal || isGreenDot) "" else pillRightText
            val paramV2 = JSONObject().apply {
                put("protocol", 1)
                put("business", "permanent_island")
                put("updatable", true)
                put("ticker", tickerValue)
                put("aodTitle", tickerValue)
                put("aodPic", if (isMinimal) "miui.focus.pic_$PIC_HIDDEN" else "miui.focus.pic_$PIC_IDLE_DOT")
                put("timeout", 86400000)
                put("enableFloat", false)
                put("isShowNotification", showInNotificationShade)
                put("islandFirstFloat", false)
                put("reopen", true)
                put("param_island", paramIsland)
                put("baseInfo", JSONObject().apply {
                    put("type", 1)
                    put("picInfo", JSONObject().apply {
                        put("type", 1)
                        put("pic", "miui.focus.pic_$PIC_IDLE_LEFT")
                    })
                    put("title", notifTitle)
                    put("content", notifContent)
                })
                put("iconTextInfo", JSONObject().apply {
                    put("title", notifTitle)
                    put("content", notifContent)
                })
            }

            return JSONObject().apply {
                put("param_v2", paramV2)
                put("isShowNotification", showInNotificationShade)
            }.toString()
        }
    }

    private var isEnabled = true
    var isShowing = false
        internal set
    private var pendingJob: Job? = null
    private var lockTransitionJob: Job? = null

    init {
        instance = this
        isPhoneLocked = FocusProtocolHelper.isKeyguardLocked(context)

        scope.launch {
            prefs.isIdleIslandEnabled.collectLatest { enabled ->
                synchronized(this@IdleIslandManager) {
                    if (isEnabled != enabled) {
                        isEnabled = enabled
                        evaluateStateLocked()
                    }
                }
            }
        }

        // Vòng lặp Self-Healing & Dynamic Refresh mỗi 12 giây:
        // 1. Tự động kiểm tra nếu IDLE_ISLAND_ID (9999) bị mất khỏi NotificationManager.activeNotifications
        //    (hoặc bị SystemUI ẩn sau khi kéo Trung tâm thông báo) -> tự động khôi phục ngay.
        // 2. Đồng bộ trạng thái khóa màn hình (isKeyguardLocked) nếu có thay đổi ngầm.
        // 3. Cập nhật động nhiệt độ pin / RAM / Thời tiết.
        scope.launch {
            var tickCount = 0
            while (true) {
                delay(12 * 1000L)
                tickCount++
                try {
                    // Tạm nghỉ khi màn hình tắt để tiết kiệm pin (Heartbeat 15 phút & onScreenLockStateChanged vẫn giữ Đảo Chờ 24/7)
                    val pm = context.getSystemService(Context.POWER_SERVICE) as? android.os.PowerManager
                    if (pm != null && !pm.isInteractive) continue

                    if (!prefs.isIdleIslandEnabled.first()) continue
                    val currentLocked = FocusProtocolHelper.isKeyguardLocked(context)
                    val lockChanged = (currentLocked != isPhoneLocked)
                    isPhoneLocked = currentLocked

                    if (shouldSuppressIdle(onLockscreen = currentLocked)) continue

                    val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
                    val isAliveInStatusBar = try {
                        nm?.activeNotifications?.any { it.id == IDLE_ISLAND_ID } ?: true
                    } catch (_: Throwable) {
                        true
                    }

                    val style = prefs.idleIslandStyle.first()
                    val isDynamicStyle = isProAnimatedStyle(style)
                    val isFastTickStyle = (style == "network_speed" || style == "clock_alarm")

                    if (!isAliveInStatusBar || !isShowing || lockChanged || isFastTickStyle || (isDynamicStyle && tickCount % 2 == 0)) {
                        val width = prefs.idleIslandWidth.first()
                        dispatchDirect(
                            context = context,
                            width = width,
                            style = style,
                            force = !isAliveInStatusBar || lockChanged,
                            forceLockscreenState = currentLocked
                        )
                        isShowing = true
                    }
                } catch (e: Exception) {
                    Log.w(TAG, "Self-healing loop error: ${e.message}")
                }
            }
        }

        // Heartbeat 24/7: Định kỳ 15 phút làm mới Đảo Chờ với force=true để HyperOS không xóa đảo do timeout ngầm
        scope.launch {
            while (true) {
                delay(15 * 60 * 1000L)
                try {
                    val currentLocked = FocusProtocolHelper.isKeyguardLocked(context)
                    if (prefs.isIdleIslandEnabled.first() && !shouldSuppressIdle(onLockscreen = currentLocked)) {
                        val width = prefs.idleIslandWidth.first()
                        val style = prefs.idleIslandStyle.first()
                        dispatchDirect(context, width, style, force = true, forceLockscreenState = currentLocked)
                    }
                } catch (e: Exception) {
                    Log.w(TAG, "Heartbeat refresh error: ${e.message}")
                }
            }
        }
    }

    /**
     * Học theo `DynamicBar.handleScreenStateChanged()`:
     * - Khi màn hình tắt (`ACTION_SCREEN_OFF`) hoặc bật sáng trên màn hình khóa (`ACTION_SCREEN_ON` + locked):
     *   Ép `isPhoneLocked = true` và phát lại Đảo Chờ với `islandProperty = 0` ở cả 100ms và 850ms
     *   (để vượt qua độ trễ 500ms của KeyguardManager trên HyperOS).
     * - Khi mở khóa thành công (`ACTION_USER_PRESENT`):
     *   Đặt `isPhoneLocked = false` và gọi `collapseToAppropriateState` (nếu không có blocker thì phát với `islandProperty = 1`).
     */
    fun onScreenLockStateChanged(action: String) {
        pendingJob?.cancel()
        lockTransitionJob?.cancel()
        lockTransitionJob = scope.launch {
            if (!prefs.isIdleIslandEnabled.first()) return@launch
            val width = prefs.idleIslandWidth.first()
            val style = prefs.idleIslandStyle.first()

            when (action) {
                Intent.ACTION_SCREEN_OFF -> {
                    isPhoneLocked = true
                    delay(120L)
                    dispatchDirect(context, width, style, force = true, forceLockscreenState = true)
                    isShowing = true
                    // Phát bồi lần 2 sau 850ms khi Keyguard của HyperOS đã khóa hoàn toàn
                    delay(750L)
                    if (isPhoneLocked) {
                        dispatchDirect(context, width, style, force = true, forceLockscreenState = true)
                        isShowing = true
                    }
                }
                Intent.ACTION_SCREEN_ON -> {
                    val lockedNow = FocusProtocolHelper.isKeyguardLocked(context)
                    isPhoneLocked = lockedNow
                    delay(100L)
                    dispatchDirect(context, width, style, force = true, forceLockscreenState = lockedNow)
                    isShowing = !shouldSuppressIdle(onLockscreen = lockedNow)
                }
                Intent.ACTION_USER_PRESENT -> {
                    isPhoneLocked = false
                    delay(150L)
                    if (!shouldSuppressIdle(onLockscreen = false)) {
                        dispatchDirect(context, width, style, force = true, forceLockscreenState = false)
                        isShowing = true
                    } else {
                        hideIdleIsland(context)
                        isShowing = false
                    }
                }
            }
        }
    }

    @Synchronized
    fun onEventCountChanged(count: Int) {
        val active = count > 0
        if (active) activeBlockers.add("notif") else activeBlockers.remove("notif")
        onBlockersChanged()
    }

    @Synchronized
    fun onBlockersChanged() {
        val suppressed = shouldSuppressIdle(onLockscreen = isPhoneLocked)
        Log.d(TAG, "onBlockersChanged: blockers=$activeBlockers, isLocked=$isPhoneLocked, suppressed=$suppressed, isEnabled=$isEnabled")
        if (suppressed) {
            pendingJob?.cancel()
            hideIdleIsland(context)
            isShowing = false
        } else if (isEnabled) {
            reassert()
        }
    }

    /**
     * Áp dụng độ rộng mới NGAY LẬP TỨC bằng giá trị truyền vào (không đọc lại DataStore
     * để tránh race: ghi prefs bất đồng bộ có thể chưa kịp hoàn tất).
     */
    fun updateWidthInternal(width: Int) {
        pendingJob?.cancel()
        if (shouldSuppressIdle(onLockscreen = isPhoneLocked)) return
        pendingJob = scope.launch {
            val style = prefs.idleIslandStyle.first()
            dispatchDirect(context, width, style, force = true)
            isShowing = !shouldSuppressIdle(onLockscreen = isPhoneLocked)
            Log.d(TAG, "Idle Island width updated immediately to $width (style=$style)")
        }
    }

    fun updateStyleInternal(style: String) {
        pendingJob?.cancel()
        if (shouldSuppressIdle(onLockscreen = isPhoneLocked)) return
        pendingJob = scope.launch {
            val width = prefs.idleIslandWidth.first()
            dispatchDirect(context, width, style, force = true)
            isShowing = !shouldSuppressIdle(onLockscreen = isPhoneLocked)
            Log.d(TAG, "Idle Island immediately updated to style: $style")
        }
    }

    fun reassert(force: Boolean = true, delayMs: Long = REASSERT_DELAY_MS) {
        pendingJob?.cancel()
        pendingJob = scope.launch {
            delay(delayMs)
            val pm = context.getSystemService(Context.POWER_SERVICE) as? android.os.PowerManager
            val currentLocked = FocusProtocolHelper.isKeyguardLocked(context) || (pm != null && !pm.isInteractive)
            isPhoneLocked = currentLocked
            if (prefs.isIdleIslandEnabled.first() && !shouldSuppressIdle(onLockscreen = currentLocked)) {
                val width = prefs.idleIslandWidth.first()
                val style = prefs.idleIslandStyle.first()
                dispatchDirect(context, width, style, force = force, forceLockscreenState = currentLocked)
                isShowing = true
                Log.d(TAG, "Idle Island reasserted (style=$style, width=$width, isLocked=$currentLocked, delay=${delayMs}ms)")
            }
        }
    }

    @Synchronized
    fun refresh() {
        reassert(force = true)
    }

    private fun evaluateStateLocked() {
        if (isEnabled) {
            reassert()
        } else if (isShowing) {
            isShowing = false
            pendingJob?.cancel()
            hideIdleIsland(context)
        }
    }
}
