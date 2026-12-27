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
    fun sensitiveAppsRemainBlockedEvenWhenAllowlisted() {
        val allowEverything = setOf(
            "com.phonepe.app",
            "com.google.android.apps.nbu.paisa.user",
            "com.example.wallet",
            "com.whatsapp"
        )
        assertFalse(KayaScreenAgentPolicy.canAutomate("com.phonepe.app", allowEverything))
        assertFalse(KayaScreenAgentPolicy.canAutomate("com.google.android.apps.nbu.paisa.user", allowEverything))
        assertFalse(KayaScreenAgentPolicy.canAutomate("com.example.wallet", allowEverything))
        assertTrue(KayaScreenAgentPolicy.canAutomate("com.whatsapp", allowEverything))
        assertFalse(
            KayaScreenAgentPolicy.canAutomate(
                "com.example.finance",
                setOf("com.example.finance"),
                "My Bank Account"
            )
        )
    }
}
