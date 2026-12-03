package com.ltm.dynamichyper.feature.islands

import android.app.Notification
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.service.notification.StatusBarNotification
import android.util.Log
import androidx.core.app.NotificationManagerCompat
import com.ltm.dynamichyper.R
import com.ltm.dynamichyper.core.FocusProtocolHelper

/**
 * Quản lý Đảo Quay Màn Hình cho Xiaomi HyperOS (com.miui.screenrecorder)
 */
object ScreenRecordingIslandManager {
    private const val TAG = "DynamicHyper:Record"
    const val RECORDING_NOTIFICATION_ID = 8886
    private const val PIC_RED_DOT = "screen_recording_dot"
    @Volatile
    private var recordingStartedAtMs: Long = 0L

    fun isScreenRecordingNotification(sbn: StatusBarNotification): Boolean {
        return sbn.packageName == "com.miui.screenrecorder" &&
                (sbn.notification.flags and Notification.FLAG_GROUP_SUMMARY) == 0 &&
                sbn.isOngoing
    }

    fun showRecordingIsland(context: Context, sbn: StatusBarNotification? = null) {
        try {
            val actionsMap = mutableMapOf<String, Any>()
            val stopAction = sbn?.notification?.actions?.firstOrNull { act ->
                val t = act.title?.toString()?.lowercase() ?: ""
                t.contains("dừng") || t.contains("stop") || t.contains("tắt")
            } ?: sbn?.notification?.actions?.firstOrNull()

            val textButtonsJson = if (stopAction?.actionIntent != null) {
                actionsMap["miui.focus.action_stop_rec"] = stopAction
                """
                ,"textButton": [{
                  "type": 1,
                  "actionTitle": "Dừng quay",
                  "action": "miui.focus.action_stop_rec",
                  "actionIntent": "miui.focus.action_stop_rec",
                  "actionIntentType": 1,
                  "actionTitleColor": "#FF453A"
                }]
                """.trimIndent()
            } else ""

            val jsonParam = """
            {
              "param_v2": {
                "protocol": 1,
                "business": "taxi",
                "updatable": true,
                "ticker": "Đang quay màn hình",
                "timeout": 86400000,
                "enableFloat": false,
                "isShowNotification": false,
                "islandFirstFloat": false,
                "reopen": true,
                "param_island": {
                  "islandProperty": 1,
                  "islandPriority": 4,
                  "islandTimeout": 86400,
                  "islandOrder": false,
                  "dismissIsland": false,
                  "maxSize": false,
                  "needCloseAnimation": true,
                  "highlightColor": "#FF3B30",
                  "bigIslandArea": {
                    "imageTextInfoLeft": {
                      "type": 1,
                      "picInfo": {
                        "type": 1,
                        "pic": "miui.focus.pic_$PIC_RED_DOT"
                      },
                      "textInfo": {
                        "title": "",
                        "content": "",
                        "showHighlightColor": false
                      }
                    },
                    "imageTextInfoRight": {
                      "type": 1,
                      "picInfo": {
                        "type": 1,
                        "pic": "miui.focus.pic_hidden_pixel"
                      },
                      "textInfo": {
                        "title": "REC",
                        "content": "",
                        "showHighlightColor": true
                      }
                    }
                  },
                  "smallIslandArea": {
                    "picInfo": {
                      "type": 1,
                      "pic": "miui.focus.pic_$PIC_RED_DOT"
                    }
                  }
                },
                "baseInfo": {
                  "type": 1,
                  "picInfo": {
                    "type": 1,
                    "pic": "miui.focus.pic_$PIC_RED_DOT"
                  },
                  "title": "Đang quay màn hình",
                  "content": "Chạm để dừng hoặc xem trình quay"
                },
                "iconTextInfo": {
                  "title": "Đang quay màn hình",
                  "content": "Chạm để dừng hoặc xem trình quay"
                }
                $textButtonsJson
              },
              "isShowNotification": true
            }
            """.trimIndent()

            val redDotBmp = Bitmap.createBitmap(96, 96, Bitmap.Config.ARGB_8888).apply {
                val canvas = Canvas(this)
                val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = Color.parseColor("#FF3B30")
                }
                canvas.drawCircle(48f, 48f, 40f, paint)
            }

            val pics = mapOf(
                PIC_RED_DOT to redDotBmp,
                "hidden_pixel" to FocusProtocolHelper.HIDDEN_PIXEL_BITMAP
            )

            val notification = FocusProtocolHelper.buildFocusNotification(
                context = context,
                title = "Đang quay màn hình",
                content = "Chạm để dừng hoặc xem trình quay",
                smallIconRes = R.drawable.ic_stat_dynamic_hyper,
                jsonParam = jsonParam,
                pics = pics,
                isOngoing = true,
                contentIntent = sbn?.notification?.contentIntent,
                actionsMap = actionsMap,
                largeIcon = redDotBmp,
                notificationId = RECORDING_NOTIFICATION_ID
            )

            if (recordingStartedAtMs == 0L) {
                recordingStartedAtMs = System.currentTimeMillis()
            }
            IdleIslandManager.setBlockerStatic("record", true)
            LiquidIslandStateBus.publish(
                LiquidIslandStateBus.IslandSnapshot(
                    kind = LiquidIslandStateBus.IslandKind.RECORDING,
                    title = "Đang quay màn hình",
                    subtitle = "Hệ thống đang ghi hình trực tiếp",
                    badgeText = "REC",
                    accentHex = "#FF3B30",
                    contentIntent = sbn?.notification?.contentIntent,
                    primaryActionLabel = if (stopAction?.actionIntent != null) "Dừng quay" else "Mở trình quay",
                    primaryActionIntent = stopAction?.actionIntent ?: sbn?.notification?.contentIntent,
                    timestampMs = recordingStartedAtMs
                )
            )
            IslandTapInterceptor.sync(context)
            com.ltm.dynamichyper.core.FocusProtocolHelper.postNotificationSafely(context, RECORDING_NOTIFICATION_ID, notification)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to show recording island: ${e.message}")
        }
    }

    fun hideRecordingIsland(context: Context) {
        recordingStartedAtMs = 0L
        com.ltm.dynamichyper.core.IslandProbe.cancelTrack(RECORDING_NOTIFICATION_ID)
        com.ltm.dynamichyper.core.ShizukuEngine.clearPostedActiveId(RECORDING_NOTIFICATION_ID)
        try {
            NotificationManagerCompat.from(context).cancel(RECORDING_NOTIFICATION_ID)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to hide recording island: ${e.message}")
        }
        LiquidIslandStateBus.clear(LiquidIslandStateBus.IslandKind.RECORDING)
        IdleIslandManager.setBlockerStatic("record", false)
        IslandTapInterceptor.sync(context)
    }
}
