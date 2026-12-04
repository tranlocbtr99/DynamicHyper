package com.ltm.dynamichyper.ui.screens.dashboard

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ltm.dynamichyper.core.ShizukuEngine
import com.ltm.dynamichyper.data.PreferencesManager
import com.ltm.dynamichyper.ui.liquid.*
import com.ltm.dynamichyper.ui.theme.*
import dev.chrisbanes.haze.HazeState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Tab 2 — Tính Năng Đảo (Liquid Glass 2.0):
 * Lưới Bento Kính Lỏng 2×2 cho 4 Đảo chủ lực + Hành vi Thông báo Đảo (gồm tùy chọn Chất Lỏng)
 * + Đảo Trạng Thái Hệ Thống. Mọi tính năng đều có thể bật/tắt độc lập bất cứ lúc nào.
 */
@Composable
internal fun IslandsTabScreen(
    prefs: PreferencesManager,
    hazeState: HazeState
) {
    val scope = rememberCoroutineScope()
    val scrollState = rememberScrollState()

    val isCallEnabled by prefs.isCallIslandEnabled.collectAsState(initial = true)
    val isBlockFullscreenCall by prefs.isBlockFullscreenCall.collectAsState(initial = true)
    val isMusicEnabled by prefs.isMusicEnabled.collectAsState(initial = true)
    val isChargingEnabled by prefs.isChargingEnabled.collectAsState(initial = true)
    val isChargingWattage by prefs.isChargingWattageEnabled.collectAsState(initial = true)
    val isChargingEta by prefs.isChargingTimeToFullEnabled.collectAsState(initial = true)
    val isScreenRecording by prefs.isScreenRecordingIslandEnabled.collectAsState(initial = true)

    val isLiquidNotifStyle by prefs.isLiquidNotificationStyle.collectAsState(initial = true)
    val isGradientGlow by prefs.isNotificationGradientGlow.collectAsState(initial = true)
    val isPersistentNotif by prefs.isPersistentNotificationIsland.collectAsState(initial = true)
    val isHideOriginal by prefs.isHideOriginalNotification.collectAsState(initial = true)
    val isIslandOnlyShade by prefs.isIslandOnlyShade.collectAsState(initial = true)
    val isIslandSound by prefs.isIslandSoundEnabled.collectAsState(initial = true)
    val isSuppressBubble by prefs.isSuppressChatBubble.collectAsState(initial = true)

    val isVpnEnabled by prefs.isVpnIslandEnabled.collectAsState(initial = true)
    val isRingerEnabled by prefs.isRingerIslandEnabled.collectAsState(initial = true)
    val isBluetoothEnabled by prefs.isBluetoothIslandEnabled.collectAsState(initial = true)
    val isPaletteColor by prefs.isPaletteColorEnabled.collectAsState(initial = true)
    val isPersistentMode by prefs.isPersistentMode.collectAsState(initial = true)
    val isNavMiniMap by prefs.isNavMiniMapEnabled.collectAsState(initial = true)
    val isNavIsland by prefs.isNavIslandEnabled.collectAsState(initial = true)
    val isMessageIsland by prefs.isMessageIslandEnabled.collectAsState(initial = true)
    val isRideIsland by prefs.isRideIslandEnabled.collectAsState(initial = true)
    val isBankIsland by prefs.isBankIslandEnabled.collectAsState(initial = true)
    val isMaskBankBalance by prefs.isMaskBankBalance.collectAsState(initial = true)
    val isTorchIsland by prefs.isTorchIslandEnabled.collectAsState(initial = true)
    val isBatteryGuard by prefs.isBatteryGuardEnabled.collectAsState(initial = true)
    val licenseState by com.ltm.dynamichyper.billing.LicenseManager.state.collectAsState()
    val hasPro = licenseState.isProActive
    val effectiveCallEnabled = hasPro && isCallEnabled
    val effectiveScreenRecording = hasPro && isScreenRecording

    val context = androidx.compose.ui.platform.LocalContext.current
    val locationPermLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { _ -> }
    var showPaywall by remember { mutableStateOf(false) }
    var paywallFeature by remember { mutableStateOf(com.ltm.dynamichyper.billing.ProFeature.ADVANCED_ISLANDS) }

    fun requirePro(feature: com.ltm.dynamichyper.billing.ProFeature): Boolean {
        if (com.ltm.dynamichyper.billing.LicenseManager.hasAccess(feature)) return true
        paywallFeature = feature
        showPaywall = true
        return false
    }

    if (showPaywall) {
        com.ltm.dynamichyper.ui.screens.PaywallDialog(
            highlightedFeature = paywallFeature,
            onDismiss = { showPaywall = false }
        )
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .verticalScroll(scrollState)
            .padding(horizontal = 16.dp, vertical = 10.dp)
            .padding(bottom = 112.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // Header tối giản
        Text(
            text = "Đảo Động",
            style = Typography.headlineMedium.copy(fontWeight = FontWeight.Bold, fontSize = 23.sp, color = TextPrimary),
            modifier = Modifier.padding(horizontal = 4.dp)
        )

        // Lưới Bento Kính Lỏng 2x2 cho 4 Đảo chủ lực
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                LiquidBentoTile(
                    title = "Cuộc Gọi",
                    subtitle = if (effectiveCallEnabled) "Bật · PRO" else "Tắt · PRO",
                    icon = Icons.Default.Call,
                    active = effectiveCallEnabled,
                    accentColor = AppleGreen,
                    modifier = Modifier.weight(1f),
                    onClick = {
                        val next = !isCallEnabled
                        if (next && !requirePro(com.ltm.dynamichyper.billing.ProFeature.ADVANCED_ISLANDS)) return@LiquidBentoTile
                        scope.launch { prefs.setCallIslandEnabled(next) }
                    }
                )
                LiquidBentoTile(
                    title = "Âm Nhạc",
                    subtitle = if (isMusicEnabled) "Bật" else "Tắt",
                    icon = Icons.Default.MusicNote,
                    active = isMusicEnabled,
                    accentColor = OceanGlowCyan,
                    modifier = Modifier.weight(1f),
                    onClick = { scope.launch { prefs.setMusicEnabled(!isMusicEnabled) } }
                )
            }
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                LiquidBentoTile(
                    title = "Sạc Pin",
                    subtitle = if (isChargingEnabled) "Bật" else "Tắt",
                    icon = Icons.Default.Bolt,
                    active = isChargingEnabled,
                    accentColor = OceanGlowPrimary,
                    modifier = Modifier.weight(1f),
                    onClick = { scope.launch { prefs.setChargingEnabled(!isChargingEnabled) } }
                )
                LiquidBentoTile(
                    title = "Quay Màn Hình",
                    subtitle = if (effectiveScreenRecording) "Bật · PRO" else "Tắt · PRO",
                    icon = Icons.Default.FiberManualRecord,
                    active = effectiveScreenRecording,
                    accentColor = CoralRed,
                    modifier = Modifier.weight(1f),
                    onClick = {
                        val next = !isScreenRecording
                        if (next && !requirePro(com.ltm.dynamichyper.billing.ProFeature.ADVANCED_ISLANDS)) return@LiquidBentoTile
                        scope.launch { prefs.setScreenRecordingIslandEnabled(next) }
                    }
                )
            }
        }

        // Tùy chọn phụ khi bật Cuộc gọi hoặc Sạc pin
        AnimatedVisibility(
            visible = effectiveCallEnabled || isChargingEnabled,
            enter = LiquidSprings.expandEnter,
            exit = LiquidSprings.expandExit
        ) {
            LiquidSurface(hazeState = hazeState) {
                if (effectiveCallEnabled) {
                    LiquidSettingRow(
                        title = "Chặn cuộc gọi bung chiếm màn hình (PRO)",
                        subtitle = "Đưa cuộc gọi lên đảo, không cướp toàn màn hình đang dùng (Shizuku)",
                        checked = hasPro && isBlockFullscreenCall,
                        onCheckedChange = { checked ->
                            if (checked && !requirePro(com.ltm.dynamichyper.billing.ProFeature.ADVANCED_ISLANDS)) return@LiquidSettingRow
                            scope.launch {
                                prefs.setBlockFullscreenCall(checked)
                                withContext(Dispatchers.IO) { ShizukuEngine.blockAllFullScreenCalls(checked) }
                            }
                        }
                    )
                }
                if (effectiveCallEnabled && isChargingEnabled) {
                    HorizontalDivider(color = GlassBorderSubtle, modifier = Modifier.padding(vertical = 4.dp))
                }
                if (isChargingEnabled) {
                    LiquidSettingRow(
                        title = "Hiển thị công suất sạc (W)",
                        subtitle = "Đo công suất sạc & phân loại HyperCharge / Turbo / Fast",
                        checked = isChargingWattage,
                        onCheckedChange = { scope.launch { prefs.setChargingWattageEnabled(it) } }
                    )
                    HorizontalDivider(color = GlassBorderSubtle, modifier = Modifier.padding(vertical = 4.dp))
                    LiquidSettingRow(
                        title = "Ước tính thời gian sạc đầy",
                        subtitle = "Hiển thị số phút dự kiến đầy 100%",
                        checked = isChargingEta,
                        onCheckedChange = { scope.launch { prefs.setChargingTimeToFullEnabled(it) } }
                    )
                }
            }
        }

        // Nhóm: Hành vi & Hiệu ứng Thông Báo Đảo
        LiquidSectionLabel(title = "Thông Báo")
        LiquidSurface(hazeState = hazeState) {
            LiquidSettingRow(
                title = "Đảo Tin nhắn",
                subtitle = "Bung tin nhắn từ Zalo, Messenger, Telegram, WhatsApp… lên Đảo",
                checked = isMessageIsland,
                onCheckedChange = { scope.launch { prefs.setMessageIslandEnabled(it) } }
            )
            HorizontalDivider(color = GlassBorderSubtle, modifier = Modifier.padding(vertical = 4.dp))
            LiquidSettingRow(
                title = "Phong cách Chất Lỏng (PRO)",
                subtitle = "Vòng kính lỏng phản quang giọt nước xanh biển quanh avatar khi bung thông báo",
                checked = hasPro && isLiquidNotifStyle,
                onCheckedChange = { newValue ->
                    if (newValue && !requirePro(com.ltm.dynamichyper.billing.ProFeature.ADVANCED_ISLANDS)) return@LiquidSettingRow
                    scope.launch { prefs.setLiquidNotificationStyle(newValue) }
                }
            )
            HorizontalDivider(color = GlassBorderSubtle, modifier = Modifier.padding(vertical = 4.dp))
            LiquidSettingRow(
                title = "Viền phát sáng theo màu app (PRO)",
                subtitle = "Tạo viền glow nổi bật quanh biểu tượng ứng dụng",
                checked = hasPro && isGradientGlow,
                onCheckedChange = { newValue ->
                    if (newValue && !requirePro(com.ltm.dynamichyper.billing.ProFeature.ADVANCED_ISLANDS)) return@LiquidSettingRow
                    scope.launch { prefs.setNotificationGradientGlow(newValue) }
                }
            )
            HorizontalDivider(color = GlassBorderSubtle, modifier = Modifier.padding(vertical = 4.dp))
            LiquidSettingRow(
                title = "Giữ đảo thông báo",
                subtitle = "Giữ viên thuốc hiển thị trên thanh trạng thái đến khi bạn đọc",
                checked = isPersistentNotif,
                onCheckedChange = { scope.launch { prefs.setPersistentNotificationIsland(it) } }
            )
            HorizontalDivider(color = GlassBorderSubtle, modifier = Modifier.padding(vertical = 4.dp))
            LiquidSettingRow(
                title = "Chỉ hiện thông báo gốc (PRO)",
                subtitle = "Thông báo của Zalo/Messenger/TikTok… vẫn hiện đầy đủ trên Trung tâm thông báo và vẫn bung lên Đảo; chỉ ẩn thẻ riêng do DynamicHyper tạo khỏi Trung tâm thông báo",
                checked = hasPro && isIslandOnlyShade,
                onCheckedChange = { newValue ->
                    if (newValue && !requirePro(com.ltm.dynamichyper.billing.ProFeature.ISLAND_ONLY_SHADE)) return@LiquidSettingRow
                    scope.launch { prefs.setIslandOnlyShade(newValue) }
                }
            )
            HorizontalDivider(color = GlassBorderSubtle, modifier = Modifier.padding(vertical = 4.dp))
            LiquidSettingRow(
                title = "Ẩn thông báo gốc bị trùng",
                subtitle = "Gom gọn về 1 thẻ Đảo duy nhất, không hiện 2 thông báo cùng lúc",
                checked = isHideOriginal,
                onCheckedChange = { scope.launch { prefs.setHideOriginalNotification(it) } }
            )
            HorizontalDivider(color = GlassBorderSubtle, modifier = Modifier.padding(vertical = 4.dp))
            LiquidSettingRow(
                title = "Giữ âm thanh & rung gốc",
                subtitle = "Bảo toàn chuông thông báo của Zalo, Messenger khi đưa lên Đảo",
                checked = isIslandSound,
                onCheckedChange = { scope.launch { prefs.setIslandSoundEnabled(it) } }
            )
            HorizontalDivider(color = GlassBorderSubtle, modifier = Modifier.padding(vertical = 4.dp))
            LiquidSettingRow(
                title = "Chặn bong bóng chat đè Đảo",
                subtitle = "Giảm xung đột với bong bóng chat nổi trên màn hình",
                checked = isSuppressBubble,
                onCheckedChange = { scope.launch { prefs.setSuppressChatBubble(it) } }
            )
        }

        // Nhóm: Đảo Trạng Thái & Nền
        LiquidSectionLabel(title = "Trạng Thái & Nền")
        LiquidSurface(hazeState = hazeState) {
            LiquidSettingRow(
                title = "Đảo Trạng Thái VPN (PRO)",
                subtitle = "Hiển thị ổ khóa bảo mật khi bật VPN / 1.1.1.1",
                checked = hasPro && isVpnEnabled,
                onCheckedChange = { newValue ->
                    if (newValue && !requirePro(com.ltm.dynamichyper.billing.ProFeature.ADVANCED_ISLANDS)) return@LiquidSettingRow
                    scope.launch { prefs.setVpnIslandEnabled(newValue) }
                }
            )
            HorizontalDivider(color = GlassBorderSubtle, modifier = Modifier.padding(vertical = 4.dp))
            LiquidSettingRow(
                title = "Đảo Chuông / Rung / Im lặng",
                subtitle = "Bung đảo báo trạng thái âm thanh kiểu iOS khi gạt chế độ",
                checked = isRingerEnabled,
                onCheckedChange = { scope.launch { prefs.setRingerIslandEnabled(it) } }
            )
            HorizontalDivider(color = GlassBorderSubtle, modifier = Modifier.padding(vertical = 4.dp))
            LiquidSettingRow(
                title = "Đảo Tai Nghe Bluetooth & % Pin (PRO)",
                subtitle = "Hiển thị tên tai nghe và phần trăm pin khi kết nối",
                checked = hasPro && isBluetoothEnabled,
                onCheckedChange = { newValue ->
                    if (newValue && !requirePro(com.ltm.dynamichyper.billing.ProFeature.ADVANCED_ISLANDS)) return@LiquidSettingRow
                    scope.launch { prefs.setBluetoothIslandEnabled(newValue) }
                }
            )
            HorizontalDivider(color = GlassBorderSubtle, modifier = Modifier.padding(vertical = 4.dp))
            LiquidSettingRow(
                title = "Màu đảo theo bìa nhạc · Palette (PRO)",
                subtitle = "Tự đồng bộ sắc độ sóng âm theo ảnh bìa bài hát",
                checked = hasPro && isPaletteColor,
                onCheckedChange = { newValue ->
                    if (newValue && !requirePro(com.ltm.dynamichyper.billing.ProFeature.ADVANCED_ISLANDS)) return@LiquidSettingRow
                    scope.launch { prefs.setPaletteColorEnabled(newValue) }
                }
            )
            HorizontalDivider(color = GlassBorderSubtle, modifier = Modifier.padding(vertical = 4.dp))
            LiquidSettingRow(
                title = "Đảo Chỉ đường",
                subtitle = "Hiện chỉ dẫn rẽ trái/phải từ Google Maps, Vietmap… lên Đảo",
                checked = isNavIsland,
                onCheckedChange = { scope.launch { prefs.setNavIslandEnabled(it) } }
            )
            if (isNavIsland) {
                HorizontalDivider(color = GlassBorderSubtle, modifier = Modifier.padding(vertical = 4.dp))
                LiquidSettingRow(
                    title = "Bản đồ mini trên Đảo Chỉ đường (PRO)",
                    subtitle = "Hiện bản đồ đường phố tối thực tế xoay theo hướng xe khi chạm bung Đảo Google Maps (chỉ bật GPS lúc mở thẻ, không tốn pin nền)",
                    checked = hasPro && isNavMiniMap,
                    onCheckedChange = { enabled ->
                        if (enabled && !requirePro(com.ltm.dynamichyper.billing.ProFeature.ANIMATED_IDLE_STYLES)) return@LiquidSettingRow
                        scope.launch { prefs.setNavMiniMapEnabled(enabled) }
                        if (enabled && !com.ltm.dynamichyper.feature.islands.NavMiniMapTileProvider.hasLocationPermission(context)) {
                            locationPermLauncher.launch(
                                arrayOf(
                                    Manifest.permission.ACCESS_FINE_LOCATION,
                                    Manifest.permission.ACCESS_COARSE_LOCATION
                                )
                            )
                        }
                    }
                )
            }
            HorizontalDivider(color = GlassBorderSubtle, modifier = Modifier.padding(vertical = 4.dp))
            LiquidSettingRow(
                title = "Đảo Đặt Xe & Giao Đồ Ăn",
                subtitle = "Hiện biển số xe, ETA & tiến trình cho Grab, Be, Xanh SM, ShopeeFood, Ahamove, TADA",
                checked = isRideIsland,
                onCheckedChange = { scope.launch { prefs.setRideIslandEnabled(it) } }
            )
            HorizontalDivider(color = GlassBorderSubtle, modifier = Modifier.padding(vertical = 4.dp))
            LiquidSettingRow(
                title = "Đảo Biến Động Số Dư Ngân Hàng (PRO)",
                subtitle = "Hiện nhanh +500k / -120k từ MB, TCB, VCB, MoMo, ZaloPay... (xử lý 100% cục bộ)",
                checked = hasPro && isBankIsland,
                onCheckedChange = { newValue ->
                    if (newValue && !requirePro(com.ltm.dynamichyper.billing.ProFeature.ADVANCED_ISLANDS)) return@LiquidSettingRow
                    scope.launch { prefs.setBankIslandEnabled(newValue) }
                }
            )
            if (hasPro && isBankIsland) {
                HorizontalDivider(color = GlassBorderSubtle, modifier = Modifier.padding(vertical = 4.dp))
                LiquidSettingRow(
                    title = "Che số dư & số tài khoản",
                    subtitle = "Tự ẩn dãy số tài khoản & số dư thật (chỉ hiện số tiền biến động)",
                    checked = isMaskBankBalance,
                    onCheckedChange = { scope.launch { prefs.setMaskBankBalance(it) } }
                )
            }
            HorizontalDivider(color = GlassBorderSubtle, modifier = Modifier.padding(vertical = 4.dp))
            LiquidSettingRow(
                title = "Đảo Đèn Pin (Chạm tắt nhanh)",
                subtitle = "Hiện biểu tượng Đèn pin trên Đảo khi bật, chạm Tắt đèn ngay (không cần quyền Camera)",
                checked = isTorchIsland,
                onCheckedChange = { scope.launch { prefs.setTorchIslandEnabled(it) } }
            )
            HorizontalDivider(color = GlassBorderSubtle, modifier = Modifier.padding(vertical = 4.dp))
            LiquidSettingRow(
                title = "Cảnh báo Pin đầy & Quá nhiệt",
                subtitle = "Nhắc rút sạc khi đạt 100% và cảnh báo khi máy nóng ≥ 42°C",
                checked = isBatteryGuard,
                onCheckedChange = { scope.launch { prefs.setBatteryGuardEnabled(it) } }
            )
            HorizontalDivider(color = GlassBorderSubtle, modifier = Modifier.padding(vertical = 4.dp))
            LiquidSettingRow(
                title = "Bất tử khi xóa đa nhiệm",
                subtitle = "Giữ dịch vụ Đảo hoạt động ổn định khi bấm Xóa tất cả",
                checked = isPersistentMode,
                onCheckedChange = { scope.launch { prefs.setPersistentMode(it) } }
            )
        }
    }
}

@Composable
private fun LiquidBentoTile(
    title: String,
    subtitle: String,
    icon: ImageVector,
    active: Boolean,
    accentColor: Color,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val bgStart by animateColorAsState(
        targetValue = if (active) accentColor.copy(alpha = 0.22f) else Color.White.copy(alpha = 0.07f),
        animationSpec = LiquidSprings.mercury(),
        label = "bentoBgStart"
    )
    val bgEnd by animateColorAsState(
        targetValue = if (active) Color(0x66071528) else Color(0x52061020),
        animationSpec = LiquidSprings.mercury(),
        label = "bentoBgEnd"
    )
    val borderStart by animateColorAsState(
        targetValue = if (active) accentColor.copy(alpha = 0.55f) else Color.White.copy(alpha = 0.22f),
        animationSpec = LiquidSprings.mercury(),
        label = "bentoBorderStart"
    )
    val borderEnd by animateColorAsState(
        targetValue = if (active) Color.White.copy(alpha = 0.14f) else Color.White.copy(alpha = 0.05f),
        animationSpec = LiquidSprings.mercury(),
        label = "bentoBorderEnd"
    )
    val shape = RoundedCornerShape(24.dp)

    Column(
        modifier = modifier
            .heightIn(min = 112.dp)
            .shadow(
                elevation = if (active) 12.dp else 8.dp,
                shape = shape,
                ambientColor = if (active) accentColor.copy(alpha = 0.30f) else Color.Black.copy(alpha = 0.30f),
                spotColor = Color.Black.copy(alpha = 0.40f)
            )
            .clip(shape)
            .background(Brush.linearGradient(listOf(bgStart, bgEnd)))
            .border(0.7.dp, Brush.linearGradient(listOf(borderStart, borderEnd)), shape)
            .liquidPress(rippleColor = accentColor, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(34.dp)
                    .clip(CircleShape)
                    .background(if (active) accentColor.copy(alpha = 0.25f) else Color.White.copy(alpha = 0.08f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = if (active) Color.White else TextSecondary,
                    modifier = Modifier.size(18.dp)
                )
            }
            Box(
                modifier = Modifier
                    .size(8.dp)
                    .clip(CircleShape)
                    .background(if (active) accentColor else Color.White.copy(alpha = 0.18f))
            )
        }
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = title,
                color = TextPrimary,
                fontSize = 14.sp,
                lineHeight = 18.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = subtitle,
                color = if (active) accentColor else TextSecondary,
                fontSize = 12.sp,
                lineHeight = 16.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}
