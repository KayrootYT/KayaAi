package com.kayai.assistant.device

/** Severity of a diagnosed device issue. */
enum class KayaIssueSeverity {
    INFO, WARNING, CRITICAL,
}

/** A single diagnosed issue. */
data class KayaIssue(
    val id: String,
    val severity: KayaIssueSeverity,
    val message: String = "",
)

/**
 * Diagnoses device health issues from a snapshot.
 * Returns a list of issues; empty or ["all_ok"] means the device is healthy.
 */
object KayaDeviceDiagnostics {

    private const val STORAGE_CRITICAL_PCT = 5.0   // below 5% free → critical
    private const val BATTERY_HOT_C = 45.0f        // above 45°C → hot
    private const val RAM_LOW_PCT = 15.0           // below 15% free RAM → low

    fun analyze(snapshot: KayaDeviceSnapshot): List<KayaIssue> {
        val issues = mutableListOf<KayaIssue>()

        // Storage check
        val total = snapshot.storageTotalBytes ?: 0L
        val available = snapshot.storageAvailableBytes ?: 0L
        val storageFreePct = if (total > 0L) available.toDouble() / total * 100.0 else 100.0
        if (storageFreePct < STORAGE_CRITICAL_PCT) {
            issues += KayaIssue(
                id = "storage_critical",
                severity = KayaIssueSeverity.CRITICAL,
                message = "Storage critically low: ${"%.1f".format(storageFreePct)}% free.",
            )
        }

        // Battery temperature check
        val temp = snapshot.batteryTempC ?: 0f
        if (temp >= BATTERY_HOT_C) {
            issues += KayaIssue(
                id = "battery_hot",
                severity = KayaIssueSeverity.CRITICAL,
                message = "Battery temperature $temp°C is too high.",
            )
        }

        // Thermal check
        val thermal = snapshot.thermalStatus ?: "None"
        if (thermal.lowercase() in setOf("severe", "critical", "throttling")) {
            issues += KayaIssue(
                id = "thermal",
                severity = KayaIssueSeverity.CRITICAL,
                message = "Thermal status: $thermal.",
            )
        }

        // RAM low check
        val ramTotal = snapshot.ramTotalBytes ?: 0L
        val ramAvailable = snapshot.ramAvailableBytes ?: 0L
        val ramFreePct = if (ramTotal > 0L) ramAvailable.toDouble() / ramTotal * 100.0 else 100.0
        if (ramFreePct < RAM_LOW_PCT && !(snapshot.ramLowMemory ?: false)) {
            issues += KayaIssue(
                id = "ram_low",
                severity = KayaIssueSeverity.WARNING,
                message = "RAM running low: ${"%.1f".format(ramFreePct)}% free.",
            )
        }

        // Battery saver
        if (snapshot.batterySaverOn ?: false) {
            issues += KayaIssue(
                id = "battery_saver",
                severity = KayaIssueSeverity.INFO,
                message = "Battery saver is on.",
            )
        }

        // Network
        if (!(snapshot.networkValidated ?: true)) {
            issues += KayaIssue(
                id = "network_invalid",
                severity = KayaIssueSeverity.WARNING,
                message = "Network connectivity not validated.",
            )
        }

        // VPN active
        if (snapshot.vpnActive ?: false) {
            issues += KayaIssue(
                id = "vpn_active",
                severity = KayaIssueSeverity.INFO,
                message = "VPN is active.",
            )
        }

        return if (issues.isEmpty()) {
            listOf(KayaIssue(id = "all_ok", severity = KayaIssueSeverity.INFO, message = "All device parameters normal."))
        } else issues
    }
}
