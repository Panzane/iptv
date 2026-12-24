package com.panzane.iptv

import com.panzane.iptv.cast.StreamRelay
import okhttp3.OkHttpClient
import okhttp3.Request
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.concurrent.thread

class StreamRelayTest {
    private val content = ByteArray(300_000) { (it % 251).toByte() }
    private val seen = CopyOnWriteArrayList<String>()
    private val http = OkHttpClient()
    private val relay = StreamRelay(http)

    /** Like the real provider: HEAD is refused with a 502, GET works. */
    private val provider = ServerSocket(0, 16, InetAddress.getByName("127.0.0.1")).also { server ->
        thread(isDaemon = true) {
            while (true) {
                val socket = try { server.accept() } catch (_: IOException) { break }
                thread(isDaemon = true) {
                    runCatching {
                        socket.use {
                            val lines = it.getInputStream().bufferedReader().lineSequence().takeWhile { l -> l.isNotEmpty() }.toList()
                            seen += lines.first()
                            val range = lines.firstOrNull { l -> l.startsWith("Range:", true) }?.substringAfter("bytes=")
                            val out = it.getOutputStream()
                            if (lines.first().startsWith("HEAD")) {
                                out.write("HTTP/1.1 502 Bad Gateway\r\nConnection: close\r\n\r\n".toByteArray())
                            } else if (lines.first().contains("/live/")) {
                                out.write("HTTP/1.1 302 Found\r\nLocation: /hls/list.m3u8\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray())
                            } else if (lines.first().contains("list.m3u8")) {
                                out.write(("HTTP/1.1 200 OK\r\nContent-Type: application/x-mpegURL\r\nConnection: close\r\n\r\n" +
                                    "#EXTM3U\n#EXT-X-KEY:METHOD=AES-128,URI=\"/k.key\"\n#EXTINF:9.6,\nseg1.ts\n").toByteArray())
                            } else if (range != null) {
                                val from = range.substringBefore('-').toInt()
                                val to = range.substringAfter('-').toIntOrNull() ?: content.lastIndex
                                out.write(("HTTP/1.1 206 Partial Content\r\nContent-Length: ${to - from + 1}\r\n" +
                                    "Content-Range: bytes $from-$to/${content.size}\r\nConnection: close\r\n\r\n").toByteArray())
                                out.write(content, from, to - from + 1)
                            } else {
                                out.write("HTTP/1.1 200 OK\r\nConnection: close\r\n\r\n".toByteArray())
                                out.write(content)
                            }
                            out.flush()
                        }
                    }
                }
            }
        }
    }

    private fun start(live: Boolean) = relay.start(
        StreamRelay.Source("http://127.0.0.1:${provider.localPort}/u/p/2", if (live) "video/mpeg" else "video/mp4", live, "test", null),
        "127.0.0.1",
    )

    @After
    fun close() { relay.stop(); provider.close() }

    @Test
    fun liveHeadIsAnsweredWithoutTheProvider() {
        val url = start(live = true)
        http.newCall(Request.Builder().url(url).head().build()).execute().use {
            assertEquals(200, it.code)
            assertEquals("video/mpeg", it.header("Content-Type"))
        }
        assertEquals(emptyList<String>(), seen.toList())
    }

    @Test
    fun liveGetIsStreamed() {
        http.newCall(Request.Builder().url(start(live = true)).header("Range", "bytes=0-").build()).execute().use {
            assertEquals(200, it.code)
            assertArrayEquals(content, it.body!!.bytes())
        }
    }

    @Test
    fun filmHasItsSizeAndCanBeSeeked() {
        val url = start(live = false)
        http.newCall(Request.Builder().url(url).head().build()).execute().use {
            assertEquals(200, it.code)
            assertEquals("${content.size}", it.header("Content-Length"))
        }
        http.newCall(Request.Builder().url(url).header("Range", "bytes=1000-1999").build()).execute().use {
            assertEquals(206, it.code)
            assertEquals("bytes 1000-1999/${content.size}", it.header("Content-Range"))
            assertArrayEquals(content.copyOfRange(1000, 2000), it.body!!.bytes())
        }
    }

    @Test
    fun hlsPlaylistAndSegmentsGoThroughTheRelay() {
        val base = "http://127.0.0.1:${provider.localPort}"
        val url = relay.start(
            StreamRelay.Source("$base/live/u/p/2.m3u8", "application/x-mpegURL", true, "test", null), "127.0.0.1",
        )
        val playlist = http.newCall(Request.Builder().url(url).build()).execute().use {
            assertEquals("application/x-mpegURL", it.header("Content-Type"))
            assertEquals("*", it.header("Access-Control-Allow-Origin"))
            it.body!!.string()
        }
        val lines = playlist.lines()
        assertEquals("#EXTM3U", lines[0])
        assertEquals("#EXT-X-KEY:METHOD=AES-128,URI=\"r0.key\"", lines[1])
        assertEquals("r1.ts", lines[3])
        http.newCall(Request.Builder().url(url.substringBeforeLast('/') + "/r1.ts").build()).execute().use {
            assertEquals("video/mp2t", it.header("Content-Type"))
            assertArrayEquals(content, it.body!!.bytes())
        }
        assertEquals("GET /hls/seg1.ts HTTP/1.1", seen.last())
    }

    @Test
    fun unknownPathIsRefusedAndStopClosesTheServer() {
        val url = start(live = true)
        http.newCall(Request.Builder().url(url.substringBeforeLast('/') + "/other").build()).execute().use { assertEquals(404, it.code) }
        relay.stop()
        assertThrows(IOException::class.java) { http.newCall(Request.Builder().url(url).build()).execute().close() }
    }
}
