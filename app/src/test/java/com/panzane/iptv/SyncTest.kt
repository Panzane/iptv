package com.panzane.iptv

import com.panzane.iptv.data.ContentType
import com.panzane.iptv.data.Entry
import com.panzane.iptv.data.Library
import com.panzane.iptv.sync.ClockException
import com.panzane.iptv.sync.Progress
import com.panzane.iptv.sync.ProfileLook
import com.panzane.iptv.sync.SyncGroup
import com.panzane.iptv.sync.SyncHost
import com.panzane.iptv.sync.SyncRecord
import com.panzane.iptv.sync.SyncStore
import com.panzane.iptv.sync.WrongCodeException
import com.panzane.iptv.sync.askToJoin
import com.panzane.iptv.sync.cleanCode
import com.panzane.iptv.sync.fromSyncKeys
import com.panzane.iptv.sync.merge
import com.panzane.iptv.sync.newCode
import com.panzane.iptv.sync.serve
import com.panzane.iptv.sync.syncKey
import com.panzane.iptv.sync.syncWith
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import kotlin.concurrent.thread

class SyncTest {
    private class MemoryStore : SyncStore {
        val records = LinkedHashMap<Triple<String, String, String>, SyncRecord>()
        @Synchronized override fun all() = records.values.toList()
        @Synchronized override fun get(profile: String, kind: String, key: String) = records[Triple(profile, kind, key)]
        @Synchronized override fun put(records: List<SyncRecord>) = records.forEach { this.records[it.id] = it }
        @Synchronized override fun forgetContent(profile: String) { records.values.removeAll { it.profile == profile && it.kind != SyncRecord.PROFILE } }
        @Synchronized override fun clear() = records.clear()
    }

    private inner class Device(override val deviceId: String, override var group: SyncGroup? = null, val late: Long = 0) : SyncHost {
        val store = MemoryStore()
        override var code: String? = null
        var wrong = 0
        var joined: String? = null
        override val deviceName = "Appareil $deviceId"
        override fun wrongCode() { wrong++ }
        override fun joined(deviceName: String) { joined = deviceName }
        override fun profiles() = listOf("p" to ProfileLook("Zoé", 3))
        override fun now() = System.currentTimeMillis() - late
        override fun exchange(from: String, name: String, records: List<SyncRecord>): List<SyncRecord> { store.merge(records, now()); return store.all() }
        val server = ServerSocket(0, 8, InetAddress.getByName("127.0.0.1")).also { servers += it }
        val address = InetSocketAddress("127.0.0.1", server.localPort)
        init {
            thread(isDaemon = true) { while (true) { val s = try { server.accept() } catch (_: IOException) { break }; runCatching { serve(s) } } }
        }
        fun sync(other: Device) = store.merge(syncWith(other.address, group!!, store.all()).records, now())
        fun set(key: String, time: Long, value: String, kind: String = SyncRecord.FAVORITE) = store.put(listOf(SyncRecord("p", kind, key, time, value)))
        fun value(key: String, kind: String = SyncRecord.FAVORITE) = store.get("p", kind, key)?.value
    }

    private val servers = ArrayList<ServerSocket>()
    @After fun close() = servers.forEach { it.close() }

    @Test fun lastChangeWinsEverywhereThroughAThirdDevice() {
        val group = SyncGroup.create()
        val (living, phone, bedroom) = listOf("a", "b", "c").map { Device(it, group) }
        living.set("film", 100, "600000|0|0", SyncRecord.PROGRESS)
        living.set("arte", 100, SyncRecord.ON)
        bedroom.set("film", 50, "10000|0|0", SyncRecord.PROGRESS)
        bedroom.set("arte", 200, SyncRecord.OFF) // removed later: must not come back
        bedroom.set("tf1", 10, SyncRecord.ON)
        phone.sync(living)
        phone.sync(bedroom)
        phone.sync(living)
        for (d in listOf(living, phone, bedroom)) {
            assertEquals("600000|0|0", d.value("film", SyncRecord.PROGRESS))
            assertEquals(SyncRecord.OFF, d.value("arte"))
            assertEquals(SyncRecord.ON, d.value("tf1"))
        }
        assertEquals(emptyList<SyncRecord>(), phone.sync(living)) // nothing left to say
    }

    @Test fun sameTimeSameChoice() {
        val a = SyncRecord("p", SyncRecord.FAVORITE, "k", 5, SyncRecord.ON)
        val b = a.copy(value = SyncRecord.OFF)
        assertTrue(a.replaces(b) != b.replaces(a))
        assertFalse(a.replaces(a))
    }

    @Test fun deletedProfileStaysDeleted() {
        val store = MemoryStore()
        store.put(listOf(SyncRecord("p", SyncRecord.PROFILE, "", 10, ProfileLook("Zoé", 3).toValue()), SyncRecord("p", SyncRecord.FAVORITE, "k", 10, SyncRecord.ON)))
        store.merge(listOf(SyncRecord("p", SyncRecord.PROFILE, "", 20, SyncRecord.DELETED)), 100)
        val late = listOf(SyncRecord("p", SyncRecord.PROFILE, "", 30, ProfileLook("Zoé 2", 3).toValue()), SyncRecord("p", SyncRecord.FAVORITE, "k", 30, SyncRecord.ON))
        assertEquals(emptyList<SyncRecord>(), store.merge(late, 100))
        assertEquals(listOf(SyncRecord.DELETED), store.all().map { it.value })
    }

    @Test fun joiningTakesTheCode() {
        val tv = Device("tv", SyncGroup.create())
        val phone = Device("phone")
        assertThrows(WrongCodeException::class.java) { phone.askToJoin(tv.address, "ABCDEFGH") } // none shown
        tv.code = newCode()
        assertThrows(WrongCodeException::class.java) { phone.askToJoin(tv.address, "ABCDEFGH") }
        assertEquals(1, tv.wrong)
        val offer = phone.askToJoin(tv.address, tv.code!!)
        assertEquals(tv.group, offer.group)
        assertEquals(listOf("p" to ProfileLook("Zoé", 3)), offer.profiles)
        phone.group = offer.group
        tv.set("k", 1, SyncRecord.ON)
        phone.sync(tv)
        assertEquals(SyncRecord.ON, phone.value("k"))
        assertEquals("Appareil phone", tv.joined)
        assertEquals("ABCD2345", cleanCode("abcd-2345 "))
    }

    @Test fun strangersGetNothing() {
        val tv = Device("tv", SyncGroup.create())
        tv.set("secret", 1, SyncRecord.ON)
        val stranger = Device("x", SyncGroup.create())
        assertThrows(IOException::class.java) { stranger.sync(tv) }
        stranger.group = SyncGroup(tv.group!!.id, stranger.group!!.key) // the id isn't secret, the key is
        stranger.set("intrus", 9, SyncRecord.ON)
        assertThrows(IOException::class.java) { stranger.sync(tv) }
        assertNull(tv.value("intrus"))
        Socket().use { s -> // garbage doesn't stop the server
            s.connect(tv.address); s.getOutputStream().write(byteArrayOf(0, 4, 's'.code.toByte(), 'y'.code.toByte(), 'n'.code.toByte(), 'c'.code.toByte(), 127, 127))
        }
        assertEquals(1, Device("ok", tv.group).sync(tv).size)
    }

    @Test fun refusesAWrongClock() {
        val tv = Device("tv", SyncGroup.create())
        val phone = Device("phone", tv.group, late = 3600_000)
        phone.set("k", 1, SyncRecord.ON)
        assertThrows(ClockException::class.java) { phone.sync(tv) }
        assertNull(tv.value("k"))
        assertEquals(0, MemoryStore().merge(listOf(SyncRecord("p", SyncRecord.FAVORITE, "k", 10_000_000, SyncRecord.ON)), 5).size)
    }

    @Test fun titlesWithoutTheAccount() {
        fun library(account: String) = Library(listOf(
            Entry(0, "TF1", "http://h/live/$account/1.ts", null, "g", ContentType.LIVE),
            Entry(1, "Dune", "http://h/movie/$account/2.mkv", null, "g", ContentType.MOVIE),
            Entry(2, "Silo S01 E01", "http://h/series/$account/3.mkv", null, "g", ContentType.SERIES, seriesName = "Silo"),
        ))
        val here = library("bob/secret")
        val urls = here.entries.map { it.url } + "series:Silo"
        val keys = urls.map { here.syncKey(it)!! }
        assertFalse(keys.any { "secret" in it })
        val there = library("eve/other")
        val found = there.fromSyncKeys(keys.toSet() + "M|9|Absent")
        assertEquals(there.entries.map { it.url } + "series:Silo", keys.map { found[it] })
        assertEquals(4, found.size)
        assertNull(here.syncKey("http://h/unknown"))
        assertNull(here.syncKey("series:Unknown"))
    }

    @Test fun progress() {
        val p = Progress(1234, watched = true, dismissed = false)
        assertEquals(p, Progress.parse(p.toString()))
        assertNull(Progress.parse("x"))
    }
}
