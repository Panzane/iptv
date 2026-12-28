package com.panzane.iptv

import com.panzane.iptv.data.ContentType.MOVIE
import com.panzane.iptv.data.ContentType.SERIES
import com.panzane.iptv.data.Entry
import com.panzane.iptv.data.ImdbRatings
import com.panzane.iptv.data.InvalidKeyException
import com.panzane.iptv.data.Rating
import com.panzane.iptv.data.SortOrder
import com.panzane.iptv.data.TitleInfo
import com.panzane.iptv.data.TitleQuery
import com.panzane.iptv.data.TmdbClient
import com.panzane.iptv.data.TmdbClient.Candidate
import com.panzane.iptv.data.similarTitles
import com.panzane.iptv.data.sortedByOrder
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.CopyOnWriteArrayList
import java.util.zip.GZIPOutputStream
import kotlin.concurrent.thread

class TitlesTest {
    private val requests = CopyOnWriteArrayList<String>()
    /** First match on the request line wins. */
    private val responses = LinkedHashMap<String, Pair<Int, String>>()

    private val server = ServerSocket(0, 16, InetAddress.getByName("127.0.0.1")).also { server ->
        thread(isDaemon = true) {
            while (true) {
                val socket = try { server.accept() } catch (_: IOException) { break }
                socket.use {
                    val request = it.getInputStream().bufferedReader().lineSequence().takeWhile(String::isNotEmpty).toList()
                    requests += request.first()
                    val (code, body) = responses.entries.firstOrNull { r -> r.key in request.first() }?.value ?: (404 to "{}")
                    val bytes = body.toByteArray()
                    it.getOutputStream().write("HTTP/1.1 $code X\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n\r\n".toByteArray() + bytes)
                }
            }
        }
    }
    private val tmdb = TmdbClient(OkHttpClient(), "k", "http://127.0.0.1:${server.localPort}/3")

    @After fun tearDown() = server.close()

    private fun check(raw: String, year: Int?, vararg names: String) {
        val q = TitleQuery.parse(MOVIE, raw)
        assertEquals(raw, names.toList() to year, q.names to q.year)
    }

    @Test fun titlesAsFoundInPlaylists() {
        check("Summit Fever (MULTI) FHD 2022", 2022, "Summit Fever")
        check("Rush Hour  (FR) FHD 1998", 1998, "Rush Hour")
        check("Love Again : Un peu, beaucoup (MULTI) FHD 2023", 2023, "Love Again : Un peu, beaucoup")
        check("Au-delà du silence (VOST FR) 1996", 1996, "Au-delà du silence")
        check("Foggy Mountain (MILTI) FHD 2023", 2023, "Foggy Mountain")
        check("Seaspiracy (VOST FR) HD", null, "Seaspiracy")
        check("Emprise(s) l'affaire Lydie|BRUTX| (FR) FHD 2021", 2021, "Emprise(s) l'affaire Lydie", "BRUTX")
        check("Frères d'armes | Band of Brothers (MULTI) FHD", null, "Frères d'armes", "Band of Brothers")
        check("ليلة بكى فيها القمر - 1980", 1980, "ليلة بكى فيها القمر")
        check("(DZ) عطلة المفتش الطاهر", null, "عطلة المفتش الطاهر")
        check("FR - Le Dîner de cons (1998)", 1998, "Le Dîner de cons")
        check("Titre [DOLBY VISION] 2020", 2020, "Titre")
        check("Le Retour du Jedi - 1983 [DOLBY VISION]", 1983, "Le Retour du Jedi")
        check("L'Île rouge (FR) FHD2023", 2023, "L'Île rouge")
        check("Johnny English contre-attaque (True FR MULTI) 2018 HD", 2018, "Johnny English contre-attaque")
        check("(DZ) FHD مشاعر", null, "مشاعر")
        check("FHD (EG) كلبش", null, "كلبش")
        check("Dune 2021 4K", null, "Dune 2021")
    }

    @Test fun yearsThatBelongToTheTitle() {
        check("Blade Runner 2049 (MULTI) FHD 2017", 2017, "Blade Runner 2049")
        check("Blade Runner 2049 (MULTI) FHD", null, "Blade Runner 2049")
        check("Le Marrakech du Rire 2019 (FR) HD 2019", 2019, "Le Marrakech du Rire 2019")
        check("1917 (MULTI) FHD 2019", 2019, "1917")
        check("1917", null, "1917")
        check("9/11 (FR) 2017", 2017, "9/11")
    }

    @Test fun ordinaryTitlesAreLeftAlone() {
        check("X-Men: Apocalypse", null, "X-Men: Apocalypse")
        check("IT", null, "IT")
        check("How to Sell Drugs Online (Fast) (MULTI) FHD", null, "How to Sell Drugs Online (Fast)")
        check("[REC] (FR) 2007", 2007, "[REC]")
        check("Dieudonné - Mahmoud (FR) 2010", 2010, "Dieudonné - Mahmoud")
    }

    @Test fun copiesOfATitleShareItsInformation() {
        assertEquals(TitleQuery.parse(MOVIE, "Le Grinch (MULTI) FHD 2000").key, TitleQuery.parse(MOVIE, "LE GRINCH (4K) HDR 2000").key)
        assertTrue(TitleQuery.parse(MOVIE, "Fargo").key != TitleQuery.parse(SERIES, "Fargo").key)
    }

    @Test fun bestMatchUsesNameAndYear() {
        val old = Candidate(1, listOf("Dune"), 1984)
        val new = Candidate(2, listOf("Dune : Première partie", "Dune"), 2021)
        assertEquals(new, TmdbClient.bestMatch("Dune", 2021, listOf(old, new)))
        assertEquals(old, TmdbClient.bestMatch("Dune", 1984, listOf(new, old)))
        assertEquals(new, TmdbClient.bestMatch("Dune", null, listOf(new, old))) // most relevant
        assertNull(TmdbClient.bestMatch("Dune", 2000, listOf(new, old)))
        assertNull(TmdbClient.bestMatch("The Kitchen", null, listOf(Candidate(3, listOf("Hell's Kitchen Nightmare"), 2005))))
    }

    @Test fun findsAMovie() = runBlocking {
        responses["/search/movie?query=Inception"] = 200 to
            """{"results":[{"id":27205,"title":"Inception","original_title":"Inception","release_date":"2010-07-15"}]}"""
        responses["/movie/27205?language=fr-FR"] = 200 to """{"title":"Inception","overview":"","release_date":"2010-07-15",
            "runtime":148,"genres":[{"id":1,"name":"Action"}],"vote_average":8.4,"vote_count":37000,"imdb_id":"tt1375666",
            "poster_path":"/p.jpg","backdrop_path":null}"""
        responses["/movie/27205?language=en-US"] = 200 to """{"overview":"A thief"}"""
        val info = tmdb.find(TitleQuery.parse(MOVIE, "Inception (MULTI) FHD 2010"))
        assertEquals("tt1375666", info.imdbId)
        assertEquals("A thief", info.overview) // not translated
        assertEquals(Rating(8.4f, 37000), info.tmdbRating)
        assertEquals(listOf("Action"), info.genres)
        assertEquals("https://image.tmdb.org/t/p/w342/p.jpg", info.poster)
        assertNull(info.backdrop)
        assertTrue(requests.first(), "year=2010" in requests.first())
    }

    @Test fun findsAShowByItsSecondName() = runBlocking {
        responses["/search/tv?query=Band"] = 200 to """{"results":[{"id":4613,"name":"Band of Brothers","first_air_date":"2001-09-09"}]}"""
        responses["/search/tv"] = 200 to """{"results":[]}"""
        responses["/tv/4613"] = 200 to """{"name":"Band of Brothers","overview":"Easy","external_ids":{"imdb_id":"tt0185906"}}"""
        val info = tmdb.find(TitleQuery.parse(SERIES, "Frères d'armes | Band of Brothers (MULTI) FHD"))
        assertEquals("tt0185906", info.imdbId)
        assertNull(info.tmdbRating)
    }

    @Test fun episodeNamesInEnglishWhenNotTranslated() = runBlocking {
        responses["/tv/615/season/2?language=fr"] = 200 to """{"episodes":[{"episode_number":1,"name":"Bon voyage"},
            {"episode_number":2,"name":"Épisode 2"},{"episode_number":3,"name":"Épisode 3"}]}"""
        responses["/tv/615/season/2?language=en"] = 200 to """{"episodes":[{"episode_number":1,"name":"I Second That Emotion"},
            {"episode_number":2,"name":"Brannigan"},{"episode_number":3,"name":"Episode 3"}]}"""
        assertEquals(mapOf(1 to "Bon voyage", 2 to "Brannigan"), tmdb.episodeNames(615, 2))
        assertEquals(emptyMap<Int, String>(), tmdb.episodeNames(615, 9)) // unknown season
    }

    @Test fun datesOfTheNextEpisodes() = runBlocking {
        responses["/tv/9/season/2"] = 200 to """{"episodes":[{"season_number":2,"episode_number":1,"name":"Vieux","air_date":"2026-11-01"},
            {"season_number":2,"episode_number":7,"name":"Hier","air_date":"2026-12-27"},{"season_number":2,"episode_number":8,"name":"Épisode 8",
            "air_date":"2027-01-03"},{"season_number":2,"episode_number":9,"name":"Plus tard","air_date":null}]}"""
        responses["/tv/9?"] = 200 to """{"status":"Returning Series",
            "last_episode_to_air":{"season_number":2,"episode_number":7,"name":"Hier","air_date":"2026-12-27"},
            "next_episode_to_air":{"season_number":2,"episode_number":8,"name":"Épisode 8","air_date":"2027-01-03"}}"""
        val schedule = tmdb.schedule(9, java.time.LocalDate.of(2026, 12, 28))!!
        assertEquals(listOf(7 to "Hier", 8 to null), schedule.episodes.map { it.episode to it.name })
        assertFalse(schedule.ended)
        assertNull(tmdb.schedule(10, java.time.LocalDate.of(2026, 12, 28)))
    }

    @Test fun unknownTitleAndRefusedKey() {
        responses["query=Rien"] = 200 to """{"results":[]}"""
        responses["query=Interdit"] = 401 to "{}"
        assertFalse(runBlocking { tmdb.find(TitleQuery.parse(MOVIE, "Rien")) }.found)
        assertThrows(InvalidKeyException::class.java) { runBlocking { tmdb.find(TitleQuery.parse(MOVIE, "Interdit")) } }
    }

    @Test fun readsImdbRatings() {
        val gz = ByteArrayOutputStream().also { out ->
            GZIPOutputStream(out).use {
                it.write("tconst\taverageRating\tnumVotes\ntt0111161\t9.3\t3276938\ntt53848903\t10.0\t7\ntt0000001\t5.7\t2250\n".toByteArray())
            }
        }
        val table = ImdbRatings.parse(gz.toByteArray().inputStream())
        assertEquals(3, table.size)
        assertEquals(Rating(9.3f, 3276938), table["tt0111161"])
        assertEquals(Rating(10f, 7), table["tt53848903"])
        assertEquals(Rating(5.7f, 2250), table["tt0000001"])
        assertNull(table["tt0000002"])
        assertNull(table["tt99999999"])
    }

    @Test fun popularFirstThenPlaylistOrder() {
        responses["/trending/tv/week?page=1&"] = 200 to """{"results":[{"id":7},{"id":3}]}"""
        responses["/trending/tv/week?page=2&"] = 200 to """{"results":[{"id":3},{"id":9}]}"""
        val ids = runBlocking { tmdb.trending(SERIES) }
        assertEquals(listOf(7, 3, 9), ids)
        val known = mapOf("a" to 1, "b" to 3, "c" to 7)
        val sorted = listOf("a", "unknown", "b", "c").sortedByOrder(
            SortOrder.POPULAR, { it }, { TitleQuery.parse(SERIES, it) }, { n -> known[n]?.let { TitleInfo(n, 0, it) } },
            ids.withIndex().associate { (rank, id) -> id to rank },
        )
        assertEquals(listOf("c", "b", "a", "unknown"), sorted)
    }

    @Test fun similarTitlesArePlayableAndListedOnce() {
        fun movie(id: Int, name: String) = Entry(id, name, "http://x/$id", null, "Films", MOVIE)
        fun info(id: Int, rating: Float, vararg genres: String) =
            TitleInfo("$id", 0, id, genres = genres.toList(), imdbRating = Rating(rating, 100_000))
        val infos = mapOf(
            "Dune" to info(1, 8f, "SF", "Aventure"), "Dune 4K" to info(1, 8f, "SF", "Aventure"),
            "Conseillé" to info(2, 5f, "Drame"), "Conseillé 4K" to info(2, 5f, "Drame"),
            "SF moyen" to info(3, 6f, "SF", "Aventure"), "SF bon" to info(4, 9f, "SF", "Aventure"),
            "Comédie" to info(5, 9f, "Comédie"),
        )
        val library = (infos.keys + "Inconnu").mapIndexed { i, n -> movie(i, n) }
        val similar = similarTitles(infos.getValue("Dune"), listOf(99, 2), library, { infos[it.name] })
        assertEquals(listOf("Conseillé", "SF bon", "SF moyen"), similar.map { it.name })
    }

    @Test fun bestRatedFirst() {
        val infos = mapOf("few votes" to Rating(10f, 5), "classic" to Rating(9.3f, 3_000_000), "bad" to Rating(3f, 50_000))
        val sorted = listOf("unknown", "bad", "few votes", "classic").sortedByOrder(
            SortOrder.RATING, { it }, { TitleQuery.parse(MOVIE, it) }, { n -> infos[n]?.let { TitleInfo(n, 0, 1, imdbRating = it) } },
        )
        assertEquals(listOf("classic", "few votes", "bad", "unknown"), sorted)
    }
}
