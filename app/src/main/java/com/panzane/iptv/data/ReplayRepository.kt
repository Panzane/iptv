package com.panzane.iptv.data

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONException
import java.io.IOException
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.concurrent.TimeUnit

sealed interface ReplayState {
    data object Loading : ReplayState
    /** The playlist doesn't come from a provider with replay. */
    data object Unavailable : ReplayState
    data class Failed(val message: String) : ReplayState
    data class Ready(val channels: List<ReplayChannel>) : ReplayState
}

/** Past programmes: which channels keep them, their guide, and what the player needs to show one. */
class ReplayRepository(context: Context, http: OkHttpClient, private val playlist: PlaylistRepository) {

    private val http = http.newBuilder().callTimeout(90, TimeUnit.SECONDS).build()
    private val prefs = context.getSharedPreferences("replay", Context.MODE_PRIVATE)
    private val _state = MutableStateFlow<ReplayState>(ReplayState.Loading)
    val state: StateFlow<ReplayState> = _state.asStateFlow()

    private var loadedFor: Library? = null
    private var loadedAt = 0L
    private var account: XtreamAccount? = null
    private var serverZone: ZoneId = ZoneId.systemDefault()
    private val guides = HashMap<Int, Pair<Long, List<Programme>>>()

    /** The programmes opened in the player, by address: they aren't in the playlist. */
    private val opened = LinkedHashMap<String, Entry>()

    /** Finds the channels, first from what the provider said last time. Does nothing when that was done recently. */
    suspend fun load(library: Library) {
        val now = System.currentTimeMillis()
        if (library === loadedFor && now - loadedAt < CHANNELS_MS && _state.value is ReplayState.Ready) return
        if (library !== loadedFor) {
            loadedFor = library
            guides.clear()
            _state.value = ReplayState.Loading
        } else if (_state.value is ReplayState.Failed) _state.value = ReplayState.Loading
        val found = withContext(Dispatchers.Default) { XtreamAccount.find(playlist.sourceUrl, library.live) }
        account = found
        if (found == null) { _state.value = ReplayState.Unavailable; return }

        val owner = "${found.hashCode()}"
        if (prefs.getString(KEY_ACCOUNT, null) == owner) {
            serverZone = prefs.getString(KEY_ZONE, null)?.let { runCatching { ZoneId.of(it) }.getOrNull() } ?: serverZone
            val saved = prefs.getString(KEY_CHANNELS, "")!!.split(',').mapNotNull { pair ->
                val (id, days) = pair.split(':').takeIf { it.size == 2 } ?: return@mapNotNull null
                id.toInt() to days.toInt()
            }.toMap()
            if (saved.isNotEmpty()) publish(library, found, saved)
            loadedAt = prefs.getLong(KEY_TIME, 0)
            if (now - loadedAt in 0 until CHANNELS_MS && saved.isNotEmpty()) return
        }
        try {
            val zone = parseServerZone(get(found.apiUrl()))
            val body = get(found.apiUrl("get_live_streams"))
            val days = withContext(Dispatchers.Default) { parseReplayChannels(body) }
            if (zone != null) serverZone = zone
            loadedAt = now
            prefs.edit().putString(KEY_ACCOUNT, owner).putString(KEY_ZONE, serverZone.id).putLong(KEY_TIME, now)
                .putString(KEY_CHANNELS, days.entries.joinToString(",") { "${it.key}:${it.value}" }).apply()
            publish(library, found, days)
        } catch (e: IOException) {
            fail("Liste des replays indisponible : ${e.message}")
        } catch (e: JSONException) {
            fail("Ce serveur ne donne pas la liste des replays")
        }
    }

    private fun fail(message: String) {
        if (_state.value !is ReplayState.Ready) _state.value = ReplayState.Failed(message)
    }

    private suspend fun publish(library: Library, account: XtreamAccount, days: Map<Int, Int>) {
        val channels = withContext(Dispatchers.Default) {
            library.live.mapNotNull { e -> account.streamId(e)?.let { id -> days[id]?.let { ReplayChannel(e, id, it) } } }
        }
        _state.value = if (channels.isEmpty()) ReplayState.Unavailable else ReplayState.Ready(channels)
    }

    /** What is already known, to come back from the player without waiting. */
    fun knownProgrammes(channel: ReplayChannel): List<Programme>? =
        guides[channel.streamId]?.takeIf { System.currentTimeMillis() - it.first < GUIDE_MS }?.second

    /** Most recent first; one per hour, without title, when the provider has no guide for this channel. */
    suspend fun programmes(channel: ReplayChannel): List<Programme> {
        knownProgrammes(channel)?.let { return it }
        val account = account ?: throw IOException("playlist absente")
        val now = System.currentTimeMillis()
        val body = get(account.apiUrl("get_simple_data_table", channel.streamId))
        val programmes = withContext(Dispatchers.Default) {
            parseGuide(body, channel.days, now / 1000).ifEmpty { hourlyProgrammes(channel.days, now / 1000, ZoneId.systemDefault()) }
        }
        guides[channel.streamId] = now to programmes
        return programmes
    }

    /** The programme as something to play; its id is negative, see [Entry.isReplay]. */
    fun open(channel: ReplayChannel, programme: Programme): Entry? {
        val url = account?.replayUrl(channel.streamId, programme, serverZone) ?: return null
        return opened.getOrPut(url) {
            val zone = ZoneId.systemDefault()
            val time = START.format(java.time.Instant.ofEpochSecond(programme.start).atZone(zone))
            Entry(
                id = -1 - opened.size, name = programme.title.ifEmpty { channel.entry.name }, url = url, logo = channel.entry.logo,
                group = "${channel.entry.name} · $time", type = ContentType.MOVIE,
                userAgent = channel.entry.userAgent, referrer = channel.entry.referrer,
            )
        }
    }

    fun entry(id: Int): Entry? = opened.values.find { it.id == id }
    fun entryByUrl(url: String): Entry? = opened[url]

    /** @throws IOException without the address, which has the password in it */
    private suspend fun get(url: String): String = runInterruptible(Dispatchers.IO) {
        val request = Request.Builder().url(url).header("User-Agent", PlaylistRepository.USER_AGENT).build()
        http.newCall(request).execute().use {
            if (!it.isSuccessful) throw IOException("erreur ${it.code}")
            it.body?.string().orEmpty()
        }
    }

    private companion object {
        val START: DateTimeFormatter = DateTimeFormatter.ofPattern("EEE d MMM, HH:mm", Locale.FRENCH)
        const val CHANNELS_MS = 12 * 3600_000L
        const val GUIDE_MS = 10 * 60_000L
        const val KEY_ACCOUNT = "account"
        const val KEY_ZONE = "zone"
        const val KEY_TIME = "time"
        const val KEY_CHANNELS = "channels"
    }
}
