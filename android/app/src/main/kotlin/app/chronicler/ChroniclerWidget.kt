package app.chronicler

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.view.View
import android.widget.RemoteViews
import androidx.compose.ui.graphics.toArgb

// Home-screen widget: the book playing now (or the last one played), its chapter and
// place in it, and rewind 30 · play/pause · forward 30.
//
// The player lives on the book screen, so the buttons can only drive it while that screen
// is open (PlaybackHub has a session). With the app closed, play opens the book and starts
// it, and the skip buttons are hidden. Tapping the cover or title always opens the book.
class ChroniclerWidget : AppWidgetProvider() {

    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        render(context, manager, ids)
        if (NowPlaying.load(context) == null) NowPlaying.fetchRecent(context)
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        val controls = PlaybackHub.session?.controller?.transportControls
        when (intent.action) {
            ACTION_TOGGLE -> if (PlaybackHub.playing) controls?.pause() else controls?.play()
            ACTION_BACK -> controls?.rewind()
            ACTION_FORWARD -> controls?.fastForward()
            else -> return
        }
        // With no player (the app was closed since this was drawn), redraw: play then opens the book.
        if (controls == null) refresh(context)
    }

    companion object {
        private const val ACTION_TOGGLE = "app.chronicler.widget.TOGGLE"
        private const val ACTION_BACK = "app.chronicler.widget.BACK"
        private const val ACTION_FORWARD = "app.chronicler.widget.FORWARD"

        const val EXTRA_BOOK = "app.chronicler.openBook"
        const val EXTRA_PLAY = "app.chronicler.play"

        private var coverCache: Pair<Int, Bitmap?>? = null

        /** Redraws every Chronicler widget on the home screen. Safe to call often. */
        fun refresh(context: Context) {
            val manager = AppWidgetManager.getInstance(context)
            val ids = manager.getAppWidgetIds(ComponentName(context, ChroniclerWidget::class.java))
            if (ids.isNotEmpty()) render(context, manager, ids)
        }

        private fun render(context: Context, manager: AppWidgetManager, ids: IntArray) {
            val views = build(context)
            ids.forEach { manager.updateAppWidget(it, views) }
        }

        private fun build(context: Context): RemoteViews {
            // The app's own theme colors, so the widget matches what's picked in the app.
            Theme.themeMode = runCatching {
                ThemeMode.valueOf(context.getSharedPreferences("chronicler", Context.MODE_PRIVATE)
                    .getString("theme", null) ?: "")
            }.getOrDefault(ThemeMode.TESLA)
            val bg = Theme.surface.toArgb()
            val metal = Theme.brass.toArgb()
            val text = Theme.parchment.toArgb()
            val dim = Theme.parchmentMid.toArgb()

            val views = RemoteViews(context.packageName, R.layout.widget_now_playing)
            views.setInt(R.id.widget_bg, "setColorFilter", bg)
            views.setTextColor(R.id.widget_title, text)
            views.setTextColor(R.id.widget_chapter, dim)
            views.setTextColor(R.id.widget_time, dim)
            listOf(R.id.widget_back, R.id.widget_play, R.id.widget_forward).forEach {
                views.setInt(it, "setColorFilter", metal)
            }
            views.setTextColor(R.id.widget_back_label, metal)
            views.setTextColor(R.id.widget_forward_label, metal)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                views.setColorStateList(R.id.widget_progress, "setProgressTintList", ColorStateList.valueOf(metal))
                views.setColorStateList(R.id.widget_progress, "setProgressBackgroundTintList",
                    ColorStateList.valueOf(Theme.border.toArgb()))
            }

            val state = NowPlaying.current(context)
            val live = PlaybackHub.session != null
            val playing = live && PlaybackHub.playing

            if (state == null) {
                views.setTextViewText(R.id.widget_title, "Chronicler")
                views.setTextViewText(R.id.widget_chapter, "Open a book to start listening")
                views.setViewVisibility(R.id.widget_progress, View.GONE)
                views.setViewVisibility(R.id.widget_time, View.GONE)
                views.setViewVisibility(R.id.widget_controls, View.GONE)
                views.setImageViewResource(R.id.widget_cover, R.drawable.logo)
                val open = openApp(context, null, false)
                views.setOnClickPendingIntent(R.id.widget_root, open)
                return views
            }

            views.setTextViewText(R.id.widget_title, state.bookTitle)
            val chapterLine = when {
                state.chapterTitle.isNotBlank() && state.chapterCount > 0 ->
                    "${state.chapterTitle} · ${state.chapterNumber} of ${state.chapterCount}"
                state.chapterTitle.isNotBlank() -> state.chapterTitle
                else -> state.author
            }
            views.setTextViewText(R.id.widget_chapter, chapterLine)

            val hasTime = state.duration > 0
            views.setViewVisibility(R.id.widget_progress, if (hasTime) View.VISIBLE else View.INVISIBLE)
            views.setProgressBar(R.id.widget_progress, 1000,
                if (hasTime) ((state.position / state.duration) * 1000).toInt().coerceIn(0, 1000) else 0, false)
            views.setViewVisibility(R.id.widget_time, View.VISIBLE)
            views.setTextViewText(R.id.widget_time,
                if (hasTime) "${clock(state.position)} / ${clock(state.duration)} · ${clock(state.duration - state.position)} left"
                else if (state.position > 0) clock(state.position) else "Tap play to listen")

            val cover = cover(context, state.bookId)
            if (cover != null) views.setImageViewBitmap(R.id.widget_cover, cover)
            else views.setImageViewResource(R.id.widget_cover, R.drawable.logo)

            views.setViewVisibility(R.id.widget_controls, View.VISIBLE)
            views.setImageViewResource(R.id.widget_play,
                if (playing) R.drawable.widget_pause else R.drawable.widget_play)
            views.setContentDescription(R.id.widget_play, if (playing) "Pause" else "Play")
            // Skips only mean something with a player to skip in.
            val skip = if (live) View.VISIBLE else View.INVISIBLE
            views.setViewVisibility(R.id.widget_back_box, skip)
            views.setViewVisibility(R.id.widget_forward_box, skip)

            views.setOnClickPendingIntent(R.id.widget_root, openApp(context, state.bookId, false))
            views.setOnClickPendingIntent(R.id.widget_play,
                if (live) broadcast(context, ACTION_TOGGLE) else openApp(context, state.bookId, true))
            views.setOnClickPendingIntent(R.id.widget_back_box, broadcast(context, ACTION_BACK))
            views.setOnClickPendingIntent(R.id.widget_forward_box, broadcast(context, ACTION_FORWARD))
            return views
        }

        private fun broadcast(context: Context, action: String): PendingIntent =
            PendingIntent.getBroadcast(context, action.hashCode(),
                Intent(context, ChroniclerWidget::class.java).setAction(action),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

        private fun openApp(context: Context, bookId: Int?, play: Boolean): PendingIntent {
            val intent = Intent(context, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            if (bookId != null) {
                // A distinct data URI per target, so the open and play intents don't overwrite each other.
                intent.data = Uri.parse("chronicler://book/$bookId?play=$play")
                intent.putExtra(EXTRA_BOOK, bookId).putExtra(EXTRA_PLAY, play)
            }
            return PendingIntent.getActivity(context, if (play) 2 else 1, intent,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        }

        // Scaled down: a widget's pictures all travel to the home screen in one parcel, which has a size cap.
        private fun cover(context: Context, bookId: Int): Bitmap? {
            coverCache?.let { (id, bmp) -> if (id == bookId && bmp != null) return bmp }
            if (NowPlaying.coverBookId(context) != bookId) return null
            val file = NowPlaying.coverFile(context)
            if (!file.exists()) return null
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.path, bounds)
            var sample = 1
            while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= 300) sample *= 2
            val bmp = BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = sample })
            coverCache = bookId to bmp
            return bmp
        }

        private fun clock(seconds: Double): String {
            val s = seconds.coerceAtLeast(0.0).toLong()
            val h = s / 3600; val m = (s % 3600) / 60; val sec = s % 60
            return if (h > 0) "%d:%02d:%02d".format(h, m, sec) else "%d:%02d".format(m, sec)
        }

        /** Drops the in-memory cover, so a newly fetched one is read from disk. */
        fun forgetCover() { coverCache = null }
    }
}
