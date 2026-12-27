package com.panzane.iptv

import com.panzane.iptv.data.ContentType
import com.panzane.iptv.data.Entry
import com.panzane.iptv.data.Library
import com.panzane.iptv.data.exportFavorites
import com.panzane.iptv.data.importFavorites
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Test
import java.io.IOException

class FavoritesFileTest {
    /** The same provider for several accounts. */
    private fun library(account: String, without: String? = null): Library {
        val all = listOf(
            Triple("TF1", "FR", "live/$account/11.ts"), Triple("TF1", "FR", "live/$account/12.ts"), Triple("ARTE", "FR", "live/$account/13.ts"),
            Triple("Dune", "Films", "movie/$account/21.mkv"), Triple("Silo S01 E01", "Séries", "series/$account/31.mkv"),
        ).filter { it.first != without }
        return Library(all.mapIndexed { i, (name, group, path) ->
            val type = when { path.startsWith("live") -> ContentType.LIVE; path.startsWith("movie") -> ContentType.MOVIE; else -> ContentType.SERIES }
            Entry(i, name, "http://host/$path", null, group, type, seriesName = if (type == ContentType.SERIES) "Silo" else null)
        })
    }
    private fun urls(account: String) = listOf("live/$account/13.ts", "live/$account/12.ts", "movie/$account/21.mkv").map { "http://host/$it" } + "series:Silo"

    private val mine = urls("bob/secret")
    private val file = library("bob/secret").exportFavorites(mine.toSet() + "http://host/gone", mine)

    @Test fun withoutTheAccount() {
        assertEquals(4, file.count)
        assertEquals(1, file.missing)
        for (word in listOf("bob", "secret", "http")) assertFalse(word, word in file.json)
    }

    @Test fun foundAgainWithAnotherAccount() {
        val imported = library("eve/other").importFavorites(file.json)
        assertEquals(urls("eve/other"), imported.keys) // in the same order, and the right one of the two TF1
        assertEquals(emptyList<String>(), imported.missing)
    }

    @Test fun missingFromThePlaylist() {
        val imported = library("eve/other", without = "Dune").importFavorites(file.json)
        assertEquals(listOf("Dune"), imported.missing)
        assertEquals(3, imported.keys.size)
    }

    @Test fun otherFiles() {
        for (text in listOf("", "#EXTM3U", "{}", "[]", """{"format":"iptv-player-favorites"}""", """{"format":"iptv-player-favorites","favorites":[{}]}"""))
            assertThrows(text, IOException::class.java) { library("a/b").importFavorites(text) }
    }
}
