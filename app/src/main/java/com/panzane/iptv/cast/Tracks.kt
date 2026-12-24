package com.panzane.iptv.cast

import java.io.ByteArrayOutputStream

enum class TrackKind { AUDIO, TEXT }

/** An audio or subtitle track the user can pick while casting. [id] only has a meaning within its stream. */
data class StreamTrack(val id: Long, val kind: TrackKind, val language: String?, val name: String?)

/** What the user asked for; null means "whatever the TV does by default". */
data class TrackChoice(val audio: Long? = null, val text: Long? = null) {
    companion object {
        /** Value of [text] when subtitles are switched off. */
        const val NO_TEXT = -1L
    }
}

/** Tracks seen by the relay in the stream it forwards. */
class FoundTracks(
    val tracks: List<StreamTrack>, val defaultAudio: Long?, val defaultText: Long?,
    /** Only for films, whose choice is made in the header of the file. */
    val header: FilmHeader? = null,
)

/**
 * The part of an MKV or MP4 file that lists its tracks. TVs can't be told which track to play, but they play the first
 * one or the one flagged as default: [patched] puts the chosen tracks first and flags them. It has the same
 * size as the original, so that every other position in the file (seeking, indexes) stays valid.
 */
class FilmHeader private constructor(val offset: Int, private val parts: List<Part>) {

    /** [flagAt]: position in [bytes] of the byte whose lowest bit means "default track", or -1. */
    private class Part(val bytes: ByteArray, val track: StreamTrack?, val flagAt: Int, val isDefault: Boolean)

    val found: FoundTracks by lazy {
        fun default(kind: TrackKind) = parts.firstOrNull { it.track?.kind == kind && it.isDefault }?.track?.id
        val tracks = parts.mapNotNull { it.track }
        FoundTracks(
            tracks, default(TrackKind.AUDIO) ?: tracks.firstOrNull { it.kind == TrackKind.AUDIO }?.id,
            default(TrackKind.TEXT), this,
        )
    }

    fun patched(choice: TrackChoice): ByteArray {
        fun wanted(kind: TrackKind) = if (kind == TrackKind.AUDIO) choice.audio else choice.text
        // Each kind keeps its places in the list; the chosen track takes the first of them.
        val queues = TrackKind.entries.associateWith { kind ->
            ArrayDeque(parts.filter { it.track?.kind == kind }.sortedByDescending { it.track?.id == wanted(kind) })
        }
        val out = ByteArrayOutputStream()
        for (slot in parts) {
            val part = slot.track?.let { queues.getValue(it.kind).removeFirst() } ?: slot
            val bytes = part.bytes.copyOf()
            val wanted = part.track?.let { wanted(it.kind) }
            if (wanted != null && part.flagAt >= 0) {
                val on = part.track.id == wanted
                bytes[part.flagAt] = ((bytes[part.flagAt].toInt() and 0xFE) or (if (on) 1 else 0)).toByte()
            }
            out.write(bytes)
        }
        return out.toByteArray()
    }

    sealed interface Result {
        class Found(val header: FilmHeader) : Result
        /** The header isn't complete yet. */
        data object NeedMore : Result
        data object Unsupported : Result
    }

    private class Element(val id: Long, val start: Int, val data: Int, val end: Long)

    companion object {
        /** Look for the list of tracks in [b], the first bytes of a file. */
        fun parse(b: ByteArray): Result {
            if (b.size < 12) return Result.NeedMore
            return try {
                when {
                    uint(b, 0, 4) == 0x1A45DFA3L -> parseMkv(b)
                    fourCc(b, 4) == "ftyp" -> parseMp4(b)
                    else -> Result.Unsupported
                }
            } catch (_: IndexOutOfBoundsException) {
                Result.NeedMore
            }
        }

        private fun uint(b: ByteArray, at: Int, length: Int): Long {
            var v = 0L
            for (i in at until at + length) v = (v shl 8) or (b[i].toLong() and 0xFF)
            return v
        }

        // ------------------------------------------------------------ MKV / WebM

        private const val UNKNOWN_SIZE = -1L

        private fun ebml(b: ByteArray, at: Int): Element {
            val idLength = Integer.numberOfLeadingZeros(b[at].toInt() and 0xFF) - 23
            val sizeAt = at + idLength
            val sizeLength = Integer.numberOfLeadingZeros(b[sizeAt].toInt() and 0xFF) - 23
            if (idLength > 4 || sizeLength > 8) throw IllegalArgumentException("not EBML")
            val mask = (1L shl (7 * sizeLength)) - 1
            val size = uint(b, sizeAt, sizeLength) and mask
            val data = sizeAt + sizeLength
            return Element(uint(b, at, idLength), at, data, if (size == mask) UNKNOWN_SIZE else data + size)
        }

        private fun ebmlChildren(b: ByteArray, from: Int, to: Int): List<Element> = buildList {
            var at = from
            while (at < to) {
                val e = ebml(b, at)
                if (e.end < e.data || e.end > to) throw IllegalArgumentException("bad EBML size")
                add(e)
                at = e.end.toInt()
            }
        }

        private fun parseMkv(b: ByteArray): Result = try {
            val segment = ebml(b, ebml(b, 0).end.toInt())
            var e = ebml(b, segment.data)
            while (e.id != 0x1654AE6BL) {
                // Tracks come before the first cluster in any file meant to be streamed.
                if (e.id == 0x1F43B675L || e.end == UNKNOWN_SIZE) throw IllegalArgumentException("no tracks")
                if (e.end >= b.size) throw IndexOutOfBoundsException()
                e = ebml(b, e.end.toInt())
            }
            if (e.end == UNKNOWN_SIZE) throw IllegalArgumentException("unknown size")
            if (e.end > b.size) throw IndexOutOfBoundsException()
            Result.Found(FilmHeader(e.data, ebmlChildren(b, e.data, e.end.toInt()).map { mkvPart(b, it) }))
        } catch (_: IllegalArgumentException) {
            Result.Unsupported
        }

        private fun mkvPart(b: ByteArray, e: Element): Part {
            val bytes = b.copyOfRange(e.start, e.end.toInt())
            if (e.id == 0xBFL) bytes[0] = 0xEC.toByte() // the checksum no longer holds: turn it into padding
            if (e.id != 0xAEL) return Part(bytes, null, -1, false)
            val fields = ebmlChildren(b, e.data, e.end.toInt()).associateBy { it.id }
            fun number(id: Long) = fields[id]?.let { uint(b, it.data, (it.end - it.data).toInt()) }
            fun string(id: Long) = fields[id]?.let { String(b, it.data, (it.end - it.data).toInt()).trimEnd('\u0000') }
            val kind = when (number(0x83)) { 2L -> TrackKind.AUDIO; 0x11L -> TrackKind.TEXT; else -> null }
            val number = number(0xD7)
            if (kind == null || number == null) return Part(bytes, null, -1, false)
            val language = string(0x22B59D) ?: string(0x22B59C) ?: "eng" // the default set by the format
            // FlagDefault may be left out when it is 1. FlagLacing is only a hint and has the same size: reuse it.
            val flag = fields[0x88] ?: fields[0x9C]?.takeIf { it.end - it.start == 3L }?.also { bytes[it.start - e.start] = 0x88.toByte() }
            val isDefault = number(0x88) != 0L
            if (flag != null && fields[0x88] == null) bytes[flag.data - e.start] = 1
            return Part(
                bytes, StreamTrack(number, kind, language, string(0x536E)),
                if (flag != null && flag.end > flag.data) flag.end.toInt() - 1 - e.start else -1, isDefault,
            )
        }

        // ------------------------------------------------------------ MP4

        private fun fourCc(b: ByteArray, at: Int) = String(b, at, 4, Charsets.ISO_8859_1).also { if (at + 4 > b.size) throw IndexOutOfBoundsException() }

        private class Box(val type: String, val start: Int, val data: Int, val end: Long)

        private fun box(b: ByteArray, at: Int): Box {
            val size = uint(b, at, 4)
            val type = fourCc(b, at + 4)
            return when {
                size == 1L -> Box(type, at, at + 16, at + uint(b, at + 8, 8))
                size < 8 -> throw IllegalArgumentException("bad box size")
                else -> Box(type, at, at + 8, at + size)
            }
        }

        private fun boxes(b: ByteArray, from: Int, to: Int): List<Box> = buildList {
            var at = from
            while (at + 8 <= to) {
                val x = box(b, at)
                if (x.end < x.data || x.end > to) throw IllegalArgumentException("bad box size")
                add(x)
                at = x.end.toInt()
            }
        }

        private fun parseMp4(b: ByteArray): Result = try {
            var x = box(b, 0)
            while (x.type != "moov") {
                if (x.type == "mdat" || x.end < x.data) throw IllegalArgumentException("moov is not at the start")
                if (x.end >= b.size) throw IndexOutOfBoundsException()
                x = box(b, x.end.toInt())
            }
            if (x.end > b.size) throw IndexOutOfBoundsException()
            Result.Found(FilmHeader(x.data, boxes(b, x.data, x.end.toInt()).map { mp4Part(b, it) }))
        } catch (_: IllegalArgumentException) {
            Result.Unsupported
        }

        private fun mp4Part(b: ByteArray, x: Box): Part {
            val bytes = b.copyOfRange(x.start, x.end.toInt())
            val other = Part(bytes, null, -1, false)
            if (x.type != "trak") return other
            val children = boxes(b, x.data, x.end.toInt())
            val tkhd = children.firstOrNull { it.type == "tkhd" } ?: return other
            val media = children.firstOrNull { it.type == "mdia" }?.let { boxes(b, it.data, it.end.toInt()) } ?: return other
            val kind = when (media.firstOrNull { it.type == "hdlr" }?.let { fourCc(b, it.data + 8) }) {
                "soun" -> TrackKind.AUDIO
                "sbtl", "subt", "text" -> TrackKind.TEXT
                else -> return other
            }
            // Version 1 boxes have 64-bit dates and durations.
            val id = uint(b, tkhd.data + if (b[tkhd.data].toInt() == 1) 20 else 12, 4)
            val language = media.firstOrNull { it.type == "mdhd" }?.let {
                val packed = uint(b, it.data + if (b[it.data].toInt() == 1) 32 else 20, 2).toInt()
                listOf(10, 5, 0).map { shift -> ((packed shr shift and 0x1F) + 0x60).toChar() }.joinToString("")
            }
            val flagAt = tkhd.data + 3
            return Part(bytes, StreamTrack(id, kind, language, null), flagAt - x.start, b[flagAt].toInt() and 1 == 1)
        }
    }
}

/** Collects the beginning of a film while it is sent to the TV, until its tracks are known. */
class FilmSniffer(private val onFound: (FilmHeader) -> Unit) {
    private val head = ByteArrayOutputStream()
    private var nextTry = 16 * 1024
    private var done = false

    fun add(buffer: ByteArray, length: Int) {
        if (done) return
        head.write(buffer, 0, length)
        if (head.size() < nextTry) return
        nextTry = head.size() * 2
        tryParse()
        if (head.size() > MAX_BYTES) finish()
    }

    /** End of the answer: a short one may not have reached the next try. */
    fun end() {
        if (!done) tryParse()
        finish()
    }

    private fun tryParse() {
        when (val r = FilmHeader.parse(head.toByteArray())) {
            is FilmHeader.Result.Found -> { onFound(r.header); finish() }
            FilmHeader.Result.Unsupported -> finish()
            FilmHeader.Result.NeedMore -> Unit
        }
    }

    private fun finish() { done = true; head.reset() }

    private companion object { const val MAX_BYTES = 8 * 1024 * 1024 }
}

/**
 * Reads the audio tracks announced by an MPEG-TS stream and, if [audioPid] is given, hides the other ones from the TV.
 * The size doesn't change. Anything that isn't clear MPEG-TS goes through untouched.
 */
class TsTrackFilter(private val audioPid: Long?, private val onTracks: (List<StreamTrack>) -> Unit) {
    private var pending = ByteArray(0)
    private var synced = false
    private var unsyncedBytes = 0
    private var givenUp = false
    private var pmtPid = -1
    private var lastTracks: List<StreamTrack>? = null

    /** Returns what can be sent to the TV; the rest is kept for the next call. */
    fun process(buffer: ByteArray, length: Int): ByteArray {
        val data = pending + buffer.copyOf(length)
        if (givenUp) { pending = ByteArray(0); return data }
        var at = 0
        while (true) {
            if (!synced) {
                val last = data.size - 2 * PACKET
                val found = (at until maxOf(at, last)).firstOrNull { data[it] == SYNC && data[it + PACKET] == SYNC && data[it + 2 * PACKET] == SYNC }
                unsyncedBytes += (found ?: maxOf(at, last)) - at
                at = found ?: maxOf(at, last)
                if (found == null) {
                    if (unsyncedBytes > GIVE_UP_AFTER) { givenUp = true; at = data.size }
                    break
                }
                synced = true
            }
            if (at + PACKET > data.size) break
            if (data[at] != SYNC) { synced = false; continue }
            unsyncedBytes = 0
            packet(data, at)
            at += PACKET
        }
        pending = data.copyOfRange(at, data.size)
        return data.copyOf(at)
    }

    fun end(): ByteArray = pending.also { pending = ByteArray(0) }

    private fun u8(b: ByteArray, at: Int) = b[at].toInt() and 0xFF
    private fun u12(b: ByteArray, at: Int) = (u8(b, at) and 0x0F shl 8) or u8(b, at + 1)
    private fun u13(b: ByteArray, at: Int) = (u8(b, at) and 0x1F shl 8) or u8(b, at + 1)

    private fun packet(b: ByteArray, at: Int) {
        val pid = u13(b, at + 1)
        if (pid != 0 && pid != pmtPid) return
        val control = u8(b, at + 3)
        if (u8(b, at + 1) and 0x40 == 0 || control and 0x10 == 0 || control and 0xC0 != 0) return
        val limit = at + PACKET
        var p = at + 4
        if (control and 0x20 != 0) p += 1 + u8(b, p)
        if (p >= limit) return
        p += 1 + u8(b, p) // pointer to the start of the table
        if (p + 12 > limit) return
        val end = p + 3 + u12(b, p + 1)
        if (end > limit || end < p + 12) return // spread over several packets: leave it alone
        when {
            pid == 0 && u8(b, p) == 0x00 -> {
                for (i in p + 8..end - 8 step 4) {
                    val program = u8(b, i) shl 8 or u8(b, i + 1)
                    if (program != 0) { pmtPid = u13(b, i + 2); break }
                }
            }
            pid != 0 && u8(b, p) == 0x02 -> programMap(b, p, end)
        }
    }

    private fun programMap(b: ByteArray, start: Int, end: Int) {
        val crcAt = end - 4
        val first = start + 12 + u12(b, start + 10)
        val streams = ArrayList<Pair<IntRange, StreamTrack?>>()
        var at = first
        while (at + 5 <= crcAt) {
            val next = at + 5 + u12(b, at + 3)
            if (next > crcAt) return
            streams += (at until next) to audioTrack(b, at, next)
            at = next
        }
        val tracks = streams.mapNotNull { it.second }
        if (tracks != lastTracks) { lastTracks = tracks; onTracks(tracks) }
        if (audioPid == null || tracks.size < 2 || tracks.none { it.id == audioPid }) return

        val kept = streams.filter { (_, track) -> track == null || track.id == audioPid }.map { (range, _) -> b.copyOfRange(range.first, range.last + 1) }
        var out = first
        for (s in kept) { s.copyInto(b, out); out += s.size }
        val length = out + 4 - (start + 3)
        b[start + 1] = ((u8(b, start + 1) and 0xF0) or (length shr 8)).toByte()
        b[start + 2] = length.toByte()
        val crc = crc32(b, start, out)
        for (i in 0..3) b[out + i] = (crc ushr (24 - 8 * i)).toByte()
        b.fill(0xFF.toByte(), out + 4, end)
    }

    private fun audioTrack(b: ByteArray, at: Int, end: Int): StreamTrack? {
        var audio = u8(b, at) in AUDIO_TYPES
        val isPrivate = u8(b, at) == 0x06
        var language: String? = null
        var name: String? = null
        var d = at + 5
        while (d + 2 <= end) {
            val next = d + 2 + u8(b, d + 1)
            if (next > end) break
            when (u8(b, d)) {
                0x0A -> if (next - d >= 6) {
                    language = String(b, d + 2, 3, Charsets.ISO_8859_1).trim('\u0000', ' ').ifEmpty { null }
                    if (u8(b, d + 5) == 3) name = "Audiodescription"
                }
                0x6A, 0x7A, 0x7B, 0x7C -> if (isPrivate) audio = true // AC-3, E-AC-3, DTS, AAC the DVB way
            }
            d = next
        }
        return if (audio) StreamTrack(u13(b, at + 1).toLong(), TrackKind.AUDIO, language, name) else null
    }

    companion object {
        private const val PACKET = 188
        private const val SYNC: Byte = 0x47
        private const val GIVE_UP_AFTER = 64 * 1024
        private val AUDIO_TYPES = setOf(0x03, 0x04, 0x0F, 0x11, 0x81, 0x87)

        fun crc32(b: ByteArray, from: Int, to: Int): Int {
            var crc = -1
            for (i in from until to) {
                crc = crc xor (b[i].toInt() shl 24)
                repeat(8) { crc = if (crc < 0) (crc shl 1) xor 0x04C11DB7 else crc shl 1 }
            }
            return crc
        }
    }
}
