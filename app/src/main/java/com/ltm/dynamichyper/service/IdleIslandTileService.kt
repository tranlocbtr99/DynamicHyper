package com.ltm.dynamichyper.service

import android.content.ComponentName
import android.content.Context
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import com.ltm.dynamichyper.data.PreferencesManager
import com.ltm.dynamichyper.feature.islands.IdleIslandManager
import com.ltm.dynamichyper.feature.islands.IdleIslandRenderer
import com.ltm.dynamichyper.feature.weather.WeatherManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * Quick Settings Tile ("Đảo Chờ") gắn trực tiếp vào Thanh công cụ / Trung tâm điều khiển HyperOS.
 * - Chạm 1 lần: Bật / Tắt nhanh Đảo Chờ 24/7 (không cần giữ thẻ thông báo trên thanh thông báo).
 * - Nhấn giữ: Mở giao diện DynamicHyper.
 */
class IdleIslandTileService : TileService() {

    private val tileScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    override fun onStartListening() {
        super.onStartListening()
        refreshTile()
    }

    override fun onClick() {
        super.onClick()
        tileScope.launch {
            val prefs = PreferencesManager(applicationContext)
            val currentlyEnabled = prefs.isIdleIslandEnabled.first()
            val nextEnabled = !currentlyEnabled
            val width = prefs.idleIslandWidth.first()
            val style = prefs.idleIslandStyle.first()

            prefs.setIdleIslandEnabled(nextEnabled)
            if (nextEnabled) {
                IdleIslandManager.showIdleIsland(applicationContext, width, style, force = true)
            } else {
                IdleIslandManager.hideIdleIsland(applicationContext)
            }
            refreshTile()
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        tileScope.cancel()
    }

    private fun refreshTile() {
        val tile = qsTile ?: return
        tileScope.launch {
            val prefs = PreferencesManager(applicationContext)
            val enabled = prefs.isIdleIslandEnabled.first()
            val style = prefs.idleIslandStyle.first()

            tile.label = "Đảo Chờ"
            tile.state = if (enabled) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                tile.subtitle = if (!enabled) {
                    "Đang tắt"
                } else {
                    when (style) {
                        "weather" -> "Thời tiết • ${WeatherManager.currentData.temp}°C"
                        "battery_temp" -> "Pin • ${IdleIslandRenderer.getBatteryTemperature(applicationContext)}°C"
                        "ram_usage" -> "RAM • ${IdleIslandRenderer.getUsedRamGb(applicationContext)}G"
                        "green_dot" -> "Chấm xanh"
                        else -> "Đen tối giản"
                    }
                }
            }
            tile.updateTile()
        }
    }

    companion object {
        fun requestTileUpdate(context: Context) {
            try {
                requestListeningState(
                    context.applicationContext,
                    ComponentName(context.applicationContext, IdleIslandTileService::class.java)
                )
            } catch (_: Throwable) {}
        }
    }
}
