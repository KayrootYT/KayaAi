package com.kayai.assistant.device

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class KayaScreenAgentPolicyTest {
    @Test
    fun automationRequiresExplicitPerAppOptIn() {
        assertTrue(KayaScreenAgentPolicy.canAutomate("com.whatsapp", setOf("com.whatsapp")))
        assertFalse(KayaScreenAgentPolicy.canAutomate("com.whatsapp", emptySet()))
        assertFalse(KayaScreenAgentPolicy.canAutomate("", setOf("")))
    }

    @Test
    fun knownPaymentPackagesAreBlockedEvenWhenAllowlisted() {
        val allowEverything = setOf(
            "com.phonepe.app",
            "com.google.android.apps.nbu.paisa.user",
            "com.google.android.apps.nipona",
            "com.google.android.apps.googlepay",
            "com.paytm.android.app",
            "com.example.wallet",
            "com.whatsapp"
        )
        listOf(
            "com.phonepe.app",
            "com.google.android.apps.nbu.paisa.user",
            "com.google.android.apps.nipona",
            "com.google.android.apps.googlepay",
            "com.paytm.android.app",
            "com.example.wallet"
        ).forEach { packageName ->
            assertFalse("$packageName must remain blocked", KayaScreenAgentPolicy.canAutomate(packageName, allowEverything))
        }
        assertTrue(KayaScreenAgentPolicy.canAutomate("com.whatsapp", allowEverything))
    }

    @Test
    fun financeAppsAreBlockedByVisibleAppLabelToo() {
        assertFalse(
            KayaScreenAgentPolicy.canAutomate(
                "com.example.finance",
                setOf("com.example.finance"),
                "My Bank Account"
            )
        )
    }

    @Test
    fun sensitivePackageMatchingIsCaseInsensitiveAndRejectsBlankNames() {
        assertTrue(KayaScreenAgentPolicy.isSensitivePackage("COM.GOOGLE.ANDROID.APPS.NBU.PAISA.USER"))
        assertFalse(KayaScreenAgentPolicy.canAutomate("   ", setOf("   ")))
    }
}
