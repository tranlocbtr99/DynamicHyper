package com.ltm.dynamichyper.feature.islands

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RideAndBankParserTest {

    @Test
    fun rideTrackerParser_parsesGrabXanhSmShopeeFoodAndBlocksPromoNoise() {
        val grab = RideTrackerParser.parseFromNotification(
            "com.grabtaxi.passenger",
            "GrabCar · 29H-682.19",
            "Còn 3 phút · Tài xế đang đến điểm đón (450m)"
        )
        assertNotNull(grab)
        assertEquals("Grab", grab!!.brand.displayName)
        assertEquals("29H-682.19", grab.plate)
        assertEquals("3p", grab.compactPill)

        val xanh = RideTrackerParser.parseFromNotification(
            "vn.gsm.customer",
            "Xanh SM · 51K-999.88",
            "Tài xế đã tới điểm đón"
        )
        assertNotNull(xanh)
        assertEquals(RideTrackerParser.RidePhase.ARRIVED, xanh!!.phase)
        assertEquals("Đã tới", xanh.compactPill)

        val promo = RideTrackerParser.parseFromNotification(
            "com.grabtaxi.passenger",
            "Siêu ưu đãi GrabFood",
            "Nhập voucher giảm ngay 50k freeship hôm nay!"
        )
        assertNull(promo)

        val bgLoc = RideTrackerParser.parseFromNotification(
            "xyz.be.customer",
            "Be",
            "Ứng dụng đang sử dụng vị trí ở chế độ nền"
        )
        assertNull(bgLoc)
    }

    @Test
    fun bankTransactionParser_parsesCreditDebitAndMasksSensitiveBalances() {
        val credit = BankTransactionParser.parse(
            "com.mbmobile",
            "MB Bank",
            "TK 079079189999 GD +500,000VND Số dư: 12,500,000VND",
            maskBalance = true
        )
        assertNotNull(credit)
        assertTrue(credit!!.isCredit)
        assertEquals(500_000L, credit.amountVnd)
        assertEquals("+500k", credit.compactAmount)
        assertTrue(credit.maskedSummary.contains("***"))
        assertTrue(credit.maskedSummary.contains("07****99"))

        val debit = BankTransactionParser.parse(
            "vn.com.techcombank.bb.app",
            "Techcombank",
            "Chi tiêu -1,250,000 đ tại Highlands Coffee",
            maskBalance = true
        )
        assertNotNull(debit)
        assertEquals("-1.3tr", debit!!.compactAmount)

        val promo = BankTransactionParser.parse(
            "com.mservice.momotransfer",
            "MoMo",
            "Ưu đãi flash sale voucher giảm đến +50% hôm nay",
            maskBalance = true
        )
        assertNull(promo)
    }

    @Test
    fun otaSummary_keepsConcisePlainBullets() {
        val raw = """
            ### DynamicHyper v2.8.1-beta
            - **Sửa lỗi tắt đèn pin mất đảo**: Hồi phục ngay Đảo Chờ.
            - **Giao diện OTA Kính Lỏng**: Hiện tiến trình tải %.
            - Cài đặt ngay hoặc Cài đặt sau.
            - Mục 4 ngắn gọn.
            - Mục 5 bị cắt gọn.
        """.trimIndent()
        val lines = com.ltm.dynamichyper.core.OtaUpdateManager.summarizeChangelog(raw, maxLines = 4)
        assertEquals(4, lines.size)
        assertTrue(lines[0].contains("Sửa lỗi tắt đèn pin mất đảo"))
        assertTrue(!lines[0].contains("**"))
    }
}
