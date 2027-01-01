package com.kayai.assistant.notifications

/**
 * Pure policy for metadata collection. Global opt-in is mandatory; app and
 * category filters can only further restrict collection, never enable it.
 */
internal object KayaNotificationTrackingPolicy {
    fun shouldRecord(
        monitoringEnabled: Boolean,
        categoryEnabled: Boolean,
        appEnabled: Boolean,
    ): Boolean = monitoringEnabled && categoryEnabled && appEnabled
}
