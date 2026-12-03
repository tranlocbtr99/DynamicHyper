package com.ltm.dynamichyper.feature.islands

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.service.notification.StatusBarNotification
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.ltm.dynamichyper.R
import com.ltm.dynamichyper.core.AppLogger
import com.ltm.dynamichyper.core.FocusProtocolHelper
import org.json.JSONObject

/**
 * Hiển thị Đảo Động chỉ đường khi người dùng sử dụng Google Maps hoặc ứng dụng dẫn đường.
 */
object NavigationIslandManager {
    const val NAV_ISLAND_ID = 8887
    private const val PIC_NAV_ICON = "nav_arrow"
    private const val TAG = "DynamicHyper:Nav"

    private val NAV_PACKAGES = setOf(
        "com.google.android.apps.maps",
        "com.here.app.maps",
        "com.waze"
    )

    fun isNavNotification(sbn: StatusBarNotification): Boolean {
        if (sbn.packageName !in NAV_PACKAGES) return false
        val extras = sbn.notification.extras
        val template = extras.getString("android.template") ?: ""
        val category = sbn.notification.category ?: ""
        return category == "navigation" || template.contains("BigPicture") || sbn.isOngoing
    }

    fun showNavIsland(context: Context, title: String, content: String, sbn: StatusBarNotification? = null) {
        try {
            val shortDistance = extractCompactDistance("$title $content") ?: "Maps"
            val root = JSONObject()
            val paramV2 = JSONObject()
            val protocolVer = FocusProtocolHelper.getFocusProtocolVersion(context)
            paramV2.put("protocol", protocolVer)
            paramV2.put("business", "navigation")
            paramV2.put("updatable", true)
            paramV2.put("ticker", "$title: $content")
            paramV2.put("timeout", 86400000)
            paramV2.put("enableFloat", false)
            paramV2.put("isShowNotification", false)
            paramV2.put("islandFirstFloat", false)
            paramV2.put("reopen", true)

            val paramIsland = JSONObject()
            paramIsland.put("islandProperty", if (FocusProtocolHelper.isKeyguardLocked(context)) 0 else 1)
            paramIsland.put("islandPriority", 3)
            paramIsland.put("islandTimeout", 86400000)
            paramIsland.put("islandOrder", false)
            paramIsland.put("dismissIsland", false)
            paramIsland.put("maxSize", false)
            paramIsland.put("needCloseAnimation", true)
            paramIsland.put("expandedTime", 0)
            paramIsland.put("highlightColor", "#30D158")

            val bigIslandArea = JSONObject()
            val leftInfo = JSONObject()
            leftInfo.put("type", 1)
            leftInfo.put("picInfo", JSONObject().apply {
                put("type", 1)
                put("pic", "miui.focus.pic_$PIC_NAV_ICON")
            })
            leftInfo.put("textInfo", JSONObject().apply {
                put("title", "")
                put("content", "")
                put("showHighlightColor", false)
            })
            bigIslandArea.put("imageTextInfoLeft", leftInfo)

            val rightInfo = JSONObject()
            rightInfo.put("type", 1)
            rightInfo.put("picInfo", JSONObject().apply {
                put("type", 1)
                put("pic", "miui.focus.pic_hidden_pixel")
            })
            rightInfo.put("textInfo", JSONObject().apply {
                put("title", shortDistance)
                put("content", "")
                put("showHighlightColor", true)
            })
            bigIslandArea.put("imageTextInfoRight", rightInfo)
            paramIsland.put("bigIslandArea", bigIslandArea)

            val smallIslandArea = JSONObject()
            val smallPic = JSONObject()
            smallPic.put("type", 1)
            smallPic.put("pic", "miui.focus.pic_$PIC_NAV_ICON")
            smallIslandArea.put("picInfo", smallPic)
            paramIsland.put("smallIslandArea", smallIslandArea)

            paramV2.put("param_island", paramIsland)
            paramV2.put("baseInfo", JSONObject().apply {
                put("type", 1)
                put("picInfo", JSONObject().apply {
                    put("type", 1)
                    put("pic", "miui.focus.pic_$PIC_NAV_ICON")
                })
                put("title", title.ifBlank { "Chỉ Đường" })
                put("content", content.ifBlank { "Đang dẫn đường..." })
            })
            paramV2.put("iconTextInfo", JSONObject().apply {
                put("title", title.ifBlank { "Chỉ Đường" })
                put("content", content.ifBlank { "Đang dẫn đường..." })
            })
            root.put("param_v2", paramV2)
            root.put("isShowNotification", true)

            val navBmp = extractMapsTurnBitmap(context, sbn) ?: createDefaultNavBitmap()
            val pics = mapOf(
                PIC_NAV_ICON to navBmp,
                "hidden_pixel" to FocusProtocolHelper.HIDDEN_PIXEL_BITMAP
            )

            // Xuất trạng thái chỉ đường lên LiquidIslandStateBus để bung thẻ Bản đồ Mini 3.0
            val subText = sbn?.notification?.extras?.getCharSequence(android.app.Notification.EXTRA_SUB_TEXT)?.toString().orEmpty()
            val etaText = extractEtaText(subText, content)
            val exitAction = sbn?.notification?.actions?.firstOrNull { act ->
                val lbl = act.title?.toString()?.lowercase().orEmpty()
                lbl.contains("thoát") || lbl.contains("exit") || lbl.contains("stop") || lbl.contains("dừng")
            }
            LiquidIslandStateBus.publish(
                LiquidIslandStateBus.IslandSnapshot(
                    kind = LiquidIslandStateBus.IslandKind.NAVIGATION,
                    title = title.ifBlank { "Đang chỉ đường" },
                    subtitle = content.ifBlank { "Theo dõi lộ trình Google Maps" },
                    badgeText = shortDistance,
                    etaText = etaText,
                    accentHex = "#30D158",
                    packageName = sbn?.packageName ?: "com.google.android.apps.maps",
                    artwork = navBmp,
                    contentIntent = sbn?.notification?.contentIntent,
                    primaryActionLabel = exitAction?.title?.toString() ?: "Thoát",
                    primaryActionIntent = exitAction?.actionIntent
                )
            )

            val notification = FocusProtocolHelper.buildFocusNotification(
                context = context,
                title = title.ifBlank { "Chỉ Đường" },
                content = content,
                smallIconRes = R.drawable.ic_stat_dynamic_hyper,
                jsonParam = root.toString(),
                pics = pics,
                isOngoing = true,
                priority = NotificationCompat.PRIORITY_HIGH,
                contentIntent = sbn?.notification?.contentIntent,
                largeIcon = navBmp,
                notificationId = NAV_ISLAND_ID
            )

            IdleIslandManager.setBlockerStatic("nav", true)
            FocusProtocolHelper.postNotificationSafely(context, NAV_ISLAND_ID, notification)
            AppLogger.d(TAG, "Đã gửi Đảo Dẫn Đường: $title - $content (pill=$shortDistance, eta=$etaText)")
        } catch (e: Exception) {
            AppLogger.e(TAG, "Lỗi hiển thị đảo dẫn đường: ${e.message}")
        }
    }

    internal fun extractCompactDistance(combined: String): String? {
        val m = Regex("(\\d+(?:[.,]\\d+)?)\\s?(km|m|phút|min)\\b", RegexOption.IGNORE_CASE).find(combined) ?: return null
        val num = m.groupValues[1]
        val unit = m.groupValues[2].lowercase().let { if (it == "phút") "p" else it }
        return "$num$unit".take(8)
    }

    internal fun extractEtaText(subText: String, fallbackContent: String): String {
        val cleanSub = subText.trim()
        if (cleanSub.isNotBlank()) return cleanSub.take(42)
        val etaMatch = Regex("(\\d+\\s?(?:giờ|h|phút|min)[^·\\n]{0,24})", RegexOption.IGNORE_CASE).find(fallbackContent)
        return etaMatch?.value?.trim()?.take(42) ?: ""
    }

    @Suppress("DEPRECATION")
    private fun extractMapsTurnBitmap(context: Context, sbn: StatusBarNotification?): Bitmap? {
        val extras = sbn?.notification?.extras ?: return null
        val raw: Bitmap? = try {
            when (val obj = extras.get(android.app.Notification.EXTRA_LARGE_ICON)
                ?: extras.get(android.app.Notification.EXTRA_LARGE_ICON_BIG)) {
                is Bitmap -> obj
                is android.graphics.drawable.Icon -> {
                    val d = obj.loadDrawable(context) ?: return null
                    if (d is android.graphics.drawable.BitmapDrawable) d.bitmap else {
                        Bitmap.createBitmap(96, 96, Bitmap.Config.ARGB_8888).also { bmp ->
                            val c = Canvas(bmp)
                            d.setBounds(0, 0, 96, 96)
                            d.draw(c)
                        }
                    }
                }
                else -> null
            }
        } catch (_: Exception) { null }
        raw ?: return null
        return Bitmap.createBitmap(96, 96, Bitmap.Config.ARGB_8888).apply {
            val canvas = Canvas(this)
            canvas.drawCircle(48f, 48f, 44f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#166534") })
            canvas.drawBitmap(raw, null, android.graphics.RectF(18f, 18f, 78f, 78f), Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG))
        }
    }

    private fun createDefaultNavBitmap(): Bitmap = Bitmap.createBitmap(96, 96, Bitmap.Config.ARGB_8888).apply {
        val canvas = Canvas(this)
        canvas.drawCircle(48f, 48f, 42f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#30D158") })
        val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 40f
            textAlign = Paint.Align.CENTER
        }
        canvas.drawText("➔", 48f, 62f, textPaint)
    }

    fun hideNavIsland(context: Context) {
        IdleIslandManager.setBlockerStatic("nav", false)
        LiquidIslandStateBus.clear(LiquidIslandStateBus.IslandKind.NAVIGATION)
        com.ltm.dynamichyper.core.IslandProbe.cancelTrack(NAV_ISLAND_ID)
        com.ltm.dynamichyper.core.ShizukuEngine.clearPostedActiveId(NAV_ISLAND_ID)
        try {
            NotificationManagerCompat.from(context).cancel(NAV_ISLAND_ID)
        } catch (_: Exception) {}
        IdleIslandManager.reassertStatic()
    }
}
