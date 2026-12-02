package com.ltm.dynamichyper.feature.islands

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.OpenInNew
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ltm.dynamichyper.MainActivity
import com.ltm.dynamichyper.feature.weather.WeatherManager
import com.ltm.dynamichyper.ui.liquid.LiquidSprings
import com.ltm.dynamichyper.ui.liquid.liquidPress
import com.ltm.dynamichyper.ui.theme.*
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.Locale
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Thẻ Bung Đảo Chờ Kính Lỏng Có Ảnh Động 60/120fps (Thời tiết • Pin • RAM).
 * Bung đàn hồi trực tiếp từ nốt ruồi camera; chạm vùng ngoài hoặc vuốt lên để co lỏng biến mất.
 */
class LiquidIslandExpandActivity : ComponentActivity() {

    companion object {
        const val EXTRA_STYLE = "extra_idle_style"
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val style = intent?.getStringExtra(EXTRA_STYLE) ?: "weather"

        setContent {
            DynamicHyperTheme {
                LiquidIslandExpandOverlay(
                    style = style,
                    onDismiss = {
                        finish()
                        @Suppress("DEPRECATION")
                        overridePendingTransition(0, 0)
                    },
                    onOpenApp = {
                        startActivity(
                            Intent(this, MainActivity::class.java).apply {
                                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
                            }
                        )
                        finish()
                    }
                )
            }
        }
    }
}

@Composable
private fun LiquidIslandExpandOverlay(
    style: String,
    onDismiss: () -> Unit,
    onOpenApp: () -> Unit
) {
    var visible by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(Unit) { visible = true }

    val scale by animateFloatAsState(
        targetValue = if (visible) 1f else 0.35f,
        animationSpec = LiquidSprings.droplet(),
        label = "expandScale"
    )
    val alpha by animateFloatAsState(
        targetValue = if (visible) 1f else 0f,
        animationSpec = tween(180),
        label = "expandAlpha"
    )

    fun dismissSmooth() {
        scope.launch {
            visible = false
            delay(170)
            onDismiss()
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.28f * alpha))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null
            ) { dismissSmooth() }
            .statusBarsPadding()
            .padding(horizontal = 16.dp, vertical = 10.dp),
        contentAlignment = Alignment.TopCenter
    ) {
        val cardShape = RoundedCornerShape(30.dp)
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .graphicsLayer {
                    scaleX = scale
                    scaleY = scale
                    this.alpha = alpha
                    transformOrigin = androidx.compose.ui.graphics.TransformOrigin(0.5f, 0f)
                }
                .pointerInput(Unit) {
                    detectVerticalDragGestures { _, dragAmount ->
                        if (dragAmount < -18f) dismissSmooth()
                    }
                }
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null
                ) { /* Consume tap inside card */ }
                .shadow(24.dp, cardShape, ambientColor = OceanGlowPrimary.copy(alpha = 0.4f), spotColor = Color.Black)
                .clip(cardShape)
                .background(
                    Brush.verticalGradient(
                        listOf(
                            Color(0xFF0E233F).copy(alpha = 0.94f),
                            Color(0xFF050F1E).copy(alpha = 0.97f)
                        )
                    )
                )
                .border(
                    width = 1.dp,
                    brush = Brush.verticalGradient(listOf(GlassHairlineTop, GlassHairlineBottom)),
                    shape = cardShape
                )
                .padding(18.dp)
        ) {
            when (style) {
                "weather" -> AnimatedWeatherExpandContent(onOpenApp = onOpenApp)
                "battery_temp" -> AnimatedBatteryExpandContent(onOpenApp = onOpenApp)
                "ram_usage" -> AnimatedRamExpandContent(onOpenApp = onOpenApp)
                else -> AnimatedWeatherExpandContent(onOpenApp = onOpenApp)
            }
        }
    }
}

@Composable
private fun AnimatedWeatherExpandContent(onOpenApp: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var weather by remember { mutableStateOf(WeatherManager.currentData) }
    var isRefreshing by remember { mutableStateOf(false) }

    val transition = rememberInfiniteTransition(label = "weatherAnim")
    val animPhase by transition.animateFloat(
        initialValue = 0f,
        targetValue = (2.0 * PI).toFloat(),
        animationSpec = infiniteRepeatable(tween(4200, easing = LinearEasing), RepeatMode.Restart),
        label = "weatherPhase"
    )
    val rainFall by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(1100, easing = LinearEasing), RepeatMode.Restart),
        label = "rainFall"
    )

    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        // Khung ảnh động Thời Tiết 60fps
        Box(
            modifier = Modifier
                .size(86.dp)
                .clip(RoundedCornerShape(22.dp))
                .background(
                    Brush.linearGradient(
                        listOf(Color(0xFF143D73), Color(0xFF0A84FF).copy(alpha = 0.55f))
                    )
                )
                .border(0.8.dp, OceanGlowCyan.copy(alpha = 0.45f), RoundedCornerShape(22.dp)),
            contentAlignment = Alignment.Center
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val w = size.width
                val h = size.height
                val code = weather.weatherCode
                val isRain = code in 51..67 || code in 80..82 || code >= 95
                val isStorm = code >= 95
                val isSunny = code <= 2

                if (isSunny) {
                    val sunCenter = Offset(w * 0.5f, h * 0.46f)
                    val pulse = 1f + sin(animPhase) * 0.08f
                    // Quầng sáng mặt trời
                    drawCircle(
                        brush = Brush.radialGradient(
                            listOf(Color(0x88FFD60A), Color.Transparent),
                            center = sunCenter,
                            radius = w * 0.44f * pulse
                        ),
                        radius = w * 0.44f * pulse,
                        center = sunCenter
                    )
                    // Tia nắng quay chậm
                    for (i in 0 until 8) {
                        val angle = animPhase * 0.35f + (i * PI.toFloat() / 4f)
                        val start = Offset(sunCenter.x + cos(angle) * 24f, sunCenter.y + sin(angle) * 24f)
                        val end = Offset(sunCenter.x + cos(angle) * 35f, sunCenter.y + sin(angle) * 35f)
                        drawLine(Color(0xFFFFE57F), start, end, strokeWidth = 3.5f, cap = StrokeCap.Round)
                    }
                    drawCircle(Color(0xFFFFD60A), radius = 19f, center = sunCenter)
                }

                // Mây kính mờ trôi nhẹ
                if (!isSunny || code in 1..2) {
                    val driftX = sin(animPhase) * 6f
                    val cy = if (isRain) h * 0.36f else h * 0.52f
                    val cloudColor = if (isStorm) Color(0xFFD0E2FF) else Color.White.copy(alpha = 0.92f)
                    drawCircle(cloudColor, radius = 18f, center = Offset(w * 0.38f + driftX, cy))
                    drawCircle(cloudColor, radius = 22f, center = Offset(w * 0.56f + driftX, cy - 5f))
                    drawCircle(cloudColor, radius = 15f, center = Offset(w * 0.70f + driftX, cy + 2f))
                    drawRoundRect(
                        color = cloudColor,
                        topLeft = Offset(w * 0.25f + driftX, cy - 2f),
                        size = Size(w * 0.52f, 20f),
                        cornerRadius = CornerRadius(12f, 12f)
                    )
                }

                // Hạt mưa rơi liên tục + sóng đáy
                if (isRain) {
                    val dropPositions = listOf(0.28f, 0.44f, 0.60f, 0.74f)
                    dropPositions.forEachIndexed { idx, rx ->
                        val p = (rainFall + idx * 0.27f) % 1f
                        val y = h * 0.52f + p * (h * 0.40f)
                        val x = w * rx - p * 6f
                        drawLine(
                            color = OceanGlowCyan.copy(alpha = 1f - p * 0.6f),
                            start = Offset(x, y),
                            end = Offset(x - 3f, y + 11f),
                            strokeWidth = 3f,
                            cap = StrokeCap.Round
                        )
                    }
                    if (isStorm && sin(animPhase * 3f) > 0.82f) {
                        val bolt = Path().apply {
                            moveTo(w * 0.52f, h * 0.48f)
                            lineTo(w * 0.44f, h * 0.66f)
                            lineTo(w * 0.53f, h * 0.66f)
                            lineTo(w * 0.47f, h * 0.84f)
                        }
                        drawPath(bolt, Color(0xFFFFE57F), style = Stroke(width = 3.5f, cap = StrokeCap.Round))
                    }
                }
            }
        }

        Spacer(modifier = Modifier.width(14.dp))

        Column(modifier = Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.Bottom) {
                Text(
                    text = "${weather.temp}°C",
                    color = TextPrimary,
                    fontSize = 28.sp,
                    fontWeight = FontWeight.Bold
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = weather.condition,
                    color = OceanGlowCyan,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(bottom = 4.dp)
                )
            }
            Text(
                text = "${weather.city} • Cảm giác ${weather.apparentTemp}°C",
                color = TextSecondary,
                fontSize = 12.sp
            )
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = "Ẩm ${weather.humidity}%  •  ${weather.tempMin}° / ${weather.tempMax}°C",
                color = TextSecondary.copy(alpha = 0.85f),
                fontSize = 11.5.sp
            )
        }

        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            MiniGlassIconButton(
                icon = Icons.Default.Refresh,
                tint = if (isRefreshing) OceanGlowCyan else TextPrimary,
                onClick = {
                    scope.launch {
                        isRefreshing = true
                        WeatherManager.fetchWeatherDirect()
                        weather = WeatherManager.currentData
                        isRefreshing = false
                    }
                }
            )
            MiniGlassIconButton(icon = Icons.Default.OpenInNew, tint = TextSecondary, onClick = onOpenApp)
        }
    }
}

@Composable
private fun AnimatedBatteryExpandContent(onOpenApp: () -> Unit) {
    val context = LocalContext.current
    var batteryPct by remember { mutableIntStateOf(80) }
    var tempC by remember { mutableIntStateOf(34) }
    var isCharging by remember { mutableStateOf(false) }
    var summary by remember { mutableStateOf("") }
    var sohText by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) {
        sohText = try {
            Settings.Secure.getString(context.contentResolver, "pc_sec_user0_ui_soh")?.takeIf { it.isNotBlank() }
        } catch (_: Throwable) { null }
        while (isActive) {
            val sticky = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            val lvl = sticky?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
            val scale = sticky?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
            if (lvl >= 0 && scale > 0) batteryPct = (lvl * 100 / scale).coerceIn(0, 100)
            val status = sticky?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
            isCharging = status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL
            tempC = IdleIslandRenderer.getBatteryTemperature(context)
            summary = IdleIslandRenderer.getBatteryPowerSummary(context)
            delay(1500)
        }
    }

    val liquidColor = when {
        tempC < 38 -> AppleGreen
        tempC <= 42 -> AppleOrange
        else -> CoralRed
    }
    val waveTransition = rememberInfiniteTransition(label = "batteryWave")
    val wavePhase by waveTransition.animateFloat(
        initialValue = 0f,
        targetValue = (2.0 * PI).toFloat(),
        animationSpec = infiniteRepeatable(tween(2000, easing = LinearEasing), RepeatMode.Restart),
        label = "batPhase"
    )
    val bubbleRise by waveTransition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(1800, easing = LinearEasing), RepeatMode.Restart),
        label = "batBubble"
    )

    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        // Bình chứa chất lỏng Pin 60fps
        Box(
            modifier = Modifier
                .size(width = 76.dp, height = 88.dp)
                .clip(RoundedCornerShape(22.dp))
                .background(Color.White.copy(alpha = 0.06f))
                .border(1.dp, liquidColor.copy(alpha = 0.55f), RoundedCornerShape(22.dp)),
            contentAlignment = Alignment.Center
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val w = size.width
                val h = size.height
                val levelY = h * (1f - (batteryPct / 100f).coerceIn(0.08f, 0.96f))

                // Lớp sóng sau
                val backWave = Path().apply {
                    moveTo(0f, h)
                    for (x in 0..w.toInt() step 4) {
                        val y = levelY + sin(wavePhase + x * 0.08f + 1.4f) * 6f
                        lineTo(x.toFloat(), y)
                    }
                    lineTo(w, h)
                    close()
                }
                drawPath(backWave, liquidColor.copy(alpha = 0.38f))

                // Lớp sóng chính
                val frontWave = Path().apply {
                    moveTo(0f, h)
                    for (x in 0..w.toInt() step 4) {
                        val y = levelY + sin(wavePhase + x * 0.09f) * 5.5f
                        lineTo(x.toFloat(), y)
                    }
                    lineTo(w, h)
                    close()
                }
                drawPath(
                    frontWave,
                    Brush.verticalGradient(listOf(liquidColor.copy(alpha = 0.88f), liquidColor.copy(alpha = 0.55f)))
                )

                // Bong bóng khí bay lên khi đang sạc
                if (isCharging) {
                    listOf(0.28f, 0.52f, 0.74f).forEachIndexed { i, rx ->
                        val p = (bubbleRise + i * 0.33f) % 1f
                        val by = h - p * (h - levelY)
                        drawCircle(
                            color = Color.White.copy(alpha = (1f - p) * 0.7f),
                            radius = 3.5f + (i % 2) * 1.5f,
                            center = Offset(w * rx, by)
                        )
                    }
                }
            }
            Text(
                text = "$batteryPct%",
                color = Color.White,
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold
            )
        }

        Spacer(modifier = Modifier.width(14.dp))

        Column(modifier = Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.Bottom) {
                Text(
                    text = "${tempC}°C",
                    color = TextPrimary,
                    fontSize = 27.sp,
                    fontWeight = FontWeight.Bold
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = when {
                        tempC < 38 -> "Mát mẻ"
                        tempC <= 42 -> "Hơi ấm"
                        else -> "Nóng"
                    },
                    color = liquidColor,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(bottom = 4.dp)
                )
            }
            Text(
                text = summary.ifBlank { if (isCharging) "Đang nạp pin" else "Đang dùng pin" },
                color = TextSecondary,
                fontSize = 12.sp
            )
            if (sohText != null) {
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = "Sức khỏe pin (SoH): $sohText%",
                    color = OceanGlowCyan,
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.Medium
                )
            }
        }

        MiniGlassIconButton(icon = Icons.Default.OpenInNew, tint = TextSecondary, onClick = onOpenApp)
    }
}

@Composable
private fun AnimatedRamExpandContent(onOpenApp: () -> Unit) {
    val context = LocalContext.current
    var usedGb by remember { mutableFloatStateOf(4.0f) }
    var totalGb by remember { mutableFloatStateOf(12.0f) }

    LaunchedEffect(Unit) {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        while (isActive) {
            if (am != null) {
                val mi = ActivityManager.MemoryInfo()
                am.getMemoryInfo(mi)
                totalGb = (mi.totalMem / (1024f * 1024f * 1024f)).coerceAtLeast(1f)
                usedGb = ((mi.totalMem - mi.availMem) / (1024f * 1024f * 1024f)).coerceIn(0f, totalGb)
            }
            delay(1500)
        }
    }

    val ratio = (usedGb / totalGb).coerceIn(0.05f, 0.98f)
    val pct = (ratio * 100).toInt()
    val waveTransition = rememberInfiniteTransition(label = "ramOrbWave")
    val wavePhase by waveTransition.animateFloat(
        initialValue = 0f,
        targetValue = (2.0 * PI).toFloat(),
        animationSpec = infiniteRepeatable(tween(2300, easing = LinearEasing), RepeatMode.Restart),
        label = "ramPhase"
    )
    val pulse by waveTransition.animateFloat(
        initialValue = 0.92f,
        targetValue = 1.06f,
        animationSpec = infiniteRepeatable(tween(1800, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "ramPulse"
    )

    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        // Quả cầu chất lỏng RAM 60fps
        Box(
            modifier = Modifier
                .size(86.dp)
                .clip(CircleShape)
                .background(Color.White.copy(alpha = 0.05f))
                .border(1.2.dp, OceanGlowCyan.copy(alpha = 0.6f), CircleShape),
            contentAlignment = Alignment.Center
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val w = size.width
                val h = size.height
                val levelY = h * (1f - ratio)

                val waveBack = Path().apply {
                    moveTo(0f, h)
                    for (x in 0..w.toInt() step 4) {
                        lineTo(x.toFloat(), levelY + sin(wavePhase + x * 0.09f + 1.5f) * 5.5f)
                    }
                    lineTo(w, h)
                    close()
                }
                drawPath(waveBack, OceanGlowPrimary.copy(alpha = 0.42f))

                val waveFront = Path().apply {
                    moveTo(0f, h)
                    for (x in 0..w.toInt() step 4) {
                        lineTo(x.toFloat(), levelY + sin(wavePhase + x * 0.1f) * 5f)
                    }
                    lineTo(w, h)
                    close()
                }
                drawPath(
                    waveFront,
                    Brush.verticalGradient(listOf(OceanGlowCyan.copy(alpha = 0.85f), OceanGlowPrimary.copy(alpha = 0.65f)))
                )

                // Vòng xung nhịp nhẹ
                drawCircle(
                    color = OceanGlowCyan.copy(alpha = 0.35f),
                    radius = (w * 0.46f) * pulse,
                    style = Stroke(width = 2f)
                )
            }
            Text(
                text = "$pct%",
                color = Color.White,
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold
            )
        }

        Spacer(modifier = Modifier.width(14.dp))

        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = String.format(Locale.US, "%.1f GB", usedGb),
                color = TextPrimary,
                fontSize = 26.sp,
                fontWeight = FontWeight.Bold
            )
            Text(
                text = String.format(Locale.US, "Còn trống %.1f / %.0f GB RAM", (totalGb - usedGb).coerceAtLeast(0f), totalGb),
                color = OceanGlowCyan,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = "Cập nhật trực tiếp • Vuốt lên để đóng",
                color = TextSecondary,
                fontSize = 11.sp
            )
        }

        MiniGlassIconButton(icon = Icons.Default.OpenInNew, tint = TextSecondary, onClick = onOpenApp)
    }
}

@Composable
private fun MiniGlassIconButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    tint: Color,
    onClick: () -> Unit
) {
    Box(
        modifier = Modifier
            .size(34.dp)
            .clip(CircleShape)
            .background(Color.White.copy(alpha = 0.08f))
            .border(0.7.dp, GlassBorderSubtle, CircleShape)
            .liquidPress(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Icon(imageVector = icon, contentDescription = null, tint = tint, modifier = Modifier.size(16.dp))
    }
}
