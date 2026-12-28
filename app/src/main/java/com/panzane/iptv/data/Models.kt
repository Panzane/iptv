package com.panzane.iptv.data

enum class ContentType { LIVE, MOVIE, SERIES }

/** One playable entry of the M3U file. */
data class Entry(
    val id: Int,
    val name: String,
    val url: String,
    val logo: String?,
    val group: String,
    val type: ContentType,
    val tvgId: String? = null,
    /** Only for [ContentType.SERIES]: the show this episode belongs to. */
    val seriesName: String? = null,
    val season: Int? = null,
    val episode: Int? = null,
    /** HTTP headers some providers require (#EXTVLCOPT:http-user-agent / http-referrer). */
    val userAgent: String? = null,
    val referrer: String? = null,
) {
    val isLive get() = type == ContentType.LIVE
    /** A past programme of a channel, not in the playlist: see [ReplayRepository]. */
    val isReplay get() = id < 0
}

/** A TV show: episodes grouped by show name, sorted by season/episode. */
data class Series(
    val name: String,
    val group: String,
    val poster: String?,
    val episodes: List<Entry>,
) {
    val seasons: Map<Int, List<Entry>> by lazy { episodes.groupBy { it.season ?: 1 }.toSortedMap() }
}

class Library(
    val entries: List<Entry>,
) {
    val live: List<Entry> = entries.filter { it.type == ContentType.LIVE }
    val movies: List<Entry> = entries.filter { it.type == ContentType.MOVIE }
    val series: List<Series> = entries.asSequence()
        .filter { it.type == ContentType.SERIES }
        .groupBy { it.seriesName ?: it.name }
        .map { (name, eps) ->
            val sorted = eps.sortedWith(compareBy({ it.season ?: 1 }, { it.episode ?: Int.MAX_VALUE }, { it.name }))
            Series(name, eps.first().group, eps.firstNotNullOfOrNull { it.logo }, sorted)
        }
        .sortedBy { it.name.lowercase() }

    val liveByGroup: Map<String, List<Entry>> = live.groupBy { it.group }
    val liveGroups: List<String> = liveByGroup.keys.toList()
    val movieGroups: List<String> = movies.map { it.group }.distinct()
    val seriesGroups: List<String> = series.map { it.group }.distinct()

    private val seriesByName = series.associateBy { it.name }
    private val byUrl by lazy { entries.associateBy { it.url } }

    fun entryByUrl(url: String): Entry? = byUrl[url]

    fun entry(id: Int): Entry? = entries.getOrNull(id)
    fun series(name: String): Series? = seriesByName[name]

    companion object {
        val EMPTY = Library(emptyList())
    }
}
