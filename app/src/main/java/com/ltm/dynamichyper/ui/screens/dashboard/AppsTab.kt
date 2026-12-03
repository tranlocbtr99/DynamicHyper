package com.ltm.dynamichyper.ui.screens.dashboard

import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Chat
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.drawable.toBitmap
import com.ltm.dynamichyper.core.NotificationFixEngine
import com.ltm.dynamichyper.core.PermissionHelper
import com.ltm.dynamichyper.core.ShizukuEngine
import com.ltm.dynamichyper.data.PreferencesManager
import com.ltm.dynamichyper.ui.liquid.*
import com.ltm.dynamichyper.ui.theme.*
import dev.chrisbanes.haze.HazeState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Tab 3 — Ứng Dụng & Fix Thông Báo HyperOS (Liquid Glass 2.0):
 * Dùng trọn bộ `LiquidSurface`, `LiquidDropSwitch`, `LiquidSegmentedBar`, `LiquidActionPill`.
 */
@Composable
internal fun AppsTabScreen(
    prefs: PreferencesManager,
    hazeState: HazeState
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()

    val disabledPackages by prefs.disabledPackages.collectAsState(initial = emptySet())
    val disabledFloatingPackages by prefs.disabledFloatingPackages.collectAsState(initial = emptySet())
    val fixedNotifPackages by prefs.notifFixPackages.collectAsState(initial = emptySet())
    val isCoreGmsFixEnabled by prefs.isNotifFixCoreGmsEnabled.collectAsState(initial = false)
    val isHeartbeatEnabled by prefs.isNotifFixHeartbeatEnabled.collectAsState(initial = false)
    val licenseState by com.ltm.dynamichyper.billing.LicenseManager.state.collectAsState()
    val hasPro = licenseState.isProActive

    var searchQuery by remember { mutableStateOf("") }
    var selectedTab by remember { mutableStateOf(AppFilterTab.ALL) }
    var allApps by remember { mutableStateOf<List<ManagedAppItem>>(emptyList()) }
    var isLoading by remember { mutableStateOf(true) }

    var isFixCardExpanded by remember { mutableStateOf(false) }
    var isRunningBatchFix by remember { mutableStateOf(false) }
    var pushHealth by remember { mutableStateOf<NotificationFixEngine.PushHealthReport?>(null) }
    var showPaywall by remember { mutableStateOf(false) }
    var pendingFloatingPackages by remember { mutableStateOf<Set<String>>(emptySet()) }

    if (showPaywall) {
        com.ltm.dynamichyper.ui.screens.PaywallDialog(
            highlightedFeature = com.ltm.dynamichyper.billing.ProFeature.NOTIFICATION_FIXER_ALL_APPS,
            onDismiss = { showPaywall = false }
        )
    }

    LaunchedEffect(Unit) {
        withContext(Dispatchers.IO) {
            val health = NotificationFixEngine.checkPushHealth(context)
            val pm = context.packageManager
            val appInfoMap = LinkedHashMap<String, ApplicationInfo>()

            try {
                for (info in pm.getInstalledApplications(PackageManager.GET_META_DATA)) {
                    appInfoMap[info.packageName] = info
                }
            } catch (_: Exception) {}

            val launcherPackages = HashSet<String>()
            try {
                val mainIntent = Intent(Intent.ACTION_MAIN, null).apply {
                    addCategory(Intent.CATEGORY_LAUNCHER)
                }
                val resolveList = pm.queryIntentActivities(mainIntent, PackageManager.MATCH_ALL)
                for (ri in resolveList) {
                    val ai = ri.activityInfo?.applicationInfo ?: continue
                    launcherPackages.add(ai.packageName)
                    appInfoMap.putIfAbsent(ai.packageName, ai)
                }
            } catch (_: Exception) {}

            val mapped = appInfoMap.values
                .filter { it.packageName != context.packageName && it.packageName != "com.xiaomi.xmsf" }
                .map { info ->
                    val name = try {
                        info.loadLabel(pm).toString().trim()
                    } catch (_: Exception) {
                        info.packageName
                    }
                    val isPureSystem = (info.flags and ApplicationInfo.FLAG_SYSTEM) != 0 &&
                        (info.flags and ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) == 0 &&
                        !launcherPackages.contains(info.packageName)
                    ManagedAppItem(
                        packageName = info.packageName,
                        name = name.ifBlank { info.packageName },
                        isSystemApp = isPureSystem
                    )
                }.sortedWith(
                    compareBy<ManagedAppItem> { it.isSystemApp }
                        .thenBy { it.name.lowercase() }
                )

            withContext(Dispatchers.Main) {
                pushHealth = health
                allApps = mapped
                isLoading = false
            }
        }
    }

    val filteredApps = remember(searchQuery, selectedTab, allApps, fixedNotifPackages) {
        allApps.filter { app ->
            val matchTab = when (selectedTab) {
                AppFilterTab.ALL -> true
                AppFilterTab.USER -> !app.isSystemApp
                AppFilterTab.FIXED -> fixedNotifPackages.contains(app.packageName)
                AppFilterTab.SYSTEM -> app.isSystemApp
            }
            val matchQuery = if (searchQuery.isBlank()) {
                true
            } else {
                app.name.contains(searchQuery, ignoreCase = true) ||
                    app.packageName.contains(searchQuery, ignoreCase = true)
            }
            matchTab && matchQuery
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding()
    ) {
        // Header tối giản
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "Ứng Dụng",
                style = Typography.headlineMedium.copy(fontWeight = FontWeight.Bold, fontSize = 23.sp, color = TextPrimary),
                modifier = Modifier.weight(1f)
            )
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(12.dp))
                    .background(OceanGlowPrimary.copy(alpha = 0.24f))
                    .border(0.9.dp, OceanGlowCyan.copy(alpha = 0.48f), RoundedCornerShape(12.dp))
                    .padding(horizontal = 10.dp, vertical = 4.dp)
            ) {
                Text(
                    text = "${filteredApps.size}",
                    color = OceanGlowCyan,
                    fontWeight = FontWeight.Bold,
                    fontSize = 12.sp
                )
            }
        }

        // Card Kính Lỏng: Fix Thông Báo HyperOS
        Box(modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) {
            LiquidSurface(hazeState = hazeState, cornerRadius = 22.dp, contentPadding = PaddingValues(14.dp)) {
                val gmsConnected = pushHealth?.gmsConnection == NotificationFixEngine.PushConnectionState.CONNECTED
                val statusColor = when {
                    gmsConnected -> AppleGreen
                    isCoreGmsFixEnabled -> OceanGlowCyan
                    else -> AppleOrange
                }
                val statusLabel = when (pushHealth?.gmsConnection) {
                    NotificationFixEngine.PushConnectionState.CONNECTED -> "Google Push: Đang kết nối"
                    NotificationFixEngine.PushConnectionState.DISCONNECTED -> "Google Push: Mất kết nối"
                    NotificationFixEngine.PushConnectionState.NEEDS_SHIZUKU -> "Cần Shizuku để áp dụng nhanh"
                    else -> if (isCoreGmsFixEnabled) "Core GMS Fix: Đang bật" else "Chạm để mở bộ công cụ Fix"
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { isFixCardExpanded = !isFixCardExpanded },
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .size(9.dp)
                            .clip(CircleShape)
                            .background(statusColor)
                    )
                    Spacer(modifier = Modifier.width(10.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Fix Thông Báo HyperOS",
                            style = Typography.titleSmall.copy(fontWeight = FontWeight.SemiBold, color = TextPrimary, fontSize = 14.sp)
                        )
                        Text(
                            text = "$statusLabel • ${fixedNotifPackages.size} app đang fix",
                            style = Typography.bodySmall.copy(color = TextSecondary, fontSize = 11.sp),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Icon(
                        imageVector = if (isFixCardExpanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                        contentDescription = null,
                        tint = OceanGlowCyan,
                        modifier = Modifier.size(20.dp)
                    )
                }

                AnimatedVisibility(
                    visible = isFixCardExpanded,
                    enter = LiquidSprings.expandEnter,
                    exit = LiquidSprings.expandExit
                ) {
                    Column(modifier = Modifier.padding(top = 10.dp)) {
                        HorizontalDivider(color = GlassBorderSubtle)
                        Spacer(modifier = Modifier.height(6.dp))

                        LiquidSettingRow(
                            title = "Core GMS Fix (Greezer / Millet)",
                            subtitle = "Ngăn HyperOS đóng băng Google Push. Tắt để hoàn tác về mặc định.",
                            checked = isCoreGmsFixEnabled,
                            onCheckedChange = { enable ->
                                scope.launch {
                                    isRunningBatchFix = true
                                    val res = withContext(Dispatchers.IO) {
                                        if (enable) NotificationFixEngine.applyCoreGmsFixDetailed(context)
                                        else NotificationFixEngine.revertCoreGmsFixDetailed(context)
                                    }
                                    if (res.ok) {
                                        prefs.setNotifFixCoreGmsEnabled(enable)
                                        pushHealth = withContext(Dispatchers.IO) {
                                            NotificationFixEngine.checkPushHealth(context)
                                        }
                                        Toast.makeText(
                                            context,
                                            if (enable) "Đã bật Core GMS Fix" else "Đã tắt & hoàn tác Core GMS Fix",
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
                                    isRunningBatchFix = false
                                }
                            }
                        )

                        HorizontalDivider(color = GlassBorderSubtle, modifier = Modifier.padding(vertical = 4.dp))

                        LiquidSettingRow(
                            title = "Giữ nhịp Push (GCM Heartbeat · PRO)",
                            subtitle = "Mặc định tắt. Bật để gửi nhịp tim nhẹ mỗi 5 phút giữ kết nối thông báo.",
                            checked = hasPro && isHeartbeatEnabled,
                            onCheckedChange = { enable ->
                                if (!com.ltm.dynamichyper.billing.LicenseManager.hasAccess(
                                        com.ltm.dynamichyper.billing.ProFeature.NOTIFICATION_FIXER_ALL_APPS
                                    )
                                ) {
                                    showPaywall = true
                                    return@LiquidSettingRow
                                }
                                scope.launch {
                                    prefs.setNotifFixHeartbeatEnabled(enable)
                                    if (enable) {
                                        withContext(Dispatchers.IO) { NotificationFixEngine.sendPushHeartbeat(context) }
                                    }
                                    Toast.makeText(
                                        context,
                                        if (enable) "Đã bật giữ nhịp Push (5 phút/lần)" else "Đã tắt giữ nhịp Push",
                                        Toast.LENGTH_SHORT
                                    ).show()
                                }
                            }
                        )

                        Spacer(modifier = Modifier.height(10.dp))

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            LiquidActionPill(
                                text = "Chọn App Chat",
                                icon = Icons.AutoMirrored.Filled.Chat,
                                active = false,
                                accentColor = OceanGlowCyan,
                                modifier = Modifier.weight(1f),
                                onClick = {
                                    scope.launch {
                                        val allChatApps = withContext(Dispatchers.IO) {
                                            NotificationFixEngine.getInstalledMessagingApps(context)
                                        }
                                        val chatApps = allChatApps.filter {
                                            com.ltm.dynamichyper.billing.LicenseManager.canFixNotificationFor(it)
                                        }
                                        val lockedCount = allChatApps.size - chatApps.size
                                        if (chatApps.isEmpty()) {
                                            if (lockedCount > 0) {
                                                showPaywall = true
                                            } else {
                                                Toast.makeText(context, "Không tìm thấy app nhắn tin phổ biến", Toast.LENGTH_SHORT).show()
                                            }
                                        } else {
                                            prefs.addNotifFixPackages(chatApps)
                                            if (ShizukuEngine.hasShizukuPermission()) {
                                                isRunningBatchFix = true
                                                val res = withContext(Dispatchers.IO) {
                                                    NotificationFixEngine.applyBatch(context, chatApps, includeCoreGms = true)
                                                }
                                                prefs.setNotifFixCoreGmsEnabled(res.coreGmsOk)
                                                prefs.setNotifFixLastApplied(System.currentTimeMillis())
                                                pushHealth = withContext(Dispatchers.IO) { NotificationFixEngine.checkPushHealth(context) }
                                                isRunningBatchFix = false
                                                val extra = if (lockedCount > 0) " (Nâng PRO để fix thêm $lockedCount app)" else ""
                                                Toast.makeText(context, "Đã fix nhanh ${res.successCount}/${res.totalCount} app chat$extra", Toast.LENGTH_LONG).show()
                                            } else {
                                                Toast.makeText(context, "Đã chọn ${chatApps.size} app chat. Bật Shizuku rồi bấm Fix Tất Cả.", Toast.LENGTH_LONG).show()
                                            }
                                        }
                                    }
                                }
                            )

                            LiquidActionPill(
                                text = if (isRunningBatchFix) "Đang xử lý..." else "Fix Tất Cả",
                                icon = Icons.Default.Bolt,
                                active = true,
                                accentColor = OceanGlowPrimary,
                                modifier = Modifier.weight(1f),
                                onClick = {
                                    if (isRunningBatchFix) return@LiquidActionPill
                                    scope.launch {
                                        val allowedPkgs = fixedNotifPackages.filter {
                                            com.ltm.dynamichyper.billing.LicenseManager.canFixNotificationFor(it)
                                        }.toSet()
                                        val lockedCount = fixedNotifPackages.size - allowedPkgs.size
                                        if (fixedNotifPackages.isNotEmpty() && allowedPkgs.isEmpty()) {
                                            showPaywall = true
                                            return@launch
                                        }
                                        isRunningBatchFix = true
                                        val res = withContext(Dispatchers.IO) {
                                            NotificationFixEngine.applyBatch(context, allowedPkgs, includeCoreGms = true)
                                        }
                                        if (res.shizukuAvailable) {
                                            prefs.setNotifFixCoreGmsEnabled(res.coreGmsOk)
                                            prefs.setNotifFixLastApplied(System.currentTimeMillis())
                                            pushHealth = withContext(Dispatchers.IO) { NotificationFixEngine.checkPushHealth(context) }
                                            val extra = if (lockedCount > 0) " (Bỏ qua $lockedCount app PRO)" else ""
                                            Toast.makeText(context, "Đã áp dụng Core GMS + ${res.successCount}/${res.totalCount} app$extra", Toast.LENGTH_SHORT).show()
                                        } else {
                                            NotificationFixEngine.openMiuiAutoStartSettings(context)
                                            Toast.makeText(context, "Chưa bật Shizuku — đã mở Tự khởi chạy HyperOS", Toast.LENGTH_LONG).show()
                                        }
                                        isRunningBatchFix = false
                                    }
                                }
                            )
                        }

                        Spacer(modifier = Modifier.height(8.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            LiquidActionPill(
                                text = "Tự khởi chạy",
                                icon = Icons.Default.RocketLaunch,
                                active = false,
                                accentColor = OceanGlowCyan,
                                modifier = Modifier.weight(1f),
                                onClick = { NotificationFixEngine.openMiuiAutoStartSettings(context) }
                            )
                            LiquidActionPill(
                                text = "Cài đặt Pin",
                                icon = Icons.Default.BatteryChargingFull,
                                active = false,
                                accentColor = AppleGreen,
                                modifier = Modifier.weight(1f),
                                onClick = { NotificationFixEngine.openMiuiPowerSettings(context) }
                            )
                        }

                        if (fixedNotifPackages.isNotEmpty() || isCoreGmsFixEnabled) {
                            Spacer(modifier = Modifier.height(8.dp))
                            LiquidActionPill(
                                text = "Hoàn tác mặc định",
                                icon = Icons.Default.Restore,
                                active = false,
                                accentColor = AppleOrange,
                                modifier = Modifier.fillMaxWidth(),
                                onClick = {
                                    if (isRunningBatchFix) return@LiquidActionPill
                                    scope.launch {
                                        isRunningBatchFix = true
                                        val res = withContext(Dispatchers.IO) {
                                            NotificationFixEngine.revertAll(context, fixedNotifPackages, revertCoreGms = true)
                                        }
                                        prefs.clearNotifFixPackages()
                                        prefs.setNotifFixCoreGmsEnabled(false)
                                        prefs.setNotifFixHeartbeatEnabled(false)
                                        pushHealth = withContext(Dispatchers.IO) { NotificationFixEngine.checkPushHealth(context) }
                                        isRunningBatchFix = false
                                        Toast.makeText(
                                            context,
                                            if (res.shizukuAvailable) "Đã tắt & hoàn tác toàn bộ về mặc định"
                                            else "Đã xóa danh sách Fix (bật Shizuku để gỡ chính sách hệ thống)",
                                            Toast.LENGTH_LONG
                                        ).show()
                                    }
                                }
                            )
                        }
                    }
                }
            }
        }

        // Thanh tìm kiếm Kính Lỏng
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 6.dp)
                .clip(RoundedCornerShape(18.dp))
                .background(GlassSurfaceDark)
                .border(0.75.dp, GlassBorderSubtle, RoundedCornerShape(18.dp))
                .padding(horizontal = 14.dp, vertical = 10.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Icon(Icons.Default.Search, null, tint = OceanGlowCyan.copy(alpha = 0.85f), modifier = Modifier.size(19.dp))
                Spacer(modifier = Modifier.width(10.dp))
                BasicTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    modifier = Modifier.weight(1f),
                    textStyle = TextStyle(color = TextPrimary, fontSize = 14.sp),
                    singleLine = true,
                    cursorBrush = SolidColor(OceanGlowCyan),
                    decorationBox = { inner ->
                        if (searchQuery.isEmpty()) {
                            Text("Tìm ứng dụng hoặc package...", style = TextStyle(color = TextSecondary.copy(alpha = 0.65f), fontSize = 13.5.sp))
                        }
                        inner()
                    }
                )
                if (searchQuery.isNotEmpty()) {
                    Icon(
                        Icons.Default.Clear,
                        contentDescription = "Xóa",
                        tint = TextSecondary,
                        modifier = Modifier.size(19.dp).clickable { searchQuery = "" }
                    )
                }
            }
        }

        // Thanh lọc 4 mục trượt giọt nước (LiquidSegmentedBar)
        Box(modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) {
            LiquidSegmentedBar(
                items = AppFilterTab.values().toList(),
                selectedItem = selectedTab,
                labelProvider = { tab ->
                    val count = when (tab) {
                        AppFilterTab.ALL -> allApps.size
                        AppFilterTab.USER -> allApps.count { !it.isSystemApp }
                        AppFilterTab.FIXED -> allApps.count { fixedNotifPackages.contains(it.packageName) }
                        AppFilterTab.SYSTEM -> allApps.count { it.isSystemApp }
                    }
                    "${tab.label} ($count)"
                },
                onSelect = { selectedTab = it }
            )
        }

        // Danh sách ứng dụng
        if (isLoading) {
            Box(modifier = Modifier.fillMaxSize().weight(1f), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = OceanGlowCyan)
            }
        } else if (filteredApps.isEmpty()) {
            Box(modifier = Modifier.fillMaxSize().weight(1f), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(Icons.Default.Search, null, tint = TextSecondary.copy(alpha = 0.4f), modifier = Modifier.size(44.dp))
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = if (selectedTab == AppFilterTab.FIXED) "Chưa có ứng dụng nào được Fix" else "Không tìm thấy ứng dụng",
                        style = Typography.bodyMedium.copy(color = TextSecondary)
                    )
                }
            }
        } else {
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxWidth().weight(1f).padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                contentPadding = PaddingValues(top = 6.dp, bottom = 112.dp)
            ) {
                items(items = filteredApps, key = { it.packageName }, contentType = { "app_item" }) { app ->
                    val isAppAllowed = prefs.isPackageAllowed(app.packageName, disabledPackages)
                    val isFloatingDisabled = disabledFloatingPackages.contains(app.packageName)
                    val isNotifFixed = fixedNotifPackages.contains(app.packageName)

                    AppManagementItemCard(
                        app = app,
                        isAppAllowed = isAppAllowed,
                        isNotifFixed = isNotifFixed,
                        isFloatingDisabled = isFloatingDisabled,
                        onToggleAppAllowed = { checked -> scope.launch { prefs.setAppAllowed(app.packageName, checked) } },
                        onToggleNotifFix = {
                            val willFix = !isNotifFixed
                            if (willFix && !com.ltm.dynamichyper.billing.LicenseManager.canFixNotificationFor(app.packageName)) {
                                showPaywall = true
                                return@AppManagementItemCard
                            }
                            scope.launch {
                                if (ShizukuEngine.hasShizukuPermission()) {
                                    val ok = withContext(Dispatchers.IO) {
                                        if (willFix) NotificationFixEngine.applyForPackage(context, app.packageName)
                                        else NotificationFixEngine.revertForPackage(context, app.packageName)
                                    }
                                    if (ok) {
                                        prefs.setAppNotifFixed(app.packageName, willFix)
                                        Toast.makeText(
                                            context,
                                            if (willFix) "Đã Fix thông báo tức thì cho ${app.name}"
                                            else "Đã hoàn tác ${app.name} về mặc định",
                                            Toast.LENGTH_SHORT
                                        ).show()
                                    }
                                } else {
                                    prefs.setAppNotifFixed(app.packageName, willFix)
                                    NotificationFixEngine.openAppDetailsSettings(context, app.packageName)
                                    Toast.makeText(context, "Chưa bật Shizuku — mở cài đặt ${app.name}", Toast.LENGTH_LONG).show()
                                }
                            }
                        },
                        onToggleFloatingNotification = {
                            if (pendingFloatingPackages.contains(app.packageName)) return@AppManagementItemCard
                            val willDisable = !isFloatingDisabled
                            pendingFloatingPackages = pendingFloatingPackages + app.packageName
                            scope.launch {
                                try {
                                    val success = withContext(Dispatchers.IO) {
                                        PermissionHelper.setMiuiFloatingNotificationEnabledVerified(app.packageName, !willDisable)
                                    }
                                    if (success) {
                                        prefs.setAppFloatingDisabled(app.packageName, willDisable)
                                        Toast.makeText(context, "Đã ${if (willDisable) "tắt" else "bật lại"} nổi gốc của ${app.name}", Toast.LENGTH_SHORT).show()
                                    } else {
                                        PermissionHelper.openFloatingNotificationSettings(context, app.packageName)
                                        Toast.makeText(context, "Chưa bật Shizuku — hãy tự tắt 'Thông báo nổi' trong Cài đặt vừa mở", Toast.LENGTH_LONG).show()
                                    }
                                } finally {
                                    pendingFloatingPackages = pendingFloatingPackages - app.packageName
                                }
                            }
                        }
                    )
                }
            }
        }
    }
}

data class ManagedAppItem(
    val packageName: String,
    val name: String,
    val isSystemApp: Boolean
)

enum class AppFilterTab(val label: String) {
    ALL("Tất cả"),
    USER("Đã cài"),
    FIXED("Đã Fix"),
    SYSTEM("Hệ thống")
}

@Composable
fun AppManagementItemCard(
    app: ManagedAppItem,
    isAppAllowed: Boolean,
    isNotifFixed: Boolean,
    isFloatingDisabled: Boolean,
    onToggleAppAllowed: (Boolean) -> Unit,
    onToggleNotifFix: () -> Unit,
    onToggleFloatingNotification: () -> Unit
) {
    val context = LocalContext.current
    val pm = context.packageManager

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(22.dp))
            .background(Brush.verticalGradient(listOf(GlassFillTop.copy(alpha = 0.16f), GlassFillBottom)))
            .border(0.75.dp, GlassBorderSubtle, RoundedCornerShape(22.dp))
            .padding(13.dp)
    ) {
        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            AppIconRenderer(
                packageName = app.packageName,
                pm = pm,
                modifier = Modifier.size(40.dp).clip(RoundedCornerShape(11.dp))
            )
            Spacer(modifier = Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    Text(
                        text = app.name,
                        style = Typography.titleMedium.copy(fontWeight = FontWeight.SemiBold, fontSize = 14.5.sp, color = TextPrimary),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    if (app.isSystemApp) {
                        Spacer(modifier = Modifier.width(6.dp))
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(5.dp))
                                .background(Color.White.copy(alpha = 0.08f))
                                .padding(horizontal = 5.dp, vertical = 2.dp)
                        ) {
                            Text("Hệ thống", color = TextSecondary, fontSize = 9.sp, maxLines = 1, softWrap = false)
                        }
                    }
                }
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = app.packageName,
                    style = Typography.bodyMedium.copy(fontSize = 11.sp, color = TextSecondary.copy(alpha = 0.65f)),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Spacer(modifier = Modifier.width(10.dp))
            LiquidDropSwitch(checked = isAppAllowed, onCheckedChange = onToggleAppAllowed)
        }

        Spacer(modifier = Modifier.height(10.dp))

        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            LiquidActionPill(
                text = if (isNotifFixed) "Đã Fix Trễ" else "Fix Trễ",
                icon = if (isNotifFixed) Icons.Default.CheckCircle else Icons.Default.Bolt,
                active = isNotifFixed,
                accentColor = if (isNotifFixed) AppleGreen else OceanGlowCyan,
                onClick = onToggleNotifFix,
                modifier = Modifier.weight(1f)
            )
            LiquidActionPill(
                text = if (isFloatingDisabled) "Đã Chặn Nổi" else "Tắt Nổi Gốc",
                icon = if (isFloatingDisabled) Icons.Default.NotificationsOff else Icons.Default.NotificationsActive,
                active = isFloatingDisabled,
                accentColor = if (isFloatingDisabled) OceanGlowPrimary else TextSecondary,
                onClick = onToggleFloatingNotification,
                modifier = Modifier.weight(1f)
            )
        }
    }
}

private object AppIconCache {
    val lru = android.util.LruCache<String, ImageBitmap>(180)
}

@Composable
fun AppIconRenderer(
    packageName: String,
    pm: PackageManager,
    modifier: Modifier = Modifier
) {
    var iconBitmap by remember(packageName) { mutableStateOf(AppIconCache.lru.get(packageName)) }

    LaunchedEffect(packageName) {
        if (iconBitmap != null) return@LaunchedEffect
        withContext(Dispatchers.IO) {
            try {
                val drawable = pm.getApplicationIcon(packageName)
                val bmp = drawable.toBitmap(width = 84, height = 84, config = Bitmap.Config.ARGB_8888)
                val imgBmp = bmp.asImageBitmap()
                AppIconCache.lru.put(packageName, imgBmp)
                withContext(Dispatchers.Main) { iconBitmap = imgBmp }
            } catch (_: Exception) {}
        }
    }

    if (iconBitmap != null) {
        Image(bitmap = iconBitmap!!, contentDescription = null, modifier = modifier)
    } else {
        Box(modifier = modifier.background(Color.White.copy(alpha = 0.08f)), contentAlignment = Alignment.Center) {
            Icon(Icons.Default.Android, null, tint = Color.White.copy(alpha = 0.4f), modifier = Modifier.size(22.dp))
        }
    }
}
