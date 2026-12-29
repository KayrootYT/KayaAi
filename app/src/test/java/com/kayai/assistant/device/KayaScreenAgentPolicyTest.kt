package com.kayai.assistant.device

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class KayaScreenAgentPolicyTest {
    @Test
    fun normalAppsAreAllowedByDefaultAndOnlyBlockedWhenListed() {
        assertTrue(KayaScreenAgentPolicy.canAutomate("com.whatsapp", emptySet()))
        assertTrue(KayaScreenAgentPolicy.canAutomate("com.android.chrome", emptySet()))
        assertFalse(KayaScreenAgentPolicy.canAutomate("com.whatsapp", setOf("com.whatsapp")))
        assertFalse(KayaScreenAgentPolicy.canAutomate("", emptySet()))
    }

    @Test
    fun sensitiveAppsRemainBlockedEvenWhenNotInBlocklist() {
        val blocked = setOf("com.whatsapp")
        assertFalse(KayaScreenAgentPolicy.canAutomate("com.phonepe.app", emptySet()))
        assertFalse(KayaScreenAgentPolicy.canAutomate("com.google.android.apps.nbu.paisa.user", emptySet()))
        assertFalse(KayaScreenAgentPolicy.canAutomate("com.example.wallet", emptySet()))
        assertTrue(KayaScreenAgentPolicy.canAutomate("com.whatsapp", emptySet()))
        assertFalse(KayaScreenAgentPolicy.canAutomate("com.whatsapp", blocked))
        assertFalse(
            KayaScreenAgentPolicy.canAutomate(
                "com.example.finance",
                emptySet(),
                "My Bank Account"
            )
        )
    }
}
