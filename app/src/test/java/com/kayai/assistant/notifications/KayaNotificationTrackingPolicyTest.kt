package com.kayai.assistant.notifications

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class KayaNotificationTrackingPolicyTest {
    @Test
    fun globalTrackingIsRequiredEvenWhenOtherGatesAreEnabled() {
        assertFalse(KayaNotificationTrackingPolicy.shouldRecord(false, true, true, true))
    }

    @Test
    fun notificationAccessIsRequired() {
        assertFalse(KayaNotificationTrackingPolicy.shouldRecord(true, false, true, true))
    }

    @Test
    fun disabledCategoryBlocksRecording() {
        assertFalse(KayaNotificationTrackingPolicy.shouldRecord(true, true, false, true))
    }

    @Test
    fun disabledAppBlocksRecording() {
        assertFalse(KayaNotificationTrackingPolicy.shouldRecord(true, true, true, false))
    }

    @Test
    fun recordingRequiresAllFourGates() {
        assertTrue(KayaNotificationTrackingPolicy.shouldRecord(true, true, true, true))
    }
}
