package com.ltm.dynamichyper.feature.islands

import java.util.Locale

/**
 * Bộ phân tích thông báo Biến động số dư Ngân hàng & Ví điện tử Việt Nam.
 * Chỉ xử lý cục bộ trong RAM, tuyệt đối không lưu số dư/giao dịch xuống đĩa hay log.
 */
object BankTransactionParser {

    data class BankEvent(
        val eventId: String,
        val bankLabel: String,
        val isCredit: Boolean,
        val amountVnd: Long,
        val compactAmount: String,
        val maskedSummary: String,
        val accentHex: String
    )

    private val BANK_WALLET_PACKAGES = mapOf(
        "com.mbmobile" to "MB Bank",
        "vn.com.techcombank.bb.app" to "Techcombank",
        "com.VCB" to "Vietcombank",
        "com.vnpay.bidv" to "BIDV",
        "mobile.acb.com.vn" to "ACB",
        "com.tpb.mb.gprsandroid" to "TPBank",
        "com.vnpay.vpbankonline" to "VPBank",
        "com.mservice.momotransfer" to "MoMo",
        "vn.com.vng.zalopay" to "ZaloPay",
        "com.vnpay.Agribank360" to "Agribank",
        "com.vietinbank.ipay" to "VietinBank",
        "com.sacombank.ewallet" to "Sacombank"
    )

    private val BALANCE_KEYWORDS = listOf(
        "biến động", "bien dong", "số dư", "so du", "số tiền", "so tien",
        "tài khoản", "tai khoan", "tk ", "tk:", "stk", "gd:", "gd ", "giao dịch", "giao dich",
        "nhận tiền", "vừa nhận", "đã nhận", "chuyển tiền", "chuyển khoản", "thanh toán",
        "credited", "debited", "balance"
    )

    private val CREDIT_KEYWORDS = listOf("+", "nhận", "vừa nhận", "đã nhận", "cộng", "credited", "hoàn tiền")
    private val DEBIT_KEYWORDS = listOf("-", "chi", "trừ", "thanh toán", "chuyển khoản", "chuyển tiền", "debited", "rút")

    private val PROMO_BLOCK_KEYWORDS = listOf(
        "flash sale", "voucher", "khuyến mãi", "ưu đãi", "giảm đến", "giảm ngay",
        "hoàn xu", "freeship", "săn deal", "mở thẻ ngay", "lãi suất"
    )

    private val SIGNED_AMOUNT_REGEX = Regex("([+-])\\s*(\\d{1,3}(?:[.,]\\d{3})+|\\d{4,11})\\s*(?:VND|VNĐ|đ|d)?", RegexOption.IGNORE_CASE)

    fun isBankOrWalletPackage(packageName: String): Boolean {
        if (packageName in BANK_WALLET_PACKAGES) return true
        val low = packageName.lowercase()
        return low.contains("vietcombank") || low.contains("techcombank") ||
            low.contains("mbbank") || low.contains("mbmobile") ||
            low.contains("tpbank") || low.contains("vpbank") ||
            low.contains("bidv") || low.contains("acb.") ||
            low.contains("momo") || low.contains("zalopay") ||
            low.contains("shopeepay") || low.contains("vnpay") ||
            low.contains("vietinbank") || low.contains("agribank")
    }

    fun parse(packageName: String, title: String, content: String, maskBalance: Boolean = true): BankEvent? {
        val combined = "$title $content".trim()
        if (combined.isBlank()) return null
        val lower = combined.lowercase()

        if (PROMO_BLOCK_KEYWORDS.any { lower.contains(it) }) return null
        val hasContext = BALANCE_KEYWORDS.any { lower.contains(it) }
        if (!hasContext && !isBankOrWalletPackage(packageName)) return null

        val m = SIGNED_AMOUNT_REGEX.find(combined) ?: return null
        // Bỏ qua nếu ngay sau số tiền là % hoặc / hoặc - (VD: giảm 50% hoặc mã 20-10)
        val afterIdx = m.range.last + 1
        if (afterIdx < combined.length && combined[afterIdx] in charArrayOf('%', '/', '-')) return null

        val sign = m.groupValues[1]
        val digits = m.groupValues[2].replace(".", "").replace(",", "")
        val amount = digits.toLongOrNull() ?: return null
        if (amount !in 1_000L..99_999_999_999L) return null

        val isCredit = when {
            sign == "+" -> true
            sign == "-" -> false
            CREDIT_KEYWORDS.any { lower.contains(it) } -> true
            DEBIT_KEYWORDS.any { lower.contains(it) } -> false
            else -> true
        }

        val bankLabel = BANK_WALLET_PACKAGES[packageName] ?: title.ifBlank { "Ngân hàng" }.take(18)
        val compact = formatCompactVnd(amount, isCredit)
        val masked = if (maskBalance) {
            maskSensitiveNumbers(content.ifBlank { title })
        } else {
            content.ifBlank { title }
        }

        return BankEvent(
            eventId = "bal:${if (isCredit) "+" else "-"}$amount",
            bankLabel = bankLabel,
            isCredit = isCredit,
            amountVnd = amount,
            compactAmount = compact,
            maskedSummary = masked.take(64),
            accentHex = if (isCredit) "#30D158" else "#FF9F0A"
        )
    }

    internal fun formatCompactVnd(amount: Long, isCredit: Boolean): String {
        val prefix = if (isCredit) "+" else "-"
        return when {
            amount >= 1_000_000_000L -> String.format(Locale.US, "%s%.1fB", prefix, amount / 1_000_000_000.0).replace(".0B", "B")
            amount >= 1_000_000L -> String.format(Locale.US, "%s%.1ftr", prefix, amount / 1_000_000.0).replace(".0tr", "tr")
            amount >= 1_000L -> "${prefix}${amount / 1_000L}k"
            else -> "$prefix${amount}đ"
        }
    }

    internal fun maskSensitiveNumbers(text: String): String {
        // Che phần số dư/số tài khoản dài để người đứng cạnh không nhìn thấy số dư thật
        return text.replace(Regex("(số dư|so du|balance|sd)[:\\s]*[\\d.,]+", RegexOption.IGNORE_CASE)) { mr ->
            val label = mr.groupValues[1]
            "$label: ***"
        }.replace(Regex("\\b(\\d{2})\\d{4,10}(\\d{2})\\b")) { mr ->
            "${mr.groupValues[1]}****${mr.groupValues[2]}"
        }
    }
}
