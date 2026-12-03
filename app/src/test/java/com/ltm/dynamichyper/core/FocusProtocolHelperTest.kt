package com.ltm.dynamichyper.core

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FocusProtocolHelperTest {

    @Test
    fun `enables promoted live updates on China ROM SDK 36+ for event islands`() {
        assertTrue(
            FocusProtocolHelper.shouldAttachPromotedLiveUpdate(
                enablePromotedLiveUpdate = true,
                isChinaRom = true,
                sdkInt = 36
            )
        )
        assertFalse(
            FocusProtocolHelper.shouldAttachPromotedLiveUpdate(
                enablePromotedLiveUpdate = false,
                isChinaRom = true,
                sdkInt = 36
            )
        )
        assertFalse(
            FocusProtocolHelper.shouldAttachPromotedLiveUpdate(
                enablePromotedLiveUpdate = true,
                isChinaRom = false,
                sdkInt = 36
            )
        )
        assertFalse(
            FocusProtocolHelper.shouldAttachPromotedLiveUpdate(
                enablePromotedLiveUpdate = true,
                isChinaRom = true,
                sdkInt = 35
            )
        )
    }
}
