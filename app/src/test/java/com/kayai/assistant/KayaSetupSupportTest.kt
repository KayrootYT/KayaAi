package com.kayai.assistant

import org.junit.Assert.assertEquals
import org.junit.Test

class KayaSetupSupportTest {
    @Test
    fun samsungGetsSamsungSpecificAccessGuide() {
        assertEquals(KayaAccessGuide.SAMSUNG, KayaAccessGuide.select("SAMSUNG", "samsung"))
        assertEquals(KayaAccessGuide.SAMSUNG, KayaAccessGuide.select("unknown", "Samsung"))
        assertEquals(KayaAccessGuide.ANDROID, KayaAccessGuide.select("Google", "google"))
        assertEquals(KayaAccessGuide.ANDROID, KayaAccessGuide.select("unknown", "unknown"))
        assertEquals(
            "Settings → Accessibility → Installed apps → KayaAi → On",
            KayaAccessGuide.SAMSUNG.pathLabel(),
        )
        assertEquals(
            "Settings → Accessibility → Downloaded apps → KayaAi → On",
            KayaAccessGuide.ANDROID.pathLabel(),
        )
    }

    @Test
    fun connectedServiceStartsImmediatelyAndOnlyOnce() {
        val wait = KayaControlsWait().apply { begin(100) }
        assertEquals(KayaControlsWait.Result.READY, wait.advance(100, connected = true, enabled = true))
        assertEquals(KayaControlsWait.Result.IDLE, wait.advance(101, connected = true, enabled = true))
    }

    @Test
    fun enabledServiceResumesAfterRebind() {
        val wait = KayaControlsWait().apply { begin(100) }
        assertEquals(KayaControlsWait.Result.WAIT, wait.advance(100, connected = false, enabled = true))
        val restored = KayaControlsWait(wait.deadline)
        assertEquals(KayaControlsWait.Result.WAIT, restored.advance(350, connected = false, enabled = true))
        assertEquals(KayaControlsWait.Result.READY, restored.advance(400, connected = true, enabled = true))
        assertEquals(KayaControlsWait.Result.IDLE, restored.advance(500, connected = true, enabled = true))
    }

    @Test
    fun disabledServiceNeedsSetupEvenIfPreviouslyEnabled() {
        val wait = KayaControlsWait().apply { begin(100) }
        assertEquals(KayaControlsWait.Result.WAIT, wait.advance(100, connected = false, enabled = true))
        assertEquals(KayaControlsWait.Result.ENABLE, wait.advance(110, connected = false, enabled = false))
        assertEquals(KayaControlsWait.Result.IDLE, wait.advance(120, connected = true, enabled = true))
    }

    @Test
    fun repeatedCallbacksDoNotExtendWaitOrStartAfterTimeout() {
        val wait = KayaControlsWait().apply { begin(100) }
        val deadline = wait.deadline
        assertEquals(KayaControlsWait.Result.WAIT, wait.advance(deadline - 1, connected = false, enabled = true))
        assertEquals(KayaControlsWait.Result.TIMEOUT, wait.advance(deadline, connected = false, enabled = true))
        assertEquals(KayaControlsWait.Result.IDLE, wait.advance(deadline + 1, connected = true, enabled = true))
        wait.begin(deadline + 2)
        assertEquals(KayaControlsWait.Result.READY, wait.advance(deadline + 2, connected = true, enabled = true))
    }
}
