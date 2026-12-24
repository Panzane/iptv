package com.panzane.iptv

import com.panzane.iptv.cast.CastProgress
import com.panzane.iptv.cast.RemoteState
import com.panzane.iptv.data.ContentType
import com.panzane.iptv.data.Entry
import com.panzane.iptv.data.Series
import com.panzane.iptv.data.isFinished
import com.panzane.iptv.data.nextEpisode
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
