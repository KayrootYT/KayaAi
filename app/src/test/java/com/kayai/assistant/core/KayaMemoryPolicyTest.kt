package com.kayai.assistant.core

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class KayaMemoryPolicyTest {
    @Test
    fun acceptsOrdinaryPersonalPreferences() {
        assertTrue(KayaMemoryPolicy.isSafe("User likes chai in the morning"))
        assertTrue(KayaMemoryPolicy.isSafe("Home address is near Central Park"))
    }

    @Test
    fun rejectsSecretsAndScreenDumps() {
        assertFalse(KayaMemoryPolicy.isSafe("My OTP is 482193"))
        assertFalse(KayaMemoryPolicy.isSafe("card number 4111 1111 1111 1111"))
        assertFalse(KayaMemoryPolicy.isSafe("password hunter2"))
        assertFalse(KayaMemoryPolicy.isSafe("screen text dump from banking app"))
        assertFalse(KayaMemoryPolicy.isSafe(""))
    }
}
