package com.panzane.iptv.cast

import android.content.Context
import android.net.wifi.WifiManager
import android.util.Xml
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.xmlpull.v1.XmlPullParser
import java.io.IOException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.SocketTimeoutException
import java.net.URL

/** A UPnP/DLNA MediaRenderer found on the local network (most Samsung, LG, Sony, Philips... TVs). */
data class DlnaDevice(
    val location: String,
    val name: String,
    val avTransportUrl: String,
    val avTransportType: String,
    val renderingControlUrl: String?,
    val renderingControlType: String?,
)

/** SSDP discovery of DLNA media renderers. */
class DlnaDiscovery(private val context: Context, private val http: OkHttpClient) {

    /** Emits each renderer as soon as its description has been fetched, until cancelled. */
    fun discover(): Flow<DlnaDevice> = callbackFlow {
        val wifi = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
        val lock = wifi.createMulticastLock("iptv-ssdp").apply { setReferenceCounted(false); acquire() }
        val socket = DatagramSocket().apply { soTimeout = 1000; broadcast = true }
        val seen = HashSet<String>()

        val job = launch(Dispatchers.IO) {
            val group = InetAddress.getByName("239.255.255.250")
            val targets = listOf(
                "urn:schemas-upnp-org:device:MediaRenderer:1",
                "urn:schemas-upnp-org:service:AVTransport:1",
            )
            var round = 0
            while (isActive) {
                // Re-send the search every few seconds: UDP is lossy and TVs wake up slowly.
                if (round % 5 == 0) {
                    for (st in targets) {
                        val msg = "M-SEARCH * HTTP/1.1\r\nHOST: 239.255.255.250:1900\r\n" +
                            "MAN: \"ssdp:discover\"\r\nMX: 2\r\nST: $st\r\n\r\n"
                        val bytes = msg.toByteArray()
                        runCatching { socket.send(DatagramPacket(bytes, bytes.size, group, 1900)) }
                            .onFailure { CastLog.w("SSDP search could not be sent: $it") }
                    }
                }
                round++
                val buf = ByteArray(4096)
                val packet = DatagramPacket(buf, buf.size)
                try {
                    socket.receive(packet)
                } catch (_: SocketTimeoutException) {
                    continue
                } catch (_: IOException) {
                    break
                }
                val response = String(packet.data, 0, packet.length)
                val location = response.lineSequence()
                    .firstOrNull { it.startsWith("LOCATION:", ignoreCase = true) }
                    ?.substringAfter(':')?.trim() ?: continue
                if (!seen.add(location)) continue
                launch {
                    runCatching { describe(location) }
                        .onFailure { CastLog.w("DLNA description unreadable: $location: $it") }
                        .getOrNull()?.let { trySend(it) }
                }
            }
        }
        awaitClose {
            job.cancel()
            socket.close()
            runCatching { lock.release() }
        }
    }.flowOn(Dispatchers.IO)

    /** Fetch and parse the device description; null if it isn't a media renderer. */
    private fun describe(location: String): DlnaDevice? {
        val xml = http.newCall(Request.Builder().url(location).build()).execute().use { it.body?.string() } ?: return null
        val parser = Xml.newPullParser().apply {
            setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
            setInput(xml.reader())
        }
        var friendlyName: String? = null
        var urlBase: String? = null
        var serviceType: String? = null
        var controlUrl: String? = null
        var avt: Pair<String, String>? = null
        var rc: Pair<String, String>? = null

        var event = parser.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            if (event == XmlPullParser.START_TAG) {
                when (parser.name.substringAfter(':')) {
                    "friendlyName" -> if (friendlyName == null) friendlyName = parser.nextText().trim()
                    "URLBase" -> urlBase = parser.nextText().trim()
                    "service" -> { serviceType = null; controlUrl = null }
                    "serviceType" -> serviceType = parser.nextText().trim()
                    "controlURL" -> controlUrl = parser.nextText().trim()
                }
            } else if (event == XmlPullParser.END_TAG && parser.name.substringAfter(':') == "service") {
                val st = serviceType
                val cu = controlUrl
                if (st != null && cu != null) {
                    if ("AVTransport" in st && avt == null) avt = st to cu
                    if ("RenderingControl" in st && rc == null) rc = st to cu
                }
            }
            event = parser.next()
        }
        val transport = avt ?: return null
        val base = URL(urlBase?.takeIf { it.isNotBlank() } ?: location)
        return DlnaDevice(
            location = location,
            name = friendlyName ?: base.host,
            avTransportUrl = URL(base, transport.second).toString(),
            avTransportType = transport.first,
            renderingControlUrl = rc?.let { URL(base, it.second).toString() },
            renderingControlType = rc?.first,
        )
    }
}

/** Minimal AVTransport/RenderingControl SOAP client. */
class DlnaController(private val http: OkHttpClient) {

    data class Position(val positionMs: Long, val durationMs: Long)

    suspend fun load(device: DlnaDevice, url: String, title: String, mime: String, startMs: Long, features: String = "*") {
        runCatching { stop(device) } // some TVs refuse SetAVTransportURI while playing
        val didl = buildString {
            append("<DIDL-Lite xmlns=\"urn:schemas-upnp-org:metadata-1-0/DIDL-Lite/\" ")
            append("xmlns:dc=\"http://purl.org/dc/elements/1.1/\" ")
            append("xmlns:upnp=\"urn:schemas-upnp-org:metadata-1-0/upnp/\">")
            append("<item id=\"0\" parentID=\"-1\" restricted=\"1\">")
            append("<dc:title>").append(xmlEscape(title)).append("</dc:title>")
            append("<upnp:class>object.item.videoItem</upnp:class>")
            append("<res protocolInfo=\"http-get:*:").append(dlnaMime(mime)).append(":").append(features).append("\">")
            append(xmlEscape(url)).append("</res>")
            append("</item></DIDL-Lite>")
        }
        avTransport(device, "SetAVTransportURI", "CurrentURI" to url, "CurrentURIMetaData" to didl)
        avTransport(device, "Play", "Speed" to "1")
        if (startMs > 0) {
            // The TV must have started buffering before it accepts a seek.
            repeat(10) {
                kotlinx.coroutines.delay(1000)
                if (runCatching { seek(device, startMs) }.isSuccess) return
            }
        }
    }

    suspend fun play(device: DlnaDevice) = avTransport(device, "Play", "Speed" to "1")
    suspend fun pause(device: DlnaDevice) = avTransport(device, "Pause")
    suspend fun stop(device: DlnaDevice) = avTransport(device, "Stop")

    suspend fun seek(device: DlnaDevice, positionMs: Long) =
        avTransport(device, "Seek", "Unit" to "REL_TIME", "Target" to formatTime(positionMs))

    suspend fun position(device: DlnaDevice): Position {
        val xml = avTransport(device, "GetPositionInfo")
        return Position(parseTime(tag(xml, "RelTime")), parseTime(tag(xml, "TrackDuration")))
    }

    /** PLAYING, PAUSED_PLAYBACK, STOPPED, TRANSITIONING, NO_MEDIA_PRESENT */
    suspend fun transportState(device: DlnaDevice): String =
        tag(avTransport(device, "GetTransportInfo"), "CurrentTransportState") ?: "STOPPED"

    suspend fun setVolume(device: DlnaDevice, volume: Int) {
        val url = device.renderingControlUrl ?: return
        val type = device.renderingControlType ?: return
        soap(url, type, "SetVolume", listOf("InstanceID" to "0", "Channel" to "Master", "DesiredVolume" to "$volume"))
    }

    suspend fun volume(device: DlnaDevice): Int? {
        val url = device.renderingControlUrl ?: return null
        val type = device.renderingControlType ?: return null
        return tag(soap(url, type, "GetVolume", listOf("InstanceID" to "0", "Channel" to "Master")), "CurrentVolume")
            ?.toIntOrNull()
    }

    private suspend fun avTransport(device: DlnaDevice, action: String, vararg args: Pair<String, String>) =
        soap(device.avTransportUrl, device.avTransportType, action, listOf("InstanceID" to "0") + args)

    private suspend fun soap(url: String, serviceType: String, action: String, args: List<Pair<String, String>>): String =
        withContext(Dispatchers.IO) {
            val body = buildString {
                append("<?xml version=\"1.0\" encoding=\"utf-8\"?>")
                append("<s:Envelope xmlns:s=\"http://schemas.xmlsoap.org/soap/envelope/\" ")
                append("s:encodingStyle=\"http://schemas.xmlsoap.org/soap/encoding/\"><s:Body>")
                append("<u:").append(action).append(" xmlns:u=\"").append(serviceType).append("\">")
                for ((k, v) in args) append("<$k>").append(xmlEscape(v)).append("</$k>")
                append("</u:").append(action).append("></s:Body></s:Envelope>")
            }
            val request = Request.Builder()
                .url(url)
                .header("SOAPACTION", "\"$serviceType#$action\"")
                .post(body.toRequestBody("text/xml; charset=\"utf-8\"".toMediaType()))
                .build()
            // Polled every second: only their failures are worth logging.
            val polling = action == "GetTransportInfo" || action == "GetPositionInfo"
            if (!polling) CastLog.d("DLNA -> $action")
            val response = try {
                http.newCall(request).execute()
            } catch (e: IOException) {
                CastLog.w("DLNA $action: no answer from $url: $e")
                throw e
            }
            response.use { resp ->
                val text = resp.body?.string().orEmpty()
                if (!polling && resp.isSuccessful) CastLog.d("DLNA <- $action HTTP ${resp.code}")
                if (!resp.isSuccessful) {
                    CastLog.w("DLNA <- $action HTTP ${resp.code}: ${CastLog.redactAll(text).take(1000)}")
                    val err = tag(text, "errorDescription") ?: tag(text, "errorCode") ?: "HTTP ${resp.code}"
                    throw IOException("$action refusé par la TV : $err")
                }
                text
            }
        }

    companion object {
        fun xmlEscape(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
            .replace("\"", "&quot;").replace("'", "&apos;")

        private fun tag(xml: String, name: String): String? =
            Regex("<(?:\\w+:)?$name[^>]*>([^<]*)</(?:\\w+:)?$name>").find(xml)?.groupValues?.get(1)?.trim()

        fun dlnaMime(mime: String) = when (mime) {
            "application/x-mpegURL" -> "application/vnd.apple.mpegurl"
            "video/mp2t" -> "video/mpeg"
            else -> mime
        }

        fun formatTime(ms: Long): String {
            val s = ms / 1000
            return "%d:%02d:%02d".format(s / 3600, (s / 60) % 60, s % 60)
        }

        fun parseTime(t: String?): Long {
            if (t.isNullOrBlank() || t == "NOT_IMPLEMENTED") return 0
            val parts = t.substringBefore('.').split(':').mapNotNull { it.toLongOrNull() }
            if (parts.size != 3) return 0
            return ((parts[0] * 3600) + parts[1] * 60 + parts[2]) * 1000
        }
    }
}
