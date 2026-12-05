package com.ltm.dynamichyper.core

import android.app.KeyguardManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.drawable.Icon
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.core.app.NotificationCompat
import com.google.gson.Gson
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.ltm.dynamichyper.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

object FocusProtocolHelper {

    // v2: kênh cũ (v1.5.x) được tạo thiếu lockscreenVisibility/bypassDnd trên một số ROM.
    // Thuộc tính NotificationChannel là BẤT BIẾN sau khi tạo, nên buộc phải dùng ID mới
    // để cài đặt mới có hiệu lực ngay cả trên máy đã cài bản cũ.
    const val CHANNEL_ID = "dynamic_hyper_focus_channel_v2"
    private const val LEGACY_CHANNEL_ID = "dynamic_hyper_focus_channel"
    const val DEFAULT_ISLAND_PROPERTY = 1
    const val TEST_ISLAND_ID = 9998

    private val gson = Gson()
    private val postScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val percentRegex = Regex("(\\d{1,3})%")
    private val wattRegex = Regex("(\\d+(?:[.,]\\d+)?)\\s*W", RegexOption.IGNORE_CASE)
    private val tempRegex = Regex("(\\d{1,2})°C")

    @Volatile
    private var channelCreated = false

    val HIDDEN_PIXEL_BITMAP: Bitmap by lazy {
        Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888)
    }

    fun setupChannel(context: Context, force: Boolean = false) {
        if (channelCreated && !force) return
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        // Xóa kênh cũ để không còn notification nào bị kẹt ở cấu hình sai.
        try {
            manager.deleteNotificationChannel(LEGACY_CHANNEL_ID)
        } catch (_: Throwable) {}
        val channel = NotificationChannel(
            CHANNEL_ID,
            "Dynamic Hyper Focus Channel",
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            setSound(null, null)
            enableVibration(false)
            setShowBadge(false)
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            description = "Notification channel powering Xiaomi HyperOS Focus Islands"
        }
        manager.createNotificationChannel(channel)
        channelCreated = true
    }

    // ================= CỔNG KIỂM TRA CỦA HYPEROS =================

    /** Kết quả chẩn đoán cổng Focus Island của HyperOS. */
    data class FocusGate(
        val isXiaomi: Boolean,
        val islandFeature: Boolean?,
        val canShowFocus: Boolean?,
        val summary: String
    )

    fun isXiaomiDevice(): Boolean {
        val m = Build.MANUFACTURER ?: ""
        return m.equals("Xiaomi", true) || m.equals("Redmi", true) || m.equals("POCO", true)
    }

    fun isIslandFeatureAvailable(): Boolean? = try {
        val clazz = Class.forName("android.os.SystemProperties")
        val getBoolean = clazz.getDeclaredMethod(
            "getBoolean",
            String::class.java,
            Boolean::class.javaPrimitiveType
        )
        getBoolean.isAccessible = true
        (getBoolean.invoke(null, "persist.sys.feature.island", false) as? Boolean) ?: false
    } catch (_: Throwable) {
        null
    }

    /**
     * Xác định phiên bản giao thức Focus Protocol của thiết bị:
     * 1: HyperOS 1
     * 2: HyperOS 2
     * 3: HyperOS 3 / 4
     */
    fun getFocusProtocolVersion(context: Context): Int {
        val sysProtocol = try {
            android.provider.Settings.System.getInt(
                context.contentResolver,
                "notification_focus_protocol",
                0
            )
        } catch (_: Throwable) {
            0
        }
        if (sysProtocol in 1..3) return sysProtocol

        // Nếu chưa set trong Settings.System, đọc từ ro.mi.os.version.name hoặc phiên bản Android SDK
        val osVer = RomDiagnostics.prop("ro.mi.os.version.name")
        return when {
            osVer.startsWith("OS3", true) || osVer.startsWith("OS4", true) -> 3
            osVer.startsWith("OS2", true) -> 2
            osVer.startsWith("OS1", true) -> 1
            Build.VERSION.SDK_INT >= 36 -> 3 // Android 16/17 (HyperOS 3/4)
            Build.VERSION.SDK_INT >= 35 -> 2 // Android 15 (HyperOS 2)
            Build.VERSION.SDK_INT >= 34 -> 1 // Android 14 (HyperOS 1)
            else -> 1
        }
    }

    /**
     * Hỏi thẳng SystemUI: package này có được phép hiện Focus Island không.
     * Đây chính là cổng mà app-op "Thông báo nổi" (10033/10020) điều khiển.
     */
    fun canShowFocus(context: Context): Boolean? = try {
        val bundle = context.contentResolver.call(
            Uri.parse("content://miui.statusbar.notification.public"),
            "canShowFocus",
            null,
            Bundle().apply { putString("package", context.packageName) }
        )
        bundle?.getBoolean("canShowFocus")
    } catch (_: Throwable) {
        null
    }

    private var gateLogged = false

    fun focusGate(context: Context): FocusGate {
        val xiaomi = isXiaomiDevice()
        val feature = isIslandFeatureAvailable()
        val focus = canShowFocus(context)
        val summary = buildString {
            append("manufacturer=").append(Build.MANUFACTURER)
            append(", islandFeature=").append(feature?.toString() ?: "unknown")
            append(", canShowFocus=").append(focus?.toString() ?: "unknown")
            append(", sdk=").append(Build.VERSION.SDK_INT)
        }
        if (!gateLogged) {
            gateLogged = true
            AppLogger.i("DynamicHyper:Focus", "Cổng Focus Island: $summary")
        }
        return FocusGate(xiaomi, feature, focus, summary)
    }

    /**
     * Kiểm tra xem thiết bị có hỗ trợ đảo động hay không.
     * Lưu ý quan trọng: KHÔNG chặn cứng khi islandFeature == false hoặc canShowFocus == false,
     * vì nhiều ROM Global trả về false hoặc chưa bật cờ nhưng SystemUI vẫn hỗ trợ render
     * hoặc Shizuku có thể kích hoạt lúc runtime. Chỉ trả về false nếu thiết bị chắc chắn không phải Xiaomi.
     */
    fun isFocusIslandSupported(context: Context): Boolean {
        val gate = focusGate(context)
        return gate.isXiaomi
    }

    fun isKeyguardLocked(context: Context): Boolean {
        val km = context.getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager
        return km?.isKeyguardLocked == true
    }

    internal fun shouldAttachPromotedLiveUpdate(
        enablePromotedLiveUpdate: Boolean,
        isChinaRom: Boolean,
        hasShizukuOrOneTime: Boolean,
        sdkInt: Int
    ): Boolean = enablePromotedLiveUpdate && isChinaRom && !hasShizukuOrOneTime && sdkInt >= 36

    fun canPostPromotedNotifications(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < 36) return false
        return try {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.canPostPromotedNotifications()
        } catch (_: Throwable) {
            false
        }
    }

    fun isNotificationPromotable(notification: Notification): Boolean {
        if (Build.VERSION.SDK_INT < 36) return false
        return try {
            notification.hasPromotableCharacteristics()
        } catch (_: Throwable) {
            false
        }
    }

    /**
     * Builds a Xiaomi Focus Notification directly with custom extras.
     */
    fun buildFocusNotification(
        context: Context,
        title: String,
        content: String,
        smallIconRes: Int = R.drawable.ic_stat_dynamic_hyper,
        jsonParam: String,
        pics: Map<String, Bitmap> = emptyMap(),
        isOngoing: Boolean = true,
        onlyAlertOnce: Boolean = true,
        isSilent: Boolean = false,
        priority: Int = NotificationCompat.PRIORITY_HIGH,
        contentIntent: android.app.PendingIntent? = null,
        actionsMap: Map<String, Any> = emptyMap(),
        enablePromotedLiveUpdate: Boolean = true,
        largeIcon: Bitmap? = null,
        keepIslandOnLockscreen: Boolean = false,
        notificationId: Int? = null,
        forceLockscreenProperty: Boolean? = null,
        subText: String? = null,
        inboxLines: List<String> = emptyList(),
        deleteIntent: android.app.PendingIntent? = null,
        tickerOverride: String? = null,
        smallIconBitmap: Bitmap? = null
    ): Notification {
        // Luôn đảm bảo Channel được khởi tạo với IMPORTANCE_HIGH trước khi build
        setupChannel(context)
        // Chẩn đoán cổng Focus Island (ghi log một lần)
        if (!gateLogged) focusGate(context)

        val hasShizukuOrOneTime = ShizukuEngine.hasShizukuPermission() || ShizukuEngine.isOneTimeOptimizationActive(context)
        val needsNativeLiveUpdateFallback = shouldAttachPromotedLiveUpdate(
            enablePromotedLiveUpdate = enablePromotedLiveUpdate,
            isChinaRom = RomDiagnostics.isChinaRom(),
            hasShizukuOrOneTime = hasShizukuOrOneTime,
            sdkInt = Build.VERSION.SDK_INT
        )
        val effectiveOngoing = isOngoing || needsNativeLiveUpdateFallback

        // Gán groupKey độc lập cho từng thông báo để chặn hoàn toàn HyperOS AUTOGROUP_SUMMARY (g:Aggregate_AlertingSection)
        val uniqueGroupKey = "dh_focus_${notificationId ?: title.hashCode()}"

        fun createBuilder(includeRichStyle: Boolean): NotificationCompat.Builder {
            val b = NotificationCompat.Builder(context, CHANNEL_ID)
                .apply {
                    if (smallIconBitmap != null) {
                        setSmallIcon(androidx.core.graphics.drawable.IconCompat.createWithBitmap(smallIconBitmap))
                    } else {
                        setSmallIcon(smallIconRes)
                    }
                }
                .setContentTitle(title)
                .setContentText(content)
                .setPriority(priority)
                .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
                .setOngoing(effectiveOngoing)
                .setOnlyAlertOnce(onlyAlertOnce)
                .setSilent(isSilent)
                .setGroup(uniqueGroupKey)
                .setGroupAlertBehavior(NotificationCompat.GROUP_ALERT_ALL)

            if (!subText.isNullOrBlank()) {
                b.setSubText(subText)
            }
            if (includeRichStyle) {
                if (inboxLines.size > 1) {
                    val inbox = NotificationCompat.InboxStyle()
                        .setBigContentTitle("$title (${inboxLines.size} tin mới)")
                    inboxLines.forEach { inbox.addLine("• $it") }
                    if (!subText.isNullOrBlank()) inbox.setSummaryText(subText)
                    b.setStyle(inbox)
                } else if (content.length > 48) {
                    b.setStyle(NotificationCompat.BigTextStyle().bigText(content))
                }
            }

            if (needsNativeLiveUpdateFallback) {
                val shortCritical = buildShortCriticalText(title, content)
                b.setRequestPromotedOngoing(true)
                b.setShortCriticalText(shortCritical)
            }

            if (contentIntent != null) {
                b.setContentIntent(contentIntent)
            }
            if (deleteIntent != null) {
                b.setDeleteIntent(deleteIntent)
            }
            if (largeIcon != null) {
                b.setLargeIcon(largeIcon)
            }

            // Build miui.focus.pics bundle
            if (pics.isNotEmpty()) {
                val picsBundle = Bundle()
                for ((key, bmp) in pics) {
                    picsBundle.putParcelable("miui.focus.pic_$key", Icon.createWithBitmap(bmp))
                }
                val resourceBundle = Bundle()
                resourceBundle.putBundle("miui.focus.pics", picsBundle)
                b.addExtras(resourceBundle)
            }

            // Build miui.focus.actions bundle for Action Buttons & Quick Reply (luôn chuẩn Notification.Action)
            if (actionsMap.isNotEmpty()) {
                val actionsBundle = Bundle()
                for ((key, act) in actionsMap) {
                    when (act) {
                        is Notification.Action -> actionsBundle.putParcelable(key, act)
                        is android.app.PendingIntent -> {
                            val wrappedAction = Notification.Action.Builder(
                                Icon.createWithResource(context, smallIconRes),
                                "Action",
                                act
                            ).build()
                            actionsBundle.putParcelable(key, wrappedAction)
                        }
                    }
                }
                val actResourceBundle = Bundle()
                actResourceBundle.putBundle("miui.focus.actions", actionsBundle)
                b.addExtras(actResourceBundle)
            }
            return b
        }

        // Xiaomi HyperOS quy định islandProperty là 1 (Hiển thị khi mở khóa), trên Lockscreen bắt buộc là 0 để hiện lên màn hình khóa
        val isLocked = forceLockscreenProperty ?: isKeyguardLocked(context)
        val targetIslandProperty = if (isLocked) 0 else DEFAULT_ISLAND_PROPERTY
        val targetProtocol = getFocusProtocolVersion(context)
        val patchedJson = patchIslandJson(jsonParam, targetIslandProperty, targetProtocol)

        var notif = createBuilder(includeRichStyle = true).build()
        if (needsNativeLiveUpdateFallback && Build.VERSION.SDK_INT >= 36 && !isNotificationPromotable(notif)) {
            notif = createBuilder(includeRichStyle = false).build()
        }
        // Chỉ gắn FLAG_NO_CLEAR khi thực sự là thông báo persistent (isOngoing = true),
        // tránh việc China ROM fallback khiến tin nhắn thường không thể vuốt xóa trên Trung tâm thông báo.
        if (isOngoing) {
            notif.flags = notif.flags or Notification.FLAG_ONGOING_EVENT or Notification.FLAG_NO_CLEAR
        } else if (effectiveOngoing) {
            notif.flags = notif.flags or Notification.FLAG_ONGOING_EVENT
        }
        notif.extras.putString("miui.focus.param", patchedJson)
        notif.extras.putString("miui.focus.ticker", tickerOverride ?: title)
        if (keepIslandOnLockscreen || isLocked) {
            notif.extras.putBoolean("miui.focus.rv.keep_on_keyguard", true)
            notif.extras.putBoolean("keep_on_keyguard", true)
        }

        // Đồng bộ miui.focus.param.custom theo chuẩn HyperBridge (ParamCustom) để SystemUI HyperOS 3 và HyperOS 4 luôn nhận diện được
        try {
            val rootObj = JsonParser.parseString(patchedJson).asJsonObject
            val paramV2 = rootObj.getAsJsonObject("param_v2")
            if (paramV2 != null) {
                val customObj = JsonObject()
                if (paramV2.has("ticker")) customObj.add("ticker", paramV2.get("ticker"))
                if (paramV2.has("enableFloat")) customObj.add("enableFloat", paramV2.get("enableFloat"))
                if (paramV2.has("updatable")) customObj.add("updatable", paramV2.get("updatable"))
                if (paramV2.has("isShowNotification")) customObj.add("isShowNotification", paramV2.get("isShowNotification"))
                if (paramV2.has("islandFirstFloat")) customObj.add("islandFirstFloat", paramV2.get("islandFirstFloat"))
                if (paramV2.has("timeout")) customObj.add("timeout", paramV2.get("timeout"))
                if (paramV2.has("reopen")) customObj.add("reopen", paramV2.get("reopen"))
                if (paramV2.has("outEffectSrc")) customObj.add("outEffectSrc", paramV2.get("outEffectSrc"))
                if (paramV2.has("aodTitle")) customObj.add("aodTitle", paramV2.get("aodTitle"))
                if (paramV2.has("param_island")) customObj.add("param_island", paramV2.get("param_island"))
                notif.extras.putString("miui.focus.param.custom", gson.toJson(customObj))
            } else {
                notif.extras.putString("miui.focus.param.custom", patchedJson)
            }
        } catch (_: Exception) {}
        return notif
    }

    private fun buildShortCriticalText(title: String, content: String): String {
        // Trích xuất % pin / tiến trình hoặc thời gian nếu có, luôn giới hạn <= 8 ký tự để không kéo dài viên thuốc
        val combined = "$title $content"
        percentRegex.find(combined)?.let { return it.value }
        wattRegex.find(combined)?.let { return it.value }
        tempRegex.find(combined)?.let { return it.value }

        val cleanTitle = title.trim()
        if (cleanTitle.isNotEmpty()) {
            return if (cleanTitle.length <= 8) cleanTitle else cleanTitle.take(7) + "…"
        }
        val cleanContent = content.trim()
        return if (cleanContent.length <= 8) cleanContent else cleanContent.take(7) + "…"
    }

    private fun patchIslandJson(json: String, property: Int, protocol: Int): String {
        return try {
            val root = JsonParser.parseString(json).asJsonObject
            val paramV2 = root.getAsJsonObject("param_v2") ?: root
            val island = paramV2.getAsJsonObject("param_island") ?: root
            island.addProperty("islandProperty", property)
            // Chuẩn hyperisland_kit của HyperBridge: trường "protocol" trong JSON param_v2 luôn là 1
            // để FocusPlugin.createStandardTemplate dựng đầy đủ islandExpandedView khi người dùng chạm vào đảo.
            paramV2.addProperty("protocol", 1)
            // Nhánh A/B P4: chỉ bật khi build với -PpayloadMode=rootTrue / rootTruePicInfo.
            if (com.ltm.dynamichyper.BuildConfig.PAYLOAD_MODE != "legacy") {
                root.addProperty("isShowNotification", true)
            }
            gson.toJson(root)
        } catch (_: Exception) {
            json
        }
    }

    /**
     * Bắn thông báo Đảo Tiêu Điểm có bảo vệ XMSF bypass và đồng bộ Shizuku
     */
    fun postNotificationSafely(
        context: Context,
        id: Int,
        notification: Notification,
        scope: CoroutineScope? = null,
        shouldCancel: (() -> Boolean)? = null,
        skipProbe: Boolean = false
    ) {
        val s = scope ?: postScope
        s.launch {
            if (shouldCancel?.invoke() == true) return@launch
            ShizukuEngine.postNotificationSafely(context, id, notification, skipProbe = skipProbe)
        }
    }

    /**
     * Bắn thông báo Đảo Động Test trực quan:
     * Bung to 4 giây quanh camera nốt ruồi với hiệu ứng bung to + màu cam nổi bật + âm thầm thu nhỏ về camera.
     * Giúp người dùng kiểm tra ngay lập tức xem hệ thống HyperOS đã chấp nhận vẽ Đảo hay chưa.
     */
    fun sendVisualTestIsland(context: Context) {
        val root = org.json.JSONObject()
        val paramV2 = org.json.JSONObject()
        paramV2.put("protocol", 1)
        paramV2.put("business", "test_island")
        paramV2.put("updatable", true)
        paramV2.put("ticker", "Test Đảo OK")
        paramV2.put("timeout", 60000)
        paramV2.put("enableFloat", true)
        paramV2.put("isShowNotification", true)
        paramV2.put("islandFirstFloat", true)
        paramV2.put("reopen", true)

        val paramIsland = org.json.JSONObject()
        paramIsland.put("islandProperty", 1)
        paramIsland.put("islandPriority", 2)
        paramIsland.put("islandTimeout", 60000)
        paramIsland.put("islandOrder", false)
        paramIsland.put("dismissIsland", false)
        paramIsland.put("maxSize", false)
        paramIsland.put("needCloseAnimation", true)
        paramIsland.put("expandedTime", 4) // Bung to 4 giây rồi tự động thu về nốt ruồi camera
        paramIsland.put("highlightColor", "#FF9F0A")

        val bigIslandArea = org.json.JSONObject()
        val leftInfo = org.json.JSONObject()
        leftInfo.put("type", 1)
        val leftPic = org.json.JSONObject()
        leftPic.put("type", 1)
        leftPic.put("pic", "miui.focus.pic_test_icon")
        leftInfo.put("picInfo", leftPic)
        leftInfo.put("textInfo", org.json.JSONObject().apply {
            put("title", "")
            put("content", "")
            put("showHighlightColor", false)
        })
        bigIslandArea.put("imageTextInfoLeft", leftInfo)

        val rightInfo = org.json.JSONObject()
        rightInfo.put("type", 1)
        val rightPic = org.json.JSONObject()
        rightPic.put("type", 1)
        rightPic.put("pic", "miui.focus.pic_hidden_pixel")
        rightInfo.put("picInfo", rightPic)
        rightInfo.put("textInfo", org.json.JSONObject().apply {
            put("title", "Test OK")
            put("content", "")
            put("showHighlightColor", true)
        })
        bigIslandArea.put("imageTextInfoRight", rightInfo)
        paramIsland.put("bigIslandArea", bigIslandArea)

        val smallIslandArea = org.json.JSONObject()
        val smallPic = org.json.JSONObject()
        smallPic.put("type", 1)
        smallPic.put("pic", "miui.focus.pic_test_icon")
        smallIslandArea.put("picInfo", smallPic)
        paramIsland.put("smallIslandArea", smallIslandArea)

        paramV2.put("param_island", paramIsland)

        val baseInfo = org.json.JSONObject()
        baseInfo.put("type", 1)
        baseInfo.put("picInfo", org.json.JSONObject().apply {
            put("type", 1)
            put("pic", "miui.focus.pic_test_icon")
        })
        baseInfo.put("title", "Test Đảo OK")
        baseInfo.put("content", "Đảo Động HyperOS đã kích hoạt thành công!")
        paramV2.put("baseInfo", baseInfo)

        val iconTextInfo = org.json.JSONObject()
        iconTextInfo.put("title", "Test Đảo OK")
        iconTextInfo.put("content", "Đảo Động HyperOS đã kích hoạt thành công!")
        paramV2.put("iconTextInfo", iconTextInfo)

        root.put("param_v2", paramV2)
        root.put("isShowNotification", true)

        val bmp = Bitmap.createBitmap(96, 96, Bitmap.Config.ARGB_8888).apply {
            val canvas = android.graphics.Canvas(this)
            val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                color = android.graphics.Color.parseColor("#FF9F0A")
            }
            canvas.drawCircle(48f, 48f, 44f, paint)
        }

        val pics = mapOf(
            "test_icon" to bmp,
            "hidden_pixel" to HIDDEN_PIXEL_BITMAP
        )

        val notification = buildFocusNotification(
            context = context,
            title = "Test Đảo OK",
            content = "Đảo Động HyperOS đã kích hoạt thành công!",
            smallIconRes = R.drawable.ic_stat_dynamic_hyper,
            jsonParam = root.toString(),
            pics = pics,
            isOngoing = false,
            onlyAlertOnce = false,
            isSilent = false,
            priority = NotificationCompat.PRIORITY_HIGH
        )

        val canPromote = canPostPromotedNotifications(context)
        val promotable = isNotificationPromotable(notification)
        postNotificationSafely(context, TEST_ISLAND_ID, notification)
        AppLogger.i(
            "DynamicHyper:Test",
            "Đã bắn thông báo Test Đảo trực quan (id=$TEST_ISLAND_ID, canPostPromoted=$canPromote, hasPromotable=$promotable)"
        )
    }
}
