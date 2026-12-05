package com.ltm.dynamichyper.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.service.notification.NotificationListenerService
import android.util.Log
import androidx.core.app.NotificationCompat
import com.ltm.dynamichyper.MainActivity
import com.ltm.dynamichyper.R
import com.ltm.dynamichyper.core.AppLogger
import com.ltm.dynamichyper.core.FocusProtocolHelper
import com.ltm.dynamichyper.core.NotificationFixEngine
import com.ltm.dynamichyper.data.PreferencesManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.Job

/**
 * KeepAliveService – Dịch vụ foreground (specialUse) giữ NotificationListenerService và
 * Đảo Chờ hoạt động liên tục trên HyperOS 4.
 * Yêu cầu : targetSdk 37, permission FOREGROUND_SERVICE_SPECIAL_USE và property special-use.
 */
class KeepAliveService : Service() {
    private val TAG = "DynamicHyper:KeepAlive"
    private val NOTIFICATION_ID = 1001
    private var rebindJob: Job? = null
    private var heartbeatJob: Job? = null

    override fun onCreate() {
        super.onCreate()
        Log.d(TAG, "onCreate")
        createKeepAliveChannel()
        AppLogger.d(TAG, "KeepAliveService khởi tạo")
    }

    private fun createKeepAliveChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            try { manager.deleteNotificationChannel("dynamic_hyper_keep_alive_channel") } catch (_: Throwable) {}
            val channel = NotificationChannel(
                KEEP_ALIVE_CHANNEL_ID,
                "Dịch vụ duy trì nền",
                NotificationManager.IMPORTANCE_MIN
            ).apply {
                setShowBadge(false)
                setSound(null, null)
                enableVibration(false)
                description = "Duy trì kết nối lắng nghe thông báo nền"
            }
            manager.createNotificationChannel(channel)
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val action = intent?.action
        if (ACTION_STOP == action) {
            stopForeground(STOP_FOREGROUND_REMOVE)
            foregroundStarted = false
            stopSelf()
            AppLogger.i(TAG, "KeepAliveService dừng theo yêu cầu")
            return START_NOT_STICKY
        }

        startForegroundCompat()
        com.ltm.dynamichyper.core.ListenerWatchdog.ensureStarted(applicationContext)
        rebindListener()
        schedulePeriodicRebind()
        scheduleOptionalHeartbeat()
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        super.onDestroy()
        rebindJob?.cancel()
        heartbeatJob?.cancel()
        foregroundStarted = false
        Log.d(TAG, "onDestroy")
        AppLogger.i(TAG, "KeepAliveService bị hủy")
    }

    private var foregroundStarted = false

    private fun startForegroundCompat() {
        if (foregroundStarted) return
        createKeepAliveChannel()
        val notification = buildNotification()
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
            foregroundStarted = true
        } catch (e: Throwable) {
            AppLogger.e(TAG, "Lỗi khi gọi startForeground trong KeepAliveService: ${e.message}", e)
        }
    }

    private fun buildNotification(): Notification {
        val contentIntent = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        return NotificationCompat.Builder(this, KEEP_ALIVE_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_dynamic_hyper)
            .setContentTitle("Dịch vụ nền đang hoạt động")
            .setContentText("Giữ kết nối lắng nghe thông báo 24/7")
            .setContentIntent(contentIntent)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setGroup("dh_keep_alive_1001")
            .setPriority(NotificationCompat.PRIORITY_MIN)
            .setVisibility(NotificationCompat.VISIBILITY_SECRET)
            .build()
    }

    private fun isKeepAliveNotificationPresent(): Boolean {
        return try {
            val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            manager.activeNotifications.any { it.id == NOTIFICATION_ID && it.packageName == packageName }
        } catch (_: Throwable) {
            // Nếu không đọc được trạng thái, coi như còn để tránh đăng lại liên tục.
            true
        }
    }

    private fun rebindListener() {
        try {
            NotificationListenerService.requestRebind(
                ComponentName(this, DynamicNotificationService::class.java)
            )
        } catch (e: Exception) {
            Log.e(TAG, "requestRebind failed: ${e.message}")
        }
    }

    private fun schedulePeriodicRebind() {
        if (rebindJob?.isActive == true) return
        rebindJob = CoroutineScope(SupervisorJob() + Dispatchers.Default).launch {
            while (isActive) {
                delay(180 * 1000L) // 3 phút, chỉ kiểm tra khi màn hình sáng để tiết kiệm pin
                val pm = getSystemService(POWER_SERVICE) as? android.os.PowerManager
                if (pm != null && !pm.isInteractive) continue
                if (!com.ltm.dynamichyper.core.ListenerWatchdog.isListenerConnected) {
                    rebindListener()
                }
                // Nếu thẻ giữ nền bị người dùng/hệ thống gỡ khỏi Trung tâm thông báo,
                // đăng lại để foreground service không bị mất thông báo 24/7.
                if (!isKeepAliveNotificationPresent()) {
                    foregroundStarted = false
                    startForegroundCompat()
                }
                if (!com.ltm.dynamichyper.feature.islands.IdleIslandManager.shouldSuppressIdle()) {
                    val mgr = com.ltm.dynamichyper.feature.islands.IdleIslandManager.getInstance()
                    if (mgr != null && !mgr.isShowing) {
                        mgr.reassert(force = true, delayMs = 200L)
                    }
                }
            }
        }
    }

    /**
     * Gửi nhịp tim nhẹ cho Google Push (GCM/MCS) định kỳ 5 phút CHỈ KHI người dùng chủ động bật
     * công tắc "Giữ nhịp Push (Heartbeat)". Mặc định tắt để tối ưu pin tối đa.
     */
    private fun scheduleOptionalHeartbeat() {
        if (heartbeatJob?.isActive == true) return
        val prefs = PreferencesManager(applicationContext)
        heartbeatJob = CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            delay(30_000L)
            try {
                com.ltm.dynamichyper.core.OtaUpdateManager.checkAndNotifyBackgroundUpdate(applicationContext)
            } catch (_: Throwable) {}

            var tickCount = 0
            while (isActive) {
                delay(5 * 60 * 1000L)
                tickCount++
                val hasPro = com.ltm.dynamichyper.billing.LicenseManager.hasAccess(
                    com.ltm.dynamichyper.billing.ProFeature.NOTIFICATION_FIXER_ALL_APPS
                )
                val enabled = try {
                    prefs.isNotifFixHeartbeatEnabled.first()
                } catch (_: Throwable) {
                    false
                }
                if (enabled && hasPro) {
                    NotificationFixEngine.sendPushHeartbeat(applicationContext)
                }
                // Tự phục hồi định kỳ & kiểm tra OTA ngầm mỗi 6 giờ (72 chu kỳ x 5 phút)
                if (tickCount % 72 == 0) {
                    try {
                        NotificationFixEngine.applyAllSaved(applicationContext, prefs)
                        com.ltm.dynamichyper.core.OtaUpdateManager.checkAndNotifyBackgroundUpdate(applicationContext)
                    } catch (_: Throwable) {}
                }
            }
        }
    }

    companion object {
        const val ACTION_STOP = "com.ltm.dynamichyper.action.STOP_KEEP_ALIVE"
        const val KEEP_ALIVE_CHANNEL_ID = "dynamic_hyper_keep_alive_v2"
    }
}
