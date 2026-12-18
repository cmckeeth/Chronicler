package app.chronicler

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

// The book the home-screen widget shows: the one playing now, or the last one played.
// Kept in its own prefs file so it survives the app being closed. Whether it is playing
// right now isn't stored: that's only true while the book screen's player is alive
// (PlaybackHub), so a closed app always shows as paused.
object NowPlaying {
    private const val PREFS = "chronicler_widget"
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    data class State(
        val bookId: Int,
        val bookTitle: String,
        val author: String,
        val chapterTitle: String,
        val chapterNumber: Int,
        val chapterCount: Int,
        val position: Double,
        val duration: Double,
    )

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    // A book opened on the book screen but not played yet. It only replaces the saved book
    // once play is pressed, so browsing a book doesn't knock what you're listening to off
    // the widget. While its player is alive the widget shows it, since that's what play would start.
    private var pending: State? = null
    private var pendingApi: ApiClient? = null

    /** What the widget shows: the loaded-but-unplayed book while its player is alive, else the saved one. */
    fun current(context: Context): State? =
        pending?.takeIf { PlaybackHub.session != null } ?: load(context)

    fun load(context: Context): State? {
        val p = prefs(context)
        val id = p.getInt("bookId", 0).takeIf { it > 0 } ?: return null
        return State(
            bookId = id,
            bookTitle = p.getString("bookTitle", "") ?: "",
            author = p.getString("author", "") ?: "",
            chapterTitle = p.getString("chapterTitle", "") ?: "",
            chapterNumber = p.getInt("chapterNumber", 0),
            chapterCount = p.getInt("chapterCount", 0),
            position = p.getFloat("position", 0f).toDouble(),
            duration = p.getFloat("duration", 0f).toDouble(),
        )
    }

    /** Called when the book screen loads a chapter into the player. */
    fun setChapter(context: Context, book: Book, chapter: Chapter, index: Int, count: Int,
                   start: Double, api: ApiClient) {
        val app = context.applicationContext
        val state = State(book.id, book.title, book.author, chapter.title, index + 1, count, start, 0.0)
        if (prefs(app).getInt("bookId", 0) == book.id) {
            // The saved book moving to another chapter: save straight away.
            pending = null
            save(app, state)
            if (coverBookId(app) != book.id) fetchCover(app, book.id, api)
        } else {
            pending = state
            pendingApi = api
        }
        ChroniclerWidget.refresh(app)
    }

    /** Playback started: the loaded book becomes the widget's book. */
    fun started(context: Context) {
        val app = context.applicationContext
        val state = pending ?: return
        pending = null
        save(app, state)
        fetchCover(app, state.bookId, pendingApi ?: ApiClient())
        ChroniclerWidget.refresh(app)
    }

    /** The book screen closed: an unplayed book is dropped and the saved one shows again. */
    fun closed(context: Context) {
        pending = null
        ChroniclerWidget.refresh(context.applicationContext)
    }

    private fun save(app: Context, state: State) {
        prefs(app).edit()
            .putInt("bookId", state.bookId)
            .putString("bookTitle", state.bookTitle)
            .putString("author", state.author)
            .putString("chapterTitle", state.chapterTitle)
            .putInt("chapterNumber", state.chapterNumber)
            .putInt("chapterCount", state.chapterCount)
            .putFloat("position", state.position.toFloat())
            .putFloat("duration", state.duration.toFloat())
            .apply()
    }

    /** Called from the player as the position moves. Cheap: two floats and a redraw. */
    fun setPosition(context: Context, position: Double, duration: Double) {
        val app = context.applicationContext
        pending?.let {
            pending = it.copy(position = position, duration = if (duration > 0) duration else it.duration)
            ChroniclerWidget.refresh(app)
            return
        }
        if (prefs(app).getInt("bookId", 0) <= 0) return
        prefs(app).edit()
            .putFloat("position", position.toFloat())
            .apply { if (duration > 0) putFloat("duration", duration.toFloat()) }
            .apply()
        ChroniclerWidget.refresh(app)
    }

    /** Fills in the last book from the server for a widget added before anything was played here. */
    fun fetchRecent(context: Context) {
        val app = context.applicationContext
        val token = app.getSharedPreferences("chronicler", Context.MODE_PRIVATE).getString("token", null)
            ?: return
        scope.launch {
            val api = ApiClient().also { it.token = token }
            val book = runCatching { api.recentBook() }.getOrNull() ?: return@launch
            if (load(app) != null) return@launch   // something was played meanwhile
            prefs(app).edit()
                .putInt("bookId", book.id)
                .putString("bookTitle", book.title)
                .putString("author", book.author)
                .putString("chapterTitle", "")
                .putInt("chapterNumber", 0)
                .putInt("chapterCount", book.chapterCount)
                .putFloat("position", 0f)
                .putFloat("duration", 0f)
                .apply()
            ChroniclerWidget.refresh(app)
            fetchCover(app, book.id, api)
        }
    }

    /** The current book's cover, saved for the widget (null until it's been fetched). */
    fun coverFile(context: Context): File = File(context.filesDir, "widget-cover.img")

    private fun fetchCover(app: Context, bookId: Int, api: ApiClient) {
        scope.launch {
            // The offline download's copy first, so this works with the server down.
            val bytes = Downloads.coverBytes(app, bookId) ?: runCatching { api.coverBytes(bookId) }.getOrNull()
            withContext(Dispatchers.IO) {
                val file = coverFile(app)
                if (bytes != null) runCatching { file.writeBytes(bytes) } else file.delete()
            }
            if (prefs(app).getInt("bookId", 0) == bookId) {
                prefs(app).edit().putInt("coverBookId", bookId).apply()
                ChroniclerWidget.forgetCover()
                ChroniclerWidget.refresh(app)
            }
        }
    }

    /** The book whose cover is in [coverFile], so a stale cover is never shown on another book. */
    fun coverBookId(context: Context): Int = prefs(context).getInt("coverBookId", 0)
}
