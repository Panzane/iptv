package com.panzane.iptv.data

/** The copies of each movie that only differ by language or quality, by URL; those with a single one are left out. */
data class MovieVersions(private val byUrl: Map<String, List<Entry>>) {

    /** All the versions of this movie, in the order of the playlist. */
    fun of(movie: Entry): List<Entry> = byUrl[movie.url] ?: listOf(movie)

    /** Each movie once: the first of its versions in [movies]. */
    fun distinct(movies: List<Entry>): List<Entry> = movies.distinctBy { byUrl[it.url]?.first()?.url ?: it.url }

    companion object {
        /** The same movie for TMDB or, when it isn't known there, the same name and year. */
        fun find(movies: List<Entry>, query: (Entry) -> TitleQuery, info: (Entry) -> TitleInfo?): MovieVersions {
            val same = movies.distinctBy { it.url }.groupBy { info(it)?.tmdbId?.toString() ?: query(it).key }.values
                .filter { it.size > 1 }.flatMap { splitByYear(it, query, info) }.filter { it.size > 1 }
            return MovieVersions(same.flatMap { versions -> versions.map { it.url to versions } }.toMap())
        }

        /** A remake may have been taken for the original. One year apart is the same movie: not released everywhere at once. */
        private fun splitByYear(movies: List<Entry>, query: (Entry) -> TitleQuery, info: (Entry) -> TitleInfo?): List<List<Entry>> {
            val years = movies.mapNotNull { query(it).year }.distinct().sorted()
            val firstYears = years.filterIndexed { i, year -> i == 0 || year - years[i - 1] > 1 }
            if (firstYears.size < 2) return listOf(movies)
            return movies.groupBy { e ->
                val year = query(e).year ?: info(e)?.year
                firstYears.lastOrNull { year != null && it <= year } ?: firstYears.first()
            }.values.toList()
        }
    }
}

/** Whether any version of this movie is among the [favorites]. */
fun MovieVersions?.isFavorite(movie: Entry, favorites: Set<String>): Boolean =
    (this?.of(movie) ?: listOf(movie)).any { it.url in favorites }

private val year = Regex("""(?<!\d)(?:19|20)\d{2}(?!\d)""")
private val separators = Regex("""[\s()\[\]|:,–-]+""")

/** What tells each version from the others: `L'Odyssée (4K) HDR 2026` is "4K HDR". The category when that isn't enough. */
fun versionLabels(versions: List<Entry>, query: (Entry) -> TitleQuery): List<String> {
    val tags = versions.map { e ->
        val withoutNames = query(e).names.fold(e.name) { rest, name -> rest.replaceFirst(name, " ") }
        separators.replace(year.replace(withoutNames, " "), " ").trim()
    }
    val labels = versions.mapIndexed { i, e ->
        if (tags[i].isEmpty()) e.group else if (tags.count { it == tags[i] } > 1) "${tags[i]} · ${e.group}" else tags[i]
    }
    return labels.mapIndexed { i, label ->
        if (labels.count { it == label } == 1) label else "$label (${labels.take(i + 1).count { it == label }})"
    }
}
