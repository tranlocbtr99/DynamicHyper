package com.ltm.dynamichyper.core

import com.ltm.dynamichyper.feature.islands.HardwareTelemetryProvider
import com.ltm.dynamichyper.feature.islands.IdleIslandManager
import com.ltm.dynamichyper.service.DynamicNotificationService
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NotificationFixAndIdleIslandTest {

    @Test
    fun minimalSidePad_isCompactAndBounded() {
        assertEquals("", IdleIslandManager.computeMinimalSidePad(2))
        assertEquals("", IdleIslandManager.computeMinimalSidePad(4))
        assertEquals("\u2800".repeat(5), IdleIslandManager.computeMinimalSidePad(6))
        assertEquals("\u2800".repeat(6), IdleIslandManager.computeMinimalSidePad(10))
        assertEquals("\u2800".repeat(8), IdleIslandManager.computeMinimalSidePad(18))
        assertEquals(8, IdleIslandManager.computeMinimalSidePad(99).length)
    }

    @Test
    fun milletMerge_preservesExistingAndExcludesXmsf() {
        val merged = NotificationFixEngine.mergeMilletList(
            existingRaw = "com.existing.app,com.xiaomi.xmsf",
            toAdd = listOf("com.zing.zalo", "com.xiaomi.xmsf", "com.existing.app", "com.google.android.gms")
        )
        val parts = merged.split(",")
        assertEquals(listOf("com.existing.app", "com.zing.zalo", "com.google.android.gms"), parts)
        assertFalse(parts.contains("com.xiaomi.xmsf"))
    }

    @Test
    fun milletRemove_revertsOnlySelectedPackages() {
        val updated = NotificationFixEngine.removeFromMilletList(
            existingRaw = "com.existing.app,com.zing.zalo,com.google.android.gms",
            toRemove = listOf("com.zing.zalo", "com.google.android.gms")
        )
        assertEquals("com.existing.app", updated)
        assertTrue(NotificationFixEngine.parseMilletList("null").isEmpty())
    }

    @Test
    fun normalizeConversationKey_stripsUnreadCountsAcrossMessagingApps() {
        assertEquals("Minh Anh", DynamicNotificationService.normalizeConversationKey("Minh Anh (2 tin nhắn)"))
        assertEquals("Minh Anh", DynamicNotificationService.normalizeConversationKey("Minh Anh (3 new messages)"))
        assertEquals("Nhóm Dev", DynamicNotificationService.normalizeConversationKey("Nhóm Dev [5]"))
        assertEquals("Zalo OA", DynamicNotificationService.normalizeConversationKey("  Zalo   OA  "))
    }

    @Test
    fun mergeRecentMessages_keepsLastFiveUniqueLines() {
        val deque = java.util.ArrayDeque<String>()
        DynamicNotificationService.mergeRecentMessages(deque, listOf("Tin 1", "Tin 2", "Tin 2"))
        val result = DynamicNotificationService.mergeRecentMessages(deque, listOf("Tin 3", "Tin 4", "Tin 5", "Tin 6"))
        assertEquals(listOf("Tin 2", "Tin 3", "Tin 4", "Tin 5", "Tin 6"), result)
    }

    @Test
    fun mergeRecentMessages_deduplicatesCumulativeMessagingStyleBatches() {
        val deque = java.util.ArrayDeque<String>()
        assertEquals(listOf("m1"), DynamicNotificationService.mergeRecentMessages(deque, listOf("m1")))
        assertEquals(listOf("m1", "m2"), DynamicNotificationService.mergeRecentMessages(deque, listOf("m1", "m2")))
        assertEquals(
            listOf("m1", "m2", "m3"),
            DynamicNotificationService.mergeRecentMessages(deque, listOf("m1", "m2", "m3"))
        )
        assertEquals(
            listOf("m2", "m3", "m4", "m5", "m6"),
            DynamicNotificationService.mergeRecentMessages(deque, listOf("m2", "m3", "m4", "m5", "m6"))
        )
    }

    @Test
    fun gameAllowlist_usesUnderscoreAndExcludesXmsf() {
        val merged = NotificationFixEngine.mergeGameAllowlist(
            existingRaw = "com.google.android.gms",
            toAdd = listOf("com.zing.zalo", "com.xiaomi.xmsf", "com.facebook.orca")
        )
        assertEquals("com.google.android.gms_com.zing.zalo_com.facebook.orca", merged)
        val reverted = NotificationFixEngine.removeFromGameAllowlist(merged, listOf("com.zing.zalo"))
        assertEquals("com.google.android.gms_com.facebook.orca", reverted)
    }

    @Test
    fun filterUnreadMessages_excludesAlreadyReadMessagesBeforeClearedTimestamp() {
        val batch = listOf(
            "Tin cũ đã đọc 1" to 1000L,
            "Tin cũ đã đọc 2" to 2000L,
            "Tin mới chưa đọc 1" to 5000L,
            "Tin mới chưa đọc 2" to 6000L
        )
        assertEquals(
            listOf("Tin mới chưa đọc 1", "Tin mới chưa đọc 2"),
            DynamicNotificationService.filterUnreadMessages(batch, minTimestampMs = 3000L)
        )
    }

    @Test
    fun replaceRecentMessages_dropsStaleHistoryWhenMessagingStyleResetsAfterReadInApp() {
        val deque = java.util.ArrayDeque<String>()
        DynamicNotificationService.replaceRecentMessages(deque, listOf("tn1", "tn2", "tn3"))
        assertEquals(listOf("tn1", "tn2", "tn3"), deque.toList())
        // Người dùng mở Messenger đọc tn1..tn3, sau đó nhận tn4 mới -> EXTRA_MESSAGES chỉ có [tn4]
        val afterRead = DynamicNotificationService.replaceRecentMessages(deque, listOf("tn4"))
        assertEquals(listOf("tn4"), afterRead)
        // Khi có thêm tn5, Messenger gửi [tn4, tn5]
        val withSecond = DynamicNotificationService.replaceRecentMessages(deque, listOf("tn4", "tn5"))
        assertEquals(listOf("tn4", "tn5"), withSecond)
    }

    @Test
    fun milletMergeAndRevert_handlesGmsAndGsfWhileExcludingXmsf() {
        val merged = NotificationFixEngine.mergeMilletList(
            existingRaw = "com.existing.app",
            toAdd = listOf(NotificationFixEngine.GMS_PACKAGE, NotificationFixEngine.GSF_PACKAGE, "com.xiaomi.xmsf")
        )
        assertEquals("com.existing.app,com.google.android.gms,com.google.android.gsf", merged)
        val reverted = NotificationFixEngine.removeFromMilletList(
            existingRaw = merged,
            toRemove = listOf(NotificationFixEngine.GMS_PACKAGE, NotificationFixEngine.GSF_PACKAGE)
        )
        assertEquals("com.existing.app", reverted)
    }

    @Test
    fun hardwareTelemetry_parsesMemInfoThermalAndFormatsSpeed() {
        val memRaw = """
            MemTotal:       11502936 kB
            MemAvailable:    4973876 kB
            SwapTotal:      12582908 kB
            SwapFree:       10382400 kB
        """.trimIndent()
        val mem = HardwareTelemetryProvider.parseProcMemInfo(memRaw)!!
        assertTrue(mem.ramTotalGb in 10.9f..11.1f)
        assertTrue(mem.zramTotalGb in 11.9f..12.1f)
        assertTrue(mem.zramUsedGb in 2.0f..2.2f)

        val thermalRaw = """
            Temperature{mValue=36.8, mType=2, mName=battery, mStatus=0}
            Temperature{mValue=77.2, mType=0, mName=CPU0, mStatus=0}
            Temperature{mValue=82.4, mType=0, mName=CPU7, mStatus=0}
            Temperature{mValue=58.9, mType=1, mName=GPU3, mStatus=0}
        """.trimIndent()
        val thermal = HardwareTelemetryProvider.parseThermalServiceOutput(thermalRaw, "Bình thường")
        assertEquals(82.4f, thermal.cpuMaxC!!, 0.01f)
        assertEquals(58.9f, thermal.gpuMaxC!!, 0.01f)
        assertEquals(36.8f, thermal.batteryC!!, 0.01f)

        assertEquals("0B/s", HardwareTelemetryProvider.formatSpeedCompact(0L))
        assertEquals("512K/s", HardwareTelemetryProvider.formatSpeedCompact(512L * 1024L))
        assertEquals("2.5M/s", HardwareTelemetryProvider.formatSpeedCompact((2.5 * 1024 * 1024).toLong()))

        assertTrue(IdleIslandManager.isProAnimatedStyle("system_perf"))
        assertTrue(IdleIslandManager.isProAnimatedStyle("network_speed"))
        assertTrue(IdleIslandManager.isProAnimatedStyle("clock_alarm"))
        assertFalse(IdleIslandManager.isProAnimatedStyle("minimal"))
        assertFalse(IdleIslandManager.isProAnimatedStyle("green_dot"))

        assertTrue(
            DynamicNotificationService.matchesChatHeadServiceStatus(
                title = "Bong bóng chat đang bật",
                text = "",
                channelId = "messenger_orca_900_chathead_active@5882f4fe"
            )
        )
        assertFalse(
            DynamicNotificationService.matchesChatHeadServiceStatus(
                title = "Nguyễn Duy Thắng",
                text = "Alo chiều đi cafe không?",
                channelId = "messenger_orca_750_messaging"
            )
        )
    }

    @Test
    fun navigationMiniMap_computesSlippyTilesAndParsesGoogleMapsEta() {
        // TP.HCM (10.7769, 106.7009) ở zoom 16 -> x ~ 52192.4, y ~ 30794.4
        val tile = com.ltm.dynamichyper.feature.islands.NavMiniMapTileProvider.latLonToTileDouble(10.7769, 106.7009, 16)
        assertTrue(tile.x in 52190.0..52195.0)
        assertTrue(tile.y in 30790.0..30800.0)

        assertEquals(
            "250m",
            com.ltm.dynamichyper.feature.islands.NavigationIslandManager.extractCompactDistance("250 m · Rẽ phải vào Nguyễn Trãi")
        )
        assertEquals(
            "12 phút (4,2 km) · 09:05",
            com.ltm.dynamichyper.feature.islands.NavigationIslandManager.extractEtaText("12 phút (4,2 km) · 09:05", "")
        )
    }

    @Test
    fun islandOnlyShade_hidesBridgeCardButKeepsOriginalVisible() {
        // Bật chế độ "chỉ hiện thông báo gốc": thẻ cầu nối DynamicHyper luôn bị ẩn
        // khỏi Trung tâm thông báo, bất kể thông báo gốc có bị hủy hay là báo thức.
        assertFalse(
            com.ltm.dynamichyper.service.NotificationPayloadBuilder.shouldShowBridgeInShade(
                islandOnlyShade = true,
                willCancelOriginal = true,
                isAlarm = false
            )
        )
        assertFalse(
            com.ltm.dynamichyper.service.NotificationPayloadBuilder.shouldShowBridgeInShade(
                islandOnlyShade = true,
                willCancelOriginal = false,
                isAlarm = true
            )
        )

        // Chế độ cũ: chỉ hiện thẻ cầu nối khi thông báo gốc bị ẩn hoặc là báo thức.
        assertTrue(
            com.ltm.dynamichyper.service.NotificationPayloadBuilder.shouldShowBridgeInShade(
                islandOnlyShade = false,
                willCancelOriginal = true,
                isAlarm = false
            )
        )
        assertTrue(
            com.ltm.dynamichyper.service.NotificationPayloadBuilder.shouldShowBridgeInShade(
                islandOnlyShade = false,
                willCancelOriginal = false,
                isAlarm = true
            )
        )
        assertFalse(
            com.ltm.dynamichyper.service.NotificationPayloadBuilder.shouldShowBridgeInShade(
                islandOnlyShade = false,
                willCancelOriginal = false,
                isAlarm = false
            )
        )
    }
}
