package com.panzane.iptv.data

private fun searchable(s: String) = TitleQuery.comparable(s.replace("+", " plus ")) // Canal+ isn't any Canal

/** What was typed in the search field. */
class SearchText(typed: String) {
    val text = searchable(typed)
    val compact = text.replace(" ", "")
    val words = text.split(' ')
}

/** A name prepared for searching: accents, case and punctuation don't count, nor how words are split (Spider-Man, Spiderman). */
class SearchKey(name: String) {
    private val text = searchable(name)
    private val compact = text.replace(" ", "")
    /** Where each word starts in [compact]. */
    private val starts = text.split(' ').runningFold(0) { at, word -> at + word.length }.dropLast(1).toIntArray()

    /** The words may be in any order, but must then start like those of the name: "x men" isn't "Mexican women". */
    fun matches(search: SearchText): Boolean =
        search.text in text || startsWord(search.compact) || search.words.all(::startsWord)

    private fun startsWord(s: String) = starts.any { compact.startsWith(s, it) }
}
