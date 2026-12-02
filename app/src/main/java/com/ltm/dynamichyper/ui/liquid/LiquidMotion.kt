package com.ltm.dynamichyper.ui.liquid

import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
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
        dampingRatio = 0.46f,
        stiffness = 360f
    )

    fun <T> mercury(): SpringSpec<T> = spring(
        dampingRatio = 0.56f,
        stiffness = 310f
    )

    fun <T> viscous(): SpringSpec<T> = spring(
        dampingRatio = 0.70f,
        stiffness = 240f
    )

    val expandEnter: EnterTransition = fadeIn(animationSpec = tween(220)) +
        expandVertically(
            animationSpec = spring(dampingRatio = 0.68f, stiffness = 260f, visibilityThreshold = IntSize.VisibilityThreshold)
        )

    val expandExit: ExitTransition = fadeOut(animationSpec = tween(160)) +
        shrinkVertically(
            animationSpec = spring(dampingRatio = 0.78f, stiffness = 320f, visibilityThreshold = IntSize.VisibilityThreshold)
        )

    fun tabTransition(): ContentTransform {
        return (fadeIn(animationSpec = spring(dampingRatio = 0.72f, stiffness = 320f)) +
            scaleIn(initialScale = 0.96f, animationSpec = spring(dampingRatio = 0.54f, stiffness = 300f)))
            .togetherWith(
                fadeOut(animationSpec = tween(130)) +
                    scaleOut(targetScale = 1.025f, animationSpec = tween(130))
            )
    }
}

/**
 * Hiệu ứng chạm chất lỏng 2 lớp:
 * 1. Biến dạng giọt nước đàn hồi (nén dọc, phình ngang nhẹ rồi bật nảy).
 * 2. Vòng sóng nước phát sáng lan tỏa từ chính xác điểm chạm ngón tay.
 */
fun Modifier.liquidPress(
    enabled: Boolean = true,
    rippleColor: Color = OceanGlowCyan,
    scaleDown: Float = 0.935f,
    onClick: () -> Unit
): Modifier = composed {
    if (!enabled) return@composed this

    var isPressed by remember { mutableStateOf(false) }
    var rippleCenter by remember { mutableStateOf(Offset.Zero) }
    val rippleProgress = remember { Animatable(1f) }
    val scope = rememberCoroutineScope()
    val haptic = LocalHapticFeedback.current

    val scaleX by animateFloatAsState(
        targetValue = if (isPressed) (scaleDown + 0.085f).coerceAtMost(1.035f) else 1f,
        animationSpec = spring(dampingRatio = 0.44f, stiffness = 390f),
        label = "liquidPressX"
    )
    val scaleY by animateFloatAsState(
        targetValue = if (isPressed) scaleDown else 1f,
        animationSpec = spring(dampingRatio = 0.44f, stiffness = 340f),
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
                val maxR = size.maxDimension * 0.9f
                val alpha = (1f - p) * (1f - p) * 0.42f
                drawCircle(
                    color = rippleColor.copy(alpha = alpha),
                    radius = maxR * p,
                    center = rippleCenter,
                    style = Stroke(width = (3.5f * (1f - p) + 1f))
                )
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
                            animationSpec = tween(durationMillis = 480, easing = FastOutSlowInEasing)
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
