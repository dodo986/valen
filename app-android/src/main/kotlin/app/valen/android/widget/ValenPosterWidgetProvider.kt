/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.android.widget

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.os.Bundle
import android.view.View
import android.widget.RemoteViews
import app.valen.android.R
import app.valen.android.ValenRuntime

/**
 * Full-bleed Cover Card Home Screen widget (2x2 / 3x3) showcasing rounded album artwork,
 * a subtle bottom scrim, title, artist, and floating play/pause + like controls.
 */
class ValenPosterWidgetProvider : AppWidgetProvider() {

    override fun onEnabled(context: Context) {
        super.onEnabled(context)
        ValenWidgetProvider.invalidatePresenceCache()
    }

    override fun onDisabled(context: Context) {
        super.onDisabled(context)
        ValenWidgetProvider.invalidatePresenceCache()
    }

    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        ValenWidgetProvider.invalidatePresenceCache()
        if (appWidgetIds.isEmpty()) return
        val views = buildViews(context)
        appWidgetIds.forEach { id -> appWidgetManager.updateAppWidget(id, views) }
    }

    override fun onAppWidgetOptionsChanged(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetId: Int,
        newOptions: Bundle,
    ) {
        appWidgetManager.updateAppWidget(appWidgetId, buildViews(context))
    }

    companion object {
        fun pushUpdate(context: Context) {
            val mgr = AppWidgetManager.getInstance(context) ?: return
            val ids = mgr.getAppWidgetIds(ComponentName(context, ValenPosterWidgetProvider::class.java))
            if (ids.isEmpty()) return
            val views = buildViews(context)
            ids.forEach { mgr.updateAppWidget(it, views) }
        }

        private fun buildViews(context: Context): RemoteViews {
            val views = RemoteViews(context.packageName, R.layout.widget_valen_poster)
            val snap = ValenRuntime.coordinatorOrNull()?.snapshot?.value
            val track = snap?.track
            val playing = snap?.isPlaying == true
            val liked = track != null && ValenRuntime.isStarted && ValenRuntime.playlists.library.isLiked(track)

            views.setTextViewText(R.id.widget_poster_title, track?.title?.ifBlank { "Valen" } ?: "Valen")
            views.setTextViewText(R.id.widget_poster_artist, track?.artist?.ifBlank { "Tap to open" } ?: "Tap to open")
            views.setImageViewResource(
                R.id.widget_poster_toggle,
                if (playing) R.drawable.ic_widget_pause_dark else R.drawable.ic_widget_play_dark,
            )
            views.setImageViewResource(
                R.id.widget_poster_like,
                if (liked) R.drawable.ic_widget_heart_filled else R.drawable.ic_widget_heart_outline,
            )

            val artEntry = WidgetArtwork.getOrLoad(context, track?.artworkUrl) {
                ValenWidgetProvider.pushUpdate(context.applicationContext)
            }
            if (artEntry != null && !artEntry.poster.isRecycled) {
                views.setImageViewBitmap(R.id.widget_poster_art, artEntry.poster)
                views.setViewVisibility(R.id.widget_poster_art, View.VISIBLE)
                views.setViewVisibility(R.id.widget_poster_fallback, View.GONE)
            } else {
                views.setViewVisibility(R.id.widget_poster_art, View.GONE)
                views.setViewVisibility(R.id.widget_poster_fallback, View.VISIBLE)
            }
            if (liked && artEntry != null) {
                views.setInt(R.id.widget_poster_like, "setColorFilter", artEntry.tintColor)
            } else {
                views.setInt(R.id.widget_poster_like, "clearColorFilter", 0)
            }

            views.setOnClickPendingIntent(R.id.widget_poster_root, ValenWidgetProvider.openAppPendingIntent(context))
            views.setOnClickPendingIntent(
                R.id.widget_poster_toggle,
                ValenWidgetProvider.commandPendingIntent(context, 12, ValenWidgetProvider.CMD_TOGGLE),
            )
            views.setOnClickPendingIntent(
                R.id.widget_poster_like,
                ValenWidgetProvider.commandPendingIntent(context, 14, ValenWidgetProvider.CMD_LIKE),
            )
            return views
        }
    }
}
