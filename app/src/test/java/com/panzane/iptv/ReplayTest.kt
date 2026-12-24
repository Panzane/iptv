package com.panzane.iptv

import com.panzane.iptv.data.ContentType
import com.panzane.iptv.data.Entry
import com.panzane.iptv.data.Guide
import com.panzane.iptv.data.Programme
import com.panzane.iptv.data.XtreamAccount
import com.panzane.iptv.data.hourlyProgrammes
import com.panzane.iptv.data.parseReplayChannels
import com.panzane.iptv.data.parseServerZone
import com.panzane.iptv.data.replayDays
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId
import java.util.Base64

class ReplayTest {
    private val paris = ZoneId.of("Europe/Paris")
    private val now = 1_798_120_800L // 2026-12-24 15:00 in Paris
    private val account = XtreamAccount("http://tv.example:8080", "bob", "p@ss/1")

    private fun channel(url: String) = Entry(0, "TF1", url, null, "g", ContentType.LIVE)
    private fun row(title: String, start: Long, stop: Long, archive: Int, serverStart: String = "") =
        """{"title":"${Base64.getEncoder().encodeToString(title.toByteArray())}","description":"","start":"$serverStart",
            "start_timestamp":"$start","stop_timestamp":"$stop","has_archive":$archive}"""
    private fun guide(vararg rows: String) = """{"epg_listings":[${rows.joinToString(",")}]}"""

    @Test fun findsTheAccount() {
        assertEquals(account, XtreamAccount.find("http://tv.example:8080/get.php?username=bob&password=p%40ss%2F1&type=m3u_plus", emptyList()))
        assertEquals(account, XtreamAccount.find(null, listOf(channel("http://x/a.m3u8"), channel("http://tv.example:8080/live/bob/p%40ss%2F1/12.m3u8"))))
        assertEquals("http://h/sub", XtreamAccount.find("http://h/sub/get.php?username=a&password=b", emptyList())?.base)
        assertNull(XtreamAccount.find("http://h/list.m3u", listOf(channel("http://h/a/b.ts"))))
    }

    @Test fun findsTheStreamId() {
        assertEquals(12, account.streamId(channel("http://other.example/bob/p%40ss%2F1/12.ts")))
        assertEquals(12, account.streamId(channel("http://tv.example:8080/bob/p%40ss%2F1/12")))
        assertNull(account.streamId(channel("http://tv.example:8080/alice/p%40ss%2F1/12.ts")))
    }

    @Test fun readsChannelsAndZone() {
        val json = """[{"stream_id":1,"tv_archive":1,"tv_archive_duration":"7"},{"stream_id":"2","tv_archive":"1","tv_archive_duration":0},{"stream_id":3,"tv_archive":0}]"""
        assertEquals(mapOf(1 to 7, 2 to 1), parseReplayChannels(json))
        assertEquals(ZoneId.of("Europe/Madrid"), parseServerZone("""{"server_info":{"timezone":"Europe/Madrid"}}"""))
        assertNull(parseServerZone("""{"server_info":{"timezone":"nowhere"}}"""))
        assertNull(parseServerZone("[]"))
    }

    @Test fun keepsOnlyWhatCanBeWatched() {
        val guide = Guide.parse(guide(
            row("Trop vieux", now - 3 * 86400, now - 3 * 86400 + 60, 1),
            row("Journal", now - 7200, now - 3600, 1, "2026-12-24 13:00:00"),
            row("Pas gardé", now - 3600, now - 1800, 0),
            row("Météo", now - 1800, now, 1),
            row("En cours", now, now + 60, 0),
            row("Plus tard", now + 60, now + 120, 0),
        ), fetchedAt = now)
        assertEquals(listOf("Météo", "Journal"), guide.past(2, now).map { it.title })
        assertEquals("2026-12-24:13-00", guide.past(2, now)[1].serverStart)
        // What ended since the guide was asked is there too, still without what wasn't kept
        assertEquals(listOf("En cours", "Météo", "Journal"), guide.past(2, now + 60).map { it.title })
        // The same once saved
        assertEquals(guide.programmes, Guide.fromJson(guide.toJson()).programmes)
        assertEquals(now, Guide.fromJson(guide.toJson()).fetchedAt)
        // This provider doesn't say what it kept
        assertEquals(1, Guide.parse(guide(row("A", now - 7200, now - 3600, 0)), now).past(2, now).size)
        assertEquals(0, Guide.parse("[]", now).past(2, now).size)
    }

    @Test fun tellsWhatIsOn() {
        val guide = Guide.parse(guide(
            row("Film", now + 600, now + 6000, 0), row("Journal", now - 600, now + 600, 0), row("Avant", now - 1200, now - 600, 1),
        ), now)
        fun titles(at: Long) = guide.nowNext(at)?.let { it.current?.title to it.next?.title }
        assertEquals("Journal" to "Film", titles(now))
        assertEquals("Film" to null, titles(now + 600)) // the next one has just started
        assertEquals(null to "Avant", titles(now - 1300))
        assertNull(titles(now + 6000))
    }

    @Test fun makesTheAddress() {
        val p = Programme("A", "", now - 7200, now - 7200 + 330)
        // An hour behind Paris, then the provider's own time
        assertEquals("http://tv.example:8080/timeshift/bob/p@ss%2F1/6/2026-12-24:12-00/12.m3u8", account.replayUrl(12, p, ZoneId.of("Europe/London")))
        assertEquals("http://tv.example:8080/timeshift/bob/p@ss%2F1/6/2026-12-24:13-05/12.m3u8",
            account.replayUrl(12, p.copy(serverStart = "2026-12-24:13-05"), paris))
    }

    @Test fun splitsInHoursAndDays() {
        val hours = hourlyProgrammes(1, now + 600, paris)
        assertEquals(24, hours.size)
        assertEquals(now - 3600 to now, hours.first().start to hours.first().stop)
        val today = LocalDate.of(2026, 12, 24)
        assertEquals(listOf(today, today.minusDays(1)), replayDays(hours, today, paris))
        assertEquals(listOf(today), replayDays(emptyList(), today, paris))
    }
}
