package com.panzane.iptv.data

/** Only the credits are left: the last 5 %, within 1 to 3 minutes (less for the very short episodes). */
fun isFinished(positionMs: Long, durationMs: Long): Boolean {
    if (durationMs <= 0) return false
    val credits = maxOf(minOf(60_000, durationMs / 10), minOf(180_000, durationMs / 20))
    return durationMs - positionMs <= credits
}

/**
 * The episode to go on with: the furthest one that was started, or the one after it if it was watched to the end.
 * Once at the end of the show, those that were skipped, then the first one again.
 */
fun Series.nextEpisode(watched: Set<String>, position: (url: String) -> Long): Entry {
    val last = episodes.indexOfLast { it.url in watched || position(it.url) > 0 }
    if (last < 0) return episodes.first()
    if (position(episodes[last].url) > 0) return episodes[last]
    return episodes.drop(last + 1).firstOrNull()
        ?: episodes.firstOrNull { position(it.url) > 0 }
        ?: episodes.firstOrNull { it.url !in watched }
        ?: episodes.first()
}

/** Marks what the user took off the "En cours de lecture" lists, until it is played again. */
const val DISMISSED = -1L

/** The movies stopped before the end, last played first. [played] has the time of each title started or watched, by URL. */
fun Library.moviesInProgress(played: Map<String, Long>): List<Entry> = played.entries
    .filter { it.value != DISMISSED }
    .sortedByDescending { it.value }
    .mapNotNull { entryByUrl(it.key) }
    .filter { it.type == ContentType.MOVIE }

/** The shows with an episode to go on with (stopped, or following one that was watched), last played first. */
fun Library.seriesInProgress(played: Map<String, Long>, watched: Set<String>, position: (url: String) -> Long): List<Series> = played.entries
    .filter { it.value != DISMISSED }
    .sortedByDescending { it.value }
    .mapNotNull { entryByUrl(it.key) }
    .filter { it.type == ContentType.SERIES }
    .mapNotNull { series(it.seriesName ?: it.name) }
    .distinctBy { it.name }
    .filter { s -> s.nextEpisode(watched, position).let { position(it.url) > 0 || it.url !in watched } }
