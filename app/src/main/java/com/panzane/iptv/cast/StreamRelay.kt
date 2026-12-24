package com.panzane.iptv.cast

import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.BufferedInputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlin.concurrent.thread

/**
 * Tiny HTTP server that hands the provider's stream over to a DLNA TV or a Chromecast.
 *
 * TVs check a URL with a HEAD request before accepting it, and many IPTV servers answer HEAD with an error
 * (the TV then reports "Resource not found"). Here HEAD is answered by us and only GET reaches the provider.
 * Google Cast receivers also fail on some providers' HLS that plays fine through here: playlists are rewritten so
 * that everything they point to goes through the relay too.
 */
class StreamRelay(private val http: OkHttpClient) {

    data class Source(
        val url: String, val mime: String, val isLive: Boolean, val userAgent: String, val referrer: String?,
    ) {
        val isHls: Boolean get() = "mpegurl" in mime.lowercase()
    }

    private class Session(
        val source: Source, val server: ServerSocket, val prefix: String, val rootName: String,
        val choice: TrackChoice, @Volatile var header: FilmHeader?, val onTracks: (FoundTracks) -> Unit,
    ) {
        /** Beginning of the film with the chosen tracks put forward. */
        val patch: ByteArray? = header?.takeIf { choice != TrackChoice() }?.patched(choice)
        val patchOffset = header?.offset ?: 0
        private val names = HashMap<String, String>()
        /** Name served under [prefix] -> provider URL. Bounded: a live playlist brings new segments forever. */
        private val urls = object : LinkedHashMap<String, String>() {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String>): Boolean {
                if (size <= 20_000) return false
                names.remove(eldest.value)
                return true
            }
        }
        private var counter = 0

        @Synchronized fun urlOf(name: String): String? = if (name == rootName) source.url else urls[name]

        @Synchronized fun nameOf(url: String): String = names.getOrPut(url) {
            val ext = url.substringBefore('?').substringAfterLast('/').substringAfterLast('.', "")
            val name = "r${counter++}" + if (ext.matches(Regex("\\w{1,5}"))) ".$ext" else ""
            urls[name] = url
            name
        }

        val calls: MutableSet<Call> = ConcurrentHashMap.newKeySet()
        val sockets: MutableSet<Socket> = ConcurrentHashMap.newKeySet()
    }

    private var session: Session? = null

    /**
     * Serve [source] instead of any previous one. Returns the URL to give to the TV at [tvHost]. Blocking.
     * [onTracks] is called from another thread when the tracks of the stream are known. Choosing among them ([choice])
     * takes a new start, with the [header] found the first time if it is a film.
     */
    @Synchronized
    fun start(
        source: Source, tvHost: String?, choice: TrackChoice = TrackChoice(), header: FilmHeader? = null,
        onTracks: (FoundTracks) -> Unit = {},
    ): String {
        stop()
        // The address of this phone as seen from the TV's network.
        val local = localAddress(tvHost)
        val server = ServerSocket(0, 16, local)
        // The random path keeps other devices of the network from using the subscription.
        val s = Session(source, server, "/${UUID.randomUUID()}/", "stream.${extension(source.mime)}", choice, header, onTracks)
        session = s
        thread(name = "relay-accept", isDaemon = true) { acceptLoop(s) }
        CastLog.d("relay started on ${local.hostAddress}:${server.localPort} for ${CastLog.redact(source.url)}")
        return "http://${local.hostAddress}:${server.localPort}${s.prefix}${s.rootName}"
    }

    private fun localAddress(tvHost: String?): InetAddress {
        val routed = tvHost?.let { host ->
            runCatching { DatagramSocket().use { it.connect(InetAddress.getByName(host), 9); it.localAddress } }.getOrNull()
        }
        fun usable(a: InetAddress?) = a is Inet4Address && (a.isSiteLocalAddress || a.isLoopbackAddress)
        if (routed != null && usable(routed)) return routed
        // Without Wi-Fi the route goes through the mobile network, where the TV can't reach us.
        return NetworkInterface.getNetworkInterfaces().asSequence()
            .filter { it.isUp && it.name.startsWith("wlan") }
            .flatMap { it.inetAddresses.asSequence() }
            .firstOrNull { usable(it) }
            ?: throw IOException("Le téléphone n'est pas sur le même Wi-Fi que la TV")
    }

    @Synchronized
    fun stop() {
        val s = session ?: return
        session = null
        runCatching { s.server.close() }
        s.calls.forEach { it.cancel() }
        s.sockets.forEach { runCatching { it.close() } }
        CastLog.d("relay stopped")
    }

    private fun acceptLoop(s: Session) {
        while (true) {
            val socket = try { s.server.accept() } catch (_: IOException) { return }
            s.sockets += socket
            thread(name = "relay-client", isDaemon = true) {
                try {
                    socket.use { serve(s, it) }
                } catch (e: IOException) {
                    CastLog.d("relay: connection ended: ${CastLog.redactAll(e.toString())}")
                } finally {
                    s.sockets -= socket
                }
            }
            if (s.server.isClosed) runCatching { socket.close() }
        }
    }

    private fun serve(s: Session, socket: Socket) {
        socket.soTimeout = 10_000
        val input = BufferedInputStream(socket.getInputStream())
        val out = socket.getOutputStream()
        val requestLine = (readLine(input) ?: return).split(' ')
        val headers = HashMap<String, String>()
        while (true) {
            val line = readLine(input) ?: return
            if (line.isEmpty()) break
            if (headers.size >= 100) return
            headers[line.substringBefore(':').trim().lowercase()] = line.substringAfter(':', "").trim()
        }
        val method = requestLine[0]
        val target = requestLine.getOrNull(1).orEmpty()
        val name = target.removePrefix(s.prefix)
        val url = if (target.startsWith(s.prefix)) s.urlOf(name) else null
        if (url == null) return respond(out, 404, "Not Found")
        val isRoot = name == s.rootName
        val range = headers["range"]
        CastLog.d("relay <- $method $name range=$range userAgent=${headers["user-agent"]}")
        when {
            method == "OPTIONS" -> respond(out, 204, "No Content", CORS)
            method != "HEAD" && method != "GET" -> respond(out, 405, "Method Not Allowed")
            isRoot && (s.source.isLive || s.source.isHls) && method == "HEAD" -> respond(out, 200, "OK", mediaHeaders(s.source))
            s.source.isLive && !s.source.isHls -> {
                // Providers limit simultaneous connections: a new request replaces the previous one.
                s.calls.forEach { it.cancel() }
                forward(s, url, out, range = null, headOnly = false)
            }
            // The size of a film is only known by the provider: ask for its first byte.
            method == "HEAD" -> forward(s, url, out, range = "bytes=0-0", headOnly = true)
            else -> forward(s, url, out, range.takeUnless { isRoot && s.source.isHls }, headOnly = false)
        }
    }

    private fun forward(s: Session, url: String, out: OutputStream, range: String?, headOnly: Boolean) {
        val source = s.source
        val request = Request.Builder().url(url)
            .header("User-Agent", source.userAgent)
            .header("Accept-Encoding", "identity")
            .apply {
                source.referrer?.let { header("Referer", it) }
                range?.let { header("Range", it) }
            }
            .build()
        val call = http.newCall(request)
        s.calls += call
        try {
            if (s.server.isClosed) return
            val response = try {
                call.execute()
            } catch (e: IOException) {
                CastLog.w("relay: provider unreachable: ${CastLog.redactAll(e.toString())}")
                return respond(out, 502, "Bad Gateway")
            }
            response.use { reply(it, s, out, headOnly) }
        } finally {
            s.calls -= call
        }
    }

    private fun reply(resp: Response, s: Session, out: OutputStream, headOnly: Boolean) {
        val source = s.source
        CastLog.d("relay: provider answered HTTP ${resp.code} type=${resp.header("Content-Type")} length=${resp.header("Content-Length")}")
        if (!resp.isSuccessful) {
            return if (resp.code == 416) respond(out, 416, "Range Not Satisfiable") else respond(out, 502, "Bad Gateway")
        }
        val type = resp.header("Content-Type").orEmpty()
        if (source.isHls && !headOnly && ("mpegurl" in type.lowercase() || resp.request.url.encodedPath.endsWith(".m3u8"))) {
            // Relative addresses are relative to where the provider redirected us, not to the original URL.
            val base = resp.request.url
            val playlist = rewritePlaylist(resp.body?.string().orEmpty()) { uri -> base.resolve(uri)?.let { s.nameOf(it.toString()) } ?: uri }
                .toByteArray()
            respond(out, 200, "OK", mediaHeaders(source) + ("Content-Length" to "${playlist.size}"))
            out.write(playlist)
            return out.flush()
        }
        val headers = mediaHeaders(source).toMutableMap()
        if (source.isHls) headers["Content-Type"] = type.ifEmpty { "video/mp2t" } // a segment, not the playlist
        if (headOnly) {
            val total = if (resp.code == 206) resp.header("Content-Range")?.substringAfterLast('/') else resp.header("Content-Length")
            total?.toLongOrNull()?.let { headers["Content-Length"] = "$it" }
            return respond(out, 200, "OK", headers)
        }
        if (!source.isLive || source.isHls) {
            resp.header("Content-Length")?.let { headers["Content-Length"] = it }
            resp.header("Content-Range")?.let { headers["Content-Range"] = it }
        }
        if (resp.code == 206) respond(out, 206, "Partial Content", headers) else respond(out, 200, "OK", headers)

        val body = resp.body ?: return
        val buffer = ByteArray(64 * 1024)
        val start = if (resp.code == 206) {
            resp.header("Content-Range")?.substringAfter("bytes ")?.substringBefore('-')?.trim()?.toLongOrNull()
        } else 0L
        val isTs = source.isLive || source.isHls || source.mime in TS_MIMES
        val ts = if (isTs) TsTrackFilter(s.choice.audio) { tracks ->
            if (tracks.isNotEmpty()) s.onTracks(FoundTracks(tracks, tracks.first().id, null))
        } else null
        val sniffer = if (!isTs && start == 0L && s.header == null) FilmSniffer { s.header = it; s.onTracks(it.found) } else null
        var sent = 0L
        val started = System.nanoTime()
        try {
            val stream = body.byteStream()
            while (true) {
                val n = stream.read(buffer)
                if (n < 0) break
                if (ts != null) {
                    out.write(ts.process(buffer, n))
                } else {
                    sniffer?.add(buffer, n)
                    if (start != null) s.patch?.let { overlay(buffer, n, start + sent, it, s.patchOffset) }
                    out.write(buffer, 0, n)
                }
                sent += n
            }
            ts?.let { out.write(it.end()) }
            sniffer?.end()
            out.flush()
        } finally {
            CastLog.d("relay: sent ${sent / 1024} KiB in ${(System.nanoTime() - started) / 1_000_000_000} s")
        }
    }

    private fun mediaHeaders(source: Source): Map<String, String> = linkedMapOf(
        "Content-Type" to source.mime,
        "Accept-Ranges" to if (source.isLive) "none" else "bytes",
        "transferMode.dlna.org" to "Streaming",
        "contentFeatures.dlna.org" to dlnaFeatures(source.isLive),
    ) + CORS

    private fun respond(out: OutputStream, code: Int, reason: String, headers: Map<String, String> = emptyMap()) {
        val head = buildString {
            append("HTTP/1.1 $code $reason\r\n")
            for ((k, v) in headers) append("$k: $v\r\n")
            if (code >= 400) append("Content-Length: 0\r\n")
            append("Connection: close\r\n\r\n")
        }
        out.write(head.toByteArray(Charsets.ISO_8859_1))
        out.flush()
    }

    private fun readLine(input: InputStream): String? {
        val sb = StringBuilder()
        while (true) {
            val c = input.read()
            if (c < 0) return null
            if (c == '\n'.code) return sb.toString().trimEnd('\r')
            if (sb.length >= 8192) return null
            sb.append(c.toChar())
        }
    }

    companion object {
        /** Chromecast receivers are web pages: without these headers they can't read the stream. */
        private val CORS = mapOf(
            "Access-Control-Allow-Origin" to "*",
            "Access-Control-Allow-Methods" to "GET, HEAD, OPTIONS",
            "Access-Control-Allow-Headers" to "Range, Content-Type, Accept-Encoding",
            "Access-Control-Expose-Headers" to "Content-Length, Content-Range",
        )
        private val uriAttribute = Regex("URI=\"([^\"]+)\"")

        /** Replace every address of an HLS playlist: segments, variants, keys, alternative tracks. */
        fun rewritePlaylist(text: String, rename: (String) -> String): String = text.lineSequence().joinToString("\n") { raw ->
            val line = raw.trim()
            when {
                line.isEmpty() -> line
                line.startsWith("#") -> uriAttribute.replace(line) { "URI=\"${rename(it.groupValues[1])}\"" }
                else -> rename(line)
            }
        }

        private val TS_MIMES = setOf("video/mp2t", "video/mpeg")

        /** [buffer] holds [length] bytes found at [position] in a file: replace those covered by [patch]. */
        fun overlay(buffer: ByteArray, length: Int, position: Long, patch: ByteArray, patchOffset: Int) {
            val from = maxOf(position, patchOffset.toLong())
            val to = minOf(position + length, patchOffset.toLong() + patch.size)
            if (from < to) patch.copyInto(buffer, (from - position).toInt(), (from - patchOffset).toInt(), (to - patchOffset).toInt())
        }

        /** DLNA capabilities: OP=01 means the TV may seek with byte ranges. */
        fun dlnaFeatures(isLive: Boolean) =
            "DLNA.ORG_OP=${if (isLive) "00" else "01"};DLNA.ORG_CI=0;DLNA.ORG_FLAGS=01700000000000000000000000000000"

        private fun extension(mime: String) = when (mime) {
            "application/x-mpegURL", "application/vnd.apple.mpegurl" -> "m3u8"
            "video/mpeg", "video/mp2t" -> "ts"
            "video/x-matroska" -> "mkv"
            "video/webm" -> "webm"
            "video/x-msvideo" -> "avi"
            "video/quicktime" -> "mov"
            else -> "mp4"
        }
    }
}
