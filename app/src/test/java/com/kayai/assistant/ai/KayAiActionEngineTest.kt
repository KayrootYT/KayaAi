package com.kayai.assistant.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class KayAiActionEngineTest {
    @Test
    fun parsesAndStripsActionDirectives() {
        val result = KayAiActionEngine.parse(
            "WhatsApp khol rahi hoon! [[KAYA_ACTION:OPEN_APP:WhatsApp]]"
        )
        assertEquals("WhatsApp khol rahi hoon!", result.text)
        assertEquals(1, result.actions.size)
        assertEquals("OPEN_APP", result.actions.first().type)
        assertEquals("WhatsApp", result.actions.first().payload)
    }

    @Test
    fun supportsMultipleActionsInSingleReply() {
        val result = KayAiActionEngine.parse(
            "Yaad rakh liya aur alarm laga rahi hoon. [[KAYA_ACTION:REMEMBER:User name is Aman]] [[KAYA_ACTION:SET_ALARM:07:30:Wake up]]"
        )
        assertEquals("Yaad rakh liya aur alarm laga rahi hoon.", result.text)
        assertEquals(2, result.actions.size)
        assertEquals("REMEMBER", result.actions[0].type)
        assertEquals("SET_ALARM", result.actions[1].type)
    }

    @Test
    fun stripsMalformedDirectivesWithoutCrashing() {
        val result = KayAiActionEngine.parse("Done [[KAYA_ACTION:BROKEN_TAG]]")
        assertEquals("Done", result.text)
        assertTrue(result.actions.isEmpty())
    }
}
