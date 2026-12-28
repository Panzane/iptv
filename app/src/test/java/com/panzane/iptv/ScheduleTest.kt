package com.panzane.iptv

import com.panzane.iptv.data.Airing
import com.panzane.iptv.data.ContentType
import com.panzane.iptv.data.Entry
import com.panzane.iptv.data.Schedule
import com.panzane.iptv.data.Series
import com.panzane.iptv.data.news
import com.panzane.iptv.data.releases
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate

class ScheduleTest {
    private val today = LocalDate.of(2026, 12, 28) // a Monday
    private fun show(name: String, vararg episodes: Int) = Series(name, "g", null, episodes.map {
        Entry(it, "$name E$it", "$name$it", null, "g", ContentType.SERIES, season = 2, episode = it)
    })
    private fun airing(episode: Int, days: Long, season: Int = 2) = Airing(season, episode, null, today.plusDays(days))
    private fun schedule(vararg episodes: Airing, ended: Boolean = false) = Schedule(1, ended, episodes.toList())

    @Test fun newEpisodeThenNextOne() {
        val weekly = schedule(airing(3, -15), airing(4, -8), airing(5, -1), airing(6, 6))
        assertEquals(listOf("Nouvel épisode : S02 E05, sorti hier", "Prochain épisode : S02 E06, dimanche 3 janvier (dans 6 jours)"),
            weekly.news(show("A", 3, 4, 5), emptySet(), today))
        assertEquals("S02 E05 sorti hier, pas encore dans la playlist", weekly.news(show("A", 3), emptySet(), today).first())
        assertEquals(listOf("Prochain épisode : S02 E06, dimanche 3 janvier (dans 6 jours)"),
            weekly.news(show("A", 3, 4, 5), setOf("A4", "A5"), today))
    }

    @Test fun nothingToCome() {
        assertEquals(listOf("Série terminée"), schedule(airing(5, -900), ended = true).news(show("A", 5), emptySet(), today))
        assertEquals(listOf("Pas de date annoncée pour la suite"), schedule().news(show("A", 5), emptySet(), today))
    }

    @Test fun todayIsOutOnceInThePlaylist() {
        val schedule = schedule(airing(5, 0))
        assertEquals(listOf("Prochain épisode : S02 E05, aujourd'hui"), schedule.news(show("A", 4), emptySet(), today))
        assertEquals("Nouvel épisode : S02 E05, sorti aujourd'hui", schedule.news(show("A", 5), emptySet(), today).first())
    }

    @Test fun wholeSeasonAtOnceAndCopies() {
        val season = schedule(*(1..8).map { airing(it, -2) }.toTypedArray(), airing(1, 200, season = 3))
        val releases = season.releases(listOf(show("VO", 1), show("VF", 1, 2, 3)), emptySet(), today)
        assertEquals(listOf("S02 E01 à E08", "S03 E01"), releases.map { it.label })
        assertEquals("VF" to 3, releases[0].let { it.show.name to it.inPlaylist })
        // What was watched in one language is not new in the other
        assertEquals("S02 E02 à E08", season.releases(listOf(show("VO", 1), show("VF", 1, 2, 3)), setOf("VO1"), today)[0].label)
    }

    @Test fun keptAsJson() {
        val schedule = Schedule(12, true, listOf(Airing(1, 2, "Nom", today), Airing(1, 3, null, today)))
        assertEquals(schedule, Schedule.fromJson(schedule.toJson()))
        assertNull(Schedule.fromJson("{}"))
    }
}
