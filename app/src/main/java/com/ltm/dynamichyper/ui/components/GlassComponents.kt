package com.ltm.dynamichyper.ui.components

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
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
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.ltm.dynamichyper.feature.islands.LiquidCardAgslBackdrop
import com.ltm.dynamichyper.feature.islands.rememberDeviceTiltX
import com.ltm.dynamichyper.ui.liquid.*
import com.ltm.dynamichyper.ui.theme.*
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.hazeChild
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Nền ánh sáng chất lỏng Xanh Biển dịu mắt (Ocean Blue Liquid Ambient Background)
 * Đặt phía sau lớp `haze` để toàn bộ thẻ kính mờ & thanh điều hướng khúc xạ ánh sáng chân thực.
 */
@Composable
fun OceanLiquidBackground(
    modifier: Modifier = Modifier
) {
    val transition = rememberInfiniteTransition(label = "oceanLiquidDrift")
    val drift1 by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 12000, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "drift1"
    )
    val drift2 by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 15000, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "drift2"
    )

    Canvas(
        modifier = modifier
            .fillMaxSize()
            .background(DarkBackground)
    ) {
        val w = size.width
        val h = size.height

        // Đốm ánh sáng xanh biển phía trên trái (trôi chậm như sóng nước)
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(
                    OceanGlowPrimary.copy(alpha = 0.22f),
                    OceanGlowDeep.copy(alpha = 0.08f),
                    Color.Transparent
                ),
                center = Offset(w * (0.18f + 0.14f * drift1), h * (0.12f + 0.06f * drift2)),
                radius = w * 0.85f
            ),
            radius = w * 0.85f,
            center = Offset(w * (0.18f + 0.14f * drift1), h * (0.12f + 0.06f * drift2))
        )

        // Đốm ánh sáng cyan dịu phía giữa phải
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(
                    OceanGlowCyan.copy(alpha = 0.14f),
                    OceanGlowPrimary.copy(alpha = 0.05f),
                    Color.Transparent
                ),
                center = Offset(w * (0.86f - 0.14f * drift2), h * (0.44f + 0.08f * drift1)),
                radius = w * 0.78f
            ),
            radius = w * 0.78f,
            center = Offset(w * (0.86f - 0.14f * drift2), h * (0.44f + 0.08f * drift1))
        )

        // Ánh sáng đáy sâu phía sau FloatingGlassBottomBar để kính mờ đáy nổi bật
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(
                    OceanGlowDeep.copy(alpha = 0.24f),
                    OceanGlowPrimary.copy(alpha = 0.07f),
                    Color.Transparent
                ),
                center = Offset(w * (0.5f + 0.12f * (drift1 - 0.5f)), h * 0.92f),
                radius = w * 0.82f
            ),
            radius = w * 0.82f,
            center = Offset(w * (0.5f + 0.12f * (drift1 - 0.5f)), h * 0.92f)
        )
    }
}

/**
 * Hiệu ứng giọt nước chất lỏng đàn hồi (Fluid Liquid Droplet Squash & Stretch) khi nhấn
 */
@Composable
fun Modifier.liquidBubbleBounce(
    onClick: () -> Unit,
    scaleDown: Float = 0.94f
): Modifier {
    var isPressed by remember { mutableStateOf(false) }
    val scaleX by animateFloatAsState(
        targetValue = if (isPressed) (scaleDown + 0.07f).coerceAtMost(1.03f) else 1f,
        animationSpec = spring(
            dampingRatio = 0.44f,
            stiffness = 380f
        ),
        label = "dropletScaleX"
    )
    val scaleY by animateFloatAsState(
        targetValue = if (isPressed) scaleDown else 1f,
        animationSpec = spring(
            dampingRatio = 0.44f,
            stiffness = 340f
        ),
        label = "dropletScaleY"
    )
    val haptic = LocalHapticFeedback.current

    return this
        .graphicsLayer {
            this.scaleX = scaleX
            this.scaleY = scaleY
        }
        .pointerInput(Unit) {
            detectTapGestures(
                onPress = {
                    isPressed = true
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

/**
 * Tiêu đề nhóm tối giản kiểu iOS đặt ngay phía trên LiquidGlassCard
 */
@Composable
fun GlassSectionHeader(
    title: String,
    subtitle: String? = null,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 6.dp, vertical = 2.dp)
    ) {
        Text(
            text = title.uppercase(),
            style = Typography.labelMedium.copy(
                color = OceanGlowCyan.copy(alpha = 0.82f),
                fontWeight = FontWeight.SemiBold,
                fontSize = 11.5.sp,
                letterSpacing = 0.8.sp
            ),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        if (!subtitle.isNullOrBlank()) {
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = subtitle,
                style = Typography.bodySmall.copy(
                    color = TextSecondary,
                    fontSize = 11.5.sp
                ),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

/**
 * Viên thuốc thao tác Kính Lỏng gọn gàng có hiệu ứng giọt nước chất lỏng khi chạm
 */
@Composable
fun GlassActionPill(
    text: String,
    icon: ImageVector,
    active: Boolean,
    accentColor: Color = AppleBlue,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val bgColor by animateColorAsState(
        targetValue = if (active) accentColor.copy(alpha = 0.22f) else Color.White.copy(alpha = 0.06f),
        animationSpec = spring(dampingRatio = 0.65f, stiffness = 350f),
        label = "pillBg"
    )
    val borderColor by animateColorAsState(
        targetValue = if (active) accentColor.copy(alpha = 0.55f) else GlassBorderSubtle,
        animationSpec = spring(dampingRatio = 0.65f, stiffness = 350f),
        label = "pillBorder"
    )
    val contentColor by animateColorAsState(
        targetValue = if (active) Color.White else TextSecondary,
        animationSpec = spring(),
        label = "pillContent"
    )

    Row(
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .background(bgColor)
            .border(0.75.dp, borderColor, RoundedCornerShape(14.dp))
            .liquidBubbleBounce(onClick = onClick, scaleDown = 0.93f)
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = if (active) accentColor else TextSecondary,
            modifier = Modifier.size(14.dp)
        )
        Spacer(modifier = Modifier.width(6.dp))
        Text(
            text = text,
            color = contentColor,
            fontSize = 11.5.sp,
            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

/**
 * Thẻ Liquid Glass tông Xanh Biển trong mờ hiện đại (hazeChild + hairline phản quang sắc nét)
 */
@Composable
fun LiquidGlassCard(
    modifier: Modifier = Modifier,
    hazeState: HazeState? = null,
    cornerRadius: Dp = 24.dp,
    content: @Composable ColumnScope.() -> Unit
) {
    val shape = RoundedCornerShape(cornerRadius)

    val baseModifier = if (hazeState != null) {
        modifier.clip(shape).hazeChild(hazeState)
    } else {
        modifier
    }

    Box(
        modifier = baseModifier
            .shadow(
                elevation = 10.dp,
                shape = shape,
                ambientColor = OceanGlowDeep.copy(alpha = 0.25f),
                spotColor = Color.Black.copy(alpha = 0.45f)
            )
            .clip(shape)
            .background(
                Brush.verticalGradient(
                    listOf(
                        GlassFillTop,
                        GlassFillBottom
                    )
                )
            )
            .border(
                width = 0.8.dp,
                brush = Brush.verticalGradient(
                    listOf(
                        GlassHairlineTop,
                        GlassHairlineBottom
                    )
                ),
                shape = shape
            )
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            content = content
        )
    }
}

/**
 * Switch gạt chuẩn iOS với hiệu ứng nảy bóng nước (Water Droplet Snap)
 */
@Composable
fun CupertinoSwitch(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier
) {
    val haptic = LocalHapticFeedback.current

    // Vị trí nảy đàn hồi như giọt nước
    val thumbPosition by animateDpAsState(
        targetValue = if (checked) 24.dp else 2.dp,
        animationSpec = spring(dampingRatio = 0.55f, stiffness = 320f),
        label = "thumb"
    )
    val trackColor by animateColorAsState(
        targetValue = if (checked) AppleTeal else Color(0xFF39393D),
        animationSpec = spring(),
        label = "track"
    )

    Box(
        modifier = modifier
            .width(51.dp)
            .height(31.dp)
            .clip(CircleShape)
            .background(trackColor)
            .border(0.5.dp, Color.White.copy(alpha = 0.15f), CircleShape)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null
            ) {
                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                onCheckedChange(!checked)
            }
            .padding(horizontal = 2.dp),
        contentAlignment = Alignment.CenterStart
    ) {
        Box(
            modifier = Modifier
                .offset(x = thumbPosition)
                .size(27.dp)
                .shadow(elevation = 6.dp, shape = CircleShape, spotColor = Color.Black.copy(alpha = 0.4f))
                .clip(CircleShape)
                .background(
                    Brush.verticalGradient(
                        listOf(
                            Color.White,
                            Color(0xFFEBEBF0)
                        )
                    )
                )
        ) {
            // Điểm sáng phản chiếu trên viên bi nước (Specular Reflection)
            Box(
                modifier = Modifier
                    .size(8.dp)
                    .offset(x = 5.dp, y = 4.dp)
                    .clip(CircleShape)
                    .background(Color.White.copy(alpha = 0.9f))
            )
        }
    }
}

/**
 * Mục cài đặt với tiêu đề, mô tả và công tắc Switch
 */
@Composable
fun GlassSettingItem(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    icon: ImageVector? = null,
    modifier: Modifier = Modifier
) {
    var showInfoDialog by remember { mutableStateOf(false) }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Row(
            modifier = Modifier
                .weight(1f)
                .padding(end = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = title,
                style = Typography.titleMedium.copy(fontWeight = FontWeight.SemiBold, color = TextPrimary),
                modifier = Modifier.weight(1f, fill = false)
            )
            if (subtitle.isNotBlank()) {
                Spacer(modifier = Modifier.width(8.dp))
                Box(
                    modifier = Modifier
                        .size(20.dp)
                        .clip(CircleShape)
                        .background(Color.White.copy(alpha = 0.08f))
                        .border(0.8.dp, GlassBorderSubtle, CircleShape)
                        .clickable { showInfoDialog = true },
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "?",
                        color = TextSecondary,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }
        CupertinoSwitch(
            checked = checked,
            onCheckedChange = onCheckedChange
        )
    }

    if (showInfoDialog) {
        AlertDialog(
            onDismissRequest = { showInfoDialog = false },
            containerColor = Color(0xFF141824),
            shape = RoundedCornerShape(22.dp),
            title = {
                Text(
                    text = title,
                    style = Typography.titleMedium.copy(fontWeight = FontWeight.Bold, color = TextPrimary)
                )
            },
            text = {
                Text(
                    text = subtitle,
                    style = Typography.bodyMedium.copy(color = TextSecondary, lineHeight = 20.sp)
                )
            },
            confirmButton = {
                TextButton(onClick = { showInfoDialog = false }) {
                    Text("Đã hiểu", color = AppleTeal, fontWeight = FontWeight.SemiBold)
                }
            }
        )
    }
}

/**
 * Nút bấm tràn viền kiểu Liquid Glass với hiệu ứng giọt nước nảy đàn hồi
 */
@Composable
fun LiquidActionButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    brush: Brush = LiquidGlowGradient
) {
    var isPressed by remember { mutableStateOf(false) }
    val scale by animateFloatAsState(
        targetValue = if (isPressed) 0.95f else 1f,
        animationSpec = spring(dampingRatio = 0.5f, stiffness = 380f),
        label = "buttonBubbleScale"
    )
    val haptic = LocalHapticFeedback.current

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(54.dp)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .shadow(14.dp, RoundedCornerShape(22.dp), spotColor = AppleBlue.copy(alpha = 0.6f))
            .clip(RoundedCornerShape(22.dp))
            .background(brush)
            .pointerInput(Unit) {
                detectTapGestures(
                    onPress = {
                        isPressed = true
                        tryAwaitRelease()
                        isPressed = false
                    },
                    onTap = {
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        onClick()
                    }
                )
            }
            .border(
                1.dp,
                Brush.verticalGradient(
                    listOf(Color.White.copy(alpha = 0.5f), Color.White.copy(alpha = 0.12f))
                ),
                RoundedCornerShape(22.dp)
            ),
        contentAlignment = Alignment.Center
    ) {
        // Ánh sáng bóng nước trên nút bấm
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(26.dp)
                .align(Alignment.TopCenter)
                .background(
                    Brush.verticalGradient(
                        listOf(Color.White.copy(alpha = 0.22f), Color.Transparent)
                    )
                )
        )

        Text(
            text = text,
            color = Color.White,
            fontWeight = FontWeight.Bold,
            fontSize = 15.sp,
            letterSpacing = 0.5.sp
        )
    }
}

/**
 * Nút bấm kính lỏng nhỏ gọn
 */
@Composable
fun GlassCompactButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    isPrimary: Boolean = false,
    color: Color = AppleBlue
) {
    val haptic = LocalHapticFeedback.current
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .background(color.copy(alpha = if (isPrimary) 0.25f else 0.12f))
            .border(1.dp, color.copy(alpha = if (isPrimary) 0.5f else 0.25f), RoundedCornerShape(12.dp))
            .clickable {
                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                onClick()
            }
            .padding(horizontal = 12.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = text,
            color = color,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            softWrap = false
        )
    }
}

/**
 * Chip vi mạch EMV mạ vàng trên thẻ ngân hàng
 */
@Composable
fun GoldenEmvChip(modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .size(width = 38.dp, height = 28.dp)
            .clip(RoundedCornerShape(6.dp))
            .background(
                Brush.linearGradient(
                    listOf(
                        Color(0xFFFFDF70),
                        Color(0xFFD4AF37),
                        Color(0xFFAA820A)
                    )
                )
            )
            .border(0.5.dp, Color(0xFFFFEFA6), RoundedCornerShape(6.dp))
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val w = size.width
            val h = size.height
            val strokeWidth = 1f
            val lineColor = Color(0xFF6B4C00)

            drawLine(lineColor, Offset(0f, h * 0.4f), Offset(w * 0.4f, h * 0.4f), strokeWidth)
            drawLine(lineColor, Offset(0f, h * 0.6f), Offset(w * 0.4f, h * 0.6f), strokeWidth)
            drawLine(lineColor, Offset(w * 0.4f, 0f), Offset(w * 0.4f, h), strokeWidth)
            drawLine(lineColor, Offset(w * 0.6f, 0f), Offset(w * 0.6f, h), strokeWidth)
            drawLine(lineColor, Offset(w * 0.6f, h * 0.5f), Offset(w, h * 0.5f), strokeWidth)
            drawRoundRect(
                color = lineColor,
                topLeft = Offset(w * 0.4f, h * 0.35f),
                size = Size(w * 0.2f, h * 0.3f),
                cornerRadius = CornerRadius(2f, 2f),
                style = androidx.compose.ui.graphics.drawscope.Stroke(strokeWidth)
            )
        }
    }
}

/**
 * Hàng tinh gọn OTA & Ủng hộ tác giả (Compact Dual-Bubble Row)
 * Cực kỳ gọn gàng (~76dp), thay thế 2 thẻ to chiếm hơn 350dp
 */
@Composable
fun CompactOtaAndDonateRow(
    currentVersion: String,
    isCheckingUpdate: Boolean,
    onCheckUpdateClick: () -> Unit,
    onDonateClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        // 1. Thẻ con OTA Cập Nhật (Trái)
        Box(
            modifier = Modifier
                .weight(1f)
                .height(86.dp)
                .shadow(10.dp, RoundedCornerShape(20.dp), spotColor = AppleBlue.copy(alpha = 0.3f))
                .clip(RoundedCornerShape(20.dp))
                .background(
                    Brush.verticalGradient(
                        listOf(Color(0xFF202B3A).copy(alpha = 0.85f), Color(0xFF101622).copy(alpha = 0.92f))
                    )
                )
                .border(
                    1.dp,
                    Brush.verticalGradient(listOf(AppleBlue.copy(alpha = 0.5f), Color.White.copy(alpha = 0.08f))),
                    RoundedCornerShape(20.dp)
                )
                .liquidBubbleBounce(onClick = onCheckUpdateClick)
                .padding(horizontal = 12.dp, vertical = 9.dp)
        ) {
            Column(
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .size(26.dp)
                            .clip(CircleShape)
                            .background(AppleBlue.copy(alpha = 0.25f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.CloudDownload,
                            contentDescription = null,
                            tint = AppleBlue,
                            modifier = Modifier.size(15.dp)
                        )
                    }
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(AppleTeal.copy(alpha = 0.2f))
                            .padding(horizontal = 6.dp, vertical = 2.dp)
                    ) {
                        Text(
                            text = currentVersion,
                            color = AppleTeal,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            softWrap = false
                        )
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f, fill = false)) {
                        Text(
                            text = "Cập Nhật OTA",
                            color = Color.White,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = if (isCheckingUpdate) "Đang kiểm tra..." else "Kiểm tra bản mới",
                            color = TextSecondary,
                            fontSize = 10.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Icon(
                        imageVector = Icons.Default.ChevronRight,
                        contentDescription = null,
                        tint = AppleBlue,
                        modifier = Modifier.size(16.dp)
                    )
                }
            }
        }

        // 2. Thẻ con Ủng Hộ Tác Giả (Phải)
        Box(
            modifier = Modifier
                .weight(1f)
                .height(86.dp)
                .shadow(10.dp, RoundedCornerShape(20.dp), spotColor = Color(0xFFFF2D55).copy(alpha = 0.3f))
                .clip(RoundedCornerShape(20.dp))
                .background(
                    Brush.verticalGradient(
                        listOf(Color(0xFF331626).copy(alpha = 0.85f), Color(0xFF1A0B14).copy(alpha = 0.92f))
                    )
                )
                .border(
                    1.dp,
                    Brush.verticalGradient(listOf(Color(0xFFFF2D55).copy(alpha = 0.5f), Color.White.copy(alpha = 0.08f))),
                    RoundedCornerShape(20.dp)
                )
                .liquidBubbleBounce(onClick = onDonateClick)
                .padding(horizontal = 12.dp, vertical = 9.dp)
        ) {
            Column(
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .size(26.dp)
                            .clip(CircleShape)
                            .background(Color(0xFFFF2D55).copy(alpha = 0.25f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.Favorite,
                            contentDescription = null,
                            tint = Color(0xFFFF4D6A),
                            modifier = Modifier.size(15.dp)
                        )
                    }
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(Color(0xFFE01A22).copy(alpha = 0.25f))
                            .padding(horizontal = 6.dp, vertical = 2.dp)
                    ) {
                        Text(
                            text = "TCB",
                            color = Color(0xFFFF4D4D),
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            softWrap = false
                        )
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f, fill = false)) {
                        Text(
                            text = "Ủng Hộ Tác Giả",
                            color = Color.White,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = "4444...790 (Chạm xem)",
                            color = TextSecondary,
                            fontSize = 10.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Icon(
                        imageVector = Icons.Default.ChevronRight,
                        contentDescription = null,
                        tint = Color(0xFFFF4D6A),
                        modifier = Modifier.size(16.dp)
                    )
                }
            }
        }
    }
}

/**
 * Hộp thoại Thẻ Ủng Hộ Tác Giả chuẩn Kính Lỏng 3.0 (AGSL GPU + nghiêng máy + sóng nước chạm + bung giọt nước).
 */
@Composable
fun DonateBankDialog(
    bankName: String,
    accountNumber: String,
    accountOwner: String,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()

    var visible by remember { mutableStateOf(false) }
    var isClosing by remember { mutableStateOf(false) }
    var copied by remember { mutableStateOf(false) }
    val tiltX = rememberDeviceTiltX()
    var touchPos by remember { mutableStateOf(Offset.Unspecified) }
    var touchTriggerId by remember { mutableLongStateOf(0L) }

    fun dismissSmooth() {
        if (isClosing) return
        isClosing = true
        scope.launch {
            visible = false
            delay(130)
            onDismiss()
        }
    }

    fun copyAccountNumber() {
        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText("Bank Account", accountNumber))
        Toast.makeText(context, "Đã sao chép số tài khoản: $accountNumber", Toast.LENGTH_SHORT).show()
        copied = true
        scope.launch {
            delay(1800)
            copied = false
        }
    }

    LaunchedEffect(Unit) { visible = true }

    val scale by animateFloatAsState(
        targetValue = if (visible) 1f else 0.76f,
        animationSpec = LiquidSprings.droplet(),
        label = "donateDialogScale"
    )
    val alpha by animateFloatAsState(
        targetValue = if (visible) 1f else 0f,
        animationSpec = tween(140),
        label = "donateDialogAlpha"
    )

    val donateAccent = Color(0xFFFF4D6D)
    val cardShape = RoundedCornerShape(28.dp)

    Dialog(
        onDismissRequest = { dismissSmooth() },
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.56f * alpha))
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null
                ) { dismissSmooth() }
                .padding(horizontal = 24.dp),
            contentAlignment = Alignment.Center
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 360.dp)
                    .graphicsLayer {
                        scaleX = scale
                        scaleY = scale
                        this.alpha = alpha
                    }
                    .shadow(
                        elevation = 28.dp,
                        shape = cardShape,
                        ambientColor = donateAccent.copy(alpha = 0.42f),
                        spotColor = Color.Black.copy(alpha = 0.90f)
                    )
                    .clip(cardShape)
                    .pointerInput(Unit) {
                        detectTapGestures { pos ->
                            touchPos = pos
                            touchTriggerId++
                        }
                    }
                    .border(
                        width = 0.85.dp,
                        brush = Brush.linearGradient(
                            listOf(
                                Color.White.copy(alpha = 0.46f),
                                OceanGlowCyan.copy(alpha = 0.24f),
                                donateAccent.copy(alpha = 0.36f)
                            )
                        ),
                        shape = cardShape
                    )
            ) {
                LiquidCardAgslBackdrop(
                    baseColor = Color(0xFF071426),
                    accentA = OceanGlowPrimary,
                    accentB = donateAccent,
                    tiltX = tiltX,
                    touchPos = touchPos,
                    touchTriggerId = touchTriggerId,
                    modifier = Modifier.matchParentSize()
                )

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(20.dp)
                ) {
                    // Hàng trên: Tiêu đề + Badge Ngân hàng + Nút đóng tròn kính mờ
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.weight(1f, fill = false).padding(end = 8.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(32.dp)
                                    .clip(CircleShape)
                                    .background(donateAccent.copy(alpha = 0.22f))
                                    .border(0.75.dp, Color.White.copy(alpha = 0.36f), CircleShape),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Favorite,
                                    contentDescription = null,
                                    tint = donateAccent,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                            Spacer(modifier = Modifier.width(10.dp))
                            Text(
                                text = "Ủng Hộ Tác Giả",
                                color = Color.White,
                                fontWeight = FontWeight.Bold,
                                fontSize = 15.sp,
                                maxLines = 1,
                                softWrap = false
                            )
                        }

                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .background(Color(0xFFE01A22).copy(alpha = 0.24f))
                                    .border(0.65.dp, Color(0xFFFF6B7A).copy(alpha = 0.65f), CircleShape)
                                    .padding(horizontal = 10.dp, vertical = 4.dp)
                            ) {
                                Text(
                                    text = bankName.uppercase(),
                                    color = Color.White,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 10.sp,
                                    maxLines = 1,
                                    softWrap = false
                                )
                            }
                            Box(
                                modifier = Modifier
                                    .size(28.dp)
                                    .clip(CircleShape)
                                    .background(Color.White.copy(alpha = 0.12f))
                                    .border(0.65.dp, Color.White.copy(alpha = 0.28f), CircleShape)
                                    .liquidPress(rippleColor = OceanGlowCyan, onClick = { dismissSmooth() }),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Close,
                                    contentDescription = "Đóng",
                                    tint = Color.White,
                                    modifier = Modifier.size(15.dp)
                                )
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(18.dp))

                    // Chip EMV 24K & Sóng NFC
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        GoldenEmvChip()
                        Icon(
                            imageVector = Icons.Default.Nfc,
                            contentDescription = null,
                            tint = Color.White.copy(alpha = 0.52f),
                            modifier = Modifier.size(24.dp)
                        )
                    }

                    Spacer(modifier = Modifier.height(16.dp))

                    // Viên kính mờ chứa Số tài khoản (nhấn trực tiếp cũng sao chép lỏng)
                    val capsuleShape = RoundedCornerShape(18.dp)
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(capsuleShape)
                            .background(Color.White.copy(alpha = 0.08f))
                            .border(
                                width = 0.65.dp,
                                brush = Brush.linearGradient(
                                    listOf(
                                        Color.White.copy(alpha = 0.30f),
                                        Color.White.copy(alpha = 0.08f)
                                    )
                                ),
                                shape = capsuleShape
                            )
                            .liquidPress(rippleColor = OceanGlowCyan, onClick = { copyAccountNumber() })
                            .padding(horizontal = 14.dp, vertical = 12.dp)
                    ) {
                        Text(
                            text = "SỐ TÀI KHOẢN",
                            style = Typography.labelSmall.copy(
                                color = Color.White.copy(alpha = 0.62f),
                                letterSpacing = 1.sp,
                                fontSize = 10.sp
                            ),
                            maxLines = 1,
                            softWrap = false
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = "4444 • 444 • 790",
                            fontSize = 20.sp,
                            fontWeight = FontWeight.Bold,
                            color = Color.White,
                            letterSpacing = 1.sp,
                            maxLines = 1,
                            softWrap = false
                        )
                    }

                    Spacer(modifier = Modifier.height(14.dp))

                    // Chủ tài khoản & Nút Sao Chép kính lỏng
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                            Text(
                                text = "CHỦ TÀI KHOẢN",
                                style = Typography.labelSmall.copy(
                                    color = Color.White.copy(alpha = 0.62f),
                                    letterSpacing = 1.sp,
                                    fontSize = 10.sp
                                ),
                                maxLines = 1,
                                softWrap = false
                            )
                            Spacer(modifier = Modifier.height(2.dp))
                            Text(
                                text = accountOwner.uppercase(),
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Bold,
                                color = Color.White,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }

                        Box(
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(
                                    Brush.linearGradient(
                                        listOf(
                                            (if (copied) AppleGreen else OceanGlowPrimary).copy(alpha = 0.42f),
                                            (if (copied) AppleGreen else OceanGlowCyan).copy(alpha = 0.24f)
                                        )
                                    )
                                )
                                .border(
                                    0.7.dp,
                                    Brush.linearGradient(
                                        listOf(
                                            Color.White.copy(alpha = 0.48f),
                                            (if (copied) AppleGreen else OceanGlowCyan).copy(alpha = 0.30f)
                                        )
                                    ),
                                    CircleShape
                                )
                                .liquidPress(
                                    rippleColor = if (copied) AppleGreen else OceanGlowCyan,
                                    onClick = { copyAccountNumber() }
                                )
                                .padding(horizontal = 14.dp, vertical = 9.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(
                                    imageVector = if (copied) Icons.Default.Check else Icons.Default.ContentCopy,
                                    contentDescription = null,
                                    tint = Color.White,
                                    modifier = Modifier.size(14.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = if (copied) "Đã chép" else "Sao Chép",
                                    color = Color.White,
                                    fontWeight = FontWeight.SemiBold,
                                    fontSize = 12.sp,
                                    maxLines = 1,
                                    softWrap = false
                                )
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(18.dp))

                    // Nút Đóng viên thuốc kính mờ chuẩn iOS 26
                    LiquidActionPill(
                        text = "Đóng",
                        active = false,
                        accentColor = OceanGlowCyan,
                        modifier = Modifier.fillMaxWidth(),
                        onClick = { dismissSmooth() }
                    )
                }
            }
        }
    }
}

/**
 * Thanh điều hướng đáy nổi kiểu iOS Liquid Glass với hiệu ứng giọt nước chuyển động
 */
enum class DashboardTab(val title: String, val icon: ImageVector) {
    OVERVIEW("Tổng Quan", Icons.Default.Home),
    FEATURES("Tính Năng", Icons.Default.Bolt),
    APPS("Ứng Dụng", Icons.Default.Apps)
}

@Composable
fun FloatingGlassBottomBar(
    currentTab: DashboardTab,
    onTabSelected: (DashboardTab) -> Unit,
    modifier: Modifier = Modifier,
    hazeState: HazeState? = null
) {
    val haptic = LocalHapticFeedback.current
    val pillShape = RoundedCornerShape(32.dp)
    val tabs = DashboardTab.values()
    val selectedIndex = tabs.indexOf(currentTab).coerceAtLeast(0)

    Box(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 22.dp, vertical = 10.dp),
        contentAlignment = Alignment.Center
    ) {
        val containerMod = if (hazeState != null) {
            Modifier.clip(pillShape).hazeChild(hazeState)
        } else {
            Modifier
        }

        BoxWithConstraints(
            modifier = containerMod
                .fillMaxWidth()
                .shadow(
                    elevation = 18.dp,
                    shape = pillShape,
                    ambientColor = OceanGlowPrimary.copy(alpha = 0.25f),
                    spotColor = Color.Black.copy(alpha = 0.75f)
                )
                .clip(pillShape)
                .background(
                    Brush.verticalGradient(
                        listOf(
                            Color(0xFF162840).copy(alpha = 0.72f),
                            Color(0xFF0A1424).copy(alpha = 0.86f)
                        )
                    )
                )
                .border(
                    width = 0.9.dp,
                    brush = Brush.verticalGradient(
                        listOf(
                            GlassHairlineTop,
                            GlassHairlineBottom
                        )
                    ),
                    shape = pillShape
                )
                .padding(horizontal = 6.dp, vertical = 6.dp)
        ) {
            val tabWidth = maxWidth / tabs.size
            // Viên thuốc giọt nước chất lỏng trượt đàn hồi mượt mà giữa các tab
            val indicatorOffset by animateDpAsState(
                targetValue = tabWidth * selectedIndex,
                animationSpec = spring(dampingRatio = 0.56f, stiffness = 340f),
                label = "liquidCapsuleOffset"
            )

            Box(
                modifier = Modifier
                    .offset(x = indicatorOffset)
                    .width(tabWidth)
                    .height(42.dp)
                    .clip(RoundedCornerShape(24.dp))
                    .background(
                        Brush.horizontalGradient(
                            listOf(
                                OceanGlowPrimary.copy(alpha = 0.36f),
                                OceanGlowCyan.copy(alpha = 0.24f)
                            )
                        )
                    )
                    .border(
                        0.75.dp,
                        OceanGlowCyan.copy(alpha = 0.45f),
                        RoundedCornerShape(24.dp)
                    )
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                tabs.forEach { tab ->
                    val isSelected = currentTab == tab
                    val tabScale by animateFloatAsState(
                        targetValue = if (isSelected) 1.02f else 0.95f,
                        animationSpec = spring(dampingRatio = 0.48f, stiffness = 340f),
                        label = "tabScale"
                    )
                    val iconColor by animateColorAsState(
                        targetValue = if (isSelected) Color.White else TextSecondary,
                        animationSpec = spring(),
                        label = "iconColor"
                    )

                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .height(42.dp)
                            .graphicsLayer {
                                scaleX = tabScale
                                scaleY = tabScale
                            }
                            .clip(RoundedCornerShape(24.dp))
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null
                            ) {
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                onTabSelected(tab)
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.Center
                        ) {
                            Icon(
                                imageVector = tab.icon,
                                contentDescription = tab.title,
                                tint = iconColor,
                                modifier = Modifier.size(19.dp)
                            )
                            if (isSelected) {
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = tab.title,
                                    color = Color.White,
                                    fontSize = 12.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    softWrap = false
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
