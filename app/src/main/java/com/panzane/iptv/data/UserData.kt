package com.panzane.iptv.data

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/** Told what the user changes, by URL, to pass it on to the other devices. */
interface ChangeLog {
    fun favorites(user: UserData, keys: Collection<String>)
    fun order(user: UserData)
    fun progress(user: UserData, urls: Collection<String>)
}

/** The favourites of a profile, and how far it is in the movies and shows. */
class UserData(
    context: Context, val profileId: Int, private val library: () -> Library,
    private val versionsOf: (Entry) -> List<Entry>, private val changes: () -> ChangeLog?,
) {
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
        changes()?.favorites(this, listOf(key))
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
        changes()?.favorites(this, new)
        return new.size
    }

    fun arrangeFavorites(channels: List<Entry>) = saveFavoriteOrder(mergeOrder(channels.map { it.url }, _favoriteOrder.value))

    private fun saveFavoriteOrder(order: List<String>) {
        keepFavoriteOrder(order)
        changes()?.order(this)
    }

    private fun keepFavoriteOrder(order: List<String>) {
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
        changes()?.progress(this, listOf(entry.url))
        // The last version of a movie that was played is the one to go on with
        if (entry.type == ContentType.MOVIE && (stopped || finished)) dismiss(versionsOf(entry).filter { it.url != entry.url })
    }

    // --- Watched episodes (by URL, like favourites) ---

    fun setWatched(episodes: List<Entry>, watched: Boolean) {
        val urls = episodes.map { it.url }
        resumePrefs.edit().apply { urls.forEach(::remove) }.apply()
        watchedPrefs.edit().apply { urls.forEach { if (watched) putBoolean(it, true) else remove(it) } }.apply()
        _watched.update { if (watched) it + urls else it - urls.toSet() }
        setPlayed(urls, if (watched) System.currentTimeMillis() else null)
        changes()?.progress(this, urls)
    }

    // --- Titles in progress ---

    /** Takes a movie, or the episodes of a show, off the "En cours de lecture" list. Where they were stopped is kept. */
    fun dismiss(entries: List<Entry>) {
        val urls = entries.map { it.url }.filter { (_played.value[it] ?: DISMISSED) != DISMISSED }
        if (urls.isEmpty()) return
        setPlayed(urls, DISMISSED)
        changes()?.progress(this, urls)
    }

    /** [time] is null for what is neither started nor watched any more. */
    private fun setPlayed(urls: List<String>, time: Long?) {
        val all = _played.value
        if (time == null && urls.none { it in all }) return
        // The TV reports its position all the time: once at the head of the list, there is nothing to change
        if (time != null && time != DISMISSED && urls.size == 1 && (all[urls[0]] ?: 0) > 0 && all[urls[0]] == all.values.max() &&
            time - all.getValue(urls[0]) < 60_000) return
        playedPrefs.edit().apply { urls.forEach { if (time != null) putLong(it, time) else remove(it) } }.apply()
        _played.update { if (time != null) it + urls.associateWith { time } else it - urls.toSet() }
    }

    // --- From the other devices ---

    class Received(val url: String, val position: Long, val watched: Boolean, val dismissed: Boolean, val time: Long)

    /** [favorites] tells for each key whether it is one; [order] is null when it didn't change. */
    fun receive(favorites: Map<String, Boolean>, order: List<String>?, progress: List<Received>) {
        val all = _favorites.value - favorites.filterValues { !it }.keys + favorites.filterValues { it }.keys
        if (all != _favorites.value) {
            _favorites.value = all
            prefs.edit().putStringSet(KEY_FAVS, all).apply()
        }
        if (order != null) mergeOrder(order, _favoriteOrder.value).let { if (it != _favoriteOrder.value) keepFavoriteOrder(it) }

        val played = _played.value.toMutableMap()
        val watched = _watched.value.toMutableSet()
        val resumeEdit = resumePrefs.edit()
        val watchedEdit = watchedPrefs.edit()
        val playedEdit = playedPrefs.edit()
        for (p in progress) {
            if ((played[p.url] ?: 0) > p.time) continue
            if (p.position != resumePosition(p.url)) { if (p.position > 0) resumeEdit.putLong(p.url, p.position) else resumeEdit.remove(p.url) }
            if (p.watched && watched.add(p.url)) watchedEdit.putBoolean(p.url, true)
            if (!p.watched && watched.remove(p.url)) watchedEdit.remove(p.url)
            val time = if (p.position <= 0 && !p.watched) null else if (p.dismissed) DISMISSED else p.time
            if (time == played[p.url]) continue
            if (time != null) { played[p.url] = time; playedEdit.putLong(p.url, time) } else { played.remove(p.url); playedEdit.remove(p.url) }
        }
        listOf(resumeEdit, watchedEdit, playedEdit).forEach { it.apply() }
        _watched.value = watched
        _played.value = played
    }

    fun clear() {
        prefs.edit().remove(KEY_FAVS).remove(KEY_FAVS_ORDER).apply() // the playlist's address may be there too
        listOf(resumePrefs, watchedPrefs, playedPrefs).forEach { it.edit().clear().apply() }
        _favorites.value = emptySet()
        _favoriteOrder.value = emptyList()
        _watched.value = emptySet()
        _played.value = emptyMap()
    }

    companion object {
        const val OFF_THE_LIST = DISMISSED
        private const val KEY_FAVS = "favorites"
        private const val KEY_FAVS_ORDER = "favorites_order"
    }
}
