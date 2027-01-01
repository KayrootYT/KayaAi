package com.kayai.assistant.device

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ScreenCapturePolicyTest {
    @Test
    fun sensitivePackagesAreExcludedFromCapture() {
        assertTrue(KayaScreenCapture.isSensitivePackage("com.phonepe.app"))
        assertTrue(KayaScreenCapture.isSensitivePackage("com.example.bank"))
        assertTrue(KayaScreenCapture.isSensitivePackage("com.google.android.apps.authenticator2"))
        assertTrue(KayaScreenCapture.isSensitivePackage("in.upi.payment"))
        assertFalse(KayaScreenCapture.isSensitivePackage("com.google.android.apps.maps"))
        assertFalse(KayaScreenCapture.isSensitivePackage("com.dominos.android"))
    }
}
