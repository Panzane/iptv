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
