package com.kayai.assistant.notifications

import android.provider.Settings
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class NotificationEventStoreTest {
    private val context get() = RuntimeEnvironment.getApplication()

    @Before
    fun setUp() {
        context.getSharedPreferences("kayai_notification_activity", 0).edit().clear().commit()
        setNotificationAccess(true)
    }

    @After
    fun tearDown() {
        context.getSharedPreferences("kayai_notification_activity", 0).edit().clear().commit()
        Settings.Secure.putString(context.contentResolver, "enabled_notification_listeners", null)
    }

    private fun setNotificationAccess(enabled: Boolean) {
        val component = context.packageName + "/" + KayAiNotificationListener::class.java.name
        Settings.Secure.putString(
            context.contentResolver,
            "enabled_notification_listeners",
            if (enabled) component else ""
        )
    }

    @Test
    fun monitoringAndAppCategoryFiltersPersistInSharedPreferences() {
        assertFalse(NotificationEventStore.isMonitoringEnabled(context))
        NotificationEventStore.setMonitoringEnabled(context, true)
        NotificationEventStore.setCategoryEnabled(context, "message", false)
        NotificationEventStore.setAppEnabled(context, "com.example.chat", false)

        assertTrue(NotificationEventStore.isMonitoringEnabled(context))
        assertFalse(NotificationEventStore.isCategoryEnabled(context, "message"))
        assertFalse(NotificationEventStore.isAppEnabled(context, "com.example.chat"))
        assertTrue(NotificationEventStore.isCategoryEnabled(context, "call"))
        assertTrue(NotificationEventStore.isAppEnabled(context, "com.example.other"))
    }

    @Test
    fun revokedNotificationAccessStopsRecordingButKeepsUserOptIn() {
        NotificationEventStore.setMonitoringEnabled(context, true)
        NotificationEventStore.record(context, "com.example.chat", "message", 1_700_000_000_000L)
        assertEquals(1, NotificationEventStore.all(context).size)

        setNotificationAccess(false)
        NotificationEventStore.record(context, "com.example.chat", "message", 1_700_000_001_000L)

        assertTrue(NotificationEventStore.isMonitoringEnabled(context))
        assertEquals(1, NotificationEventStore.all(context).size)
    }

    @Test
    fun historyIsMetadataOnlyAndClearRemovesEventsWithoutResettingPreferences() {
        NotificationEventStore.setMonitoringEnabled(context, true)
        NotificationEventStore.record(context, "com.example.chat", "message", 1_700_000_000_000L)
        val raw = context.getSharedPreferences("kayai_notification_activity", 0)
            .getString("events", "").orEmpty()

        assertTrue(raw.contains("com.example.chat"))
        assertTrue(raw.contains("message"))
        assertFalse(raw.contains("private message body"))
        assertFalse(raw.contains("123456"))

        NotificationEventStore.clear(context)
        assertTrue(NotificationEventStore.all(context).isEmpty())
        assertTrue(NotificationEventStore.isMonitoringEnabled(context))
    }

    @Test
    fun historyDropsExpiredEventsAndCapsAtFiftyEntries() {
        NotificationEventStore.setMonitoringEnabled(context, true)
        val now = 1_750_000_000_000L
        NotificationEventStore.record(context, "com.example.old", "message", now - 8L * 24 * 60 * 60 * 1_000)
        for (index in 0 until 55) {
            NotificationEventStore.record(context, "com.example.app$index", "notification", now + index)
        }

        val events = NotificationEventStore.all(context)
        assertEquals(50, events.size)
        assertFalse(events.any { it.packageName == "com.example.old" })
    }
}
