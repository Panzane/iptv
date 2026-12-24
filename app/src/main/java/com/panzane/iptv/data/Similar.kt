package com.panzane.iptv.data

/**
 * Playlist movies (or shows) to suggest with [title]: those TMDB recommends for it ([recommended] ids, best first), completed
 * with the best rated ones of the same genres. Each one appears once, whatever its number of copies.
 */
fun <T> similarTitles(
    title: TitleInfo, recommended: List<Int>, candidates: List<T>, info: (T) -> TitleInfo?, limit: Int = 21,
): List<T> {
    val known = candidates.mapNotNull { e -> info(e)?.takeIf { it.found && it.tmdbId != title.tmdbId }?.let { e to it } }
        .distinctBy { it.second.tmdbId }
    val byId = known.associateBy { it.second.tmdbId }
    val fromTmdb = recommended.distinct().mapNotNull { byId[it] }
    val genres = title.genres.toSet()
    val sameGenres = if (genres.isEmpty()) emptyList() else (known - fromTmdb.toSet())
        .map { (e, i) ->
            val common = i.genres.count { it in genres }
            Triple(e, common.toFloat() / (genres.size + i.genres.size - common), i.rating?.weighted ?: 0f)
        }
        .filter { it.second >= 0.5f }
        .sortedWith(compareByDescending<Triple<T, Float, Float>> { it.second }.thenByDescending { it.third })
        .map { it.first }
    return (fromTmdb.map { it.first } + sameGenres).take(limit)
}
