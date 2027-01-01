package com.kayai.assistant.device

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class KayaScreenTargetPolicyTest {
    @Test
    fun acceptsNormalOnScreenControlBounds() {
        assertTrue(KayaScreenTargetPolicy.isSafeTarget(40, 120, 320, 190, 400, 800))
    }

    @Test
    fun rejectsInvalidOrOffscreenBounds() {
        assertFalse(KayaScreenTargetPolicy.isSafeTarget(-1, 20, 100, 80, 400, 800))
        assertFalse(KayaScreenTargetPolicy.isSafeTarget(20, 20, 420, 80, 400, 800))
        assertFalse(KayaScreenTargetPolicy.isSafeTarget(20, 20, 19, 80, 400, 800))
        assertFalse(KayaScreenTargetPolicy.isSafeTarget(20, 20, 25, 80, 400, 800))
        assertFalse(KayaScreenTargetPolicy.isSafeTarget(0, 0, 400, 800, 0, 800))
    }

    @Test
    fun rejectsOversizedContainerTargets() {
        assertFalse(KayaScreenTargetPolicy.isSafeTarget(0, 0, 400, 700, 400, 800))
    }
}
