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
// 1. THỜI TIẾT — FULL-BLEED LIVING SKY CINEMA (60/120fps)
// =================================================================================
@Composable
fun FullBleedWeatherScene(onOpenApp: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var weather by remember { mutableStateOf(WeatherManager.currentData) }
    var isRefreshing by remember { mutableStateOf(false) }

    val anim = rememberInfiniteTransition(label = "skyCinema")
    val phase by anim.animateFloat(
        initialValue = 0f,
        targetValue = (2.0 * PI).toFloat(),
        animationSpec = infiniteRepeatable(tween(7200, easing = LinearEasing), RepeatMode.Restart),
        label = "skyPhase"
    )
    val rainCycle by anim.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(950, easing = LinearEasing), RepeatMode.Restart),
        label = "rainCycle"
    )

    val code = weather.weatherCode
    val isRain = code in 51..67 || code in 80..82 || code >= 95
    val isStorm = code >= 95
    val isSunny = code <= 2

    Box(modifier = Modifier.fillMaxWidth().height(142.dp)) {
        // Nền bầu trời hoạt ảnh toàn thẻ
        Canvas(modifier = Modifier.fillMaxSize()) {
            val w = size.width
            val h = size.height
            val skyGrad = when {
                isStorm -> listOf(Color(0xFF071022), Color(0xFF102542), Color(0xFF081426))
                isRain -> listOf(Color(0xFF091A33), Color(0xFF12365E), Color(0xFF08182C))
                isSunny -> listOf(Color(0xFF0B2752), Color(0xFF0E4D8C), Color(0xFF061B38))
                else -> listOf(Color(0xFF0C1E38), Color(0xFF1A3A5C), Color(0xFF0A172B))
            }
            drawRect(Brush.verticalGradient(skyGrad))

            if (isSunny) {
                val sunCenter = Offset(w * 0.80f, h * 0.28f)
                val pulse = 1f + sin(phase) * 0.06f
                // Quầng sáng mặt trời khúc xạ (Volumetric Halo)
                drawCircle(
                    brush = Brush.radialGradient(
                        listOf(Color(0xB8FFE57F), Color(0x44FF9F0A), Color.Transparent),
                        center = sunCenter,
                        radius = w * 0.44f * pulse
                    ),
                    radius = w * 0.44f * pulse,
                    center = sunCenter
                )
                // Tia sáng mặt trời xoay chậm sang trọng
                for (i in 0 until 12) {
                    val ang = phase * 0.25f + i * (PI.toFloat() / 6f)
                    val r1 = 26f
                    val r2 = if (i % 2 == 0) 64f else 46f
                    drawLine(
                        color = Color(0x55FFF3B0),
                        start = Offset(sunCenter.x + cos(ang) * r1, sunCenter.y + sin(ang) * r1),
                        end = Offset(sunCenter.x + cos(ang) * r2, sunCenter.y + sin(ang) * r2),
                        strokeWidth = if (i % 2 == 0) 3.2f else 1.8f,
                        cap = StrokeCap.Round
                    )
                }
                drawCircle(
                    brush = Brush.radialGradient(listOf(Color(0xFFFFF8D6), Color(0xFFFFD60A)), center = sunCenter, radius = 22f),
                    radius = 22f,
                    center = sunCenter
                )
                // Hạt bokeh ánh sáng trôi lơ lửng
                for (i in 0 until 7) {
                    val bx = w * (0.12f + i * 0.13f) + sin(phase + i * 1.1f) * 14f
                    val by = h * (0.20f + (i % 3) * 0.22f) + cos(phase * 0.8f + i) * 10f
                    drawCircle(Color.White.copy(alpha = 0.14f), radius = 4f + (i % 3) * 3f, center = Offset(bx, by))
                }
            }

            // Lớp mây lụa đa tầng trôi chéo mượt mà
            val cloudAlpha = if (isSunny) 0.16f else if (isRain) 0.28f else 0.24f
            for (layer in 0..2) {
                val drift = sin(phase * (0.6f + layer * 0.25f) + layer * 2.1f) * 26f
                val cy = h * (0.18f + layer * 0.14f)
                val cx = w * (0.26f + layer * 0.28f) + drift
                drawOval(
                    brush = Brush.radialGradient(
                        listOf(Color.White.copy(alpha = cloudAlpha), Color.Transparent),
                        center = Offset(cx, cy),
                        radius = w * 0.34f
                    ),
                    topLeft = Offset(cx - w * 0.32f, cy - 34f),
                    size = Size(w * 0.64f, 68f)
                )
            }

            // 3 tầng hạt mưa parallax + sóng nước chạm đáy thẻ
            if (isRain) {
                for (i in 0 until 24) {
                    val depth = (i % 3) + 1 // 1=xa, 2=giữa, 3=gần
                    val speed = 0.7f + depth * 0.35f
                    val p = ((rainCycle * speed) + i * 0.173f) % 1f
                    val rx = ((i * 0.137f + 0.05f) % 0.92f) * w - p * (14f * depth)
                    val ry = p * (h + 24f) - 18f
                    val len = 10f + depth * 7f
                    drawLine(
                        color = OceanGlowCyan.copy(alpha = 0.18f + depth * 0.18f),
                        start = Offset(rx, ry),
                        end = Offset(rx - 3.5f, ry + len),
                        strokeWidth = 1.2f + depth * 0.7f,
                        cap = StrokeCap.Round
                    )
                    if (p > 0.88f) {
                        val rp = (p - 0.88f) / 0.12f
                        drawOval(
                            color = OceanGlowCyan.copy(alpha = (1f - rp) * 0.35f),
                            topLeft = Offset(rx - 18f * rp, h - 8f - 4f * rp),
                            size = Size(36f * rp, 8f * rp),
                            style = Stroke(width = 1.5f)
                        )
                    }
                }
                if (isStorm && sin(phase * 4f) > 0.90f) {
                    drawRect(Color.White.copy(alpha = 0.16f))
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
// 2. PIN & 4. SẠC PIN — FULL-BLEED LIQUID ENERGY / HYPERCHARGE CHAMBER (60/120fps)
// =================================================================================
@Composable
fun FullBleedBatteryOrChargingScene(
    snapshot: LiquidIslandStateBus.IslandSnapshot?,
    isChargingMode: Boolean,
    onOpenApp: () -> Unit
) {
    val context = LocalContext.current
    var batteryPct by remember { mutableIntStateOf(snapshot?.percent?.takeIf { it >= 0 } ?: 80) }
    var tempC by remember { mutableIntStateOf(34) }
    var isCharging by remember { mutableStateOf(isChargingMode) }
    var powerSummary by remember { mutableStateOf("") }
    var sohText by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) {
        sohText = withContext(Dispatchers.IO) {
            try {
                Settings.Secure.getString(context.contentResolver, "pc_sec_user0_ui_soh")?.takeIf { it.isNotBlank() }
            } catch (_: Throwable) { null }
        }
        while (isActive) {
            val snap = withContext(Dispatchers.IO) {
                val sticky = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
                val lvl = sticky?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
                val scale = sticky?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
                val pctVal = if (lvl >= 0 && scale > 0) (lvl * 100 / scale).coerceIn(0, 100) else batteryPct
                val status = sticky?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
                val chargingVal = isChargingMode || status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL
                val tVal = IdleIslandRenderer.getBatteryTemperature(context)
                val pSummary = IdleIslandRenderer.getBatteryPowerSummary(context)
                Triple(pctVal, chargingVal, tVal to pSummary)
            }
            batteryPct = snap.first
            isCharging = snap.second
            tempC = snap.third.first
            powerSummary = snap.third.second
            delay(1500)
        }
    }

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
        animationSpec = infiniteRepeatable(tween(if (isCharging) 1700 else 2600, easing = LinearEasing), RepeatMode.Restart),
        label = "chamberWave"
    )
    val bubbleCycle by anim.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(if (isCharging) 1300 else 2400, easing = LinearEasing), RepeatMode.Restart),
        label = "chamberBubbles"
    )

    val waveBackPath = remember { Path() }
    val waveMidPath = remember { Path() }
    val frontPath = remember { Path() }
    val rimPath = remember { Path() }

    Box(modifier = Modifier.fillMaxWidth().height(142.dp)) {
        // Toàn bộ thẻ là bình chứa 3 lớp sóng chất lỏng + bong bóng năng lượng
        Canvas(modifier = Modifier.fillMaxSize()) {
            val w = size.width
            val h = size.height
            drawRect(Brush.verticalGradient(listOf(Color(0xFF061121), Color(0xFF081A2E))))

            val fillRatio = (batteryPct / 100f).coerceIn(0.18f, 0.88f)
            val baseY = h * (1f - fillRatio)

            // Lớp sóng 3 (sâu nhất)
            drawWaveLayer(w, h, baseY - 6f, wavePhase * 0.8f + 2.4f, 0.014f, 11f, secondaryColor.copy(alpha = 0.22f), waveBackPath)
            // Lớp sóng 2 (giữa)
            drawWaveLayer(w, h, baseY, wavePhase + 1.1f, 0.019f, 9f, primaryColor.copy(alpha = 0.36f), waveMidPath)
            // Lớp sóng 1 (chính, chuyển sắc rực rỡ)
            frontPath.reset()
            frontPath.moveTo(0f, h)
            val stepPx = 12
            var x = 0
            while (x <= w.toInt()) {
                val y = baseY + sin(wavePhase * 1.2f + x * 0.022f) * 8f
                frontPath.lineTo(x.toFloat(), y)
                x += stepPx
            }
            frontPath.lineTo(w, h)
            frontPath.close()
            drawPath(
                frontPath,
                Brush.verticalGradient(
                    listOf(primaryColor.copy(alpha = 0.72f), secondaryColor.copy(alpha = 0.45f), Color(0xCC04101F)),
                    startY = baseY - 12f,
                    endY = h
                )
            )
            // Viền phản sáng bạc dọc đỉnh sóng (Meniscus Highlight)
            rimPath.reset()
            x = 0
            while (x <= w.toInt()) {
                val y = baseY + sin(wavePhase * 1.2f + x * 0.022f) * 8f
                if (x == 0) rimPath.moveTo(0f, y) else rimPath.lineTo(x.toFloat(), y)
                x += stepPx
            }
            drawPath(rimPath, Color.White.copy(alpha = 0.45f), style = Stroke(width = 2.2f))

            // Bong bóng năng lượng bay lên liên tục
            val bubbleCount = if (isCharging) 16 else 8
            for (i in 0 until bubbleCount) {
                val p = (bubbleCycle + i * (1f / bubbleCount)) % 1f
                val bx = w * ((i * 0.193f + 0.06f) % 0.88f) + sin(wavePhase + i) * 8f
                val by = h - p * (h - baseY + 12f)
                val r = 2.5f + (i % 4) * 1.8f
                drawCircle(
                    color = Color.White.copy(alpha = (1f - p) * (if (isCharging) 0.65f else 0.32f)),
                    radius = r,
                    center = Offset(bx, by)
                )
            }
        }

        Column(
            modifier = Modifier.fillMaxSize().padding(start = 14.dp, end = 14.dp, top = 12.dp, bottom = 14.dp),
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.Top) {
                Column {
                    Text(
                        text = if (isChargingMode) (snapshot?.tierName?.ifBlank { "ĐANG SẠC NĂNG LƯỢNG" } ?: "ĐANG SẠC").uppercase()
                        else "NĂNG LƯỢNG & NHIỆT ĐỘ PIN",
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
                            text = if (isChargingMode && (snapshot?.wattage ?: 0.0) > 0.5)
                                String.format(Locale.US, "⚡ %.1fW", snapshot!!.wattage)
                            else "${tempC}°C",
                            color = Color.White.copy(alpha = 0.92f),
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
                    label = if (isChargingMode) "Đầy pin" else "Trạng thái",
                    value = if (isChargingMode && !snapshot?.etaText.isNullOrBlank()) snapshot!!.etaText
                    else powerSummary.ifBlank { if (isCharging) "Đang sạc" else "Đang dùng" }.take(12),
                    modifier = Modifier.weight(1f)
                )
                FrostedMetricChip("Sức khỏe", sohText?.let { "$it%" } ?: if (tempC < 38) "Tốt" else "Ấm", Modifier.weight(1f))
            }
        }
    }
}

// =================================================================================
// 3. RAM — FULL-BLEED FLUID MEMORY CORE + LIVE SPARKLINE (60/120fps)
// =================================================================================
@Composable
fun FullBleedRamScene(onOpenApp: () -> Unit) {
    val context = LocalContext.current
    var usedGb by remember { mutableFloatStateOf(5.2f) }
    var totalGb by remember { mutableFloatStateOf(12.0f) }
    val history = remember { mutableStateListOf(0.42f, 0.45f, 0.44f, 0.48f, 0.46f, 0.49f, 0.47f, 0.50f) }

    LaunchedEffect(Unit) {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        while (isActive) {
            if (am != null) {
                val (tGb, uGb) = withContext(Dispatchers.IO) {
                    val mi = ActivityManager.MemoryInfo()
                    am.getMemoryInfo(mi)
                    val total = (mi.totalMem / (1024f * 1024f * 1024f)).coerceAtLeast(1f)
                    val used = ((mi.totalMem - mi.availMem) / (1024f * 1024f * 1024f)).coerceIn(0f, total)
                    total to used
                }
                totalGb = tGb
                usedGb = uGb
                val r = (usedGb / totalGb).coerceIn(0.08f, 0.96f)
                if (history.size >= 16) history.removeAt(0)
                history.add(r)
            }
            delay(1200)
        }
    }

    val ratio = (usedGb / totalGb).coerceIn(0.05f, 0.98f)
    val pct = (ratio * 100).toInt()
    val anim = rememberInfiniteTransition(label = "ramCore")
    val phase by anim.animateFloat(
        initialValue = 0f,
        targetValue = (2.0 * PI).toFloat(),
        animationSpec = infiniteRepeatable(tween(2600, easing = LinearEasing), RepeatMode.Restart),
        label = "ramPhase"
    )

    val ramAreaPath = remember { Path() }
    val ramLinePath = remember { Path() }

    Box(modifier = Modifier.fillMaxWidth().height(142.dp)) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val w = size.width
            val h = size.height
            drawRect(Brush.verticalGradient(listOf(Color(0xFF040D1C), Color(0xFF071D38), Color(0xFF030B18))))

            // Hệ vòng đồng tâm phát sáng góc phải
            val orbCenter = Offset(w * 0.80f, h * 0.34f)
            for (ring in 1..4) {
                val r = (16f + ring * 15f) + sin(phase + ring * 0.8f) * 3.5f
                drawCircle(
                    color = OceanGlowCyan.copy(alpha = 0.24f / ring),
                    radius = r,
                    center = orbCenter,
                    style = Stroke(width = 1.8f)
                )
            }
            drawCircle(
                brush = Brush.radialGradient(listOf(OceanGlowCyan.copy(alpha = 0.55f), Color.Transparent), center = orbCenter, radius = 44f),
                radius = 44f,
                center = orbCenter
            )

            // Đồ thị sóng lưu lượng RAM chất lỏng chạy ngang toàn thẻ (tái sử dụng Path 120fps)
            val pts = history.toList()
            if (pts.size >= 2) {
                ramAreaPath.reset()
                ramAreaPath.moveTo(0f, h)
                pts.forEachIndexed { idx, v ->
                    val x = w * (idx.toFloat() / (pts.size - 1))
                    val y = h * (0.86f - v * 0.42f) + sin(phase + idx * 0.6f) * 4f
                    ramAreaPath.lineTo(x, y)
                }
                ramAreaPath.lineTo(w, h)
                ramAreaPath.close()
                drawPath(
                    ramAreaPath,
                    Brush.verticalGradient(listOf(OceanGlowPrimary.copy(alpha = 0.45f), OceanGlowCyan.copy(alpha = 0.14f), Color.Transparent))
                )
                ramLinePath.reset()
                pts.forEachIndexed { idx, v ->
                    val x = w * (idx.toFloat() / (pts.size - 1))
                    val y = h * (0.86f - v * 0.42f) + sin(phase + idx * 0.6f) * 4f
                    if (idx == 0) ramLinePath.moveTo(x, y) else ramLinePath.lineTo(x, y)
                }
                drawPath(ramLinePath, OceanGlowCyan.copy(alpha = 0.85f), style = Stroke(width = 2.5f, cap = StrokeCap.Round))
            }
        }

        Column(
            modifier = Modifier.fillMaxSize().padding(start = 14.dp, end = 14.dp, top = 12.dp, bottom = 14.dp),
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.Top) {
                Column {
                    Text(
                        text = "BỘ NHỚ HỆ THỐNG (LIVE)",
                        color = OceanGlowCyan,
                        fontSize = 9.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        letterSpacing = 1.sp
                    )
                    Row(verticalAlignment = Alignment.Bottom) {
                        Text(
                            text = String.format(Locale.US, "%.1f GB", usedGb),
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
                FrostedMetricChip("Còn trống", String.format(Locale.US, "%.1f GB", (totalGb - usedGb).coerceAtLeast(0f)), Modifier.weight(1f))
                FrostedMetricChip("Tổng RAM", String.format(Locale.US, "%.0f GB", totalGb), Modifier.weight(1f))
                FrostedMetricChip("Tải", if (pct < 70) "Mượt mà" else if (pct < 85) "Trung bình" else "Cao", Modifier.weight(1f))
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

            Text(
                text = snapshot.subtitle.ifBlank { "Vuốt lên để thu gọn về nốt ruồi" },
                color = TextSecondary,
                fontSize = 13.sp,
                maxLines = 2
            )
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
