package com.panzane.iptv.sync

import android.content.Context
import android.net.wifi.WifiManager
import android.util.Log
import java.io.IOException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.SocketTimeoutException
import java.util.concurrent.Semaphore
import kotlin.concurrent.thread

const val SYNC_PORT = 47124
private const val FINDER_PORT = 47123
private const val APP = "panzane-iptv-1"
private const val FIND = "find"
private const val CODE = "code"

private fun interfaces() = runCatching {
    NetworkInterface.getNetworkInterfaces().asSequence().filter { it.isUp && !it.isLoopback }.flatMap { it.interfaceAddresses.asSequence() }.toList()
}.getOrDefault(emptyList())

/** The address of this device on the home network. */
fun localAddress(): String? = interfaces().map { it.address }.firstOrNull { it is Inet4Address && it.isSiteLocalAddress }?.hostAddress

private fun DatagramSocket.say(to: InetSocketAddress, vararg words: String) {
    val bytes = (listOf(APP) + words).joinToString("|").toByteArray()
    try { send(DatagramPacket(bytes, bytes.size, to)) } catch (_: IOException) { } // e.g. no network just now
}

private fun DatagramSocket.shout(vararg words: String) =
    interfaces().mapNotNull { it.broadcast }.distinct().forEach { say(InetSocketAddress(it, FINDER_PORT), *words) }

private fun DatagramSocket.hear(): Pair<List<String>, InetSocketAddress>? {
    val packet = DatagramPacket(ByteArray(300), 300)
    receive(packet)
    val words = String(packet.data, 0, packet.length).split('|')
    return if (words.size == 4 && words[0] == APP) words.drop(1) to InetSocketAddress(packet.address, packet.port) else null
}

/** Answers the other devices and tells them we are here, until [close]. [onSeen] gets each device of the group that is open too. */
class SyncNetwork(context: Context, private val host: SyncHost, private val onSeen: (device: String, address: InetSocketAddress) -> Unit) {
    private val server = ServerSocket().apply {
        reuseAddress = true
        try { bind(InetSocketAddress(SYNC_PORT)) } catch (_: IOException) { bind(InetSocketAddress(0)) }
    }
    val port: Int = server.localPort
    /** Null when the port is taken: the others can still be reached at their last address. */
    private val finder: DatagramSocket? = try {
        DatagramSocket(null as java.net.SocketAddress?).apply { reuseAddress = true; broadcast = true; bind(InetSocketAddress(FINDER_PORT)) }
    } catch (e: IOException) {
        Log.w("Sync", "no discovery: ${e.message}"); null
    }
    // Without it, some devices don't get what is sent to everyone
    private val lock = (context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager)
        ?.createMulticastLock("iptv-sync")?.apply { setReferenceCounted(false); runCatching { acquire() } }
    private val busy = Semaphore(6)
    private val answered = HashMap<String, Long>()

    init {
        thread(name = "sync-accept", isDaemon = true) {
            while (true) {
                val socket = try { server.accept() } catch (_: IOException) { break }
                if (!busy.tryAcquire()) { runCatching { socket.close() }; continue }
                thread(name = "sync-serve", isDaemon = true) {
                    try { host.serve(socket) } catch (e: IOException) { Log.w("Sync", "serve: ${e.message}") } finally { busy.release() }
                }
            }
        }
        if (finder != null) thread(name = "sync-finder", isDaemon = true) {
            while (!finder.isClosed) try { heard(finder, finder.hear() ?: continue) } catch (_: IOException) { Thread.sleep(200) }
        }
    }

    private fun heard(finder: DatagramSocket, message: Pair<List<String>, InetSocketAddress>) {
        val (words, from) = message
        val (what, device, port) = words
        if (device == host.deviceId) return
        if (what == FIND) {
            if (host.code != null) finder.say(from, CODE, host.deviceId, this.port.toString())
        } else if (what == host.group?.id) {
            onSeen(device, InetSocketAddress(from.address, port.toIntOrNull()?.takeIf { it in 1..65535 } ?: return))
            // It may not get what we send to everyone
            val now = System.currentTimeMillis()
            if (now - (answered[device] ?: 0) > 8_000) {
                answered[device] = now
                finder.say(InetSocketAddress(from.address, FINDER_PORT), what, host.deviceId, this.port.toString())
            }
        }
    }

    fun announce() {
        finder?.shout(host.group?.id ?: return, host.deviceId, port.toString())
    }

    fun close() {
        runCatching { server.close() }
        finder?.close()
        runCatching { lock?.release() }
    }
}

/** The devices showing a code now. Takes a few seconds. */
fun findDevicesWithCode(deviceId: String): List<InetSocketAddress> = DatagramSocket().use { socket ->
    socket.broadcast = true
    val found = LinkedHashSet<InetSocketAddress>()
    repeat(4) {
        socket.shout(FIND, deviceId, "0")
        val end = System.currentTimeMillis() + 800
        while (true) {
            socket.soTimeout = (end - System.currentTimeMillis()).toInt().takeIf { it > 0 } ?: break
            val (words, from) = try { socket.hear() ?: continue } catch (_: SocketTimeoutException) { break }
            val port = words[2].toIntOrNull()
            if (words[0] == CODE && port != null && port in 1..65535) found += InetSocketAddress(from.address, port)
        }
        if (found.isNotEmpty()) return found.toList()
    }
    emptyList()
}

/** `192.168.1.20` or `192.168.1.20:47124` */
fun typedAddress(text: String): InetSocketAddress {
    val port = text.substringAfter(':', "").toIntOrNull()?.takeIf { it in 1..65535 } ?: SYNC_PORT
    return InetSocketAddress(InetAddress.getByName(text.substringBefore(':').trim()), port)
}
