package com.ltm.dynamichyper.service

import android.app.Notification
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.*
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Icon
import android.service.notification.StatusBarNotification
import com.ltm.dynamichyper.R
import com.ltm.dynamichyper.core.FocusProtocolHelper
import com.ltm.dynamichyper.core.OtpCopyReceiver
import com.ltm.dynamichyper.core.PaletteHelper
import com.ltm.dynamichyper.core.SmartActionsExtractor
import com.ltm.dynamichyper.feature.reply.InlineReplyActivity
import org.json.JSONArray
import org.json.JSONObject

/**
 * Bộ dựng Notification & JSON Focus Protocol cho Tin nhắn, Nhạc/Video, Báo thức, Tiến trình & OTP.
 */
object NotificationPayloadBuilder {

    private val appColorCache = java.util.concurrent.ConcurrentHashMap<String, String>()
    private val appLabelCache = java.util.concurrent.ConcurrentHashMap<String, String>()
    private val moneyRegex = Regex("([+-])\\s?(\\d{1,3}(?:[.,]\\d{3})+)\\s?(?:đ|₫|vnd|vnđ)", RegexOption.IGNORE_CASE)
    private val etaMinuteRegex = Regex("(\\d{1,2})\\s?(?:phút|min|p)\\b", RegexOption.IGNORE_CASE)

    /**
     * Quyết định thẻ cầu nối do DynamicHyper tạo có hiện trên Trung tâm thông báo hay không.
     *
     * - Chế độ "chỉ hiện thông báo gốc" ([islandOnlyShade] = true): luôn ẩn thẻ cầu nối,
     *   vì thông báo gốc của app được giữ nguyên và đã hiển thị sẵn trên Trung tâm thông báo.
     *   Đảo vẫn nhận nội dung bình thường qua `miui.focus` dù `isShowNotification=false`.
     * - Chế độ cũ: chỉ hiện thẻ cầu nối khi thông báo gốc bị ẩn (hoặc là báo thức).
     */
    fun shouldShowBridgeInShade(
        islandOnlyShade: Boolean,
        willCancelOriginal: Boolean,
        isAlarm: Boolean
    ): Boolean = if (islandOnlyShade) false else (willCancelOriginal || isAlarm)

    fun buildAppFocusNotification(
        context: Context,
        sbn: StatusBarNotification,
        title: String,
        text: String,
        isMedia: Boolean,
        isAlarm: Boolean = false,
        progressPercent: Int? = null,
        isNewMessage: Boolean,
        isPaletteEnabled: Boolean,
        isGradientGlow: Boolean,
        dynamicIslandId: Int,
        showInNotificationShade: Boolean = true,
        suppressFloat: Boolean = false,
        inboxLines: List<String> = emptyList(),
        isLiquidStyle: Boolean = true
    ): Notification {
        val notif = sbn.notification
        val appLabel = getAppLabel(context, sbn.packageName)
        val cleanText = stripDuplicateSenderPrefix(title, text)
        val cleanedHistory = inboxLines
            .map { stripDuplicateSenderPrefix(title, it) }
            .filter { it.isNotBlank() }
            .takeLast(5)
        val expandedContent = if (cleanedHistory.size > 1) {
            cleanedHistory.joinToString("\n") { line ->
                val compact = line.trim().replace("\n", " ").replace(Regex("\\s+"), " ")
                val shortLine = if (compact.length > 60) compact.take(59).trimEnd() + "…" else compact
                "• $shortLine"
            }
        } else {
            cleanText
        }
        val otpCode = if (!isMedia && !isAlarm) SmartActionsExtractor.findOtpCode("$title $cleanText") else null
        val moneyPill = if (!isMedia && !isAlarm && otpCode == null) extractCompactMoney("$title $cleanText") else null

        val (rawAvatarBmp, hasSenderAvatar) = extractCircularAvatarWithFlag(context, sbn)
        val highlightColor = resolveHighlightColor(
            context = context,
            packageName = sbn.packageName,
            avatarBmp = rawAvatarBmp,
            isMedia = isMedia,
            isAlarm = isAlarm,
            isPaletteEnabled = isPaletteEnabled,
            isGradientGlow = isGradientGlow,
            otpCode = otpCode,
            moneyPill = moneyPill
        )
        val ringedAvatar = when {
            isLiquidStyle && !isAlarm -> applyLiquidDropletRing(rawAvatarBmp, highlightColor)
            isGradientGlow || isAlarm -> applyGradientGlowRing(rawAvatarBmp, highlightColor)
            else -> rawAvatarBmp
        }
        val avatarBmp = if (hasSenderAvatar && !isMedia && !isAlarm) {
            overlayAppBadge(context, ringedAvatar, sbn.packageName)
        } else {
            ringedAvatar
        }
        val picKey = "notif_avatar"
        val pics = mapOf(
            picKey to avatarBmp,
            "hidden_pixel" to FocusProtocolHelper.HIDDEN_PIXEL_BITMAP
        )

        val actionsMap = mutableMapOf<String, Any>()
        val textButtonsArray = JSONArray()
        extractSmartAndReplyActions(
            context = context,
            sbn = sbn,
            title = title,
            text = cleanText,
            isMedia = isMedia,
            isAlarm = isAlarm,
            otpCode = otpCode,
            dynamicIslandId = dynamicIslandId,
            actionsMap = actionsMap,
            textButtonsArray = textButtonsArray
        )

        // Rút gọn nhãn ở viên thuốc thu gọn (bigIslandArea.imageTextInfoRight) <= 8 ký tự để TUYỆT ĐỐI KHÔNG kéo dài đảo
        val pillLabel = when {
            isAlarm -> "Báo thức"
            otpCode != null -> otpCode.take(8)
            moneyPill != null -> moneyPill.first
            progressPercent != null -> "$progressPercent%"
            else -> extractCompactEta("$title $cleanText") ?: compactLabel(title, 8)
        }

        val shouldFloatOnArrival = !suppressFloat && (isNewMessage || isAlarm) && !isMedia && progressPercent == null
        val expandedSec = when {
            suppressFloat -> 0
            isAlarm -> 6
            isNewMessage -> 3
            else -> 0
        }

        val isLocked = FocusProtocolHelper.isKeyguardLocked(context)
        val paramIsland = JSONObject().apply {
            put("islandProperty", if (isLocked) 0 else 1)
            put("islandPriority", if (isAlarm) 5 else 3)
            put("islandTimeout", 86400000)
            put("islandOrder", false)
            put("dismissIsland", false)
            put("maxSize", false)
            put("needCloseAnimation", true)
            put("expandedTime", expandedSec)
            put("highlightColor", highlightColor)
            put("bigIslandArea", JSONObject().apply {
                put("imageTextInfoLeft", JSONObject().apply {
                    put("type", 1)
                    put("picInfo", JSONObject().apply {
                        put("type", 1)
                        put("pic", "miui.focus.pic_$picKey")
                    })
                    put("textInfo", JSONObject().apply {
                        put("title", "")
                        put("content", "")
                        put("showHighlightColor", false)
                    })
                })
                put("imageTextInfoRight", JSONObject().apply {
                    put("type", 1)
                    put("picInfo", JSONObject().apply {
                        put("type", 1)
                        put("pic", "miui.focus.pic_hidden_pixel")
                    })
                    put("textInfo", JSONObject().apply {
                        put("title", pillLabel)
                        put("content", "")
                        put("showHighlightColor", isGradientGlow || isAlarm || otpCode != null || moneyPill != null || (isMedia && isPaletteEnabled))
                    })
                })
            })
            put("smallIslandArea", JSONObject().apply {
                put("picInfo", JSONObject().apply {
                    put("type", 1)
                    put("pic", "miui.focus.pic_$picKey")
                })
            })
        }

        val paramV2 = JSONObject().apply {
            put("protocol", 1)
            put("business", "bridge_${sbn.packageName}")
            put("updatable", true)
            put("ticker", if (cleanText.isNotBlank()) "$title: $cleanText" else title)
            put("timeout", 86400000)
            put("enableFloat", shouldFloatOnArrival)
            put("isShowNotification", showInNotificationShade)
            put("islandFirstFloat", shouldFloatOnArrival)
            put("reopen", !suppressFloat && (isAlarm || isNewMessage))
            put("param_island", paramIsland)
            put("baseInfo", JSONObject().apply {
                put("type", 1)
                put("picInfo", JSONObject().apply {
                    put("type", 1)
                    put("pic", "miui.focus.pic_$picKey")
                })
                put("title", title)
                put("content", expandedContent)
            })
            put("iconTextInfo", JSONObject().apply {
                put("title", title)
                put("content", expandedContent)
            })
            if (textButtonsArray.length() > 0) {
                put("textButton", textButtonsArray)
            }
        }

        val jsonParam = JSONObject().apply {
            put("param_v2", paramV2)
            put("isShowNotification", showInNotificationShade)
        }.toString()

        val tapIntent = Intent(context, IslandTapActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION
            putExtra(IslandTapActivity.EXTRA_SBN_KEY, sbn.key)
            putExtra(IslandTapActivity.EXTRA_ISLAND_ID, dynamicIslandId)
            putExtra(IslandTapActivity.EXTRA_ORIGINAL_INTENT, notif.contentIntent)
            putExtra(IslandTapActivity.EXTRA_TARGET_PKG, sbn.packageName)
            putExtra(IslandTapActivity.EXTRA_IS_MEDIA, isMedia || isAlarm || progressPercent != null)
        }
        val wrappedContentIntent = PendingIntent.getActivity(
            context,
            dynamicIslandId,
            tapIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        // Khi người dùng gạt xóa thẻ Đảo -> gửi broadcast đồng bộ xóa luôn thông báo gốc (trừ nhạc/báo thức/tiến trình)
        val deletePendingIntent = if (!isMedia && !isAlarm && progressPercent == null) {
            val dismissIntent = Intent(DynamicNotificationService.ACTION_ISLAND_DISMISSED).apply {
                setPackage(context.packageName)
                putExtra(IslandTapActivity.EXTRA_SBN_KEY, sbn.key)
                putExtra(IslandTapActivity.EXTRA_ISLAND_ID, dynamicIslandId)
                putExtra(IslandTapActivity.EXTRA_TARGET_PKG, sbn.packageName)
                putExtra(DynamicNotificationService.EXTRA_CANCEL_OWN_ISLAND, false)
            }
            PendingIntent.getBroadcast(
                context,
                dynamicIslandId xor 0x5A5A,
                dismissIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        } else null

        val appSmallIconBmp = extractAppIconSmallBitmap(context, sbn.packageName)
        return FocusProtocolHelper.buildFocusNotification(
            context = context,
            title = title,
            content = cleanText,
            smallIconRes = R.drawable.ic_stat_dynamic_hyper,
            jsonParam = jsonParam,
            pics = pics,
            isOngoing = isMedia || isAlarm || progressPercent != null,
            onlyAlertOnce = !isNewMessage && !isAlarm,
            contentIntent = wrappedContentIntent,
            actionsMap = actionsMap,
            enablePromotedLiveUpdate = false,
            largeIcon = avatarBmp,
            keepIslandOnLockscreen = isAlarm || isNewMessage,
            notificationId = dynamicIslandId,
            subText = appLabel,
            inboxLines = cleanedHistory,
            deleteIntent = deletePendingIntent,
            smallIconBitmap = appSmallIconBmp
        )
    }

    private fun extractAppIconSmallBitmap(context: Context, packageName: String): Bitmap? {
        return try {
            val drawable = context.packageManager.getApplicationIcon(packageName)
            val bmp = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bmp)
            drawable.setBounds(0, 0, 64, 64)
            drawable.draw(canvas)
            createCircularBitmap(bmp)
        } catch (_: Throwable) {
            null
        }
    }

    /**
     * Dựng thông báo thuần (KHÔNG gắn miui.focus.param) để giữ lại tin nhắn đầy đủ trong Trung tâm thông báo
     * sau khi Đảo đã bung xong, đồng thời giải phóng 100% slot Focus Island cho Đảo Chờ 24/7 hiện lại ngay lập tức.
     */
    fun buildShadeOnlyNotification(
        context: Context,
        sbn: StatusBarNotification,
        title: String,
        text: String,
        dynamicIslandId: Int,
        inboxLines: List<String> = emptyList()
    ): Notification {
        FocusProtocolHelper.setupChannel(context)
        val appLabel = getAppLabel(context, sbn.packageName)
        val cleanText = stripDuplicateSenderPrefix(title, text)
        val (rawAvatarBmp, hasSenderAvatar) = extractCircularAvatarWithFlag(context, sbn)
        val avatarBmp = if (hasSenderAvatar) overlayAppBadge(context, rawAvatarBmp, sbn.packageName) else rawAvatarBmp

        val tapIntent = Intent(context, IslandTapActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION
            putExtra(IslandTapActivity.EXTRA_SBN_KEY, sbn.key)
            putExtra(IslandTapActivity.EXTRA_ISLAND_ID, dynamicIslandId)
            putExtra(IslandTapActivity.EXTRA_ORIGINAL_INTENT, sbn.notification.contentIntent)
            putExtra(IslandTapActivity.EXTRA_TARGET_PKG, sbn.packageName)
            putExtra(IslandTapActivity.EXTRA_IS_MEDIA, false)
        }
        val wrappedContentIntent = PendingIntent.getActivity(
            context,
            dynamicIslandId,
            tapIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val deleteIntent = PendingIntent.getBroadcast(
            context,
            dynamicIslandId xor 0x5A5A,
            Intent(DynamicNotificationService.ACTION_ISLAND_DISMISSED).apply {
                setPackage(context.packageName)
                putExtra(IslandTapActivity.EXTRA_SBN_KEY, sbn.key)
                putExtra(IslandTapActivity.EXTRA_ISLAND_ID, dynamicIslandId)
                putExtra(IslandTapActivity.EXTRA_TARGET_PKG, sbn.packageName)
                putExtra(DynamicNotificationService.EXTRA_CANCEL_OWN_ISLAND, false)
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val builder = androidx.core.app.NotificationCompat.Builder(context, FocusProtocolHelper.CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_dynamic_hyper)
            .setContentTitle(title)
            .setContentText(cleanText)
            .setSubText(appLabel)
            .setLargeIcon(avatarBmp)
            .setContentIntent(wrappedContentIntent)
            .setDeleteIntent(deleteIntent)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setAutoCancel(true)
            .setVisibility(androidx.core.app.NotificationCompat.VISIBILITY_PUBLIC)
            .setGroup("dh_shade_$dynamicIslandId")

        val cleanedShadeLines = inboxLines
            .map { stripDuplicateSenderPrefix(title, it) }
            .filter { it.isNotBlank() }
            .takeLast(5)
        if (cleanedShadeLines.size > 1) {
            val inbox = androidx.core.app.NotificationCompat.InboxStyle()
                .setBigContentTitle("$title (${cleanedShadeLines.size} tin mới)")
            cleanedShadeLines.forEach { inbox.addLine("• $it") }
            inbox.setSummaryText(appLabel)
            builder.setStyle(inbox)
        } else if (cleanText.length > 48) {
            builder.setStyle(androidx.core.app.NotificationCompat.BigTextStyle().bigText(cleanText))
        }
        return builder.build()
    }

    private fun compactLabel(raw: String, maxLen: Int): String {
        val clean = raw.trim().replace("\n", " ").replace(Regex("\\s+"), " ")
        if (clean.length <= maxLen) return clean
        val cut = clean.take(maxLen - 1).trimEnd()
        return "$cut…"
    }

    private fun stripDuplicateSenderPrefix(title: String, text: String): String {
        val t = DynamicNotificationService.normalizeConversationKey(title)
        val body = text.trim()
        if (t.isEmpty() || body.isEmpty()) return body
        val prefix = "$t:"
        return if (body.startsWith(prefix, ignoreCase = true)) {
            body.substring(prefix.length).trim().ifBlank { body }
        } else {
            body
        }
    }

    private fun extractCompactMoney(combined: String): Pair<String, Boolean>? {
        val m = moneyRegex.find(combined) ?: return null
        val sign = m.groupValues[1]
        val digits = m.groupValues[2].replace(".", "").replace(",", "").toLongOrNull() ?: return null
        val formatted = when {
            digits >= 1_000_000L -> String.format(java.util.Locale.US, "%s%.1ftr", sign, digits / 1_000_000.0).replace(".0tr", "tr")
            digits >= 1_000L -> "${sign}${digits / 1_000L}k"
            else -> "$sign$digits"
        }
        return formatted.take(8) to (sign == "+")
    }

    private fun extractCompactEta(combined: String): String? {
        val lower = combined.lowercase()
        val isRideOrDelivery = lower.contains("tài xế") || lower.contains("giao hàng") ||
            lower.contains("đang đến") || lower.contains("grab") || lower.contains("shopee")
        if (!isRideOrDelivery) return null
        val m = etaMinuteRegex.find(combined) ?: return null
        return "${m.groupValues[1]} phút"
    }

    private fun getAppLabel(context: Context, packageName: String): String {
        return appLabelCache.getOrPut(packageName) {
            try {
                val ai = context.packageManager.getApplicationInfo(packageName, 0)
                context.packageManager.getApplicationLabel(ai).toString()
            } catch (_: Exception) {
                packageName.substringAfterLast('.')
            }
        }
    }

    private fun extractSmartAndReplyActions(
        context: Context,
        sbn: StatusBarNotification,
        title: String,
        text: String,
        isMedia: Boolean,
        isAlarm: Boolean,
        otpCode: String?,
        dynamicIslandId: Int,
        actionsMap: MutableMap<String, Any>,
        textButtonsArray: JSONArray
    ) {
        val maxButtons = if (isMedia || isAlarm) 3 else 2

        if (!isMedia && !isAlarm && otpCode != null) {
            val copyIntent = Intent(context, OtpCopyReceiver::class.java).apply {
                action = "com.ltm.dynamichyper.ACTION_COPY_OTP"
                putExtra("otp_code", otpCode)
            }
            val copyPendingIntent = PendingIntent.getBroadcast(
                context,
                otpCode.hashCode(),
                copyIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val actionKey = "miui.focus.action_copy_otp"
            val nativeAction = Notification.Action.Builder(
                Icon.createWithResource(context, R.drawable.ic_stat_dynamic_hyper),
                "Sao chép $otpCode",
                copyPendingIntent
            ).build()
            actionsMap[actionKey] = nativeAction
            textButtonsArray.put(JSONObject().apply {
                put("type", 1)
                put("actionTitle", "Sao chép $otpCode")
                put("action", actionKey)
                put("actionIntent", actionKey)
                put("actionIntentType", 1)
                put("actionTitleColor", "#30D158")
            })
        }

        val rawActions = sbn.notification.actions
        if (rawActions != null) {
            for ((index, act) in rawActions.withIndex()) {
                if (textButtonsArray.length() >= maxButtons) break
                val rawActionTitle = act.title?.toString()?.trim() ?: ""
                if (rawActionTitle.isBlank()) continue
                val shortTitle = normalizeActionLabel(rawActionTitle)

                val remoteInputs = act.remoteInputs
                if (!isMedia && !isAlarm && remoteInputs != null && remoteInputs.isNotEmpty() && act.actionIntent != null) {
                    val resultKey = remoteInputs[0].resultKey
                    val replyIntent = Intent(context, InlineReplyActivity::class.java).apply {
                        flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION
                        putExtra("pending_intent", act.actionIntent)
                        putExtra("result_key", resultKey)
                        putExtra("package_name", sbn.packageName)
                        putExtra("sender_title", title)
                        putExtra("original_text", text)
                        putExtra("sbn_key", sbn.key)
                        putExtra("island_id", dynamicIslandId)
                    }
                    val replyPendingIntent = PendingIntent.getActivity(
                        context,
                        (sbn.key + "_reply").hashCode(),
                        replyIntent,
                        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
                    )
                    val actionKey = "miui.focus.action_reply"
                    val nativeAction = Notification.Action.Builder(
                        Icon.createWithResource(context, R.drawable.ic_stat_dynamic_hyper),
                        "Trả lời",
                        replyPendingIntent
                    ).build()
                    actionsMap[actionKey] = nativeAction
                    textButtonsArray.put(JSONObject().apply {
                        put("type", 1)
                        put("actionTitle", "Trả lời")
                        put("action", actionKey)
                        put("actionIntent", actionKey)
                        put("actionIntentType", 1)
                        put("actionTitleColor", "#0A84FF")
                    })
                } else if (act.actionIntent != null) {
                    val actionKey = "miui.focus.action_$index"
                    val effectiveActionPi = if (!isMedia && !isAlarm && shortTitle == "Đã đọc") {
                        val proxyIntent = Intent(context, MarkReadProxyReceiver::class.java).apply {
                            action = MarkReadProxyReceiver.ACTION_MARK_READ_PROXY
                            putExtra(MarkReadProxyReceiver.EXTRA_ORIGINAL_ACTION_PI, act.actionIntent)
                            putExtra(IslandTapActivity.EXTRA_SBN_KEY, sbn.key)
                            putExtra(IslandTapActivity.EXTRA_ISLAND_ID, dynamicIslandId)
                            putExtra(IslandTapActivity.EXTRA_TARGET_PKG, sbn.packageName)
                        }
                        PendingIntent.getBroadcast(
                            context,
                            (dynamicIslandId xor 0x6D6D) + index,
                            proxyIntent,
                            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                        )
                    } else {
                        act.actionIntent
                    }
                    val nativeAction = Notification.Action.Builder(
                        act.getIcon() ?: Icon.createWithResource(context, R.drawable.ic_stat_dynamic_hyper),
                        shortTitle,
                        effectiveActionPi
                    ).build()
                    actionsMap[actionKey] = nativeAction
                    val colorHex = when {
                        isAlarm && (rawActionTitle.contains("tắt", true) || rawActionTitle.contains("dismiss", true) || rawActionTitle.contains("stop", true)) -> "#FF453A"
                        isAlarm -> "#FFD60A"
                        shortTitle == "Đã đọc" -> "#A1A1AA"
                        else -> "#FFFFFF"
                    }
                    textButtonsArray.put(JSONObject().apply {
                        put("type", 1)
                        put("actionTitle", shortTitle)
                        put("action", actionKey)
                        put("actionIntent", actionKey)
                        put("actionIntentType", 1)
                        put("actionTitleColor", colorHex)
                    })
                }
            }
        }

        // Bổ sung nút "Xóa" 1-chạm ngay trên thẻ bung Đảo (xóa sạch cả Đảo + Trung tâm thông báo + thông báo gốc)
        if (!isMedia && !isAlarm && textButtonsArray.length() < maxButtons) {
            val clearPi = PendingIntent.getBroadcast(
                context,
                dynamicIslandId xor 0x3C3C,
                Intent(DynamicNotificationService.ACTION_ISLAND_DISMISSED).apply {
                    setPackage(context.packageName)
                    putExtra(IslandTapActivity.EXTRA_SBN_KEY, sbn.key)
                    putExtra(IslandTapActivity.EXTRA_ISLAND_ID, dynamicIslandId)
                    putExtra(IslandTapActivity.EXTRA_TARGET_PKG, sbn.packageName)
                    putExtra(DynamicNotificationService.EXTRA_CANCEL_OWN_ISLAND, true)
                },
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val actionKey = "miui.focus.action_clear"
            actionsMap[actionKey] = Notification.Action.Builder(
                Icon.createWithResource(context, R.drawable.ic_stat_dynamic_hyper),
                "Xóa",
                clearPi
            ).build()
            textButtonsArray.put(JSONObject().apply {
                put("type", 1)
                put("actionTitle", "Xóa")
                put("action", actionKey)
                put("actionIntent", actionKey)
                put("actionIntentType", 1)
                put("actionTitleColor", "#A1A1AA")
            })
        }
    }

    private fun normalizeActionLabel(raw: String): String {
        val l = raw.lowercase()
        return when {
            l.contains("đánh dấu") && l.contains("đọc") -> "Đã đọc"
            l.contains("mark") && l.contains("read") -> "Đã đọc"
            l.contains("trả lời") || l == "reply" -> "Trả lời"
            l.contains("báo lại") || l.contains("snooze") -> "Báo lại"
            l.contains("tắt") || l.contains("dismiss") -> "Tắt"
            raw.length > 12 -> raw.take(11) + "…"
            else -> raw
        }
    }

    private fun resolveHighlightColor(
        context: Context,
        packageName: String,
        avatarBmp: Bitmap,
        isMedia: Boolean,
        isAlarm: Boolean,
        isPaletteEnabled: Boolean,
        isGradientGlow: Boolean,
        otpCode: String?,
        moneyPill: Pair<String, Boolean>?
    ): String = when {
        isAlarm -> "#FF453A"
        otpCode != null -> "#30D158"
        moneyPill != null -> if (moneyPill.second) "#30D158" else "#FF9F0A"
        isMedia && isPaletteEnabled -> boostForDarkBackground(PaletteHelper.extractDominantColorHex(avatarBmp))
        isGradientGlow -> when (packageName) {
            "com.zing.zalo" -> "#0088FF"
            "com.facebook.orca" -> "#00C6FF"
            "org.telegram.messenger" -> "#2AABEE"
            "com.whatsapp" -> "#25D366"
            "com.google.android.apps.messaging", "com.android.mms" -> "#FF2D55"
            else -> resolveAutoAppBrandColor(context, packageName)
        }
        else -> if (isMedia) "#BF5AF2" else "#0A84FF"
    }

    private fun resolveAutoAppBrandColor(context: Context, packageName: String): String {
        return appColorCache.getOrPut(packageName) {
            try {
                val appIcon = context.packageManager.getApplicationIcon(packageName)
                val bmp = Bitmap.createBitmap(48, 48, Bitmap.Config.ARGB_8888)
                val canvas = Canvas(bmp)
                appIcon.setBounds(0, 0, 48, 48)
                appIcon.draw(canvas)
                boostForDarkBackground(PaletteHelper.extractDominantColorHex(bmp))
            } catch (_: Exception) {
                "#5E5CE6"
            }
        }
    }

    private fun boostForDarkBackground(hex: String): String {
        return try {
            val color = Color.parseColor(hex)
            val hsv = FloatArray(3)
            Color.colorToHSV(color, hsv)
            if (hsv[2] < 0.72f) hsv[2] = 0.82f
            if (hsv[1] < 0.35f) hsv[1] = 0.55f
            String.format("#%06X", 0xFFFFFF and Color.HSVToColor(hsv))
        } catch (_: Exception) {
            "#5E5CE6"
        }
    }

    private fun overlayAppBadge(context: Context, baseAvatar: Bitmap, packageName: String): Bitmap {
        return try {
            val size = baseAvatar.width.coerceAtLeast(96)
            val out = baseAvatar.copy(Bitmap.Config.ARGB_8888, true)
            val canvas = Canvas(out)
            val badgeSize = (size * 0.36f).toInt().coerceAtLeast(28)
            val left = size - badgeSize - 2
            val top = size - badgeSize - 2
            val cx = left + badgeSize / 2f
            val cy = top + badgeSize / 2f
            val r = badgeSize / 2f

            // Viền tối tách biệt badge khỏi avatar
            val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#0B0C10") }
            canvas.drawCircle(cx, cy, r + 2.5f, borderPaint)

            val appIcon = context.packageManager.getApplicationIcon(packageName)
            val iconBmp = Bitmap.createBitmap(badgeSize, badgeSize, Bitmap.Config.ARGB_8888)
            val iconCanvas = Canvas(iconBmp)
            appIcon.setBounds(0, 0, badgeSize, badgeSize)
            appIcon.draw(iconCanvas)
            val circularBadge = createCircularBitmap(iconBmp)
            canvas.drawBitmap(circularBadge, left.toFloat(), top.toFloat(), Paint(Paint.ANTI_ALIAS_FLAG))
            out
        } catch (_: Exception) {
            baseAvatar
        }
    }

    private fun extractCircularAvatarWithFlag(context: Context, sbn: StatusBarNotification): Pair<Bitmap, Boolean> {
        val extras = sbn.notification.extras
        @Suppress("DEPRECATION")
        val rawAvatarBmp: Bitmap? = try {
            when (val largeIconObj = extras?.get(Notification.EXTRA_LARGE_ICON)
                ?: extras?.get(Notification.EXTRA_LARGE_ICON_BIG)) {
                is Bitmap -> largeIconObj
                is Icon -> loadIconBitmap(context, largeIconObj)
                else -> extractMessagingStyleOrPersonAvatar(context, extras)
            }
        } catch (_: Exception) {
            null
        }

        if (rawAvatarBmp != null) return createCircularBitmap(rawAvatarBmp) to true

        val appBmp = try {
            val appIconDrawable = context.packageManager.getApplicationIcon(sbn.packageName)
            val bmp = Bitmap.createBitmap(96, 96, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bmp)
            appIconDrawable.setBounds(0, 0, 96, 96)
            appIconDrawable.draw(canvas)
            createCircularBitmap(bmp)
        } catch (_: Exception) {
            Bitmap.createBitmap(96, 96, Bitmap.Config.ARGB_8888)
        }
        return appBmp to false
    }

    /**
     * Trích xuất Avatar của người gửi từ MessagingStyle (`EXTRA_MESSAGES` -> `sender_person`,
     * `EXTRA_HISTORIC_MESSAGES` -> `sender_person`, `EXTRA_CALL_PERSON`, `EXTRA_MESSAGING_PERSON`)
     * khi thông báo không gắn `largeIcon` ở cấp độ root (như Zalo, Telegram, Google Messages, WhatsApp).
     */
    @Suppress("DEPRECATION")
    private fun extractMessagingStyleOrPersonAvatar(context: Context, extras: android.os.Bundle?): Bitmap? {
        extras ?: return null
        try {
            // 1. Kiểm tra mảng tin nhắn EXTRA_MESSAGES và EXTRA_HISTORIC_MESSAGES từ cuối lên đầu
            val messageArrays = listOfNotNull(
                extras.getParcelableArray(Notification.EXTRA_MESSAGES),
                if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
                    extras.getParcelableArray(Notification.EXTRA_HISTORIC_MESSAGES)
                } else null
            )
            for (arr in messageArrays) {
                for (i in arr.indices.reversed()) {
                    val msgBundle = arr[i] as? android.os.Bundle ?: continue
                    val senderPerson = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
                        msgBundle.getParcelable("sender_person", android.app.Person::class.java)
                    } else if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.P) {
                        msgBundle.getParcelable("sender_person") as? android.app.Person
                    } else null
                    val iconBmp = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.P) {
                        senderPerson?.icon?.let { loadIconBitmap(context, it) }
                    } else null
                    if (iconBmp != null) return iconBmp
                }
            }

            // 2. Kiểm tra EXTRA_CALL_PERSON & EXTRA_MESSAGING_PERSON (messagingUser)
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
                val person = extras.getParcelable(Notification.EXTRA_CALL_PERSON, android.app.Person::class.java)
                    ?: extras.getParcelable(Notification.EXTRA_MESSAGING_PERSON, android.app.Person::class.java)
                person?.icon?.let { loadIconBitmap(context, it) }?.let { return it }
            } else if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.P) {
                val person = (extras.getParcelable(Notification.EXTRA_CALL_PERSON) as? android.app.Person)
                    ?: (extras.getParcelable(Notification.EXTRA_MESSAGING_PERSON) as? android.app.Person)
                person?.icon?.let { loadIconBitmap(context, it) }?.let { return it }
            }
        } catch (_: Throwable) {}
        return null
    }

    private fun loadIconBitmap(context: Context, icon: Icon): Bitmap? {
        val drawable = icon.loadDrawable(context) ?: return null
        if (drawable is BitmapDrawable) {
            val src = drawable.bitmap ?: return null
            return if (src.config == Bitmap.Config.HARDWARE) {
                src.copy(Bitmap.Config.ARGB_8888, false)
            } else {
                src
            }
        }
        val bmp = Bitmap.createBitmap(
            drawable.intrinsicWidth.coerceAtLeast(96),
            drawable.intrinsicHeight.coerceAtLeast(96),
            Bitmap.Config.ARGB_8888
        )
        val canvas = Canvas(bmp)
        drawable.setBounds(0, 0, canvas.width, canvas.height)
        drawable.draw(canvas)
        return bmp
    }

    private fun createCircularBitmap(src: Bitmap): Bitmap {
        val size = minOf(src.width, src.height).coerceAtLeast(96)
        val output = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(output)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        val rect = Rect(0, 0, size, size)
        canvas.drawOval(RectF(rect), paint)
        paint.xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC_IN)
        canvas.drawBitmap(src, null, rect, paint)
        return output
    }

    /**
     * Vẽ vòng kính lỏng phản quang giọt nước (Liquid Glass Specular Ring) quanh avatar người gửi.
     */
    private fun applyLiquidDropletRing(src: Bitmap, accentHex: String): Bitmap {
        val size = 112
        val out = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val center = size / 2f
        val accent = try { Color.parseColor(accentHex) } catch (_: Throwable) { Color.parseColor("#0A84FF") }
        val cyan = Color.parseColor("#00D2FF")

        // Quầng khúc xạ chất lỏng xanh biển
        val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(
                center, center, center,
                intArrayOf(Color.TRANSPARENT, Color.argb(115, Color.red(cyan), Color.green(cyan), Color.blue(cyan)), Color.TRANSPARENT),
                floatArrayOf(0.72f, 0.89f, 1.0f),
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawCircle(center, center, center, glowPaint)

        // Avatar tròn sắc nét ở tâm
        val innerPad = 11f
        val dst = RectF(innerPad, innerPad, size - innerPad, size - innerPad)
        canvas.drawBitmap(src, null, dst, Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG))

        // Viền kính lỏng chuyển sắc đại dương
        val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 4.2f
            shader = SweepGradient(
                center, center,
                intArrayOf(cyan, accent, Color.WHITE, cyan),
                floatArrayOf(0f, 0.4f, 0.72f, 1f)
            )
        }
        canvas.drawCircle(center, center, center - 8.5f, ringPaint)

        // Vệt phản chiếu giọt nước (Specular Arc) phía trên trái
        val specPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 2.6f
            strokeCap = Paint.Cap.ROUND
            color = Color.argb(210, 255, 255, 255)
        }
        canvas.drawArc(
            RectF(12f, 12f, size - 12f, size - 12f),
            205f,
            58f,
            false,
            specPaint
        )
        return out
    }

    private fun applyGradientGlowRing(src: Bitmap, accentHex: String): Bitmap {
        val size = 108
        val out = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val center = size / 2f

        val primaryColor = try {
            Color.parseColor(accentHex)
        } catch (_: Exception) {
            Color.parseColor("#5E5CE6")
        }
        val secondaryColor = Color.parseColor("#00F2FE")

        val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(
                center, center, center,
                intArrayOf(primaryColor, Color.TRANSPARENT),
                floatArrayOf(0.75f, 1.0f),
                Shader.TileMode.CLAMP
            )
            alpha = 180
        }
        canvas.drawCircle(center, center, center, glowPaint)

        val inset = 8f
        canvas.drawBitmap(src, null, RectF(inset, inset, size - inset, size - inset), Paint(Paint.ANTI_ALIAS_FLAG))

        val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 4f
            shader = SweepGradient(
                center, center,
                intArrayOf(primaryColor, secondaryColor, Color.parseColor("#BF5AF2"), primaryColor),
                null
            )
        }
        canvas.drawCircle(center, center, center - 7f, ringPaint)
        return out
    }
}
