package com.panzane.iptv

import com.panzane.iptv.data.ContentType
import com.panzane.iptv.data.Entry
import com.panzane.iptv.data.MovieVersions
import com.panzane.iptv.data.TitleInfo
import com.panzane.iptv.data.TitleQuery
import com.panzane.iptv.data.versionLabels
import org.junit.Assert.assertEquals
import org.junit.Test

class MovieVersionsTest {
    private fun movies(vararg names: String) = names.mapIndexed { i, n -> Entry(i, n, "u$i", null, "g$i", ContentType.MOVIE) }
    private fun query(e: Entry) = TitleQuery.parse(ContentType.MOVIE, e.name)
    private fun names(movies: List<Entry>, ids: Map<String, Int> = emptyMap()) =
        MovieVersions.find(movies, ::query) { e -> ids[e.name]?.let { TitleInfo(query(e).key, 0, it) } }.distinct(movies).map { it.name }

    @Test fun sameNameAndYear() {
        val all = movies("L'Odyssée (4K) HDR 2026", "L'Odyssée (MULTI) FHD 2026", "L'odyssée de Pi (MULTI) FHD 2012",
            "300 : La Naissance d’un Empire (MULTI) FHD 2014", "300 : La naissance d'un Empire (MULTI) FHD 2014",
            "Avatar (3D) MULTI 2009", "Avatar (4K) HDR 2009", "Avatar : La Voie de l'eau (4K) HDR 2022")
        assertEquals(listOf(0, 2, 3, 5, 7).map { all[it].name }, names(all))
    }

    @Test fun remakesStayApart() {
        val all = movies("Le Grinch (MULTI) FHD 2000", "Le Grinch (MULTI) HD 2018", "Le Roi Lion (MULTI) FHD 2019", "Le Roi lion (MULTI) 1994 HD")
        assertEquals(all.map { it.name }, names(all))
        // Even when TMDB's answer was the same for both
        assertEquals(all.map { it.name }, names(all, mapOf(all[0].name to 1, all[1].name to 1, all[2].name to 2, all[3].name to 2)))
    }

    @Test fun otherNamesOfTheSameMovie() {
        val all = movies("|IMAX UHD| Turtle Odyssey  (2018)", "L'Odyssée de la tortue (FR) FHD 2019", "Turtle Odyssey (FR) FHD")
        assertEquals(listOf(all[0].name), names(all, all.associate { it.name to 7 }))
    }

    @Test fun firstVersionOfTheListShown() {
        val all = movies("Dune (4K) HDR 2021", "Dune (MULTI) FHD 2021")
        val versions = MovieVersions.find(all, ::query) { null }
        assertEquals(listOf(all[1]), versions.distinct(listOf(all[1])))
        assertEquals(all, versions.of(all[1]))
    }

    @Test fun labels() {
        assertEquals(listOf("4K HDR", "MULTI FHD", "VOST FR FHD", "3D MULTI"), versionLabels(
            movies("Avatar (4K) HDR 2009", "Avatar (MULTI) FHD 2009", "Avatar (VOST FR) FHD", "Avatar (3D) MULTI 2009"), ::query))
        assertEquals(listOf("IMAX UHD", "FR FHD · g1", "FR FHD · g2", "g3"), versionLabels(
            movies("|IMAX UHD| Turtle Odyssey  (2018)", "Turtle Odyssey (FR) FHD 2018", "Turtle Odyssey (FR) FHD 2018", "Turtle Odyssey"), ::query))
    }
}
