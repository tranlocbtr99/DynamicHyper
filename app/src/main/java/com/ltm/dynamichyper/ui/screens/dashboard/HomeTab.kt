package com.ltm.dynamichyper.ui.screens.dashboard

import android.Manifest
import android.content.Intent
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.*
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.ltm.dynamichyper.core.*
import com.ltm.dynamichyper.data.PreferencesManager
import com.ltm.dynamichyper.feature.islands.IdleIslandManager
import com.ltm.dynamichyper.feature.islands.LiquidIslandExpandActivity
import com.ltm.dynamichyper.ui.components.DonateBankDialog
import com.ltm.dynamichyper.ui.liquid.*
import com.ltm.dynamichyper.ui.screens.DiagnosticLogDialog
import com.ltm.dynamichyper.ui.screens.TermsAndDisclaimerDialog
import com.ltm.dynamichyper.ui.theme.*
import dev.chrisbanes.haze.HazeState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private data class IdleStyleOption(val key: String, val label: String)

private val IDLE_STYLE_ROW_1 = listOf(
    IdleStyleOption("minimal", "Tối giản"),
    IdleStyleOption("green_dot", "Chấm xanh"),
    IdleStyleOption("weather", "Thời tiết"),
    IdleStyleOption("battery_temp", "Pin")
)

private val IDLE_STYLE_ROW_2 = listOf(
    IdleStyleOption("ram_usage", "RAM"),
    IdleStyleOption("system_perf", "CPU/GPU"),
    IdleStyleOption("network_speed", "Mạng"),
    IdleStyleOption("clock_alarm", "Đồng hồ")
)

/**
 * Tab 1 — Trang Chủ (Liquid Glass 2.0):
 * Gọn gàng, tinh tế, thân thiện: Sân khấu Đảo Chờ tương tác trực tiếp + Trạng thái 1-Chạm
 * + Chọn 5 kiểu Đảo Chờ & thanh trượt đổ chất lỏng + Liquid Bottom Sheets cho Quyền & OTA.
 */
@Composable
internal fun HomeTabScreen(
    prefs: PreferencesManager,
    hazeState: HazeState
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val scrollState = rememberScrollState()
    val currentVersion = remember { "v${OtaUpdateManager.getCurrentVersion(context).removePrefix("v")}" }

    val isIdleEnabled by prefs.isIdleIslandEnabled.collectAsState(initial = true)
    val idleWidth by prefs.idleIslandWidth.collectAsState(initial = 6)
    val idleStyle by prefs.idleIslandStyle.collectAsState(initial = "minimal")
    val devicePreset by prefs.devicePreset.collectAsState(initial = "redmi_k")
    val isAutoStartMarked by prefs.isAutoStartMarked.collectAsState(initial = false)
    val isCoreGmsFixEnabled by prefs.isNotifFixCoreGmsEnabled.collectAsState(initial = false)
    val isAnimatedIdleExpand by prefs.isAnimatedIdleExpandEnabled.collectAsState(initial = true)
    val fixedNotifPackages by prefs.notifFixPackages.collectAsState(initial = emptySet())

    val bankName by prefs.bankName.collectAsState(initial = "Techcombank")
    val bankAccount by prefs.bankAccount.collectAsState(initial = "4444444790")
    val bankOwner by prefs.bankOwner.collectAsState(initial = "Tran Minh Loc")

    var isPostNotifGranted by remember { mutableStateOf(PermissionHelper.isPostNotificationGranted(context)) }
    var isNotifAccessGranted by remember { mutableStateOf(PermissionHelper.isNotificationAccessGranted(context)) }
    var isFloatingGranted by remember { mutableStateOf(PermissionHelper.isFloatingNotificationAllowed(context)) }
    var isFeaturedGranted by remember { mutableStateOf(FocusProtocolHelper.canShowFocus(context) != false) }
    var isRestrictedAllowed by remember { mutableStateOf(PermissionHelper.isRestrictedSettingsAllowed(context)) }
    val licenseState by com.ltm.dynamichyper.billing.LicenseManager.state.collectAsState()
    var showPaywall by remember { mutableStateOf(false) }
    var paywallFeature by remember { mutableStateOf<com.ltm.dynamichyper.billing.ProFeature?>(null) }
    var isBatteryIgnored by remember { mutableStateOf(PermissionHelper.isBatteryOptimizationIgnored(context)) }
    var isLockscreenOpGranted by remember { mutableStateOf(PermissionHelper.isMiuiOpAllowed(context, 10008)) }
    var isAutoStartGranted by remember { mutableStateOf(PermissionHelper.isAutoStartOrLockscreenGranted(context, isAutoStartMarked)) }
    var isShizukuReady by remember { mutableStateOf(ShizukuEngine.hasShizukuPermission()) }
    var isOneTimeActivated by remember { mutableStateOf(ShizukuEngine.isOneTimeOptimizationActive(context)) }

    var showPermissionsSheet by remember { mutableStateOf(false) }
    var showMoreSheet by remember { mutableStateOf(false) }
    var showDiagnosticDialog by remember { mutableStateOf(false) }
    var showDonateDialog by remember { mutableStateOf(false) }
    var showTermsDialog by remember { mutableStateOf(false) }
    var showRestrictedDialog by remember { mutableStateOf(false) }
    var showRevokeDialog by remember { mutableStateOf(false) }
    var showWeatherLocationDialog by remember { mutableStateOf(false) }
    var showCustomIdleDialog by remember { mutableStateOf(false) }
    val customIdleText by prefs.customIdleText.collectAsState(initial = "Dynamic")
    val customIdleIconKey by prefs.customIdleIconKey.collectAsState(initial = "sparkle")
    val customIdleAccent by prefs.customIdleAccent.collectAsState(initial = "#38BDF8")
    var weatherLocationLabel by remember { mutableStateOf(com.ltm.dynamichyper.feature.weather.WeatherManager.getLocationLabel(context)) }
    var updateInfoState by remember { mutableStateOf<UpdateInfo?>(null) }
    var pendingAvailableUpdate by remember { mutableStateOf(OtaUpdateManager.latestCachedUpdate?.takeIf { it.hasUpdate }) }
    val otaDownloadState by OtaUpdateManager.downloadState.collectAsState()
    var isCheckingUpdate by remember { mutableStateOf(false) }
    var isTogglingCoreGms by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        val openFromNotif = (context as? android.app.Activity)?.intent
            ?.getBooleanExtra(OtaUpdateManager.EXTRA_OPEN_OTA, false) == true
        val curDl = OtaUpdateManager.downloadState.value
        if (openFromNotif && curDl is com.ltm.dynamichyper.core.OtaDownloadState.ReadyToInstall) {
            updateInfoState = OtaUpdateManager.latestCachedUpdate ?: UpdateInfo(
                hasUpdate = true,
                latestVersion = curDl.version,
                downloadUrl = "",
                changelog = ""
            )
            return@LaunchedEffect
        }
        val autoUpdate = OtaUpdateManager.checkUpdate(context)
        if (autoUpdate != null && autoUpdate.hasUpdate) {
            pendingAvailableUpdate = autoUpdate
            if (openFromNotif || OtaUpdateManager.shouldAutoPromptInApp(context)) {
                updateInfoState = autoUpdate
            }
        }
    }

    val postNotifLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        isPostNotifGranted = granted
        if (!granted) Toast.makeText(context, "Cần quyền thông báo để hiển thị Đảo Động", Toast.LENGTH_SHORT).show()
    }

    fun refreshStates() {
        isPostNotifGranted = PermissionHelper.isPostNotificationGranted(context)
        isNotifAccessGranted = PermissionHelper.isNotificationAccessGranted(context)
        isFloatingGranted = PermissionHelper.isFloatingNotificationAllowed(context)
        isFeaturedGranted = FocusProtocolHelper.canShowFocus(context) != false
        isRestrictedAllowed = PermissionHelper.isRestrictedSettingsAllowed(context)
        isBatteryIgnored = PermissionHelper.isBatteryOptimizationIgnored(context)
        isLockscreenOpGranted = PermissionHelper.isMiuiOpAllowed(context, 10008)
        isAutoStartGranted = PermissionHelper.isAutoStartOrLockscreenGranted(context, isAutoStartMarked)
        isShizukuReady = ShizukuEngine.hasShizukuPermission()
        isOneTimeActivated = ShizukuEngine.isOneTimeOptimizationActive(context)
    }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) refreshStates()
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val isInstallGranted = PermissionHelper.canRequestPackageInstalls(context)
    val grantedCount = listOf(
        isPostNotifGranted, isNotifAccessGranted, isFloatingGranted, isFeaturedGranted,
        isLockscreenOpGranted, isBatteryIgnored, isAutoStartGranted, isInstallGranted
    ).count { it }
    val isShizukuOrStandaloneReady = isShizukuReady || isOneTimeActivated
    val isAllReady = isShizukuOrStandaloneReady && isNotifAccessGranted && isPostNotifGranted && isFloatingGranted

    Column(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .verticalScroll(scrollState)
            .padding(horizontal = 16.dp, vertical = 10.dp)
            .padding(bottom = 112.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // 1. Top Minimal Header
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Dynamic Hyper",
                    style = Typography.headlineMedium.copy(
                        fontWeight = FontWeight.Bold,
                        fontSize = 23.sp,
                        color = TextPrimary
                    )
                )
                Text(
                    text = "Liquid Glass • $currentVersion",
                    style = Typography.bodySmall.copy(color = OceanGlowCyan.copy(alpha = 0.85f), fontSize = 11.5.sp)
                )
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                HeaderGlassCircleButton(
                    icon = Icons.Default.MoreHoriz,
                    tint = OceanGlowCyan,
                    onClick = { showMoreSheet = true }
                )
            }
        }

        // Thanh Tiện Ích Nhanh Kính Lỏng: Nhật Ký • OTA • Ủng Hộ ♥ (luôn hiển thị ngay ngoài Trang Chủ)
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            LiquidActionPill(
                text = "Nhật Ký",
                icon = Icons.Default.BugReport,
                active = false,
                accentColor = OceanGlowCyan,
                modifier = Modifier.weight(1f),
                onClick = { showDiagnosticDialog = true }
            )
            val hasPendingOta = pendingAvailableUpdate != null ||
                otaDownloadState is com.ltm.dynamichyper.core.OtaDownloadState.ReadyToInstall ||
                otaDownloadState is com.ltm.dynamichyper.core.OtaDownloadState.Downloading
            LiquidActionPill(
                text = when {
                    isCheckingUpdate -> "Đang tìm..."
                    otaDownloadState is com.ltm.dynamichyper.core.OtaDownloadState.Downloading ->
                        "Tải ${(otaDownloadState as com.ltm.dynamichyper.core.OtaDownloadState.Downloading).progress}%"
                    otaDownloadState is com.ltm.dynamichyper.core.OtaDownloadState.ReadyToInstall -> "Cài OTA"
                    pendingAvailableUpdate != null -> "OTA · Mới"
                    else -> "OTA"
                },
                icon = Icons.Default.CloudSync,
                active = hasPendingOta,
                accentColor = if (hasPendingOta) AppleGreen else OceanGlowPrimary,
                modifier = Modifier.weight(1f),
                onClick = {
                    val ready = otaDownloadState as? com.ltm.dynamichyper.core.OtaDownloadState.ReadyToInstall
                    if (ready != null) {
                        updateInfoState = pendingAvailableUpdate ?: UpdateInfo(
                            hasUpdate = true,
                            latestVersion = ready.version,
                            downloadUrl = "",
                            changelog = ""
                        )
                        return@LiquidActionPill
                    }
                    if (otaDownloadState is com.ltm.dynamichyper.core.OtaDownloadState.Downloading) {
                        updateInfoState = pendingAvailableUpdate ?: OtaUpdateManager.latestCachedUpdate
                        return@LiquidActionPill
                    }
                    if (isCheckingUpdate) return@LiquidActionPill
                    scope.launch {
                        isCheckingUpdate = true
                        val update = OtaUpdateManager.checkUpdate(context)
                        isCheckingUpdate = false
                        if (update == null) {
                            Toast.makeText(context, "Không thể kiểm tra cập nhật. Vui lòng kiểm tra mạng!", Toast.LENGTH_SHORT).show()
                        } else if (update.hasUpdate) {
                            pendingAvailableUpdate = update
                            updateInfoState = update
                        } else {
                            pendingAvailableUpdate = null
                            Toast.makeText(context, "Đang dùng bản mới nhất ($currentVersion)!", Toast.LENGTH_SHORT).show()
                        }
                    }
                }
            )
            LiquidActionPill(
                text = "Ủng Hộ",
                icon = Icons.Default.Favorite,
                active = true,
                accentColor = ApplePink,
                modifier = Modifier.weight(1f),
                onClick = { showDonateDialog = true }
            )
        }

        // Thẻ trạng thái bản quyền DynamicHyper PRO
        LiquidSurface(
            hazeState = hazeState,
            cornerRadius = 22.dp,
            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
            accentBorder = if (licenseState.isProActive) AppleGreen else OceanGlowCyan
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                    Icon(
                        imageVector = if (licenseState.isProActive) Icons.Default.Verified else Icons.Default.WorkspacePremium,
                        contentDescription = null,
                        tint = if (licenseState.isProActive) AppleGreen else OceanGlowCyan,
                        modifier = Modifier.size(22.dp)
                    )
                    Spacer(modifier = Modifier.width(10.dp))
                    Column {
                        Text(
                            text = if (licenseState.isProActive) {
                                when (licenseState.planType) {
                                    com.ltm.dynamichyper.billing.PlanType.LIFETIME -> "PRO · Trọn Đời"
                                    else -> "${licenseState.planType.displayName} · Còn ${licenseState.remainingDays()} ngày"
                                }
                            } else {
                                "DynamicHyper PRO"
                            },
                            color = TextPrimary,
                            fontSize = 13.5.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                LiquidActionPill(
                    text = if (licenseState.isProActive) "Quản lý" else "Mở PRO",
                    icon = Icons.Default.Bolt,
                    active = !licenseState.isProActive,
                    accentColor = OceanGlowCyan,
                    onClick = {
                        paywallFeature = null
                        showPaywall = true
                    }
                )
            }
        }

        if (showPaywall) {
            com.ltm.dynamichyper.ui.screens.PaywallDialog(
                highlightedFeature = paywallFeature,
                onDismiss = {
                    showPaywall = false
                    paywallFeature = null
                }
            )
        }

        // 2. Interactive Live Island Stage (Hero Centerpiece)
        LiquidSurface(
            hazeState = hazeState,
            cornerRadius = 28.dp,
            contentPadding = PaddingValues(18.dp),
            accentBorder = if (isAllReady) OceanGlowCyan else AppleOrange
        ) {
            // Sân khấu mô phỏng viên thuốc Đảo có chuyển động morphing chất lỏng
            InteractiveLiveIslandPreview(
                isEnabled = isIdleEnabled,
                style = idleStyle,
                width = idleWidth,
                onTapPreview = {
                    val isAnim = IdleIslandManager.isProAnimatedStyle(idleStyle)
                    if (isAnim && isAnimatedIdleExpand) {
                        if (!com.ltm.dynamichyper.billing.LicenseManager.hasAccess(
                                com.ltm.dynamichyper.billing.ProFeature.ANIMATED_IDLE_STYLES
                            )
                        ) {
                            paywallFeature = com.ltm.dynamichyper.billing.ProFeature.ANIMATED_IDLE_STYLES
                            showPaywall = true
                        } else {
                            com.ltm.dynamichyper.feature.islands.LiquidExpandOverlayController.show(context, idleStyle)
                        }
                    } else {
                        FocusProtocolHelper.sendVisualTestIsland(context)
                        Toast.makeText(context, "Đã gửi Đảo Test trực quan!", Toast.LENGTH_SHORT).show()
                    }
                }
            )

            Spacer(modifier = Modifier.height(16.dp))

            // Thanh trạng thái gọn + Hành động chính 1-Chạm
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f).padding(end = 10.dp)
                ) {
                    val dotColor by animateColorAsState(
                        targetValue = if (isAllReady) AppleGreen else AppleOrange,
                        animationSpec = LiquidSprings.viscous(),
                        label = "heroDot"
                    )
                    Box(
                        modifier = Modifier
                            .size(9.dp)
                            .clip(CircleShape)
                            .background(dotColor)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Column {
                        Text(
                            text = if (isAllReady) "Đảo Động sẵn sàng 24/7" else "Cần hoàn tất thiết lập ($grantedCount/8)",
                            style = Typography.titleSmall.copy(
                                color = TextPrimary,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 13.5.sp
                            ),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = if (isShizukuReady) "Shizuku đang kết nối" else if (isOneTimeActivated) "Chế độ độc lập 1-Chạm" else "Chạm nút bên phải để kích hoạt",
                            style = Typography.bodySmall.copy(color = TextSecondary, fontSize = 11.sp),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                if (isAllReady) {
                    var showDemoSheet by remember { mutableStateOf(false) }
                    if (showDemoSheet) {
                        DemoScenarioPickerDialog(
                            onDismiss = { showDemoSheet = false },
                            onTestStandard = {
                                FocusProtocolHelper.sendVisualTestIsland(context)
                                if (isIdleEnabled) {
                                    IdleIslandManager.showIdleIsland(context, idleWidth, idleStyle, force = true)
                                }
                                Toast.makeText(context, "Đã bắn Đảo Test tiêu chuẩn!", Toast.LENGTH_SHORT).show()
                            },
                            onTestRideGrab = {
                                val st = com.ltm.dynamichyper.feature.islands.RideTrackerParser.parseFromNotification(
                                    "com.grabtaxi.passenger",
                                    "GrabCar · 29H-682.19",
                                    "Còn 3 phút · Tài xế đang đến điểm đón (450m)"
                                )
                                if (st != null) {
                                    com.ltm.dynamichyper.feature.islands.RideIslandManager.showRideIsland(context, st, "com.grabtaxi.passenger")
                                }
                            },
                            onTestRideXanhSm = {
                                val st = com.ltm.dynamichyper.feature.islands.RideTrackerParser.parseFromNotification(
                                    "vn.gsm.customer",
                                    "Xanh SM · 51K-999.88",
                                    "Còn 2 phút · Xe đang tới đón bạn"
                                )
                                if (st != null) {
                                    com.ltm.dynamichyper.feature.islands.RideIslandManager.showRideIsland(context, st, "vn.gsm.customer")
                                }
                            },
                            onTestBankTx = {
                                val ev = com.ltm.dynamichyper.feature.islands.BankTransactionParser.parse(
                                    "com.mbmobile",
                                    "MB Bank",
                                    "TK 079079189999 GD +500,000VND lúc 14:55 Số dư: 12,500,000VND",
                                    maskBalance = true
                                )
                                if (ev != null) {
                                    com.ltm.dynamichyper.feature.islands.BankIslandManager.showBankIsland(context, ev, isDemo = true)
                                }
                            },
                            onTestThermalGuard = {
                                com.ltm.dynamichyper.feature.islands.BatteryGuardManager.showGuardIsland(
                                    context = context,
                                    title = "Cảnh báo quá nhiệt · 43.2°C",
                                    content = "Pin 86% đang nóng vượt 42°C — nên giảm tải hoặc tháo ốp",
                                    pill = "43.2°C",
                                    accentHex = "#FF3B30"
                                )
                            }
                        )
                    }
                    LiquidActionPill(
                        text = "Test Đảo",
                        icon = Icons.Default.PlayArrow,
                        active = true,
                        accentColor = OceanGlowPrimary,
                        onClick = { showDemoSheet = true }
                    )
                } else {
                    LiquidActionPill(
                        text = if (isShizukuReady) "Kích hoạt 1-Chạm" else "Thiết lập",
                        icon = if (isShizukuReady) Icons.Default.Bolt else Icons.Default.Tune,
                        active = true,
                        accentColor = if (isShizukuReady) OceanGlowPrimary else AppleOrange,
                        onClick = {
                            if (isShizukuReady) {
                                scope.launch {
                                    val ok = withContext(Dispatchers.IO) {
                                        ShizukuEngine.applyOneTouchOptimizations(context)
                                    }
                                    if (ok) {
                                        prefs.setAutoStartMarked(true)
                                        refreshStates()
                                        if (isIdleEnabled) {
                                            IdleIslandManager.showIdleIsland(context, idleWidth, idleStyle, force = true)
                                        }
                                        Toast.makeText(context, "Kích hoạt 1-Chạm thành công!", Toast.LENGTH_SHORT).show()
                                    } else {
                                        showPermissionsSheet = true
                                    }
                                }
                            } else {
                                showPermissionsSheet = true
                            }
                        }
                    )
                }
            }
        }

        // 3. Card Đảo Chờ 24/7 & Thanh Trượt Đổ Chất Lỏng
        LiquidSectionLabel(title = "Đảo Chờ 24/7")
        LiquidSurface(hazeState = hazeState) {
            LiquidSettingRow(
                title = "Hiển thị Đảo Chờ",
                subtitle = if (licenseState.isProActive) {
                    "Ẩn thẻ trên thanh thông báo, chỉ giữ viên thuốc gọn quanh nốt ruồi."
                } else {
                    "Giữ viên thuốc gọn đẹp quanh nốt ruồi. Nâng cấp PRO để ẩn thẻ trên thanh thông báo."
                },
                checked = isIdleEnabled,
                onCheckedChange = { checked ->
                    scope.launch {
                        prefs.setIdleIslandEnabled(checked)
                        if (checked) {
                            IdleIslandManager.showIdleIsland(context, idleWidth, idleStyle, force = true)
                        } else {
                            IdleIslandManager.hideIdleIsland(context)
                        }
                        com.ltm.dynamichyper.service.IdleIslandTileService.requestTileUpdate(context)
                    }
                }
            )

            Spacer(modifier = Modifier.height(8.dp))
            LiquidActionPill(
                text = if (licenseState.isProActive) "Gắn lên Thanh công cụ" else "Gắn lên Thanh công cụ · PRO",
                icon = Icons.Default.DashboardCustomize,
                active = false,
                accentColor = OceanGlowCyan,
                modifier = Modifier.fillMaxWidth(),
                onClick = {
                    if (!com.ltm.dynamichyper.billing.LicenseManager.hasAccess(
                            com.ltm.dynamichyper.billing.ProFeature.HIDE_IDLE_SHADE_AND_TILE
                        )
                    ) {
                        paywallFeature = com.ltm.dynamichyper.billing.ProFeature.HIDE_IDLE_SHADE_AND_TILE
                        showPaywall = true
                        return@LiquidActionPill
                    }
                    try {
                        val sbm = context.getSystemService(android.app.StatusBarManager::class.java)
                        val comp = android.content.ComponentName(
                            context,
                            com.ltm.dynamichyper.service.IdleIslandTileService::class.java
                        )
                        val icon = android.graphics.drawable.Icon.createWithResource(
                            context,
                            com.ltm.dynamichyper.R.drawable.ic_stat_dynamic_hyper
                        )
                        sbm?.requestAddTileService(
                            comp,
                            "Đảo Chờ",
                            icon,
                            context.mainExecutor
                        ) { result ->
                            val msg = when (result) {
                                android.app.StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ADDED ->
                                    "Đã gắn nút Đảo Chờ lên Thanh công cụ!"
                                android.app.StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ALREADY_ADDED ->
                                    "Nút Đảo Chờ đã có sẵn trên Thanh công cụ."
                                else ->
                                    "Bạn có thể kéo nút Đảo Chờ trong mục Chỉnh sửa Trung tâm điều khiển."
                            }
                            Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                        }
                    } catch (_: Throwable) {
                        Toast.makeText(
                            context,
                            "Vào Trung tâm điều khiển → Sửa → thêm nút Đảo Chờ.",
                            Toast.LENGTH_LONG
                        ).show()
                    }
                }
            )

            AnimatedVisibility(
                visible = isIdleEnabled,
                enter = LiquidSprings.expandEnter,
                exit = LiquidSprings.expandExit
            ) {
                Column {
                    Spacer(modifier = Modifier.height(10.dp))
                    val onSelectStyle: (IdleStyleOption) -> Unit = { opt ->
                        val needsPro = IdleIslandManager.isProAnimatedStyle(opt.key)
                        if (needsPro && !com.ltm.dynamichyper.billing.LicenseManager.hasAccess(
                                com.ltm.dynamichyper.billing.ProFeature.ANIMATED_IDLE_STYLES
                            )
                        ) {
                            paywallFeature = com.ltm.dynamichyper.billing.ProFeature.ANIMATED_IDLE_STYLES
                            showPaywall = true
                        } else {
                            scope.launch {
                                prefs.setIdleIslandStyle(opt.key)
                                IdleIslandManager.showIdleIsland(context, idleWidth, opt.key, force = true)
                            }
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        IDLE_STYLE_ROW_1.forEach { opt ->
                            val isProOpt = IdleIslandManager.isProAnimatedStyle(opt.key)
                            LiquidActionPill(
                                text = opt.label,
                                active = (!isProOpt || licenseState.isProActive) && idleStyle == opt.key,
                                accentColor = if (isProOpt) OceanGlowCyan else OceanGlowPrimary,
                                modifier = Modifier.weight(1f),
                                onClick = { onSelectStyle(opt) }
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(6.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        IDLE_STYLE_ROW_2.forEach { opt ->
                            LiquidActionPill(
                                text = opt.label,
                                active = licenseState.isProActive && idleStyle == opt.key,
                                accentColor = OceanGlowCyan,
                                modifier = Modifier.weight(1f),
                                onClick = { onSelectStyle(opt) }
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(6.dp))
                    LiquidActionPill(
                        text = if (idleStyle == "custom") "✨ Tùy chỉnh: $customIdleText (Chạm để sửa)" else "✨ Tùy chỉnh (Tên & Icon/Ảnh)",
                        icon = Icons.Default.Edit,
                        active = idleStyle == "custom",
                        accentColor = OceanGlowCyan,
                        modifier = Modifier.fillMaxWidth(),
                        onClick = { showCustomIdleDialog = true }
                    )

                    AnimatedVisibility(
                        visible = idleStyle == "weather",
                        enter = LiquidSprings.expandEnter,
                        exit = LiquidSprings.expandExit
                    ) {
                        Column {
                            Spacer(modifier = Modifier.height(8.dp))
                            LiquidActionPill(
                                text = "Vị trí thời tiết: $weatherLocationLabel",
                                icon = Icons.Default.LocationOn,
                                active = com.ltm.dynamichyper.feature.weather.WeatherManager.isCustomLocation(context),
                                accentColor = OceanGlowCyan,
                                modifier = Modifier.fillMaxWidth(),
                                onClick = { showWeatherLocationDialog = true }
                            )
                        }
                    }

                    AnimatedVisibility(
                        visible = idleStyle == "minimal",
                        enter = LiquidSprings.expandEnter,
                        exit = LiquidSprings.expandExit
                    ) {
                        var liveWidth by remember(idleWidth) { mutableIntStateOf(idleWidth) }
                        Column(modifier = Modifier.padding(top = 12.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "Độ rộng viên thuốc: $liveWidth",
                                    color = TextPrimary,
                                    fontSize = 12.5.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Text(
                                    text = "2 (Siêu gọn) – 18 (Rộng)",
                                    color = OceanGlowCyan,
                                    fontSize = 11.sp
                                )
                            }
                            Spacer(modifier = Modifier.height(8.dp))
                            LiquidWaveSlider(
                                value = liveWidth,
                                range = 2..18,
                                onValueChange = { liveWidth = it },
                                onValueChangeFinished = { newW ->
                                    scope.launch {
                                        prefs.setIdleIslandWidth(newW)
                                        prefs.setDevicePreset("custom")
                                        IdleIslandManager.updateIdleIslandWidth(context, newW)
                                    }
                                }
                            )
                            Spacer(modifier = Modifier.height(8.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                listOf(
                                    Triple("xiaomi_flagship", "Xiaomi Số", 8),
                                    Triple("redmi_k", "Redmi K / POCO", 10),
                                    Triple("redmi_note", "Redmi Note", 12)
                                ).forEach { (key, label, presetW) ->
                                    LiquidActionPill(
                                        text = label,
                                        active = devicePreset == key,
                                        accentColor = OceanGlowPrimary,
                                        modifier = Modifier.weight(1f),
                                        onClick = {
                                            liveWidth = presetW
                                            scope.launch {
                                                prefs.setDevicePreset(key)
                                                prefs.setIdleIslandWidth(presetW)
                                                IdleIslandManager.updateIdleIslandWidth(context, presetW)
                                            }
                                        }
                                    )
                                }
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(8.dp))
                    HorizontalDivider(color = GlassBorderSubtle)
                    Spacer(modifier = Modifier.height(4.dp))

                    LiquidSettingRow(
                        title = "Thẻ bung Liquid Glass 3.0 (120fps · PRO)",
                        subtitle = "Chạm Đảo Chờ để bung thẻ kính lỏng AGSL & vuốt ngang xem nhanh 6 thông số",
                        checked = licenseState.isProActive && isAnimatedIdleExpand,
                        onCheckedChange = { enabled ->
                            if (!com.ltm.dynamichyper.billing.LicenseManager.hasAccess(
                                    com.ltm.dynamichyper.billing.ProFeature.ANIMATED_IDLE_STYLES
                                )
                            ) {
                                paywallFeature = com.ltm.dynamichyper.billing.ProFeature.ANIMATED_IDLE_STYLES
                                showPaywall = true
                                return@LiquidSettingRow
                            }
                            scope.launch {
                                prefs.setAnimatedIdleExpandEnabled(enabled)
                                IdleIslandManager.showIdleIsland(context, idleWidth, idleStyle, force = true)
                            }
                        }
                    )
                }
            }
        }

        // 4. Card Hệ Thống & Fix Thông Báo Nhanh
        LiquidSectionLabel(
            title = "Hệ Thống & Fix Thông Báo",
            subtitle = "Mọi tùy chọn đều có thể bật/tắt và hoàn tác tức thì"
        )
        LiquidSurface(hazeState = hazeState) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                    Text(
                        text = "Core GMS Fix (HyperOS)",
                        style = Typography.titleSmall.copy(color = TextPrimary, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                    )
                    Text(
                        text = if (fixedNotifPackages.isEmpty()) "Chống đóng băng Google Push • Tắt để hoàn tác"
                        else "Đang bảo vệ ${fixedNotifPackages.size} app (quản lý ở tab Ứng Dụng)",
                        style = Typography.bodySmall.copy(color = TextSecondary, fontSize = 11.5.sp)
                    )
                }
                if (isTogglingCoreGms) {
                    CircularProgressIndicator(modifier = Modifier.size(22.dp), strokeWidth = 2.dp, color = OceanGlowCyan)
                } else {
                    LiquidDropSwitch(
                        checked = isCoreGmsFixEnabled,
                        onCheckedChange = { enable ->
                            scope.launch {
                                isTogglingCoreGms = true
                                val res = withContext(Dispatchers.IO) {
                                    if (enable) NotificationFixEngine.applyCoreGmsFixDetailed(context)
                                    else NotificationFixEngine.revertCoreGmsFixDetailed(context)
                                }
                                if (res.ok) {
                                    prefs.setNotifFixCoreGmsEnabled(enable)
                                    Toast.makeText(
                                        context,
                                        if (enable) "Đã bật Core GMS Fix HyperOS" else "Đã tắt & hoàn tác Core GMS về mặc định",
                                        Toast.LENGTH_SHORT
                                    ).show()
                                } else {
                                    when (res.shizukuStatus) {
                                        ShizukuEngine.ShizukuStatus.NO_PERMISSION -> {
                                            ShizukuEngine.requestShizukuPermission()
                                            Toast.makeText(context, "Vui lòng bấm 'Cho phép' trên hộp thoại Shizuku rồi gạt lại!", Toast.LENGTH_LONG).show()
                                        }
                                        ShizukuEngine.ShizukuStatus.NOT_RUNNING -> {
                                            ShizukuEngine.openShizukuApp(context)
                                            Toast.makeText(context, "Shizuku chưa kết nối — hãy mở Shizuku để khởi động", Toast.LENGTH_LONG).show()
                                        }
                                        ShizukuEngine.ShizukuStatus.READY -> {
                                            Toast.makeText(context, "Lỗi lệnh shell: ${res.detail}", Toast.LENGTH_LONG).show()
                                        }
                                    }
                                }
                                isTogglingCoreGms = false
                            }
                        }
                    )
                }
            }

            HorizontalDivider(color = GlassBorderSubtle, modifier = Modifier.padding(vertical = 8.dp))

            // Mở Liquid Bottom Sheet Quyền hệ thống
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .liquidPress(onClick = { showPermissionsSheet = true })
                    .padding(vertical = 8.dp, horizontal = 2.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Quyền hệ thống & Shizuku",
                        style = Typography.titleSmall.copy(color = TextPrimary, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                    )
                    Text(
                        text = "Đã cấp $grantedCount/8 quyền • Quản lý 1-Chạm & Thu hồi quyền",
                        style = Typography.bodySmall.copy(color = TextSecondary, fontSize = 11.5.sp)
                    )
                }
                Icon(imageVector = Icons.Default.ChevronRight, contentDescription = null, tint = OceanGlowCyan)
            }
        }
    }

    // ================= LIQUID BOTTOM SHEET: QUYỀN HỆ THỐNG =================
    if (showPermissionsSheet) {
        LiquidBottomSheet(
            onDismissRequest = { showPermissionsSheet = false },
            title = "Quyền hệ thống ($grantedCount/8)",
            subtitle = "Bật Shizuku 1 lần để tự động hóa hoặc cấp thủ công từng quyền bên dưới"
        ) {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                CompactPermissionItem("Thông báo ứng dụng", Icons.Default.Notifications, isPostNotifGranted, {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        postNotifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                    } else PermissionHelper.openAppNotificationSettings(context)
                })
                CompactPermissionItem("Truy cập thông báo (Listener)", Icons.Default.NotificationsActive, isNotifAccessGranted, {
                    if (!isRestrictedAllowed && !isNotifAccessGranted) showRestrictedDialog = true
                    else PermissionHelper.openNotificationAccessSettings(context)
                })
                CompactPermissionItem("Thông báo nổi (HyperOS)", Icons.Default.Layers, isFloatingGranted, {
                    if (isShizukuReady) {
                        scope.launch {
                            withContext(Dispatchers.IO) {
                                PermissionHelper.setMiuiFloatingNotificationEnabled(context.packageName, true)
                            }
                            refreshStates()
                        }
                    } else PermissionHelper.openMiuiOtherPermissions(context)
                })
                CompactPermissionItem("Thông báo tiêu điểm (Focus)", Icons.Default.AutoAwesome, isFeaturedGranted, {
                    PermissionHelper.openAppNotificationSettings(context)
                })
                CompactPermissionItem("Tự khởi chạy (Autostart)", Icons.Default.RocketLaunch, isAutoStartGranted, {
                    scope.launch { prefs.setAutoStartMarked(true) }
                    NotificationFixEngine.openMiuiAutoStartSettings(context)
                })
                CompactPermissionItem("Không hạn chế pin", Icons.Default.BatteryChargingFull, isBatteryIgnored, {
                    PermissionHelper.requestIgnoreBatteryOptimizations(context)
                })
                CompactPermissionItem("Hiển thị trên màn hình khóa", Icons.Default.LockOpen, isLockscreenOpGranted, {
                    PermissionHelper.openMiuiOtherPermissions(context)
                })
                CompactPermissionItem("Cài đặt bản cập nhật OTA", Icons.Default.SystemUpdate, isInstallGranted, {
                    PermissionHelper.openInstallPermissionSettings(context)
                })

                Spacer(modifier = Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    LiquidActionPill(
                        text = if (isShizukuReady) "Kích hoạt 1-Chạm" else "Cấp quyền Shizuku",
                        icon = Icons.Default.Bolt,
                        active = true,
                        accentColor = OceanGlowPrimary,
                        modifier = Modifier.weight(1f),
                        onClick = {
                            if (isShizukuReady) {
                                scope.launch {
                                    val ok = withContext(Dispatchers.IO) { ShizukuEngine.applyOneTouchOptimizations(context) }
                                    if (ok) {
                                        prefs.setAutoStartMarked(true)
                                        refreshStates()
                                        Toast.makeText(context, "Đã kích hoạt 1-Chạm!", Toast.LENGTH_SHORT).show()
                                    }
                                }
                            } else {
                                ShizukuEngine.requestShizukuPermission()
                            }
                        }
                    )
                    LiquidActionPill(
                        text = "Thu hồi & Đặt lại",
                        icon = Icons.Default.Restore,
                        active = false,
                        accentColor = AppleOrange,
                        modifier = Modifier.weight(1f),
                        onClick = {
                            showPermissionsSheet = false
                            showRevokeDialog = true
                        }
                    )
                }
            }
        }
    }

    // ================= LIQUID BOTTOM SHEET: OTA • ỦNG HỘ • ĐIỀU KHOẢN =================
    if (showMoreSheet) {
        LiquidBottomSheet(
            onDismissRequest = { showMoreSheet = false },
            title = "Dynamic Hyper $currentVersion",
            subtitle = "Cập nhật OTA, nhật ký chẩn đoán & ủng hộ tác giả"
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                LiquidActionPill(
                    text = if (isCheckingUpdate) "Đang kiểm tra bản mới..." else "Kiểm tra cập nhật OTA ($currentVersion)",
                    icon = Icons.Default.CloudSync,
                    active = true,
                    accentColor = OceanGlowPrimary,
                    modifier = Modifier.fillMaxWidth(),
                    onClick = {
                        when (otaDownloadState) {
                            is OtaDownloadState.ReadyToInstall -> {
                                showMoreSheet = false
                                updateInfoState = OtaUpdateManager.latestCachedUpdate ?: UpdateInfo(
                                    hasUpdate = true,
                                    latestVersion = (otaDownloadState as OtaDownloadState.ReadyToInstall).version,
                                    downloadUrl = "",
                                    changelog = "Bản cập nhật đã tải xong, sẵn sàng cài đặt."
                                )
                            }
                            is OtaDownloadState.Downloading -> {
                                showMoreSheet = false
                                updateInfoState = OtaUpdateManager.latestCachedUpdate ?: UpdateInfo(
                                    hasUpdate = true,
                                    latestVersion = (otaDownloadState as OtaDownloadState.Downloading).version,
                                    downloadUrl = "",
                                    changelog = "Đang tải bản cập nhật..."
                                )
                            }
                            else -> scope.launch {
                                isCheckingUpdate = true
                                val update = OtaUpdateManager.checkUpdate(context)
                                isCheckingUpdate = false
                                when {
                                    update == null -> Toast.makeText(context, "Không kết nối được máy chủ cập nhật. Kiểm tra mạng.", Toast.LENGTH_SHORT).show()
                                    update.hasUpdate -> {
                                        showMoreSheet = false
                                        updateInfoState = update
                                    }
                                    else -> Toast.makeText(context, "Đang dùng bản mới nhất ($currentVersion)!", Toast.LENGTH_SHORT).show()
                                }
                            }
                        }
                    }
                )
                LiquidActionPill(
                    text = "Nhật ký chẩn đoán ROM & Đảo",
                    icon = Icons.Default.BugReport,
                    active = false,
                    accentColor = OceanGlowCyan,
                    modifier = Modifier.fillMaxWidth(),
                    onClick = {
                        showMoreSheet = false
                        showDiagnosticDialog = true
                    }
                )
                LiquidActionPill(
                    text = "Ủng hộ tác giả (Techcombank)",
                    icon = Icons.Default.Favorite,
                    active = false,
                    accentColor = ApplePink,
                    modifier = Modifier.fillMaxWidth(),
                    onClick = {
                        showMoreSheet = false
                        showDonateDialog = true
                    }
                )
                LiquidActionPill(
                    text = "Điều khoản & Miễn trừ trách nhiệm",
                    icon = Icons.Default.Description,
                    active = false,
                    accentColor = TextSecondary,
                    modifier = Modifier.fillMaxWidth(),
                    onClick = {
                        showMoreSheet = false
                        showTermsDialog = true
                    }
                )
            }
        }
    }

    // ================= DIALOGS =================
    if (showDiagnosticDialog) DiagnosticLogDialog(onDismissRequest = { showDiagnosticDialog = false })
    if (showTermsDialog) TermsAndDisclaimerDialog(onAccept = { showTermsDialog = false })
    if (showDonateDialog) {
        DonateBankDialog(
            bankName = bankName,
            accountNumber = bankAccount,
            accountOwner = bankOwner,
            onDismiss = { showDonateDialog = false }
        )
    }
    if (showRestrictedDialog) {
        AlertDialog(
            onDismissRequest = { showRestrictedDialog = false },
            title = { Text("Mở khóa Cài đặt bị hạn chế") },
            text = { Text("Vào Thông tin ứng dụng → bấm dấu 3 chấm góc trên phải → chọn 'Cho phép cài đặt bị hạn chế', sau đó bật Truy cập thông báo.") },
            confirmButton = {
                TextButton(onClick = {
                    showRestrictedDialog = false
                    NotificationFixEngine.openAppDetailsSettings(context, context.packageName)
                }) { Text("Mở Cài đặt") }
            },
            dismissButton = { TextButton(onClick = { showRestrictedDialog = false }) { Text("Đóng") } }
        )
    }
    if (showRevokeDialog) {
        AlertDialog(
            onDismissRequest = { showRevokeDialog = false },
            title = { Text("Thu hồi & Đặt lại toàn bộ?") },
            text = { Text("Tắt Đảo Chờ và hoàn tác toàn bộ quyền Shizuku / XMSF đã cấp về trạng thái mặc định của hệ thống.") },
            confirmButton = {
                TextButton(onClick = {
                    showRevokeDialog = false
                    scope.launch {
                        prefs.setAutoStartMarked(false)
                        prefs.setIdleIslandEnabled(false)
                        IdleIslandManager.hideIdleIsland(context)
                        context.startService(
                            Intent(context, com.ltm.dynamichyper.service.KeepAliveService::class.java).apply {
                                action = com.ltm.dynamichyper.service.KeepAliveService.ACTION_STOP
                            }
                        )
                        withContext(Dispatchers.IO) { ShizukuEngine.revokeAllGrantedPermissions(context) }
                        refreshStates()
                        Toast.makeText(context, "Đã đặt lại trạng thái mặc định", Toast.LENGTH_SHORT).show()
                    }
                }) { Text("Xác nhận", color = CoralRed) }
            },
            dismissButton = { TextButton(onClick = { showRevokeDialog = false }) { Text("Hủy") } }
        )
    }
    if (showCustomIdleDialog) {
        CustomIdleIslandDialog(
            initialText = customIdleText,
            initialIconKey = customIdleIconKey,
            initialAccent = customIdleAccent,
            onDismiss = { showCustomIdleDialog = false },
            onSave = { newText, newIcon, newAccent ->
                scope.launch {
                    prefs.setCustomIdleConfig(newText, newIcon, newAccent)
                    prefs.setIdleIslandStyle("custom")
                    showCustomIdleDialog = false
                    IdleIslandManager.resetCache()
                    IdleIslandManager.showIdleIsland(context, idleWidth, "custom", force = true)
                }
            }
        )
    }
    if (showWeatherLocationDialog) {
        WeatherLocationDialog(
            onDismiss = { showWeatherLocationDialog = false },
            onLocationChanged = { newLabel ->
                weatherLocationLabel = newLabel
                showWeatherLocationDialog = false
                IdleIslandManager.showIdleIsland(context, idleWidth, idleStyle, force = true)
            }
        )
    }
    updateInfoState?.let { info ->
        LiquidOtaUpdateDialog(
            info = info,
            downloadState = otaDownloadState,
            onStartDownload = {
                OtaUpdateManager.downloadApkOnly(context, info.latestVersion, info.downloadUrl)
            },
            onInstallNow = { file ->
                OtaUpdateManager.installDownloadedApk(context, info.latestVersion, file)
            },
            onOpenBrowser = {
                OtaUpdateManager.openInBrowser(context, info.downloadUrl)
            },
            onDismissLater = {
                OtaUpdateManager.markUserDeferred(context, 12)
                OtaUpdateManager.resetDownloadStateIfError()
                updateInfoState = null
            }
        )
    }
}

@Composable
private fun HeaderGlassCircleButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    tint: Color,
    onClick: () -> Unit
) {
    Box(
        modifier = Modifier
            .size(38.dp)
            .clip(CircleShape)
            .background(Color.White.copy(alpha = 0.08f))
            .border(0.65.dp, Brush.linearGradient(listOf(Color.White.copy(alpha = 0.28f), tint.copy(alpha = 0.14f))), CircleShape)
            .liquidPress(rippleColor = tint, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Icon(imageVector = icon, contentDescription = null, tint = tint, modifier = Modifier.size(19.dp))
    }
}

@Composable
private fun InteractiveLiveIslandPreview(
    isEnabled: Boolean,
    style: String,
    width: Int,
    onTapPreview: () -> Unit
) {
    val targetWidthDp = when {
        !isEnabled -> 78.dp
        style == "minimal" -> (86 + ((width - 4).coerceIn(0, 16) * 4)).dp
        style == "green_dot" -> 108.dp
        else -> 168.dp
    }
    val animWidth by animateDpAsState(
        targetValue = targetWidthDp,
        animationSpec = LiquidSprings.mercury(),
        label = "previewIslandW"
    )

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(64.dp)
            .clip(RoundedCornerShape(20.dp))
            .background(Color.Black.copy(alpha = 0.32f))
            .border(0.6.dp, GlassBorderSubtle, RoundedCornerShape(20.dp))
            .liquidPress(onClick = onTapPreview),
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .width(animWidth)
                .height(34.dp)
                .shadow(12.dp, CircleShape, ambientColor = OceanGlowPrimary.copy(alpha = 0.45f))
                .clip(CircleShape)
                .background(Color.Black)
                .border(0.8.dp, OceanGlowCyan.copy(alpha = if (isEnabled) 0.45f else 0.15f), CircleShape)
                .padding(horizontal = 12.dp),
            contentAlignment = Alignment.Center
        ) {
            AnimatedContent(
                targetState = if (!isEnabled) "off" else style,
                transitionSpec = { LiquidSprings.tabTransition() },
                label = "previewStyleContent"
            ) { s ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    when (s) {
                        "off" -> {
                            Box(modifier = Modifier.size(10.dp).clip(CircleShape).background(Color(0xFF1A1F29)))
                            Spacer(modifier = Modifier.weight(1f))
                        }
                        "minimal" -> {
                            Spacer(modifier = Modifier.weight(1f))
                            Box(modifier = Modifier.size(11.dp).clip(CircleShape).background(Color(0xFF131B26)))
                            Spacer(modifier = Modifier.weight(1f))
                        }
                        "green_dot" -> {
                            Box(modifier = Modifier.size(8.dp).clip(CircleShape).background(AppleGreen))
                            Box(modifier = Modifier.size(10.dp).clip(CircleShape).background(Color(0xFF131B26)))
                        }
                        "weather" -> {
                            Icon(Icons.Default.WbSunny, null, tint = AppleYellow, modifier = Modifier.size(14.dp))
                            Text("29°C", color = AppleYellow, fontSize = 11.5.sp, fontWeight = FontWeight.Bold)
                        }
                        "battery_temp" -> {
                            Icon(Icons.Default.Thermostat, null, tint = AppleGreen, modifier = Modifier.size(14.dp))
                            Text("34°C", color = AppleGreen, fontSize = 11.5.sp, fontWeight = FontWeight.Bold)
                        }
                        "system_perf" -> {
                            Icon(Icons.Default.Speed, null, tint = AppleOrange, modifier = Modifier.size(14.dp))
                            Text("2.4G", color = AppleOrange, fontSize = 11.5.sp, fontWeight = FontWeight.Bold)
                        }
                        "network_speed" -> {
                            Icon(Icons.Default.SwapVert, null, tint = OceanGlowCyan, modifier = Modifier.size(14.dp))
                            Text("1.4M/s", color = OceanGlowCyan, fontSize = 11.5.sp, fontWeight = FontWeight.Bold)
                        }
                        "clock_alarm" -> {
                            Icon(Icons.Default.Schedule, null, tint = Color(0xFFC4B5FD), modifier = Modifier.size(14.dp))
                            Text("01:05", color = Color(0xFFC4B5FD), fontSize = 11.5.sp, fontWeight = FontWeight.Bold)
                        }
                        else -> {
                            Icon(Icons.Default.Memory, null, tint = OceanGlowCyan, modifier = Modifier.size(14.dp))
                            Text("5.4G", color = OceanGlowCyan, fontSize = 11.5.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DemoScenarioPickerDialog(
    onDismiss: () -> Unit,
    onTestStandard: () -> Unit,
    onTestRideGrab: () -> Unit,
    onTestRideXanhSm: () -> Unit,
    onTestBankTx: () -> Unit,
    onTestThermalGuard: () -> Unit
) {
    androidx.compose.ui.window.Dialog(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(26.dp))
                .background(Color(0xEE081529))
                .border(0.8.dp, Color.White.copy(alpha = 0.28f), RoundedCornerShape(26.dp))
                .padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = "Test Đảo Đa Kịch Bản",
                color = Color.White,
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold
            )
            Text(
                text = "Chọn nhanh một sự kiện thực tế để bắn lên nốt ruồi kiểm tra ngay",
                color = TextSecondary,
                fontSize = 11.5.sp
            )
            Spacer(modifier = Modifier.height(2.dp))
            LiquidActionPill(
                text = "Đảo Test Tiêu Chuẩn",
                icon = Icons.Default.PlayArrow,
                active = true,
                accentColor = OceanGlowPrimary,
                modifier = Modifier.fillMaxWidth(),
                onClick = { onDismiss(); onTestStandard() }
            )
            LiquidActionPill(
                text = "Đặt xe GrabCar · 29H-682.19 (3p)",
                icon = Icons.Default.DirectionsCar,
                active = false,
                accentColor = AppleGreen,
                modifier = Modifier.fillMaxWidth(),
                onClick = { onDismiss(); onTestRideGrab() }
            )
            LiquidActionPill(
                text = "Đặt xe Xanh SM · 51K-999.88 (2p)",
                icon = Icons.Default.ElectricCar,
                active = false,
                accentColor = OceanGlowCyan,
                modifier = Modifier.fillMaxWidth(),
                onClick = { onDismiss(); onTestRideXanhSm() }
            )
            LiquidActionPill(
                text = "Biến động số dư (+500k · MB Bank)",
                icon = Icons.Default.AccountBalanceWallet,
                active = false,
                accentColor = AppleGreen,
                modifier = Modifier.fillMaxWidth(),
                onClick = { onDismiss(); onTestBankTx() }
            )
            LiquidActionPill(
                text = "Cảnh báo Quá nhiệt (43.2°C)",
                icon = Icons.Default.Warning,
                active = false,
                accentColor = CoralRed,
                modifier = Modifier.fillMaxWidth(),
                onClick = { onDismiss(); onTestThermalGuard() }
            )
        }
    }
}

@Composable
private fun LiquidOtaUpdateDialog(
    info: UpdateInfo,
    downloadState: com.ltm.dynamichyper.core.OtaDownloadState,
    onStartDownload: () -> Unit,
    onInstallNow: (java.io.File) -> Unit,
    onOpenBrowser: () -> Unit,
    onDismissLater: () -> Unit
) {
    val scope = rememberCoroutineScope()
    var visible by remember { mutableStateOf(false) }
    var isClosing by remember { mutableStateOf(false) }
    val tiltX = com.ltm.dynamichyper.feature.islands.rememberDeviceTiltX()
    var touchPos by remember { mutableStateOf(androidx.compose.ui.geometry.Offset.Unspecified) }
    var touchTriggerId by remember { mutableLongStateOf(0L) }

    fun dismissSmooth() {
        if (isClosing) return
        isClosing = true
        scope.launch {
            visible = false
            kotlinx.coroutines.delay(130)
            onDismissLater()
        }
    }

    LaunchedEffect(Unit) { visible = true }

    val scale by animateFloatAsState(
        targetValue = if (visible) 1f else 0.76f,
        animationSpec = LiquidSprings.droplet(),
        label = "otaDialogScale"
    )
    val alpha by animateFloatAsState(
        targetValue = if (visible) 1f else 0f,
        animationSpec = androidx.compose.animation.core.tween(140),
        label = "otaDialogAlpha"
    )

    val summaryLines = remember(info.changelog) {
        OtaUpdateManager.summarizeChangelog(info.changelog, maxLines = 4)
    }
    val shape = RoundedCornerShape(28.dp)

    androidx.compose.ui.window.Dialog(
        onDismissRequest = { dismissSmooth() },
        properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.56f * alpha))
                .clickable(
                    interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() },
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
                    .shadow(28.dp, shape, ambientColor = OceanGlowCyan.copy(alpha = 0.42f), spotColor = Color.Black)
                    .clip(shape)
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
                                OceanGlowCyan.copy(alpha = 0.25f),
                                OceanGlowPrimary.copy(alpha = 0.35f)
                            )
                        ),
                        shape = shape
                    )
            ) {
                com.ltm.dynamichyper.feature.islands.LiquidCardAgslBackdrop(
                    baseColor = Color(0xFF071426),
                    accentA = OceanGlowPrimary,
                    accentB = OceanGlowCyan,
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
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                            Box(
                                modifier = Modifier
                                    .size(34.dp)
                                    .clip(CircleShape)
                                    .background(OceanGlowCyan.copy(alpha = 0.24f))
                                    .border(0.75.dp, Color.White.copy(alpha = 0.35f), CircleShape),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(Icons.Default.SystemUpdate, null, tint = OceanGlowCyan, modifier = Modifier.size(18.dp))
                            }
                            Spacer(modifier = Modifier.width(10.dp))
                            Column {
                                Text(
                                    text = "Cập nhật mới",
                                    color = Color.White,
                                    fontSize = 15.5.sp,
                                    fontWeight = FontWeight.Bold
                                )
                                Text(
                                    text = "v${info.latestVersion}",
                                    color = OceanGlowCyan,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                        }
                        Box(
                            modifier = Modifier
                                .size(28.dp)
                                .clip(CircleShape)
                                .background(Color.White.copy(alpha = 0.12f))
                                .border(0.65.dp, Color.White.copy(alpha = 0.25f), CircleShape)
                                .liquidPress(onClick = { dismissSmooth() }),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(Icons.Default.Close, contentDescription = "Đóng", tint = Color.White, modifier = Modifier.size(15.dp))
                        }
                    }

                    Spacer(modifier = Modifier.height(14.dp))

                    // Tóm tắt ngắn gọn 3-4 ý
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(18.dp))
                            .background(Color.White.copy(alpha = 0.07f))
                            .border(0.65.dp, Color.White.copy(alpha = 0.18f), RoundedCornerShape(18.dp))
                            .padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        summaryLines.forEach { line ->
                            Row(verticalAlignment = Alignment.Top) {
                                Text("•", color = OceanGlowCyan, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = line,
                                    color = Color.White.copy(alpha = 0.90f),
                                    fontSize = 12.5.sp,
                                    lineHeight = 17.sp
                                )
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(14.dp))

                    when (downloadState) {
                        is com.ltm.dynamichyper.core.OtaDownloadState.Downloading -> {
                            val pct = downloadState.progress.coerceIn(0, 100)
                            val sizeLabel = if (downloadState.totalMb > 0f) {
                                String.format(java.util.Locale.US, "%.1f / %.1f MB", downloadState.downloadedMb, downloadState.totalMb)
                            } else {
                                "Đang tải gói cài đặt..."
                            }
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text(sizeLabel, color = Color.White.copy(alpha = 0.85f), fontSize = 12.sp)
                                    Text("$pct%", color = OceanGlowCyan, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                }
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(8.dp)
                                        .clip(CircleShape)
                                        .background(Color.White.copy(alpha = 0.14f))
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth((pct / 100f).coerceAtLeast(0.03f))
                                            .fillMaxHeight()
                                            .clip(CircleShape)
                                            .background(Brush.horizontalGradient(listOf(OceanGlowPrimary, OceanGlowCyan)))
                                    )
                                }
                                Spacer(modifier = Modifier.height(4.dp))
                                LiquidActionPill(
                                    text = "Thu gọn (tải nền)",
                                    active = false,
                                    accentColor = OceanGlowCyan,
                                    modifier = Modifier.fillMaxWidth(),
                                    onClick = { dismissSmooth() }
                                )
                            }
                        }

                        is com.ltm.dynamichyper.core.OtaDownloadState.ReadyToInstall -> {
                            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(CircleShape)
                                        .background(AppleGreen.copy(alpha = 0.18f))
                                        .border(0.7.dp, AppleGreen.copy(alpha = 0.45f), CircleShape)
                                        .padding(horizontal = 12.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(Icons.Default.CheckCircle, null, tint = AppleGreen, modifier = Modifier.size(16.dp))
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text(
                                        text = "Đã tải xong v${downloadState.version} · Sẵn sàng cài đặt",
                                        color = Color.White,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                }
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    LiquidActionPill(
                                        text = "Cài đặt sau",
                                        active = false,
                                        accentColor = OceanGlowCyan,
                                        modifier = Modifier.weight(1f),
                                        onClick = { dismissSmooth() }
                                    )
                                    LiquidActionPill(
                                        text = "Cài đặt ngay",
                                        icon = Icons.Default.DownloadDone,
                                        active = true,
                                        accentColor = AppleGreen,
                                        modifier = Modifier.weight(1.25f),
                                        onClick = { onInstallNow(downloadState.apkFile) }
                                    )
                                }
                            }
                        }

                        is com.ltm.dynamichyper.core.OtaDownloadState.Installing -> {
                            LiquidActionPill(
                                text = "Đang cài đặt...",
                                active = true,
                                accentColor = AppleGreen,
                                modifier = Modifier.fillMaxWidth(),
                                onClick = {}
                            )
                        }

                        is com.ltm.dynamichyper.core.OtaDownloadState.Error -> {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text(
                                    text = "Lỗi: ${downloadState.message}",
                                    color = Color(0xFFFF8A80),
                                    fontSize = 12.sp
                                )
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    LiquidActionPill(
                                        text = "Mở trình duyệt",
                                        active = false,
                                        accentColor = OceanGlowCyan,
                                        modifier = Modifier.weight(1f),
                                        onClick = { onOpenBrowser() }
                                    )
                                    LiquidActionPill(
                                        text = "Thử lại",
                                        active = true,
                                        accentColor = OceanGlowPrimary,
                                        modifier = Modifier.weight(1f),
                                        onClick = onStartDownload
                                    )
                                }
                            }
                        }

                        com.ltm.dynamichyper.core.OtaDownloadState.Idle -> {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                LiquidActionPill(
                                    text = "Để sau",
                                    active = false,
                                    accentColor = OceanGlowCyan,
                                    modifier = Modifier.weight(1f),
                                    onClick = { dismissSmooth() }
                                )
                                LiquidActionPill(
                                    text = "Tải cập nhật",
                                    icon = Icons.Default.Download,
                                    active = true,
                                    accentColor = OceanGlowPrimary,
                                    modifier = Modifier.weight(1.25f),
                                    onClick = onStartDownload
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun WeatherLocationDialog(
    onDismiss: () -> Unit,
    onLocationChanged: (String) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var query by remember { mutableStateOf("") }
    var searching by remember { mutableStateOf(false) }
    var updating by remember { mutableStateOf(false) }
    var results by remember {
        mutableStateOf<List<com.ltm.dynamichyper.feature.weather.WeatherLocationOption>>(emptyList())
    }

    val quickCities = remember {
        listOf(
            com.ltm.dynamichyper.feature.weather.WeatherLocationOption("TP. Hồ Chí Minh", "Việt Nam", 10.8231, 106.6297),
            com.ltm.dynamichyper.feature.weather.WeatherLocationOption("Hà Nội", "Việt Nam", 21.0285, 105.8542),
            com.ltm.dynamichyper.feature.weather.WeatherLocationOption("Đà Nẵng", "Việt Nam", 16.0544, 108.2022),
            com.ltm.dynamichyper.feature.weather.WeatherLocationOption("Hải Phòng", "Việt Nam", 20.8449, 106.6881),
            com.ltm.dynamichyper.feature.weather.WeatherLocationOption("Cần Thơ", "Việt Nam", 10.0452, 105.7469),
            com.ltm.dynamichyper.feature.weather.WeatherLocationOption("Đà Lạt", "Lâm Đồng, Việt Nam", 11.9404, 108.4583)
        )
    }

    val applyAuto: () -> Unit = {
        scope.launch {
            updating = true
            val data = com.ltm.dynamichyper.feature.weather.WeatherManager.setAutoLocation(context)
            updating = false
            Toast.makeText(context, "Thời tiết ${data.city}: ${data.temp}°C", Toast.LENGTH_SHORT).show()
            onLocationChanged(com.ltm.dynamichyper.feature.weather.WeatherManager.getLocationLabel(context))
        }
    }

    val locationPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { _ ->
        applyAuto()
    }

    AlertDialog(
        onDismissRequest = { if (!updating) onDismiss() },
        containerColor = Color(0xFF0A1628),
        titleContentColor = TextPrimary,
        textContentColor = TextSecondary,
        title = {
            Text(
                text = "Vị trí thời tiết",
                style = Typography.titleMedium.copy(fontWeight = FontWeight.Bold, color = TextPrimary)
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                LiquidActionPill(
                    text = if (updating) "Đang cập nhật..." else "Tại vị trí hiện tại (GPS / Tự động)",
                    icon = Icons.Default.MyLocation,
                    active = !com.ltm.dynamichyper.feature.weather.WeatherManager.isCustomLocation(context),
                    accentColor = OceanGlowCyan,
                    modifier = Modifier.fillMaxWidth(),
                    onClick = {
                        if (updating) return@LiquidActionPill
                        val hasFine = androidx.core.content.ContextCompat.checkSelfPermission(
                            context,
                            Manifest.permission.ACCESS_FINE_LOCATION
                        ) == android.content.pm.PackageManager.PERMISSION_GRANTED
                        val hasCoarse = androidx.core.content.ContextCompat.checkSelfPermission(
                            context,
                            Manifest.permission.ACCESS_COARSE_LOCATION
                        ) == android.content.pm.PackageManager.PERMISSION_GRANTED
                        if (hasFine || hasCoarse) {
                            applyAuto()
                        } else {
                            locationPermissionLauncher.launch(Manifest.permission.ACCESS_COARSE_LOCATION)
                        }
                    }
                )

                OutlinedTextField(
                    value = query,
                    onValueChange = { text ->
                        query = text
                        if (text.trim().length >= 2) {
                            scope.launch {
                                searching = true
                                results = com.ltm.dynamichyper.feature.weather.WeatherManager.searchCities(text)
                                searching = false
                            }
                        } else {
                            results = emptyList()
                        }
                    },
                    singleLine = true,
                    placeholder = { Text("Tìm tỉnh / thành phố...", fontSize = 12.sp) },
                    modifier = Modifier.fillMaxWidth()
                )

                val displayList = if (query.trim().length >= 2) results else quickCities
                if (searching) {
                    Text("Đang tìm vị trí...", fontSize = 11.sp, color = OceanGlowCyan)
                } else if (displayList.isEmpty() && query.trim().length >= 2) {
                    Text("Không tìm thấy địa điểm phù hợp", fontSize = 11.sp, color = TextSecondary)
                } else {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 220.dp)
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        displayList.forEach { city ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(Color.White.copy(alpha = 0.06f))
                                    .clickable(enabled = !updating) {
                                        scope.launch {
                                            updating = true
                                            val data = com.ltm.dynamichyper.feature.weather.WeatherManager.setCustomLocation(
                                                context = context,
                                                lat = city.lat,
                                                lon = city.lon,
                                                city = city.name
                                            )
                                            updating = false
                                            Toast.makeText(context, "${data.city}: ${data.temp}°C", Toast.LENGTH_SHORT).show()
                                            onLocationChanged(city.name)
                                        }
                                    }
                                    .padding(horizontal = 12.dp, vertical = 9.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(city.name, color = TextPrimary, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold)
                                    if (city.admin.isNotBlank()) {
                                        Text(city.admin, color = TextSecondary, fontSize = 10.5.sp)
                                    }
                                }
                                Icon(Icons.Default.ChevronRight, null, tint = OceanGlowCyan, modifier = Modifier.size(16.dp))
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss, enabled = !updating) {
                Text("Đóng", color = OceanGlowCyan)
            }
        }
    )
}

@Composable
private fun CustomIdleIslandDialog(
    initialText: String,
    initialIconKey: String,
    initialAccent: String,
    onDismiss: () -> Unit,
    onSave: (String, String, String) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var text by remember { mutableStateOf(initialText) }
    var selectedIcon by remember { mutableStateOf(initialIconKey) }
    var selectedAccent by remember { mutableStateOf(initialAccent) }
    var hasPhoto by remember { mutableStateOf(com.ltm.dynamichyper.feature.islands.IdleIslandRenderer.hasCustomAvatar(context)) }

    val photoPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.GetContent()
    ) { uri ->
        if (uri != null) {
            scope.launch {
                val ok = withContext(Dispatchers.IO) {
                    com.ltm.dynamichyper.feature.islands.IdleIslandRenderer.saveCustomAvatarFromUri(context, uri)
                }
                if (ok) {
                    hasPhoto = true
                    selectedIcon = "photo"
                    Toast.makeText(context, "Đã chọn ảnh làm icon Đảo Chờ!", Toast.LENGTH_SHORT).show()
                } else {
                    Toast.makeText(context, "Không đọc được ảnh đã chọn", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    val accentColors = remember {
        listOf("#38BDF8", "#FF375F", "#FF9F0A", "#30D158", "#BF5AF2")
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Color(0xFF0A1628),
        titleContentColor = TextPrimary,
        textContentColor = TextSecondary,
        title = {
            Text(
                text = "Tùy chỉnh Đảo Chờ",
                style = Typography.titleMedium.copy(fontWeight = FontWeight.Bold, color = TextPrimary)
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = text,
                    onValueChange = { if (it.length <= 12) text = it },
                    singleLine = true,
                    label = { Text("Tên / chữ trên đảo (tối đa 12 ký tự)", fontSize = 11.5.sp) },
                    modifier = Modifier.fillMaxWidth()
                )

                Text("Chọn Icon hoặc Ảnh từ thư viện", fontSize = 11.5.sp, color = TextSecondary, fontWeight = FontWeight.SemiBold)

                val presets = com.ltm.dynamichyper.feature.islands.IdleIslandRenderer.CUSTOM_ICON_PRESETS
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    presets.chunked(4).forEach { rowItems ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            rowItems.forEach { (key, emoji) ->
                                val active = selectedIcon == key
                                Box(
                                    modifier = Modifier
                                        .weight(1f)
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(if (active) OceanGlowCyan.copy(alpha = 0.25f) else Color.White.copy(alpha = 0.06f))
                                        .border(1.dp, if (active) OceanGlowCyan else Color.White.copy(alpha = 0.12f), RoundedCornerShape(10.dp))
                                        .clickable { selectedIcon = key }
                                        .padding(vertical = 8.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(emoji, fontSize = 16.sp)
                                }
                            }
                        }
                    }
                }

                LiquidActionPill(
                    text = if (selectedIcon == "photo" && hasPhoto) "🖼️ Đang dùng ảnh thư viện (Chạm đổi)" else "🖼️ Chọn ảnh từ thư viện",
                    active = selectedIcon == "photo" && hasPhoto,
                    accentColor = OceanGlowPrimary,
                    modifier = Modifier.fillMaxWidth(),
                    onClick = { photoPicker.launch("image/*") }
                )

                Text("Màu nhấn", fontSize = 11.5.sp, color = TextSecondary, fontWeight = FontWeight.SemiBold)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    accentColors.forEach { hex ->
                        val c = Color(android.graphics.Color.parseColor(hex))
                        val active = selectedAccent.equals(hex, ignoreCase = true)
                        Box(
                            modifier = Modifier
                                .size(28.dp)
                                .clip(CircleShape)
                                .background(c)
                                .border(
                                    width = if (active) 2.5.dp else 1.dp,
                                    color = if (active) Color.White else Color.White.copy(alpha = 0.25f),
                                    shape = CircleShape
                                )
                                .clickable { selectedAccent = hex }
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onSave(text, selectedIcon, selectedAccent) }) {
                Text("Áp dụng", color = OceanGlowCyan, fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Hủy", color = TextSecondary)
            }
        }
    )
}
