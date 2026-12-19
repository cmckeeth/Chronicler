package app.chronicler

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

// Native Kotlin client for the Chronicler REST API.
class ApiClient {
    companion object {
        const val BASE_URL = "https://chronicler.mckeeth.app"
        const val UPDATES_URL = "http://192.168.1.71:5170"
    }

    @Volatile var token: String? = null
    var onUnauthorized: ((String) -> Unit)? = null

    private val http = OkHttpClient()
    // Away from home the Mini doesn't answer; give up quickly rather than hang.
    private val quick = http.newBuilder().callTimeout(5, java.util.concurrent.TimeUnit.SECONDS).build()
    private val json = Json { ignoreUnknownKeys = true }

    private fun builder(path: String, auth: Boolean = true): Request.Builder {
        val b = Request.Builder().url(BASE_URL + path)
        if (auth) token?.let { b.header("Authorization", "Bearer $it") }
        return b
    }

    private suspend fun execute(req: Request): okhttp3.Response {
        val response = withContext(Dispatchers.IO) { http.newCall(req).execute() }
        val authorization = req.header("Authorization")
        if (response.code == 401 && authorization?.startsWith("Bearer ") == true) {
            val rejectedToken = authorization.removePrefix("Bearer ")
            withContext(Dispatchers.Main.immediate) { onUnauthorized?.invoke(rejectedToken) }
        }
        return response
    }

    private suspend fun body(req: Request): String? = withContext(Dispatchers.IO) {
        runCatching {
            execute(req).use { r -> if (r.isSuccessful) r.body?.string() else null }
        }.getOrNull()
    }

    private fun jsonBody(map: Map<String, Any?>) =
        kotlinx.serialization.json.JsonObject(map.mapValues { (_, v) ->
            when (v) {
                null -> kotlinx.serialization.json.JsonNull
                is Number -> kotlinx.serialization.json.JsonPrimitive(v)
                is Boolean -> kotlinx.serialization.json.JsonPrimitive(v)
                else -> kotlinx.serialization.json.JsonPrimitive(v.toString())
            }
        }).toString().toRequestBody("application/json".toMediaType())

    // ── Auth ──
    suspend fun login(email: String, password: String) = authCall("/api/auth/login", email, password)
    suspend fun register(email: String, password: String) = authCall("/api/auth/register", email, password)

    private suspend fun authCall(path: String, email: String, password: String): String? {
        val resp = body(builder(path, auth = false)
            .post(jsonBody(mapOf("email" to email, "password" to password))).build()) ?: return null
        return runCatching { json.decodeFromString<TokenResponse>(resp).token }.getOrNull()
    }

    // ── Books ──
    suspend fun getBooks(root: Boolean = false): List<Book> {
        val resp = body(builder("/api/books" + if (root) "?root=true" else "").build()) ?: return emptyList()
        return runCatching { json.decodeFromString<List<Book>>(resp) }.getOrDefault(emptyList())
    }
    suspend fun getBook(id: Int): Book? {
        val resp = body(builder("/api/books/$id").build()) ?: return null
        return runCatching { json.decodeFromString<Book>(resp) }.getOrNull()
    }
    // The last book this user listened to; null if they haven't started one (204) or on error.
    suspend fun recentBook(): Book? {
        val resp = body(builder("/api/books/recent").build()) ?: return null
        return runCatching { json.decodeFromString<Book>(resp) }.getOrNull()
    }
    suspend fun coverBytes(bookId: Int): ByteArray? = withContext(Dispatchers.IO) {
        runCatching {
            execute(builder("/api/books/$bookId/cover").build()).use { r ->
                val bytes = if (r.isSuccessful) r.body?.bytes() else null
                if (bytes != null && bytes.size >= 100) bytes else null
            }
        }.getOrNull()
    }
    fun audioUrl(chapterId: Int) = "$BASE_URL/api/chapters/$chapterId/audio"
    // Cover endpoint is public (no auth) — usable directly as an artwork URL, e.g. by Android Auto.
    fun coverUrl(bookId: Int) = "$BASE_URL/api/books/$bookId/cover"

    // ── Collections ──
    suspend fun collections(): List<Collection> {
        val resp = body(builder("/api/collections").build()) ?: return emptyList()
        return runCatching { json.decodeFromString<List<Collection>>(resp) }.getOrDefault(emptyList())
    }
    suspend fun collectionBooks(id: Int): List<Book> {
        val resp = body(builder("/api/collections/$id/books").build()) ?: return emptyList()
        return runCatching { json.decodeFromString<List<Book>>(resp) }.getOrDefault(emptyList())
    }
    suspend fun collectionCoverBytes(id: Int): ByteArray? = withContext(Dispatchers.IO) {
        runCatching {
            execute(builder("/api/collections/$id/cover").build()).use { r ->
                val bytes = if (r.isSuccessful) r.body?.bytes() else null
                if (bytes != null && bytes.size >= 100) bytes else null
            }
        }.getOrNull()
    }
    // Cover endpoint is public (no auth) — mirrors book covers.
    fun collectionCoverUrl(id: Int) = "$BASE_URL/api/collections/$id/cover"

    suspend fun getChapters(bookId: Int): List<Chapter> {
        val resp = body(builder("/api/books/$bookId/chapters").build()) ?: return emptyList()
        return runCatching { json.decodeFromString<List<Chapter>>(resp) }.getOrDefault(emptyList())
    }
    suspend fun getChapterProgress(chapterId: Int): ChapterProgress {
        val resp = body(builder("/api/chapters/$chapterId/progress").build())
            ?: return ChapterProgress()
        return runCatching { json.decodeFromString<ChapterProgress>(resp) }.getOrDefault(ChapterProgress())
    }
    /** False when the server didn't get it (no signal, timeout, error), so the caller can keep it for later. */
    suspend fun saveChapterProgress(chapterId: Int, position: Double, duration: Double): Boolean =
        body(builder("/api/chapters/$chapterId/progress")
            .put(jsonBody(mapOf("positionSeconds" to position, "durationSeconds" to duration))).build()) != null
    suspend fun resetChapter(chapterId: Int) {
        body(builder("/api/chapters/$chapterId/reset").post(ByteArray(0).toRequestBody()).build())
    }
    suspend fun completeChapter(chapterId: Int) {
        body(builder("/api/chapters/$chapterId/complete").post(ByteArray(0).toRequestBody()).build())
    }
    suspend fun updateChapter(chapterId: Int, title: String, trackNumber: Int): Boolean {
        return body(builder("/api/chapters/$chapterId")
            .put(jsonBody(mapOf("title" to title, "trackNumber" to trackNumber))).build()) != null
    }
    suspend fun resetBook(bookId: Int) {
        body(builder("/api/books/$bookId/reset").post(ByteArray(0).toRequestBody()).build())
    }
    suspend fun toggleFavorite(bookId: Int): Boolean {
        val resp = body(builder("/api/books/$bookId/favorite").post(ByteArray(0).toRequestBody()).build())
            ?: return false
        return runCatching { json.decodeFromString<FavoriteResult>(resp).isFavorite }.getOrDefault(false)
    }
    suspend fun toggleCollectionFavorite(collectionId: Int): Boolean {
        val resp = body(builder("/api/collections/$collectionId/favorite").post(ByteArray(0).toRequestBody()).build())
            ?: return false
        return runCatching { json.decodeFromString<FavoriteResult>(resp).isFavorite }.getOrDefault(false)
    }
    suspend fun getBookMeta(bookId: Int): BookMeta? {
        val resp = body(builder("/api/books/$bookId/meta").build()) ?: return null
        return runCatching { json.decodeFromString<BookMeta>(resp) }.getOrNull()
    }
    suspend fun saveBookMeta(bookId: Int, title: String, author: String, narrator: String?, description: String?, year: Int?): Boolean {
        return body(builder("/api/books/$bookId/meta")
            .put(jsonBody(mapOf("title" to title, "author" to author,
                "narrator" to narrator, "description" to description, "year" to year))).build()) != null
    }
    suspend fun uploadCover(bookId: Int, image: ByteArray, mime: String): Boolean {
        val multipart = MultipartBody.Builder().setType(MultipartBody.FORM)
            .addFormDataPart("cover", "cover.jpg", image.toRequestBody(mime.toMediaType()))
            .build()
        return body(builder("/api/books/$bookId/cover/upload").put(multipart).build()) != null
    }

    // ── Updates ──
    // New builds come from Blackbird Apps on the Mini, which only answers on home Wi-Fi. Chronicler's
    // own server still has an old build signed with the old key, which won't install over these.
    data class AppUpdate(val version: String, val downloadUrl: String)

    suspend fun checkForUpdate(current: String): AppUpdate? = withContext(Dispatchers.IO) {
        runCatching {
            val req = Request.Builder().url("$UPDATES_URL/api/apps/chronicler/check?version=$current").build()
            quick.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use null
                val root = kotlinx.serialization.json.Json.parseToJsonElement(resp.body?.string() ?: "").jsonObject
                if (root["updateAvailable"]?.jsonPrimitive?.booleanOrNull != true) return@use null
                val latest = root["latest"]?.jsonObject ?: return@use null
                AppUpdate(latest["version"]!!.jsonPrimitive.content, latest["downloadUrl"]!!.jsonPrimitive.content)
            }
        }.getOrNull()
    }

    // Only for "is the Chronicler server reachable?" now; updates come from checkForUpdate.
    suspend fun getLatestVersion(): String? {
        val resp = body(builder("/api/update/version", auth = false).build()) ?: return null
        return runCatching { json.decodeFromString<VersionResult>(resp).version }.getOrNull()
    }
    fun apkUrl() = "$BASE_URL/api/update/apk"

    @kotlinx.serialization.Serializable private data class TokenResponse(val token: String)
    @kotlinx.serialization.Serializable private data class FavoriteResult(val isFavorite: Boolean)
    @kotlinx.serialization.Serializable private data class VersionResult(val version: String)
}
