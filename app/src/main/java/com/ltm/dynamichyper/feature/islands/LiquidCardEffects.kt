package com.ltm.dynamichyper.feature.islands

import android.content.Context
import android.graphics.RuntimeShader
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Build
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.isActive

private const val LIQUID_CARD_AGSL = """
uniform float2 uResolution;
uniform float uTime;
uniform float uTiltX;
uniform float2 uTouch;
uniform float uTouchAge;
uniform float3 uBaseColor;
uniform float3 uAccentA;
uniform float3 uAccentB;

float hash(float2 p) {
    return fract(sin(dot(p, float2(127.1, 311.7))) * 43758.5453);
}

float noise(float2 p) {
    float2 i = floor(p);
    float2 f = fract(p);
    float2 u = f * f * (3.0 - 2.0 * f);
    return mix(
        mix(hash(i), hash(i + float2(1.0, 0.0)), u.x),
        mix(hash(i + float2(0.0, 1.0)), hash(i + float2(1.0, 1.0)), u.x),
        u.y
    );
}

float fbm(float2 p) {
    float v = 0.0;
    float a = 0.5;
    for (int i = 0; i < 3; i++) {
        v += a * noise(p);
        p = p * 2.05 + float2(1.9, 7.3);
        a *= 0.5;
    }
    return v;
}

half4 main(float2 fragCoord) {
    float2 res = max(uResolution, float2(1.0, 1.0));
    float2 uv = fragCoord / res;
    float aspect = res.x / res.y;
    float2 p = float2((uv.x - 0.5) * aspect, uv.y - 0.5);

    float t = uTime * 0.42;
    float2 tiltShift = float2(uTiltX * 0.28, abs(uTiltX) * 0.08);
    float2 q = float2(
        fbm(p * 2.3 + float2(t, t * 0.65) + tiltShift),
        fbm(p * 2.3 + float2(-t * 0.55, t * 0.95) + float2(3.7, 1.4))
    );
    float f = fbm(p * 2.8 + q * 1.45 + float2(t * 0.25, -t * 0.30));

    float3 col = mix(uBaseColor, uAccentA * 0.48, smoothstep(0.20, 0.82, f));
    float caustics = pow(clamp(f, 0.0, 1.0), 2.5);
    col += uAccentA * caustics * 0.34;
    col += uAccentB * pow(clamp(q.x * q.y * 1.85, 0.0, 1.0), 2.6) * 0.30;

    // Top specular liquid glass sheen shifting smoothly with device tilt
    float sheenCenter = clamp(0.5 + uTiltX * 0.35, 0.12, 0.88);
    float topSheen = exp(-pow((uv.x - sheenCenter) * 2.4, 2.0)) * exp(-uv.y * 5.8);
    col += float3(0.95, 0.98, 1.0) * topSheen * 0.26;

    // Subtle chromatic liquid rim highlight near edges
    float edgeX = min(uv.x, 1.0 - uv.x);
    float edgeY = min(uv.y, 1.0 - uv.y);
    float edge = exp(-min(edgeX * aspect, edgeY) * 18.0);
    col += mix(uAccentA, uAccentB, uv.x) * edge * 0.22;

    // Interactive touch water-ripple wave
    if (uTouchAge >= 0.0 && uTouchAge < 1.35) {
        float2 tp = (fragCoord - uTouch) / max(min(res.x, res.y), 1.0);
        float dist = length(tp);
        float radius = uTouchAge * 1.45;
        float ring = exp(-pow((dist - radius) * 11.0, 2.0));
        float fade = 1.0 - (uTouchAge / 1.35);
        col += mix(float3(1.0), uAccentB, 0.45) * ring * fade * fade * 0.42;
    }

    return half4(clamp(col, 0.0, 1.0), 1.0);
}
"""

/**
 * Nền Kính Lỏng 3.0 chạy trực tiếp trên GPU bằng AGSL RuntimeShader (Android 13+, 120fps):
 * - Khúc xạ ánh sáng caustics mềm mại theo màu chủ đạo của từng cảnh.
 * - Vệt phản quang kính đỉnh trượt mượt theo cảm biến nghiêng trọng lực (`tiltX`).
 * - Sóng gợn nước lan tỏa từ điểm chạm ngón tay (`touchPos` / `touchTriggerId`).
 */
@Composable
fun LiquidCardAgslBackdrop(
    baseColor: Color,
    accentA: Color,
    accentB: Color,
    tiltX: Float = 0f,
    touchPos: Offset = Offset.Unspecified,
    touchTriggerId: Long = 0L,
    modifier: Modifier = Modifier
) {
    var timeSec by remember { mutableFloatStateOf(0f) }
    var lastTouchTimeSec by remember { mutableFloatStateOf(-10f) }
    var activeTouchPos by remember { mutableStateOf(Offset.Zero) }

    LaunchedEffect(touchTriggerId) {
        if (touchTriggerId > 0L && touchPos != Offset.Unspecified) {
            activeTouchPos = touchPos
            lastTouchTimeSec = timeSec
        }
    }

    LaunchedEffect(Unit) {
        val startNanos = withFrameNanos { it }
        while (isActive) {
            withFrameNanos { now ->
                timeSec = (now - startNanos) / 1_000_000_000f
            }
        }
    }

    val shader = remember {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            try {
                RuntimeShader(LIQUID_CARD_AGSL)
            } catch (_: Throwable) {
                null
            }
        } else null
    }

    if (shader != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        val brush = remember(shader) { ShaderBrush(shader) }
        Canvas(modifier = modifier.fillMaxSize()) {
            shader.setFloatUniform("uResolution", size.width, size.height)
            shader.setFloatUniform("uTime", timeSec)
            shader.setFloatUniform("uTiltX", tiltX.coerceIn(-1f, 1f))
            shader.setFloatUniform("uTouch", activeTouchPos.x, activeTouchPos.y)
            val touchAge = if (lastTouchTimeSec >= 0f) (timeSec - lastTouchTimeSec) else -1f
            shader.setFloatUniform("uTouchAge", touchAge)
            shader.setFloatUniform("uBaseColor", baseColor.red, baseColor.green, baseColor.blue)
            shader.setFloatUniform("uAccentA", accentA.red, accentA.green, accentA.blue)
            shader.setFloatUniform("uAccentB", accentB.red, accentB.green, accentB.blue)
            drawRect(brush = brush)
        }
    } else {
        Canvas(modifier = modifier.fillMaxSize()) {
            drawRect(Brush.verticalGradient(listOf(baseColor, accentA.copy(alpha = 0.25f), baseColor)))
        }
    }
}

/**
 * Đọc góc nghiêng ngang của điện thoại (`-1f .. 1f`) qua `Sensor.TYPE_GRAVITY` (fallback `TYPE_ACCELEROMETER`).
 * Chỉ kích hoạt khi thẻ bung đang hiển thị và tự động hủy đăng ký ngay trong `onDispose` -> 0% hao pin nền.
 */
@Composable
fun rememberDeviceTiltX(): Float {
    val context = LocalContext.current
    var smoothedTilt by remember { mutableFloatStateOf(0f) }

    DisposableEffect(context) {
        val sm = context.getSystemService(Context.SENSOR_SERVICE) as? SensorManager
        val sensor = sm?.getDefaultSensor(Sensor.TYPE_GRAVITY)
            ?: sm?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
        if (sm == null || sensor == null) {
            return@DisposableEffect onDispose {}
        }
        val listener = object : SensorEventListener {
            override fun onSensorChanged(event: SensorEvent?) {
                val gx = event?.values?.getOrNull(0) ?: return
                // Chuẩn hóa gx (-9.8 .. 9.8) -> (-1f .. 1f) với bộ lọc mượt low-pass
                val norm = (-gx / 6.5f).coerceIn(-1f, 1f)
                smoothedTilt = smoothedTilt * 0.82f + norm * 0.18f
            }

            override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
        }
        try {
            sm.registerListener(listener, sensor, SensorManager.SENSOR_DELAY_UI)
        } catch (_: Throwable) {}
        onDispose {
            try {
                sm.unregisterListener(listener)
            } catch (_: Throwable) {}
        }
    }
    return smoothedTilt
}
