package com.kayai.assistant.notifications

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class KayaNotificationTrackingPolicyTest {
    @Test
    fun globalTrackingIsRequiredEvenWhenFiltersAreEnabled() {
        assertFalse(
            KayaNotificationTrackingPolicy.shouldRecord(
                monitoringEnabled = false,
                categoryEnabled = true,
                appEnabled = true,
            )
        )
    }

    @Test
    fun disabledCategoryBlocksRecording() {
        assertFalse(
            KayaNotificationTrackingPolicy.shouldRecord(
                monitoringEnabled = true,
                categoryEnabled = false,
                appEnabled = true,
            )
        )
    }

    @Test
    fun disabledAppBlocksRecording() {
        assertFalse(
            KayaNotificationTrackingPolicy.shouldRecord(
                monitoringEnabled = true,
                categoryEnabled = true,
                appEnabled = false,
            )
        )
    }

    @Test
    fun recordingRequiresAllThreeGates() {
        assertTrue(
            KayaNotificationTrackingPolicy.shouldRecord(
                monitoringEnabled = true,
                categoryEnabled = true,
                appEnabled = true,
            )
        )
    }
}
