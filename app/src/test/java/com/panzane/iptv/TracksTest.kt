package com.panzane.iptv

import com.panzane.iptv.cast.FilmHeader
import com.panzane.iptv.cast.FilmSniffer
import com.panzane.iptv.cast.FoundTracks
import com.panzane.iptv.cast.StreamRelay
import com.panzane.iptv.cast.StreamTrack
import com.panzane.iptv.cast.TrackChoice
import com.panzane.iptv.cast.TrackKind
import com.panzane.iptv.cast.TsTrackFilter
import com.panzane.iptv.ui.trackLabel
import okhttp3.OkHttpClient
import okhttp3.Request
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

class TracksTest {
    private fun hex(s: String) = s.replace(" ", "").chunked(2).map { it.toInt(16).toByte() }.toByteArray()
    private fun int(v: Int) = ByteArray(4) { (v ushr (24 - 8 * it)).toByte() }

    // ---------------------------------------------------------------- MKV

    private fun el(id: String, data: ByteArray) = hex(id) + (0x4000 or data.size).let { byteArrayOf((it shr 8).toByte(), it.toByte()) } + data
    private fun small(id: String, value: Int) = hex(id) + byteArrayOf(0x81.toByte(), value.toByte())
    private fun track(number: Int, type: Int, lang: String, flag: ByteArray, name: String = "") = el(
        "AE", small("D7", number) + small("83", type) + flag + el("22B59C", lang.toByteArray()) + el("536E", name.toByteArray()),
    )

    private val mkv = run {
        val tracks = hex("BF84 01020304") + track(1, 1, "und", ByteArray(0)) +
            track(2, 2, "fre", small("88", 1), "VFF") + track(3, 2, "eng", small("88", 0), "a longer name") +
            track(4, 0x11, "fre", small("9C", 0)) + track(5, 0x11, "eng", small("88", 0))
        el("1A45DFA3", ByteArray(20)) + hex("18538067 01FFFFFFFFFFFFFF") + el("EC", ByteArray(500)) +
            el("1654AE6B", tracks) + el("1F43B675", ByteArray(3000) { it.toByte() })
    }

    private fun parse(b: ByteArray) = (FilmHeader.parse(b) as FilmHeader.Result.Found).header
    private fun apply(file: ByteArray, choice: TrackChoice): ByteArray {
        val h = parse(file)
        return file.copyOf().also { StreamRelay.overlay(it, it.size, 0, h.patched(choice), h.offset) }
    }

    @Test
    fun mkvTracksAreListed() {
        val found = parse(mkv).found
        assertEquals(listOf(2L, 3L, 4L, 5L), found.tracks.map { it.id })
        assertEquals("VFF", found.tracks[0].name)
        assertEquals(2L, found.defaultAudio)
        assertEquals(4L, found.defaultText) // no flag means default
        for (n in 0 until 500) assertSame(FilmHeader.Result.NeedMore, FilmHeader.parse(mkv.copyOf(n)))
    }

    @Test
    fun mkvChosenTracksComeFirstAndNothingElseMoves() {
        val out = apply(mkv, TrackChoice(audio = 3, text = 5))
        assertEquals(mkv.size, out.size)
        val found = parse(out).found
        assertEquals(listOf(3L, 2L, 5L, 4L), found.tracks.map { it.id })
        assertEquals(3L, found.defaultAudio)
        assertEquals(5L, found.defaultText)
        assertArrayEquals(mkv.copyOfRange(mkv.size - 3000, mkv.size), out.copyOfRange(out.size - 3000, out.size))
        assertEquals(null, parse(apply(mkv, TrackChoice(text = TrackChoice.NO_TEXT))).found.defaultText)
    }

    @Test
    fun overlayWorksWhateverTheRangeRequested() {
        val expected = apply(mkv, TrackChoice(audio = 3))
        val h = parse(mkv)
        val patch = h.patched(TrackChoice(audio = 3))
        for (size in listOf(1, 7, 100, 1000)) for (first in listOf(0, 3, 555, 700)) {
            val out = mkv.copyOfRange(first, mkv.size).toList().chunked(size).flatMapIndexed { i, c ->
                c.toByteArray().also { StreamRelay.overlay(it, it.size, first + i.toLong() * size, patch, h.offset) }.toList()
            }
            assertArrayEquals(expected.copyOfRange(first, expected.size), out.toByteArray())
        }
    }

    @Test
    fun snifferFindsTheHeaderInAShortAnswer() {
        var header: FilmHeader? = null
        val sniffer = FilmSniffer { header = it }
        sniffer.add(mkv, mkv.size)
        sniffer.end()
        assertEquals(4, header!!.found.tracks.size)
    }

    @Test
    fun filmGoesThroughTheRelayWithTheChosenTracks() {
        val provider = ServerSocket(0, 16, InetAddress.getByName("127.0.0.1"))
        thread(isDaemon = true) {
            while (true) {
                val socket = try { provider.accept() } catch (_: IOException) { break }
                socket.use {
                    val lines = it.getInputStream().bufferedReader().lineSequence().takeWhile { l -> l.isNotEmpty() }.toList()
                    val from = lines.firstOrNull { l -> l.startsWith("Range:", true) }?.substringAfter("bytes=")?.substringBefore('-')?.toInt()
                    val status = if (from == null) "200 OK" else "206 Partial Content\r\nContent-Range: bytes $from-${mkv.size - 1}/${mkv.size}"
                    it.getOutputStream().write("HTTP/1.1 $status\r\nConnection: close\r\n\r\n".toByteArray() + mkv.drop(from ?: 0))
                }
            }
        }
        val relay = StreamRelay(OkHttpClient())
        val source = StreamRelay.Source("http://127.0.0.1:${provider.localPort}/movie/u/p/1.mkv", "video/x-matroska", false, "test", null)
        fun get(url: String, range: String?) = OkHttpClient().newCall(
            Request.Builder().url(url).apply { range?.let { header("Range", it) } }.build(),
        ).execute().use { it.body!!.bytes() }
        try {
            val found = LinkedBlockingQueue<FoundTracks>()
            assertArrayEquals(mkv, get(relay.start(source, "127.0.0.1") { found += it }, "bytes=0-"))
            val header = found.poll(5, TimeUnit.SECONDS)!!.header
            val choice = TrackChoice(audio = 3)
            val expected = apply(mkv, choice)
            val url = relay.start(source, "127.0.0.1", choice, header)
            assertArrayEquals(expected, get(url, null))
            assertArrayEquals(expected.copyOfRange(560, expected.size), get(url, "bytes=560-"))
        } finally {
            relay.stop()
            provider.close()
        }
    }

    // ---------------------------------------------------------------- MP4

    private fun box(type: String, data: ByteArray) = int(data.size + 8) + type.toByteArray() + data
    private fun trak(id: Int, handler: String, lang: String, enabled: Int): ByteArray {
        val packed = lang.fold(0) { acc, c -> (acc shl 5) or (c.code - 0x60) }
        return box("trak", box("tkhd", int(enabled) + ByteArray(8) + int(id) + ByteArray(68)) + box(
            "mdia", box("mdhd", ByteArray(20) + byteArrayOf((packed shr 8).toByte(), packed.toByte(), 0, 0)) +
                box("hdlr", ByteArray(8) + handler.toByteArray() + ByteArray(13)),
        ))
    }

    @Test
    fun mp4AudioIsChosen() {
        val moov = box("moov", box("mvhd", ByteArray(100)) + trak(1, "vide", "und", 3) + trak(2, "soun", "fra", 3) + trak(3, "soun", "eng", 2))
        val mdat = box("mdat", ByteArray(500))
        val mp4 = box("ftyp", ByteArray(16)) + moov + mdat
        assertEquals(StreamTrack(2, TrackKind.AUDIO, "fra", null), parse(mp4).found.tracks.first())
        val found = parse(apply(mp4, TrackChoice(audio = 3))).found
        assertEquals(listOf(3L, 2L), found.tracks.map { it.id })
        assertEquals(3L, found.defaultAudio)
        assertSame(FilmHeader.Result.Unsupported, FilmHeader.parse(box("ftyp", ByteArray(16)) + mdat + moov))
    }

    // ---------------------------------------------------------------- MPEG-TS

    private fun section(tableId: Int, body: ByteArray): ByteArray {
        val length = body.size + 4
        val s = byteArrayOf(tableId.toByte(), (0xB0 or (length shr 8)).toByte(), length.toByte()) + body
        return s + int(TsTrackFilter.crc32(s, 0, s.size))
    }
    private fun packet(pid: Int, payload: ByteArray) =
        byteArrayOf(0x47, (0x40 or (pid shr 8)).toByte(), pid.toByte(), 0x10) + payload + ByteArray(184 - payload.size) { -1 }
    private fun stream(type: Int, pid: Int, lang: String?): ByteArray {
        val d = lang?.let { hex("0A04") + it.toByteArray() + byteArrayOf(0) } ?: ByteArray(0)
        return byteArrayOf(type.toByte(), (0xE0 or (pid shr 8)).toByte(), pid.toByte(), 0xF0.toByte(), d.size.toByte()) + d
    }
    private fun pmt(vararg streams: ByteArray) =
        packet(0x100, byteArrayOf(0) + section(2, hex("0001 C1 00 00 E101 F000") + streams.fold(ByteArray(0)) { a, b -> a + b }))

    private val video = stream(0x1B, 0x101, null)
    private val french = stream(0x0F, 0x102, "fra")
    private val english = stream(0x03, 0x103, "eng")
    private val pat = packet(0, byteArrayOf(0) + section(0, hex("0001 C1 00 00 0001 E100")))
    private val media = (0 until 20).fold(ByteArray(0)) { a, i -> a + packet(0x101 + i % 3, ByteArray(184) { i.toByte() }) }

    private fun filter(data: ByteArray, pid: Long?, chunk: Int, seen: MutableList<List<StreamTrack>> = ArrayList()): ByteArray {
        val f = TsTrackFilter(pid) { seen += it }
        return data.toList().chunked(chunk).fold(ByteArray(0)) { a, c -> a + f.process(c.toByteArray(), c.size) } + f.end()
    }

    @Test
    fun crcMatchesTheMpegReference() =
        assertEquals(0x0376E6E7, TsTrackFilter.crc32("123456789".toByteArray(), 0, 9))

    @Test
    fun tsKeepsOnlyTheChosenAudio() {
        val junk = hex("4701020304") // a live stream may start in the middle of a packet
        val input = junk + pat + pmt(video, french, english) + media + pmt(video, french, english)
        val expected = junk + pat + pmt(video, english) + media + pmt(video, english)
        for (chunk in listOf(1, 100, 188, 1000, 100_000)) {
            val seen = ArrayList<List<StreamTrack>>()
            assertArrayEquals(expected, filter(input, 0x103, chunk, seen))
            assertEquals(listOf(listOf("fra", "eng")), seen.map { t -> t.map { it.language } })
            assertArrayEquals(input, filter(input, null, chunk))
            assertArrayEquals(input, filter(input, 0x999, chunk)) // unknown track: don't cut the sound
        }
    }

    @Test
    fun otherDataIsUntouched() {
        val data = ByteArray(200_000) { (it * 31 % 251).toByte() }
        assertArrayEquals(data, filter(data, 0x103, 65_536))
        assertArrayEquals(ByteArray(50), filter(ByteArray(50), 0x103, 10))
    }

    @Test
    fun labels() {
        assertEquals("Français — VFF", trackLabel(StreamTrack(1, TrackKind.AUDIO, "fre", "VFF"), 0))
        assertEquals("Piste 2", trackLabel(StreamTrack(1, TrackKind.AUDIO, "und", null), 1))
        assertTrue(trackLabel(StreamTrack(1, TrackKind.TEXT, "eng", "Anglais"), 0) == "Anglais")
    }
}
