package com.panzane.iptv

import com.panzane.iptv.data.SearchKey
import com.panzane.iptv.data.SearchText
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchTest {
    private fun finds(typed: String, name: String) = SearchKey(name).matches(SearchText(typed))

    @Test fun wordsSplitDifferently() {
        for (typed in listOf("spiderman", "spider-man", "Spider Man", "spider")) {
            for (name in listOf("Spider-Man : No Way Home (2021)", "Spiderman 2", "The Amazing Spider Man")) assertTrue("$typed / $name", finds(typed, name))
        }
        assertTrue(finds("walle", "WALL·E"))
        assertTrue(finds("xmen", "X-Men"))
    }

    @Test fun severalWords() {
        assertTrue(finds("spiderman home", "Spider-Man : No Way Home"))
        assertTrue(finds("home spiderman", "Spider-Man : No Way Home"))
        assertFalse(finds("spiderman home", "Spider-Man 2"))
        assertFalse(finds("x men", "Mexican Women"))
    }

    @Test fun asBefore() {
        assertTrue(finds("man", "Batman")) // inside a word
        assertTrue(finds("evenement", "L'Événement"))
        assertTrue(finds("", "Batman"))
        assertFalse(finds("hero", "The Rock")) // not across the end of a word
        assertTrue(finds("canal+", "FR - CANAL+ SPORT"))
        assertFalse(finds("canal+", "Canal Algérie"))
    }
}
