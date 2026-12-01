package com.ltm.dynamichyper.feature.islands

import android.content.Context
import android.graphics.*
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.ltm.dynamichyper.R
import com.ltm.dynamichyper.core.AppLogger
import com.ltm.dynamichyper.core.FocusProtocolHelper
import com.ltm.dynamichyper.core.IslandProbe
import com.ltm.dynamichyper.core.ShizukuEngine
import com.ltm.dynamichyper.data.PreferencesManager
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.json.JSONObject

/**
 * Đảo Hiệu Ứng Mở Khóa (Unlock Island — kiểu iPhone Face ID):
 * - Kích hoạt khi người dùng mở khóa màn hình thành công (`ACTION_USER_PRESENT`).
 * - Chạy 2 nhịp: ổ khóa đóng (`unlock_0`) -> ổ khóa mở + vòng sáng xanh lá `#30D158` (`unlock_1`, nhãn `"Đã mở"`).
 * - Tự động thu gọn sau 1.6s, gỡ blocker `"unlock"` và trả mượt về Đảo Chờ 24/7 mà không làm rác Trung tâm thông báo.
 */
class UnlockIslandManager(
    private val context: Context,
    private val scope: CoroutineScope,
    private val prefs: PreferencesManager
) {
    companion object {
        const val UNLOCK_NOTIFICATION_ID = 8894
        private const val TAG = "DynamicHyper_Unlock"
        private const val PIC_LOCKED = "unlock_0"
        private const val PIC_UNLOCKED = "unlock_1"
        private const val INITIAL_DELAY_MS = 320L
        private const val STEP2_DELAY_MS = 320L
        private const val AUTO_COLLAPSE_MS = 2000L
        private const val DEBOUNCE_MS = 1200L

        // Chỉ nhường cho các đảo khẩn cấp; KHÔNG để nhạc nền (media/native_media) chặn hiệu ứng mở khóa
        private val PRIORITY_BLOCKERS = setOf("call", "record", "nav")

        @Volatile
        private var instance: UnlockIslandManager? = null

        fun triggerTestUnlock(context: Context): Boolean {
            val mgr = instance
            return if (mgr != null) {
                mgr.triggerTestNow()
                true
            } else {
                false
            }
        }
    }

    @Volatile
    private var isEnabledCached: Boolean = true
    @Volatile
    private var wasScreenOff: Boolean = false
    @Volatile
    private var lastTriggerMs: Long = 0L
    private var animJob: Job? = null

    private val lockedBitmap: Bitmap by lazy { createLockBitmap(isUnlocked = false) }
    private val unlockedBitmap: Bitmap by lazy { createLockBitmap(isUnlocked = true) }

    init {
        instance = this
        scope.launch {
            prefs.isUnlockIslandEnabled.collect { enabled ->
                isEnabledCached = enabled
                if (!enabled) cancelIfActive()
            }
        }
    }

    fun triggerTestNow() {
        lastTriggerMs = System.currentTimeMillis()
        IdleIslandManager.setBlockerStatic("unlock", true)
        playUnlockSequence(skipInitialDelay = true)
    }

    fun onScreenOff() {
        wasScreenOff = true
        cancelIfActive()
    }

    fun onScreenOnIfUnlocked(): Boolean {
        if (!wasScreenOff) return false
        if (FocusProtocolHelper.isKeyguardLocked(context)) return false
        return onUserPresent()
    }

    /**
     * Gọi đồng bộ ngay khi nhận `ACTION_USER_PRESENT` TRƯỚC khi `IdleIslandManager` chạy,
     * để đặt blocker `"unlock"` ngay lập tức (tránh nháy đè giữa Đảo Mở Khóa và Đảo Chờ).
     */
    fun onUserPresent(): Boolean {
        if (!isEnabledCached) {
            AppLogger.d(TAG, "Bỏ qua Unlock Island: công tắc đang tắt")
            return false
        }
        val now = System.currentTimeMillis()
        if (now - lastTriggerMs < DEBOUNCE_MS) return false

        // Nhường tuyệt đối cho các đảo ưu tiên cao đang hoạt động
        val blockers = IdleIslandManager.getActiveBlockersSnapshot()
        val blocking = blockers.filter { it in PRIORITY_BLOCKERS }
        if (blocking.isNotEmpty()) {
            AppLogger.d(TAG, "Bỏ qua Unlock Island do có đảo ưu tiên: $blocking")
            return false
        }

        wasScreenOff = false
        lastTriggerMs = now
        IdleIslandManager.setBlockerStatic("unlock", true)
        playUnlockSequence()
        return true
    }

    fun cancelIfActive() {
        animJob?.cancel()
        animJob = null
        IslandProbe.cancelTrack(UNLOCK_NOTIFICATION_ID)
        ShizukuEngine.clearPostedActiveId(UNLOCK_NOTIFICATION_ID)
        try {
            NotificationManagerCompat.from(context).cancel(UNLOCK_NOTIFICATION_ID)
        } catch (_: Exception) {}
        IdleIslandManager.setBlockerStatic("unlock", false)
    }

    private fun playUnlockSequence(skipInitialDelay: Boolean = false) {
        animJob?.cancel()
        animJob = scope.launch {
            try {
                if (!skipInitialDelay && !prefs.isUnlockIslandEnabled.first()) {
                    cancelIfActive()
                    return@launch
                }

                // Đợi 320ms vượt animation mở khóa Lockscreen -> Homescreen & nhịp hideIdleIsland(150ms)
                if (!skipInitialDelay) {
                    delay(INITIAL_DELAY_MS)
                }
                ShizukuEngine.clearPostedActiveId(UNLOCK_NOTIFICATION_ID)

                // Frame 1: Ổ khóa đang đóng
                dispatchFrame(isUnlocked = false)

                // Frame 2 (+320ms): Ổ khóa bật mở màu xanh lá + nhãn "Đã mở"
                delay(STEP2_DELAY_MS)
                dispatchFrame(isUnlocked = true)

                // Thu gọn sau 2.0s -> trả về Đảo Chờ 24/7 mượt mà
                delay(AUTO_COLLAPSE_MS)
                collapseToIdle()
            } catch (_: CancellationException) {
                // Đã bị hủy (ví dụ màn hình tắt ngay)
            } catch (e: Exception) {
                Log.w(TAG, "Unlock island error: ${e.message}")
                collapseToIdle()
            }
        }
    }

    private fun dispatchFrame(isUnlocked: Boolean) {
        val picKey = if (isUnlocked) PIC_UNLOCKED else PIC_LOCKED
        val bmp = if (isUnlocked) unlockedBitmap else lockedBitmap
        val pillLabel = if (isUnlocked) "Đã mở" else "Mở khóa"
        val accentHex = if (isUnlocked) "#30D158" else "#38BDF8"
        val titleText = if (isUnlocked) "Đã mở khóa" else "Đang mở khóa"

        val bigIslandArea = JSONObject().apply {
            put("imageTextInfoLeft", JSONObject().apply {
                put("type", 1)
                put("picInfo", JSONObject().apply {
                    put("type", 1)
                    put("pic", "miui.focus.pic_$picKey")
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
                    put("title", pillLabel)
                    put("content", "")
                    put("showHighlightColor", true)
                })
            })
        }

        val paramIsland = JSONObject().apply {
            put("islandProperty", 1)
            put("islandPriority", 5)
            put("islandTimeout", 3)
            put("islandOrder", false)
            put("dismissIsland", true)
            put("maxSize", false)
            put("needCloseAnimation", true)
            put("expandedTime", 2)
            put("highlightColor", accentHex)
            put("bigIslandArea", bigIslandArea)
            put("smallIslandArea", JSONObject().apply {
                put("picInfo", JSONObject().apply {
                    put("type", 1)
                    put("pic", "miui.focus.pic_$picKey")
                })
            })
        }

        val paramV2 = JSONObject().apply {
            put("protocol", 1)
            put("business", "taxi")
            put("updatable", true)
            put("ticker", titleText)
            put("timeout", 3000)
            put("enableFloat", true)
            put("isShowNotification", false)
            put("islandFirstFloat", true)
            put("reopen", true)
            put("param_island", paramIsland)
            put("baseInfo", JSONObject().apply {
                put("type", 1)
                put("picInfo", JSONObject().apply {
                    put("type", 1)
                    put("pic", "miui.focus.pic_$picKey")
                })
                put("title", titleText)
                put("content", "Thiết bị đã mở khóa thành công")
            })
            put("iconTextInfo", JSONObject().apply {
                put("title", titleText)
                put("content", "Thiết bị đã mở khóa thành công")
            })
        }

        val root = JSONObject().apply {
            put("param_v2", paramV2)
            put("isShowNotification", false)
        }

        val pics = mapOf(
            picKey to bmp,
            "hidden_pixel" to FocusProtocolHelper.HIDDEN_PIXEL_BITMAP
        )

        val notif = FocusProtocolHelper.buildFocusNotification(
            context = context,
            title = titleText,
            content = "Thiết bị đã mở khóa thành công",
            smallIconRes = R.drawable.ic_stat_dynamic_hyper,
            jsonParam = root.toString(),
            pics = pics,
            isOngoing = false,
            onlyAlertOnce = false,
            isSilent = false,
            priority = NotificationCompat.PRIORITY_HIGH,
            enablePromotedLiveUpdate = true,
            largeIcon = bmp,
            keepIslandOnLockscreen = true,
            notificationId = UNLOCK_NOTIFICATION_ID,
            forceLockscreenProperty = false
        )

        FocusProtocolHelper.postNotificationSafely(
            context = context,
            id = UNLOCK_NOTIFICATION_ID,
            notification = notif,
            scope = scope,
            skipProbe = true
        )
        AppLogger.i(TAG, "Đã bắn Đảo Mở Khóa (unlocked=$isUnlocked, pill=$pillLabel)")
    }

    private fun collapseToIdle() {
        animJob = null
        IslandProbe.cancelTrack(UNLOCK_NOTIFICATION_ID)
        ShizukuEngine.clearPostedActiveId(UNLOCK_NOTIFICATION_ID)
        try {
            NotificationManagerCompat.from(context).cancel(UNLOCK_NOTIFICATION_ID)
        } catch (_: Exception) {}
        IdleIslandManager.setBlockerStatic("unlock", false)
        IdleIslandManager.reassertStatic(force = true, delayMs = 80L)
    }

    /**
     * Vẽ icon ổ khóa Liquid Glass 96x96 (trạng thái Đóng / Mở kiểu iPhone Face ID).
     */
    private fun createLockBitmap(isUnlocked: Boolean): Bitmap {
        val size = 96
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val cx = size / 2f
        val cy = size / 2f

        val startColor = if (isUnlocked) Color.parseColor("#064E3B") else Color.parseColor("#1E3A8A")
        val endColor = if (isUnlocked) Color.parseColor("#30D158") else Color.parseColor("#38BDF8")
        val ringColor = if (isUnlocked) Color.parseColor("#4ADE80") else Color.parseColor("#7DD3FC")

        // Nền tròn kính lỏng
        val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(0f, 0f, size.toFloat(), size.toFloat(), startColor, endColor, Shader.TileMode.CLAMP)
        }
        canvas.drawCircle(cx, cy, 42f, bgPaint)

        // Viền phát sáng nhẹ
        val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 2.5f
            color = ringColor
            alpha = 200
        }
        canvas.drawCircle(cx, cy, 40.5f, ringPaint)

        // Quai ổ khóa (Shackle)
        val shacklePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 5.5f
            strokeCap = Paint.Cap.ROUND
            color = Color.WHITE
        }
        if (isUnlocked) {
            // Quai nâng lên & xoay mở sang phải
            val path = Path().apply {
                moveTo(cx - 11f, cy - 6f)
                lineTo(cx - 11f, cy - 16f)
                arcTo(RectF(cx - 11f, cy - 28f, cx + 13f, cy - 4f), 180f, 155f, false)
            }
            canvas.drawPath(path, shacklePaint)
        } else {
            // Quai đóng kín
            val path = Path().apply {
                moveTo(cx - 11f, cy - 2f)
                lineTo(cx - 11f, cy - 13f)
                arcTo(RectF(cx - 11f, cy - 24f, cx + 11f, cy - 2f), 180f, 180f, false)
                lineTo(cx + 11f, cy - 2f)
            }
            canvas.drawPath(path, shacklePaint)
        }

        // Thân ổ khóa bo tròn
        val bodyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
        canvas.drawRoundRect(RectF(cx - 18f, cy - 3f, cx + 18f, cy + 23f), 7f, 7f, bodyPaint)

        // Lỗ khóa trung tâm
        val keyholePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = if (isUnlocked) Color.parseColor("#166534") else Color.parseColor("#1E3A8A")
        }
        canvas.drawCircle(cx, cy + 9f, 3.8f, keyholePaint)
        canvas.drawRoundRect(RectF(cx - 1.8f, cy + 10f, cx + 1.8f, cy + 16.5f), 1.5f, 1.5f, keyholePaint)

        return bmp
    }
}
