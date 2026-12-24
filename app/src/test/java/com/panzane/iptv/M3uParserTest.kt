package com.panzane.iptv

import com.panzane.iptv.cast.CastHub
import com.panzane.iptv.data.ContentType
import com.panzane.iptv.data.Library
import com.panzane.iptv.data.M3uParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class M3uParserTest {

    private val sample = """
        #EXTM3U
        #EXTINF:-1 tvg-id="tf1.fr" tvg-name="TF1 HD" tvg-logo="http://logo/tf1.png" group-title="FR | Généralistes",TF1 HD
        http://srv.example:8080/user/pass/1001.ts
        #EXTINF:-1 tvg-name="France 2" group-title="FR | Généralistes",France 2, la chaîne
        #EXTVLCOPT:http-user-agent=VLC/3.0
        http://srv.example:8080/live/user/pass/1002.m3u8
        #EXTINF:-1 tvg-logo="http://img/dune.jpg" group-title="VOD | Science-Fiction",Dune (2021)
        http://srv.example:8080/movie/user/pass/2001.mkv
        #EXTINF:-1 group-title="Films Action",Heat
        http://cdn.example/heat.mp4
        #EXTINF:-1 tvg-logo="http://img/bb.jpg" group-title="SERIES | Drame",Breaking Bad S01 E02
        http://srv.example:8080/series/user/pass/3002.mkv
        #EXTINF:-1 group-title="SERIES | Drame",Breaking Bad S01E01
        http://srv.example:8080/series/user/pass/3001.mkv
        #EXTINF:-1 group-title="SERIES | Drame",Breaking Bad - S02E01
        http://srv.example:8080/series/user/pass/3101.mkv
        #EXTINF:-1 group-title="Divers",The Office 3x05
        http://cdn.example/office-305.mp4
    """.trimIndent()

    private val entries = M3uParser.parse(sample.reader())

    @Test fun `parses every entry with attributes`() {
        assertEquals(8, entries.size)
        val tf1 = entries[0]
        assertEquals("TF1 HD", tf1.name)
        assertEquals("tf1.fr", tf1.tvgId)
        assertEquals("http://logo/tf1.png", tf1.logo)
        assertEquals("FR | Généralistes", tf1.group)
        assertEquals(ContentType.LIVE, tf1.type)
    }

    @Test fun `title may contain commas and vlc options are read`() {
        assertEquals("France 2, la chaîne", entries[1].name)
        assertEquals("VLC/3.0", entries[1].userAgent)
        assertEquals(ContentType.LIVE, entries[1].type)
    }

    @Test fun `xtream live channels stay live whatever their group`() {
        assertEquals(ContentType.LIVE, M3uParser.classify("http://h:80/u/p/18281", "FR LALIGA | SERIE A (DAZN)", "DAZN 1"))
        assertEquals(ContentType.LIVE, M3uParser.classify("http://h:80/u/p/42", "FR TV CINEMA FHD", "Ciné+ Frisson"))
        assertEquals(ContentType.SERIES, M3uParser.classify("http://h:80/series/u/p/42.mkv", "Drame", "X S01 E01"))
    }

    @Test fun `classifies movies`() {
        assertEquals(ContentType.MOVIE, entries[2].type)
        assertEquals(ContentType.MOVIE, entries[3].type)
    }

    @Test fun `groups series episodes by show and season`() {
        val lib = Library(entries)
        val bb = lib.series("Breaking Bad")!!
        assertEquals(3, bb.episodes.size)
        assertEquals(listOf(1, 2), bb.seasons.keys.toList())
        assertEquals(listOf(1, 2), bb.seasons[1]!!.map { it.episode })
        val office = lib.series("The Office")!!
        assertEquals(3, office.episodes.single().season)
        assertEquals(5, office.episodes.single().episode)
        assertEquals(2, lib.live.size)
        assertEquals(2, lib.movies.size)
    }

    @Test fun `xtream live urls get an HLS variant`() {
        assertEquals(
            "http://srv.example:8080/live/user/pass/1001.m3u8",
            CastHub.xtreamHlsUrl("http://srv.example:8080/user/pass/1001.ts"),
        )
        assertEquals(
            "http://srv.example:8080/live/user/pass/1001.m3u8",
            CastHub.xtreamHlsUrl("http://srv.example:8080/live/user/pass/1001"),
        )
        assertNull(CastHub.xtreamHlsUrl("http://cdn.example/stream/index.m3u8"))
    }
}
