package com.ltm.dynamichyper.feature.islands

import android.app.ActivityManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.provider.Settings
import android.widget.Toast
import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ltm.dynamichyper.feature.weather.WeatherManager
import com.ltm.dynamichyper.ui.liquid.LiquidActionPill
import com.ltm.dynamichyper.ui.liquid.liquidPress
import com.ltm.dynamichyper.ui.theme.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

// =================================================================================
// 1. THỜI TIẾT — FULL-BLEED LIQUID GLASS 3.0 LIVING SKY (AGSL + TILT + 120FPS)
// =================================================================================
@Composable
fun FullBleedWeatherScene(
    tiltX: Float = 0f,
    touchPos: Offset = Offset.Unspecified,
    touchTriggerId: Long = 0L,
    onOpenApp: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var weather by remember { mutableStateOf(WeatherManager.currentData) }
    var isRefreshing by remember { mutableStateOf(false) }

    val anim = rememberInfiniteTransition(label = "skyCinema")
    val phase by anim.animateFloat(
        initialValue = 0f,
        targetValue = (2.0 * PI).toFloat(),
        animationSpec = infiniteRepeatable(tween(6400, easing = LinearEasing), RepeatMode.Restart),
        label = "skyPhase"
    )
    val rainCycle by anim.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(900, easing = LinearEasing), RepeatMode.Restart),
        label = "rainCycle"
    )

    val code = weather.weatherCode
    val isRain = code in 51..67 || code in 80..82 || code >= 95
    val isStorm = code >= 95
    val isSunny = code <= 2

    val baseSky = when {
        isStorm -> Color(0xFF060E1F)
        isRain -> Color(0xFF07162B)
        isSunny -> Color(0xFF082047)
        else -> Color(0xFF0A1B33)
    }
    val accentSkyA = when {
        isStorm -> Color(0xFF38BDF8)
        isRain -> Color(0xFF0EA5E9)
        isSunny -> Color(0xFF0A84FF)
        else -> Color(0xFF38BDF8)
    }
    val accentSkyB = when {
        isStorm -> Color(0xFFA78BFA)
        isRain -> Color(0xFF67E8F9)
        isSunny -> Color(0xFFFFD60A)
        else -> Color(0xFF93C5FD)
    }

    Box(modifier = Modifier.fillMaxWidth().height(142.dp)) {
        // Lớp nền kính lỏng AGSL chạy GPU 120fps + khúc xạ nghiêng + sóng chạm
        LiquidCardAgslBackdrop(
            baseColor = baseSky,
            accentA = accentSkyA,
            accentB = accentSkyB,
            tiltX = tiltX,
            touchPos = touchPos,
            touchTriggerId = touchTriggerId
        )

        // Lớp hoạt ảnh bầu trời parallax nổi trên mặt kính lỏng
        Canvas(modifier = Modifier.fillMaxSize()) {
            val w = size.width
            val h = size.height

            if (isSunny) {
                val sunCenter = Offset(w * (0.78f + tiltX * 0.06f), h * 0.28f)
                val pulse = 1f + sin(phase) * 0.08f
                drawCircle(
                    brush = Brush.radialGradient(
                        listOf(Color(0xC8FFE57F), Color(0x50FF9F0A), Color.Transparent),
                        center = sunCenter,
                        radius = w * 0.42f * pulse
                    ),
                    radius = w * 0.42f * pulse,
                    center = sunCenter
                )
                for (i in 0 until 12) {
                    val ang = phase * 0.30f + i * (PI.toFloat() / 6f)
                    val r1 = 24f
                    val r2 = if (i % 2 == 0) 62f else 44f
                    drawLine(
                        color = Color(0x66FFF3B0),
                        start = Offset(sunCenter.x + cos(ang) * r1, sunCenter.y + sin(ang) * r1),
                        end = Offset(sunCenter.x + cos(ang) * r2, sunCenter.y + sin(ang) * r2),
                        strokeWidth = if (i % 2 == 0) 3.2f else 1.8f,
                        cap = StrokeCap.Round
                    )
                }
                drawCircle(
                    brush = Brush.radialGradient(listOf(Color(0xFFFFF8D6), Color(0xFFFFD60A)), center = sunCenter, radius = 21f),
                    radius = 21f,
                    center = sunCenter
                )
                for (i in 0 until 7) {
                    val bx = w * (0.12f + i * 0.13f) + sin(phase + i * 1.1f) * 14f + tiltX * 14f
                    val by = h * (0.20f + (i % 3) * 0.22f) + cos(phase * 0.8f + i) * 9f
                    drawCircle(Color.White.copy(alpha = 0.18f), radius = 3.5f + (i % 3) * 2.5f, center = Offset(bx, by))
                }
            }

            // Lớp mây lụa 3 tầng trôi chéo theo góc nghiêng
            val cloudAlpha = if (isSunny) 0.18f else if (isRain) 0.30f else 0.26f
            for (layer in 0..2) {
                val drift = sin(phase * (0.65f + layer * 0.25f) + layer * 2.1f) * 28f + tiltX * (12f + layer * 8f)
                val cy = h * (0.18f + layer * 0.14f)
                val cx = w * (0.26f + layer * 0.28f) + drift
                drawOval(
                    brush = Brush.radialGradient(
                        listOf(Color.White.copy(alpha = cloudAlpha), Color.Transparent),
                        center = Offset(cx, cy),
                        radius = w * 0.34f
                    ),
                    topLeft = Offset(cx - w * 0.32f, cy - 28f),
                    size = Size(w * 0.64f, 56f)
                )
            }

            if (isRain) {
                for (i in 0 until 24) {
                    val depth = (i % 3) + 1
                    val speed = 0.7f + depth * 0.35f
                    val p = ((rainCycle * speed) + i * 0.173f) % 1f
                    val rx = ((i * 0.137f + 0.05f) % 0.92f) * w - p * (12f * depth) + tiltX * 12f
                    val ry = p * (h + 22f) - 16f
                    val len = 9f + depth * 6f
                    drawLine(
                        color = OceanGlowCyan.copy(alpha = 0.22f + depth * 0.18f),
                        start = Offset(rx, ry),
                        end = Offset(rx - 3.2f, ry + len),
                        strokeWidth = 1.2f + depth * 0.65f,
                        cap = StrokeCap.Round
                    )
                    if (p > 0.86f) {
                        val rp = (p - 0.86f) / 0.14f
                        drawOval(
                            color = OceanGlowCyan.copy(alpha = (1f - rp) * 0.42f),
                            topLeft = Offset(rx - 16f * rp, h - 7f - 3.5f * rp),
                            size = Size(32f * rp, 7f * rp),
                            style = Stroke(width = 1.5f)
                        )
                    }
                }
                if (isStorm && sin(phase * 4f) > 0.90f) {
                    drawRect(Color.White.copy(alpha = 0.18f))
                }
            }
        }

        // Nội dung kính nổi gọn gàng
        Column(
            modifier = Modifier.fillMaxSize().padding(start = 14.dp, end = 14.dp, top = 12.dp, bottom = 14.dp),
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.Top) {
                Column {
                    Text(
                        text = weather.city.uppercase(),
                        color = OceanGlowCyan.copy(alpha = 0.9f),
                        fontSize = 9.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        letterSpacing = 1.sp
                    )
                    Row(verticalAlignment = Alignment.Bottom) {
                        Text(
                            text = "${weather.temp}°",
                            color = Color.White,
                            fontSize = 34.sp,
                            fontWeight = FontWeight.Light,
                            lineHeight = 36.sp
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = weather.condition,
                            color = Color.White.copy(alpha = 0.92f),
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier.padding(bottom = 5.dp)
                        )
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    SceneCornerIcon(Icons.Default.Refresh, if (isRefreshing) OceanGlowCyan else Color.White) {
                        scope.launch {
                            isRefreshing = true
                            WeatherManager.fetchWeatherDirect()
                            weather = WeatherManager.currentData
                            isRefreshing = false
                        }
                    }
                    SceneCornerIcon(Icons.AutoMirrored.Filled.OpenInNew, Color.White.copy(alpha = 0.85f), onOpenApp)
                }
            }

            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                FrostedMetricChip("Cảm giác", "${weather.apparentTemp}°C", Modifier.weight(1f))
                FrostedMetricChip("Độ ẩm", "${weather.humidity}%", Modifier.weight(1f))
                FrostedMetricChip("Thấp / Cao", "${weather.tempMin}°–${weather.tempMax}°", Modifier.weight(1f))
            }
        }
    }
}

// =================================================================================
// 2. PIN & SẠC PIN — LIQUID GLASS 3.0 ENERGY CHAMBER (AGSL + TILT GRAVITY SLOSH + W/mAh/SoH)
// =================================================================================
@Composable
fun FullBleedBatteryOrChargingScene(
    snapshot: LiquidIslandStateBus.IslandSnapshot?,
    isChargingMode: Boolean,
    tiltX: Float = 0f,
    touchPos: Offset = Offset.Unspecified,
    touchTriggerId: Long = 0L,
    onOpenApp: () -> Unit
) {
    val context = LocalContext.current
    var deep by remember {
        mutableStateOf(
            HardwareTelemetryProvider.DeepBatterySnapshot(
                percent = snapshot?.percent?.takeIf { it >= 0 } ?: 80,
                isCharging = isChargingMode,
                tempC = 34,
                voltageMv = 4000,
                currentMa = 0,
                powerWatts = 0.0,
                chargeCounterMah = null,
                sohPercent = null
            )
        )
    }

    LaunchedEffect(Unit) {
        while (isActive) {
            deep = withContext(Dispatchers.IO) { HardwareTelemetryProvider.readDeepBattery(context) }
            delay(1300)
        }
    }

    val batteryPct = deep.percent
    val tempC = deep.tempC
    val isCharging = isChargingMode || deep.isCharging

    val primaryColor = when {
        isChargingMode && (snapshot?.wattage ?: 0.0) >= 60.0 -> Color(0xFFFF5E3A)
        isChargingMode && (snapshot?.wattage ?: 0.0) >= 28.0 -> AppleOrange
        tempC > 42 -> CoralRed
        tempC >= 38 -> AppleOrange
        else -> AppleGreen
    }
    val secondaryColor = when {
        isChargingMode && (snapshot?.wattage ?: 0.0) >= 60.0 -> Color(0xFFFF2A6D)
        isChargingMode && (snapshot?.wattage ?: 0.0) >= 28.0 -> AppleYellow
        tempC > 42 -> Color(0xFFFF2D55)
        else -> OceanGlowCyan
    }

    val anim = rememberInfiniteTransition(label = "liquidChamber")
    val wavePhase by anim.animateFloat(
        initialValue = 0f,
        targetValue = (2.0 * PI).toFloat(),
        animationSpec = infiniteRepeatable(tween(if (isCharging) 1500 else 2200, easing = LinearEasing), RepeatMode.Restart),
        label = "chamberWave"
    )
    val bubbleCycle by anim.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(if (isCharging) 1200 else 2100, easing = LinearEasing), RepeatMode.Restart),
        label = "chamberBubbles"
    )

    val waveBackPath = remember { Path() }
    val waveMidPath = remember { Path() }
    val frontPath = remember { Path() }
    val rimPath = remember { Path() }

    Box(modifier = Modifier.fillMaxWidth().height(142.dp)) {
        LiquidCardAgslBackdrop(
            baseColor = Color(0xFF050F1E),
            accentA = primaryColor,
            accentB = secondaryColor,
            tiltX = tiltX,
            touchPos = touchPos,
            touchTriggerId = touchTriggerId
        )

        // 3 lớp sóng chất lỏng NGHIÊNG THEO TRỌNG LỰC THẬT (tiltX) + viền meniscus bạc + bong bóng khí
        Canvas(modifier = Modifier.fillMaxSize()) {
            val w = size.width
            val h = size.height
            val fillRatio = (batteryPct / 100f).coerceIn(0.20f, 0.85f)
            val baseY = h * (1f - fillRatio)
            val tiltSlope = tiltX * 0.16f

            fun tiltedWaveY(x: Float, yOff: Float, phaseShift: Float, freq: Float, amp: Float): Float {
                val gravityTilt = (x - w * 0.5f) * tiltSlope
                return baseY + yOff + gravityTilt + sin(phaseShift + x * freq) * amp
            }

            // Sóng sâu
            waveBackPath.reset()
            waveBackPath.moveTo(0f, h)
            var x = 0
            while (x <= w.toInt()) {
                waveBackPath.lineTo(x.toFloat(), tiltedWaveY(x.toFloat(), -5f, wavePhase * 0.8f + 2.4f, 0.015f, 9f))
                x += 12
            }
            waveBackPath.lineTo(w, h)
            waveBackPath.close()
            drawPath(waveBackPath, secondaryColor.copy(alpha = 0.24f))

            // Sóng giữa
            waveMidPath.reset()
            waveMidPath.moveTo(0f, h)
            x = 0
            while (x <= w.toInt()) {
                waveMidPath.lineTo(x.toFloat(), tiltedWaveY(x.toFloat(), 0f, wavePhase + 1.1f, 0.020f, 7.5f))
                x += 12
            }
            waveMidPath.lineTo(w, h)
            waveMidPath.close()
            drawPath(waveMidPath, primaryColor.copy(alpha = 0.38f))

            // Sóng chính + meniscus highlight
            frontPath.reset()
            rimPath.reset()
            frontPath.moveTo(0f, h)
            x = 0
            while (x <= w.toInt()) {
                val fy = tiltedWaveY(x.toFloat(), 2f, wavePhase * 1.25f, 0.023f, 6.5f)
                frontPath.lineTo(x.toFloat(), fy)
                if (x == 0) rimPath.moveTo(0f, fy) else rimPath.lineTo(x.toFloat(), fy)
                x += 12
            }
            frontPath.lineTo(w, h)
            frontPath.close()
            drawPath(
                frontPath,
                Brush.verticalGradient(
                    listOf(primaryColor.copy(alpha = 0.72f), secondaryColor.copy(alpha = 0.44f), Color(0xBB04101F)),
                    startY = baseY - 14f,
                    endY = h
                )
            )
            drawPath(rimPath, Color.White.copy(alpha = 0.58f), style = Stroke(width = 2.2f))

            val bubbleCount = if (isCharging) 18 else 10
            for (i in 0 until bubbleCount) {
                val p = (bubbleCycle + i * (1f / bubbleCount)) % 1f
                val bx = w * ((i * 0.193f + 0.06f) % 0.88f) + sin(wavePhase + i) * 7f - tiltX * 14f * p
                val by = h - p * (h - baseY + 12f)
                val r = 2.0f + (i % 4) * 1.5f
                drawCircle(
                    color = Color.White.copy(alpha = (1f - p) * (if (isCharging) 0.72f else 0.38f)),
                    radius = r,
                    center = Offset(bx, by)
                )
            }
        }

        val liveWattLabel = when {
            isChargingMode && (snapshot?.wattage ?: 0.0) > 0.5 -> String.format(Locale.US, "+%.1fW", snapshot!!.wattage)
            kotlin.math.abs(deep.powerWatts) >= 0.2 -> String.format(Locale.US, "%+.1fW", deep.powerWatts)
            else -> "${tempC}°C"
        }

        Column(
            modifier = Modifier.fillMaxSize().padding(start = 14.dp, end = 14.dp, top = 12.dp, bottom = 14.dp),
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.Top) {
                Column {
                    Text(
                        text = if (isChargingMode) (snapshot?.tierName?.ifBlank { "ĐANG SẠC NĂNG LƯỢNG" } ?: "ĐANG SẠC").uppercase()
                        else "NĂNG LƯỢNG & CÔNG SUẤT PIN",
                        color = secondaryColor,
                        fontSize = 9.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        letterSpacing = 1.sp
                    )
                    Row(verticalAlignment = Alignment.Bottom) {
                        Text(
                            text = "$batteryPct%",
                            color = Color.White,
                            fontSize = 34.sp,
                            fontWeight = FontWeight.Light,
                            lineHeight = 36.sp
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = liveWattLabel,
                            color = Color.White.copy(alpha = 0.94f),
                            fontSize = 15.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(bottom = 4.dp)
                        )
                    }
                }
                SceneCornerIcon(Icons.AutoMirrored.Filled.OpenInNew, Color.White.copy(alpha = 0.85f), onOpenApp)
            }

            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                FrostedMetricChip("Nhiệt độ", "${tempC}°C", Modifier.weight(1f))
                FrostedMetricChip(
                    label = if (isChargingMode && !snapshot?.etaText.isNullOrBlank()) "Đầy pin" else "Dung lượng",
                    value = if (isChargingMode && !snapshot?.etaText.isNullOrBlank()) snapshot!!.etaText
                    else deep.chargeCounterMah?.let { "${it} mAh" } ?: "${deep.voltageMv} mV",
                    modifier = Modifier.weight(1f)
                )
                FrostedMetricChip("Sức khỏe", deep.sohPercent?.let { "SoH $it%" } ?: if (tempC < 38) "Tốt" else "Ấm", Modifier.weight(1f))
            }
        }
    }
}

// =================================================================================
// 3. RAM & ZRAM — LIQUID GLASS 3.0 NEURAL MEMORY CORE (AGSL + LIVE SPARKLINE + ZRAM)
// =================================================================================
@Composable
fun FullBleedRamScene(
    tiltX: Float = 0f,
    touchPos: Offset = Offset.Unspecified,
    touchTriggerId: Long = 0L,
    onOpenApp: () -> Unit
) {
    val context = LocalContext.current
    var mem by remember {
        mutableStateOf(HardwareTelemetryProvider.MemAndZramSnapshot(5.2f, 12.0f, 6.8f, 1.8f, 8.0f))
    }
    val history = remember { mutableStateListOf(0.42f, 0.45f, 0.44f, 0.48f, 0.46f, 0.49f, 0.47f, 0.50f) }

    LaunchedEffect(Unit) {
        while (isActive) {
            val snap = withContext(Dispatchers.IO) { HardwareTelemetryProvider.readMemAndZram(context) }
            mem = snap
            val r = (snap.ramUsedGb / snap.ramTotalGb.coerceAtLeast(1f)).coerceIn(0.08f, 0.96f)
            if (history.size >= 16) history.removeAt(0)
            history.add(r)
            delay(1200)
        }
    }

    val pct = mem.ramPercent
    val anim = rememberInfiniteTransition(label = "ramCore")
    val phase by anim.animateFloat(
        initialValue = 0f,
        targetValue = (2.0 * PI).toFloat(),
        animationSpec = infiniteRepeatable(tween(2400, easing = LinearEasing), RepeatMode.Restart),
        label = "ramPhase"
    )

    val ramAreaPath = remember { Path() }
    val ramLinePath = remember { Path() }

    Box(modifier = Modifier.fillMaxWidth().height(142.dp)) {
        LiquidCardAgslBackdrop(
            baseColor = Color(0xFF040C1B),
            accentA = OceanGlowPrimary,
            accentB = OceanGlowCyan,
            tiltX = tiltX,
            touchPos = touchPos,
            touchTriggerId = touchTriggerId
        )

        Canvas(modifier = Modifier.fillMaxSize()) {
            val w = size.width
            val h = size.height

            val orbCenter = Offset(w * (0.80f + tiltX * 0.05f), h * 0.34f)
            for (ring in 1..4) {
                val r = (15f + ring * 14f) + sin(phase + ring * 0.8f) * 3.5f
                drawCircle(
                    color = OceanGlowCyan.copy(alpha = 0.28f / ring),
                    radius = r,
                    center = orbCenter,
                    style = Stroke(width = 1.8f)
                )
            }
            drawCircle(
                brush = Brush.radialGradient(listOf(OceanGlowCyan.copy(alpha = 0.58f), Color.Transparent), center = orbCenter, radius = 42f),
                radius = 42f,
                center = orbCenter
            )

            val pts = history.toList()
            if (pts.size >= 2) {
                ramAreaPath.reset()
                ramLinePath.reset()
                ramAreaPath.moveTo(0f, h)
                var lastX = 0f
                var lastY = h * 0.5f
                pts.forEachIndexed { idx, v ->
                    val x = w * (idx.toFloat() / (pts.size - 1))
                    val y = h * (0.84f - v * 0.42f) + sin(phase + idx * 0.6f) * 3.5f
                    ramAreaPath.lineTo(x, y)
                    if (idx == 0) ramLinePath.moveTo(x, y) else ramLinePath.lineTo(x, y)
                    lastX = x
                    lastY = y
                }
                ramAreaPath.lineTo(w, h)
                ramAreaPath.close()
                drawPath(
                    ramAreaPath,
                    Brush.verticalGradient(listOf(OceanGlowPrimary.copy(alpha = 0.48f), OceanGlowCyan.copy(alpha = 0.14f), Color.Transparent))
                )
                drawPath(ramLinePath, OceanGlowCyan.copy(alpha = 0.90f), style = Stroke(width = 2.4f, cap = StrokeCap.Round))
                // Chấm neon sống phát xung ở điểm dữ liệu cuối
                drawCircle(OceanGlowCyan.copy(alpha = 0.38f), radius = 7f + sin(phase * 2f) * 2f, center = Offset(lastX - 4f, lastY))
                drawCircle(Color.White, radius = 3f, center = Offset(lastX - 4f, lastY))
            }
        }

        Column(
            modifier = Modifier.fillMaxSize().padding(start = 14.dp, end = 14.dp, top = 12.dp, bottom = 14.dp),
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.Top) {
                Column {
                    Text(
                        text = "BỘ NHỚ RAM & ZRAM (LIVE)",
                        color = OceanGlowCyan,
                        fontSize = 9.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        letterSpacing = 1.sp
                    )
                    Row(verticalAlignment = Alignment.Bottom) {
                        Text(
                            text = String.format(Locale.US, "%.1f GB", mem.ramUsedGb),
                            color = Color.White,
                            fontSize = 30.sp,
                            fontWeight = FontWeight.Light,
                            lineHeight = 34.sp
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "$pct%",
                            color = OceanGlowCyan,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(bottom = 4.dp)
                        )
                    }
                }
                SceneCornerIcon(Icons.AutoMirrored.Filled.OpenInNew, Color.White.copy(alpha = 0.85f), onOpenApp)
            }

            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                FrostedMetricChip("Còn trống", String.format(Locale.US, "%.1f GB", mem.ramAvailGb), Modifier.weight(1f))
                FrostedMetricChip(
                    label = if (mem.zramTotalGb > 0.1f) "ZRAM mở rộng" else "Tổng RAM",
                    value = if (mem.zramTotalGb > 0.1f)
                        String.format(Locale.US, "%.1f/%.0fG", mem.zramUsedGb, mem.zramTotalGb)
                    else String.format(Locale.US, "%.0f GB", mem.ramTotalGb),
                    modifier = Modifier.weight(1f)
                )
                FrostedMetricChip("Tải", if (pct < 70) "Mượt mà" else if (pct < 85) "Trung bình" else "Cao", Modifier.weight(1f))
            }
        }
    }
}

// =================================================================================
// 4. CPU / GPU & TẦN SỐ QUÉT — LIQUID SILICON HUD (8-CORE LIVE MHZ + THERMAL + HZ)
// =================================================================================
@Composable
fun FullBleedSystemPerfScene(
    tiltX: Float = 0f,
    touchPos: Offset = Offset.Unspecified,
    touchTriggerId: Long = 0L,
    onOpenApp: () -> Unit
) {
    val context = LocalContext.current
    var perf by remember {
        mutableStateOf(
            HardwareTelemetryProvider.SystemPerfSnapshot(
                cores = emptyList(),
                maxCurMhz = 1800,
                refreshRateHz = 120,
                thermal = HardwareTelemetryProvider.ThermalSnapshot(null, null, 35f, "Ổn định"),
                storageFreeGb = 64f,
                storageTotalGb = 256f
            )
        )
    }

    LaunchedEffect(Unit) {
        while (isActive) {
            perf = withContext(Dispatchers.IO) { HardwareTelemetryProvider.readSystemPerf(context) }
            delay(1000)
        }
    }

    val cpuHot = (perf.thermal.cpuMaxC ?: 0f) >= 75f
    val accentA = if (cpuHot) CoralRed else AppleOrange
    val accentB = Color(0xFFFDE047)

    Box(modifier = Modifier.fillMaxWidth().height(142.dp)) {
        LiquidCardAgslBackdrop(
            baseColor = Color(0xFF140A05),
            accentA = accentA,
            accentB = accentB,
            tiltX = tiltX,
            touchPos = touchPos,
            touchTriggerId = touchTriggerId
        )

        // Biểu đồ cột lỏng 8 nhân CPU chạy trực tiếp ở nửa phải thẻ
        Canvas(modifier = Modifier.fillMaxSize()) {
            val w = size.width
            val h = size.height
            val cores = perf.cores.take(8)
            if (cores.isNotEmpty()) {
                val areaWidth = w * 0.36f
                val startX = w - areaWidth - 16f
                val gap = 5f
                val barW = ((areaWidth - gap * (cores.size - 1)) / cores.size).coerceAtLeast(4f)
                val maxBarH = h * 0.42f
                val baseY = h * 0.54f
                cores.forEachIndexed { idx, core ->
                    val bh = (maxBarH * core.loadRatio).coerceAtLeast(8f)
                    val bx = startX + idx * (barW + gap)
                    drawRoundRect(
                        brush = Brush.verticalGradient(
                            listOf(accentB.copy(alpha = 0.92f), accentA.copy(alpha = 0.55f)),
                            startY = baseY - bh,
                            endY = baseY
                        ),
                        topLeft = Offset(bx, baseY - bh),
                        size = Size(barW, bh),
                        cornerRadius = CornerRadius(barW / 2f, barW / 2f)
                    )
                }
            }
        }

        Column(
            modifier = Modifier.fillMaxSize().padding(start = 14.dp, end = 14.dp, top = 12.dp, bottom = 14.dp),
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.Top) {
                Column {
                    Text(
                        text = "XUNG NHỊP CPU (${perf.cores.size.coerceAtLeast(8)} NHÂN)",
                        color = accentB,
                        fontSize = 9.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        letterSpacing = 1.sp
                    )
                    Row(verticalAlignment = Alignment.Bottom) {
                        Text(
                            text = if (perf.maxCurMhz > 0) String.format(Locale.US, "%.2f", perf.maxCurMhz / 1000f) else "--",
                            color = Color.White,
                            fontSize = 30.sp,
                            fontWeight = FontWeight.Light,
                            lineHeight = 34.sp
                        )
                        Spacer(modifier = Modifier.width(5.dp))
                        Text(
                            text = "GHz • ${perf.refreshRateHz}Hz",
                            color = accentB.copy(alpha = 0.95f),
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(bottom = 4.dp)
                        )
                    }
                }
                SceneCornerIcon(Icons.AutoMirrored.Filled.OpenInNew, Color.White.copy(alpha = 0.85f), onOpenApp)
            }

            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                FrostedMetricChip(
                    label = "Nhiệt CPU",
                    value = perf.thermal.cpuMaxC?.let { String.format(Locale.US, "%.0f°C", it) } ?: perf.thermal.statusLabel,
                    modifier = Modifier.weight(1f)
                )
                FrostedMetricChip(
                    label = "Nhiệt GPU",
                    value = perf.thermal.gpuMaxC?.let { String.format(Locale.US, "%.0f°C", it) }
                        ?: perf.thermal.batteryC?.let { String.format(Locale.US, "Pin %.0f°", it) } ?: "${perf.refreshRateHz} Hz",
                    modifier = Modifier.weight(1f)
                )
                FrostedMetricChip(
                    label = "Bộ nhớ trống",
                    value = String.format(Locale.US, "%.0f/%.0fG", perf.storageFreeGb, perf.storageTotalGb),
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }
}

// =================================================================================
// 5. TỐC ĐỘ MẠNG & PING GAME — LIQUID DATA STREAM (DUAL WAVE + LIVE TCP PING)
// =================================================================================
@Composable
fun FullBleedNetworkScene(
    tiltX: Float = 0f,
    touchPos: Offset = Offset.Unspecified,
    touchTriggerId: Long = 0L,
    onOpenApp: () -> Unit
) {
    val context = LocalContext.current
    var net by remember {
        mutableStateOf(HardwareTelemetryProvider.NetworkSpeedSnapshot(0L, 0L, "Wi-Fi", 0, null))
    }
    val downHistory = remember { mutableStateListOf(0.10f, 0.14f, 0.12f, 0.18f, 0.15f, 0.22f, 0.16f, 0.20f) }
    val upHistory = remember { mutableStateListOf(0.06f, 0.08f, 0.07f, 0.09f, 0.08f, 0.11f, 0.08f, 0.10f) }

    LaunchedEffect(Unit) {
        while (isActive) {
            val snap = withContext(Dispatchers.IO) { HardwareTelemetryProvider.readNetworkSpeed(context, measurePing = true) }
            net = snap
            val dNorm = (snap.rxBytesPerSec / 3_000_000f).coerceIn(0.06f, 0.95f)
            val uNorm = (snap.txBytesPerSec / 1_500_000f).coerceIn(0.04f, 0.75f)
            if (downHistory.size >= 16) downHistory.removeAt(0)
            if (upHistory.size >= 16) upHistory.removeAt(0)
            downHistory.add(dNorm)
            upHistory.add(uNorm)
            delay(1000)
        }
    }

    val pingColor = when {
        net.pingMs == null -> TextSecondary
        net.pingMs!! <= 45 -> AppleGreen
        net.pingMs!! <= 95 -> AppleOrange
        else -> CoralRed
    }
    val downPath = remember { Path() }
    val upPath = remember { Path() }

    Box(modifier = Modifier.fillMaxWidth().height(142.dp)) {
        LiquidCardAgslBackdrop(
            baseColor = Color(0xFF041022),
            accentA = OceanGlowCyan,
            accentB = Color(0xFF8B5CF6),
            tiltX = tiltX,
            touchPos = touchPos,
            touchTriggerId = touchTriggerId
        )

        Canvas(modifier = Modifier.fillMaxSize()) {
            val w = size.width
            val h = size.height
            fun drawStream(pts: List<Float>, path: Path, color: Color) {
                if (pts.size < 2) return
                path.reset()
                pts.forEachIndexed { idx, v ->
                    val x = w * (idx.toFloat() / (pts.size - 1))
                    val y = h * (0.86f - v * 0.45f)
                    if (idx == 0) path.moveTo(x, y) else path.lineTo(x, y)
                }
                drawPath(path, color, style = Stroke(width = 2.4f, cap = StrokeCap.Round))
            }
            drawStream(upHistory.toList(), upPath, Color(0xFFA78BFA).copy(alpha = 0.72f))
            drawStream(downHistory.toList(), downPath, OceanGlowCyan.copy(alpha = 0.90f))
        }

        Column(
            modifier = Modifier.fillMaxSize().padding(start = 14.dp, end = 14.dp, top = 12.dp, bottom = 14.dp),
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.Top) {
                Column {
                    Text(
                        text = "${net.networkType.uppercase()} • TỐC ĐỘ TRỰC TIẾP",
                        color = OceanGlowCyan,
                        fontSize = 9.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        letterSpacing = 1.sp
                    )
                    Row(verticalAlignment = Alignment.Bottom) {
                        Text(
                            text = "↓ ${HardwareTelemetryProvider.formatSpeedCompact(net.rxBytesPerSec)}",
                            color = Color.White,
                            fontSize = 27.sp,
                            fontWeight = FontWeight.Light,
                            lineHeight = 32.sp
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = net.pingMs?.let { "${it} ms" } ?: "-- ms",
                            color = pingColor,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(bottom = 3.dp)
                        )
                    }
                }
                SceneCornerIcon(Icons.AutoMirrored.Filled.OpenInNew, Color.White.copy(alpha = 0.85f), onOpenApp)
            }

            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                FrostedMetricChip("Tải lên", "↑ ${HardwareTelemetryProvider.formatSpeedCompact(net.txBytesPerSec)}", Modifier.weight(1f))
                FrostedMetricChip("Ping 1.1.1.1", net.pingMs?.let { "${it} ms" } ?: "Đang đo", Modifier.weight(1f))
                FrostedMetricChip(
                    label = "Băng thông",
                    value = if (net.linkSpeedMbps > 0) "${net.linkSpeedMbps} Mbps" else net.networkType,
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }
}

// =================================================================================
// 6. ĐỒNG HỒ GIÂY & BÁO THỨC — LIQUID CHRONOMETER
// =================================================================================
@Composable
fun FullBleedClockScene(
    tiltX: Float = 0f,
    touchPos: Offset = Offset.Unspecified,
    touchTriggerId: Long = 0L,
    onOpenApp: () -> Unit
) {
    val context = LocalContext.current
    var clock by remember { mutableStateOf(HardwareTelemetryProvider.readClockAndAlarm(context)) }

    LaunchedEffect(Unit) {
        while (isActive) {
            clock = HardwareTelemetryProvider.readClockAndAlarm(context)
            delay(500)
        }
    }

    val anim = rememberInfiniteTransition(label = "clockLiquid")
    val wave by anim.animateFloat(
        initialValue = 0f,
        targetValue = (2.0 * PI).toFloat(),
        animationSpec = infiniteRepeatable(tween(2600, easing = LinearEasing), RepeatMode.Restart),
        label = "clockWave"
    )

    Box(modifier = Modifier.fillMaxWidth().height(142.dp)) {
        LiquidCardAgslBackdrop(
            baseColor = Color(0xFF0A081E),
            accentA = Color(0xFF7C3AED),
            accentB = OceanGlowCyan,
            tiltX = tiltX,
            touchPos = touchPos,
            touchTriggerId = touchTriggerId
        )

        Canvas(modifier = Modifier.fillMaxSize()) {
            drawWaveLayer(size.width, size.height, size.height * 0.78f, wave, 0.02f, 6f, Color(0xFF8B5CF6).copy(alpha = 0.28f))
        }

        Column(
            modifier = Modifier.fillMaxSize().padding(start = 14.dp, end = 14.dp, top = 12.dp, bottom = 14.dp),
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.Top) {
                Column {
                    Text(
                        text = clock.dateText.uppercase(),
                        color = Color(0xFFC4B5FD),
                        fontSize = 9.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        letterSpacing = 1.sp
                    )
                    Row(verticalAlignment = Alignment.Bottom) {
                        Text(
                            text = clock.timeMain,
                            color = Color.White,
                            fontSize = 34.sp,
                            fontWeight = FontWeight.Light,
                            lineHeight = 36.sp
                        )
                        Spacer(modifier = Modifier.width(5.dp))
                        Text(
                            text = ":${clock.seconds}",
                            color = OceanGlowCyan,
                            fontSize = 18.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(bottom = 4.dp)
                        )
                    }
                }
                SceneCornerIcon(Icons.Default.Alarm, Color.White.copy(alpha = 0.88f)) {
                    try {
                        context.startActivity(
                            Intent(android.provider.AlarmClock.ACTION_SHOW_ALARMS).apply {
                                flags = Intent.FLAG_ACTIVITY_NEW_TASK
                            }
                        )
                    } catch (_: Throwable) {
                        onOpenApp()
                    }
                }
            }

            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                FrostedMetricChip("Báo thức", clock.nextAlarmText ?: "Chưa đặt", Modifier.weight(1f))
                FrostedMetricChip("Tiến độ ngày", "${(clock.dayProgress * 100).toInt()}%", Modifier.weight(1f))
                FrostedMetricChip("Trạng thái", "Đang chạy", Modifier.weight(1f))
            }
        }
    }
}

// =================================================================================
// 5. ÂM NHẠC — FULL-BLEED LIQUID VINYL STAGE (60/120fps)
// =================================================================================
@Composable
fun FullBleedMediaScene(
    snapshot: LiquidIslandStateBus.IslandSnapshot,
    onDismiss: () -> Unit
) {
    val accent = parseAccentColor(snapshot.accentHex, OceanGlowCyan)
    val anim = rememberInfiniteTransition(label = "vinylStage")
    val spinDeg by anim.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(tween(9000, easing = LinearEasing), RepeatMode.Restart),
        label = "vinylSpin"
    )
    val eqPhase by anim.animateFloat(
        initialValue = 0f,
        targetValue = (2.0 * PI).toFloat(),
        animationSpec = infiniteRepeatable(tween(1400, easing = LinearEasing), RepeatMode.Restart),
        label = "eqPhase"
    )

    Box(modifier = Modifier.fillMaxWidth().height(216.dp)) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val w = size.width
            val h = size.height
            drawRect(Brush.linearGradient(listOf(accent.copy(alpha = 0.42f), Color(0xFF071324), Color(0xFF040A14))))
            drawWaveLayer(w, h, h * 0.78f, eqPhase, 0.02f, 10f, accent.copy(alpha = 0.28f))
            // Equalizer chất lỏng bên góc phải
            for (i in 0 until 6) {
                val barH = if (snapshot.isPlaying) (14f + (sin(eqPhase * 1.8f + i * 0.9f) + 1f) * 18f) else 10f
                val bx = w - 88f + i * 11f
                drawRoundRect(
                    color = accent.copy(alpha = 0.85f),
                    topLeft = Offset(bx, 58f - barH / 2f),
                    size = Size(5.5f, barH),
                    cornerRadius = CornerRadius(4f, 4f)
                )
            }
        }

        Column(
            modifier = Modifier.fillMaxSize().padding(18.dp),
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                // Đĩa Vinyl xoay 60fps
                Box(
                    modifier = Modifier
                        .size(72.dp)
                        .graphicsLayer { rotationZ = if (snapshot.isPlaying) spinDeg else 0f }
                        .clip(CircleShape)
                        .background(Color.Black)
                        .border(1.5.dp, accent.copy(alpha = 0.75f), CircleShape),
                    contentAlignment = Alignment.Center
                ) {
                    val bmp = snapshot.artwork
                    if (bmp != null) {
                        Image(bitmap = bmp.asImageBitmap(), contentDescription = null, modifier = Modifier.fillMaxSize().clip(CircleShape))
                    } else {
                        Icon(Icons.Default.MusicNote, null, tint = accent, modifier = Modifier.size(32.dp))
                    }
                    Box(modifier = Modifier.size(14.dp).clip(CircleShape).background(Color(0xFF061121)).border(1.dp, Color.White.copy(alpha = 0.4f), CircleShape))
                }

                Spacer(modifier = Modifier.width(14.dp))
                Column(modifier = Modifier.weight(1f).padding(end = 66.dp)) {
                    Text(
                        text = snapshot.title.ifBlank { "Đang phát nhạc" },
                        color = Color.White,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(modifier = Modifier.height(3.dp))
                    Text(
                        text = snapshot.subtitle.ifBlank { "Trình phát phương tiện" },
                        color = TextSecondary,
                        fontSize = 12.5.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                LiquidActionPill(
                    text = "Trước",
                    icon = Icons.Default.SkipPrevious,
                    active = false,
                    accentColor = accent,
                    modifier = Modifier.weight(1f),
                    onClick = { snapshot.onMediaPrev?.invoke() }
                )
                LiquidActionPill(
                    text = if (snapshot.isPlaying) "Tạm dừng" else "Phát",
                    icon = if (snapshot.isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                    active = true,
                    accentColor = accent,
                    modifier = Modifier.weight(1.2f),
                    onClick = { snapshot.onMediaPlayPause?.invoke() }
                )
                LiquidActionPill(
                    text = "Tiếp",
                    icon = Icons.Default.SkipNext,
                    active = false,
                    accentColor = accent,
                    modifier = Modifier.weight(1f),
                    onClick = { snapshot.onMediaNext?.invoke() }
                )
            }
        }
    }
}

// =================================================================================
// 6. TIN NHẮN / OTP — FULL-BLEED CAUSTIC MESSAGE CARD
// =================================================================================
@Composable
fun FullBleedNotificationScene(
    snapshot: LiquidIslandStateBus.IslandSnapshot,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val accent = parseAccentColor(snapshot.accentHex, OceanGlowPrimary)
    val anim = rememberInfiniteTransition(label = "notifCaustic")
    val phase by anim.animateFloat(
        initialValue = 0f,
        targetValue = (2.0 * PI).toFloat(),
        animationSpec = infiniteRepeatable(tween(4200, easing = LinearEasing), RepeatMode.Restart),
        label = "notifPhase"
    )

    Box(modifier = Modifier.fillMaxWidth().height(206.dp)) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val w = size.width
            val h = size.height
            drawRect(Brush.linearGradient(listOf(accent.copy(alpha = 0.34f), Color(0xFF071528), Color(0xFF040B16))))
            drawCircle(
                brush = Brush.radialGradient(
                    listOf(accent.copy(alpha = 0.35f), Color.Transparent),
                    center = Offset(w * (0.2f + sin(phase) * 0.1f), h * 0.25f),
                    radius = w * 0.55f
                ),
                radius = w * 0.55f,
                center = Offset(w * (0.2f + sin(phase) * 0.1f), h * 0.25f)
            )
            drawWaveLayer(w, h, h * 0.84f, phase, 0.018f, 7f, accent.copy(alpha = 0.22f))
        }

        Column(
            modifier = Modifier.fillMaxSize().padding(18.dp),
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(48.dp)
                        .clip(CircleShape)
                        .background(accent.copy(alpha = 0.25f))
                        .border(1.2.dp, accent.copy(alpha = 0.7f), CircleShape),
                    contentAlignment = Alignment.Center
                ) {
                    val bmp = snapshot.artwork
                    if (bmp != null) {
                        Image(bitmap = bmp.asImageBitmap(), contentDescription = null, modifier = Modifier.fillMaxSize().clip(CircleShape))
                    } else {
                        Icon(Icons.Default.NotificationsActive, null, tint = Color.White, modifier = Modifier.size(24.dp))
                    }
                }
                Spacer(modifier = Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = snapshot.badgeText.ifBlank { "THÔNG BÁO MỚI" }.uppercase(),
                        color = accent,
                        fontSize = 10.5.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 0.9.sp
                    )
                    Text(
                        text = snapshot.title.ifBlank { "Tin nhắn mới" },
                        color = Color.White,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            Text(
                text = snapshot.subtitle.ifBlank { "Chạm để mở ứng dụng" },
                color = Color.White.copy(alpha = 0.9f),
                fontSize = 13.5.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )

            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                val otp = snapshot.otpCode
                if (!otp.isNullOrBlank()) {
                    LiquidActionPill(
                        text = "Sao chép $otp",
                        icon = Icons.Default.ContentCopy,
                        active = true,
                        accentColor = AppleGreen,
                        modifier = Modifier.weight(1f),
                        onClick = {
                            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                            cm.setPrimaryClip(ClipData.newPlainText("OTP", otp))
                            Toast.makeText(context, "Đã sao chép mã OTP: $otp", Toast.LENGTH_SHORT).show()
                            onDismiss()
                        }
                    )
                } else if (snapshot.primaryActionIntent != null) {
                    LiquidActionPill(
                        text = snapshot.primaryActionLabel ?: "Trả lời nhanh",
                        icon = Icons.Default.Reply,
                        active = true,
                        accentColor = accent,
                        modifier = Modifier.weight(1f),
                        onClick = {
                            try { snapshot.primaryActionIntent.send() } catch (_: Throwable) {}
                            onDismiss()
                        }
                    )
                }

                LiquidActionPill(
                    text = "Mở ứng dụng",
                    icon = Icons.AutoMirrored.Filled.OpenInNew,
                    active = otp.isNullOrBlank() && snapshot.primaryActionIntent == null,
                    accentColor = OceanGlowPrimary,
                    modifier = Modifier.weight(1f),
                    onClick = {
                        try {
                            snapshot.contentIntent?.send()
                        } catch (_: Throwable) {
                            if (snapshot.packageName.isNotBlank()) {
                                context.packageManager.getLaunchIntentForPackage(snapshot.packageName)?.let {
                                    it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                    context.startActivity(it)
                                }
                            }
                        }
                        onDismiss()
                    }
                )
            }
        }
    }
}

// =================================================================================
// 7. CUỘC GỌI — FULL-BLEED ACOUSTIC WAVE CARD (60/120fps)
// =================================================================================
@Composable
fun FullBleedCallScene(
    snapshot: LiquidIslandStateBus.IslandSnapshot,
    onDismiss: () -> Unit
) {
    val anim = rememberInfiniteTransition(label = "callWave")
    val wave by anim.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(1800, easing = LinearEasing), RepeatMode.Restart),
        label = "callPulse"
    )

    Box(modifier = Modifier.fillMaxWidth().height(210.dp)) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val w = size.width
            val h = size.height
            drawRect(Brush.verticalGradient(listOf(Color(0xFF06291D), Color(0xFF04141E))))
            val center = Offset(w * 0.5f, h * 0.36f)
            for (i in 0..3) {
                val p = (wave + i * 0.25f) % 1f
                drawCircle(
                    color = AppleGreen.copy(alpha = (1f - p) * 0.42f),
                    radius = 28f + p * (w * 0.48f),
                    center = center,
                    style = Stroke(width = 2.5f)
                )
            }
        }

        Column(
            modifier = Modifier.fillMaxSize().padding(18.dp),
            verticalArrangement = Arrangement.SpaceBetween,
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text("CUỘC GỌI ĐẾN", color = AppleGreen, fontSize = 11.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.2.sp)
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = snapshot.title.ifBlank { "Đang gọi..." },
                    color = Color.White,
                    fontSize = 22.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (snapshot.subtitle.isNotBlank()) {
                    Text(snapshot.subtitle, color = TextSecondary, fontSize = 12.5.sp, maxLines = 1)
                }
            }

            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                LiquidActionPill(
                    text = snapshot.secondaryActionLabel ?: "Từ chối",
                    icon = Icons.Default.CallEnd,
                    active = true,
                    accentColor = CoralRed,
                    modifier = Modifier.weight(1f),
                    onClick = {
                        try { snapshot.secondaryActionIntent?.send() } catch (_: Throwable) {}
                        onDismiss()
                    }
                )
                LiquidActionPill(
                    text = snapshot.primaryActionLabel ?: "Nghe máy",
                    icon = Icons.Default.Call,
                    active = true,
                    accentColor = AppleGreen,
                    modifier = Modifier.weight(1f),
                    onClick = {
                        try { (snapshot.primaryActionIntent ?: snapshot.contentIntent)?.send() } catch (_: Throwable) {}
                        onDismiss()
                    }
                )
            }
        }
    }
}

// =================================================================================
// 8. ĐẢO HỆ THỐNG (BLUETOOTH • VPN • QUAY MÀN HÌNH • CHUÔNG/RUNG)
// =================================================================================
@Composable
fun FullBleedSystemStatusScene(
    snapshot: LiquidIslandStateBus.IslandSnapshot,
    onOpenApp: () -> Unit
) {
    val accent = when (snapshot.kind) {
        LiquidIslandStateBus.IslandKind.RECORDING -> CoralRed
        LiquidIslandStateBus.IslandKind.VPN -> AppleGreen
        LiquidIslandStateBus.IslandKind.BLUETOOTH -> OceanGlowCyan
        else -> OceanGlowPrimary
    }
    val icon = when (snapshot.kind) {
        LiquidIslandStateBus.IslandKind.RECORDING -> Icons.Default.FiberManualRecord
        LiquidIslandStateBus.IslandKind.VPN -> Icons.Default.VpnLock
        LiquidIslandStateBus.IslandKind.BLUETOOTH -> Icons.Default.Headphones
        else -> Icons.Default.NotificationsActive
    }
    val anim = rememberInfiniteTransition(label = "sysScene")
    val pulse by anim.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(2100, easing = LinearEasing), RepeatMode.Restart),
        label = "sysPulse"
    )

    Box(modifier = Modifier.fillMaxWidth().height(186.dp)) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val w = size.width
            val h = size.height
            drawRect(Brush.linearGradient(listOf(accent.copy(alpha = 0.28f), Color(0xFF061224))))
            val c = Offset(w * 0.82f, h * 0.5f)
            for (i in 0..2) {
                val p = (pulse + i * 0.33f) % 1f
                drawCircle(
                    color = accent.copy(alpha = (1f - p) * 0.45f),
                    radius = 20f + p * 110f,
                    center = c,
                    style = Stroke(width = 2.2f)
                )
            }
            if (snapshot.percent in 1..100) {
                drawWaveLayer(w, h, h * (1f - snapshot.percent / 100f * 0.55f), pulse * 6.28f, 0.02f, 6f, accent.copy(alpha = 0.25f))
            }
        }

        Column(
            modifier = Modifier.fillMaxSize().padding(18.dp),
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier.size(44.dp).clip(CircleShape).background(accent.copy(alpha = 0.24f)).border(1.dp, accent.copy(alpha = 0.6f), CircleShape),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(icon, null, tint = Color.White, modifier = Modifier.size(22.dp))
                    }
                    Spacer(modifier = Modifier.width(12.dp))
                    Column {
                        Text(snapshot.badgeText.ifBlank { "TRẠNG THÁI HỆ THỐNG" }.uppercase(), color = accent, fontSize = 10.5.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
                        Text(snapshot.title.ifBlank { "Đang hoạt động" }, color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                SceneCornerIcon(Icons.AutoMirrored.Filled.OpenInNew, Color.White.copy(alpha = 0.85f), onOpenApp)
            }

            if (snapshot.kind == LiquidIslandStateBus.IslandKind.RECORDING) {
                var elapsedSec by remember(snapshot.timestampMs) {
                    mutableLongStateOf(((System.currentTimeMillis() - snapshot.timestampMs).coerceAtLeast(0L)) / 1000L)
                }
                LaunchedEffect(snapshot.timestampMs) {
                    while (true) {
                        elapsedSec = ((System.currentTimeMillis() - snapshot.timestampMs).coerceAtLeast(0L)) / 1000L
                        kotlinx.coroutines.delay(1000L)
                    }
                }
                val mm = elapsedSec / 60L
                val ss = elapsedSec % 60L
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column {
                        Text(
                            text = String.format("%02d:%02d", mm, ss),
                            color = Color.White,
                            fontSize = 26.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = snapshot.subtitle.ifBlank { "Hệ thống đang ghi hình" },
                            color = TextSecondary,
                            fontSize = 11.5.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    val stopIntent = snapshot.primaryActionIntent ?: snapshot.contentIntent
                    if (stopIntent != null) {
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(14.dp))
                                .background(CoralRed.copy(alpha = 0.25f))
                                .border(1.dp, CoralRed.copy(alpha = 0.7f), RoundedCornerShape(14.dp))
                                .liquidPress {
                                    try { stopIntent.send() } catch (_: Throwable) {}
                                }
                                .padding(horizontal = 14.dp, vertical = 9.dp)
                        ) {
                            Text(
                                text = snapshot.primaryActionLabel ?: "Dừng quay",
                                color = Color.White,
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }
            } else {
                Text(
                    text = snapshot.subtitle.ifBlank { "Vuốt lên để thu gọn về nốt ruồi" },
                    color = TextSecondary,
                    fontSize = 13.sp,
                    maxLines = 2
                )
            }
        }
    }
}

// =================================================================================
// HELPERS
// =================================================================================
private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawWaveLayer(
    w: Float,
    h: Float,
    baseY: Float,
    phase: Float,
    freq: Float,
    amp: Float,
    color: Color,
    path: Path = Path()
) {
    path.reset()
    path.moveTo(0f, h)
    var x = 0
    while (x <= w.toInt()) {
        path.lineTo(x.toFloat(), baseY + sin(phase + x * freq) * amp)
        x += 12
    }
    path.lineTo(w, h)
    path.close()
    drawPath(path, color)
}

private fun parseAccentColor(hex: String, fallback: Color): Color = try {
    Color(android.graphics.Color.parseColor(hex))
} catch (_: Throwable) {
    fallback
}

@Composable
private fun FrostedMetricChip(label: String, value: String, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .background(Color.Black.copy(alpha = 0.28f))
            .border(0.65.dp, Color.White.copy(alpha = 0.22f), RoundedCornerShape(12.dp))
            .padding(horizontal = 8.dp, vertical = 5.dp)
    ) {
        Text(label, color = Color.White.copy(alpha = 0.68f), fontSize = 9.sp, maxLines = 1)
        Spacer(modifier = Modifier.height(1.dp))
        Text(value, color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun SceneCornerIcon(icon: ImageVector, tint: Color, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .size(28.dp)
            .clip(CircleShape)
            .background(Color.Black.copy(alpha = 0.28f))
            .border(0.7.dp, Color.White.copy(alpha = 0.25f), CircleShape)
            .liquidPress(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Icon(icon, null, tint = tint, modifier = Modifier.size(14.dp))
    }
}

/**
 * Thẻ bung Bản đồ Mini Chỉ Đường (Google Maps) chuẩn Kính Lỏng 3.0:
 * - Khi bật Bản đồ Mini (PRO) & có quyền GPS: vẽ bản đồ đường phố nền tối thực tế xoay theo hướng xe (Heading-up)
 *   + chấm mũi tên định vị xanh ở tâm.
 * - Khi không có GPS/mạng/chưa bật: tự động chuyển sang radar dẫn đường Kính Lỏng mượt mà.
 * - Phủ HUD chỉ đường trực tiếp từ Google Maps: mũi tên rẽ thật, khoảng cách, tên đường, ETA, nút Mở Maps & Thoát.
 */
@Composable
fun FullBleedNavigationScene(
    snapshot: LiquidIslandStateBus.IslandSnapshot,
    tiltX: Float = 0f,
    touchPos: Offset = Offset.Unspecified,
    touchTriggerId: Long = 0L,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val prefs = remember(context) { com.ltm.dynamichyper.data.PreferencesManager(context) }
    val miniMapPref by prefs.isNavMiniMapEnabled.collectAsState(initial = true)
    val hasProAccess = remember {
        com.ltm.dynamichyper.billing.LicenseManager.hasAccess(
            com.ltm.dynamichyper.billing.ProFeature.ANIMATED_IDLE_STYLES
        )
    }
    val useLiveMiniMap = miniMapPref && hasProAccess
    val locState = rememberNavLocationState(enabled = useLiveMiniMap)

    val zoom = NavMiniMapTileProvider.DEFAULT_ZOOM
    val tileCoord = remember(locState.lat, locState.lon, locState.hasFix) {
        if (locState.hasFix) NavMiniMapTileProvider.latLonToTileDouble(locState.lat, locState.lon, zoom) else null
    }
    val centerTileX = tileCoord?.x?.toInt() ?: 0
    val centerTileY = tileCoord?.y?.toInt() ?: 0
    var tileVersion by remember { mutableIntStateOf(0) }

    LaunchedEffect(centerTileX, centerTileY, locState.hasFix, useLiveMiniMap) {
        if (!useLiveMiniMap || !locState.hasFix) return@LaunchedEffect
        for (dy in -1..1) {
            for (dx in -1..1) {
                val bmp = NavMiniMapTileProvider.loadTileIfNeeded(zoom, centerTileX + dx, centerTileY + dy)
                if (bmp != null) tileVersion++
            }
        }
    }

    val smoothBearing by animateFloatAsState(
        targetValue = locState.bearingDeg,
        animationSpec = tween(durationMillis = 220, easing = LinearEasing),
        label = "navBearing"
    )
    val pulseAnim = rememberInfiniteTransition(label = "navRadarPulse")
    val radarPulse by pulseAnim.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(1800, easing = FastOutSlowInEasing), RepeatMode.Restart),
        label = "navRadarCircle"
    )

    val navGreen = Color(0xFF30D158)
    val navBlue = Color(0xFF38BDF8)

    Box(modifier = Modifier.fillMaxWidth().height(206.dp)) {
        if (useLiveMiniMap && tileCoord != null) {
            // Nền Bản đồ Đường phố tối thực tế xoay theo hướng xe (Heading-up)
            Canvas(modifier = Modifier.fillMaxSize()) {
                val ver = tileVersion // đọc state để re-draw ngay khi mảnh tile tải xong
                if (ver < 0) return@Canvas
                drawRect(Color(0xFF0A1220))
                val tilePx = 280f
                val cx = size.width * 0.5f
                val cy = size.height * 0.56f
                val fracX = (tileCoord.x - centerTileX).toFloat()
                val fracY = (tileCoord.y - centerTileY).toFloat()

                drawContext.canvas.save()
                drawContext.canvas.translate(cx, cy)
                drawContext.canvas.rotate(-smoothBearing)
                for (dy in -1..1) {
                    for (dx in -1..1) {
                        val bmp = NavMiniMapTileProvider.getCachedTile(zoom, centerTileX + dx, centerTileY + dy)
                        if (bmp != null) {
                            val left = (dx - fracX) * tilePx
                            val top = (dy - fracY) * tilePx
                            drawImage(
                                image = bmp.asImageBitmap(),
                                dstOffset = androidx.compose.ui.unit.IntOffset(left.toInt(), top.toInt()),
                                dstSize = androidx.compose.ui.unit.IntSize(tilePx.toInt() + 1, tilePx.toInt() + 1)
                            )
                        }
                    }
                }
                drawContext.canvas.restore()

                // Quầng sáng radar + mũi tên định vị xe ngay giữa bản đồ
                val puckCenter = Offset(cx, cy)
                drawCircle(
                    color = navBlue.copy(alpha = (1f - radarPulse) * 0.42f),
                    radius = 12f + radarPulse * 28f,
                    center = puckCenter
                )
                drawCircle(color = Color.White, radius = 9.5f, center = puckCenter)
                drawCircle(color = Color(0xFF0A84FF), radius = 7f, center = puckCenter)
            }
        } else {
            // Fallback mượt mà: nền Kính Lỏng AGSL + Radar dẫn đường
            LiquidCardAgslBackdrop(
                baseColor = Color(0xFF061A16),
                accentA = navGreen,
                accentB = navBlue,
                tiltX = tiltX,
                touchPos = touchPos,
                touchTriggerId = touchTriggerId
            )
            Canvas(modifier = Modifier.fillMaxSize()) {
                val c = Offset(size.width * 0.78f, size.height * 0.52f)
                drawCircle(
                    color = navGreen.copy(alpha = (1f - radarPulse) * 0.28f),
                    radius = 18f + radarPulse * 54f,
                    center = c,
                    style = Stroke(width = 2f)
                )
                drawCircle(
                    color = navGreen.copy(alpha = 0.22f),
                    radius = 28f,
                    center = c,
                    style = Stroke(width = 1.2f)
                )
            }
        }

        // Lớp gradient mờ phía trên & dưới giúp chữ chỉ đường luôn sắc nét trên mọi đoạn bản đồ
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        0.0f to Color(0xCC060D1A),
                        0.42f to Color(0x33060D1A),
                        0.68f to Color(0x44060D1A),
                        1.0f to Color(0xDD060D1A)
                    )
                )
        )

        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            // Hàng trên: Mũi tên rẽ Google Maps + Khoảng cách + Tên đường
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(navGreen.copy(alpha = 0.26f))
                        .border(0.8.dp, Color.White.copy(alpha = 0.34f), RoundedCornerShape(14.dp)),
                    contentAlignment = Alignment.Center
                ) {
                    val bmp = snapshot.artwork
                    if (bmp != null) {
                        Image(
                            bitmap = bmp.asImageBitmap(),
                            contentDescription = null,
                            modifier = Modifier.size(34.dp).clip(CircleShape)
                        )
                    } else {
                        Icon(Icons.Default.Navigation, null, tint = Color.White, modifier = Modifier.size(22.dp))
                    }
                }
                Spacer(modifier = Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (snapshot.badgeText.isNotBlank()) {
                            Text(
                                text = snapshot.badgeText,
                                color = navGreen,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.ExtraBold,
                                maxLines = 1
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                        }
                        Text(
                            text = snapshot.title.ifBlank { "Đang chỉ đường" },
                            color = Color.White,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    if (snapshot.subtitle.isNotBlank()) {
                        Text(
                            text = snapshot.subtitle,
                            color = Color.White.copy(alpha = 0.80f),
                            fontSize = 11.5.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                if (useLiveMiniMap && locState.hasFix && locState.speedKmh > 0) {
                    Box(
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(Color.Black.copy(alpha = 0.48f))
                            .border(0.65.dp, Color.White.copy(alpha = 0.26f), CircleShape)
                            .padding(horizontal = 8.dp, vertical = 3.dp)
                    ) {
                        Text(
                            text = "${locState.speedKmh} km/h",
                            color = Color.White,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }

            // Hàng dưới: ETA + nút Mở Maps & Thoát dẫn đường
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                    Text(
                        text = if (snapshot.etaText.isNotBlank()) snapshot.etaText else "Google Maps",
                        color = Color.White,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = when {
                            useLiveMiniMap && locState.hasFix -> "Bản đồ trực tiếp · Heading-up"
                            useLiveMiniMap && !locState.hasPermission -> "Cấp quyền vị trí để hiện bản đồ"
                            else -> "Chỉ đường trực tiếp"
                        },
                        color = Color.White.copy(alpha = 0.65f),
                        fontSize = 10.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Box(
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(navGreen.copy(alpha = 0.30f))
                            .border(0.7.dp, Color.White.copy(alpha = 0.35f), CircleShape)
                            .liquidPress(rippleColor = navGreen, onClick = {
                                try { snapshot.contentIntent?.send() } catch (_: Exception) {}
                                onDismiss()
                            })
                            .padding(horizontal = 12.dp, vertical = 7.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text("Mở Maps", color = Color.White, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold)
                    }

                    if (snapshot.primaryActionIntent != null) {
                        Box(
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(CoralRed.copy(alpha = 0.30f))
                                .border(0.7.dp, Color.White.copy(alpha = 0.30f), CircleShape)
                                .liquidPress(rippleColor = CoralRed, onClick = {
                                    try { snapshot.primaryActionIntent.send() } catch (_: Exception) {}
                                    onDismiss()
                                })
                                .padding(horizontal = 11.dp, vertical = 7.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text("Thoát", color = Color.White, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            }
        }
    }
}

/**
 * Thẻ bung Đặt Xe & Giao Đồ Ăn Kính Lỏng 3.0 (Grab, Be, Xanh SM, ShopeeFood, Ahamove, TADA):
 * Hiển thị hãng, biển số xe, giai đoạn chuyến đi, thanh tiến trình phát sáng và nút mở ứng dụng.
 */
@Composable
fun FullBleedRideScene(
    snapshot: LiquidIslandStateBus.IslandSnapshot,
    tiltX: Float = 0f,
    touchPos: Offset = Offset.Unspecified,
    touchTriggerId: Long = 0L,
    onDismiss: () -> Unit
) {
    val accent = parseAccentColor(snapshot.accentHex, Color(0xFF00B14F))
    val progress = (snapshot.percent.coerceIn(5, 100)) / 100f

    Box(modifier = Modifier.fillMaxWidth().height(148.dp)) {
        LiquidCardAgslBackdrop(
            baseColor = Color(0xFF071624),
            accentA = accent,
            accentB = OceanGlowCyan,
            tiltX = tiltX,
            touchPos = touchPos,
            touchTriggerId = touchTriggerId
        )

        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 16.dp, vertical = 13.dp),
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(42.dp)
                        .clip(CircleShape)
                        .background(accent.copy(alpha = 0.25f))
                        .border(0.8.dp, Color.White.copy(alpha = 0.36f), CircleShape),
                    contentAlignment = Alignment.Center
                ) {
                    val bmp = snapshot.artwork
                    if (bmp != null) {
                        Image(bitmap = bmp.asImageBitmap(), contentDescription = null, modifier = Modifier.size(34.dp).clip(CircleShape))
                    } else {
                        Icon(Icons.Default.DirectionsCar, null, tint = Color.White, modifier = Modifier.size(20.dp))
                    }
                }
                Spacer(modifier = Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = snapshot.title.ifBlank { "Đang theo dõi chuyến" },
                        color = Color.White,
                        fontSize = 14.5.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = snapshot.subtitle,
                        color = Color.White.copy(alpha = 0.78f),
                        fontSize = 11.5.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                if (snapshot.badgeText.isNotBlank()) {
                    Box(
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(accent.copy(alpha = 0.28f))
                            .border(0.7.dp, Color.White.copy(alpha = 0.32f), CircleShape)
                            .padding(horizontal = 10.dp, vertical = 4.dp)
                    ) {
                        Text(snapshot.badgeText, color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }

            // Thanh tiến trình hành trình kính lỏng
            Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(6.dp)
                        .clip(CircleShape)
                        .background(Color.White.copy(alpha = 0.14f))
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(progress)
                            .fillMaxHeight()
                            .clip(CircleShape)
                            .background(Brush.horizontalGradient(listOf(accent, OceanGlowCyan)))
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = snapshot.etaText.ifBlank { "Đang cập nhật" },
                        color = Color.White.copy(alpha = 0.75f),
                        fontSize = 11.sp
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        if (snapshot.contentIntent != null) {
                            Box(
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .background(accent.copy(alpha = 0.30f))
                                    .border(0.7.dp, Color.White.copy(alpha = 0.32f), CircleShape)
                                    .liquidPress(rippleColor = accent, onClick = {
                                        try { snapshot.contentIntent.send() } catch (_: Exception) {}
                                        onDismiss()
                                    })
                                    .padding(horizontal = 11.dp, vertical = 5.dp)
                            ) {
                                Text("Mở ${snapshot.tierName.ifBlank { "App" }}", color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                            }
                        }
                        Box(
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(Color.White.copy(alpha = 0.14f))
                                .border(0.65.dp, Color.White.copy(alpha = 0.25f), CircleShape)
                                .liquidPress(onClick = onDismiss)
                                .padding(horizontal = 10.dp, vertical = 5.dp)
                        ) {
                            Text("Đóng", color = Color.White, fontSize = 11.sp)
                        }
                    }
                }
            }
        }
    }
}
