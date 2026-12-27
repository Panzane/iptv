package com.panzane.iptv.data

/** What stands for a show among the favorites, where channels and movies have their URL. */
fun seriesKey(s: Series) = "series:${s.name}"

/** The favorite channels, in the order chosen by the user; those never placed come last, in the playlist's order. */
fun Library.favoriteChannels(favorites: Set<String>, order: List<String>): List<Entry> {
    val rank = order.withIndex().associate { (i, url) -> url to i }
    return live.filter { it.url in favorites }.distinctBy { it.url }.sortedBy { rank[it.url] ?: Int.MAX_VALUE }
}

/** [shown] in its new order, then the favorites missing from the current playlist: they may come back. */
fun mergeOrder(shown: List<String>, previous: List<String>): List<String> = (shown + previous).distinct()

fun <T> List<T>.moved(from: Int, to: Int): List<T> = toMutableList().apply { add(to, removeAt(from)) }

/** Where an item goes when moved by [dx] places or [dy] rows in a grid: nowhere past the edges. */
fun gridTarget(index: Int, count: Int, columns: Int, dx: Int, dy: Int): Int {
    if (dy > 0 && index / columns < (count - 1) / columns) return minOf(index + columns, count - 1) // the last row may be shorter
    return (index + dx + dy * columns).takeIf { it in 0 until count } ?: index
}
