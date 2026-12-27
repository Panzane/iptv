package com.panzane.iptv

import com.panzane.iptv.cast.CastProgress
import com.panzane.iptv.cast.RemoteState
import com.panzane.iptv.data.ContentType
import com.panzane.iptv.data.Entry
import com.panzane.iptv.data.DISMISSED
import com.panzane.iptv.data.Library
import com.panzane.iptv.data.Series
import com.panzane.iptv.data.isFinished
import com.panzane.iptv.data.moviesInProgress
import com.panzane.iptv.data.nextEpisode
import com.panzane.iptv.data.seriesInProgress
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ProgressTest {
    private val min = 60_000L
    private val show = Series("Show", "g", null, (1..4).map {
        Entry(it, "E$it", "u$it", null, "g", ContentType.SERIES, season = 1, episode = it)
    })

    private fun next(watched: Set<String> = emptySet(), started: Set<String> = emptySet()) =
        show.nextEpisode(watched) { if (it in started) min else 0 }.url

    @Test fun finishedDuringTheCredits() {
        assertFalse(isFinished(40 * min, 45 * min))
        assertTrue(isFinished(43 * min, 45 * min))
        assertFalse(isFinished(116 * min, 120 * min)) // a film's last minutes matter
        assertTrue(isFinished(118 * min, 120 * min))
        assertFalse(isFinished(150_000, 210_000)) // 3 min 30 episode
        assertTrue(isFinished(195_000, 210_000))
        assertFalse(isFinished(0, 0))
    }

    @Test fun goesOnWithTheRightEpisode() {
        assertEquals("u1", next())
        assertEquals("u2", next(started = setOf("u2")))
        assertEquals("u3", next(watched = setOf("u1", "u2")))
        assertEquals("u3", next(watched = setOf("u2"))) // the first one was skipped
        assertEquals("u3", next(watched = setOf("u1", "u2"), started = setOf("u3")))
    }

    @Test fun atTheEndOfTheShow() {
        val all = setOf("u1", "u2", "u3", "u4")
        assertEquals("u1", next(watched = all)) // from the start again
        assertEquals("u2", next(watched = all, started = setOf("u2"))) // watching it again
        assertEquals("u3", next(watched = all - "u3"))
    }

    @Test fun inProgress() {
        fun movie(id: Int) = Entry(id, "M$id", "m$id", null, "g", ContentType.MOVIE)
        val other = Entry(9, "O1", "o1", null, "g", ContentType.SERIES, seriesName = "Other", season = 1, episode = 1)
        val library = Library(listOf(movie(0), movie(1), movie(2)) + show.episodes.map { it.copy(seriesName = "Show") } + other)
        val movies = library.moviesInProgress(mapOf("m0" to 1L, "m1" to DISMISSED, "m2" to 3L, "gone" to 4L, "u1" to 5L))
        assertEquals(listOf("m2", "m0"), movies.map { it.url })

        fun series(played: Map<String, Long>, watched: Set<String> = emptySet()) =
            library.seriesInProgress(played, watched) { if (it in played && it !in watched) min else 0 }.map { it.name }
        assertEquals(listOf("Other", "Show"), series(mapOf("u1" to 1L, "u2" to 2L, "o1" to 3L, "m0" to 4L)))
        assertEquals(listOf("Show"), series(mapOf("u1" to 1L, "o1" to 3L), setOf("u1", "o1"))) // no episode left in the other
        assertEquals(emptyList<String>(), series(mapOf("u1" to DISMISSED, "u2" to DISMISSED), setOf("u1")))
        assertEquals(listOf("Show"), series(mapOf("u1" to DISMISSED, "u2" to 5L), setOf("u1"))) // played again
    }

    @Test fun castProgress() {
        val saved = ArrayList<String>()
        val progress = CastProgress(::isFinished) { url, position, _ -> saved += "$url@${position / min}" }
        fun at(url: String?, minutes: Long, duration: Long = 45, buffering: Boolean = false) = progress.update(
            RemoteState(entryUrl = url, positionMs = minutes * min, durationMs = duration * min, isBuffering = buffering)
        )
        at("u1", 0, duration = 0, buffering = true)
        at("u1", 20)
        at("u1", 44)
        at("u1", 0) // stopped
        at("u2", 44) // late status of the previous episode
        at("u2", 1)
        at("u2", 44)
        at(null, 0)
        assertEquals(listOf("u1@20", "u1@44", "u2@1", "u2@44"), saved)
    }
}
