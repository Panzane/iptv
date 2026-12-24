package com.panzane.iptv.data

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Base64

/** A channel whose past programmes are kept by the provider for [days] days. */
data class ReplayChannel(val entry: Entry, val streamId: Int, val days: Int)

/** Times in seconds. [serverStart] is the start as the provider writes it, in its own time zone, when it is known. */
data class Programme(val title: String, val description: String, val start: Long, val stop: Long, val serverStart: String? = null) {
    fun day(zone: ZoneId): LocalDate = Instant.ofEpochSecond(start).atZone(zone).toLocalDate()
}

/** The provider's account (Xtream Codes), found in the addresses of the playlist. [base] is the server's address. */
data class XtreamAccount(val base: String, val user: String, val password: String) {

    fun apiUrl(action: String? = null, streamId: Int? = null): String =
        "$base/player_api.php".toHttpUrlOrNull()!!.newBuilder().addQueryParameter("username", user).addQueryParameter("password", password)
            .apply {
                if (action != null) addQueryParameter("action", action)
                if (streamId != null) addQueryParameter("stream_id", "$streamId")
            }.build().toString()

    /** Null for a channel of another account. */
    fun streamId(channel: Entry): Int? = parseChannel(channel.url)?.takeIf { it.first.user == user && it.first.password == password }?.second

    /** HLS: the only format that can be both sought in and read by a Chromecast. */
    fun replayUrl(streamId: Int, programme: Programme, serverZone: ZoneId): String {
        val start = programme.serverStart ?: SERVER_TIME.format(Instant.ofEpochSecond(programme.start).atZone(serverZone))
        val minutes = ((programme.stop - programme.start + 59) / 60).coerceAtLeast(1)
        return base.toHttpUrlOrNull()!!.newBuilder().addPathSegment("timeshift").addPathSegment(user).addPathSegment(password)
            .addPathSegment("$minutes").addPathSegment(start).addPathSegment("$streamId.m3u8").build().toString()
    }

    companion object {
        private val SERVER_TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd:HH-mm")

        fun find(sourceUrl: String?, live: List<Entry>): XtreamAccount? =
            sourceUrl?.let(::fromPlaylistUrl) ?: live.firstNotNullOfOrNull { parseChannel(it.url)?.first }

        /** `http://server/get.php?username=…&password=…` */
        private fun fromPlaylistUrl(url: String): XtreamAccount? {
            val u = url.toHttpUrlOrNull() ?: return null
            val user = u.queryParameter("username")?.ifEmpty { null } ?: return null
            val password = u.queryParameter("password")?.ifEmpty { null } ?: return null
            return XtreamAccount(u.resolve(".")!!.newBuilder().query(null).build().toString().trimEnd('/'), user, password)
        }

        /** `http://server/[live/]user/password/123[.ts]` */
        private fun parseChannel(url: String): Pair<XtreamAccount, Int>? {
            val u = url.toHttpUrlOrNull() ?: return null
            val path = u.pathSegments.let { if (it.first() == "live") it.drop(1) else it }
            if (path.size != 3) return null
            val id = path[2].removeSuffix(".ts").removeSuffix(".m3u8").toIntOrNull() ?: return null
            return XtreamAccount(u.resolve("/")!!.toString().trimEnd('/'), path[0], path[1]) to id
        }
    }
}

/** Stream ids of the channels that can be replayed, with how many days are kept. */
fun parseReplayChannels(json: String): Map<Int, Int> {
    val channels = JSONArray(json)
    return (0 until channels.length()).mapNotNull { channels.optJSONObject(it) }
        .filter { it.optInt("tv_archive") != 0 && it.has("stream_id") }
        .associate { it.optInt("stream_id") to it.optInt("tv_archive_duration").coerceAtLeast(1) }
}

fun parseServerZone(json: String): ZoneId? = try {
    JSONObject(json).optJSONObject("server_info")?.optString("timezone")?.ifEmpty { null }?.let(ZoneId::of)
} catch (e: JSONException) { null } catch (e: java.time.DateTimeException) { null }

private val SERVER_START = Regex("""(\d{4}-\d\d-\d\d) (\d\d):(\d\d).*""")

/** The programmes of a channel that are over and still kept, most recent first. Empty when the provider has no guide for it. */
fun parseGuide(json: String, days: Int, now: Long): List<Programme> {
    val rows = try { JSONObject(json).optJSONArray("epg_listings") } catch (e: JSONException) { null } ?: return emptyList()
    val past = (0 until rows.length()).mapNotNull { rows.optJSONObject(it) }.filter {
        val start = it.optLong("start_timestamp")
        val stop = it.optLong("stop_timestamp")
        start in 1 until stop && stop <= now && start >= now - days * DAY
    }
    // The provider says which ones it really kept; not all of them do
    val kept = past.filter { it.optInt("has_archive") != 0 }.ifEmpty { past }
    return kept.map {
        Programme(
            title = decode(it.optString("title")).ifEmpty { "Sans titre" }, description = decode(it.optString("description")),
            start = it.optLong("start_timestamp"), stop = it.optLong("stop_timestamp"),
            serverStart = SERVER_START.matchEntire(it.optString("start"))?.destructured?.let { (day, h, m) -> "$day:$h-$m" },
        )
    }.distinctBy { it.start }.sortedByDescending { it.start }
}

private fun decode(text: String): String = try {
    String(Base64.getDecoder().decode(text.trim()), Charsets.UTF_8).trim()
} catch (e: IllegalArgumentException) { text.trim() }

/** Without a guide: one hour at a time, most recent first. */
fun hourlyProgrammes(days: Int, now: Long, zone: ZoneId): List<Programme> {
    val lastHour = now - Math.floorMod(now + zone.rules.getOffset(Instant.ofEpochSecond(now)).totalSeconds, HOUR)
    return (1L..days * 24L).map { lastHour - it * HOUR }.map { Programme("", "", it, it + HOUR) }
}

/** Today, even with nothing to show yet, then the days that have something. */
fun replayDays(programmes: List<Programme>, today: LocalDate, zone: ZoneId): List<LocalDate> =
    (listOf(today) + programmes.map { it.day(zone) }).distinct().sortedDescending()

private const val HOUR = 3600L
private const val DAY = 24 * HOUR
