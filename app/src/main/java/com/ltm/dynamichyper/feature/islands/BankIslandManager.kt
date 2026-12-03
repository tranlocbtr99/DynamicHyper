package com.ltm.dynamichyper.feature.islands

import android.app.PendingIntent
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.ltm.dynamichyper.R
import com.ltm.dynamichyper.core.FocusProtocolHelper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONObject

/**
 * Hiển thị Đảo Biến Động Số Dư Ngân Hàng (`+500k` / `-120k`) gọn nhẹ và tự ẩn sau 8 giây.
 * ID 8910.
 */
object BankIslandManager {

    const val BANK_ISLAND_ID = 8910
    private const val PIC_BANK = "bank_tx_pic"
    private const val AUTO_HIDE_MS = 8_000L

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var autoHideJob: Job? = null
    private var lastEventId: String = ""
    private var lastEventAt: Long = 0L

    fun showBankIsland(
        context: Context,
        event: BankTransactionParser.BankEvent,
        contentIntent: PendingIntent? = null,
        isDemo: Boolean = false
    ) {
        if (!isDemo && !com.ltm.dynamichyper.billing.LicenseManager.hasAccess(
                com.ltm.dynamichyper.billing.ProFeature.ADVANCED_ISLANDS
            )
        ) {
            return
        }
        val now = System.currentTimeMillis()
        if (event.eventId == lastEventId && now - lastEventAt < 4_000L) return
        lastEventId = event.eventId
        lastEventAt = now

        try {
            val bmp = createBankBitmap(event.isCredit, event.accentHex)
            val root = JSONObject()
            val paramV2 = JSONObject()
            paramV2.put("protocol", FocusProtocolHelper.getFocusProtocolVersion(context))
            paramV2.put("business", "bank_tx")
            paramV2.put("updatable", true)
            paramV2.put("ticker", "${event.bankLabel}: ${event.compactAmount}")
            paramV2.put("timeout", AUTO_HIDE_MS)
            paramV2.put("enableFloat", true)
            paramV2.put("isShowNotification", false)
            paramV2.put("islandFirstFloat", true)
            paramV2.put("reopen", false)

            val paramIsland = JSONObject()
            paramIsland.put("islandProperty", if (FocusProtocolHelper.isKeyguardLocked(context)) 0 else 1)
            paramIsland.put("islandPriority", 4)
            paramIsland.put("islandTimeout", AUTO_HIDE_MS)
            paramIsland.put("islandOrder", false)
            paramIsland.put("dismissIsland", false)
            paramIsland.put("maxSize", false)
            paramIsland.put("needCloseAnimation", true)
            paramIsland.put("expandedTime", 0)
            paramIsland.put("highlightColor", event.accentHex)

            val bigIslandArea = JSONObject()
            bigIslandArea.put("imageTextInfoLeft", JSONObject().apply {
                put("type", 1)
                put("picInfo", JSONObject().apply {
                    put("type", 1)
                    put("pic", "miui.focus.pic_$PIC_BANK")
                })
                put("textInfo", JSONObject().apply {
                    put("title", event.bankLabel)
                    put("content", "")
                    put("showHighlightColor", false)
                })
            })
            bigIslandArea.put("imageTextInfoRight", JSONObject().apply {
                put("type", 1)
                put("picInfo", JSONObject().apply {
                    put("type", 1)
                    put("pic", "miui.focus.pic_hidden_pixel")
                })
                put("textInfo", JSONObject().apply {
                    put("title", event.compactAmount)
                    put("content", "")
                    put("showHighlightColor", true)
                })
            })
            paramIsland.put("bigIslandArea", bigIslandArea)
            paramIsland.put("smallIslandArea", JSONObject().apply {
                put("picInfo", JSONObject().apply {
                    put("type", 1)
                    put("pic", "miui.focus.pic_$PIC_BANK")
                })
            })
            paramV2.put("param_island", paramIsland)

            val actionVerb = if (event.isCredit) "Nhận" else "Chi"
            paramV2.put("baseInfo", JSONObject().apply {
                put("type", 1)
                put("picInfo", JSONObject().apply {
                    put("type", 1)
                    put("pic", "miui.focus.pic_$PIC_BANK")
                })
                put("title", "${event.bankLabel} · $actionVerb ${event.compactAmount}")
                put("content", event.maskedSummary)
            })
            root.put("param_v2", paramV2)
            root.put("isShowNotification", false)

            val notification = FocusProtocolHelper.buildFocusNotification(
                context = context,
                title = "${event.bankLabel} · ${event.compactAmount}",
                content = event.maskedSummary,
                smallIconRes = R.drawable.ic_stat_dynamic_hyper,
                jsonParam = root.toString(),
                pics = mapOf(PIC_BANK to bmp, "hidden_pixel" to FocusProtocolHelper.HIDDEN_PIXEL_BITMAP),
                isOngoing = false,
                priority = NotificationCompat.PRIORITY_HIGH,
                contentIntent = contentIntent,
                largeIcon = bmp,
                notificationId = BANK_ISLAND_ID
            )

            IdleIslandManager.setBlockerStatic("bank", true)
            FocusProtocolHelper.postNotificationSafely(context, BANK_ISLAND_ID, notification)

            autoHideJob?.cancel()
            autoHideJob = scope.launch {
                delay(AUTO_HIDE_MS)
                hideBankIsland(context)
            }
        } catch (_: Throwable) {}
    }

    fun hideBankIsland(context: Context) {
        autoHideJob?.cancel()
        autoHideJob = null
        IdleIslandManager.setBlockerStatic("bank", false)
        com.ltm.dynamichyper.core.IslandProbe.cancelTrack(BANK_ISLAND_ID)
        com.ltm.dynamichyper.core.ShizukuEngine.clearPostedActiveId(BANK_ISLAND_ID)
        try {
            NotificationManagerCompat.from(context).cancel(BANK_ISLAND_ID)
        } catch (_: Throwable) {}
        IdleIslandManager.reassertStatic(force = true, delayMs = 150L)
    }

    private fun createBankBitmap(isCredit: Boolean, accentHex: String): Bitmap =
        Bitmap.createBitmap(96, 96, Bitmap.Config.ARGB_8888).apply {
            val c = Canvas(this)
            c.drawCircle(48f, 48f, 44f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor(accentHex) })
            val tp = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.WHITE
                textSize = 46f
                isFakeBoldText = true
                textAlign = Paint.Align.CENTER
            }
            c.drawText(if (isCredit) "₫+" else "₫-", 48f, 64f, tp)
        }
}
