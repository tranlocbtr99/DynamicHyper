package com.ltm.dynamichyper.ui.liquid

import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.IntSize
import com.ltm.dynamichyper.ui.theme.OceanGlowCyan
import kotlinx.coroutines.launch

/**
 * Hệ vật lý chuyển động chất lỏng thống nhất cho toàn bộ ứng dụng Dynamic Hyper.
 * Mọi animation đều dùng lò xo chất lỏng (Droplet / Mercury / Viscous) thay vì chuyển động cứng.
 */
object LiquidSprings {
    fun <T> droplet(): SpringSpec<T> = spring(
        dampingRatio = 0.42f,
        stiffness = 340f
    )

    fun <T> mercury(): SpringSpec<T> = spring(
        dampingRatio = 0.50f,
        stiffness = 300f
    )

    fun <T> viscous(): SpringSpec<T> = spring(
        dampingRatio = 0.65f,
        stiffness = 230f
    )

    val expandEnter: EnterTransition = fadeIn(animationSpec = tween(220)) +
        scaleIn(initialScale = 0.94f, animationSpec = spring(dampingRatio = 0.48f, stiffness = 310f)) +
        expandVertically(
            animationSpec = spring(dampingRatio = 0.56f, stiffness = 260f, visibilityThreshold = IntSize.VisibilityThreshold)
        )

    val expandExit: ExitTransition = fadeOut(animationSpec = tween(150)) +
        scaleOut(targetScale = 0.95f, animationSpec = tween(150)) +
        shrinkVertically(
            animationSpec = spring(dampingRatio = 0.72f, stiffness = 310f, visibilityThreshold = IntSize.VisibilityThreshold)
        )

    fun tabTransition(): ContentTransform {
        return (fadeIn(animationSpec = spring(dampingRatio = 0.68f, stiffness = 300f)) +
            scaleIn(initialScale = 0.94f, animationSpec = spring(dampingRatio = 0.46f, stiffness = 290f)))
            .togetherWith(
                fadeOut(animationSpec = tween(130)) +
                    scaleOut(targetScale = 1.035f, animationSpec = tween(130))
            )
    }
}

/**
 * Hiệu ứng chạm chất lỏng 3 lớp:
 * 1. Biến dạng giọt nước bảo toàn thể tích (nén dọc, phình ngang rồi bật nảy đàn hồi).
 * 2. Vòng sóng nước kép đồng tâm (Dual Water Ripple) lan tỏa từ chính xác điểm chạm ngón tay.
 * 3. Lóe sáng khúc xạ nhẹ tại điểm tiếp xúc.
 */
fun Modifier.liquidPress(
    enabled: Boolean = true,
    rippleColor: Color = OceanGlowCyan,
    scaleDown: Float = 0.915f,
    onClick: () -> Unit
): Modifier = composed {
    if (!enabled) return@composed this

    var isPressed by remember { mutableStateOf(false) }
    var rippleCenter by remember { mutableStateOf(Offset.Zero) }
    val rippleProgress = remember { Animatable(1f) }
    val scope = rememberCoroutineScope()
    val haptic = LocalHapticFeedback.current

    val scaleX by animateFloatAsState(
        targetValue = if (isPressed) (scaleDown + 0.135f).coerceAtMost(1.055f) else 1f,
        animationSpec = spring(dampingRatio = 0.38f, stiffness = 360f),
        label = "liquidPressX"
    )
    val scaleY by animateFloatAsState(
        targetValue = if (isPressed) scaleDown else 1f,
        animationSpec = spring(dampingRatio = 0.38f, stiffness = 310f),
        label = "liquidPressY"
    )

    this
        .graphicsLayer {
            this.scaleX = scaleX
            this.scaleY = scaleY
        }
        .drawWithContent {
            drawContent()
            val p = rippleProgress.value
            if (p < 0.99f) {
                val maxR = size.maxDimension * 0.95f
                val fade = (1f - p) * (1f - p)
                // Lóe sáng khúc xạ tại điểm chạm
                if (p < 0.45f) {
                    val flashAlpha = (1f - p / 0.45f) * 0.30f
                    val flashR = (maxR * 0.36f * (0.4f + p)).coerceAtLeast(10f)
                    drawCircle(
                        brush = Brush.radialGradient(
                            listOf(Color.White.copy(alpha = flashAlpha), rippleColor.copy(alpha = flashAlpha * 0.5f), Color.Transparent),
                            center = rippleCenter,
                            radius = flashR
                        ),
                        radius = flashR,
                        center = rippleCenter
                    )
                }
                // Vòng sóng chính
                drawCircle(
                    color = rippleColor.copy(alpha = fade * 0.52f),
                    radius = maxR * p,
                    center = rippleCenter,
                    style = Stroke(width = (3.8f * (1f - p) + 1f))
                )
                // Vòng sóng phụ đồng tâm chạy theo sau
                val p2 = ((p - 0.14f) / 0.86f).coerceIn(0f, 1f)
                if (p2 > 0f) {
                    val fade2 = (1f - p2) * (1f - p2)
                    drawCircle(
                        color = Color.White.copy(alpha = fade2 * 0.34f),
                        radius = maxR * 0.72f * p2,
                        center = rippleCenter,
                        style = Stroke(width = (2.4f * (1f - p2) + 0.7f))
                    )
                }
            }
        }
        .pointerInput(onClick) {
            detectTapGestures(
                onPress = { offset ->
                    rippleCenter = offset
                    isPressed = true
                    scope.launch {
                        rippleProgress.snapTo(0f)
                        rippleProgress.animateTo(
                            targetValue = 1f,
                            animationSpec = tween(durationMillis = 520, easing = FastOutSlowInEasing)
                        )
                    }
                    tryAwaitRelease()
                    isPressed = false
                },
                onTap = {
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    onClick()
                }
            )
        }
}
