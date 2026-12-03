package com.ltm.dynamichyper.feature.islands

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.hardware.camera2.CameraManager
import android.os.Handler
import android.os.Looper
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.ltm.dynamichyper.R
import com.ltm.dynamichyper.core.FocusProtocolHelper
import com.ltm.dynamichyper.data.PreferencesManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

/**
 * Đảo Đèn Pin (Flashlight Island):
 * Dùng CameraManager.TorchCallback (KHÔNG cần quyền Camera).
 * Khi bật đèn pin, hiển thị Đảo sáng trên nốt ruồi; chạm nút "Tắt đèn" để tắt ngay tức thì.
 * ID 8915.
 */
class TorchIslandManager(
    private val context: Context,
    private val scope: CoroutineScope,
    private val prefs: PreferencesManager
) {
    companion object {
        const val TORCH_ISLAND_ID = 8915
        const val ACTION_TOGGLE_TORCH_OFF = "com.ltm.dynamichyper.ACTION_TOGGLE_TORCH_OFF"
        private const val PIC_TORCH = "torch_icon"

        @Volatile
        private var activeCameraId: String? = null

        fun turnTorchOff(context: Context) {
            try {
                val cm = context.getSystemService(Context.CAMERA_SERVICE) as? CameraManager ?: return
                val id = activeCameraId ?: cm.cameraIdList.firstOrNull() ?: return
                cm.setTorchMode(id, false)
            } catch (_: Throwable) {}
        }
    }

    private val cameraManager = context.getSystemService(Context.CAMERA_SERVICE) as? CameraManager
    private var registered = false
    private var torchEnabledNow = false

    private val torchCallback = object : CameraManager.TorchCallback() {
        override fun onTorchModeChanged(cameraId: String, enabled: Boolean) {
            super.onTorchModeChanged(cameraId, enabled)
            activeCameraId = cameraId
            if (torchEnabledNow == enabled) return
            torchEnabledNow = enabled
            scope.launch {
                if (enabled && prefs.isTorchIslandEnabled.first()) {
                    showTorchIsland()
                } else {
                    hideTorchIsland()
                }
            }
        }
    }

    fun startListening() {
        if (registered || cameraManager == null) return
        try {
            cameraManager.registerTorchCallback(torchCallback, Handler(Looper.getMainLooper()))
            registered = true
        } catch (_: Throwable) {}
    }

    fun stopListening() {
        if (registered && cameraManager != null) {
            try {
                cameraManager.unregisterTorchCallback(torchCallback)
            } catch (_: Throwable) {}
            registered = false
        }
        hideTorchIsland()
    }

    private fun showTorchIsland() {
        try {
            val bmp = createTorchBitmap()
            val turnOffIntent = Intent(context, TorchToggleReceiver::class.java).apply {
                action = ACTION_TOGGLE_TORCH_OFF
            }
            val turnOffPi = PendingIntent.getBroadcast(
                context,
                TORCH_ISLAND_ID,
                turnOffIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

            val root = JSONObject()
            val paramV2 = JSONObject()
            paramV2.put("protocol", FocusProtocolHelper.getFocusProtocolVersion(context))
            paramV2.put("business", "torch")
            paramV2.put("updatable", true)
            paramV2.put("ticker", "Đèn pin đang bật")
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
            paramIsland.put("highlightColor", "#FFD60A")

            paramIsland.put("bigIslandArea", JSONObject().apply {
                put("imageTextInfoLeft", JSONObject().apply {
                    put("type", 1)
                    put("picInfo", JSONObject().apply {
                        put("type", 1)
                        put("pic", "miui.focus.pic_$PIC_TORCH")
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
                        put("title", "Đèn pin")
                        put("content", "")
                        put("showHighlightColor", true)
                    })
                })
            })
            paramIsland.put("smallIslandArea", JSONObject().apply {
                put("picInfo", JSONObject().apply {
                    put("type", 1)
                    put("pic", "miui.focus.pic_$PIC_TORCH")
                })
            })
            paramV2.put("param_island", paramIsland)
            paramV2.put("baseInfo", JSONObject().apply {
                put("type", 1)
                put("picInfo", JSONObject().apply {
                    put("type", 1)
                    put("pic", "miui.focus.pic_$PIC_TORCH")
                })
                put("title", "Đèn pin đang bật")
                put("content", "Chạm Tắt đèn để tắt nhanh")
            })
            paramV2.put("textButton", JSONArray().apply {
                put(JSONObject().apply {
                    put("type", 1)
                    put("action", "miui.focus.action_torch_off")
                    put("actionIntent", "miui.focus.action_torch_off")
                    put("actionIntentType", 1)
                    put("actionTitle", "Tắt đèn")
                })
            })
            root.put("param_v2", paramV2)
            root.put("isShowNotification", true)

            val notification = FocusProtocolHelper.buildFocusNotification(
                context = context,
                title = "Đèn pin đang bật",
                content = "Chạm Tắt đèn để tắt nhanh",
                smallIconRes = R.drawable.ic_stat_dynamic_hyper,
                jsonParam = root.toString(),
                pics = mapOf(PIC_TORCH to bmp, "hidden_pixel" to FocusProtocolHelper.HIDDEN_PIXEL_BITMAP),
                isOngoing = true,
                priority = NotificationCompat.PRIORITY_HIGH,
                contentIntent = turnOffPi,
                actionsMap = mapOf("miui.focus.action_torch_off" to turnOffPi),
                largeIcon = bmp,
                notificationId = TORCH_ISLAND_ID
            )

            IdleIslandManager.setBlockerStatic("torch", true)
            FocusProtocolHelper.postNotificationSafely(context, TORCH_ISLAND_ID, notification)
        } catch (_: Throwable) {}
    }

    fun hideTorchIsland() {
        IdleIslandManager.setBlockerStatic("torch", false)
        com.ltm.dynamichyper.core.IslandProbe.cancelTrack(TORCH_ISLAND_ID)
        com.ltm.dynamichyper.core.ShizukuEngine.clearPostedActiveId(TORCH_ISLAND_ID)
        try {
            NotificationManagerCompat.from(context).cancel(TORCH_ISLAND_ID)
        } catch (_: Throwable) {}
        IdleIslandManager.reassertStatic(force = true, delayMs = 150L)
    }

    private fun createTorchBitmap(): Bitmap = Bitmap.createBitmap(96, 96, Bitmap.Config.ARGB_8888).apply {
        val c = Canvas(this)
        c.drawCircle(48f, 48f, 44f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#FFD60A") })
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#111827")
            textSize = 42f
            textAlign = Paint.Align.CENTER
        }
        c.drawText("🔦", 48f, 62f, p)
    }
}

class TorchToggleReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action == TorchIslandManager.ACTION_TOGGLE_TORCH_OFF) {
            TorchIslandManager.turnTorchOff(context)
            IdleIslandManager.setBlockerStatic("torch", false)
            com.ltm.dynamichyper.core.IslandProbe.cancelTrack(TorchIslandManager.TORCH_ISLAND_ID)
            com.ltm.dynamichyper.core.ShizukuEngine.clearPostedActiveId(TorchIslandManager.TORCH_ISLAND_ID)
            try {
                NotificationManagerCompat.from(context).cancel(TorchIslandManager.TORCH_ISLAND_ID)
            } catch (_: Throwable) {}
            IdleIslandManager.reassertStatic(force = true, delayMs = 150L)
        }
    }
}
