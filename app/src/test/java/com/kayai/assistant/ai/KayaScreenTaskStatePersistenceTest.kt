package com.kayai.assistant.ai

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class KayaScreenTaskStatePersistenceTest {
    private val context get() = RuntimeEnvironment.getApplication()
    private val prefs get() = context.getSharedPreferences("kayai_screen_task_state", 0)

    @Before
    fun setUp() {
        prefs.edit().clear().commit()
        KayaScreenTaskState.clear()
    }

    @After
    fun tearDown() {
        KayaScreenTaskState.clear()
        prefs.edit().clear().commit()
    }

    @Test
    fun clearingActionHistoryPersistsIdleStateAcrossRestore() {
        KayaScreenTaskState.startTask("Review current screen", 2)
        KayaScreenTaskState.recordAudit("Opened settings")
        KayaScreenTaskState.persist(context)
        assertEquals("Running", prefs.getString("status", ""))

        KayaScreenTaskState.clear()
        KayaScreenTaskState.persist(context)

        assertEquals("Idle", prefs.getString("status", ""))
        KayaScreenTaskState.restore(context)
        assertEquals("Idle", KayaScreenTaskState.snapshot().status)
        assertTrue(KayaScreenTaskState.snapshot().audit.isEmpty())
        assertTrue(prefs.getString("audit", "").isNullOrBlank())
    }
}
