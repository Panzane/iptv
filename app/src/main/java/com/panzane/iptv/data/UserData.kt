package com.panzane.iptv.data

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/** The favourites of a profile, and how far it is in the movies and shows. */
class UserData(context: Context, profileId: Int, private val library: () -> Library) {
    // The first profile keeps the files from before profiles existed
    private val suffix = if (profileId == ProfileRepository.FIRST_ID) "" else "_$profileId"
    private val prefs = context.getSharedPreferences(if (suffix.isEmpty()) "iptv" else "favorites$suffix", Context.MODE_PRIVATE)
    private val resumePrefs = context.getSharedPreferences("resume$suffix", Context.MODE_PRIVATE)
    private val watchedPrefs = context.getSharedPreferences("watched$suffix", Context.MODE_PRIVATE)
    private val playedPrefs = context.getSharedPreferences("played$suffix", Context.MODE_PRIVATE)

    private val _favorites = MutableStateFlow(prefs.getStringSet(KEY_FAVS, emptySet())!!.toSet())
    val favorites: StateFlow<Set<String>> = _favorites.asStateFlow()

    private val _favoriteOrder = MutableStateFlow(prefs.getString(KEY_FAVS_ORDER, null)?.split('\n').orEmpty())
    /** URLs of the favorite channels as arranged by the user: see [favoriteChannels]. */
    val favoriteOrder: StateFlow<List<String>> = _favoriteOrder.asStateFlow()

    private val _watched = MutableStateFlow(watchedPrefs.all.keys.toSet())
    /** URLs of the episodes watched to the end. */
    val watched: StateFlow<Set<String>> = _watched.asStateFlow()

    private val _played = MutableStateFlow(
        // Those from before the times were kept have none: they come last
        (resumePrefs.all.keys + watchedPrefs.all.keys).associateWith { playedPrefs.getLong(it, 0L) }
    )
    /** When each movie or episode started or watched was last played, by URL; [DISMISSED] once off the lists. */
    val played: StateFlow<Map<String, Long>> = _played.asStateFlow()

    // --- Favourites (keyed by URL so they survive a playlist refresh) ---

    fun toggleFavorite(key: String) {
        if (library().live.any { it.url == key }) {
            // A new favorite goes last, after those that were never placed
            val others = library().favoriteChannels(_favorites.value, _favoriteOrder.value).map { it.url } - key
            saveFavoriteOrder(mergeOrder(others, _favoriteOrder.value - key) + if (key in _favorites.value) emptyList() else listOf(key))
        }
        _favorites.update { if (key in it) it - key else it + key }
        prefs.edit().putStringSet(KEY_FAVS, _favorites.value).apply()
    }

    /** Adds them after those already there, and returns how many weren't. */
    fun addFavorites(keys: List<String>): Int {
        val new = keys.distinct() - _favorites.value
        if (new.isEmpty()) return 0
        val live = library().live.mapTo(HashSet()) { it.url }
        val current = library().favoriteChannels(_favorites.value, _favoriteOrder.value).map { it.url }
        saveFavoriteOrder(mergeOrder(current + new.filter { it in live }, _favoriteOrder.value - new.toSet()))
        _favorites.update { it + new }
        prefs.edit().putStringSet(KEY_FAVS, _favorites.value).apply()
        return new.size
    }

    fun arrangeFavorites(channels: List<Entry>) = saveFavoriteOrder(mergeOrder(channels.map { it.url }, _favoriteOrder.value))

    private fun saveFavoriteOrder(order: List<String>) {
        _favoriteOrder.value = order
        prefs.edit().putString(KEY_FAVS_ORDER, order.joinToString("\n").ifEmpty { null }).apply()
    }

    // --- Resume positions for movies / episodes ---

    fun resumePosition(url: String): Long = resumePrefs.getLong(url, 0L)

    /** Remembers where [entry] was stopped or, for an episode played to the end, that it was watched. */
    fun saveProgress(entry: Entry, positionMs: Long, durationMs: Long) {
        val finished = isFinished(positionMs, durationMs)
        val stopped = positionMs >= 10_000 && !finished
        if (stopped) resumePrefs.edit().putLong(entry.url, positionMs).apply()
        else resumePrefs.edit().remove(entry.url).apply()
        if (finished && entry.type == ContentType.SERIES && entry.url !in _watched.value) setWatched(listOf(entry), true)
        else setPlayed(listOf(entry.url), if (stopped || entry.url in _watched.value) System.currentTimeMillis() else null)
    }

    // --- Watched episodes (by URL, like favourites) ---

    fun setWatched(episodes: List<Entry>, watched: Boolean) {
        val urls = episodes.map { it.url }
        resumePrefs.edit().apply { urls.forEach(::remove) }.apply()
        watchedPrefs.edit().apply { urls.forEach { if (watched) putBoolean(it, true) else remove(it) } }.apply()
        _watched.update { if (watched) it + urls else it - urls.toSet() }
        setPlayed(urls, if (watched) System.currentTimeMillis() else null)
    }

    // --- Titles in progress ---

    /** Takes a movie, or the episodes of a show, off the "En cours de lecture" list. Where they were stopped is kept. */
    fun dismiss(entries: List<Entry>) = setPlayed(entries.map { it.url }.filter { it in _played.value }, DISMISSED)

    /** [time] is null for what is neither started nor watched any more. */
    private fun setPlayed(urls: List<String>, time: Long?) {
        val all = _played.value
        if (time == null && urls.none { it in all }) return
        // The TV reports its position all the time: once at the head of the list, there is nothing to change
        if (time != null && time != DISMISSED && urls.size == 1 && (all[urls[0]] ?: 0) > 0 && all[urls[0]] == all.values.max()) return
        playedPrefs.edit().apply { urls.forEach { if (time != null) putLong(it, time) else remove(it) } }.apply()
        _played.update { if (time != null) it + urls.associateWith { time } else it - urls.toSet() }
    }

    fun clear() {
        prefs.edit().remove(KEY_FAVS).remove(KEY_FAVS_ORDER).apply() // the playlist's address may be there too
        listOf(resumePrefs, watchedPrefs, playedPrefs).forEach { it.edit().clear().apply() }
        _favorites.value = emptySet()
        _favoriteOrder.value = emptyList()
        _watched.value = emptySet()
        _played.value = emptyMap()
    }

    private companion object {
        const val KEY_FAVS = "favorites"
        const val KEY_FAVS_ORDER = "favorites_order"
    }
}
