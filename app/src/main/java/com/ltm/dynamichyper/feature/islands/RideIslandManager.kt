package com.ltm.dynamichyper.feature.islands

import android.app.PendingIntent
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.drawable.BitmapDrawable
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.ltm.dynamichyper.R
import com.ltm.dynamichyper.core.AppLogger
import com.ltm.dynamichyper.core.FocusProtocolHelper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONObject

/**
 * Đảo Đặt Xe & Giao Đồ Ăn (Grab, Be, Xanh SM, ShopeeFood, Ahamove, TADA, Gojek, Lalamove).
 * ID 8920 (tách biệt hoàn toàn khỏi 8886 ScreenRec, 8887 Navigation, 9999 Idle).
 */
object RideIslandManager {

    const val RIDE_ISLAND_ID = 8920
    private const val PIC_RIDE_BRAND = "ride_brand_pic"
    private const val TAG = "DynamicHyper:Ride"
    private const val AUTO_HIDE_COMPLETED_MS = 8_000L
    private const val STALE_TIMEOUT_MS = 18 * 60_000L

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var autoHideJob: Job? = null

    fun showRideIsland(
        context: Context,
        state: RideTrackerParser.RideState,
        packageName: String,
        contentIntent: PendingIntent? = null
    ) {
        try {
            val brandBmp = loadBrandBitmap(context, packageName, state.brand)
            val root = JSONObject()
            val paramV2 = JSONObject()
            val protocolVer = FocusProtocolHelper.getFocusProtocolVersion(context)
            paramV2.put("protocol", protocolVer)
            paramV2.put("business", "taxi")
            paramV2.put("updatable", true)
            paramV2.put("ticker", "${state.statusTitle}: ${state.detailText}")
            paramV2.put("timeout", 86400000)
            paramV2.put("enableFloat", state.phase == RideTrackerParser.RidePhase.ARRIVED || state.phase == RideTrackerParser.RidePhase.COMPLETED)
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
            paramIsland.put("highlightColor", state.brand.accentHex)

            val bigIslandArea = JSONObject()
            bigIslandArea.put("imageTextInfoLeft", JSONObject().apply {
                put("type", 1)
                put("picInfo", JSONObject().apply {
                    put("type", 1)
                    put("pic", "miui.focus.pic_$PIC_RIDE_BRAND")
                })
                put("textInfo", JSONObject().apply {
                    put("title", "")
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
                    put("title", state.compactPill)
                    put("content", "")
                    put("showHighlightColor", true)
                })
            })
            paramIsland.put("bigIslandArea", bigIslandArea)
            paramIsland.put("smallIslandArea", JSONObject().apply {
                put("picInfo", JSONObject().apply {
                    put("type", 1)
                    put("pic", "miui.focus.pic_$PIC_RIDE_BRAND")
                })
            })
            paramV2.put("param_island", paramIsland)

            paramV2.put("baseInfo", JSONObject().apply {
                put("type", 1)
                put("picInfo", JSONObject().apply {
                    put("type", 1)
                    put("pic", "miui.focus.pic_$PIC_RIDE_BRAND")
                })
                put("title", state.statusTitle)
                put("content", state.detailText)
            })
            paramV2.put("progressInfo", JSONObject().apply {
                put("progress", state.progress)
                put("colorProgress", state.brand.accentHex)
                put("colorProgressEnd", state.brand.accentHex)
            })
            root.put("param_v2", paramV2)
            root.put("isShowNotification", false)

            val pics = mapOf(
                PIC_RIDE_BRAND to brandBmp,
                "hidden_pixel" to FocusProtocolHelper.HIDDEN_PIXEL_BITMAP
            )

            LiquidIslandStateBus.publish(
                LiquidIslandStateBus.IslandSnapshot(
                    kind = LiquidIslandStateBus.IslandKind.RIDE,
                    title = state.statusTitle,
                    subtitle = state.detailText,
                    badgeText = state.compactPill,
                    etaText = state.plate.ifBlank { state.phase.label },
                    tierName = state.brand.displayName,
                    percent = state.progress,
                    accentHex = state.brand.accentHex,
                    packageName = packageName,
                    artwork = brandBmp,
                    contentIntent = contentIntent
                )
            )

            val notification = FocusProtocolHelper.buildFocusNotification(
                context = context,
                title = state.statusTitle,
                content = state.detailText,
                smallIconRes = R.drawable.ic_stat_dynamic_hyper,
                jsonParam = root.toString(),
                pics = pics,
                isOngoing = state.phase != RideTrackerParser.RidePhase.COMPLETED,
                priority = NotificationCompat.PRIORITY_HIGH,
                contentIntent = contentIntent,
                largeIcon = brandBmp,
                notificationId = RIDE_ISLAND_ID
            )

            IdleIslandManager.setBlockerStatic("ride", true)
            FocusProtocolHelper.postNotificationSafely(context, RIDE_ISLAND_ID, notification)
            AppLogger.d(TAG, "Đảo Đặt Xe: ${state.statusTitle} (${state.compactPill}, ${state.progress}%)")

            autoHideJob?.cancel()
            val delayMs = if (state.phase == RideTrackerParser.RidePhase.COMPLETED) AUTO_HIDE_COMPLETED_MS else STALE_TIMEOUT_MS
            autoHideJob = scope.launch {
                delay(delayMs)
                hideRideIsland(context)
            }
        } catch (e: Throwable) {
            AppLogger.e(TAG, "Lỗi hiển thị Đảo Đặt Xe: ${e.message}")
        }
    }

    fun hideRideIsland(context: Context) {
        autoHideJob?.cancel()
        autoHideJob = null
        IdleIslandManager.setBlockerStatic("ride", false)
        LiquidIslandStateBus.clear(LiquidIslandStateBus.IslandKind.RIDE)
        com.ltm.dynamichyper.core.IslandProbe.cancelTrack(RIDE_ISLAND_ID)
        com.ltm.dynamichyper.core.ShizukuEngine.clearPostedActiveId(RIDE_ISLAND_ID)
        try {
            NotificationManagerCompat.from(context).cancel(RIDE_ISLAND_ID)
        } catch (_: Throwable) {}
        IdleIslandManager.reassertStatic(force = true, delayMs = 150L)
    }

    private fun loadBrandBitmap(context: Context, pkg: String, brand: RideTrackerParser.RideBrand): Bitmap {
        try {
            val d = context.packageManager.getApplicationIcon(pkg)
            if (d is BitmapDrawable && d.bitmap != null) {
                return Bitmap.createBitmap(96, 96, Bitmap.Config.ARGB_8888).apply {
                    val c = Canvas(this)
                    c.drawCircle(48f, 48f, 44f, Paint(Paint.ANTI_ALIAS_FLAG).apply {
                        color = Color.parseColor(brand.accentHex)
                    })
                    c.drawBitmap(d.bitmap, null, RectF(14f, 14f, 82f, 82f), Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG))
                }
            }
        } catch (_: PackageManager.NameNotFoundException) {
        } catch (_: Throwable) {}

        return Bitmap.createBitmap(96, 96, Bitmap.Config.ARGB_8888).apply {
            val c = Canvas(this)
            c.drawCircle(48f, 48f, 44f, Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.parseColor(brand.accentHex)
            })
            val tp = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.WHITE
                textSize = 42f
                isFakeBoldText = true
                textAlign = Paint.Align.CENTER
            }
            c.drawText(brand.displayName.take(1).uppercase(), 48f, 62f, tp)
        }
    }
}
