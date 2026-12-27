package com.panzane.iptv.data

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException

// Favorites as a file, to keep or to take to another device. They are known by their URL here, but that has the user's
// name and password: the file has what is needed to find them again in a playlist instead, even one from another account.

private const val FORMAT = "iptv-player-favorites"
private const val CHANNEL = "channel"
private const val MOVIE = "movie"
private const val SERIES = "series"

class ExportedFavorites(val json: String, val count: Int, /** Not in the current playlist, so without a name. */ val missing: Int)

/** [keys] are those to add to the favorites, [missing] the names that aren't in the playlist. */
class ImportedFavorites(val keys: List<String>, val missing: List<String>)

/** Xtream Codes number of a channel or movie: stays the same with another account. Anything else could be a password. */
private fun streamNumber(url: String): String? =
    url.substringBefore('?').substringAfterLast('/').substringBefore('.').takeIf { it.isNotEmpty() && it.all(Char::isDigit) }

fun Library.exportFavorites(favorites: Set<String>, order: List<String>): ExportedFavorites {
    val items = JSONArray()
    fun add(type: String, e: Entry) {
        items.put(JSONObject().put("type", type).put("name", e.name).put("group", e.group).putOpt("stream", streamNumber(e.url)))
    }
    favoriteChannels(favorites, order).forEach { add(CHANNEL, it) }
    movies.filter { it.url in favorites }.distinctBy { it.url }.forEach { add(MOVIE, it) }
    series.filter { seriesKey(it) in favorites }.forEach { items.put(JSONObject().put("type", SERIES).put("name", it.name)) }
    val json = JSONObject().put("format", FORMAT).put("version", 1).put("favorites", items)
    return ExportedFavorites(json.toString(2), items.length(), favorites.size - items.length())
}

/** @throws IOException if it isn't a file made by [exportFavorites] */
fun Library.importFavorites(json: String): ImportedFavorites {
    val items = try {
        val root = JSONObject(json)
        if (root.optString("format") != FORMAT) throw JSONException("other format")
        root.getJSONArray("favorites").let { all -> List(all.length()) { all.getJSONObject(it) } }
            .onEach { it.getString("type"); it.getString("name") }
    } catch (e: JSONException) {
        throw IOException("Ce fichier ne contient pas de favoris exportés", e)
    }
    val names = items.mapTo(HashSet()) { it.getString("name") }
    val channels = live.filter { it.name in names }.groupBy { it.name }
    val films = movies.filter { it.name in names }.groupBy { it.name }

    val missing = ArrayList<String>()
    val keys = items.mapNotNull { item ->
        val name = item.getString("name")
        // Several may have the same name: the same stream if possible, or else the same category
        fun find(all: Map<String, List<Entry>>): String? = all[name]?.let { same ->
            val stream = item.optString("stream")
            same.find { stream.isNotEmpty() && streamNumber(it.url) == stream } ?: same.find { it.group == item.optString("group") } ?: same.first()
        }?.url
        val key = when (item.getString("type")) {
            CHANNEL -> find(channels)
            MOVIE -> find(films)
            SERIES -> series(name)?.let(::seriesKey)
            else -> null
        }
        if (key == null) missing += name
        key
    }
    return ImportedFavorites(keys.distinct(), missing)
}
