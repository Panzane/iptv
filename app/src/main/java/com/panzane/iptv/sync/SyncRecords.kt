package com.panzane.iptv.sync

import com.panzane.iptv.data.ContentType
import com.panzane.iptv.data.Entry
import com.panzane.iptv.data.Library
import com.panzane.iptv.data.Series
import com.panzane.iptv.data.seriesKey
import com.panzane.iptv.data.streamNumber
import org.json.JSONArray
import org.json.JSONObject

// What the devices of a group tell each other. Each keeps the last change made to each thing, wherever it was made,
// and passes on all it knows: two devices that are never open together still get each other's changes from a third one.

/** The last change of one thing. [profile] is the same on all the devices, unlike the ids of the profiles. */
data class SyncRecord(val profile: String, val kind: String, val key: String, val time: Long, val value: String) {
    val id get() = Triple(profile, kind, key)

    fun replaces(other: SyncRecord?): Boolean = when {
        other == null -> true
        // Deleting a profile is final: a late change of its name must not bring it back, empty
        kind == PROFILE && (value == DELETED) != (other.value == DELETED) -> value == DELETED
        time != other.time -> time > other.time
        else -> value > other.value // the same choice on every device
    }

    companion object {
        const val PROFILE = "profile"
        const val FAVORITE = "favorite"
        const val ORDER = "order"
        const val PROGRESS = "progress"
        const val DELETED = ""
        const val ON = "1"
        const val OFF = "0"
    }
}

/** How far a movie or episode is. All zero once it is neither started nor watched. */
data class Progress(val position: Long, val watched: Boolean, val dismissed: Boolean) {
    override fun toString() = "$position|${if (watched) 1 else 0}|${if (dismissed) 1 else 0}"

    companion object {
        fun parse(value: String): Progress? = value.split('|').takeIf { it.size == 3 }?.let { (position, watched, dismissed) ->
            position.toLongOrNull()?.let { Progress(it, watched == "1", dismissed == "1") }
        }
    }
}

interface SyncStore {
    fun all(): List<SyncRecord>
    fun get(profile: String, kind: String, key: String): SyncRecord?
    fun put(records: List<SyncRecord>)
    /** Everything about a profile but its [SyncRecord.PROFILE] record, which tells the others it was deleted. */
    fun forgetContent(profile: String)
    fun clear()
}

/** Keeps those of [incoming] that are more recent than what we have, and returns them. */
fun SyncStore.merge(incoming: List<SyncRecord>, now: Long): List<SyncRecord> {
    val known = all().associateByTo(HashMap()) { it.id }
    val accepted = LinkedHashMap<Triple<String, String, String>, SyncRecord>()
    for (r in incoming) {
        if (r.time > now + MAX_CLOCK_DIFFERENCE_MS) continue // would win for ever
        if (r.replaces(known[r.id])) { known[r.id] = r; accepted[r.id] = r }
    }
    fun deleted(profile: String) = known[Triple(profile, SyncRecord.PROFILE, "")]?.value == SyncRecord.DELETED
    val kept = accepted.values.filter { it.kind == SyncRecord.PROFILE || !deleted(it.profile) }
    put(kept)
    kept.filter { it.kind == SyncRecord.PROFILE && it.value == SyncRecord.DELETED }.forEach { forgetContent(it.profile) }
    return kept
}

const val MAX_CLOCK_DIFFERENCE_MS = 10 * 60_000L

fun List<SyncRecord>.toJson(): JSONArray =
    JSONArray().also { all -> forEach { all.put(JSONArray().put(it.profile).put(it.kind).put(it.key).put(it.time).put(it.value)) } }

fun syncRecords(json: JSONArray): List<SyncRecord> = List(json.length()) { i ->
    json.getJSONArray(i).let { SyncRecord(it.getString(0), it.getString(1), it.getString(2), it.getLong(3), it.getString(4)) }
}

data class ProfileLook(val name: String, val avatar: Int) {
    fun toValue(): String = JSONObject().put("name", name).put("avatar", avatar).toString()

    companion object {
        fun parse(value: String): ProfileLook? =
            runCatching { JSONObject(value).let { ProfileLook(it.getString("name"), it.optInt("avatar")) } }.getOrNull()
    }
}

// ---- Titles: by URL on each device, but that has the account's password, and may differ from one device to another

fun Entry.syncKey(): String = "${type.name.first()}|${streamNumber(url).orEmpty()}|$name"
fun Series.syncKey(): String = "SHOW||$name"

/** [key] is a favorite: a URL, or the [seriesKey] of a show. Null if it isn't in this playlist. */
fun Library.syncKey(key: String): String? =
    entryByUrl(key)?.syncKey() ?: key.takeIf { it.startsWith(SHOW) }?.let { series(it.removePrefix(SHOW)) }?.syncKey()

private const val SHOW = "series:"

/** The favorites' keys (URLs mostly) of those of [syncKeys] that are in this playlist. */
fun Library.fromSyncKeys(syncKeys: Set<String>): Map<String, String> {
    val found = HashMap<String, String>()
    if (syncKeys.isEmpty()) return found
    val names = syncKeys.mapTo(HashSet()) { it.substringAfter('|').substringAfter('|') }
    for (e in entries) if (e.name in names) e.syncKey().let { if (it in syncKeys) found.putIfAbsent(it, e.url) }
    for (s in series) if (s.name in names) s.syncKey().let { if (it in syncKeys) found[it] = seriesKey(s) }
    return found
}

fun Entry.hasProgress() = type != ContentType.LIVE
