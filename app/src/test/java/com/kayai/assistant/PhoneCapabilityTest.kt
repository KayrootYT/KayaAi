package com.kayai.assistant

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PhoneCapabilityTest {
    @Test
    fun parsesShareSheetCommands() {
        assertEquals("Hello from Kaya", PhoneActionDispatcher.parseShareText("share Hello from Kaya"))
        assertEquals("Meeting at 5", PhoneActionDispatcher.parseShareText("share kar Meeting at 5"))
        assertEquals("", PhoneActionDispatcher.parseShareText("share kar"))
        assertNull(PhoneActionDispatcher.parseShareText("alarm set karo"))
    }
}
