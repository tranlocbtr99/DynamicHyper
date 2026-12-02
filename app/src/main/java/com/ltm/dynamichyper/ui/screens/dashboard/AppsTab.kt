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
import com.ltm.dynamichyper.ui.components.*
import com.ltm.dynamichyper.ui.theme.*
import dev.chrisbanes.haze.HazeState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// =================================================================================
// 3. TRANG QUẢN LÝ ỨNG DỤNG & FIX THÔNG BÁO HYPEROS (APPS TAB)
// =================================================================================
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

    var searchQuery by remember { mutableStateOf("") }
    var selectedTab by remember { mutableStateOf(AppFilterTab.ALL) }
    var allApps by remember { mutableStateOf<List<ManagedAppItem>>(emptyList()) }
    var isLoading by remember { mutableStateOf(true) }

    var isFixCardExpanded by remember { mutableStateOf(false) }
    var isRunningBatchFix by remember { mutableStateOf(false) }
    var pushHealth by remember { mutableStateOf<NotificationFixEngine.PushHealthReport?>(null) }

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
        // Header tối giản tông Xanh Biển
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .background(OceanGlowPrimary.copy(alpha = 0.22f))
                    .border(0.75.dp, OceanGlowCyan.copy(alpha = 0.45f), CircleShape),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Default.Apps,
                    contentDescription = null,
                    tint = OceanGlowCyan,
                    modifier = Modifier.size(21.dp)
                )
            }
            Spacer(modifier = Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Ứng Dụng & Fix Trễ",
                    style = Typography.titleLarge.copy(fontWeight = FontWeight.Bold, fontSize = 20.sp, color = TextPrimary)
                )
                Text(
                    text = "Đảo thông báo • Fix trễ HyperOS • Chặn nổi gốc",
                    style = Typography.bodyMedium.copy(fontSize = 11.5.sp, color = TextSecondary)
                )
            }
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(12.dp))
                    .background(OceanGlowPrimary.copy(alpha = 0.18f))
                    .border(0.6.dp, OceanGlowCyan.copy(alpha = 0.35f), RoundedCornerShape(12.dp))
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

        // Card Kính Lỏng: Fix Thông Báo HyperOS (thu gọn / mở rộng mượt mà, hoàn tác đầy đủ)
        Box(modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) {
            LiquidGlassCard(hazeState = hazeState, cornerRadius = 22.dp) {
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
                    else -> if (isCoreGmsFixEnabled) "Core GMS Fix: Đang bật" else "Fix Thông Báo HyperOS"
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
                            style = Typography.titleSmall.copy(
                                fontWeight = FontWeight.SemiBold,
                                color = TextPrimary,
                                fontSize = 14.sp
                            )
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

                AnimatedVisibility(visible = isFixCardExpanded) {
                    Column(modifier = Modifier.padding(top = 12.dp)) {
                        HorizontalDivider(color = GlassBorderSubtle)
                        Spacer(modifier = Modifier.height(10.dp))

                        // 1. Công tắc Core GMS Fix (có thể tắt & hoàn tác thật sự)
                        GlassSettingItem(
                            title = "Core GMS Fix (Greezer / Millet)",
                            subtitle = "Ngăn HyperOS đóng băng dịch vụ Google Push. Tắt để hoàn tác về mặc định.",
                            checked = isCoreGmsFixEnabled,
                            onCheckedChange = { enable ->
                                scope.launch {
                                    isRunningBatchFix = true
                                    val ok = withContext(Dispatchers.IO) {
                                        if (enable) NotificationFixEngine.applyCoreGmsFix(context)
                                        else NotificationFixEngine.revertCoreGmsFix(context)
                                    }
                                    if (ok) {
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
                                        Toast.makeText(context, "Vui lòng bật Shizuku để thực hiện", Toast.LENGTH_SHORT).show()
                                    }
                                    isRunningBatchFix = false
                                }
                            }
                        )

                        HorizontalDivider(color = GlassBorderSubtle, modifier = Modifier.padding(vertical = 4.dp))

                        // 2. Công tắc GCM Heartbeat (Mặc định TẮT — người dùng tự bật)
                        GlassSettingItem(
                            title = "Giữ nhịp Push (GCM Heartbeat)",
                            subtitle = "Mặc định tắt. Bật để gửi nhịp tim nhẹ mỗi 5 phút giữ kết nối thông báo.",
                            checked = isHeartbeatEnabled,
                            onCheckedChange = { enable ->
                                scope.launch {
                                    prefs.setNotifFixHeartbeatEnabled(enable)
                                    if (enable) {
                                        withContext(Dispatchers.IO) {
                                            NotificationFixEngine.sendPushHeartbeat(context)
                                        }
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

                        // Hàng nút thao tác nhanh Kính Lỏng
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            GlassActionPill(
                                text = "Chọn App Chat",
                                icon = Icons.Default.Chat,
                                active = false,
                                accentColor = OceanGlowCyan,
                                modifier = Modifier.weight(1f),
                                onClick = {
                                    scope.launch {
                                        val chatApps = withContext(Dispatchers.IO) {
                                            NotificationFixEngine.getInstalledMessagingApps(context)
                                        }
                                        if (chatApps.isEmpty()) {
                                            Toast.makeText(context, "Không tìm thấy app nhắn tin phổ biến", Toast.LENGTH_SHORT).show()
                                        } else {
                                            prefs.addNotifFixPackages(chatApps)
                                            if (ShizukuEngine.hasShizukuPermission()) {
                                                isRunningBatchFix = true
                                                val res = withContext(Dispatchers.IO) {
                                                    NotificationFixEngine.applyBatch(context, chatApps, includeCoreGms = true)
                                                }
                                                prefs.setNotifFixCoreGmsEnabled(res.coreGmsOk)
                                                prefs.setNotifFixLastApplied(System.currentTimeMillis())
                                                pushHealth = withContext(Dispatchers.IO) {
                                                    NotificationFixEngine.checkPushHealth(context)
                                                }
                                                isRunningBatchFix = false
                                                Toast.makeText(
                                                    context,
                                                    "Đã fix nhanh ${res.successCount}/${res.totalCount} app nhắn tin",
                                                    Toast.LENGTH_SHORT
                                                ).show()
                                            } else {
                                                Toast.makeText(
                                                    context,
                                                    "Đã chọn ${chatApps.size} app nhắn tin. Bật Shizuku rồi bấm Fix Tất Cả.",
                                                    Toast.LENGTH_LONG
                                                ).show()
                                            }
                                        }
                                    }
                                }
                            )

                            GlassActionPill(
                                text = if (isRunningBatchFix) "Đang xử lý..." else "Fix Tất Cả",
                                icon = Icons.Default.Bolt,
                                active = true,
                                accentColor = OceanGlowPrimary,
                                modifier = Modifier.weight(1f),
                                onClick = {
                                    if (isRunningBatchFix) return@GlassActionPill
                                    scope.launch {
                                        isRunningBatchFix = true
                                        val res = withContext(Dispatchers.IO) {
                                            NotificationFixEngine.applyBatch(
                                                context,
                                                fixedNotifPackages,
                                                includeCoreGms = true
                                            )
                                        }
                                        if (res.shizukuAvailable) {
                                            prefs.setNotifFixCoreGmsEnabled(res.coreGmsOk)
                                            prefs.setNotifFixLastApplied(System.currentTimeMillis())
                                            pushHealth = withContext(Dispatchers.IO) {
                                                NotificationFixEngine.checkPushHealth(context)
                                            }
                                            Toast.makeText(
                                                context,
                                                "Đã áp dụng Core GMS + ${res.successCount}/${res.totalCount} app",
                                                Toast.LENGTH_SHORT
                                            ).show()
                                        } else {
                                            NotificationFixEngine.openMiuiAutoStartSettings(context)
                                            Toast.makeText(
                                                context,
                                                "Chưa bật Shizuku — đã mở Tự khởi chạy HyperOS",
                                                Toast.LENGTH_LONG
                                            ).show()
                                        }
                                        isRunningBatchFix = false
                                    }
                                }
                            )
                        }

                        // Nút Hoàn Tác Tất Cả khi người dùng muốn tắt toàn bộ Fix
                        if (fixedNotifPackages.isNotEmpty() || isCoreGmsFixEnabled) {
                            Spacer(modifier = Modifier.height(8.dp))
                            GlassActionPill(
                                text = "Tắt & Hoàn Tác Tất Cả Về Mặc Định",
                                icon = Icons.Default.Restore,
                                active = false,
                                accentColor = AppleOrange,
                                modifier = Modifier.fillMaxWidth(),
                                onClick = {
                                    if (isRunningBatchFix) return@GlassActionPill
                                    scope.launch {
                                        isRunningBatchFix = true
                                        val res = withContext(Dispatchers.IO) {
                                            NotificationFixEngine.revertAll(
                                                context,
                                                fixedNotifPackages,
                                                revertCoreGms = true
                                            )
                                        }
                                        prefs.clearNotifFixPackages()
                                        prefs.setNotifFixCoreGmsEnabled(false)
                                        prefs.setNotifFixHeartbeatEnabled(false)
                                        pushHealth = withContext(Dispatchers.IO) {
                                            NotificationFixEngine.checkPushHealth(context)
                                        }
                                        isRunningBatchFix = false
                                        Toast.makeText(
                                            context,
                                            if (res.shizukuAvailable) "Đã tắt & hoàn tác toàn bộ về tiết kiệm pin mặc định"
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

        // Thanh tìm kiếm Liquid Glass
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 6.dp)
                .clip(RoundedCornerShape(18.dp))
                .background(GlassSurfaceDark)
                .border(0.75.dp, GlassBorderSubtle, RoundedCornerShape(18.dp))
                .padding(horizontal = 14.dp, vertical = 10.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(
                    imageVector = Icons.Default.Search,
                    contentDescription = null,
                    tint = OceanGlowCyan.copy(alpha = 0.8f),
                    modifier = Modifier.size(19.dp)
                )
                Spacer(modifier = Modifier.width(10.dp))
                BasicTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    modifier = Modifier.weight(1f),
                    textStyle = TextStyle(color = TextPrimary, fontSize = 14.sp),
                    singleLine = true,
                    cursorBrush = SolidColor(OceanGlowCyan),
                    decorationBox = { innerTextField ->
                        if (searchQuery.isEmpty()) {
                            Text(
                                text = "Tìm ứng dụng hoặc package...",
                                style = TextStyle(color = TextSecondary.copy(alpha = 0.65f), fontSize = 13.5.sp)
                            )
                        }
                        innerTextField()
                    }
                )
                if (searchQuery.isNotEmpty()) {
                    Icon(
                        imageVector = Icons.Default.Clear,
                        contentDescription = "Xóa",
                        tint = TextSecondary,
                        modifier = Modifier
                            .size(19.dp)
                            .clickable { searchQuery = "" }
                    )
                }
            }
        }

        // 4 Chip Lọc Kính Lỏng (Tất cả • Đã cài • Đã Fix • Hệ thống)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            AppFilterTab.values().forEach { tab ->
                val isSelected = selectedTab == tab
                val tabCount = when (tab) {
                    AppFilterTab.ALL -> allApps.size
                    AppFilterTab.USER -> allApps.count { !it.isSystemApp }
                    AppFilterTab.FIXED -> allApps.count { fixedNotifPackages.contains(it.packageName) }
                    AppFilterTab.SYSTEM -> allApps.count { it.isSystemApp }
                }

                Box(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(14.dp))
                        .background(
                            if (isSelected) {
                                Brush.horizontalGradient(
                                    listOf(OceanGlowPrimary.copy(alpha = 0.55f), OceanGlowCyan.copy(alpha = 0.35f))
                                )
                            } else {
                                Brush.horizontalGradient(
                                    listOf(Color.White.copy(alpha = 0.05f), Color.White.copy(alpha = 0.05f))
                                )
                            }
                        )
                        .border(
                            0.75.dp,
                            if (isSelected) OceanGlowCyan.copy(alpha = 0.65f) else GlassBorderSubtle,
                            RoundedCornerShape(14.dp)
                        )
                        .liquidBubbleBounce(onClick = { selectedTab = tab }, scaleDown = 0.93f)
                        .padding(vertical = 8.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "${tab.label} ($tabCount)",
                        fontSize = 10.5.sp,
                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                        color = if (isSelected) Color.White else TextSecondary,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }

        // Danh sách ứng dụng
        if (isLoading) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .weight(1f),
                contentAlignment = Alignment.Center
            ) {
                CircularProgressIndicator(color = OceanGlowCyan)
            }
        } else if (filteredApps.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .weight(1f),
                contentAlignment = Alignment.Center
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(
                        imageVector = Icons.Default.Search,
                        contentDescription = null,
                        tint = TextSecondary.copy(alpha = 0.4f),
                        modifier = Modifier.size(44.dp)
                    )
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
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                contentPadding = PaddingValues(top = 6.dp, bottom = 108.dp)
            ) {
                items(
                    items = filteredApps,
                    key = { it.packageName }
                ) { app ->
                    val isAppAllowed = prefs.isPackageAllowed(app.packageName, disabledPackages)
                    val isFloatingDisabled = disabledFloatingPackages.contains(app.packageName)
                    val isNotifFixed = fixedNotifPackages.contains(app.packageName)

                    AppManagementItemCard(
                        app = app,
                        isAppAllowed = isAppAllowed,
                        isNotifFixed = isNotifFixed,
                        isFloatingDisabled = isFloatingDisabled,
                        onToggleAppAllowed = { checked ->
                            scope.launch {
                                prefs.setAppAllowed(app.packageName, checked)
                            }
                        },
                        onToggleNotifFix = {
                            val willFix = !isNotifFixed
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
                                            else "Đã hoàn tác ${app.name} về tiết kiệm pin mặc định",
                                            Toast.LENGTH_SHORT
                                        ).show()
                                    } else {
                                        Toast.makeText(context, "Không thể áp dụng cho ${app.name}", Toast.LENGTH_SHORT).show()
                                    }
                                } else {
                                    prefs.setAppNotifFixed(app.packageName, willFix)
                                    NotificationFixEngine.openAppDetailsSettings(context, app.packageName)
                                    Toast.makeText(
                                        context,
                                        "Chưa bật Shizuku — mở cài đặt ${app.name} để chỉnh Pin/Tự khởi chạy",
                                        Toast.LENGTH_LONG
                                    ).show()
                                }
                            }
                        },
                        onToggleFloatingNotification = {
                            val willDisable = !isFloatingDisabled
                            scope.launch {
                                val success = withContext(Dispatchers.IO) {
                                    PermissionHelper.setMiuiFloatingNotificationEnabled(app.packageName, !willDisable)
                                }
                                if (success) {
                                    prefs.setAppFloatingDisabled(app.packageName, willDisable)
                                    Toast.makeText(
                                        context,
                                        "Đã ${if (willDisable) "tắt" else "bật lại"} thông báo nổi của ${app.name}",
                                        Toast.LENGTH_SHORT
                                    ).show()
                                } else {
                                    PermissionHelper.openAppNotificationSettings(context, app.packageName)
                                    Toast.makeText(
                                        context,
                                        "Mở cài đặt: hãy ${if (willDisable) "tắt" else "bật"} 'Thông báo nổi' cho ${app.name}",
                                        Toast.LENGTH_LONG
                                    ).show()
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
            .clip(RoundedCornerShape(20.dp))
            .background(
                Brush.verticalGradient(
                    listOf(GlassFillTop.copy(alpha = 0.14f), GlassFillBottom)
                )
            )
            .border(0.75.dp, GlassBorderSubtle, RoundedCornerShape(20.dp))
            .padding(13.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            AppIconRenderer(
                packageName = app.packageName,
                pm = pm,
                modifier = Modifier
                    .size(40.dp)
                    .clip(RoundedCornerShape(11.dp))
            )

            Spacer(modifier = Modifier.width(12.dp))

            Column(modifier = Modifier.weight(1f)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = app.name,
                        style = Typography.titleMedium.copy(
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 14.5.sp,
                            color = TextPrimary
                        ),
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
                            Text(
                                text = "Hệ thống",
                                color = TextSecondary,
                                fontSize = 9.sp,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                                softWrap = false
                            )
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

            // Switch Bật/Tắt Đảo cho ứng dụng
            CupertinoSwitch(
                checked = isAppAllowed,
                onCheckedChange = onToggleAppAllowed
            )
        }

        Spacer(modifier = Modifier.height(10.dp))

        // 2 Viên thuốc thao tác Kính Lỏng gọn gàng (Bật/Tắt & Hoàn tác tức thì)
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            GlassActionPill(
                text = if (isNotifFixed) "Đã Fix Trễ" else "Fix Trễ",
                icon = if (isNotifFixed) Icons.Default.CheckCircle else Icons.Default.Bolt,
                active = isNotifFixed,
                accentColor = if (isNotifFixed) AppleGreen else OceanGlowCyan,
                onClick = onToggleNotifFix,
                modifier = Modifier.weight(1f)
            )

            GlassActionPill(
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

/**
 * Tải icon bất đồng bộ mượt mà
 */
@Composable
fun AppIconRenderer(
    packageName: String,
    pm: PackageManager,
    modifier: Modifier = Modifier
) {
    var iconBitmap by remember(packageName) { mutableStateOf<ImageBitmap?>(null) }

    LaunchedEffect(packageName) {
        withContext(Dispatchers.IO) {
            try {
                val drawable = pm.getApplicationIcon(packageName)
                val bmp = drawable.toBitmap(width = 84, height = 84, config = Bitmap.Config.ARGB_8888)
                val imgBmp = bmp.asImageBitmap()
                withContext(Dispatchers.Main) {
                    iconBitmap = imgBmp
                }
            } catch (_: Exception) {}
        }
    }

    if (iconBitmap != null) {
        Image(
            bitmap = iconBitmap!!,
            contentDescription = null,
            modifier = modifier
        )
    } else {
        Box(
            modifier = modifier.background(Color.White.copy(alpha = 0.08f)),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = Icons.Default.Android,
                contentDescription = null,
                tint = Color.White.copy(alpha = 0.4f),
                modifier = Modifier.size(22.dp)
            )
        }
    }
}
