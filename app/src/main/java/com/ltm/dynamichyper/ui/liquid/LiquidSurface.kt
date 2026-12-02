package com.ltm.dynamichyper.ui.liquid

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ltm.dynamichyper.ui.components.DashboardTab
import com.ltm.dynamichyper.ui.theme.*
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.hazeEffect
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Thẻ Kính Lỏng thực thụ: sử dụng `hazeEffect` khúc xạ nền đại dương GPU + viền Fresnel phản quang.
 */
@Composable
fun LiquidSurface(
    modifier: Modifier = Modifier,
    hazeState: HazeState? = null,
    cornerRadius: Dp = 24.dp,
    contentPadding: PaddingValues = PaddingValues(16.dp),
    accentBorder: Color? = null,
    content: @Composable ColumnScope.() -> Unit
) {
    val shape = RoundedCornerShape(cornerRadius)
    val glassModifier = if (hazeState != null) {
        modifier.clip(shape).hazeEffect(state = hazeState)
    } else {
        modifier.clip(shape)
    }

    val topBorder = accentBorder?.copy(alpha = 0.55f) ?: GlassHairlineTop
    val bottomBorder = accentBorder?.copy(alpha = 0.14f) ?: GlassHairlineBottom

    Box(
        modifier = glassModifier
            .shadow(
                elevation = 12.dp,
                shape = shape,
                ambientColor = OceanGlowDeep.copy(alpha = 0.28f),
                spotColor = Color.Black.copy(alpha = 0.5f)
            )
            .background(
                Brush.verticalGradient(
                    listOf(GlassFillTop, GlassFillBottom)
                )
            )
            .border(
                width = 0.85.dp,
                brush = Brush.verticalGradient(listOf(topBorder, bottomBorder)),
                shape = shape
            )
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(contentPadding),
            content = content
        )
    }
}

/** Nhãn tiêu đề nhóm tối giản kiểu Fluid OS đặt phía trên từng nhóm thẻ. */
@Composable
fun LiquidSectionLabel(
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
            style = Typography.labelSmall.copy(
                color = OceanGlowCyan.copy(alpha = 0.88f),
                fontWeight = FontWeight.SemiBold,
                fontSize = 11.sp,
                letterSpacing = 0.9.sp
            ),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        if (!subtitle.isNullOrBlank()) {
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = subtitle,
                style = Typography.bodySmall.copy(color = TextSecondary, fontSize = 11.5.sp),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

/**
 * Công tắc Giọt Thủy Ngân (LiquidDropSwitch):
 * Khi gạt, viên bi trắng bóng kéo dãn ngang như giọt chất lỏng đang chảy rồi bật tròn trở lại.
 */
@Composable
fun LiquidDropSwitch(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    accentColor: Color = OceanGlowPrimary
) {
    val haptic = LocalHapticFeedback.current
    val progress by animateFloatAsState(
        targetValue = if (checked) 1f else 0f,
        animationSpec = LiquidSprings.mercury(),
        label = "dropSwitchProgress"
    )
    val trackStart by animateColorAsState(
        targetValue = if (checked) accentColor else Color(0xFF233245),
        animationSpec = LiquidSprings.viscous(),
        label = "dropTrackStart"
    )
    val trackEnd by animateColorAsState(
        targetValue = if (checked) OceanGlowCyan else Color(0xFF172231),
        animationSpec = LiquidSprings.viscous(),
        label = "dropTrackEnd"
    )

    // Độ kéo dãn đạt cực đại tại điểm giữa hành trình (progress = 0.5)
    val midStretch = (1f - abs(progress * 2f - 1f)).coerceIn(0f, 1f)
    val thumbWidth = 26.dp + (7.dp * midStretch)
    val maxOffset = 22.dp - (3.5.dp * midStretch)
    val thumbOffset = maxOffset * progress

    Box(
        modifier = modifier
            .width(52.dp)
            .height(30.dp)
            .clip(CircleShape)
            .background(Brush.horizontalGradient(listOf(trackStart, trackEnd)))
            .border(
                width = 0.75.dp,
                color = if (checked) OceanGlowCyan.copy(alpha = 0.65f) else GlassBorderSubtle,
                shape = CircleShape
            )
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
                .offset(x = thumbOffset)
                .width(thumbWidth)
                .height(26.dp)
                .shadow(5.dp, CircleShape, spotColor = Color.Black.copy(alpha = 0.45f))
                .clip(CircleShape)
                .background(
                    Brush.verticalGradient(listOf(Color.White, Color(0xFFDCEEFF)))
                )
        ) {
            Box(
                modifier = Modifier
                    .size(7.dp)
                    .offset(x = 5.dp, y = 4.dp)
                    .clip(CircleShape)
                    .background(Color.White.copy(alpha = 0.95f))
            )
        }
    }
}

/** Dòng cài đặt Kính Lỏng gọn gàng dùng LiquidDropSwitch. */
@Composable
fun LiquidSettingRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    accentColor: Color = OceanGlowPrimary
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
            Text(
                text = title,
                style = Typography.titleSmall.copy(
                    color = TextPrimary,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 14.sp
                )
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = subtitle,
                style = Typography.bodySmall.copy(color = TextSecondary, fontSize = 11.5.sp),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
        LiquidDropSwitch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            accentColor = accentColor
        )
    }
}

/** Viên thuốc thao tác Kính Lỏng với hiệu ứng giọt nước + sóng chạm. */
@Composable
fun LiquidActionPill(
    text: String,
    icon: ImageVector? = null,
    active: Boolean = false,
    accentColor: Color = OceanGlowPrimary,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val bgColor by animateColorAsState(
        targetValue = if (active) accentColor.copy(alpha = 0.26f) else Color.White.copy(alpha = 0.06f),
        animationSpec = LiquidSprings.mercury(),
        label = "liquidPillBg"
    )
    val borderColor by animateColorAsState(
        targetValue = if (active) accentColor.copy(alpha = 0.62f) else GlassBorderSubtle,
        animationSpec = LiquidSprings.mercury(),
        label = "liquidPillBorder"
    )

    Row(
        modifier = modifier
            .clip(RoundedCornerShape(16.dp))
            .background(bgColor)
            .border(0.75.dp, borderColor, RoundedCornerShape(16.dp))
            .liquidPress(rippleColor = accentColor, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center
    ) {
        if (icon != null) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = if (active) Color.White else accentColor,
                modifier = Modifier.size(15.dp)
            )
            Spacer(modifier = Modifier.width(6.dp))
        }
        Text(
            text = text,
            color = if (active) Color.White else TextPrimary.copy(alpha = 0.88f),
            fontSize = 12.sp,
            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

/**
 * Thanh chọn phân đoạn Kính Lỏng (LiquidSegmentedBar) với giọt chất lỏng trượt đàn hồi.
 */
@Composable
fun <T> LiquidSegmentedBar(
    items: List<T>,
    selectedItem: T,
    labelProvider: (T) -> String,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier
) {
    val haptic = LocalHapticFeedback.current
    val selectedIndex = items.indexOf(selectedItem).coerceAtLeast(0)
    val shape = RoundedCornerShape(16.dp)

    BoxWithConstraints(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .background(Color.White.copy(alpha = 0.05f))
            .border(0.7.dp, GlassBorderSubtle, shape)
            .padding(3.dp)
    ) {
        val segWidth = maxWidth / items.size.coerceAtLeast(1)
        val indicatorX by animateDpAsState(
            targetValue = segWidth * selectedIndex,
            animationSpec = LiquidSprings.mercury(),
            label = "segIndicatorX"
        )

        Box(
            modifier = Modifier
                .offset(x = indicatorX)
                .width(segWidth)
                .height(34.dp)
                .clip(RoundedCornerShape(13.dp))
                .background(
                    Brush.horizontalGradient(
                        listOf(OceanGlowPrimary.copy(alpha = 0.55f), OceanGlowCyan.copy(alpha = 0.35f))
                    )
                )
                .border(0.75.dp, OceanGlowCyan.copy(alpha = 0.6f), RoundedCornerShape(13.dp))
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            items.forEach { item ->
                val isSelected = item == selectedItem
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(34.dp)
                        .clip(RoundedCornerShape(13.dp))
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null
                        ) {
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            onSelect(item)
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = labelProvider(item),
                        color = if (isSelected) Color.White else TextSecondary,
                        fontSize = 11.sp,
                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

/**
 * Thanh trượt đổ chất lỏng (LiquidWaveSlider) kiểu Control Center iOS:
 * Kéo ngón tay để đổ chất lỏng xanh biển kèm gợn sóng sống động ở đầu mức nước.
 */
@Composable
fun LiquidWaveSlider(
    value: Int,
    range: IntRange,
    onValueChange: (Int) -> Unit,
    onValueChangeFinished: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    val haptic = LocalHapticFeedback.current
    var dragFraction by remember(value) {
        mutableFloatStateOf(((value - range.first).toFloat() / (range.last - range.first)).coerceIn(0f, 1f))
    }
    val animatedFraction by animateFloatAsState(
        targetValue = dragFraction,
        animationSpec = LiquidSprings.mercury(),
        label = "liquidSliderFill"
    )
    val waveTransition = rememberInfiniteTransition(label = "sliderWave")
    val wavePhase by waveTransition.animateFloat(
        initialValue = 0f,
        targetValue = (2f * Math.PI).toFloat(),
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 2200, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "sliderWavePhase"
    )

    val shape = RoundedCornerShape(18.dp)
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(38.dp)
            .clip(shape)
            .background(Color.White.copy(alpha = 0.06f))
            .border(0.8.dp, GlassBorderSubtle, shape)
            .pointerInput(range) {
                detectTapGestures { offset ->
                    val f = (offset.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                    dragFraction = f
                    val newVal = (range.first + f * (range.last - range.first)).roundToInt().coerceIn(range.first, range.last)
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    onValueChange(newVal)
                    onValueChangeFinished(newVal)
                }
            }
            .pointerInput(range) {
                detectHorizontalDragGestures(
                    onHorizontalDrag = { change, _ ->
                        change.consume()
                        val f = (change.position.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                        dragFraction = f
                        val newVal = (range.first + f * (range.last - range.first)).roundToInt().coerceIn(range.first, range.last)
                        onValueChange(newVal)
                    },
                    onDragEnd = {
                        val newVal = (range.first + dragFraction * (range.last - range.first)).roundToInt().coerceIn(range.first, range.last)
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        onValueChangeFinished(newVal)
                    }
                )
            }
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val fillW = (size.width * animatedFraction).coerceAtLeast(18f)
            val h = size.height
            val path = Path().apply {
                moveTo(0f, 0f)
                lineTo(fillW, 0f)
                // Mép sóng cong nhẹ ở đầu cột chất lỏng
                val steps = 12
                for (i in 0..steps) {
                    val y = h * (i.toFloat() / steps)
                    val waveX = fillW + sin(wavePhase + i * 0.65f) * 4.5f
                    lineTo(waveX.coerceIn(0f, size.width), y)
                }
                lineTo(0f, h)
                close()
            }
            drawPath(
                path = path,
                brush = Brush.horizontalGradient(
                    listOf(OceanGlowDeep.copy(alpha = 0.85f), OceanGlowPrimary, OceanGlowCyan)
                )
            )
            // Viền phản sáng đỉnh trên mặt chất lỏng
            drawLine(
                color = Color.White.copy(alpha = 0.35f),
                start = Offset(10f, 4f),
                end = Offset((fillW - 10f).coerceAtLeast(10f), 4f),
                strokeWidth = 2f
            )
        }
    }
}

/**
 * Thanh điều hướng đáy nổi Kính Lỏng (LiquidGlassDock) dùng `hazeEffect` thật + giọt nước trượt đàn hồi.
 */
@Composable
fun LiquidGlassDock(
    currentTab: DashboardTab,
    onTabSelected: (DashboardTab) -> Unit,
    hazeState: HazeState,
    modifier: Modifier = Modifier
) {
    val haptic = LocalHapticFeedback.current
    val pillShape = RoundedCornerShape(32.dp)
    val tabs = DashboardTab.values()
    val selectedIndex = tabs.indexOf(currentTab).coerceAtLeast(0)

    Box(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 24.dp, vertical = 10.dp),
        contentAlignment = Alignment.Center
    ) {
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxWidth()
                .shadow(
                    elevation = 20.dp,
                    shape = pillShape,
                    ambientColor = OceanGlowPrimary.copy(alpha = 0.3f),
                    spotColor = Color.Black.copy(alpha = 0.8f)
                )
                .clip(pillShape)
                .hazeEffect(state = hazeState)
                .background(
                    Brush.verticalGradient(
                        listOf(
                            Color(0xFF132844).copy(alpha = 0.62f),
                            Color(0xFF071324).copy(alpha = 0.80f)
                        )
                    )
                )
                .border(
                    width = 0.9.dp,
                    brush = Brush.verticalGradient(listOf(GlassHairlineTop, GlassHairlineBottom)),
                    shape = pillShape
                )
                .padding(horizontal = 6.dp, vertical = 6.dp)
        ) {
            val tabWidth = maxWidth / tabs.size
            val indicatorOffset by animateDpAsState(
                targetValue = tabWidth * selectedIndex,
                animationSpec = LiquidSprings.mercury(),
                label = "dockCapsuleOffset"
            )

            Box(
                modifier = Modifier
                    .offset(x = indicatorOffset)
                    .width(tabWidth)
                    .height(44.dp)
                    .clip(RoundedCornerShape(24.dp))
                    .background(
                        Brush.horizontalGradient(
                            listOf(
                                OceanGlowPrimary.copy(alpha = 0.44f),
                                OceanGlowCyan.copy(alpha = 0.28f)
                            )
                        )
                    )
                    .border(0.8.dp, OceanGlowCyan.copy(alpha = 0.55f), RoundedCornerShape(24.dp))
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                tabs.forEach { tab ->
                    val isSelected = currentTab == tab
                    val tabScale by animateFloatAsState(
                        targetValue = if (isSelected) 1.03f else 0.94f,
                        animationSpec = LiquidSprings.droplet(),
                        label = "dockTabScale"
                    )
                    val iconColor by animateColorAsState(
                        targetValue = if (isSelected) Color.White else TextSecondary,
                        animationSpec = LiquidSprings.viscous(),
                        label = "dockIconColor"
                    )

                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .height(44.dp)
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

/** Tấm kính trượt từ đáy (LiquidBottomSheet) dùng cho danh sách Quyền, OTA, Ủng hộ. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LiquidBottomSheet(
    onDismissRequest: () -> Unit,
    title: String,
    subtitle: String? = null,
    content: @Composable ColumnScope.() -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismissRequest,
        sheetState = sheetState,
        containerColor = Color(0xFF0A1628).copy(alpha = 0.96f),
        contentColor = TextPrimary,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        dragHandle = {
            Box(
                modifier = Modifier
                    .padding(top = 12.dp, bottom = 6.dp)
                    .width(42.dp)
                    .height(4.dp)
                    .clip(CircleShape)
                    .background(OceanGlowCyan.copy(alpha = 0.45f))
            )
        }
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp)
        ) {
            Text(
                text = title,
                style = Typography.titleLarge.copy(fontWeight = FontWeight.Bold, color = TextPrimary, fontSize = 19.sp)
            )
            if (!subtitle.isNullOrBlank()) {
                Spacer(modifier = Modifier.height(3.dp))
                Text(
                    text = subtitle,
                    style = Typography.bodySmall.copy(color = TextSecondary, fontSize = 12.sp)
                )
            }
            Spacer(modifier = Modifier.height(14.dp))
            content()
        }
    }
}
