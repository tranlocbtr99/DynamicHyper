package com.ltm.dynamichyper.ui.liquid

import android.graphics.RuntimeShader
import android.os.Build
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ShaderBrush
import com.ltm.dynamichyper.ui.theme.DarkBackground
import com.ltm.dynamichyper.ui.theme.OceanGlowCyan
import com.ltm.dynamichyper.ui.theme.OceanGlowDeep
import com.ltm.dynamichyper.ui.theme.OceanGlowPrimary
import kotlinx.coroutines.isActive

private const val OCEAN_LIQUID_AGSL = """
uniform float2 uResolution;
uniform float uTime;
uniform float2 uTouch;
uniform float uTouchAge;

float hash(float2 p) {
    return fract(sin(dot(p, float2(127.1, 311.7))) * 43758.5453123);
}

float noise(float2 p) {
    float2 i = floor(p);
    float2 f = fract(p);
    float2 u = f * f * (3.0 - 2.0 * f);
    return mix(
        mix(hash(i + float2(0.0, 0.0)), hash(i + float2(1.0, 0.0)), u.x),
        mix(hash(i + float2(0.0, 1.0)), hash(i + float2(1.0, 1.0)), u.x),
        u.y
    );
}

float fbm(float2 p) {
    float v = 0.0;
    float a = 0.5;
    for (int i = 0; i < 3; i++) {
        v += a * noise(p);
        p = p * 2.04 + float2(1.7, 9.2);
        a *= 0.5;
    }
    return v;
}

half4 main(float2 fragCoord) {
    float2 uv = fragCoord / max(uResolution, float2(1.0, 1.0));
    float aspect = uResolution.x / max(uResolution.y, 1.0);
    float2 p = float2((uv.x - 0.5) * aspect, uv.y - 0.5);

    float t = uTime * 0.18;
    float2 q = float2(
        fbm(p * 1.9 + float2(t, t * 0.7)),
        fbm(p * 1.9 + float2(-t * 0.6, t * 1.1) + float2(4.2, 1.3))
    );
    float f = fbm(p * 2.2 + q * 1.35 + float2(t * 0.35, -t * 0.25));

    // Deep ocean base -> sapphire -> luminous cyan caustic veins
    float3 deep = float3(0.012, 0.032, 0.072);
    float3 mid  = float3(0.025, 0.115, 0.245);
    float3 glow = float3(0.040, 0.518, 1.000);
    float3 cyan = float3(0.000, 0.824, 1.000);

    float3 col = mix(deep, mid, smoothstep(0.18, 0.78, f));
    float caustic = pow(clamp(f, 0.0, 1.0), 2.8);
    col += glow * caustic * 0.36;
    col += cyan * pow(clamp(q.x * q.y * 1.6, 0.0, 1.0), 3.0) * 0.22;

    // Soft top & bottom ambient glow so hero island & bottom dock refract light
    float topGlow = exp(-length(float2(uv.x - 0.30, uv.y - 0.10) * float2(1.3, 1.8)) * 2.2);
    float botGlow = exp(-length(float2(uv.x - 0.55, uv.y - 0.94) * float2(1.1, 2.2)) * 2.4);
    col += glow * topGlow * 0.18 + cyan * botGlow * 0.12;

    // Interactive touch water-ripple wave
    if (uTouchAge >= 0.0 && uTouchAge < 1.6) {
        float2 tp = (fragCoord - uTouch) / max(min(uResolution.x, uResolution.y), 1.0);
        float dist = length(tp);
        float radius = uTouchAge * 0.85;
        float ring = exp(-pow((dist - radius) * 14.0, 2.0));
        float fade = (1.0 - uTouchAge / 1.6);
        col += cyan * ring * fade * fade * 0.26;
    }

    return half4(clamp(col, 0.0, 1.0), 1.0);
}
"""

/**
 * Nền chất lỏng đại dương chạy trực tiếp trên GPU bằng AGSL RuntimeShader (Android 13+).
 * Hỗ trợ gợn sóng ánh sáng lan tỏa từ điểm chạm ngón tay phía sau lớp kính mờ.
 */
@Composable
fun LiquidShaderBackground(
    modifier: Modifier = Modifier,
    touchOrigin: Offset = Offset.Unspecified,
    touchTriggerId: Long = 0L
) {
    var timeSec by remember { mutableFloatStateOf(0f) }
    var lastTouchTimeSec by remember { mutableFloatStateOf(-10f) }
    var activeTouchPos by remember { mutableStateOf(Offset.Zero) }

    LaunchedEffect(touchTriggerId) {
        if (touchTriggerId > 0L && touchOrigin != Offset.Unspecified) {
            activeTouchPos = touchOrigin
            lastTouchTimeSec = timeSec
        }
    }

    LaunchedEffect(Unit) {
        val startNanos = withFrameNanos { it }
        while (isActive) {
            withFrameNanos { now ->
                timeSec = (now - startNanos) / 1_000_000_000f
            }
            val touchAge = if (lastTouchTimeSec >= 0f) (timeSec - lastTouchTimeSec) else -1f
            // Khi đang có gợn sóng chạm (< 1.5s) chạy full refresh rate; lúc nền trôi chậm giữ ~24fps để Haze không phải re-blur 120 lần/giây
            if (touchAge !in 0f..1.5f) {
                kotlinx.coroutines.delay(40L)
            }
        }
    }

    val shader = remember {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            try {
                RuntimeShader(OCEAN_LIQUID_AGSL)
            } catch (_: Throwable) {
                null
            }
        } else {
            null
        }
    }

    if (shader != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        val brush = remember(shader) { ShaderBrush(shader) }
        Canvas(
            modifier = modifier
                .fillMaxSize()
                .background(DarkBackground)
        ) {
            shader.setFloatUniform("uResolution", size.width, size.height)
            shader.setFloatUniform("uTime", timeSec)
            shader.setFloatUniform("uTouch", activeTouchPos.x, activeTouchPos.y)
            val touchAge = if (lastTouchTimeSec >= 0f) (timeSec - lastTouchTimeSec) else -1f
            shader.setFloatUniform("uTouchAge", touchAge)
            drawRect(brush = brush)
        }
    } else {
        // Fallback mượt cho preview / môi trường không có AGSL
        Canvas(
            modifier = modifier
                .fillMaxSize()
                .background(DarkBackground)
        ) {
            val w = size.width
            val h = size.height
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(OceanGlowPrimary.copy(alpha = 0.24f), OceanGlowDeep.copy(alpha = 0.08f), Color.Transparent),
                    center = Offset(w * 0.25f, h * 0.14f),
                    radius = w * 0.85f
                ),
                radius = w * 0.85f,
                center = Offset(w * 0.25f, h * 0.14f)
            )
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(OceanGlowCyan.copy(alpha = 0.16f), Color.Transparent),
                    center = Offset(w * 0.78f, h * 0.48f),
                    radius = w * 0.75f
                ),
                radius = w * 0.75f,
                center = Offset(w * 0.78f, h * 0.48f)
            )
        }
    }
}
