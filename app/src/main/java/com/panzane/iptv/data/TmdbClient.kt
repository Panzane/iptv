package com.panzane.iptv.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.time.LocalDate
import java.time.format.DateTimeParseException
import java.util.concurrent.TimeUnit

class InvalidKeyException : IOException("Clé TMDB refusée")

/** Finds movies and shows on themoviedb.org, in French. TMDB also gives the IMDb id, used to look up the IMDb rating. */
class TmdbClient(http: OkHttpClient, private val apiKey: String, private val baseUrl: String = "https://api.themoviedb.org/3") {

    private val http = http.newBuilder().callTimeout(30, TimeUnit.SECONDS).build()

    /** @throws InvalidKeyException if TMDB refuses the key */
    suspend fun checkKey() {
        get("configuration")
    }

    /** The title's details, without IMDb rating; an info that isn't [TitleInfo.found] if TMDB doesn't know it. */
    suspend fun find(query: TitleQuery): TitleInfo {
        val id = search(query) ?: return TitleInfo(query.key, System.currentTimeMillis())
        return details(query, id)
    }

    /** Ids of the most popular movies or shows of the week, most popular first. */
    suspend fun trending(type: ContentType): List<Int> {
        return ids(if (type == ContentType.SERIES) "trending/tv/week" else "trending/movie/week", TRENDING_PAGES)
    }

    /** Ids of the movies (or shows) TMDB recommends to those who liked this one, best first. */
    suspend fun recommendations(type: ContentType, id: Int): List<Int> =
        ids("${if (type == ContentType.SERIES) "tv" else "movie"}/$id/recommendations", RECOMMENDATION_PAGES)

    /** The names of a season's episodes, by number; without those TMDB only calls "Épisode 3". Empty if it doesn't know the season. */
    suspend fun episodeNames(showId: Int, season: Int): Map<Int, String> {
        suspend fun names(language: String) = get("tv/$showId/season/$season", listOf("language" to language))
            ?.optJSONArray("episodes")?.objects().orEmpty()
            .associate { it.optInt("episode_number") to it.text("name")?.takeUnless(GENERIC_NAME::matches) }
        val french = names(LANGUAGE)
        // Not everything is translated
        val english = if (french.values.any { it == null }) names("en-US") else emptyMap()
        return french.mapNotNull { (number, name) -> (name ?: english[number])?.let { number to it } }.toMap()
    }

    /** When the latest episodes of a show came out, and the next ones will. Null if TMDB doesn't know it. */
    suspend fun schedule(showId: Int, today: LocalDate): Schedule? {
        val show = get("tv/$showId", listOf("language" to LANGUAGE)) ?: return null
        val last = show.optJSONObject("last_episode_to_air")?.airing()
        val next = show.optJSONObject("next_episode_to_air")?.airing()
        val since = today.minusDays(Schedule.RECENT_DAYS)
        // The show only has one of each, but a season may come out all at once, or be known in advance
        val seasons = setOfNotNull(last?.takeIf { it.date >= since }?.season, next?.season)
        val episodes = seasons.flatMap { season ->
            get("tv/$showId/season/$season", listOf("language" to LANGUAGE))?.optJSONArray("episodes")?.objects().orEmpty().mapNotNull { it.airing() }
        }.filter { it.date >= since }
        return Schedule(
            System.currentTimeMillis(), ended = next == null && show.text("status") in ENDED,
            (episodes + listOfNotNull(last, next)).distinctBy { it.season to it.episode }.sortedWith(compareBy({ it.date }, { it.season }, { it.episode })),
        )
    }

    private fun JSONObject.airing(): Airing? {
        val date = try { text("air_date")?.let(LocalDate::parse) } catch (e: DateTimeParseException) { null } ?: return null
        return Airing(optInt("season_number"), optInt("episode_number"), text("name")?.takeUnless(GENERIC_NAME::matches), date)
    }

    private suspend fun ids(path: String, pages: Int): List<Int> {
        val ids = LinkedHashSet<Int>()
        for (page in 1..pages) {
            val results = get(path, listOf("page" to page.toString()))?.optJSONArray("results")?.objects().orEmpty()
            if (results.isEmpty()) break
            results.mapTo(ids) { it.getInt("id") }
        }
        return ids.toList()
    }

    private suspend fun search(query: TitleQuery): Int? {
        val tv = query.type == ContentType.SERIES
        val years = if (query.year != null) listOf(query.year, null) else listOf(null)
        for (name in query.names) for (year in years) {
            val params = buildList {
                add("query" to name)
                add("language" to LANGUAGE)
                if (year != null) add((if (tv) "first_air_date_year" else "year") to year.toString())
            }
            val results = get(if (tv) "search/tv" else "search/movie", params)?.optJSONArray("results") ?: continue
            val candidates = results.objects().map {
                Candidate(
                    id = it.getInt("id"),
                    names = listOfNotNull(it.text(if (tv) "name" else "title"), it.text(if (tv) "original_name" else "original_title")),
                    year = it.year(if (tv) "first_air_date" else "release_date"),
                )
            }
            bestMatch(name, query.year, candidates)?.let { return it.id }
        }
        return null
    }

    private suspend fun details(query: TitleQuery, id: Int): TitleInfo {
        val tv = query.type == ContentType.SERIES
        val path = if (tv) "tv/$id" else "movie/$id"
        val d = get(path, listOf("language" to LANGUAGE, "append_to_response" to "external_ids"))
            ?: return TitleInfo(query.key, System.currentTimeMillis())
        val votes = d.optInt("vote_count")
        return TitleInfo(
            key = query.key,
            checkedAt = System.currentTimeMillis(),
            tmdbId = id,
            imdbId = d.text("imdb_id") ?: d.optJSONObject("external_ids")?.text("imdb_id"),
            title = d.text(if (tv) "name" else "title"),
            // Not everything is translated: better an English description than none
            overview = d.text("overview") ?: get(path, listOf("language" to "en-US"))?.text("overview"),
            year = d.year(if (tv) "first_air_date" else "release_date"),
            runtimeMinutes = d.optInt("runtime").takeIf { it > 0 },
            genres = d.optJSONArray("genres")?.objects()?.mapNotNull { it.text("name") }.orEmpty(),
            poster = d.text("poster_path")?.let { "$IMAGES/w342$it" },
            backdrop = d.text("backdrop_path")?.let { "$IMAGES/w780$it" },
            tmdbRating = if (votes > 0) Rating(d.optDouble("vote_average", 0.0).toFloat(), votes) else null,
        )
    }

    /** Null on 404. */
    private suspend fun get(path: String, params: List<Pair<String, String>> = emptyList()): JSONObject? {
        val url = "$baseUrl/$path".toHttpUrl().newBuilder()
        params.forEach { (k, v) -> url.addQueryParameter(k, v) }
        val request = Request.Builder().header("Accept", "application/json")
        // TMDB gives both a short "API key" and a long "read access token" (a JWT): accept either.
        if (apiKey.startsWith("ey")) request.header("Authorization", "Bearer $apiKey") else url.addQueryParameter("api_key", apiKey)
        request.url(url.build())

        repeat(4) {
            var retryAfterSeconds = 0L
            val json = withContext(Dispatchers.IO) {
                http.newCall(request.build()).execute().use { resp ->
                    when {
                        resp.isSuccessful -> try {
                            JSONObject(resp.body?.string().orEmpty())
                        } catch (e: JSONException) {
                            throw IOException("Réponse TMDB illisible", e) // e.g. a Wi-Fi login page
                        }
                        resp.code == 401 -> throw InvalidKeyException()
                        resp.code == 404 -> null
                        resp.code == 429 -> {
                            retryAfterSeconds = resp.header("Retry-After")?.toLongOrNull()?.coerceIn(1, 30) ?: 2
                            null
                        }
                        else -> throw IOException("TMDB : HTTP ${resp.code}")
                    }
                }
            }
            if (retryAfterSeconds == 0L) return json
            delay(retryAfterSeconds * 1000)
        }
        throw IOException("TMDB : trop de requêtes")
    }

    data class Candidate(val id: Int, val names: List<String>, val year: Int?)

    companion object {
        private const val LANGUAGE = "fr-FR"
        private val GENERIC_NAME = Regex("""[ÉEée]pisode\s*\d+""", RegexOption.IGNORE_CASE)
        private val ENDED = setOf("Ended", "Canceled")
        private const val TRENDING_PAGES = 25 // of 20 titles; many aren't in the playlist
        private const val RECOMMENDATION_PAGES = 2
        private const val IMAGES = "https://image.tmdb.org/t/p"

        /**
         * TMDB also searches titles it doesn't return (other languages), so a different name is accepted if the year
         * is right; but nothing is better than the description of another movie, so doubtful results are refused.
         */
        fun bestMatch(name: String, year: Int?, candidates: List<Candidate>): Candidate? {
            val wanted = TitleQuery.comparable(name)
            val wantedWords = wanted.split(' ').toSet()
            return candidates.map { c ->
                val nameScore = c.names.maxOfOrNull { n ->
                    val found = TitleQuery.comparable(n)
                    val words = found.split(' ').toSet()
                    when {
                        found == wanted -> 3
                        2 * (words intersect wantedWords).size >= (words union wantedWords).size -> 1
                        else -> 0
                    }
                } ?: 0
                val yearScore = when {
                    year == null || c.year == null -> 0
                    year == c.year -> 2
                    kotlin.math.abs(year - c.year) == 1 -> 1 // release dates differ between countries
                    else -> -3
                }
                c to nameScore + yearScore
            }.filter { it.second >= 2 }.maxByOrNull { it.second }?.first // first one (most relevant) on a tie
        }

        private fun JSONObject.text(name: String): String? = if (isNull(name)) null else optString(name).trim().ifEmpty { null }
        private fun JSONObject.year(name: String): Int? = text(name)?.take(4)?.toIntOrNull()
        private fun JSONArray.objects(): List<JSONObject> = (0 until length()).mapNotNull { optJSONObject(it) }
    }
}
