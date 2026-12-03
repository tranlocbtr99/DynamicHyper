package com.ltm.dynamichyper.feature.islands

import android.content.Intent
import android.graphics.Color as AndroidColor
import android.graphics.drawable.ColorDrawable
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.MotionEvent
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import com.ltm.dynamichyper.MainActivity
import com.ltm.dynamichyper.ui.liquid.LiquidSprings
import com.ltm.dynamichyper.ui.liquid.liquidPress
import com.ltm.dynamichyper.ui.theme.DynamicHyperTheme
import com.ltm.dynamichyper.ui.theme.GlassHairlineBottom
import com.ltm.dynamichyper.ui.theme.GlassHairlineTop
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Thẻ Bung Kính Lỏng Hoạt Ảnh Toàn Thẻ 60/120fps dạng Cửa Sổ Nổi Đỉnh Màn Hình (Non-Blocking).
 * - Không chiếm toàn màn hình (`WRAP_CONTENT`, `Gravity.TOP`), gắn `FLAG_NOT_FOCUSABLE | FLAG_NOT_TOUCH_MODAL`
 *   nên mọi thao tác chạm/vuốt/cuộn trên ứng dụng bên dưới vẫn hoạt động tức thì, không bao giờ khóa màn hình.
 * - Vuốt lên, bấm nút `✕`, hoặc chạm ra ngoài thẻ để thu gọn mượt mà về nốt ruồi.
 */
class LiquidIslandExpandActivity : ComponentActivity() {

    companion object {
        const val EXTRA_STYLE = "extra_idle_style"
    }

    private var dismissTrigger by mutableIntStateOf(0)
    private var currentForcedStyle by mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        configureFloatingTopWindow()
        disableActivityTransitions()

        LiquidIslandStateBus.isExpandCardOpen = true
        currentForcedStyle = intent?.getStringExtra(EXTRA_STYLE)

        setContent {
            DynamicHyperTheme {
                UniversalLiquidExpandContainer(
                    forcedStyle = currentForcedStyle,
                    externalDismissToken = dismissTrigger,
                    onDismiss = { finishClean() },
                    onOpenApp = {
                        startActivity(
                            Intent(this, MainActivity::class.java).apply {
                                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
                            }
                        )
                        finishClean()
                    }
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        currentForcedStyle = intent.getStringExtra(EXTRA_STYLE)
    }

    override fun onTouchEvent(event: MotionEvent?): Boolean {
        if (event?.action == MotionEvent.ACTION_OUTSIDE) {
            // Chạm ra ngoài: thao tác ĐÃ đi thẳng xuống app bên dưới (do FLAG_NOT_TOUCH_MODAL),
            // đồng thời thu gọn nhẹ thẻ nổi để không che góc trên.
            dismissTrigger++
            return false
        }
        return super.onTouchEvent(event)
    }

    private fun configureFloatingTopWindow() {
        androidx.core.view.WindowCompat.setDecorFitsSystemWindows(window, false)
        window.setBackgroundDrawable(ColorDrawable(AndroidColor.TRANSPARENT))
        window.setWindowAnimations(0)
        window.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
        window.addFlags(
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            window.attributes = window.attributes.apply {
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
        window.setLayout(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.WRAP_CONTENT
        )
        window.setGravity(Gravity.TOP or Gravity.CENTER_HORIZONTAL)
    }

    private fun disableActivityTransitions() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            overrideActivityTransition(OVERRIDE_TRANSITION_OPEN, 0, 0)
            overrideActivityTransition(OVERRIDE_TRANSITION_CLOSE, 0, 0)
        } else {
            @Suppress("DEPRECATION")
            overridePendingTransition(0, 0)
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        LiquidIslandStateBus.isExpandCardOpen = false
    }

    private fun finishClean() {
        LiquidIslandStateBus.isExpandCardOpen = false
        finish()
        disableActivityTransitions()
    }
}

@Composable
private fun UniversalLiquidExpandContainer(
    forcedStyle: String?,
    externalDismissToken: Int,
    onDismiss: () -> Unit,
    onOpenApp: () -> Unit
) {
    val busSnapshot by LiquidIslandStateBus.current.collectAsState()
    var visible by remember { mutableStateOf(false) }
    var isClosing by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    fun dismissSmooth() {
        if (isClosing) return
        isClosing = true
        scope.launch {
            visible = false
            delay(145)
            onDismiss()
        }
    }

    LaunchedEffect(Unit) { visible = true }
    LaunchedEffect(externalDismissToken) {
        if (externalDismissToken > 0) dismissSmooth()
    }

    val scale by animateFloatAsState(
        targetValue = if (visible) 1f else 0.72f,
        animationSpec = LiquidSprings.droplet(),
        label = "universalExpandScale"
    )
    val alpha by animateFloatAsState(
        targetValue = if (visible) 1f else 0f,
        animationSpec = tween(140),
        label = "universalExpandAlpha"
    )

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .wrapContentHeight()
            .statusBarsPadding()
            .padding(horizontal = 14.dp, vertical = 6.dp),
        contentAlignment = Alignment.TopCenter
    ) {
        val cardShape = RoundedCornerShape(32.dp)
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .graphicsLayer {
                    scaleX = scale
                    scaleY = scale
                    this.alpha = alpha
                    transformOrigin = TransformOrigin(0.5f, 0f)
                }
                .pointerInput(Unit) {
                    detectVerticalDragGestures { _, dragAmount ->
                        if (dragAmount < -16f) dismissSmooth()
                    }
                }
                .clip(cardShape)
                .border(
                    width = 1.dp,
                    brush = Brush.verticalGradient(listOf(GlassHairlineTop, GlassHairlineBottom)),
                    shape = cardShape
                )
        ) {
            val hasAnimatedPro = com.ltm.dynamichyper.billing.LicenseManager.hasAccess(
                com.ltm.dynamichyper.billing.ProFeature.ANIMATED_IDLE_STYLES
            )
            when {
                forcedStyle == "weather" -> if (hasAnimatedPro) FullBleedWeatherScene(onOpenApp = onOpenApp) else LaunchedEffect(Unit) { onOpenApp() }
                forcedStyle == "battery_temp" -> if (hasAnimatedPro) FullBleedBatteryOrChargingScene(null, isChargingMode = false, onOpenApp = onOpenApp) else LaunchedEffect(Unit) { onOpenApp() }
                forcedStyle == "ram_usage" -> if (hasAnimatedPro) FullBleedRamScene(onOpenApp = onOpenApp) else LaunchedEffect(Unit) { onOpenApp() }
                forcedStyle == "system_perf" -> if (hasAnimatedPro) FullBleedSystemPerfScene(onOpenApp = onOpenApp) else LaunchedEffect(Unit) { onOpenApp() }
                forcedStyle == "network_speed" -> if (hasAnimatedPro) FullBleedNetworkScene(onOpenApp = onOpenApp) else LaunchedEffect(Unit) { onOpenApp() }
                forcedStyle == "clock_alarm" -> if (hasAnimatedPro) FullBleedClockScene(onOpenApp = onOpenApp) else LaunchedEffect(Unit) { onOpenApp() }
                busSnapshot != null -> {
                    val snap = busSnapshot!!
                    when (snap.kind) {
                        LiquidIslandStateBus.IslandKind.IDLE_WEATHER -> if (hasAnimatedPro) FullBleedWeatherScene(onOpenApp = onOpenApp) else LaunchedEffect(Unit) { onOpenApp() }
                        LiquidIslandStateBus.IslandKind.IDLE_BATTERY -> if (hasAnimatedPro) FullBleedBatteryOrChargingScene(snap, isChargingMode = false, onOpenApp = onOpenApp) else LaunchedEffect(Unit) { onOpenApp() }
                        LiquidIslandStateBus.IslandKind.IDLE_RAM -> if (hasAnimatedPro) FullBleedRamScene(onOpenApp = onOpenApp) else LaunchedEffect(Unit) { onOpenApp() }
                        LiquidIslandStateBus.IslandKind.IDLE_SYSTEM_PERF -> if (hasAnimatedPro) FullBleedSystemPerfScene(onOpenApp = onOpenApp) else LaunchedEffect(Unit) { onOpenApp() }
                        LiquidIslandStateBus.IslandKind.IDLE_NETWORK -> if (hasAnimatedPro) FullBleedNetworkScene(onOpenApp = onOpenApp) else LaunchedEffect(Unit) { onOpenApp() }
                        LiquidIslandStateBus.IslandKind.IDLE_CLOCK -> if (hasAnimatedPro) FullBleedClockScene(onOpenApp = onOpenApp) else LaunchedEffect(Unit) { onOpenApp() }
                        LiquidIslandStateBus.IslandKind.CHARGING -> FullBleedBatteryOrChargingScene(snap, isChargingMode = true, onOpenApp = onOpenApp)
                        LiquidIslandStateBus.IslandKind.MEDIA -> FullBleedMediaScene(snap, onDismiss = { dismissSmooth() })
                        LiquidIslandStateBus.IslandKind.NOTIFICATION -> FullBleedNotificationScene(snap, onDismiss = { dismissSmooth() })
                        LiquidIslandStateBus.IslandKind.NAVIGATION -> FullBleedNavigationScene(snap, onDismiss = { dismissSmooth() })
                        LiquidIslandStateBus.IslandKind.RIDE -> FullBleedRideScene(snap, onDismiss = { dismissSmooth() })
                        LiquidIslandStateBus.IslandKind.CALL -> FullBleedCallScene(snap, onDismiss = { dismissSmooth() })
                        else -> FullBleedSystemStatusScene(snap, onOpenApp = onOpenApp)
                    }
                }
                else -> if (hasAnimatedPro) FullBleedWeatherScene(onOpenApp = onOpenApp) else LaunchedEffect(Unit) { onOpenApp() }
            }

            // Thanh nắm thu gọn chuẩn Liquid Glass ở cạnh dưới (không chồng lên icon góc trên)
            Box(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 5.dp)
                    .width(42.dp)
                    .height(4.dp)
                    .clip(CircleShape)
                    .background(Color.White.copy(alpha = 0.38f))
                    .liquidPress(onClick = { dismissSmooth() })
            )
        }
    }
}
