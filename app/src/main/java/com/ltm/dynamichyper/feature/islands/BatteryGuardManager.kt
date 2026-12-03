package com.ltm.dynamichyper.feature.islands

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.ltm.dynamichyper.R
import com.ltm.dynamichyper.core.FocusProtocolHelper
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

/**
 * Cảnh báo Pin đầy (nhắc rút sạc) & Quá nhiệt (nhắc giảm tải).
 * ID 8911.
 */
object BatteryGuardManager {

    const val GUARD_ISLAND_ID = 8911
    const val ACTION_DISMISS_GUARD = "com.ltm.dynamichyper.ACTION_DISMISS_GUARD"
    private const val PIC_GUARD = "battery_guard_pic"

    private var fullAlertFiredThisPlug = false
    private var thermalSnoozeUntilMs = 0L

    fun onUnplugged() {
        fullAlertFiredThisPlug = false
    }

    fun snoozeThermalAlert(minutes: Int = 20) {
        thermalSnoozeUntilMs = System.currentTimeMillis() + minutes * 60_000L
    }

    fun evaluate(
        context: Context,
        enabled: Boolean,
        isCharging: Boolean,
        batteryPct: Int,
        tempC: Float,
        fullAlertPct: Int = 100,
        thermalAlertTempC: Float = 42.0f
    ) {
        if (!enabled) return
        val now = System.currentTimeMillis()

        if (tempC >= thermalAlertTempC && now >= thermalSnoozeUntilMs) {
            val tempStr = String.format(Locale.US, "%.1f°C", tempC)
            showGuardIsland(
                context = context,
                title = "Cảnh báo quá nhiệt · $tempStr",
                content = "Pin $batteryPct% đang nóng vượt ${thermalAlertTempC.toInt()}°C — nên giảm tải hoặc tháo ốp",
                pill = tempStr,
                accentHex = "#FF3B30"
            )
            snoozeThermalAlert(20)
            return
        }

        if (isCharging && batteryPct >= fullAlertPct && !fullAlertFiredThisPlug) {
            fullAlertFiredThisPlug = true
            showGuardIsland(
                context = context,
                title = "Pin đã đạt $batteryPct% · Nên rút sạc",
                content = "Chạm mốc bảo vệ pin $fullAlertPct% (nhiệt độ ${String.format(Locale.US, "%.1f°C", tempC)})",
                pill = "${batteryPct}%",
                accentHex = "#30D158"
            )
        }
    }

    fun showGuardIsland(
        context: Context,
        title: String,
        content: String,
        pill: String,
        accentHex: String
    ) {
        try {
            val bmp = createGuardBitmap(accentHex)
            val dismissIntent = Intent(context, BatteryGuardDismissReceiver::class.java).apply {
                action = ACTION_DISMISS_GUARD
            }
            val dismissPi = PendingIntent.getBroadcast(
                context,
                GUARD_ISLAND_ID,
                dismissIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

            val root = JSONObject()
            val paramV2 = JSONObject()
            paramV2.put("protocol", FocusProtocolHelper.getFocusProtocolVersion(context))
            paramV2.put("business", "battery_guard")
            paramV2.put("updatable", true)
            paramV2.put("ticker", title)
            paramV2.put("timeout", 15_000L)
            paramV2.put("enableFloat", true)
            paramV2.put("isShowNotification", false)
            paramV2.put("islandFirstFloat", true)

            val paramIsland = JSONObject()
            paramIsland.put("islandProperty", if (FocusProtocolHelper.isKeyguardLocked(context)) 0 else 1)
            paramIsland.put("islandPriority", 4)
            paramIsland.put("islandTimeout", 15_000L)
            paramIsland.put("needCloseAnimation", true)
            paramIsland.put("highlightColor", accentHex)
            paramIsland.put("bigIslandArea", JSONObject().apply {
                put("imageTextInfoLeft", JSONObject().apply {
                    put("type", 1)
                    put("picInfo", JSONObject().apply {
                        put("type", 1)
                        put("pic", "miui.focus.pic_$PIC_GUARD")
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
                        put("title", pill)
                        put("content", "")
                        put("showHighlightColor", true)
                    })
                })
            })
            paramIsland.put("smallIslandArea", JSONObject().apply {
                put("picInfo", JSONObject().apply {
                    put("type", 1)
                    put("pic", "miui.focus.pic_$PIC_GUARD")
                })
            })
            paramV2.put("param_island", paramIsland)
            paramV2.put("baseInfo", JSONObject().apply {
                put("type", 1)
                put("picInfo", JSONObject().apply {
                    put("type", 1)
                    put("pic", "miui.focus.pic_$PIC_GUARD")
                })
                put("title", title)
                put("content", content)
            })
            paramV2.put("textButton", JSONArray().apply {
                put(JSONObject().apply {
                    put("type", 1)
                    put("action", "miui.focus.action_guard_ok")
                    put("actionIntent", "miui.focus.action_guard_ok")
                    put("actionIntentType", 1)
                    put("actionTitle", "Đã hiểu")
                })
            })
            root.put("param_v2", paramV2)
            root.put("isShowNotification", true)

            val notif = FocusProtocolHelper.buildFocusNotification(
                context = context,
                title = title,
                content = content,
                smallIconRes = R.drawable.ic_stat_dynamic_hyper,
                jsonParam = root.toString(),
                pics = mapOf(PIC_GUARD to bmp, "hidden_pixel" to FocusProtocolHelper.HIDDEN_PIXEL_BITMAP),
                isOngoing = false,
                priority = NotificationCompat.PRIORITY_HIGH,
                contentIntent = dismissPi,
                actionsMap = mapOf("miui.focus.action_guard_ok" to dismissPi),
                largeIcon = bmp,
                notificationId = GUARD_ISLAND_ID
            )
            FocusProtocolHelper.postNotificationSafely(context, GUARD_ISLAND_ID, notif)
        } catch (_: Throwable) {}
    }

    private fun createGuardBitmap(accentHex: String): Bitmap = Bitmap.createBitmap(96, 96, Bitmap.Config.ARGB_8888).apply {
        val c = Canvas(this)
        c.drawCircle(48f, 48f, 44f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor(accentHex) })
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 44f
            isFakeBoldText = true
            textAlign = Paint.Align.CENTER
        }
        c.drawText("!", 48f, 64f, p)
    }
}

class BatteryGuardDismissReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action == BatteryGuardManager.ACTION_DISMISS_GUARD) {
            com.ltm.dynamichyper.core.ShizukuEngine.clearPostedActiveId(BatteryGuardManager.GUARD_ISLAND_ID)
            try {
                NotificationManagerCompat.from(context).cancel(BatteryGuardManager.GUARD_ISLAND_ID)
            } catch (_: Throwable) {}
        }
    }
}
