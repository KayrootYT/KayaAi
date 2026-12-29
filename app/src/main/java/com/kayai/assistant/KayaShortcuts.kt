package com.kayai.assistant

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.widget.RemoteViews

/** Quick Settings tile: one tap opens Kaya directly on the live Voice screen. */
class KayaTileService : TileService() {
    override fun onStartListening() {
        super.onStartListening()
        updateTile()
    }

    override fun onClick() {
        super.onClick()
        val intent = Intent(this, MainActivity::class.java)
            .putExtra(KayaOnboarding.EXTRA_OPEN_VOICE, true)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        if (Build.VERSION.SDK_INT >= 34) {
            val pending = PendingIntent.getActivity(
                this,
                0,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            startActivityAndCollapse(pending)
        } else {
            @Suppress("DEPRECATION")
            startActivityAndCollapse(intent)
        }
        updateTile()
    }

    private fun updateTile() {
        val tile = qsTile ?: return
        val active = runCatching { MayaOverlayService.isRunning }.getOrDefault(false)
        tile.state = if (active) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.label = getString(R.string.kaya_tile_label)
        tile.subtitle = if (active) "Active" else getString(R.string.kaya_tile_inactive)
        tile.icon = Icon.createWithResource(this, R.drawable.ic_kaya_notify)
        tile.updateTile()
    }
}

/** Home-screen widget: tap "Ask Kaya" to jump straight into a voice session. */
class KayaAskWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        appWidgetIds.forEach { id ->
            appWidgetManager.updateAppWidget(id, views(context))
        }
    }

    companion object {
        fun views(context: Context): RemoteViews {
            val intent = Intent(context, MainActivity::class.java)
                .putExtra(KayaOnboarding.EXTRA_OPEN_VOICE, true)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            val pending = PendingIntent.getActivity(
                context,
                100,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            return RemoteViews(context.packageName, R.layout.kaya_widget).apply {
                setOnClickPendingIntent(R.id.kaya_widget_root, pending)
            }
        }
    }
}
