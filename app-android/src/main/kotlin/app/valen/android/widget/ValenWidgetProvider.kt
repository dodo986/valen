/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.android.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import app.valen.android.MainActivity
import app.valen.android.R
import app.valen.android.ValenRuntime
import kotlinx.coroutines.launch

/**
 * Pure-black OLED adaptive Home Screen widget (2x2, 4x1, 4x2).
 * Does zero work when no widget instances are placed, and scopes all actions
 * by [Context.getPackageName] so side-by-side test installs never collide.
 */
class ValenWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        if (appWidgetIds.isEmpty()) return
        appWidgetIds.forEach { id ->
            appWidgetManager.updateAppWidget(id, buildViews(context))
        }
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        val actionName = intent.action ?: return
        if (actionName != action(context)) return
        val cmd = intent.getStringExtra(EXTRA_CMD) ?: return
        val scope = ValenRuntime.scopeOrNull() ?: return
        val coordinator = ValenRuntime.coordinatorOrNull() ?: return
        scope.launch {
            when (cmd) {
                CMD_PREV -> coordinator.previous()
                CMD_TOGGLE -> coordinator.toggle()
                CMD_NEXT -> coordinator.next()
            }
            pushUpdate(context)
        }
    }

    companion object {
        private const val EXTRA_CMD = "cmd"
        private const val CMD_PREV = "prev"
        private const val CMD_TOGGLE = "toggle"
        private const val CMD_NEXT = "next"

        private fun action(context: Context): String = "${context.packageName}.WIDGET_ACTION"

        fun pushUpdate(context: Context) {
            val mgr = AppWidgetManager.getInstance(context) ?: return
            val ids = mgr.getAppWidgetIds(ComponentName(context, ValenWidgetProvider::class.java))
            if (ids.isEmpty()) return
            val views = buildViews(context)
            ids.forEach { mgr.updateAppWidget(it, views) }
        }

        private fun buildViews(context: Context): RemoteViews {
            val views = RemoteViews(context.packageName, R.layout.widget_valen)
            val snap = ValenRuntime.coordinatorOrNull()?.snapshot?.value
            val track = snap?.track
            views.setTextViewText(R.id.widget_title, track?.title ?: "Valen")
            views.setTextViewText(R.id.widget_artist, track?.artist ?: "Tap to open player")
            views.setImageViewResource(
                R.id.widget_toggle,
                if (snap?.isPlaying == true) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play,
            )

            val launchIntent = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
                putExtra("route", "nowPlaying")
            }
            val openPi = PendingIntent.getActivity(
                context, 0, launchIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            views.setOnClickPendingIntent(R.id.widget_root, openPi)
            views.setOnClickPendingIntent(R.id.widget_prev, cmdPi(context, 1, CMD_PREV))
            views.setOnClickPendingIntent(R.id.widget_toggle, cmdPi(context, 2, CMD_TOGGLE))
            views.setOnClickPendingIntent(R.id.widget_next, cmdPi(context, 3, CMD_NEXT))
            return views
        }

        private fun cmdPi(context: Context, code: Int, cmd: String): PendingIntent {
            val i = Intent(context, ValenWidgetProvider::class.java).apply {
                action = action(context)
                putExtra(EXTRA_CMD, cmd)
            }
            return PendingIntent.getBroadcast(
                context, code, i,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
        }
    }
}
