package com.panzane.iptv.data

import java.text.Normalizer

private val diacritics = Regex("\\p{Mn}+")
fun normalize(s: String): String = diacritics.replace(Normalizer.normalize(s, Normalizer.Form.NFD), "").lowercase()

/** What to look up for a playlist title: `Frères d'armes | Band of Brothers (MULTI) FHD 2001` has two names and a year. */
data class TitleQuery(val type: ContentType, val names: List<String>, val year: Int?) {
    /** Identical for the copies of a title that only differ by language or quality. */
    val key: String = "${type.name}|${comparable(names.first())}|${year ?: ""}"

    companion object {
        private const val TAG = """(?:true\s?|vost?s?\s?)?(?:fr|en|ar|es|de|it|pt|tr|nl|dz|ma|tn|eg|sa|sy|lb|iq|kw|us|uk|muet|vf|vff|vfq|vo|vost|multi|milti|mutli|mult""" +
            """|french|truefrench|4k|uhd|fhd|hd|sd|hdr|3d|imax|blu-?ray|dolby vision[^)\]]*|repost|version longue|cdm \d{4})"""
        private val bracketTag = Regex("""[(\[|]\s*$TAG(?:\s+$TAG)*(?:\s+director's cut)?\s*[)\]|]""", RegexOption.IGNORE_CASE)
        /** `FR - Title`, `4K: Title`: only upper case, so as not to cut into a real title. */
        private val prefixTag = Regex("""^(?:FR|EN|AR|VF|VO|VOSTFR|MULTI|4K|UHD|FHD|HD|IMAX)\s*[-:|]\s+""")
        private val leadingQuality = Regex("""^(?:4K|UHD|FHD|HD)\s+""")
        private val bareTag = Regex("""\s(?:MULTI|VOSTFR|TRUEFRENCH|FRENCH|4K|UHD|FHD|HD|HDR|1080p|2160p|720p)(?=\s|$)""")
        private val bracketYear = Regex("""[(\[]\s*((?:19|20)\d{2})\s*[)\]]""")
        private val yearWord = Regex("""(?<!\d)(?:19|20)\d{2}(?!\d)""") // may be stuck to a tag: "FHD2023"
        private val trailingYear = Regex("""[\s\-–.]+((?:19|20)\d{2})\s*$""")
        private val dashYear = Regex("""\s[-–]\s+((?:19|20)\d{2})\s*$""")
        private val notAlphanumeric = Regex("""[^\p{L}\p{N}]+""")

        fun comparable(s: String): String = notAlphanumeric.replace(normalize(s).replace("œ", "oe").replace("&", " "), " ").trim()

        fun parse(type: ContentType, raw: String): TitleQuery {
            var title = raw.trim()
            // Tags in front of the title: "(DZ) Title", "|FR| Title", "FR - Title"
            while (true) {
                val m = bracketTag.find(title)?.takeIf { it.range.first == 0 } ?: prefixTag.find(title)
                    ?: leadingQuality.find(title) ?: break
                val rest = title.substring(m.range.last + 1).trim()
                if (rest.isEmpty()) break
                title = rest
            }
            var year: Int? = null
            bracketYear.find(title)?.takeIf { it.range.first > 0 }?.let {
                year = it.groupValues[1].toInt()
                title = title.removeRange(it.range)
            }
            // Everything after the first tag is technical, but the release year is often there. A year *before*
            // the tag belongs to the title ("Blade Runner 2049 (MULTI) FHD 2017").
            val tag = listOfNotNull(bracketTag.find(title), bareTag.find(title)).minByOrNull { it.range.first }
            if (tag != null && tag.range.first > 0) {
                year = year ?: yearWord.findAll(title.substring(tag.range.last + 1)).lastOrNull()?.value?.toInt()
                title = title.substring(0, tag.range.first)
            }
            // "Title - 1983 [DOLBY VISION]", or no tag at all
            if (year == null) {
                (if (tag == null) trailingYear else dashYear).find(title)?.takeIf { it.range.first > 0 }?.let {
                    year = it.groupValues[1].toInt()
                    title = title.substring(0, it.range.first)
                }
            }
            val names = title.split('|').map { it.trim().trimEnd('-', ':', '–').trim() }.filter { comparable(it).isNotEmpty() }
            return TitleQuery(type, names.ifEmpty { listOf(raw.trim()) }, year)
        }
    }
}
