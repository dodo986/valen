/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.android.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.RemoteViews
import app.valen.android.MainActivity
import app.valen.android.R
import app.valen.android.ValenRuntime
import app.valen.core.RadioStation
import app.valen.host.android.AndroidPlayback
import kotlinx.coroutines.launch

/**
 * Adaptive dark-obsidian Home Screen widget supporting Compact (2x1–4x1), Medium (4x2),
 * and Expanded (4x3+ with tappable Up Next rows) sizes.
 *
 * Does zero work when no widget instances are placed, and scopes all broadcast actions
 * by [Context.getPackageName] so side-by-side debug/release installs never collide.
 */
class ValenWidgetProvider : AppWidgetProvider() {

    override fun onEnabled(context: Context) {
        super.onEnabled(context)
        invalidatePresenceCache()
    }

    override fun onDisabled(context: Context) {
        super.onDisabled(context)
        invalidatePresenceCache()
    }

    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        invalidatePresenceCache()
        if (appWidgetIds.isEmpty()) return
        appWidgetIds.forEach { id ->
            val opts = appWidgetManager.getAppWidgetOptions(id)
            appWidgetManager.updateAppWidget(id, buildViews(context, opts))
        }
    }

    override fun onAppWidgetOptionsChanged(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetId: Int,
        newOptions: Bundle,
    ) {
        appWidgetManager.updateAppWidget(appWidgetId, buildViews(context, newOptions))
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        val actionName = intent.action ?: return
        if (actionName != action(context)) return
        val cmd = intent.getStringExtra(EXTRA_CMD) ?: return
        val scope = ValenRuntime.scopeOrNull() ?: return
        val coordinator = ValenRuntime.coordinatorOrNull() ?: return
        val app = context.applicationContext
        scope.launch {
            when (cmd) {
                CMD_PREV -> runCatching { coordinator.previous() }
                CMD_TOGGLE -> runCatching { coordinator.toggle() }
                CMD_NEXT -> runCatching { coordinator.next() }
                CMD_LIKE -> {
                    val track = coordinator.snapshot.value?.track
                    if (track != null && ValenRuntime.isStarted) {
                        runCatching { ValenRuntime.playlists.library.toggleLiked(track) }
                        AndroidPlayback.notifyAutoStateChanged()
                    }
                }
                CMD_SKIP_INDEX -> {
                    val idx = intent.getIntExtra(EXTRA_INDEX, -1)
                    if (idx >= 0) {
                        runCatching { coordinator.skipTo(idx) }
                    }
                }
            }
            pushUpdate(app)
        }
    }

    private enum class SizeClass {
        COMPACT,
        MEDIUM,
        EXPANDED,
    }

    companion object {
        private const val EXTRA_CMD = "cmd"
        private const val EXTRA_INDEX = "queue_index"
        internal const val CMD_PREV = "prev"
        internal const val CMD_TOGGLE = "toggle"
        internal const val CMD_NEXT = "next"
        internal const val CMD_LIKE = "like"
        private const val CMD_SKIP_INDEX = "skip_index"

        private const val HEIGHT_MEDIUM_DP = 105
        private const val HEIGHT_EXPANDED_DP = 200
        private const val WIDTH_SHOW_PREV_DP = 235

        internal fun action(context: Context): String = "${context.packageName}.WIDGET_ACTION"

        @Volatile
        private var cachedHasWidgets: Boolean? = null

        internal fun invalidatePresenceCache() {
            cachedHasWidgets = null
        }

        fun hasAnyWidgets(context: Context): Boolean {
            cachedHasWidgets?.let { return it }
            val mgr = AppWidgetManager.getInstance(context) ?: return false
            val playerIds = mgr.getAppWidgetIds(ComponentName(context, ValenWidgetProvider::class.java))
            val present = playerIds.isNotEmpty() ||
                mgr.getAppWidgetIds(ComponentName(context, ValenPosterWidgetProvider::class.java)).isNotEmpty()
            cachedHasWidgets = present
            return present
        }

        fun pushUpdate(context: Context, progressOnly: Boolean = false) {
            val mgr = AppWidgetManager.getInstance(context) ?: return
            val ids = mgr.getAppWidgetIds(ComponentName(context, ValenWidgetProvider::class.java))
            if (ids.isNotEmpty()) {
                if (progressOnly) {
                    val progress = currentProgressValue()
                    var partialMedium: RemoteViews? = null
                    var partialExpanded: RemoteViews? = null
                    ids.forEach { id ->
                        val size = classify(mgr.getAppWidgetOptions(id))
                        when (size) {
                            SizeClass.COMPACT -> Unit // Compact widget has no progress bar -> zero Binder IPC!
                            SizeClass.MEDIUM -> {
                                val v = partialMedium ?: RemoteViews(context.packageName, R.layout.widget_valen_medium).also {
                                    it.setProgressBar(R.id.widget_progress, 1000, progress, false)
                                    partialMedium = it
                                }
                                mgr.partiallyUpdateAppWidget(id, v)
                            }
                            SizeClass.EXPANDED -> {
                                val v = partialExpanded ?: RemoteViews(context.packageName, R.layout.widget_valen_expanded).also {
                                    it.setProgressBar(R.id.widget_progress, 1000, progress, false)
                                    partialExpanded = it
                                }
                                mgr.partiallyUpdateAppWidget(id, v)
                            }
                        }
                    }
                } else {
                    ids.forEach { id ->
                        val opts = mgr.getAppWidgetOptions(id)
                        mgr.updateAppWidget(id, buildViews(context, opts))
                    }
                }
            }
            if (!progressOnly) {
                ValenPosterWidgetProvider.pushUpdate(context)
            }
        }

        private fun currentProgressValue(): Int {
            val snap = ValenRuntime.coordinatorOrNull()?.snapshot?.value
            val track = snap?.track ?: return 0
            val isLive = snap.isLive || RadioStation.isLiveRadio(track)
            if (isLive) return 1000
            val durationMs = snap.durationMs
            return if (durationMs > 0L) {
                ((snap.positionMs.coerceAtLeast(0L) * 1000L) / durationMs).toInt().coerceIn(0, 1000)
            } else {
                0
            }
        }

        fun clearArtworkCache() {
            WidgetArtwork.clear()
        }

        internal fun openAppPendingIntent(context: Context): PendingIntent {
            val launchIntent = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
                putExtra("route", "nowPlaying")
            }
            return PendingIntent.getActivity(
                context,
                0,
                launchIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
        }

        internal fun commandPendingIntent(
            context: Context,
            requestCode: Int,
            cmd: String,
            queueIndex: Int = -1,
        ): PendingIntent {
            val i = Intent(context, ValenWidgetProvider::class.java).apply {
                action = action(context)
                putExtra(EXTRA_CMD, cmd)
                if (queueIndex >= 0) putExtra(EXTRA_INDEX, queueIndex)
            }
            return PendingIntent.getBroadcast(
                context,
                requestCode,
                i,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
        }

        private fun classify(options: Bundle?): SizeClass {
            val minH = options?.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, 0) ?: 0
            return when {
                minH >= HEIGHT_EXPANDED_DP -> SizeClass.EXPANDED
                minH >= HEIGHT_MEDIUM_DP -> SizeClass.MEDIUM
                else -> SizeClass.COMPACT
            }
        }

        private fun buildViews(context: Context, options: Bundle?): RemoteViews {
            val size = classify(options)
            val layoutId = when (size) {
                SizeClass.COMPACT -> R.layout.widget_valen
                SizeClass.MEDIUM -> R.layout.widget_valen_medium
                SizeClass.EXPANDED -> R.layout.widget_valen_expanded
            }
            val views = RemoteViews(context.packageName, layoutId)
            val coordinator = ValenRuntime.coordinatorOrNull()
            val snap = coordinator?.snapshot?.value
            val track = snap?.track
            val playing = snap?.isPlaying == true
            val isLive = snap?.isLive == true || RadioStation.isLiveRadio(track)
            val liked = track != null && ValenRuntime.isStarted && ValenRuntime.playlists.library.isLiked(track)

            views.setTextViewText(R.id.widget_title, track?.title?.ifBlank { "Valen" } ?: "Valen")
            views.setTextViewText(R.id.widget_artist, track?.artist?.ifBlank { "Tap to open player" } ?: "Tap to open player")
            views.setImageViewResource(
                R.id.widget_toggle,
                if (playing) R.drawable.ic_widget_pause_dark else R.drawable.ic_widget_play_dark,
            )

            // Artwork + subtle cover-derived tonal wash.
            val artEntry = WidgetArtwork.getOrLoad(context, track?.artworkUrl) {
                pushUpdate(context.applicationContext)
            }
            if (artEntry != null && !artEntry.thumb.isRecycled) {
                views.setImageViewBitmap(R.id.widget_art, artEntry.thumb)
                views.setViewVisibility(R.id.widget_art, View.VISIBLE)
                views.setViewVisibility(R.id.widget_art_fallback, View.GONE)
                views.setInt(R.id.widget_tint, "setColorFilter", artEntry.tintColor)
                views.setViewVisibility(R.id.widget_tint, View.VISIBLE)
            } else {
                views.setViewVisibility(R.id.widget_art, View.GONE)
                views.setViewVisibility(R.id.widget_art_fallback, View.VISIBLE)
                views.setViewVisibility(R.id.widget_tint, View.GONE)
            }

            views.setOnClickPendingIntent(R.id.widget_root, openAppPendingIntent(context))
            views.setOnClickPendingIntent(R.id.widget_prev, commandPendingIntent(context, 1, CMD_PREV))
            views.setOnClickPendingIntent(R.id.widget_toggle, commandPendingIntent(context, 2, CMD_TOGGLE))
            views.setOnClickPendingIntent(R.id.widget_next, commandPendingIntent(context, 3, CMD_NEXT))

            if (size == SizeClass.COMPACT) {
                val minW = options?.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 0) ?: 0
                views.setViewVisibility(
                    R.id.widget_prev,
                    if (minW >= WIDTH_SHOW_PREV_DP) View.VISIBLE else View.GONE,
                )
            } else {
                val sourceLabel = when {
                    track == null -> "Valen"
                    isLive -> "Live radio"
                    else -> track.provider.label
                }
                views.setTextViewText(R.id.widget_source, sourceLabel)

                views.setImageViewResource(
                    R.id.widget_like,
                    if (liked) R.drawable.ic_widget_heart_filled else R.drawable.ic_widget_heart_outline,
                )
                if (liked && artEntry != null) {
                    views.setInt(R.id.widget_like, "setColorFilter", artEntry.tintColor)
                } else {
                    views.setInt(R.id.widget_like, "clearColorFilter", 0)
                }
                views.setOnClickPendingIntent(R.id.widget_like, commandPendingIntent(context, 4, CMD_LIKE))

                val durationMs = snap?.durationMs ?: 0L
                val positionMs = snap?.positionMs ?: 0L
                val progress = when {
                    track == null -> 0
                    isLive -> 1000
                    durationMs > 0L -> ((positionMs.coerceAtLeast(0L) * 1000L) / durationMs)
                        .toInt().coerceIn(0, 1000)
                    else -> 0
                }
                views.setProgressBar(R.id.widget_progress, 1000, progress, false)
            }

            if (size == SizeClass.EXPANDED) {
                val queue = coordinator?.queue?.value.orEmpty()
                val curIdx = coordinator?.index?.value ?: -1
                val upNext = if (curIdx >= 0 && curIdx + 1 < queue.size) {
                    (curIdx + 1 until minOf(queue.size, curIdx + 4)).map { i -> i to queue[i] }
                } else {
                    emptyList()
                }
                views.setViewVisibility(R.id.widget_upnext_empty, if (upNext.isEmpty()) View.VISIBLE else View.GONE)
                bindUpNextRow(context, views, upNext.getOrNull(0), R.id.widget_upnext_row_1, R.id.widget_upnext_title_1, R.id.widget_upnext_artist_1, 101)
                bindUpNextRow(context, views, upNext.getOrNull(1), R.id.widget_upnext_row_2, R.id.widget_upnext_title_2, R.id.widget_upnext_artist_2, 102)
                bindUpNextRow(context, views, upNext.getOrNull(2), R.id.widget_upnext_row_3, R.id.widget_upnext_title_3, R.id.widget_upnext_artist_3, 103)
            }

            return views
        }

        private fun bindUpNextRow(
            context: Context,
            views: RemoteViews,
            item: Pair<Int, app.valen.core.Track>?,
            rowId: Int,
            titleId: Int,
            artistId: Int,
            requestCode: Int,
        ) {
            if (item == null) {
                views.setViewVisibility(rowId, View.GONE)
                return
            }
            val (queueIndex, track) = item
            views.setViewVisibility(rowId, View.VISIBLE)
            views.setTextViewText(titleId, track.title.ifBlank { "Unknown title" })
            views.setTextViewText(artistId, track.artist)
            views.setOnClickPendingIntent(
                rowId,
                commandPendingIntent(context, requestCode, CMD_SKIP_INDEX, queueIndex = queueIndex),
            )
        }
    }
}
