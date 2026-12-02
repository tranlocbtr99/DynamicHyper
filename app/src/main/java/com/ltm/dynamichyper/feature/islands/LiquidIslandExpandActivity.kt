package com.ltm.dynamichyper.feature.islands

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import com.ltm.dynamichyper.MainActivity
import com.ltm.dynamichyper.ui.liquid.LiquidSprings
import com.ltm.dynamichyper.ui.theme.DynamicHyperTheme
import com.ltm.dynamichyper.ui.theme.GlassHairlineBottom
import com.ltm.dynamichyper.ui.theme.GlassHairlineTop
import com.ltm.dynamichyper.ui.theme.OceanGlowPrimary
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Thẻ Bung Kính Lỏng Hoạt Ảnh Toàn Thẻ 60/120fps cho TẤT CẢ Các Loại Đảo.
 * Bung phình đàn hồi như giọt nước trực tiếp từ tâm nốt ruồi camera (`TransformOrigin(0.5f, 0f)`).
 */
class LiquidIslandExpandActivity : ComponentActivity() {

    companion object {
        const val EXTRA_STYLE = "extra_idle_style"
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        LiquidIslandStateBus.isExpandCardOpen = true
        IslandTapInterceptor.detachNow(this)

        val forcedStyle = intent?.getStringExtra(EXTRA_STYLE)

        setContent {
            DynamicHyperTheme {
                UniversalLiquidExpandContainer(
                    forcedStyle = forcedStyle,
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

    override fun onDestroy() {
        super.onDestroy()
        LiquidIslandStateBus.isExpandCardOpen = false
        IslandTapInterceptor.sync(this)
    }

    private fun finishClean() {
        LiquidIslandStateBus.isExpandCardOpen = false
        finish()
        @Suppress("DEPRECATION")
        overridePendingTransition(0, 0)
    }
}

@Composable
private fun UniversalLiquidExpandContainer(
    forcedStyle: String?,
    onDismiss: () -> Unit,
    onOpenApp: () -> Unit
) {
    val busSnapshot by LiquidIslandStateBus.current.collectAsState()
    var visible by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(Unit) { visible = true }

    val scale by animateFloatAsState(
        targetValue = if (visible) 1f else 0.30f,
        animationSpec = LiquidSprings.droplet(),
        label = "universalExpandScale"
    )
    val alpha by animateFloatAsState(
        targetValue = if (visible) 1f else 0f,
        animationSpec = tween(170),
        label = "universalExpandAlpha"
    )

    fun dismissSmooth() {
        scope.launch {
            visible = false
            delay(165)
            onDismiss()
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.32f * alpha))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null
            ) { dismissSmooth() }
            .statusBarsPadding()
            .padding(horizontal = 14.dp, vertical = 8.dp),
        contentAlignment = Alignment.TopCenter
    ) {
        val cardShape = RoundedCornerShape(34.dp)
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
                        if (dragAmount < -18f) dismissSmooth()
                    }
                }
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null
                ) { /* consume */ }
                .shadow(28.dp, cardShape, ambientColor = OceanGlowPrimary.copy(alpha = 0.45f), spotColor = Color.Black)
                .clip(cardShape)
                .border(
                    width = 1.dp,
                    brush = Brush.verticalGradient(listOf(GlassHairlineTop, GlassHairlineBottom)),
                    shape = cardShape
                )
        ) {
            when {
                forcedStyle == "weather" -> FullBleedWeatherScene(onOpenApp = onOpenApp)
                forcedStyle == "battery_temp" -> FullBleedBatteryOrChargingScene(null, isChargingMode = false, onOpenApp = onOpenApp)
                forcedStyle == "ram_usage" -> FullBleedRamScene(onOpenApp = onOpenApp)
                busSnapshot != null -> {
                    val snap = busSnapshot!!
                    when (snap.kind) {
                        LiquidIslandStateBus.IslandKind.IDLE_WEATHER -> FullBleedWeatherScene(onOpenApp = onOpenApp)
                        LiquidIslandStateBus.IslandKind.IDLE_BATTERY -> FullBleedBatteryOrChargingScene(snap, isChargingMode = false, onOpenApp = onOpenApp)
                        LiquidIslandStateBus.IslandKind.IDLE_RAM -> FullBleedRamScene(onOpenApp = onOpenApp)
                        LiquidIslandStateBus.IslandKind.CHARGING -> FullBleedBatteryOrChargingScene(snap, isChargingMode = true, onOpenApp = onOpenApp)
                        LiquidIslandStateBus.IslandKind.MEDIA -> FullBleedMediaScene(snap, onDismiss = { dismissSmooth() })
                        LiquidIslandStateBus.IslandKind.NOTIFICATION -> FullBleedNotificationScene(snap, onDismiss = { dismissSmooth() })
                        LiquidIslandStateBus.IslandKind.CALL -> FullBleedCallScene(snap, onDismiss = { dismissSmooth() })
                        else -> FullBleedSystemStatusScene(snap, onOpenApp = onOpenApp)
                    }
                }
                else -> FullBleedWeatherScene(onOpenApp = onOpenApp)
            }
        }
    }
}
