package com.panzane.iptv.sync

import android.content.Context
import android.os.Build
import android.provider.Settings
import android.util.Log
import com.panzane.iptv.data.ChangeLog
import com.panzane.iptv.data.LibraryState
import com.panzane.iptv.data.PlaylistRepository
import com.panzane.iptv.data.Profile
import com.panzane.iptv.data.ProfileRepository
import com.panzane.iptv.data.UserData
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.InetSocketAddress
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/** [last]: when it was last in sync with this device. */
data class SyncDevice(val id: String, val name: String, val last: Long, val address: String?)

data class SyncStatus(val inGroup: Boolean, val devices: List<SyncDevice>, val error: String? = null)

/**
 * Shares the profiles, their favorites and their progress with the user's other devices on the same Wi-Fi, without any
 * server: devices that are open at the same time talk to each other. See [SyncRecord].
 */
class SyncManager(private val context: Context, private val repository: PlaylistRepository, private val profiles: ProfileRepository) : SyncHost, ChangeLog {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val store = SyncDatabase(context)
    /** The records and the profiles change together. */
    private val lock = Mutex()

    // ---- Who we are: not in the backups, another device restored from this one's would be taken for it

    private val file = File(context.noBackupFilesDir, "sync.json")
    override val deviceId: String
    @Volatile override var group: SyncGroup? = null
        private set
    /** Local profile id to the one it has on all the devices. */
    private val uids = ConcurrentHashMap<Int, String>()
    private val devices = ConcurrentHashMap<String, SyncDevice>()

    init {
        val saved = runCatching { JSONObject(file.readText()) }.getOrNull()
        deviceId = saved?.optString("device")?.ifEmpty { null } ?: UUID.randomUUID().toString()
        saved?.optJSONObject("group")?.let { g ->
            group = SyncGroup(g.getString("id"), g.getString("key"))
            saved.optJSONObject("profiles")?.let { all -> all.keys().forEach { uids[it.toInt()] = all.getString(it) } }
            saved.optJSONArray("devices")?.let { all ->
                for (i in 0 until all.length()) all.getJSONObject(i).let {
                    devices[it.getString("id")] = SyncDevice(it.getString("id"), it.getString("name"), it.getLong("last"), it.optString("address").ifEmpty { null })
                }
            }
        }
    }

    private val _status = MutableStateFlow(SyncStatus(group != null, devices.values.toList()))
    val status: StateFlow<SyncStatus> = _status.asStateFlow()

    @Synchronized private fun save(error: String? = null) {
        val json = JSONObject().put("device", deviceId)
        group?.let { g ->
            json.put("group", JSONObject().put("id", g.id).put("key", g.key))
            json.put("profiles", JSONObject(uids.mapKeys { it.key.toString() }))
            json.put("devices", JSONArray().also { all ->
                devices.values.forEach { all.put(JSONObject().put("id", it.id).put("name", it.name).put("last", it.last).putOpt("address", it.address)) }
            })
        }
        val new = File(file.path + ".new")
        new.writeText(json.toString())
        new.renameTo(file)
        _status.value = SyncStatus(group != null, devices.values.sortedByDescending { it.last }, error)
    }

    override val deviceName: String
        get() = Settings.Global.getString(context.contentResolver, Settings.Global.DEVICE_NAME)?.ifBlank { null } ?: Build.MODEL

    init {
        repository.changes = this
        scope.launch {
            repository.state.collect { if (it is LibraryState.Ready && group != null) lock.withLock { apply(store.all()) } }
        }
        scope.launch { profiles.all.collect { lock.withLock { noteProfiles() } } }
    }

    // ---- What changes here

    private val version = AtomicInteger()

    private fun note(records: List<SyncRecord>) {
        if (records.isEmpty()) return
        scope.launch {
            lock.withLock { if (group != null) store.put(records) }
            version.incrementAndGet()
        }
    }

    override fun favorites(user: UserData, keys: Collection<String>) {
        if (group == null) return
        val uid = uids[user.profileId] ?: return
        note(favoriteRecords(uid, user, keys, System.currentTimeMillis()))
    }

    override fun order(user: UserData) {
        if (group == null) return
        val uid = uids[user.profileId] ?: return
        note(listOf(orderRecord(uid, user, System.currentTimeMillis())))
    }

    override fun progress(user: UserData, urls: Collection<String>) {
        if (group == null) return
        val uid = uids[user.profileId] ?: return
        val now = System.currentTimeMillis()
        note(progressRecords(uid, user, urls) { now })
    }

    private fun favoriteRecords(uid: String, user: UserData, keys: Collection<String>, time: Long): List<SyncRecord> {
        val library = repository.library
        val on = user.favorites.value
        return keys.mapNotNull { key -> library.syncKey(key)?.let { SyncRecord(uid, SyncRecord.FAVORITE, it, time, if (key in on) SyncRecord.ON else SyncRecord.OFF) } }
    }

    private fun orderRecord(uid: String, user: UserData, time: Long): SyncRecord {
        val library = repository.library
        return SyncRecord(uid, SyncRecord.ORDER, "", time, JSONArray(user.favoriteOrder.value.mapNotNull(library::syncKey)).toString())
    }

    private fun progressRecords(uid: String, user: UserData, urls: Collection<String>, time: (Long?) -> Long): List<SyncRecord> {
        val library = repository.library
        val played = user.played.value
        val watched = user.watched.value
        return urls.mapNotNull { url ->
            val key = library.entryByUrl(url)?.takeIf { it.hasProgress() }?.syncKey() ?: return@mapNotNull null
            val progress = Progress(user.resumePosition(url), url in watched, played[url] == UserData.OFF_THE_LIST)
            SyncRecord(uid, SyncRecord.PROGRESS, key, time(played[url]), progress.toString())
        }
    }

    /** Tells the others about the profiles created, changed or deleted here. */
    private fun noteProfiles() {
        if (group == null) return
        val all = profiles.all.value
        val now = System.currentTimeMillis()
        val records = ArrayList<SyncRecord>()
        for (p in all) {
            val uid = uids.getOrPut(p.id) { UUID.randomUUID().toString() }
            val look = p.look().toValue()
            val known = store.get(uid, SyncRecord.PROFILE, "")
            if (known == null || ProfileLook.parse(known.value) != p.look()) records += SyncRecord(uid, SyncRecord.PROFILE, "", now, look)
        }
        for ((id, uid) in uids) if (all.none { it.id == id }) {
            uids.remove(id)
            records += SyncRecord(uid, SyncRecord.PROFILE, "", now, SyncRecord.DELETED)
            store.forgetContent(uid)
        }
        if (records.isEmpty()) return
        store.put(records)
        save()
        version.incrementAndGet()
    }

    private fun Profile.look() = ProfileLook(name, avatar)

    // ---- What changes on the other devices

    /** True if there was something new. */
    private suspend fun receive(records: List<SyncRecord>): Boolean = lock.withLock {
        if (group == null) return false
        val new = store.merge(records, now())
        if (new.isEmpty()) return false
        apply(new)
        version.incrementAndGet()
        true
    }

    /** What isn't in this device's playlist stays in the store, for the others and for the next playlist. */
    private suspend fun apply(records: List<SyncRecord>) {
        val library = repository.library
        val byProfile = records.filter { it.kind != SyncRecord.PROFILE }.groupBy { it.profile }
        val orders = records.filter { it.kind == SyncRecord.ORDER }.associate { r ->
            r.profile to runCatching { JSONArray(r.value).let { a -> List(a.length()) { a.getString(it) } } }.getOrDefault(emptyList())
        }
        val here = withContext(Dispatchers.Default) {
            library.fromSyncKeys(records.mapTo(HashSet()) { it.key } + orders.values.flatten())
        }
        withContext(Dispatchers.Main) {
            for (r in records) if (r.kind == SyncRecord.PROFILE) applyProfile(r)
            for ((uid, changes) in byProfile) {
                val id = uids.entries.find { it.value == uid }?.key ?: continue
                val user = repository.userOf(id)
                val favorites = changes.filter { it.kind == SyncRecord.FAVORITE }.mapNotNull { r -> here[r.key]?.let { it to (r.value == SyncRecord.ON) } }.toMap()
                val progress = changes.filter { it.kind == SyncRecord.PROGRESS }.mapNotNull { r ->
                    val url = here[r.key] ?: return@mapNotNull null
                    Progress.parse(r.value)?.let { UserData.Received(url, it.position, it.watched, it.dismissed, r.time) }
                }
                user.receive(favorites, orders[uid]?.mapNotNull(here::get), progress)
            }
        }
        noteProfiles() // a profile that couldn't be deleted, being the last one, becomes a new one
        save()
    }

    private fun applyProfile(r: SyncRecord) {
        val id = uids.entries.find { it.value == r.profile }?.key
        val local = profiles.all.value.find { it.id == id }
        val look = ProfileLook.parse(r.value)
        when {
            r.value == SyncRecord.DELETED -> if (id != null) {
                uids.remove(id)
                local?.let(repository::removeProfile)
            }
            look == null -> Unit
            local == null -> uids[profiles.add(look.name, look.avatar)] = r.profile
            local.look() != look -> profiles.update(local.copy(name = look.name, avatar = look.avatar))
        }
    }

    // ---- The group

    /** Everything there is on this device. The favorites count as chosen now: joining a group must not lose any. */
    private fun everything(isNew: (Profile) -> Boolean): List<SyncRecord> {
        val now = System.currentTimeMillis()
        return profiles.all.value.flatMap { p ->
            val uid = uids.getValue(p.id)
            val user = repository.userOf(p.id)
            // A profile that the group already has keeps its name and order there
            val time = if (isNew(p)) now else 1
            favoriteRecords(uid, user, user.favorites.value, now) + orderRecord(uid, user, time) +
                SyncRecord(uid, SyncRecord.PROFILE, "", time, p.look().toValue()) +
                progressRecords(uid, user, user.played.value.keys) { played -> played?.takeIf { it > 0 } ?: 1 }
        }
    }

    private suspend fun enter(new: SyncGroup, known: Map<Int, String>) {
        lock.withLock {
            store.clear()
            uids.clear()
            devices.clear()
            profiles.all.value.forEach { uids[it.id] = known[it.id] ?: UUID.randomUUID().toString() }
            store.put(everything { it.id !in known })
            group = new
            save()
        }
        withContext(Dispatchers.Main) { restart() }
    }

    suspend fun leave() {
        lock.withLock {
            group = null
            code = null
            uids.clear()
            devices.clear()
            store.clear()
            save()
        }
        withContext(Dispatchers.Main) { restart() }
    }

    // Letting another device in

    private val _shownCode = MutableStateFlow<String?>(null)
    val shownCode: StateFlow<String?> = _shownCode.asStateFlow()
    override var code: String?
        get() = _shownCode.value
        private set(value) { _shownCode.value = value }
    private val wrongCodes = AtomicInteger()
    private val _joined = MutableStateFlow<String?>(null)
    /** Name of the device that just joined with the code. */
    val joined: StateFlow<String?> = _joined.asStateFlow()

    /** Shows a code to type on the other device, valid until [hideCode]. */
    suspend fun showCode() = withContext(Dispatchers.IO) {
        if (group == null) enter(SyncGroup.create(), emptyMap())
        wrongCodes.set(0)
        _joined.value = null
        code = newCode()
    }

    fun hideCode() { code = null }

    /** For the other device to be found without the help of the network. */
    val address: String? get() = localAddress()?.let { a -> network?.port?.takeIf { it != SYNC_PORT }?.let { "$a:$it" } ?: a }

    override fun wrongCode() {
        if (wrongCodes.incrementAndGet() >= MAX_WRONG_CODES) code = null
    }

    override fun joined(deviceName: String) {
        code = null
        _joined.value = deviceName
    }

    override fun profiles(): List<Pair<String, ProfileLook>> =
        profiles.all.value.mapNotNull { p -> uids[p.id]?.let { it to p.look() } }

    // Joining another device's group

    class Invitation(val offer: JoinOffer, val address: InetSocketAddress)

    /** Finds the device showing [code], at [typedAddress] if given. */
    suspend fun ask(code: String, typedAddress: String): Invitation = withContext(Dispatchers.IO) {
        val found = if (typedAddress.isNotBlank()) listOf(typedAddress(typedAddress)) else findDevicesWithCode(deviceId)
        if (found.isEmpty()) throw IOException("Aucun appareil trouvé. Le code est-il affiché sur l'autre, et sont-ils sur le même Wi-Fi ?")
        var error: IOException? = null
        for (address in found) try {
            return@withContext Invitation(askToJoin(address, code), address)
        } catch (e: ClockException) {
            throw e
        } catch (e: WrongCodeException) {
            error = e
        } catch (e: IOException) {
            Log.w("Sync", "join: ${e.message}")
            error = error ?: IOException("L'autre appareil ne répond pas")
        }
        throw error!!
    }

    /** [same]: which profile of the group each local one is, if any. */
    suspend fun join(invitation: Invitation, same: Map<Int, String>) = withContext(Dispatchers.IO) {
        enter(invitation.offer.group, same)
        try { sync(invitation.address) } catch (e: IOException) { Log.w("Sync", "first sync: ${e.message}") } // tried again later
    }

    // ---- Exchanges

    private class Peer(@Volatile var address: InetSocketAddress, @Volatile var seen: Long) {
        @Volatile var synced = -1
        @Volatile var tried = 0L
    }
    private val peers = ConcurrentHashMap<String, Peer>()

    override fun exchange(from: String, name: String, records: List<SyncRecord>): List<SyncRecord> = runBlocking {
        receive(records)
        val at = version.get()
        store.all().also {
            peers[from]?.synced = at
            remember(from, name, peers[from]?.address)
        }
    }

    private fun remember(device: String, name: String, address: InetSocketAddress?) {
        if (group == null) return
        val text = address?.let { "${it.address.hostAddress}:${it.port}" } ?: devices[device]?.address
        devices[device] = SyncDevice(device, name, System.currentTimeMillis(), text)
        save()
    }

    private suspend fun sync(address: InetSocketAddress) {
        val group = group ?: return
        val before = version.get()
        val answer = syncWith(address, group, store.all())
        val changed = receive(answer.records)
        val peer = peers.getOrPut(answer.device) { Peer(address, System.currentTimeMillis()) }
        // Whatever it just taught us, it knows; anything else is for the next time
        peer.synced = if (changed && version.get() == before + 1) before + 1 else before
        peer.tried = System.currentTimeMillis()
        peer.seen = peer.tried
        remember(answer.device, answer.name, address)
    }

    private suspend fun syncWaiting(now: Long, atLeastEvery: Long) {
        for ((_, peer) in peers) {
            if (now - peer.seen > GONE_MS || peer.synced == version.get() || now - peer.tried < atLeastEvery) continue
            peer.tried = now
            try {
                sync(peer.address)
            } catch (e: ClockException) {
                save(error = e.message)
            } catch (e: IOException) {
                Log.w("Sync", "sync: ${e.message}")
            }
        }
    }

    // ---- Only while the app is on the screen

    private var visible = false
    private var network: SyncNetwork? = null
    private var running: Job? = null
    private var stopping: Job? = null

    fun start() {
        visible = true
        stopping?.cancel()
        if (running == null) restart()
    }

    /** The player only saves where it is when it is left: the others get that too before we stop. */
    fun stop() {
        visible = false
        stopping = scope.launch(Dispatchers.Main) {
            delay(1_000)
            withContext(Dispatchers.IO) { syncWaiting(System.currentTimeMillis(), 0) }
            halt()
        }
    }

    private fun halt() {
        running?.cancel()
        running = null
        val old = network
        network = null
        peers.clear()
        if (old != null) scope.launch { old.close() }
    }

    private fun restart() {
        halt()
        if (!visible || group == null) return
        running = scope.launch {
            delay(300) // for the previous one to give the ports back
            val net = try {
                SyncNetwork(context, this@SyncManager) { device, address ->
                    val peer = peers.getOrPut(device) { Peer(address, 0) }
                    peer.address = address
                    peer.seen = System.currentTimeMillis()
                }
            } catch (e: IOException) {
                Log.w("Sync", "no network: ${e.message}")
                running = null
                return@launch
            }
            if (!isActive) return@launch net.close()
            network = net
            launch { // where the network keeps announcements from going through
                delay(3_000)
                while (isActive) {
                    val now = System.currentTimeMillis()
                    devices.values.filter { d -> d.address != null && peers[d.id].let { it == null || now - it.seen > LAST_ADDRESS_MS } }.forEach { d ->
                        try { sync(typedAddress(d.address!!)) } catch (_: IOException) { } // not open
                    }
                    delay(5_000)
                }
            }
            var announced = 0L
            while (isActive) {
                val now = System.currentTimeMillis()
                if (now - announced > ANNOUNCE_MS) { announced = now; net.announce() }
                syncWaiting(now, SYNC_EVERY_MS)
                delay(1_500)
            }
        }
    }

    private companion object {
        const val MAX_WRONG_CODES = 5
        const val ANNOUNCE_MS = 10_000L
        const val SYNC_EVERY_MS = 8_000L
        const val LAST_ADDRESS_MS = 25_000L
        const val GONE_MS = 45_000L
    }
}
