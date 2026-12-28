package com.panzane.iptv.data

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONException
import java.io.File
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

/** The provider's guide: what is on now, and the past programmes, with the channels that keep them and what the player needs to show one. */
class ReplayRepository(context: Context, http: OkHttpClient, private val playlist: PlaylistRepository) {

    private val http = http.newBuilder().callTimeout(90, TimeUnit.SECONDS).build()
    private val prefs = context.getSharedPreferences("replay", Context.MODE_PRIVATE)
    private val _state = MutableStateFlow<ReplayState>(ReplayState.Loading)
    val state: StateFlow<ReplayState> = _state.asStateFlow()

    private var loadedFor: Library? = null
    private var loadedAt = 0L
    private var account: XtreamAccount? = null
    private var serverZone: ZoneId = ZoneId.systemDefault()
    private val guidesDir = File(context.cacheDir, "guides")
    /** The last ones used, of the account [guidesOf]. */
    private val guides = object : LinkedHashMap<Int, Guide>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: Map.Entry<Int, Guide>) = size > 30
    }
    private var guidesOf: String? = null
    /** The list of channels asks for several guides at once: not too many for the provider. */
    private val guideRequests = Semaphore(3)

    /** The programmes opened in the player, by address: they aren't in the playlist. */
    private val opened = LinkedHashMap<String, Entry>()

    /** Finds the channels, first from what the provider said last time. Does nothing when that was done recently. */
    suspend fun load(library: Library) {
        val now = System.currentTimeMillis()
        if (library === loadedFor && now - loadedAt < CHANNELS_MS && _state.value is ReplayState.Ready) return
        if (library !== loadedFor) {
            loadedFor = library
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
    fun knownProgrammes(channel: ReplayChannel): List<Programme>? = guides[channel.streamId]?.takeIf(::isFresh)?.let { past(it, channel) }

    /** Most recent first; one per hour, without title, when the provider has no guide for this channel. */
    suspend fun programmes(channel: ReplayChannel): List<Programme> {
        val account = account ?: throw IOException("playlist absente")
        return past(guide(account, channel.streamId), channel)
    }

    private fun past(guide: Guide, channel: ReplayChannel): List<Programme> {
        val now = System.currentTimeMillis() / 1000
        return guide.past(channel.days, now).ifEmpty { hourlyProgrammes(channel.days, now, ZoneId.systemDefault()) }
    }

    /** What is on [channel] now, null when the provider doesn't say. */
    suspend fun nowNext(channel: Entry): NowNext? {
        val live = playlist.library.live
        val account = withContext(Dispatchers.Default) { XtreamAccount.find(playlist.sourceUrl, live) } ?: return null
        val id = account.streamId(channel) ?: return null
        return try {
            guide(account, id, wait = ZAPPING_MS).nowNext(System.currentTimeMillis() / 1000)
        } catch (e: IOException) {
            null
        }
    }

    // ---- guides: asked once a day for each channel that is watched or shown in the list of the player, all of them at once would be huge

    private fun isFresh(guide: Guide) = System.currentTimeMillis() / 1000 - guide.fetchedAt in 0 until GUIDE_SECONDS

    /** [wait]: before asking the provider, to be cancelled when only passing by this channel. An old guide is better than none. */
    private suspend fun guide(account: XtreamAccount, streamId: Int, wait: Long = 0): Guide {
        val owner = "${account.hashCode()}"
        if (owner != guidesOf) {
            guidesOf = owner
            guides.clear()
            withContext(Dispatchers.IO) { cleanGuides(owner) }
        }
        val file = File(File(guidesDir, owner), "$streamId.json")
        val known = guides[streamId] ?: withContext(Dispatchers.IO) {
            try { Guide.fromJson(file.readText()) } catch (e: IOException) { null } catch (e: JSONException) { null }
        }
        if (known != null && isFresh(known)) return known.also { guides[streamId] = it }
        delay(wait)
        val body = try {
            guideRequests.withPermit { get(account.apiUrl("get_simple_data_table", streamId)) }
        } catch (e: IOException) {
            return known ?: throw e
        }
        return withContext(Dispatchers.IO) {
            Guide.parse(body, System.currentTimeMillis() / 1000).also {
                try {
                    file.parentFile!!.mkdirs()
                    file.writeText(it.toJson())
                } catch (e: IOException) { /* asked again next time */ }
            }
        }.also { guides[streamId] = it }
    }

    /** Those of another account, and those of channels no longer watched nor shown. */
    private fun cleanGuides(owner: String) {
        guidesDir.listFiles()?.filter { it.name != owner }?.forEach { it.deleteRecursively() }
        val oldest = System.currentTimeMillis() - 7 * GUIDE_SECONDS * 1000
        File(guidesDir, owner).listFiles()?.filter { it.lastModified() < oldest }?.forEach { it.delete() }
    }

    /** Asks the provider again for everything, without waiting for tomorrow. */
    suspend fun forget() {
        guides.clear()
        loadedFor = null
        prefs.edit().remove(KEY_TIME).apply()
        withContext(Dispatchers.IO) { guidesDir.deleteRecursively() }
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
        const val CHANNELS_MS = 24 * 3600_000L
        const val GUIDE_SECONDS = 24 * 3600L
        const val ZAPPING_MS = 300L
        const val KEY_ACCOUNT = "account"
        const val KEY_ZONE = "zone"
        const val KEY_TIME = "time"
        const val KEY_CHANNELS = "channels"
    }
}
