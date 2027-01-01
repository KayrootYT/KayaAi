package com.kayai.assistant.notifications

/**
 * Pure policy for metadata collection. Explicit opt-in, Notification Access,
 * and both filters are required; filters can only further restrict collection.
 */
internal object KayaNotificationTrackingPolicy {
    fun shouldRecord(
        monitoringEnabled: Boolean,
        notificationAccessEnabled: Boolean,
        categoryEnabled: Boolean,
        appEnabled: Boolean,
    ): Boolean = monitoringEnabled &&
        notificationAccessEnabled &&
        categoryEnabled &&
        appEnabled
}
