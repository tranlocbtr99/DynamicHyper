package com.ltm.dynamichyper.service

import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.service.notification.NotificationListenerService
import android.util.Log
import com.ltm.dynamichyper.core.NotificationFixEngine
import com.ltm.dynamichyper.core.ShizukuEngine
import com.ltm.dynamichyper.data.PreferencesManager
import com.ltm.dynamichyper.feature.islands.IdleIslandManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * KeepAliveReceiver - Tự động kích hoạt lại dịch vụ khi mở khóa hoặc cắm sạc
 */
class KeepAliveReceiver : BroadcastReceiver() {
    private val TAG = "DynamicHyper:KeepAlive"

    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        Log.d(TAG, "KeepAliveReceiver triggered: $action")

        val pendingResult = goAsync()
        val prefs = PreferencesManager(context.applicationContext)
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val isIdle = prefs.isIdleIslandEnabled.first()
                val width = prefs.idleIslandWidth.first()
                val style = prefs.idleIslandStyle.first()

                if (isIdle) {
                    // BOOT_COMPLETED/MY_PACKAGE_REPLACED: force=true để bypass XMSF lock check
                    // (user action: reboot/update). Các trường hợp khác (USER_PRESENT, POWER_CONNECTED)
                    // sẽ dùng force=false và chờ XMSF lock.
                    val isBootOrUpdate = action == Intent.ACTION_BOOT_COMPLETED ||
                        action == Intent.ACTION_MY_PACKAGE_REPLACED
                    IdleIslandManager.showIdleIsland(context.applicationContext, width, style, force = isBootOrUpdate)
                }

                val isBootOrUpdate = action == Intent.ACTION_BOOT_COMPLETED ||
                    action == Intent.ACTION_MY_PACKAGE_REPLACED
                if (isBootOrUpdate) {
                    // Luôn khởi động watchdog sau cập nhật/khởi động lại, kể cả khi người dùng
                    // không bật KeepAlive: đây là lúc listener dễ bị dead-binding nhất.
                    com.ltm.dynamichyper.core.ListenerWatchdog.ensureStarted(context.applicationContext)
                    val isPersistent = prefs.isPersistentMode.first()
                    val isHeartbeat = prefs.isNotifFixHeartbeatEnabled.first()
                    if (isPersistent || isHeartbeat) {
                        try {
                            val svcIntent = Intent(context.applicationContext, KeepAliveService::class.java)
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                                context.applicationContext.startForegroundService(svcIntent)
                            } else {
                                context.applicationContext.startService(svcIntent)
                            }
                        } catch (_: Throwable) {}
                    }
                    if (ShizukuEngine.hasShizukuPermission()) {
                        NotificationFixEngine.applyAllSaved(context.applicationContext, prefs)
                        val shouldBlock = prefs.isBlockFullscreenCall.first() &&
                            com.ltm.dynamichyper.billing.LicenseManager.hasAccess(
                                com.ltm.dynamichyper.billing.ProFeature.ADVANCED_ISLANDS
                            )
                        ShizukuEngine.blockAllFullScreenCalls(shouldBlock)
                    }
                }
            } catch (_: Throwable) {
            } finally {
                pendingResult.finish()
            }
        }

        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                NotificationListenerService.requestRebind(
                    ComponentName(context, DynamicNotificationService::class.java)
                )
            }
        } catch (e: Exception) {
            Log.e(TAG, "KeepAlive requestRebind failed: ${e.message}")
        }
    }
}
