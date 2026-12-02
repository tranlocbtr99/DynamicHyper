package com.ltm.dynamichyper.core

import com.ltm.dynamichyper.feature.islands.IdleIslandManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NotificationFixAndIdleIslandTest {

    @Test
    fun minimalSidePad_isCompactAndBounded() {
        assertEquals("", IdleIslandManager.computeMinimalSidePad(4))
        assertEquals("\u2009\u2009", IdleIslandManager.computeMinimalSidePad(10))
        assertEquals("\u2009\u2009\u2009\u2009\u2009", IdleIslandManager.computeMinimalSidePad(20))
        assertEquals(5, IdleIslandManager.computeMinimalSidePad(99).length)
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
}
