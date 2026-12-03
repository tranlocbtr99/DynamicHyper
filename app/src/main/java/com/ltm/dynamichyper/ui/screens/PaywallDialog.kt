package com.ltm.dynamichyper.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Environment
import android.provider.MediaStore
import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.ltm.dynamichyper.billing.*
import com.ltm.dynamichyper.ui.liquid.LiquidActionPill
import com.ltm.dynamichyper.ui.theme.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.net.URL
import java.text.NumberFormat
import java.util.Locale

private enum class PaywallStep { PLANS, QR_PAYMENT, SUCCESS }

@Composable
fun PaywallDialog(
    highlightedFeature: ProFeature? = null,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val licenseState by LicenseManager.state.collectAsState()

    var step by remember { mutableStateOf(PaywallStep.PLANS) }
    var plans by remember { mutableStateOf(PlansResponse.defaultPlans()) }
    var trialDays by remember { mutableIntStateOf(3) }
    var selectedPlanCode by remember { mutableStateOf("LIFETIME") }

    var isLoading by remember { mutableStateOf(false) }
    var errorMsg by remember { mutableStateOf<String?>(null) }

    var manualKeyInput by remember { mutableStateOf("") }
    var showKeyInput by remember { mutableStateOf(false) }

    var activeOrder by remember { mutableStateOf<OrderInfo?>(null) }
    var qrBitmap by remember { mutableStateOf<Bitmap?>(null) }
    var qrLoadFailed by remember { mutableStateOf(false) }
    var qrRetryToken by remember { mutableIntStateOf(0) }
    var remainingSec by remember { mutableIntStateOf(900) }
    var activatedState by remember { mutableStateOf<LicenseState?>(null) }

    LaunchedEffect(Unit) {
        BillingApiClient.fetchPlans().onSuccess { resp ->
            if (resp.plans.isNotEmpty()) plans = resp.plans
            trialDays = resp.trialDays
        }
    }

    // Tải ảnh QR PNG mỗi khi tạo đơn mới hoặc bấm thử lại
    LaunchedEffect(step, activeOrder?.orderCode, qrRetryToken) {
        val order = activeOrder ?: return@LaunchedEffect
        if (step != PaywallStep.QR_PAYMENT) return@LaunchedEffect
        qrBitmap = null
        qrLoadFailed = false
        val loaded = withContext(Dispatchers.IO) {
            try {
                URL(order.qrUrl).openStream().use { BitmapFactory.decodeStream(it) }
            } catch (_: Throwable) {
                null
            }
        }
        qrBitmap = loaded
        qrLoadFailed = (loaded == null)
    }

    // Đồng hồ đếm ngược 1 giây mượt mà (tách riêng khỏi vòng poll mạng)
    LaunchedEffect(step, activeOrder?.orderCode) {
        val order = activeOrder ?: return@LaunchedEffect
        if (step != PaywallStep.QR_PAYMENT) return@LaunchedEffect
        while (step == PaywallStep.QR_PAYMENT) {
            val left = ((order.expiresAt - System.currentTimeMillis()) / 1000L).toInt().coerceAtLeast(0)
            remainingSec = left
            if (left <= 0) {
                errorMsg = "Đơn hàng đã hết hạn 15 phút. Vui lòng tạo lại mã QR."
                step = PaywallStep.PLANS
                break
            }
            delay(1000L)
        }
    }

    // Tự động poll trạng thái thanh toán SePay mỗi 4 giây (kèm deviceHash xác thực)
    LaunchedEffect(step, activeOrder?.orderCode) {
        val order = activeOrder ?: return@LaunchedEffect
        if (step != PaywallStep.QR_PAYMENT) return@LaunchedEffect
        val deviceHash = DeviceIdentity.getDeviceHash(context)
        while (step == PaywallStep.QR_PAYMENT) {
            BillingApiClient.checkOrderStatus(order.orderCode, deviceHash).onSuccess { st ->
                if (st.status == "PAID" && !st.signedToken.isNullOrBlank()) {
                    LicenseManager.applySignedToken(context, st.signedToken)
                        .onSuccess { newState ->
                            activatedState = newState
                            step = PaywallStep.SUCCESS
                        }
                        .onFailure { err ->
                            errorMsg = err.message ?: "Không thể xác thực bản quyền"
                        }
                } else if (st.status == "EXPIRED") {
                    errorMsg = "Đơn hàng đã hết hạn. Vui lòng tạo lại mã QR."
                    step = PaywallStep.PLANS
                }
            }
            delay(4000L)
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.72f))
                .padding(horizontal = 16.dp, vertical = 28.dp),
            contentAlignment = Alignment.Center
        ) {
            val shape = RoundedCornerShape(30.dp)
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(shape)
                    .background(
                        Brush.verticalGradient(
                            listOf(Color(0xFF0A1931), Color(0xFF060F20), Color(0xFF040914))
                        )
                    )
                    .border(
                        1.dp,
                        Brush.verticalGradient(listOf(OceanGlowCyan.copy(alpha = 0.5f), GlassHairlineBottom)),
                        shape
                    )
                    .verticalScroll(rememberScrollState())
                    .padding(20.dp)
            ) {
                // Header
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            modifier = Modifier
                                .size(34.dp)
                                .clip(CircleShape)
                                .background(Brush.linearGradient(listOf(OceanGlowPrimary, OceanGlowCyan))),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(Icons.Default.WorkspacePremium, null, tint = Color.White, modifier = Modifier.size(19.dp))
                        }
                        Spacer(modifier = Modifier.width(10.dp))
                        Column {
                            Text("DynamicHyper PRO", color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                            Text("Thanh toán VietQR · Kích hoạt tự động 3–5s", color = OceanGlowCyan, fontSize = 11.sp)
                        }
                    }
                    IconButton(onClick = onDismiss) {
                        Icon(Icons.Default.Close, contentDescription = "Đóng", tint = Color.White.copy(alpha = 0.8f))
                    }
                }

                if (highlightedFeature != null && step == PaywallStep.PLANS) {
                    Spacer(modifier = Modifier.height(10.dp))
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(16.dp))
                            .background(OceanGlowPrimary.copy(alpha = 0.16f))
                            .border(0.8.dp, OceanGlowCyan.copy(alpha = 0.4f), RoundedCornerShape(16.dp))
                            .padding(12.dp)
                    ) {
                        Column {
                            Text(highlightedFeature.title, color = OceanGlowCyan, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                            Spacer(modifier = Modifier.height(2.dp))
                            Text(highlightedFeature.description, color = TextSecondary, fontSize = 12.sp)
                        }
                    }
                }

                if (!errorMsg.isNullOrBlank()) {
                    Spacer(modifier = Modifier.height(10.dp))
                    Text(
                        text = errorMsg!!,
                        color = Color(0xFFFF8A80),
                        fontSize = 12.sp,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(CoralRed.copy(alpha = 0.18f))
                            .padding(10.dp)
                    )
                }

                Spacer(modifier = Modifier.height(14.dp))

                when (step) {
                    PaywallStep.PLANS -> {
                        // Thẻ hiển thị gói PRO hiện tại + Mã License Key để khách lưu trữ phòng khi đổi máy
                        if (licenseState.isProActive) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(18.dp))
                                    .background(AppleGreen.copy(alpha = 0.14f))
                                    .border(1.dp, AppleGreen.copy(alpha = 0.45f), RoundedCornerShape(18.dp))
                                    .padding(12.dp)
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Icon(Icons.Default.Verified, null, tint = AppleGreen, modifier = Modifier.size(18.dp))
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text(
                                        text = when (licenseState.planType) {
                                            PlanType.LIFETIME -> "Đang dùng: PRO Trọn Đời (Vĩnh viễn)"
                                            else -> "Đang dùng: ${licenseState.planType.displayName} · Còn ${licenseState.remainingDays()} ngày"
                                        },
                                        color = Color.White,
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                                if (!licenseState.licenseKey.isNullOrBlank()) {
                                    Spacer(modifier = Modifier.height(6.dp))
                                    InfoCopyRow("Mã License Key", licenseState.licenseKey!!, licenseState.licenseKey!!, context)
                                }
                            }
                            Spacer(modifier = Modifier.height(12.dp))
                        }

                        // Quyền lợi PRO ngắn gọn
                        val perks = listOf(
                            "Ẩn thẻ Đảo Chờ khỏi thanh thông báo + Nút Thanh công cụ",
                            "Fix trễ thông báo toàn bộ ứng dụng + GCM Heartbeat (Mess & Zalo miễn phí)",
                            "6 Đảo Chờ 120fps Liquid Glass 3.0 (Thời tiết, Pin/W, RAM/ZRAM, CPU/GPU, Mạng/Ping, Đồng hồ)",
                            "Đảo Cuộc Gọi, Quay màn hình, Bluetooth, VPN & Viền Chất Lỏng"
                        )
                        perks.forEach { perk ->
                            Row(
                                modifier = Modifier.padding(vertical = 3.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(Icons.Default.CheckCircle, null, tint = AppleGreen, modifier = Modifier.size(15.dp))
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(perk, color = TextPrimary, fontSize = 12.sp)
                            }
                        }

                        Spacer(modifier = Modifier.height(14.dp))

                        // Nút Dùng thử miễn phí 3 ngày
                        if (!licenseState.isProActive) {
                            LiquidActionPill(
                                text = if (isLoading) "Đang kích hoạt..." else "Dùng thử miễn phí $trialDays ngày (0đ)",
                                icon = Icons.Default.AutoAwesome,
                                active = true,
                                accentColor = AppleGreen,
                                modifier = Modifier.fillMaxWidth(),
                                onClick = {
                                    if (isLoading) return@LiquidActionPill
                                    errorMsg = null
                                    isLoading = true
                                    scope.launch {
                                        val res = LicenseManager.startFreeTrial(context)
                                        isLoading = false
                                        res.onSuccess { st ->
                                            activatedState = st
                                            step = PaywallStep.SUCCESS
                                        }.onFailure { err ->
                                            errorMsg = err.message ?: "Không thể kết nối máy chủ"
                                        }
                                    }
                                }
                            )
                            Spacer(modifier = Modifier.height(14.dp))
                        }

                        // Danh sách 4 gói (5k / 19k / 39k / 69k)
                        plans.forEach { plan ->
                            val selected = selectedPlanCode == plan.code
                            val borderColor = if (selected) OceanGlowCyan else Color.White.copy(alpha = 0.14f)
                            val bgColor = if (selected) OceanGlowPrimary.copy(alpha = 0.22f) else Color.White.copy(alpha = 0.05f)
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 4.dp)
                                    .clip(RoundedCornerShape(18.dp))
                                    .background(bgColor)
                                    .border(if (selected) 1.4.dp else 0.8.dp, borderColor, RoundedCornerShape(18.dp))
                                    .clickable { selectedPlanCode = plan.code }
                                    .padding(horizontal = 14.dp, vertical = 12.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Text(plan.name, color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                                        if (!plan.badge.isNullOrBlank()) {
                                            Spacer(modifier = Modifier.width(8.dp))
                                            Text(
                                                text = plan.badge,
                                                color = Color(0xFF04101F),
                                                fontSize = 10.sp,
                                                fontWeight = FontWeight.Bold,
                                                modifier = Modifier
                                                    .clip(RoundedCornerShape(999.dp))
                                                    .background(OceanGlowCyan)
                                                    .padding(horizontal = 7.dp, vertical = 2.dp)
                                            )
                                        }
                                    }
                                    Spacer(modifier = Modifier.height(2.dp))
                                    Text(plan.subtitle, color = TextSecondary, fontSize = 11.5.sp)
                                }
                                Text(
                                    text = formatVnd(plan.priceVnd),
                                    color = if (selected) OceanGlowCyan else Color.White,
                                    fontSize = 16.sp,
                                    fontWeight = FontWeight.ExtraBold
                                )
                            }
                        }

                        Spacer(modifier = Modifier.height(14.dp))

                        LiquidActionPill(
                            text = if (isLoading) "Đang tạo mã VietQR..." else "Thanh toán VietQR · 1 máy / Key",
                            icon = Icons.Default.QrCode2,
                            active = true,
                            accentColor = OceanGlowPrimary,
                            modifier = Modifier.fillMaxWidth(),
                            onClick = {
                                if (isLoading) return@LiquidActionPill
                                errorMsg = null
                                isLoading = true
                                scope.launch {
                                    val deviceHash = DeviceIdentity.getDeviceHash(context)
                                    val res = BillingApiClient.createOrder(deviceHash, selectedPlanCode)
                                    isLoading = false
                                    res.onSuccess { order ->
                                        if (order.ok && order.orderCode.isNotBlank()) {
                                            activeOrder = order
                                            step = PaywallStep.QR_PAYMENT
                                        } else {
                                            errorMsg = order.error ?: "Không thể tạo đơn VietQR"
                                        }
                                    }.onFailure { err ->
                                        errorMsg = "Lỗi kết nối máy chủ: ${err.message}"
                                    }
                                }
                            }
                        )

                        Spacer(modifier = Modifier.height(10.dp))

                        // Nút Khôi phục 1-chạm (khi gỡ cài lại app lúc đầu chưa bật mạng)
                        if (!licenseState.isProActive) {
                            LiquidActionPill(
                                text = if (isLoading) "Đang kiểm tra bản quyền..." else "Khôi phục gói đã mua trên máy này",
                                icon = Icons.Default.Restore,
                                active = false,
                                accentColor = OceanGlowCyan,
                                modifier = Modifier.fillMaxWidth(),
                                onClick = {
                                    if (isLoading) return@LiquidActionPill
                                    errorMsg = null
                                    isLoading = true
                                    scope.launch {
                                        val res = LicenseManager.restoreLicenseNow(context)
                                        isLoading = false
                                        res.onSuccess { st ->
                                            activatedState = st
                                            step = PaywallStep.SUCCESS
                                        }.onFailure { err ->
                                            errorMsg = err.message ?: "Không thể kết nối máy chủ"
                                        }
                                    }
                                }
                            )
                            Spacer(modifier = Modifier.height(8.dp))
                        }

                        // Nhập License Key (dành cho key tác giả cấp thủ công hoặc khi đổi máy)
                        Text(
                            text = if (showKeyInput) "Ẩn ô nhập License Key" else "Đã có mã kích hoạt (Key)? Nhấn để nhập ›",
                            color = OceanGlowCyan,
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            textAlign = TextAlign.Center,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { showKeyInput = !showKeyInput }
                                .padding(vertical = 6.dp)
                        )

                        if (showKeyInput) {
                            Spacer(modifier = Modifier.height(6.dp))
                            OutlinedTextField(
                                value = manualKeyInput,
                                onValueChange = { manualKeyInput = BillingApiClient.normalizeLicenseKey(it) },
                                placeholder = { Text("DH-XXXX-XXXX-XXXX", color = TextSecondary) },
                                singleLine = true,
                                trailingIcon = {
                                    IconButton(onClick = {
                                        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                        val clipText = cm?.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString().orEmpty()
                                        if (clipText.isNotBlank()) {
                                            manualKeyInput = BillingApiClient.normalizeLicenseKey(clipText)
                                        }
                                    }) {
                                        Icon(Icons.Default.ContentPaste, contentDescription = "Dán mã", tint = OceanGlowCyan)
                                    }
                                },
                                modifier = Modifier.fillMaxWidth(),
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedTextColor = Color.White,
                                    unfocusedTextColor = Color.White,
                                    focusedBorderColor = OceanGlowCyan,
                                    unfocusedBorderColor = Color.White.copy(alpha = 0.25f)
                                )
                            )
                            Spacer(modifier = Modifier.height(8.dp))
                            LiquidActionPill(
                                text = if (isLoading) "Đang kiểm tra Key..." else "Kích hoạt bằng License Key",
                                icon = Icons.Default.Key,
                                active = false,
                                accentColor = OceanGlowCyan,
                                modifier = Modifier.fillMaxWidth(),
                                onClick = {
                                    if (isLoading) return@LiquidActionPill
                                    val key = BillingApiClient.normalizeLicenseKey(manualKeyInput)
                                    manualKeyInput = key
                                    if (key.length < 8) {
                                        errorMsg = "Vui lòng nhập mã License Key hợp lệ (dạng DH-XXXX-XXXX-XXXX)"
                                        return@LiquidActionPill
                                    }
                                    errorMsg = null
                                    isLoading = true
                                    scope.launch {
                                        val res = LicenseManager.activateLicenseKey(context, key)
                                        isLoading = false
                                        res.onSuccess { st ->
                                            activatedState = st
                                            step = PaywallStep.SUCCESS
                                        }.onFailure { err ->
                                            errorMsg = err.message ?: "Mã kích hoạt không hợp lệ"
                                        }
                                    }
                                }
                            )
                        }
                    }

                    PaywallStep.QR_PAYMENT -> {
                        val order = activeOrder
                        if (order != null) {
                            Column(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                Text(
                                    text = "Quét VietQR để kích hoạt tự động",
                                    color = Color.White,
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.Bold
                                )
                                Text(
                                    text = "Hết hạn sau ${remainingSec / 60}:${String.format(Locale.US, "%02d", remainingSec % 60)} · Tự kiểm tra mỗi 4s",
                                    color = OceanGlowCyan,
                                    fontSize = 12.sp
                                )
                                Spacer(modifier = Modifier.height(12.dp))

                                Box(
                                    modifier = Modifier
                                        .size(220.dp)
                                        .clip(RoundedCornerShape(20.dp))
                                        .background(Color.White)
                                        .padding(8.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    if (qrBitmap != null) {
                                        Image(
                                            bitmap = qrBitmap!!.asImageBitmap(),
                                            contentDescription = "VietQR",
                                            modifier = Modifier.fillMaxSize()
                                        )
                                    } else if (qrLoadFailed) {
                                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                            Text("Không tải được ảnh QR", color = Color(0xFF333333), fontSize = 12.sp)
                                            Spacer(modifier = Modifier.height(8.dp))
                                            LiquidActionPill(
                                                text = "Tải lại QR",
                                                icon = Icons.Default.Refresh,
                                                active = true,
                                                accentColor = OceanGlowPrimary,
                                                onClick = { qrRetryToken++ }
                                            )
                                        }
                                    } else {
                                        CircularProgressIndicator(color = OceanGlowPrimary)
                                    }
                                }

                                Spacer(modifier = Modifier.height(12.dp))
                                InfoCopyRow("Ngân hàng", "${order.bankCode} · ${order.bankOwner}", order.bankAccount, context)
                                InfoCopyRow("Số tài khoản", order.bankAccount, order.bankAccount, context)
                                InfoCopyRow("Số tiền", formatVnd(order.amountVnd), order.amountVnd.toString(), context)
                                InfoCopyRow("Nội dung CK", order.transferContent, order.transferContent, context)

                                Spacer(modifier = Modifier.height(12.dp))
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    LiquidActionPill(
                                        text = "Lưu ảnh QR",
                                        icon = Icons.Default.Download,
                                        active = true,
                                        accentColor = AppleGreen,
                                        modifier = Modifier.weight(1f),
                                        onClick = {
                                            val bmp = qrBitmap
                                            if (bmp != null) {
                                                saveBitmapToGallery(context, bmp, "DynamicHyper_${order.orderCode}")
                                            }
                                        }
                                    )
                                    LiquidActionPill(
                                        text = "Quay lại",
                                        icon = Icons.Default.ArrowBack,
                                        active = false,
                                        accentColor = OceanGlowPrimary,
                                        modifier = Modifier.weight(1f),
                                        onClick = { step = PaywallStep.PLANS }
                                    )
                                }
                            }
                        }
                    }

                    PaywallStep.SUCCESS -> {
                        val st = activatedState ?: licenseState
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Icon(Icons.Default.Verified, null, tint = AppleGreen, modifier = Modifier.size(56.dp))
                            Spacer(modifier = Modifier.height(10.dp))
                            Text("Kích hoạt PRO thành công!", color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = when (st.planType) {
                                    PlanType.LIFETIME -> "Gói Trọn Đời · Vĩnh viễn"
                                    else -> "${st.planType.displayName} · Còn ${st.remainingDays()} ngày"
                                },
                                color = OceanGlowCyan,
                                fontSize = 13.sp
                            )
                            if (!st.licenseKey.isNullOrBlank()) {
                                Spacer(modifier = Modifier.height(12.dp))
                                InfoCopyRow("Mã License Key", st.licenseKey, st.licenseKey, context)
                            }
                            Spacer(modifier = Modifier.height(16.dp))
                            LiquidActionPill(
                                text = "Bắt đầu trải nghiệm PRO",
                                icon = Icons.Default.Check,
                                active = true,
                                accentColor = AppleGreen,
                                modifier = Modifier.fillMaxWidth(),
                                onClick = onDismiss
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun InfoCopyRow(label: String, value: String, copyText: String, context: Context) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 3.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(Color.White.copy(alpha = 0.06f))
            .clickable {
                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                cm?.setPrimaryClip(ClipData.newPlainText(label, copyText))
                Toast.makeText(context, "Đã sao chép $label: $copyText", Toast.LENGTH_SHORT).show()
            }
            .padding(horizontal = 12.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, color = TextSecondary, fontSize = 12.sp)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(value, color = Color.White, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold)
            Spacer(modifier = Modifier.width(6.dp))
            Icon(Icons.Default.ContentCopy, null, tint = OceanGlowCyan, modifier = Modifier.size(14.dp))
        }
    }
}

private fun formatVnd(amount: Int): String {
    val nf = NumberFormat.getNumberInstance(Locale("vi", "VN"))
    return "${nf.format(amount)}đ"
}

private fun saveBitmapToGallery(context: Context, bitmap: Bitmap, title: String) {
    try {
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, "$title.png")
            put(MediaStore.Images.Media.MIME_TYPE, "image/png")
            put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/DynamicHyper")
        }
        val uri = context.contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
        if (uri != null) {
            context.contentResolver.openOutputStream(uri)?.use { out ->
                bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
            }
            Toast.makeText(context, "Đã lưu ảnh VietQR vào Thư viện!", Toast.LENGTH_SHORT).show()
        }
    } catch (e: Throwable) {
        Toast.makeText(context, "Không thể lưu ảnh: ${e.message}", Toast.LENGTH_SHORT).show()
    }
}
