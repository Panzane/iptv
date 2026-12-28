package com.panzane.iptv.data

import android.content.Context
import android.net.ConnectivityManager
import com.panzane.iptv.BuildConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.time.LocalDate
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

sealed interface IndexState {
    data object Idle : IndexState
    data class Running(val done: Int, val total: Int) : IndexState
    /** Not started by itself on mobile data: a big playlist means thousands of requests. */
    data class WaitingForWifi(val remaining: Int) : IndexState
    data class Failed(val message: String) : IndexState
}

/**
 * Ratings, descriptions and genres of the playlist's movies and shows. They are all looked up in the background
 * (needed to rank them), a title being opened right away. Does nothing until the user has entered a TMDB key.
 */
class TitleRepository(context: Context, private val http: OkHttpClient, private val playlist: PlaylistRepository) {

    private val prefs = context.getSharedPreferences("titles", Context.MODE_PRIVATE)
    private val connectivity = context.getSystemService(ConnectivityManager::class.java)
    private val store = TitleStore(context)
    private val ratings = ImdbRatings(File(context.cacheDir, "imdb-ratings.tsv.gz"), http)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private val _apiKey = MutableStateFlow(prefs.getString(KEY_API, null) ?: BUILT_IN_KEY)
    val apiKey: StateFlow<String?> = _apiKey.asStateFlow()

    private val _titles = MutableStateFlow<Map<String, TitleInfo>>(emptyMap())
    /** By [TitleQuery.key]. */
    val titles: StateFlow<Map<String, TitleInfo>> = _titles.asStateFlow()

    private val _popularity = MutableStateFlow(
        listOf(ContentType.MOVIE, ContentType.SERIES).associateWith { ranks(prefs.getString(KEY_POPULAR + it.name, null).orEmpty()) }
    )
    /** This week's most popular movies and shows: TMDB id to position. */
    val popularity: StateFlow<Map<ContentType, Map<Int, Int>>> = _popularity.asStateFlow()

    private val _indexState = MutableStateFlow<IndexState>(IndexState.Idle)
    val indexState: StateFlow<IndexState> = _indexState.asStateFlow()

    private val queries = ConcurrentHashMap<String, TitleQuery>()
    /** What TMDB recommends for each title that was opened, kept for a week: "date|id,id,id". */
    private val recommendations = context.getSharedPreferences("recommendations", Context.MODE_PRIVATE)
    /** The names of the episodes of each season that was opened: "date|{number: name}". */
    private val episodes = context.getSharedPreferences("episodes", Context.MODE_PRIVATE)
    /** By TMDB id: see [Schedule]. */
    private val savedSchedules = context.getSharedPreferences("schedules", Context.MODE_PRIVATE)
    private val _schedules = MutableStateFlow(
        savedSchedules.all.mapNotNull { (id, json) -> Schedule.fromJson(json as String)?.let { id.toInt() to it } }.toMap()
    )
    /** The episodes that just came out or are to come, by TMDB id, for the shows given to [refreshSchedules]. */
    val schedules: StateFlow<Map<Int, Schedule>> = _schedules.asStateFlow()
    private val manualStarts = MutableStateFlow(0)
    private val loaded = scope.launch(Dispatchers.IO) {
        val saved = store.all()
        _titles.update { saved + it }
        val old = recommendations.all.filterValues { it !is String || isOld(it) }.keys
        if (old.isNotEmpty()) recommendations.edit().apply { old.forEach(::remove) }.apply()
    }

    private val _movieVersions = MutableStateFlow<MovieVersions?>(null)
    /** Null until the playlist and what is known about its titles are loaded. */
    val movieVersions: StateFlow<MovieVersions?> = _movieVersions.asStateFlow()

    init {
        playlist.versionsOf = { _movieVersions.value?.of(it) ?: listOf(it) }
        scope.launch {
            loaded.join()
            combine(playlist.state, _titles, ::Pair).conflate().collect { (state, titles) ->
                if (state !is LibraryState.Ready) return@collect
                _movieVersions.value = MovieVersions.find(state.library.movies, ::query) { titles[query(it).key] }
                delay(VERSIONS_MS) // titles keep coming while the playlist is being looked up
            }
        }
        scope.launch {
            loaded.join()
            var handledStarts = 0
            combine(playlist.state, _apiKey, manualStarts, ::Triple).collectLatest { (state, key, starts) ->
                val manual = starts > handledStarts
                _indexState.value = IndexState.Idle
                if (state is LibraryState.Ready && key != null) {
                    handledStarts = starts
                    coroutineScope {
                        launch { refreshPopularity(key) }
                        index(state.library, key, evenIfMetered = manual)
                    }
                }
            }
        }
    }

    fun query(e: Entry): TitleQuery = query(e.type, e.name)
    fun query(s: Series): TitleQuery = query(ContentType.SERIES, s.name)
    private fun query(type: ContentType, name: String) =
        queries.getOrPut("${type.name}|$name") { TitleQuery.parse(type, name) }

    /** Checks the key with TMDB before keeping it. Returns an error message, or null. */
    suspend fun setApiKey(key: String): String? = try {
        TmdbClient(http, key).checkKey()
        prefs.edit().putString(KEY_API, key).apply()
        _apiKey.value = key
        null
    } catch (_: InvalidKeyException) {
        "TMDB refuse cette clé"
    } catch (_: IOException) {
        "TMDB est injoignable, réessaie plus tard"
    } catch (_: IllegalArgumentException) {
        "Cette clé contient des caractères invalides" // can't be sent as an HTTP header
    }

    fun removeApiKey() {
        prefs.edit().remove(KEY_API).apply()
        _apiKey.value = BUILT_IN_KEY
    }

    fun startIndexing() = manualStarts.update { it + 1 }

    /** For a title being opened. Does nothing if it is already known, or on failure. */
    suspend fun lookUp(query: TitleQuery) {
        val key = _apiKey.value ?: return
        loaded.join()
        if (!needsLookup(query)) return
        try {
            val info = TmdbClient(http, key).find(query)
            save(listOf(info)) // shown now: the ratings may have to be downloaded first
            if (info.imdbId != null) save(listOf(info.withImdbRating(ratings.load(download = !connectivity.isActiveNetworkMetered))))
        } catch (_: IOException) {
            // The background indexing reports errors; this title will be tried again next time
        }
    }

    /** Movies of the playlist similar to this one, among those already looked up. */
    suspend fun similarMovies(movie: TitleInfo): List<Entry> = similar(ContentType.MOVIE, movie, playlist.library.movies, ::query)

    /** The same for shows. */
    suspend fun similarSeries(show: TitleInfo): List<Series> = similar(ContentType.SERIES, show, playlist.library.series, ::query)

    private suspend fun <T> similar(type: ContentType, title: TitleInfo, candidates: List<T>, query: (T) -> TitleQuery): List<T> {
        val id = title.tmdbId ?: return emptyList()
        val recommended = recommendations(type, id)
        return withContext(Dispatchers.Default) {
            val titles = _titles.value
            similarTitles(title, recommended, candidates, { titles[query(it).key] })
        }
    }

    private suspend fun recommendations(type: ContentType, id: Int): List<Int> {
        val saved = recommendations.getString("${type.name}:$id", null)
        val known = saved?.substringAfter('|')?.split(',')?.mapNotNull(String::toIntOrNull)
        if (known != null && !isOld(saved)) return known
        val key = _apiKey.value ?: return known.orEmpty()
        return try {
            TmdbClient(http, key).recommendations(type, id).also {
                recommendations.edit().putString("${type.name}:$id", "${System.currentTimeMillis()}|${it.joinToString(",")}").apply()
            }
        } catch (_: IOException) {
            known.orEmpty() // those of the same genres are still found
        }
    }

    /** Asks again, once a day, for the schedules of these shows. False when some couldn't be. */
    suspend fun refreshSchedules(showIds: Collection<Int>): Boolean {
        val key = _apiKey.value ?: return false
        val now = System.currentTimeMillis()
        val due = showIds.distinct().filter { now - (_schedules.value[it]?.checkedAt ?: 0) > SCHEDULE_MAX_AGE_MS }
        val tmdb = TmdbClient(http, key)
        val requests = Semaphore(PARALLEL_LOOKUPS)
        return coroutineScope {
            due.map { id ->
                async {
                    try {
                        val schedule = requests.withPermit { tmdb.schedule(id, LocalDate.now()) } ?: Schedule(now, false, emptyList())
                        savedSchedules.edit().putString("$id", schedule.toJson()).apply()
                        _schedules.update { it + (id to schedule) }
                        true
                    } catch (_: IOException) {
                        false // the previous one is kept
                    }
                }
            }.awaitAll().all { it }
        }
    }

    /** The names of the episodes of a season already looked up, by number. */
    fun knownEpisodeNames(showId: Int, season: Int): Map<Int, String> =
        episodes.getString("$showId:$season", null)?.substringAfter('|')?.let { saved ->
            runCatching { JSONObject(saved).run { keys().asSequence().associate { it.toInt() to getString(it) } } }.getOrNull()
        }.orEmpty()

    /** Looks them up if needed, again after a week: a season may still be running. */
    suspend fun episodeNames(showId: Int, season: Int): Map<Int, String> {
        val saved = episodes.getString("$showId:$season", null)
        val known = knownEpisodeNames(showId, season)
        if (saved != null && !isOld(saved)) return known
        val key = _apiKey.value ?: return known
        return try {
            TmdbClient(http, key).episodeNames(showId, season).also { names ->
                val json = JSONObject(names.mapKeys { it.key.toString() })
                episodes.edit().putString("$showId:$season", "${System.currentTimeMillis()}|$json").apply()
            }
        } catch (_: IOException) {
            known
        }
    }

    private fun isOld(savedRecommendations: String) =
        System.currentTimeMillis() - (savedRecommendations.substringBefore('|').toLongOrNull() ?: 0) > RECOMMENDATIONS_MAX_AGE_MS

    private fun needsLookup(query: TitleQuery): Boolean {
        val info = _titles.value[query.key] ?: return true
        return !info.found && System.currentTimeMillis() - info.checkedAt > RETRY_NOT_FOUND_MS
    }

    private suspend fun refreshPopularity(key: String) {
        if (System.currentTimeMillis() - prefs.getLong(KEY_POPULAR_DATE, 0) < POPULAR_MAX_AGE_MS) return
        try {
            val tmdb = TmdbClient(http, key)
            val lists = _popularity.value.keys.associateWith { tmdb.trending(it).joinToString(",") }
            prefs.edit().apply {
                lists.forEach { (type, ids) -> putString(KEY_POPULAR + type.name, ids) }
                putLong(KEY_POPULAR_DATE, System.currentTimeMillis())
            }.apply()
            _popularity.value = lists.mapValues { ranks(it.value) }
        } catch (_: IOException) {
            // Keep the previous lists; tried again next time
        }
    }

    private fun ranks(ids: String): Map<Int, Int> =
        ids.split(',').mapNotNull(String::toIntOrNull).withIndex().associate { (rank, id) -> id to rank }

    private suspend fun index(library: Library, key: String, evenIfMetered: Boolean) {
        val pending = (library.movies.asSequence().map(::query) + library.series.asSequence().map(::query))
            .distinctBy { it.key }.filter(::needsLookup).toList()
        if (pending.isEmpty() && ratings.isFresh) return
        if (!evenIfMetered && connectivity.isActiveNetworkMetered) {
            if (pending.isNotEmpty()) _indexState.value = IndexState.WaitingForWifi(pending.size)
            return
        }
        _indexState.value = IndexState.Running(0, pending.size)

        val table = ratings.load(download = true)
        if (table != null) {
            save(_titles.value.values.mapNotNull { old -> old.withImdbRating(table).takeIf { it != old } })
        }

        val tmdb = TmdbClient(http, key)
        val next = AtomicInteger()
        val done = AtomicInteger()
        val failuresInARow = AtomicInteger()
        val lock = Mutex()
        var batch = ArrayList<TitleInfo>()
        try {
            coroutineScope {
                repeat(PARALLEL_LOOKUPS) {
                    launch {
                        while (true) {
                            val query = pending.getOrNull(next.getAndIncrement()) ?: break
                            try {
                                val info = tmdb.find(query).withImdbRating(table)
                                failuresInARow.set(0)
                                lock.withLock {
                                    batch += info
                                    // Each update re-sorts the lists on screen: not too often
                                    if (batch.size >= BATCH_SIZE) save(batch.also { batch = ArrayList() })
                                }
                            } catch (e: InvalidKeyException) {
                                throw e
                            } catch (e: IOException) {
                                coroutineContext.ensureActive()
                                if (failuresInARow.incrementAndGet() >= MAX_FAILURES_IN_A_ROW) throw e
                            }
                            _indexState.value = IndexState.Running(done.incrementAndGet(), pending.size)
                        }
                    }
                }
            }
            _indexState.value = IndexState.Idle
        } catch (_: InvalidKeyException) {
            _indexState.value = IndexState.Failed("TMDB refuse la clé enregistrée")
        } catch (_: IOException) {
            _indexState.value = IndexState.Failed("Analyse interrompue : TMDB est injoignable")
        } finally {
            withContext(NonCancellable) { save(batch) }
        }
    }

    private suspend fun save(infos: List<TitleInfo>) {
        if (infos.isEmpty()) return
        withContext(Dispatchers.IO) { store.save(infos) }
        _titles.update { it + infos.associateBy(TitleInfo::key) }
    }

    private fun TitleInfo.withImdbRating(table: ImdbRatings.Table?) =
        if (table == null || imdbId == null) this else copy(imdbRating = table[imdbId])

    companion object {
        /** The key this app was built with, if any: nothing to enter in the settings then. */
        val BUILT_IN_KEY: String? = BuildConfig.TMDB_KEY.ifEmpty { null }

        private const val VERSIONS_MS = 2_000L
        private const val KEY_API = "tmdb_key"
        private const val KEY_POPULAR = "popular_"
        private const val KEY_POPULAR_DATE = "popular_date"
        private const val POPULAR_MAX_AGE_MS = 7 * 24 * 3600_000L
        private const val RECOMMENDATIONS_MAX_AGE_MS = 7 * 24 * 3600_000L
        private const val SCHEDULE_MAX_AGE_MS = 24 * 3600_000L
        private const val PARALLEL_LOOKUPS = 6
        private const val BATCH_SIZE = 100
        private const val MAX_FAILURES_IN_A_ROW = 12
        private const val RETRY_NOT_FOUND_MS = 30 * 24 * 3600_000L
    }
}
