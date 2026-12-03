package com.ltm.dynamichyper.feature.islands

/**
 * Bộ phân tích thông báo Đặt xe & Giao đồ ăn Việt Nam (Grab, Be, Xanh SM, ShopeeFood, Ahamove, TADA, Gojek, Lalamove).
 * Chỉ xử lý cục bộ trên thiết bị, loại bỏ tin nhắn quảng cáo/khuyến mãi và dịch vụ nền vị trí.
 */
object RideTrackerParser {

    enum class RidePhase(val label: String, val defaultProgress: Int) {
        SEARCHING("Tìm xe", 15),
        ARRIVING("Đang đến", 45),
        ARRIVED("Đã tới", 70),
        ON_WAY("Đang giao", 82),
        COMPLETED("Hoàn thành", 100)
    }

    data class RideBrand(
        val id: String,
        val displayName: String,
        val accentHex: String,
        val isDelivery: Boolean
    )

    data class RideState(
        val brand: RideBrand,
        val phase: RidePhase,
        val statusTitle: String,
        val detailText: String,
        val plate: String,
        val compactPill: String,
        val progress: Int
    )

    private val BRAND_MAP: Map<String, RideBrand> = mapOf(
        "com.grabtaxi.passenger" to RideBrand("grab", "Grab", "#00B14F", false),
        "xyz.be.customer" to RideBrand("be", "Be", "#FACC15", false),
        "vn.gsm.customer" to RideBrand("xanhsm", "Xanh SM", "#00B4D8", false),
        "com.gsm.customer" to RideBrand("xanhsm", "Xanh SM", "#00B4D8", false),
        "com.ahamove.user" to RideBrand("ahamove", "Ahamove", "#F97316", true),
        "io.mvlchain.tada" to RideBrand("tada", "TADA", "#2B4BF2", false),
        "com.shopee.vn" to RideBrand("shopeefood", "ShopeeFood", "#EE4D2D", true),
        "com.deliverynow" to RideBrand("shopeefood", "ShopeeFood", "#EE4D2D", true),
        "com.gojek.app" to RideBrand("gojek", "Gojek", "#00AA13", false),
        "com.lalamove.huolala.client" to RideBrand("lalamove", "Lalamove", "#F26722", true)
    )

    private val ETA_REGEX = Regex("(?<!\\d|[.,])(\\d{1,3})\\s*(phút|phut|mins?|minutes?|p\\b)", RegexOption.IGNORE_CASE)
    private val DIST_KM_REGEX = Regex("(?<!\\d)(\\d+(?:[.,]\\d{1,2})?)\\s*km\\b", RegexOption.IGNORE_CASE)
    private val DIST_M_REGEX = Regex("(?<!\\d|[.,])(\\d{2,4})\\s*m\\b", RegexOption.IGNORE_CASE)
    private val PLATE_REGEX = Regex("\\b\\d{2}[-\\s]?[A-Z]{1,2}\\d?[-\\s]?\\d{3,5}(?:\\.\\d{2})?\\b")

    private val PROMO_NOISE_KEYWORDS = listOf(
        "ưu đãi", "khuyến mãi", "mã giảm", "voucher", "giảm ngay", "giảm đến",
        "flash sale", "freeship", "hoàn xu", "săn deal", "đặt ngay kẻo lỡ", "tích điểm"
    )

    private val BACKGROUND_NOISE_KEYWORDS = listOf(
        "chạy ở chế độ nền", "running in the background", "location tracking", "location service",
        "dịch vụ vị trí", "đang sử dụng vị trí", "using your location", "background location",
        "cập nhật vị trí", "updating location", "đồng bộ dữ liệu", "syncing data"
    )

    private val RIDE_KEYWORDS = listOf(
        "tìm xe", "tìm tài xế", "đang tìm", "tìm đơn", "tài xế", "shipper",
        "đang đến", "sắp tới", "điểm đón", "đã tới", "đã đến", "đã lấy hàng",
        "đang giao", "đang di chuyển", "chuyến đi", "hoàn thành", "giao thành công",
        "arriving", "on the way", "driver", "picked up", "completed"
    )

    fun isSupportedRidePackage(packageName: String): Boolean = packageName in BRAND_MAP

    fun resolveBrand(packageName: String): RideBrand? = BRAND_MAP[packageName]

    fun parseFromNotification(packageName: String, title: String, content: String): RideState? {
        val brand = BRAND_MAP[packageName] ?: return null
        val combined = "$title $content".trim()
        if (combined.isBlank()) return null
        val lower = combined.lowercase()

        if (BACKGROUND_NOISE_KEYWORDS.any { lower.contains(it) }) return null
        if (PROMO_NOISE_KEYWORDS.any { lower.contains(it) } && !PLATE_REGEX.containsMatchIn(combined)) return null
        // Tránh nhận nhầm thông báo chat/tin tức thường trên Shopee nếu không có ngữ cảnh giao đơn
        if (packageName == "com.shopee.vn" && !RIDE_KEYWORDS.any { lower.contains(it) }) return null
        if (!RIDE_KEYWORDS.any { lower.contains(it) } && !PLATE_REGEX.containsMatchIn(combined)) return null

        val plate = PLATE_REGEX.find(combined)?.value?.replace(Regex("\\s+"), "")?.trim().orEmpty()
        val phase = detectPhase(lower, brand.isDelivery)

        val etaMatch = ETA_REGEX.find(combined)
        val kmMatch = DIST_KM_REGEX.find(combined)
        val mMatch = DIST_M_REGEX.find(combined)
        val compactPill = when {
            phase == RidePhase.COMPLETED -> "Xong"
            phase == RidePhase.ARRIVED -> "Đã tới"
            etaMatch != null -> "${etaMatch.groupValues[1]}p"
            kmMatch != null -> "${kmMatch.groupValues[1]}km"
            mMatch != null -> "${mMatch.groupValues[1]}m"
            plate.isNotBlank() -> plate.take(9)
            else -> phase.label
        }

        val statusTitle = buildString {
            append(brand.displayName)
            if (plate.isNotBlank()) {
                append(" · ").append(plate)
            } else {
                append(" · ").append(phase.label)
            }
        }

        return RideState(
            brand = brand,
            phase = phase,
            statusTitle = statusTitle,
            detailText = content.ifBlank { title },
            plate = plate,
            compactPill = compactPill.take(9),
            progress = phase.defaultProgress
        )
    }

    private fun detectPhase(lower: String, isDelivery: Boolean): RidePhase = when {
        lower.contains("hoàn thành") || lower.contains("giao thành công") ||
            lower.contains("cảm ơn bạn đã đi") || lower.contains("completed") -> RidePhase.COMPLETED
        lower.contains("đã tới") || lower.contains("đã đến điểm đón") ||
            lower.contains("arrived") -> RidePhase.ARRIVED
        lower.contains("đã lấy hàng") || lower.contains("đang giao") ||
            lower.contains("đang di chuyển") || lower.contains("on the way") ||
            lower.contains("picked up") -> RidePhase.ON_WAY
        lower.contains("đang tìm") || lower.contains("tìm xe") ||
            lower.contains("tìm tài xế") || lower.contains("tìm đơn") ||
            lower.contains("searching") -> RidePhase.SEARCHING
        else -> if (isDelivery) RidePhase.ON_WAY else RidePhase.ARRIVING
    }
}
