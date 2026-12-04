package com.ltm.dynamichyper.billing

import androidx.annotation.Keep

enum class PlanType(val code: String, val displayName: String) {
    FREE("FREE", "Miễn phí"),
    TRIAL("TRIAL", "Dùng thử 3 ngày"),
    MONTHLY("MONTHLY", "PRO · 1 Tháng"),
    QUARTERLY("QUARTERLY", "PRO · 3 Tháng"),
    YEARLY("YEARLY", "PRO · 1 Năm"),
    LIFETIME("LIFETIME", "PRO · Trọn Đời");

    companion object {
        fun fromCode(code: String?): PlanType =
            entries.firstOrNull { it.code.equals(code, ignoreCase = true) } ?: FREE
    }
}

/**
 * Danh sách tính năng giới hạn trong gói PRO:
 * - Đảo Thông báo (kèm lịch sử 5 tin & OTP): FREE
 * - Fix trễ thông báo cho Messenger & Zalo: FREE
 * - Các tính năng bên dưới: PRO
 */
enum class ProFeature(val title: String, val description: String) {
    NOTIFICATION_FIXER_ALL_APPS(
        "Fix trễ thông báo toàn bộ ứng dụng",
        "Mở khóa chống trễ cho Telegram, Instagram, Gmail, Ngân hàng, Shopee và GCM Heartbeat 5 phút (Messenger & Zalo miễn phí)."
    ),
    HIDE_IDLE_SHADE_AND_TILE(
        "Ẩn thẻ Đảo Chờ & Nút Thanh công cụ",
        "Ẩn hoàn toàn thẻ Đảo Chờ khỏi thanh thông báo và gắn nút bật/tắt nhanh lên Trung tâm điều khiển."
    ),
    ANIMATED_IDLE_STYLES(
        "Đảo Chờ Thời tiết / Pin / RAM 120fps",
        "Mở khóa 3 kiểu Đảo Chờ trực tiếp và thẻ bung nổi 120fps không khóa màn hình."
    ),
    ADVANCED_ISLANDS(
        "Bộ Đảo Chuyên Sâu & Liquid Glass",
        "Mở khóa Đảo Cuộc Gọi, Quay màn hình, Bluetooth, VPN, Viền Chất Lỏng & Dynamic Palette."
    ),
    ISLAND_ONLY_SHADE(
        "Chỉ hiện thông báo gốc",
        "Ẩn thẻ cầu nối của DynamicHyper khỏi Trung tâm thông báo, giữ nguyên thông báo gốc của ứng dụng."
    )
}

@Keep
data class LicensePayload(
    val v: Int = 1,
    val plan: String = "FREE",
    val deviceHash: String = "",
    val licenseKey: String? = null,
    val issuedAt: Long = 0L,
    val expiresAt: Long = 0L // 0 = LIFETIME
)

data class LicenseState(
    val planType: PlanType = PlanType.FREE,
    val licenseKey: String? = null,
    val expiresAt: Long = 0L,
    val isVerified: Boolean = false,
    val lastTrustedTimeMs: Long = 0L
) {
    val isProActive: Boolean
        get() = isProActiveAt(System.currentTimeMillis())

    fun isProActiveAt(nowMs: Long): Boolean {
        if (!isVerified || planType == PlanType.FREE) return false
        // Chống tua ngược đồng hồ ngay cả khi app đang chạy trong RAM
        if (lastTrustedTimeMs > 0L && nowMs + 10 * 60 * 1000L < lastTrustedTimeMs) return false
        // Chỉ gói LIFETIME mới được phép không có hạn. Mọi gói theo thời gian
        // bắt buộc phải có expiresAt > 0, nếu không coi như không hợp lệ.
        if (planType == PlanType.LIFETIME) return true
        if (expiresAt <= 0L) return false
        val effectiveNow = maxOf(nowMs, lastTrustedTimeMs)
        return effectiveNow < expiresAt
    }

    fun remainingDays(nowMs: Long = System.currentTimeMillis()): Int {
        if (!isProActiveAt(nowMs)) return 0
        if (planType == PlanType.LIFETIME) return Int.MAX_VALUE
        if (expiresAt <= 0L) return 0
        val diff = expiresAt - maxOf(nowMs, lastTrustedTimeMs)
        if (diff <= 0L) return 0
        return ((diff + 86_399_999L) / 86_400_000L).toInt().coerceAtLeast(1)
    }
}

@Keep
data class PricingPlan(
    val code: String = "",
    val name: String = "",
    val subtitle: String = "",
    val priceVnd: Int = 0,
    val durationDays: Int? = null,
    val badge: String? = null
)

@Keep
data class PlansResponse(
    val trialDays: Int = 3,
    val maxDevices: Int = 1,
    val bankCode: String = "MB",
    val bankAccount: String = "079079189999",
    val bankOwner: String = "TRAN MINH LOC",
    val plans: List<PricingPlan> = defaultPlans()
) {
    companion object {
        fun defaultPlans(): List<PricingPlan> = listOf(
            PricingPlan("MONTHLY", "Gói 1 Tháng", "30 ngày mở khóa toàn bộ PRO", 5000, 30, null),
            PricingPlan("QUARTERLY", "Gói 3 Tháng", "90 ngày · Chỉ 4.000đ/tháng", 12000, 90, null),
            PricingPlan("YEARLY", "Gói 1 Năm", "365 ngày · Chỉ 3.000đ/tháng", 36000, 365, "Tiết kiệm"),
            PricingPlan("LIFETIME", "Gói Trọn Đời", "Thanh toán 1 lần · Dùng vĩnh viễn", 49000, null, "Phổ biến nhất")
        )
    }
}

@Keep
data class OrderInfo(
    val ok: Boolean = false,
    val orderCode: String = "",
    val planType: String = "",
    val amountVnd: Int = 0,
    val bankCode: String = "MB",
    val bankAccount: String = "079079189999",
    val bankOwner: String = "TRAN MINH LOC",
    val transferContent: String = "",
    val qrUrl: String = "",
    val expiresAt: Long = 0L,
    val error: String? = null
)

@Keep
data class OrderStatusResponse(
    val status: String = "PENDING",
    val orderCode: String = "",
    val planType: String? = null,
    val licenseKey: String? = null,
    val expiresAt: Long = 0L,
    val signedToken: String? = null,
    val error: String? = null
)

@Keep
data class TokenResponse(
    val ok: Boolean = false,
    val planType: String? = null,
    val licenseKey: String? = null,
    val expiresAt: Long = 0L,
    val signedToken: String? = null,
    val error: String? = null
)
