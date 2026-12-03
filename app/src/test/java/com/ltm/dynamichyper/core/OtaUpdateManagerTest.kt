package com.ltm.dynamichyper.core

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OtaUpdateManagerTest {

    @Test
    fun `stable version is newer than same-base beta version`() {
        assertTrue(OtaUpdateManager.isNewerVersion("2.8.2-beta", "2.8.2"))
        assertTrue(OtaUpdateManager.isNewerVersion("2.8.2-beta", "2.9.0"))
        assertFalse(OtaUpdateManager.isNewerVersion("2.9.0", "2.9.0-beta"))
    }

    @Test
    fun `beta suffix comparison is case-insensitive`() {
        assertTrue(OtaUpdateManager.isNewerVersion("2.9.0-beta1", "2.9.0-BETA2"))
        assertFalse(OtaUpdateManager.isNewerVersion("2.9.0-BETA2", "2.9.0-beta1"))
    }

    @Test
    fun `permission helper floating op is 10033 and distinct from 10020`() {
        assertTrue(PermissionHelper.OP_MIUI_FLOAT_NOTIFICATION == 10033)
        assertTrue(PermissionHelper.OP_MIUI_BG_START == 10020)
        assertTrue(PermissionHelper.OP_MIUI_FLOAT_NOTIFICATION != PermissionHelper.OP_MIUI_BG_START)
    }
}
