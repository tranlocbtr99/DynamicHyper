package com.ltm.dynamichyper.feature.islands

import android.app.PendingIntent
import android.graphics.Bitmap
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.ConcurrentHashMap

/**
 * Kênh trạng thái hợp nhất lưu Đảo đang hoạt động có độ ưu tiên cao nhất trên nốt ruồi.
 * Giúp `IslandTapInterceptor` và `LiquidIslandExpandActivity` bung đúng khung cảnh hoạt ảnh toàn thẻ 60/120fps
 * cho mọi loại Đảo: Cuộc gọi, Tin nhắn/OTP, Âm nhạc, Sạc pin, Quay màn hình, Bluetooth, VPN, Chuông, Đảo Chờ.
 */
object LiquidIslandStateBus {

    enum class IslandKind(val priority: Int) {
        CALL(100),
        NAVIGATION(90),
        RIDE(88),
        NOTIFICATION(85),
        MEDIA(75),
        CHARGING(70),
        RECORDING(65),
        BLUETOOTH(60),
        VPN(55),
        RINGER(50),
        IDLE_WEATHER(20),
        IDLE_BATTERY(20),
        IDLE_RAM(20),
        IDLE_SYSTEM_PERF(20),
        IDLE_NETWORK(20),
        IDLE_CLOCK(20),
        IDLE_MINIMAL(10)
    }

    data class IslandSnapshot(
        val kind: IslandKind,
        val title: String = "",
        val subtitle: String = "",
        val badgeText: String = "",
        val accentHex: String = "#0A84FF",
        val packageName: String = "",
        val artwork: Bitmap? = null,
        val percent: Int = -1,
        val wattage: Double = 0.0,
        val etaText: String = "",
        val tierName: String = "",
        val isPlaying: Boolean = false,
        val otpCode: String? = null,
        val contentIntent: PendingIntent? = null,
        val primaryActionLabel: String? = null,
        val primaryActionIntent: PendingIntent? = null,
        val secondaryActionLabel: String? = null,
        val secondaryActionIntent: PendingIntent? = null,
        val onMediaPrev: (() -> Unit)? = null,
        val onMediaPlayPause: (() -> Unit)? = null,
        val onMediaNext: (() -> Unit)? = null,
        val timestampMs: Long = System.currentTimeMillis()
    )

    private val activeMap = ConcurrentHashMap<IslandKind, IslandSnapshot>()
    private val _current = MutableStateFlow<IslandSnapshot?>(null)
    val current: StateFlow<IslandSnapshot?> = _current.asStateFlow()

    @Volatile
    var isExpandCardOpen: Boolean = false

    fun publish(snapshot: IslandSnapshot) {
        // Khi đổi giữa các kiểu Đảo Chờ, xóa kiểu Đảo Chờ cũ để không lưu dư
        if (snapshot.kind.priority <= 20) {
            activeMap.keys.filter { it.priority <= 20 && it != snapshot.kind }.forEach { activeMap.remove(it) }
        }
        activeMap[snapshot.kind] = snapshot
        recompute()
    }

    fun clear(kind: IslandKind) {
        activeMap.remove(kind)
        recompute()
    }

    fun clearAllIdle() {
        activeMap.keys.filter { it.priority <= 20 }.forEach { activeMap.remove(it) }
        recompute()
    }

    fun currentSnapshot(): IslandSnapshot? = _current.value

    private fun recompute() {
        val top = activeMap.values.maxWithOrNull(
            compareBy<IslandSnapshot> { it.kind.priority }.thenBy { it.timestampMs }
        )
        _current.value = top
    }
}
