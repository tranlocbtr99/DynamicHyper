package com.ltm.dynamichyper.feature.islands

import android.content.Context
import android.content.Intent
import android.graphics.PixelFormat
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import com.ltm.dynamichyper.core.AppLogger
import com.ltm.dynamichyper.core.FocusProtocolHelper
import com.ltm.dynamichyper.core.NativeIslandTracker
import com.ltm.dynamichyper.data.PreferencesManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlin.math.abs

/**
 * Bộ bắt chạm 1-Chạm trong suốt thông minh đặt khớp gọn trên viên thuốc Đảo ở đỉnh màn hình.
 * - Chỉ bắt cú chạm ngắn (< 300ms, dịch chuyển < 12dp) để bung thẳng `LiquidIslandExpandActivity` (không cản vuốt mở thanh trạng thái).
 * - Tự ẩn lập tức khi khóa màn hình, khi Đảo hệ thống gốc Xiaomi đang hiện, khi tắt công tắc, hoặc khi ở kiểu minimal/green_dot thuần.
 */
object IslandTapInterceptor {
    private const val TAG = "DynamicHyper:TapOverlay"
    private val mainHandler = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile
    private var overlayView: View? = null

    fun sync(context: Context) {
        val appCtx = context.applicationContext
        scope.launch {
            val enabled = try {
                PreferencesManager(appCtx).isAnimatedIdleExpandEnabled.first()
            } catch (_: Throwable) {
                false
            }
            val hasOverlayPerm = try {
                Settings.canDrawOverlays(appCtx)
            } catch (_: Throwable) {
                false
            }
            val snap = LiquidIslandStateBus.currentSnapshot()
            val isLocked = FocusProtocolHelper.isKeyguardLocked(appCtx)
            val isNativeYielding = NativeIslandTracker.remainingYieldMs() > 0L
            val shouldAttach = enabled &&
                hasOverlayPerm &&
                !isLocked &&
                !isNativeYielding &&
                !LiquidIslandStateBus.isExpandCardOpen &&
                snap != null &&
                snap.kind != LiquidIslandStateBus.IslandKind.IDLE_MINIMAL

            mainHandler.post {
                if (shouldAttach) {
                    attachIfNeeded(appCtx)
                } else {
                    detach(appCtx)
                }
            }
        }
    }

    fun detachNow(context: Context) {
        val appCtx = context.applicationContext
        mainHandler.post { detach(appCtx) }
    }

    private fun attachIfNeeded(context: Context) {
        if (overlayView != null) return
        val wm = context.getSystemService(Context.WINDOW_SERVICE) as? WindowManager ?: return
        val density = context.resources.displayMetrics.density
        val widthPx = (178f * density).toInt()
        val heightPx = (38f * density).toInt()
        val slopPx = 12f * density

        val view = View(context).apply {
            var downX = 0f
            var downY = 0f
            var downTime = 0L

            setOnTouchListener { _, event ->
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        downX = event.rawX
                        downY = event.rawY
                        downTime = System.currentTimeMillis()
                        true
                    }
                    MotionEvent.ACTION_UP -> {
                        val dx = abs(event.rawX - downX)
                        val dy = abs(event.rawY - downY)
                        val dt = System.currentTimeMillis() - downTime
                        if (dx < slopPx && dy < slopPx && dt < 320L) {
                            launchExpandCard(context)
                        }
                        true
                    }
                    else -> false
                }
            }
        }

        val params = WindowManager.LayoutParams(
            widthPx,
            heightPx,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            y = (6f * density).toInt()
        }

        try {
            wm.addView(view, params)
            overlayView = view
        } catch (e: Throwable) {
            AppLogger.w(TAG, "Không thể gắn IslandTapInterceptor: ${e.message}")
        }
    }

    private fun detach(context: Context) {
        val view = overlayView ?: return
        overlayView = null
        val wm = context.getSystemService(Context.WINDOW_SERVICE) as? WindowManager ?: return
        try {
            wm.removeViewImmediate(view)
        } catch (_: Throwable) {
            try {
                wm.removeView(view)
            } catch (_: Throwable) {}
        }
    }

    private fun launchExpandCard(context: Context) {
        val snap = LiquidIslandStateBus.currentSnapshot() ?: return
        if (snap.kind == LiquidIslandStateBus.IslandKind.IDLE_MINIMAL) return
        try {
            val intent = Intent(context, LiquidIslandExpandActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
            context.startActivity(intent)
        } catch (e: Throwable) {
            AppLogger.w(TAG, "Không thể mở LiquidIslandExpandActivity: ${e.message}")
        }
    }
}
