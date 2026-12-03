package com.ltm.dynamichyper.feature.islands

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.graphics.PixelFormat
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.MotionEvent
import android.view.WindowManager
import android.widget.FrameLayout
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.lifecycle.setViewTreeViewModelStoreOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import com.ltm.dynamichyper.MainActivity
import com.ltm.dynamichyper.billing.LicenseManager
import com.ltm.dynamichyper.billing.ProFeature
import com.ltm.dynamichyper.ui.liquid.LiquidSprings
import com.ltm.dynamichyper.ui.liquid.liquidPress
import com.ltm.dynamichyper.ui.theme.DynamicHyperTheme
import com.ltm.dynamichyper.ui.theme.GlassHairlineBottom
import com.ltm.dynamichyper.ui.theme.GlassHairlineTop
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Thẻ bung nổi 120fps thuần WindowManager (`TYPE_APPLICATION_OVERLAY`):
 * - KHÔNG mở Activity mới -> 0ms chuyển cảnh, không khựng, không làm đen thanh trạng thái.
 * - `FLAG_NOT_FOCUSABLE | FLAG_NOT_TOUCH_MODAL` + `WRAP_CONTENT` -> 100% thao tác chạm/cuộn/gõ phím
 *   ở phần màn hình bên dưới đi thẳng xuống ứng dụng đang mở.
 * - KHÔNG dùng quyền Trợ năng.
 */
object LiquidExpandOverlayController {

    const val ACTION_SHOW_LIQUID_EXPAND = "com.ltm.dynamichyper.ACTION_SHOW_LIQUID_EXPAND"

    private val mainHandler = Handler(Looper.getMainLooper())
    private var rootContainer: FrameLayout? = null
    private var lifecycleOwner: OverlayLifecycleOwner? = null
    private var dismissTokenState by mutableIntStateOf(0)
    private var currentForcedStyle by mutableStateOf<String?>(null)
    private var openedAtUptimeMs: Long = 0L

    fun show(context: Context, forcedStyle: String? = null) {
        val appCtx = context.applicationContext
        val hasAnimatedPro = LicenseManager.hasAccess(ProFeature.ANIMATED_IDLE_STYLES)
        val curKind = LiquidIslandStateBus.currentSnapshot()?.kind
        val isIdleOrProTelemetry = IdleIslandManager.isProAnimatedStyle(forcedStyle) ||
            (forcedStyle == null && (curKind == null || curKind.priority <= 20))
        if (isIdleOrProTelemetry && !hasAnimatedPro) {
            openMainApp(appCtx)
            return
        }

        // Nếu chưa có quyền "Hiển thị trên ứng dụng khác", fallback an toàn sang LiquidIslandExpandActivity
        if (!Settings.canDrawOverlays(appCtx)) {
            try {
                appCtx.startActivity(
                    Intent(appCtx, LiquidIslandExpandActivity::class.java).apply {
                        putExtra(LiquidIslandExpandActivity.EXTRA_STYLE, forcedStyle)
                        flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_NO_ANIMATION
                    }
                )
            } catch (_: Throwable) {}
            return
        }

        mainHandler.post {
            showOnMain(appCtx, forcedStyle)
        }
    }

    fun dismissNow() {
        mainHandler.post {
            detachInternal()
        }
    }

    private fun showOnMain(appCtx: Context, forcedStyle: String?) {
        val wasClosing = dismissTokenState > 0
        currentForcedStyle = forcedStyle
        dismissTokenState = 0
        openedAtUptimeMs = android.os.SystemClock.uptimeMillis()
        if (rootContainer != null && !wasClosing) {
            // Đã mở sẵn -> chỉ cập nhật nội dung tại chỗ, không tạo lại cửa sổ
            return
        }
        if (rootContainer != null && wasClosing) {
            detachInternal()
        }

        val wm = appCtx.getSystemService(Context.WINDOW_SERVICE) as? WindowManager ?: return
        val owner = OverlayLifecycleOwner()
        owner.performRestore()
        owner.handleEvent(Lifecycle.Event.ON_CREATE)
        owner.handleEvent(Lifecycle.Event.ON_START)
        owner.handleEvent(Lifecycle.Event.ON_RESUME)
        lifecycleOwner = owner

        val statusBarHeight = getStatusBarHeightPx(appCtx)
        val topMarginPx = statusBarHeight + (6 * appCtx.resources.displayMetrics.density).toInt()

        val container = object : FrameLayout(appCtx) {
            override fun dispatchTouchEvent(ev: MotionEvent?): Boolean {
                if (ev?.action == MotionEvent.ACTION_OUTSIDE) {
                    // Bỏ qua sự kiện nhấc ngón tay trong 450ms đầu sau khi chạm Đảo để mở thẻ
                    if (android.os.SystemClock.uptimeMillis() - openedAtUptimeMs < 450L) {
                        return false
                    }
                    dismissTokenState++
                    return false
                }
                return super.dispatchTouchEvent(ev)
            }
        }
        container.setViewTreeLifecycleOwner(owner)
        container.setViewTreeSavedStateRegistryOwner(owner)
        container.setViewTreeViewModelStoreOwner(owner)

        val composeView = ComposeView(appCtx).apply {
            setViewTreeLifecycleOwner(owner)
            setViewTreeSavedStateRegistryOwner(owner)
            setViewTreeViewModelStoreOwner(owner)
            setContent {
                DynamicHyperTheme {
                    FloatingLiquidExpandCard(
                        forcedStyle = currentForcedStyle,
                        externalDismissToken = dismissTokenState,
                        onDismissFinished = { detachInternal() },
                        onOpenApp = {
                            openMainApp(appCtx)
                            detachInternal()
                        }
                    )
                }
            }
        }
        container.addView(
            composeView,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT
            )
        )

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            y = topMarginPx
            windowAnimations = 0
        }

        try {
            wm.addView(container, params)
            rootContainer = container
            LiquidIslandStateBus.isExpandCardOpen = true
        } catch (_: Throwable) {
            owner.destroy()
            lifecycleOwner = null
        }
    }

    private fun detachInternal() {
        val container = rootContainer
        val appCtx = container?.context?.applicationContext
        rootContainer = null
        LiquidIslandStateBus.isExpandCardOpen = false
        if (container != null) {
            try {
                val wm = container.context.getSystemService(Context.WINDOW_SERVICE) as? WindowManager
                wm?.removeViewImmediate(container)
            } catch (_: Throwable) {}
        }
        lifecycleOwner?.destroy()
        lifecycleOwner = null
        // Hủy thông báo 9999 để xóa trạng thái kẹt [AppExpanded] của HyperOS, sau đó bắn lại sau 150ms
        // để HyperOS nhận như AddDynamicIsland mới và hiện lại ngay trạng thái [BigIsland]!
        if (appCtx != null) {
            IdleIslandManager.hideIdleIsland(appCtx)
        }
        IdleIslandManager.resetCache()
        IdleIslandManager.reassertStatic(force = true, delayMs = 150L)
    }

    private fun openMainApp(context: Context) {
        try {
            context.startActivity(
                Intent(context, MainActivity::class.java).apply {
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
                }
            )
        } catch (_: Throwable) {}
    }

    private fun getStatusBarHeightPx(context: Context): Int {
        val resId = context.resources.getIdentifier("status_bar_height", "dimen", "android")
        return if (resId > 0) context.resources.getDimensionPixelSize(resId)
        else (34 * context.resources.displayMetrics.density).toInt()
    }

    private class OverlayLifecycleOwner : LifecycleOwner, ViewModelStoreOwner, SavedStateRegistryOwner {
        private val registry = LifecycleRegistry(this)
        private val savedStateController = SavedStateRegistryController.create(this)
        override val viewModelStore = ViewModelStore()
        override val lifecycle: Lifecycle get() = registry
        override val savedStateRegistry: SavedStateRegistry get() = savedStateController.savedStateRegistry

        fun performRestore() {
            savedStateController.performRestore(null)
        }

        fun handleEvent(event: Lifecycle.Event) {
            registry.handleLifecycleEvent(event)
        }

        fun destroy() {
            try {
                registry.handleLifecycleEvent(Lifecycle.Event.ON_PAUSE)
                registry.handleLifecycleEvent(Lifecycle.Event.ON_STOP)
                registry.handleLifecycleEvent(Lifecycle.Event.ON_DESTROY)
            } catch (_: Throwable) {}
            viewModelStore.clear()
        }
    }
}

class LiquidExpandBroadcastReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action == LiquidExpandOverlayController.ACTION_SHOW_LIQUID_EXPAND) {
            val style = intent.getStringExtra(LiquidIslandExpandActivity.EXTRA_STYLE)
            LiquidExpandOverlayController.show(context, style)
        }
    }
}

@Composable
private fun FloatingLiquidExpandCard(
    forcedStyle: String?,
    externalDismissToken: Int,
    onDismissFinished: () -> Unit,
    onOpenApp: () -> Unit
) {
    val busSnapshot by LiquidIslandStateBus.current.collectAsState()
    var visible by remember { mutableStateOf(false) }
    var isClosing by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    val proScenes = IdleIslandManager.PRO_ANIMATED_STYLES
    val hasAnimatedPro = LicenseManager.hasAccess(ProFeature.ANIMATED_IDLE_STYLES)
    val isSwipeableTelemetry = hasAnimatedPro && (IdleIslandManager.isProAnimatedStyle(forcedStyle) ||
        (forcedStyle == null && (busSnapshot == null ||
            busSnapshot?.kind == LiquidIslandStateBus.IslandKind.IDLE_WEATHER ||
            busSnapshot?.kind == LiquidIslandStateBus.IslandKind.IDLE_BATTERY ||
            busSnapshot?.kind == LiquidIslandStateBus.IslandKind.IDLE_RAM ||
            busSnapshot?.kind == LiquidIslandStateBus.IslandKind.IDLE_SYSTEM_PERF ||
            busSnapshot?.kind == LiquidIslandStateBus.IslandKind.IDLE_NETWORK ||
            busSnapshot?.kind == LiquidIslandStateBus.IslandKind.IDLE_CLOCK)))

    var activeSceneIndex by remember(forcedStyle) {
        val idx = when (forcedStyle) {
            in proScenes -> proScenes.indexOf(forcedStyle)
            else -> when (busSnapshot?.kind) {
                LiquidIslandStateBus.IslandKind.IDLE_BATTERY -> 1
                LiquidIslandStateBus.IslandKind.IDLE_RAM -> 2
                LiquidIslandStateBus.IslandKind.IDLE_SYSTEM_PERF -> 3
                LiquidIslandStateBus.IslandKind.IDLE_NETWORK -> 4
                LiquidIslandStateBus.IslandKind.IDLE_CLOCK -> 5
                else -> 0
            }
        }
        mutableIntStateOf(idx.coerceIn(0, proScenes.lastIndex))
    }

    val tiltX = rememberDeviceTiltX()
    var touchPos by remember { mutableStateOf(Offset.Unspecified) }
    var touchTriggerId by remember { mutableLongStateOf(0L) }
    var dragOffsetY by remember { mutableFloatStateOf(0f) }
    var dragAccumX by remember { mutableFloatStateOf(0f) }

    fun dismissSmooth() {
        if (isClosing) return
        isClosing = true
        scope.launch {
            visible = false
            delay(135)
            onDismissFinished()
        }
    }

    LaunchedEffect(Unit) { visible = true }
    LaunchedEffect(externalDismissToken) {
        if (externalDismissToken > 0) dismissSmooth()
    }

    val scale by animateFloatAsState(
        targetValue = if (visible) 1f else 0.76f,
        animationSpec = LiquidSprings.droplet(),
        label = "floatingExpandScale"
    )
    val alpha by animateFloatAsState(
        targetValue = if (visible) 1f else 0f,
        animationSpec = tween(130),
        label = "floatingExpandAlpha"
    )
    val elasticY by animateFloatAsState(
        targetValue = dragOffsetY.coerceIn(-24f, 18f),
        animationSpec = LiquidSprings.droplet(),
        label = "floatingElasticY"
    )

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .wrapContentHeight()
            .padding(horizontal = 26.dp),
        contentAlignment = Alignment.TopCenter
    ) {
        val cardShape = RoundedCornerShape(26.dp)
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 316.dp)
                .graphicsLayer {
                    val stretchY = 1f + (elasticY / 380f).coerceIn(-0.06f, 0.05f)
                    val stretchX = 1f - (elasticY / 760f).coerceIn(-0.03f, 0.03f)
                    scaleX = scale * stretchX
                    scaleY = scale * stretchY
                    translationY = elasticY
                    this.alpha = alpha
                    transformOrigin = TransformOrigin(0.5f, 0f)
                }
                .pointerInput(Unit) {
                    detectTapGestures { pos ->
                        touchPos = pos
                        touchTriggerId++
                    }
                }
                .pointerInput(isSwipeableTelemetry) {
                    detectDragGestures(
                        onDragStart = { startPos ->
                            touchPos = startPos
                            touchTriggerId++
                            dragAccumX = 0f
                        },
                        onDragEnd = {
                            if (dragOffsetY < -18f) {
                                dismissSmooth()
                            } else if (isSwipeableTelemetry && kotlin.math.abs(dragAccumX) > 48f) {
                                activeSceneIndex = if (dragAccumX < 0f) {
                                    (activeSceneIndex + 1) % proScenes.size
                                } else {
                                    (activeSceneIndex - 1 + proScenes.size) % proScenes.size
                                }
                            }
                            dragOffsetY = 0f
                            dragAccumX = 0f
                        },
                        onDragCancel = {
                            dragOffsetY = 0f
                            dragAccumX = 0f
                        },
                        onDrag = { _, dragAmount ->
                            dragOffsetY = (dragOffsetY + dragAmount.y * 0.45f).coerceIn(-36f, 22f)
                            dragAccumX += dragAmount.x
                        }
                    )
                }
                .clip(cardShape)
                .border(
                    width = 1.dp,
                    brush = Brush.verticalGradient(listOf(GlassHairlineTop, GlassHairlineBottom)),
                    shape = cardShape
                )
        ) {
            if (isSwipeableTelemetry) {
                val activeKey = proScenes[activeSceneIndex]
                AnimatedContent(
                    targetState = activeKey,
                    transitionSpec = { fadeIn(tween(180)) togetherWith fadeOut(tween(140)) },
                    label = "liquidTelemetryPager"
                ) { styleKey ->
                    when (styleKey) {
                        "weather" -> FullBleedWeatherScene(tiltX, touchPos, touchTriggerId, onOpenApp)
                        "battery_temp" -> FullBleedBatteryOrChargingScene(null, false, tiltX, touchPos, touchTriggerId, onOpenApp)
                        "ram_usage" -> FullBleedRamScene(tiltX, touchPos, touchTriggerId, onOpenApp)
                        "system_perf" -> FullBleedSystemPerfScene(tiltX, touchPos, touchTriggerId, onOpenApp)
                        "network_speed" -> FullBleedNetworkScene(tiltX, touchPos, touchTriggerId, onOpenApp)
                        "clock_alarm" -> FullBleedClockScene(tiltX, touchPos, touchTriggerId, onOpenApp)
                        else -> FullBleedWeatherScene(tiltX, touchPos, touchTriggerId, onOpenApp)
                    }
                }
            } else {
                val snap = busSnapshot
                when (snap?.kind) {
                    LiquidIslandStateBus.IslandKind.CHARGING -> FullBleedBatteryOrChargingScene(snap, true, tiltX, touchPos, touchTriggerId, onOpenApp)
                    LiquidIslandStateBus.IslandKind.MEDIA -> FullBleedMediaScene(snap, onDismiss = { dismissSmooth() })
                    LiquidIslandStateBus.IslandKind.NOTIFICATION -> FullBleedNotificationScene(snap, onDismiss = { dismissSmooth() })
                    LiquidIslandStateBus.IslandKind.NAVIGATION -> FullBleedNavigationScene(snap, tiltX, touchPos, touchTriggerId, onDismiss = { dismissSmooth() })
                    LiquidIslandStateBus.IslandKind.RIDE -> FullBleedRideScene(snap, tiltX, touchPos, touchTriggerId, onDismiss = { dismissSmooth() })
                    LiquidIslandStateBus.IslandKind.CALL -> FullBleedCallScene(snap, onDismiss = { dismissSmooth() })
                    else -> if (snap != null) FullBleedSystemStatusScene(snap, onOpenApp = onOpenApp) else FullBleedWeatherScene(tiltX, touchPos, touchTriggerId, onOpenApp)
                }
            }

            // Hàng chấm chuyển nhanh 6 cảnh PRO (hoặc thanh kéo thu gọn) ở cạnh dưới
            if (isSwipeableTelemetry) {
                Row(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(bottom = 3.5.dp),
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    proScenes.forEachIndexed { index, _ ->
                        val active = index == activeSceneIndex
                        Box(
                            modifier = Modifier
                                .height(3.5.dp)
                                .width(if (active) 14.dp else 4.dp)
                                .clip(CircleShape)
                                .background(Color.White.copy(alpha = if (active) 0.85f else 0.30f))
                                .liquidPress(onClick = { activeSceneIndex = index })
                        )
                    }
                }
            } else {
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .size(width = 76.dp, height = 18.dp)
                        .liquidPress(onClick = { dismissSmooth() }),
                    contentAlignment = Alignment.BottomCenter
                ) {
                    Box(
                        modifier = Modifier
                            .padding(bottom = 4.dp)
                            .width(34.dp)
                            .height(3.dp)
                            .clip(CircleShape)
                            .background(Color.White.copy(alpha = 0.42f))
                    )
                }
            }
        }
    }
}
