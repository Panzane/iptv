package com.panzane.iptv.data

import android.content.Context
import android.net.Uri
import android.util.Log
import android.net.ConnectivityManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

sealed interface LibraryState {
    data object NoPlaylist : LibraryState
    data object Loading : LibraryState
    data class Ready(val library: Library) : LibraryState
    data class Error(val message: String) : LibraryState
}

/**
 * Keeps a local copy of the playlist (downloaded from a URL or imported from a file),
 * parses it, and gives the favourites and progress of the current profile.
 */
class PlaylistRepository(private val context: Context, private val http: OkHttpClient, private val profiles: ProfileRepository) {

    private val prefs = context.getSharedPreferences("iptv", Context.MODE_PRIVATE)
    private val cacheFile = File(context.filesDir, "playlist.m3u")

    private val _state = MutableStateFlow<LibraryState>(
        if (cacheFile.exists()) LibraryState.Loading else LibraryState.NoPlaylist
    )
    val state: StateFlow<LibraryState> = _state.asStateFlow()

    /** One-shot error messages (failed refresh while a playlist is already loaded). */
    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val messages: SharedFlow<String> = _messages

    val hasCachedPlaylist: Boolean get() = cacheFile.exists()

    val sourceUrl: String? get() = prefs.getString(KEY_URL, null)
    val sourceLabel: String? get() = prefs.getString(KEY_LABEL, null)

    val library: Library
        get() = (state.value as? LibraryState.Ready)?.library ?: Library.EMPTY

    private var initialLoadDone = false

    /**
     * Loading outlives the screen that asked for it: that screen may be recreated, or replaced as soon as the
     * state becomes Loading, and cancelling with it would leave the app without its playlist.
     */
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val loadLock = Mutex()

    private suspend fun uninterrupted(load: suspend () -> Unit) = scope.launch { loadLock.withLock { load() } }.join()

    /** Parse the cached copy, once per process (at startup). */
    suspend fun loadCached() {
        if (initialLoadDone) return
        initialLoadDone = true
        if (!cacheFile.exists()) {
            _state.value = LibraryState.NoPlaylist; return
        }
        uninterrupted { parseCache() }
    }

    private var updateJob: Job? = null
    private var lastUpdateTry = 0L
    private var updated = false

    /**
     * Downloads the playlist again once a week, in the background and not on mobile data. The new one is only used from
     * [applyUpdate]: the entries are numbered again, which would change what is being watched.
     */
    fun updateIfDue() {
        val url = sourceUrl ?: return
        val now = System.currentTimeMillis()
        if (updateJob?.isActive == true || !cacheFile.exists() || now - cacheFile.lastModified() < UPDATE_MS || now - lastUpdateTry < RETRY_MS) return
        if (context.getSystemService(ConnectivityManager::class.java).isActiveNetworkMetered) return
        lastUpdateTry = now
        updateJob = scope.launch {
            val new = File(cacheFile.parentFile, "playlist.m3u.new")
            try {
                withContext(Dispatchers.IO) {
                    download(url, new)
                    // Don't replace a good playlist with an empty one: nobody is there to see it
                    if (!new.useLines { lines -> lines.any { it.startsWith("#EXTINF", ignoreCase = true) } }) throw IOException("Playlist vide")
                }
                // Not reached if another playlist was chosen meanwhile
                if (new.renameTo(cacheFile)) updated = true
            } catch (e: IOException) {
                Log.w("Playlist", "weekly update failed: ${e.javaClass.simpleName}") // the current one stays; tried again later
            } finally {
                new.delete()
            }
        }
    }

    /** Switches to the playlist downloaded by [updateIfDue], if any. To be called when nothing of the current one is open. */
    fun applyUpdate() {
        if (!updated || _state.value !is LibraryState.Ready) return
        updated = false
        scope.launch { loadLock.withLock { parseCache() } }
    }

    private fun cancelUpdate() {
        updateJob?.cancel()
        updated = false
    }

    suspend fun importFromUrl(url: String) = uninterrupted {
        cancelUpdate()
        val previous = _state.value
        _state.value = LibraryState.Loading
        try {
            download(url, cacheFile)
            prefs.edit().putString(KEY_URL, url).putString(KEY_LABEL, url).apply()
            parseCache()
        } catch (e: CancellationException) {
            throw e // the playlist is being removed
        } catch (e: Exception) {
            fail(previous, "Téléchargement impossible : ${e.message}")
        }
    }

    suspend fun importFromFile(uri: Uri, displayName: String?) = uninterrupted {
        cancelUpdate()
        val previous = _state.value
        _state.value = LibraryState.Loading
        try {
            withContext(Dispatchers.IO) {
                val input = context.contentResolver.openInputStream(uri)
                    ?: throw IOException("Fichier illisible")
                writeAtomically(cacheFile) { out -> input.use { it.copyTo(out) } }
            }
            prefs.edit().remove(KEY_URL).putString(KEY_LABEL, displayName ?: uri.toString()).apply()
            parseCache()
        } catch (e: CancellationException) {
            throw e // the playlist is being removed
        } catch (e: Exception) {
            fail(previous, "Import impossible : ${e.message}")
        }
    }

    /** Re-download the playlist when it comes from a URL. */
    suspend fun refresh() {
        val url = sourceUrl ?: return uninterrupted { parseCache() }
        importFromUrl(url)
    }

    fun clear() {
        scope.coroutineContext.cancelChildren()
        updated = false
        cacheFile.delete()
        prefs.edit().remove(KEY_URL).remove(KEY_LABEL).apply()
        _state.value = LibraryState.NoPlaylist
    }

    private suspend fun download(url: String, target: File) = withContext(Dispatchers.IO) {
        val request = Request.Builder().url(url).header("User-Agent", USER_AGENT).build()
        http.newBuilder().readTimeout(120, TimeUnit.SECONDS).build().newCall(request).execute().use { resp ->
            if (!resp.isSuccessful) {
                // Providers often explain the refusal (expired account, too many connections...) in the body.
                val reason = runCatching { resp.peekBody(300).string() }.getOrDefault("")
                    .replace(Regex("<[^>]*>"), " ").replace(Regex("\\s+"), " ").trim()
                throw IOException("HTTP ${resp.code}" + if (reason.isNotEmpty()) " – $reason" else "")
            }
            val body = resp.body ?: throw IOException("Réponse vide")
            writeAtomically(target) { out -> body.byteStream().copyTo(out) }
        }
    }

    private fun writeAtomically(target: File, write: (java.io.OutputStream) -> Unit) {
        val tmp = File(target.path + ".tmp")
        tmp.outputStream().buffered().use(write)
        // Don't overwrite a good playlist with an HTML error page or an expired-account message.
        val head = tmp.inputStream().use { input -> ByteArray(8192).let { b -> String(b, 0, maxOf(0, input.read(b))) } }
        if (!head.contains("#EXT", ignoreCase = true) && !head.contains("://")) {
            tmp.delete()
            throw IOException("Ce fichier n'est pas une playlist M3U")
        }
        if (!tmp.renameTo(target)) {
            tmp.copyTo(target, overwrite = true); tmp.delete()
        }
    }

    private suspend fun parseCache() {
        _state.value = LibraryState.Loading
        try {
            val lib = withContext(Dispatchers.Default) {
                val entries = cacheFile.reader(Charsets.UTF_8).use { M3uParser.parse(it) }
                if (entries.isEmpty()) throw IOException("Aucun flux trouvé dans la playlist")
                Library(entries)
            }
            _state.value = LibraryState.Ready(lib)
        } catch (e: CancellationException) {
            throw e // the playlist is being removed
        } catch (e: Exception) {
            _state.value = LibraryState.Error(e.message ?: "Playlist invalide")
        }
    }

    /** Keep the playlist already loaded (if any) and report the error, otherwise show it full screen. */
    private fun fail(previous: LibraryState, msg: String) {
        if (previous is LibraryState.Ready) {
            _state.value = previous
            _messages.tryEmit(msg)
        } else {
            _state.value = LibraryState.Error(msg)
        }
    }

    // --- Favourites and progress of the current profile: the screens are created again when it changes ---

    private val users = ConcurrentHashMap<Int, UserData>()
    val user: UserData get() = userOf(profiles.current.value)
    fun userOf(profile: Profile) = userOf(profile.id)
    fun userOf(profileId: Int): UserData = users.computeIfAbsent(profileId) { UserData(context, it, { library }, { versionsOf(it) }, { changes }) }
    /** All the versions of a movie, itself included: see [MovieVersions]. */
    @Volatile var versionsOf: (Entry) -> List<Entry> = { listOf(it) }
    /** Set when the devices are kept in sync. */
    @Volatile var changes: ChangeLog? = null

    val favorites get() = user.favorites
    val favoriteOrder get() = user.favoriteOrder
    val watched get() = user.watched
    val played get() = user.played
    fun toggleFavorite(key: String) = user.toggleFavorite(key)
    /** A movie is a favorite when any of its versions is. */
    fun toggleFavorite(movie: Entry) {
        val marked = versionsOf(movie).map { it.url }.filter { it in favorites.value }
        marked.ifEmpty { listOf(movie.url) }.forEach(::toggleFavorite)
    }
    fun addFavorites(keys: List<String>): Int = user.addFavorites(keys)
    fun arrangeFavorites(channels: List<Entry>) = user.arrangeFavorites(channels)
    fun resumePosition(url: String): Long = user.resumePosition(url)
    fun saveProgress(entry: Entry, positionMs: Long, durationMs: Long) = user.saveProgress(entry, positionMs, durationMs)
    fun setWatched(episodes: List<Entry>, watched: Boolean) = user.setWatched(episodes, watched)
    fun dismiss(entries: List<Entry>) = user.dismiss(entries)

    /** Deletes a profile with its favourites and progress. */
    fun removeProfile(profile: Profile) {
        if (profiles.remove(profile)) userOf(profile).clear()
    }

    companion object {
        const val USER_AGENT = "IPTVPlayer/1.0 (Linux; Android) ExoPlayer"
        private const val UPDATE_MS = 7 * 24 * 3600_000L
        private const val RETRY_MS = 3600_000L
        private const val KEY_URL = "source_url"
        private const val KEY_LABEL = "source_label"
    }
}
