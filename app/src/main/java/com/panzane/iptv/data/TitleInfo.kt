package com.panzane.iptv.data

/** What is known about a movie or a show. [tmdbId] is null when it was looked up but not found. */
data class TitleInfo(
    val key: String,
    val checkedAt: Long,
    val tmdbId: Int? = null,
    val imdbId: String? = null,
    val title: String? = null,
    val overview: String? = null,
    val year: Int? = null,
    val runtimeMinutes: Int? = null,
    val genres: List<String> = emptyList(),
    val poster: String? = null,
    val backdrop: String? = null,
    val tmdbRating: Rating? = null,
    val imdbRating: Rating? = null,
) {
    val found get() = tmdbId != null
    /** The IMDb rating, or TMDB's for titles IMDb has no votes for. */
    val rating: Rating? get() = imdbRating ?: tmdbRating
}

data class Rating(val value: Float, val votes: Int) {
    /** For ranking: pulls ratings with few votes towards the average, so that a 10/10 from 5 people isn't on top. */
    val weighted: Float get() = (value * votes + AVERAGE * PRIOR_VOTES) / (votes + PRIOR_VOTES)

    private companion object {
        const val AVERAGE = 6f
        const val PRIOR_VOTES = 1000f
    }
}

enum class SortOrder(val label: String) {
    POPULAR("Populaires"),
    PLAYLIST("Ordre de la playlist"),
    RATING("Mieux notés"),
    YEAR("Plus récents"),
    NAME("De A à Z");

    val needsInfo get() = this == POPULAR || this == RATING || this == YEAR
    /** Can't be offered without a TMDB key. */
    val needsKey get() = this == POPULAR || this == RATING
}

/** Titles without the information sorted on go last; ties keep the playlist order. */
fun <T> List<T>.sortedByOrder(
    order: SortOrder, name: (T) -> String, query: (T) -> TitleQuery, info: (T) -> TitleInfo?,
    /** Position in this week's most popular titles, by TMDB id. */
    popularity: Map<Int, Int> = emptyMap(),
): List<T> =
    when (order) {
        SortOrder.POPULAR -> sortedByKey { -(popularity[info(it)?.tmdbId] ?: Int.MAX_VALUE) }
        SortOrder.PLAYLIST -> this
        SortOrder.RATING -> sortedByKey { info(it)?.rating?.weighted ?: -1f }
        SortOrder.YEAR -> sortedByKey { info(it)?.year ?: query(it).year ?: 0 }
        SortOrder.NAME -> map { it to TitleQuery.comparable(name(it)) }.sortedBy { it.second }.map { it.first }
    }

private fun <T, K : Comparable<K>> List<T>.sortedByKey(key: (T) -> K): List<T> =
    map { it to key(it) }.sortedByDescending { it.second }.map { it.first }
