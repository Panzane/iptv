package com.panzane.iptv

import com.panzane.iptv.data.ContentType
import com.panzane.iptv.data.Entry
import com.panzane.iptv.data.Library
import com.panzane.iptv.data.favoriteChannels
import com.panzane.iptv.data.gridTarget
import com.panzane.iptv.data.mergeOrder
import com.panzane.iptv.data.moved
import org.junit.Assert.assertEquals
import org.junit.Test

class FavoritesTest {
    private val library = Library(listOf("a", "b", "c", "d", "b").mapIndexed { i, u -> Entry(i, u, u, null, "g", ContentType.LIVE) })

    private fun shown(favorites: Set<String>, vararg order: String) =
        library.favoriteChannels(favorites, order.toList()).joinToString("") { it.url }

    @Test fun ordersFavorites() {
        assertEquals("abd", shown(setOf("d", "b", "a"))) // never arranged: the playlist's order
        assertEquals("dab", shown(setOf("d", "b", "a"), "d", "c", "a")) // not a favorite, or not placed
    }

    @Test fun keepsThePlaceOfMissingFavorites() {
        assertEquals(listOf("b", "a", "gone"), mergeOrder(listOf("b", "a"), listOf("a", "gone", "b")))
    }

    @Test fun movesInTheList() {
        assertEquals(listOf(2, 3, 1, 4), listOf(1, 2, 3, 4).moved(0, 2))
        assertEquals(listOf(4, 1, 2, 3), listOf(1, 2, 3, 4).moved(3, 0))
    }

    @Test fun movesInTheGrid() { // 0 1 2 / 3 4 5 / 6 7
        fun target(index: Int, dx: Int, dy: Int) = gridTarget(index, 8, 3, dx, dy)
        assertEquals(2, target(3, -1, 0))
        assertEquals(0, target(0, -1, 0))
        assertEquals(7, target(7, 1, 0))
        assertEquals(1, target(4, 0, -1))
        assertEquals(1, target(1, 0, -1))
        assertEquals(6, target(3, 0, 1))
        assertEquals(7, target(5, 0, 1)) // nothing right below
        assertEquals(6, target(6, 0, 1))
    }
}
