package com.ltm.dynamichyper.feature.islands

import android.content.Context
import android.content.Intent
import android.graphics.PixelFormat
import android.os.Build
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
import com.ltm.dynamichyper.service.IslandOverlayAccessibilityService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlin.math.abs

/**
 * Bộ bắt chạm 1-Chạm trong suốt thông minh đặt khớp gọn trên viên thuốc Đảo ở đỉnh màn hình.
 * - Ưu tiên sử dụng `TYPE_ACCESSIBILITY_OVERLAY` (từ `IslandOverlayAccessibilityService`) kèm
 *   `LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS` để có Z-order nằm TRÊN thanh trạng thái HyperOS.
 * - Chỉ bắt cú chạm ngắn (< 320ms, dịch chuyển < 12dp), không cản vuốt mở Trung tâm điều khiển.
 */
object IslandTapInterceptor {
    private const val TAG = "DynamicHyper:TapOverlay"
    private val mainHandler = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile
    private var overlayView: View? = null

    @Volatile
    private var overlayWm: WindowManager? = null

    @Volatile
    private var attachedWithA11y: Boolean = false

    fun sync(context: Context) {
        val appCtx = context.applicationContext
        scope.launch {
            val enabled = try {
                PreferencesManager(appCtx).isAnimatedIdleExpandEnabled.first()
            } catch (_: Throwable) {
                false
            }
            val a11yService = IslandOverlayAccessibilityService.instance
            val hasOverlayPerm = try {
                Settings.canDrawOverlays(appCtx)
            } catch (_: Throwable) {
                false
            }
            val snap = LiquidIslandStateBus.currentSnapshot()
            val isLocked = FocusProtocolHelper.isKeyguardLocked(appCtx)
            val isNativeYielding = NativeIslandTracker.remainingYieldMs() > 0L
            val shouldAttach = enabled &&
                (a11yService != null || hasOverlayPerm) &&
                !isLocked &&
                !isNativeYielding &&
                !LiquidIslandStateBus.isExpandCardOpen &&
                snap != null &&
                snap.kind != LiquidIslandStateBus.IslandKind.IDLE_MINIMAL

            mainHandler.post {
                if (shouldAttach) {
                    val wantA11y = a11yService != null
                    if (overlayView != null && attachedWithA11y != wantA11y) {
                        detach()
                    }
                    attachIfNeeded(a11yService ?: appCtx, useAccessibilityOverlay = wantA11y)
                } else {
                    detach()
                }
            }
        }
    }

    fun detachNow(context: Context) {
        mainHandler.post { detach() }
    }

    private fun resolveStatusBarHeightPx(context: Context): Int {
        val resId = context.resources.getIdentifier("status_bar_height", "dimen", "android")
        val fallback = (42f * context.resources.displayMetrics.density).toInt()
        return if (resId > 0) context.resources.getDimensionPixelSize(resId).coerceAtLeast(fallback) else fallback
    }

    private fun attachIfNeeded(hostContext: Context, useAccessibilityOverlay: Boolean) {
        if (overlayView != null) return
        val wm = hostContext.getSystemService(Context.WINDOW_SERVICE) as? WindowManager ?: return
        val density = hostContext.resources.displayMetrics.density
        val widthPx = (182f * density).toInt()
        val heightPx = resolveStatusBarHeightPx(hostContext)
        val slopPx = 12f * density

        val view = View(hostContext).apply {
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
                            launchExpandCard(hostContext)
                        }
                        true
                    }
                    else -> false
                }
            }
        }

        val windowType = if (useAccessibilityOverlay) {
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY
        } else {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        }

        val params = WindowManager.LayoutParams(
            widthPx,
            heightPx,
            windowType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            y = 0
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }

        try {
            wm.addView(view, params)
            overlayView = view
            overlayWm = wm
            attachedWithA11y = useAccessibilityOverlay
            AppLogger.i(TAG, "Đã gắn vùng chạm 1-Chạm (a11y=$useAccessibilityOverlay, ${widthPx}x${heightPx}px)")
        } catch (e: Throwable) {
            AppLogger.w(TAG, "Không thể gắn IslandTapInterceptor (a11y=$useAccessibilityOverlay): ${e.message}")
        }
    }

    private fun detach() {
        val view = overlayView ?: return
        val wm = overlayWm
        overlayView = null
        overlayWm = null
        attachedWithA11y = false
        if (wm == null) return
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
