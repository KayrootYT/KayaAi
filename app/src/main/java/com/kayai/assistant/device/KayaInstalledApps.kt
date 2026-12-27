package com.kayai.assistant.device

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import java.util.Locale

data class KayaInstalledApp(
    val label: String,
    val packageName: String,
    val versionName: String?,
    val versionCode: Long,
    val isSystemApp: Boolean,
    val isEnabled: Boolean,
    val hasLaunchIntent: Boolean,
    val firstInstallTime: Long?,
    val lastUpdateTime: Long?,
)

enum class KayaBankingCategory { BANK, UPI, WALLET, CARD_PAYMENT, FINANCE }

/**
 * Banking/UPI app detection.
 * [EXACT_KNOWN] = package identity we are confident about (still only a package match,
 * not an official verification claim). Everything else is a category guess from
 * package/label keywords and is labelled as such in the UI.
 */
object KayaBankingApps {
    val EXACT_KNOWN: Map<String, Pair<KayaBankingCategory, String>> = mapOf(
        "com.phonepe.app" to (KayaBankingCategory.UPI to "PhonePe"),
        "com.paytm.android.app" to (KayaBankingCategory.UPI to "Paytm"),
        "com.google.android.apps.nipona" to (KayaBankingCategory.UPI to "Google Pay"),
        "com.google.android.apps.nbu.paisa.user" to (KayaBankingCategory.UPI to "Google Pay"),
        "com.google.android.apps.googlepay" to (KayaBankingCategory.UPI to "Google Pay"),
        "com.amazon.mShop.android.shopping" to (KayaBankingCategory.WALLET to "Amazon (Pay)"),
        "in.amazon.mShop.android.shopping" to (KayaBankingCategory.WALLET to "Amazon (Pay)"),
    )

    private val KEYWORDS = listOf(
        "bank", "bharat", "bhim", "upi", "paytm", "phonepe", "gpay", "yono", "sbi", "hdfc", "icici",
        "axis", "kotak", "federal", "pnb", "canara", "baroda", "idbi", "indusind", "rbl", "yesbank",
        "bandhan", "idfc", "jupiter", "fi.money", "slice", "wallet", "payzap", "freecharge", "mobikwik",
        "creditcard", "credit-card", "ru_pay", "csam", "fintech",
    )

    fun classify(packageName: String, label: String): Pair<KayaBankingCategory, Boolean>? {
        EXACT_KNOWN[packageName]?.let { (category, _) -> return category to true }
        val haystack = (packageName + " " + label).lowercase(Locale.ROOT)
        if (KEYWORDS.none { it in haystack }) return null
        val category = when {
            "upi" in haystack || "bhim" in haystack || "paytm" in haystack || "phonepe" in haystack -> KayaBankingCategory.UPI
            "wallet" in haystack || "payzap" in haystack || "mobikwik" in haystack -> KayaBankingCategory.WALLET
            "card" in haystack -> KayaBankingCategory.CARD_PAYMENT
            "bank" in haystack || listOf("sbi", "hdfc", "icici", "axis", "kotak", "federal", "pnb", "canara", "baroda", "idbi", "indusind", "rbl", "yesbank", "bandhan", "idfc").any { it in haystack } -> KayaBankingCategory.BANK
            else -> KayaBankingCategory.FINANCE
        }
        return category to false
    }

    const val PREFS = "kayai_banking_pins"
    fun pinnedPackages(context: Context): Set<String> =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getStringSet("pinned", emptySet()).orEmpty()

    fun setPinned(context: Context, packageName: String, pinned: Boolean) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val next = pinnedPackages(context).toMutableSet()
        if (pinned) next.add(packageName) else next.remove(packageName)
        prefs.edit().putStringSet("pinned", next).apply()
    }
}

/** Real installed-app inventory via PackageManager (visibility rules respected). */
object KayaInstalledAppsScanner {
    fun scan(context: Context, query: String = "", bankOnly: Boolean = false): List<KayaInstalledApp> {
        val pm = context.packageManager
        val packages = runCatching {
            if (android.os.Build.VERSION.SDK_INT >= 33) {
                pm.getInstalledPackages(PackageManager.PackageInfoFlags.of(PackageManager.GET_META_DATA.toLong()))
            } else {
                @Suppress("DEPRECATION")
                pm.getInstalledPackages(PackageManager.GET_META_DATA)
            }
        }.getOrDefault(emptyList())

        val q = query.trim().lowercase(Locale.ROOT)
        return packages.mapNotNull { info ->
            val appInfo: ApplicationInfo = info.applicationInfo ?: return@mapNotNull null
            val label = runCatching { pm.getApplicationLabel(appInfo).toString() }.getOrDefault(info.packageName)
            val hasLaunch = pm.getLaunchIntentForPackage(info.packageName) != null
            val app = KayaInstalledApp(
                label = label,
                packageName = info.packageName,
                versionName = info.versionName,
                versionCode = if (android.os.Build.VERSION.SDK_INT >= 28) info.longVersionCode else @Suppress("DEPRECATION") info.versionCode.toLong(),
                isSystemApp = (appInfo.flags and ApplicationInfo.FLAG_SYSTEM) != 0,
                isEnabled = appInfo.enabled,
                hasLaunchIntent = hasLaunch,
                firstInstallTime = info.firstInstallTime.takeIf { it > 0 },
                lastUpdateTime = info.lastUpdateTime.takeIf { it > 0 },
            )
            if (bankOnly && KayaBankingApps.classify(app.packageName, app.label) == null) return@mapNotNull null
            if (q.isNotBlank() && q !in app.label.lowercase(Locale.ROOT) && q !in app.packageName.lowercase(Locale.ROOT)) return@mapNotNull null
            app
        }.sortedWith(compareBy({ it.label.lowercase(Locale.ROOT) }, { it.packageName }))
    }

    fun launchApp(context: Context, packageName: String): Boolean {
        val intent = context.packageManager.getLaunchIntentForPackage(packageName) ?: return false
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return runCatching { context.startActivity(intent); true }.getOrDefault(false)
    }

    fun openAppDetails(context: Context, packageName: String) {
        val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
            data = Uri.parse("package:$packageName")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching { context.startActivity(intent) }
    }

    /** Opens Android's own uninstall confirmation — Kaya never uninstalls silently. */
    fun requestUninstall(context: Context, packageName: String) {
        val intent = Intent(Intent.ACTION_DELETE).apply {
            data = Uri.parse("package:$packageName")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching { context.startActivity(intent) }
    }

    /** Brand icon for single-component intents is in manifest <queries>; this guards launcher visibility. */
    fun launcherComponent(context: Context, packageName: String): ComponentName? =
        context.packageManager.getLaunchIntentForPackage(packageName)?.component
}

enum class KayaIssueSeverity { INFO, WARNING, CRITICAL }

data class KayaDeviceIssue(
    val id: String,
    val title: String,
    val severity: KayaIssueSeverity,
    val detail: String,
    val recommendation: String,
    /** Settings action to open for a user-approved fix, or null when guidance only. */
    val settingsAction: String? = null,
    val openBrightnessFix: Boolean = false,
)

/** Pure diagnostics over a real snapshot. No invented causes: thresholds only. */
object KayaDeviceDiagnostics {
    fun analyze(s: KayaDeviceSnapshot): List<KayaDeviceIssue> {
        val issues = mutableListOf<KayaDeviceIssue>()
        val totalStorage = s.storageTotalBytes
        val availStorage = s.storageAvailableBytes
        if (totalStorage != null && availStorage != null && totalStorage > 0) {
            val freePct = (availStorage * 100 / totalStorage).toInt()
            when {
                freePct < 5 -> issues += KayaDeviceIssue(
                    "storage_critical", "Storage lagbhag bhara hua hai", KayaIssueSeverity.CRITICAL,
                    "Sirf $freePct% jagah bachi hai (${KayaDeviceAwareness.formatBytes(availStorage)} free).",
                    "Badi files/photos khud chun kar hatao ya storage settings kholo. Kaya dusre apps ki private files khud nahi hategi.",
                    settingsAction = Settings.ACTION_INTERNAL_STORAGE_SETTINGS,
                )
                freePct < 12 -> issues += KayaDeviceIssue(
                    "storage_low", "Storage kam ho raha hai", KayaIssueSeverity.WARNING,
                    "$freePct% jagah bachi hai (${KayaDeviceAwareness.formatBytes(availStorage)} free).",
                    "Storage settings kholo aur user-selected cleanup karo.",
                    settingsAction = Settings.ACTION_INTERNAL_STORAGE_SETTINGS,
                )
            }
        }
        val temp = s.batteryTempC
        if (temp != null && temp >= 45f) {
            issues += KayaDeviceIssue(
                "battery_hot", "Phone garam hai (battery ${temp}°C)", KayaIssueSeverity.CRITICAL,
                "Battery ka temperature zyada hai.",
                "Phone ko thanda jagah rakho, charging/bhari kaam roko. Zyada garam rahe to official support se check karwao.",
            )
        } else if (temp != null && temp >= 40f) {
            issues += KayaDeviceIssue(
                "battery_warm", "Phone garam ho raha hai (battery ${temp}°C)", KayaIssueSeverity.WARNING,
                "Battery ka temperature badha hua hai.",
                "Thodi der bhari kaam roko aur phone ko thanda hone do.",
            )
        }
        val thermal = s.thermalStatus
        if (thermal != null && thermal !in listOf("None", "Unknown")) {
            val severe = thermal in listOf("Severe", "Critical", "Emergency", "Shutdown")
            issues += KayaDeviceIssue(
                "thermal", "Thermal status: $thermal", if (severe) KayaIssueSeverity.CRITICAL else KayaIssueSeverity.WARNING,
                "System ne thermal throttling/report kiya hai.",
                "Bhari kaam roko, phone ko thandi hawa mein rakho; brightness ghataane se bhi madad mil sakti hai.",
                openBrightnessFix = severe,
            )
        }
        val totalRam = s.ramTotalBytes
        val availRam = s.ramAvailableBytes
        if (totalRam != null && availRam != null && totalRam > 0) {
            val freePct = (availRam * 100 / totalRam).toInt()
            if (freePct < 12 || s.ramLowMemory == true) {
                issues += KayaDeviceIssue(
                    "ram_low", "Memory pressure zyada hai", KayaIssueSeverity.WARNING,
                    "Sirf $freePct% RAM free dikh rahi hai (system metric).",
                    "Pehle se khule bhari apps khud band karo. Kaya dusre apps ko force-stop nahi karti aur RAM-clean ka jhootha daava nahi karti.",
                )
            }
        }
        val cpu = s.cpuUsagePercent
        if (cpu != null && cpu >= 85f) {
            issues += KayaDeviceIssue(
                "cpu_high", "CPU usage zyada hai ($cpu%)", KayaIssueSeverity.WARNING,
                "Measured CPU usage zyada hai (sampled).",
                "Thodi der bhari kaam roko; zyada der rahe to background apps ki list dekho.",
            )
        }
        val level = s.batteryLevelPercent
        if (level != null && level < 15 && s.batteryCharging != true) {
            issues += KayaDeviceIssue(
                "battery_low", "Battery kam hai ($level%)", KayaIssueSeverity.WARNING,
                "Phone charging par nahi hai.",
                "Charger lagao. Chaaho to battery saver settings khol sakte ho.",
                settingsAction = Settings.ACTION_BATTERY_SAVER_SETTINGS,
            )
        }
        if (s.networkType != null && s.networkValidated == false) {
            issues += KayaDeviceIssue(
                "network_unvalidated", "Internet connectivity pakki nahi hai", KayaIssueSeverity.INFO,
                "Active network mila lekin validated nahi hai (captive portal ya kamzor signal ho sakta hai).",
                "Wi-Fi/data settings khol kar connection check karo.",
                settingsAction = Settings.ACTION_WIFI_SETTINGS,
            )
        }
        if (s.brightnessPercent != null && s.brightnessPercent > 85 && s.batteryLevelPercent != null && s.batteryLevelPercent < 30) {
            issues += KayaDeviceIssue(
                "brightness_high", "Brightness zyada hai battery kam ke saath", KayaIssueSeverity.INFO,
                "Brightness ${s.brightnessPercent}% hai aur battery ${s.batteryLevelPercent}% hai.",
                "Brightness ghataane se battery bachegi — chaaho to main abhi kam kar dun (permission mile to).",
                openBrightnessFix = true,
            )
        }
        if (issues.isEmpty()) {
            issues += KayaDeviceIssue(
                "all_ok", "Koi badi dikkat nahi mili", KayaIssueSeverity.INFO,
                "Jo metrics available the, unmein koi warning/critical threshold cross nahi hua.",
                "Kuch karne ki zaroorat nahi. Refresh karke dobara check kar sakte ho.",
            )
        }
        return issues
    }
}
