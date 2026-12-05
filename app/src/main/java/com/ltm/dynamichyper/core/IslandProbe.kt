package com.ltm.dynamichyper.core

import android.app.NotificationManager
import android.content.Context
import com.ltm.dynamichyper.feature.islands.BluetoothIslandManager
import com.ltm.dynamichyper.feature.islands.CallIslandManager
import com.ltm.dynamichyper.feature.islands.ChargingIslandManager
import com.ltm.dynamichyper.feature.islands.DebuggingIslandManager
import com.ltm.dynamichyper.feature.islands.IdleIslandManager
import com.ltm.dynamichyper.feature.islands.NavigationIslandManager
import com.ltm.dynamichyper.feature.islands.RingerIslandManager
import com.ltm.dynamichyper.feature.islands.ScreenRecordingIslandManager
import com.ltm.dynamichyper.feature.islands.VpnIslandManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap

/**
 * Bộ dò "đảo có sống sót không".
 *
 * Sau mỗi lần gửi thông báo Focus, đợi một lúc rồi hỏi NotificationManager xem thông báo đó còn không
 * và còn mang dữ liệu đảo (`miui.focus.param`) không. Mục đích: ghi lại bằng chứng khi HyperOS
 * (XMSF/AuthManager/SystemUI) âm thầm xóa đảo sau khi app đã gửi thành công.
 *
 * Giới hạn (quan trọng khi đọc kết quả):
 *  - ALIVE chỉ nghĩa là thông báo còn tồn tại kèm dữ liệu đảo ở phía hệ thống. KHÔNG đảm bảo đảo đã được vẽ.
 *  - GONE / STRIPPED là bằng chứng trực tiếp rằng hệ thống đã loại bỏ thông báo hoặc phần đảo.
 *  - Không thể biết lý do hệ thống xóa; phần "nghi do..." trong log chỉ là suy đoán.
 */
object IslandProbe {

    private const val TAG = "DynamicHyper:Probe"
    private const val FOCUS_EXTRA = "miui.focus.param"
    private const val CHECK_EARLY_MS = 1_500L
    private const val CHECK_FINAL_MS = 5_000L

    enum class State { ALIVE, STRIPPED, GONE }

    data class Stats(
        val alive: Int = 0,
        val stripped: Int = 0,
        val gone: Int = 0,
        val superseded: Int = 0
    ) {
        val resolved: Int get() = alive + stripped + gone
        val probed: Int get() = resolved + superseded
        val lost: Int get() = stripped + gone

        fun summary(): String =
            "$alive còn tồn tại • $stripped mất dữ liệu đảo • $gone bị xóa • $superseded bị thay thế (tổng $probed lần dò, phân giải được $resolved)"
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val jobs = ConcurrentHashMap<Int, Job>()
    private val lastState = ConcurrentHashMap<Int, State>()
    private val intentionallyCancelledAt = ConcurrentHashMap<Int, Long>()

    private val _stats = MutableStateFlow(Stats())
    val stats: StateFlow<Stats> = _stats.asStateFlow()

    /**
     * Gọi trước khi chính ứng dụng chủ động `cancel(id)` (ví dụ: ẩn Đảo chờ để nhường chỗ cho tin nhắn,
     * thu gọn Đảo sạc sau 6s, hoặc người dùng nhấn mở Đảo) để IslandProbe không đếm nhầm là "bị hệ thống xóa".
     */
    fun cancelTrack(id: Int) {
        intentionallyCancelledAt[id] = System.currentTimeMillis()
        jobs.remove(id)?.cancel()
    }

    fun labelFor(id: Int): String = when (id) {
        IdleIslandManager.IDLE_ISLAND_ID -> "đảo chờ"
        FocusProtocolHelper.TEST_ISLAND_ID -> "đảo test"
        CallIslandManager.CALL_ISLAND_ID -> "cuộc gọi/quay màn hình"
        ChargingIslandManager.CHARGING_NOTIFICATION_ID -> "sạc pin"
        RingerIslandManager.RINGER_NOTIFICATION_ID -> "chế độ âm thanh"
        BluetoothIslandManager.BLUETOOTH_NOTIFICATION_ID -> "tai nghe bluetooth"
        VpnIslandManager.VPN_NOTIFICATION_ID -> "VPN"
        NavigationIslandManager.NAV_ISLAND_ID -> "dẫn đường"
        DebuggingIslandManager.DEBUGGING_ISLAND_ID -> "gỡ lỗi"
        else -> "thông báo ứng dụng"
    }

    /**
     * Gọi ngay sau khi `notify()`. [path] mô tả đường gửi đã dùng để log gắn nguyên nhân khả dĩ.
     * Chỉ phép dò mới nhất của mỗi id được tính; phép dò cũ bị thay thế.
     */
    fun track(context: Context, id: Int, path: String) {
        intentionallyCancelledAt.remove(id)
        val app = context.applicationContext
        jobs.put(id, scope.launch {
            val label = labelFor(id)
            try {
                delay(CHECK_EARLY_MS)
                if (intentionallyCancelledAt.containsKey(id)) return@launch
                val early = inspect(app, id) ?: return@launch
                if (early != State.ALIVE) {
                    report(app, id, label, early, CHECK_EARLY_MS, path)
                    return@launch
                }
                delay(CHECK_FINAL_MS - CHECK_EARLY_MS)
                if (intentionallyCancelledAt.containsKey(id)) return@launch
                val final = inspect(app, id) ?: return@launch
                report(app, id, label, final, CHECK_FINAL_MS, path)
            } catch (_: kotlinx.coroutines.CancellationException) {
                if (!intentionallyCancelledAt.containsKey(id)) {
                    _stats.update { it.copy(superseded = it.superseded + 1) }
                }
            }
        })?.cancel()
    }

    private fun inspect(context: Context, id: Int): State? = try {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val sbn = nm.activeNotifications.firstOrNull { it.id == id }
        when {
            sbn == null -> State.GONE
            sbn.notification.extras?.containsKey(FOCUS_EXTRA) == true -> State.ALIVE
            else -> State.STRIPPED
        }
    } catch (e: Throwable) {
        AppLogger.w(TAG, "Không đọc được danh sách thông báo đang hoạt động: ${e.message}")
        null
    }

    private fun report(context: Context, id: Int, label: String, state: State, afterMs: Long, path: String) {
        // Nếu thông báo vừa được chính ứng dụng chủ động hủy hoặc Đảo chờ đang tạm nhường chỗ cho blocker thì bỏ qua 100%
        val cancelledAt = intentionallyCancelledAt[id]
        if (cancelledAt != null && System.currentTimeMillis() - cancelledAt < 10_000L) {
            return
        }
        if (id == IdleIslandManager.IDLE_ISLAND_ID && state == State.GONE && IdleIslandManager.shouldSuppressIdle()) {
            return
        }
        val previous = lastState.put(id, state)
        val secs = String.format("%.1fs", afterMs / 1000f)
        _stats.update {
            when (state) {
                State.ALIVE -> it.copy(alive = it.alive + 1)
                State.STRIPPED -> it.copy(stripped = it.stripped + 1)
                State.GONE -> it.copy(gone = it.gone + 1)
            }
        }
        when (state) {
            State.ALIVE -> {
                val msg = "[$label] id=$id sau $secs: thông báo còn tồn tại kèm dữ liệu đảo " +
                    "(chưa chắc đã được vẽ) • đường gửi: $path"
                if (previous == null || previous != State.ALIVE) AppLogger.i(TAG, msg) else AppLogger.d(TAG, msg)
            }
            State.STRIPPED, State.GONE -> {
                val statusDesc = if (state == State.STRIPPED) {
                    "thông báo còn nhưng MẤT dữ liệu đảo ($FOCUS_EXTRA bị gỡ)"
                } else {
                    "thông báo BỊ XÓA khỏi danh sách đang hoạt động"
                }
                AppLogger.w(
                    TAG,
                    "[$label] id=$id sau $secs: $statusDesc • đường gửi: $path. ${suspectedCause(path)}"
                )
                // Tự động khóa lại XMSF và khôi phục Đảo Chờ có circuit-breaker (tối đa 3 lần/2 phút, cooldown 15s)
                if (canRunAutoHeal()) {
                    if (ShizukuEngine.hasShizukuPermission() && RomDiagnostics.isXmsfInstalled(context)) {
                        AppLogger.i(TAG, "Phát hiện Đảo bị xóa -> Tự động tái khóa cứng & force-stop XMSF ngay lập tức...")
                        ShizukuEngine.applyXmsfBypass(context)
                    }
                    if (id == IdleIslandManager.IDLE_ISLAND_ID && !IdleIslandManager.shouldSuppressIdle()) {
                        IdleIslandManager.reassertStatic(force = true, delayMs = 300L)
                    }
                } else {
                    AppLogger.d(TAG, "Bỏ qua auto-heal cho id=$id do đang trong thời gian chờ chống lặp (circuit-breaker)")
                }
            }
        }
    }

    @Volatile
    private var lastAutoHealMs: Long = 0L
    @Volatile
    private var autoHealCountInWindow: Int = 0
    @Volatile
    private var autoHealWindowStartMs: Long = 0L
    private const val AUTO_HEAL_COOLDOWN_MS = 15_000L
    private const val AUTO_HEAL_WINDOW_MS = 120_000L
    private const val AUTO_HEAL_MAX_IN_WINDOW = 3

    private fun canRunAutoHeal(): Boolean {
        val now = System.currentTimeMillis()
        if (now - autoHealWindowStartMs > AUTO_HEAL_WINDOW_MS) {
            autoHealWindowStartMs = now
            autoHealCountInWindow = 0
        }
        if (autoHealCountInWindow >= AUTO_HEAL_MAX_IN_WINDOW) return false
        if (now - lastAutoHealMs < AUTO_HEAL_COOLDOWN_MS) return false
        lastAutoHealMs = now
        autoHealCountInWindow++
        return true
    }

    private fun suspectedCause(path: String): String = when {
        path.startsWith("direct") ->
            "Nghi do XMSF/AuthManager trên China ROM khi mạng XMSF không được cách ly (đường gửi trực tiếp). Đây là suy đoán, chưa được xác nhận."
        path.contains("FAILED") ->
            "Cách ly XMSF đã thất bại nên đảo có thể bị XMSF xóa. Xem dòng cảnh báo cách ly ngay trước đó."
        else ->
            "Đã cách ly XMSF nhưng đảo vẫn bị loại: nguyên nhân khác (cổng quyền, protocol, nội dung đảo). Cần thêm dữ liệu."
    }
}
