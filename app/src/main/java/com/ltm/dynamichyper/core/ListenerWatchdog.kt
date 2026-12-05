package com.ltm.dynamichyper.core

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import android.service.notification.NotificationListenerService
import androidx.core.app.NotificationCompat
import com.ltm.dynamichyper.R
import com.ltm.dynamichyper.service.DynamicNotificationService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Giám sát trạng thái hoạt động của NotificationListenerService (DynamicNotificationService).
 *
 * Vì sao phải chạy cả khi listener CHƯA kết nối: trên HyperOS, sau khi cài đè APK, hệ thống có thể
 * giữ nguyên quyền trong `enabled_notification_listeners` nhưng không bind lại service. Khi đó
 * watchdog cũ chỉ được start bên trong `onListenerConnected()` nên không bao giờ chạy để tự chữa.
 *
 * Thứ tự chữa (an toàn, có kiểm chứng):
 *  1. requestRebind() chuẩn Android.
 *  2. Nếu vẫn chết và có Shizuku: disallow_listener + allow_listener (đúng thao tác bật/tắt quyền
 *     của người dùng, nhưng tự động). Sau đó kiểm tra lại quyền, cấp lại nếu bị mất.
 *  3. Chỉ khi KHÔNG có Shizuku mới toggle component PackageManager (fallback cuối).
 */
object ListenerWatchdog {
    private const val TAG = "DynamicHyper:Watchdog"
    private const val FIRST_CHECK_MS = 3_000L
    private const val BASE_INTERVAL_MS = 30_000L
    private const val MAX_INTERVAL_MS = 180_000L
    private const val HEAL_COOLDOWN_MS = 5 * 60_000L
    private const val VERIFY_DELAY_MS = 3_000L
    private const val ALERT_CHANNEL_ID = "dh_listener_alert"
    private const val ALERT_ID = 1002

    private var watchdogJob: Job? = null
    private var appScope: CoroutineScope? = null

    @Volatile
    var isListenerConnected: Boolean = false

    @Volatile
    private var lastHealAt: Long = 0L

    @Volatile
    private var healAttempts: Int = 0

    @Volatile
    private var lastHealResult: String = "chưa cần"

    private val healing = AtomicBoolean(false)

    /**
     * Entry point dùng được ở mọi nơi (Application/Activity/Service/Receiver) mà không cần truyền scope.
     */
    fun ensureStarted(context: Context) {
        val app = context.applicationContext
        val scope = appScope ?: CoroutineScope(SupervisorJob() + Dispatchers.IO).also { appScope = it }
        start(app, scope)
    }

    fun start(context: Context, scope: CoroutineScope) {
        if (watchdogJob?.isActive == true) return

        watchdogJob = scope.launch(Dispatchers.IO) {
            AppLogger.i(TAG, "Watchdog giám sát dịch vụ thông báo đã khởi chạy (kiểm tra đầu sau ${FIRST_CHECK_MS}ms)")
            var consecutiveFailures = 0
            var firstTick = true
            while (isActive) {
                val interval = if (firstTick) {
                    FIRST_CHECK_MS
                } else {
                    (BASE_INTERVAL_MS * (1L shl consecutiveFailures.coerceAtMost(3)))
                        .coerceAtMost(MAX_INTERVAL_MS)
                }
                firstTick = false
                delay(interval)

                if (isListenerConnected) {
                    consecutiveFailures = 0
                    continue
                }
                val pm = context.getSystemService(Context.POWER_SERVICE) as? android.os.PowerManager
                if (pm != null && !pm.isInteractive) continue

                if (checkAndHeal(context)) consecutiveFailures++ else consecutiveFailures = 0
            }
        }
    }

    fun stop() {
        watchdogJob?.cancel()
        watchdogJob = null
    }

    fun snapshot(): String {
        val cooldownLeftMs = (HEAL_COOLDOWN_MS - (System.currentTimeMillis() - lastHealAt)).coerceAtLeast(0L)
        return "connected=$isListenerConnected • heal=$healAttempts • gần nhất=$lastHealResult • cooldown=${cooldownLeftMs / 1000}s"
    }

    /**
     * Chạy phục hồi ngay (bỏ qua cooldown), dùng cho nút "Sửa kết nối thông báo" trong chẩn đoán.
     */
    suspend fun healNow(context: Context): String {
        val app = context.applicationContext
        if (isListenerConnected) return "Listener đã kết nối sẵn"
        if (!PermissionHelper.isNotificationAccessGranted(app)) {
            lastHealResult = "thiếu Notification Access"
            return "Thiếu quyền truy cập thông báo"
        }
        lastHealAt = 0L // bỏ qua cooldown cho lần bấm thủ công
        kotlinx.coroutines.withContext(Dispatchers.IO) {
            checkAndHeal(app)
        }
        return snapshot()
    }

    private suspend fun checkAndHeal(context: Context): Boolean {
        if (!PermissionHelper.isNotificationAccessGranted(context)) {
            lastHealResult = "thiếu Notification Access"
            return false
        }
        if (isListenerConnected) return false

        val now = System.currentTimeMillis()
        if (now - lastHealAt < HEAL_COOLDOWN_MS) return false
        if (!healing.compareAndSet(false, true)) return false

        lastHealAt = now
        healAttempts++
        try {
            AppLogger.w(
                TAG,
                "Listener mất kết nối dù quyền còn -> tự phục hồi (lần $healAttempts, shizuku=${ShizukuEngine.hasShizukuPermission()})"
            )
            val component = ComponentName(context, DynamicNotificationService::class.java)
            val cls = "${context.packageName}/${DynamicNotificationService::class.java.name}"

            // 1) Rebind chuẩn Android
            try {
                NotificationListenerService.requestRebind(component)
            } catch (e: Throwable) {
                AppLogger.w(TAG, "requestRebind gặp lỗi: ${e.message}")
            }
            if (awaitConnected(VERIFY_DELAY_MS)) {
                lastHealResult = "requestRebind OK"
                return true
            }

            if (ShizukuEngine.hasShizukuPermission()) {
                // 2) Ép unbind -> bind giống thao tác bật/tắt quyền của người dùng
                ShizukuEngine.execCommand("cmd notification disallow_listener $cls")
                ShizukuEngine.execCommand("cmd notification allow_listener $cls")
                if (awaitConnected(VERIFY_DELAY_MS)) {
                    lastHealResult = "toggle listener OK"
                    return true
                }
                // 3) Cứu quyền: đảm bảo allow_listener thành công trước khi kết thúc
                var granted = PermissionHelper.isNotificationAccessGranted(context)
                var retry = 0
                while (!granted && retry < 3) {
                    retry++
                    ShizukuEngine.execCommand("cmd notification allow_listener $cls")
                    delay(700)
                    granted = PermissionHelper.isNotificationAccessGranted(context)
                }
                if (!granted) {
                    AppLogger.e(TAG, "MẤT Notification Access sau khi toggle, đã thử cấp lại $retry lần")
                    lastHealResult = "MẤT QUYỀN sau toggle"
                    notifyAccessLost(context)
                    return true
                }
                if (awaitConnected(VERIFY_DELAY_MS)) {
                    lastHealResult = "toggle + cấp lại quyền OK"
                    return true
                }
            } else {
                // 4) Fallback cuối khi không có Shizuku
                try {
                    val pm = context.packageManager
                    pm.setComponentEnabledSetting(
                        component,
                        PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                        PackageManager.DONT_KILL_APP
                    )
                    pm.setComponentEnabledSetting(
                        component,
                        PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
                        PackageManager.DONT_KILL_APP
                    )
                    if (awaitConnected(VERIFY_DELAY_MS)) {
                        lastHealResult = "component toggle OK"
                        return true
                    }
                } catch (e: Throwable) {
                    AppLogger.e(TAG, "Không thể toggle component: ${e.message}")
                }
            }

            lastHealResult = "thất bại"
            return true
        } finally {
            healing.set(false)
        }
    }

    private suspend fun awaitConnected(timeoutMs: Long): Boolean {
        val end = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < end) {
            if (isListenerConnected) return true
            delay(250L)
        }
        return isListenerConnected
    }

    private fun notifyAccessLost(context: Context) {
        try {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                nm.createNotificationChannel(
                    NotificationChannel(
                        ALERT_CHANNEL_ID,
                        "Cảnh báo kết nối thông báo",
                        NotificationManager.IMPORTANCE_DEFAULT
                    )
                )
            }
            val contentIntent = PendingIntent.getActivity(
                context,
                0,
                Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS).apply {
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
                },
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
            val notification = NotificationCompat.Builder(context, ALERT_CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_stat_dynamic_hyper)
                .setContentTitle("Cần bật lại quyền truy cập thông báo")
                .setContentText("Dynamic Hyper đã mất quyền thông báo sau khi tự sửa kết nối. Chạm để bật lại.")
                .setContentIntent(contentIntent)
                .setAutoCancel(true)
                .setPriority(NotificationCompat.PRIORITY_DEFAULT)
                .build()
            nm.notify(ALERT_ID, notification)
        } catch (t: Throwable) {
            AppLogger.e(TAG, "Không thể báo mất quyền: ${t.message}")
        }
    }
}
