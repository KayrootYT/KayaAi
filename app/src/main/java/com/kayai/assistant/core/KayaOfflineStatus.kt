package com.kayai.assistant.core

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities

/** Honest offline/online status and which features remain available offline. */
internal object KayaOfflineStatus {
    data class Status(
        val online: Boolean,
        val offlineAvailable: List<String>,
        val needsNetwork: List<String>,
    )

    fun snapshot(context: Context): Status {
        val cm = context.applicationContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        val net = cm?.activeNetwork
        val caps = net?.let { runCatching { cm.getNetworkCapabilities(it) }.getOrNull() }
        val online = caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true &&
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
        return Status(
            online = online,
            offlineAvailable = listOf(
                "Alarm / reminder / torch / volume",
                "Saved memories & local skills",
                "Cached chat history",
                "Last cached weather & IMD warnings (marked stale)",
                "Screen Agent on supported apps (Accessibility ON)",
            ),
            needsNetwork = listOf(
                "Cloud AI brain responses",
                "Fresh Open-Meteo weather & IMD warnings",
                "Web search",
                "Cloud vision fallback for icons/WebViews",
            ),
        )
    }
}
