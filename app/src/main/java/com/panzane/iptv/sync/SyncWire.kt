package com.panzane.iptv.sync

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Socket
import java.security.GeneralSecurityException
import java.security.SecureRandom
import java.util.Base64
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import javax.crypto.Cipher
import javax.crypto.SecretKey
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

// One question and one answer per connection, both encrypted: with the key of the group or, to join it, with the code
// shown on a device that is already in. Nobody else on the Wi-Fi can read them or make them up.

class WrongCodeException : IOException("Code refusé : vérifie-le, ou affiches-en un nouveau")
class ClockException : IOException("Les deux appareils ne sont pas à la même heure : corrige-la dans leurs réglages")

data class SyncGroup(val id: String, val key: String) {
    val secret: SecretKey get() = SecretKeySpec(Base64.getDecoder().decode(key), "AES")

    companion object {
        fun create() = SyncGroup(randomText(9), randomText(32))
    }
}

private val random = SecureRandom()
fun randomText(bytes: Int): String = Base64.getEncoder().encodeToString(ByteArray(bytes).also(random::nextBytes))

/** Easy to copy: no 0/O, 1/I/L. */
private const val CODE_LETTERS = "ABCDEFGHJKMNPQRSTUVWXYZ23456789"
const val CODE_LENGTH = 8
fun newCode(): String = String(CharArray(CODE_LENGTH) { CODE_LETTERS[random.nextInt(CODE_LETTERS.length)] })
fun cleanCode(typed: String): String = typed.uppercase().filter { it in CODE_LETTERS }

/** Slow on purpose: trying all the codes must take ages. */
internal fun codeKey(code: String, salt: ByteArray): SecretKey = SecretKeySpec(
    SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(PBEKeySpec(code.toCharArray(), salt, 100_000, 256)).encoded, "AES",
)

private const val QUESTION = "question"
private const val ANSWER = "answer"
private const val IV_BYTES = 12
private const val SALT_BYTES = 16
private const val MAX_BYTES = 30_000_000

private fun seal(key: SecretKey, direction: String, content: JSONObject): ByteArray {
    val zipped = ByteArrayOutputStream().also { out -> GZIPOutputStream(out).use { it.write(content.toString().toByteArray()) } }.toByteArray()
    val iv = ByteArray(IV_BYTES).also(random::nextBytes)
    val cipher = Cipher.getInstance("AES/GCM/NoPadding")
    cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(128, iv))
    cipher.updateAAD(direction.toByteArray())
    return iv + cipher.doFinal(zipped)
}

/** Null if it wasn't sealed with this key. */
private fun open(key: SecretKey, direction: String, sealed: ByteArray): JSONObject? = try {
    val cipher = Cipher.getInstance("AES/GCM/NoPadding")
    cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, sealed, 0, IV_BYTES))
    cipher.updateAAD(direction.toByteArray())
    val zipped = cipher.doFinal(sealed, IV_BYTES, sealed.size - IV_BYTES)
    val text = GZIPInputStream(ByteArrayInputStream(zipped)).use { it.readBytes() }
    JSONObject(String(text))
} catch (_: GeneralSecurityException) {
    null
} catch (_: IllegalArgumentException) {
    null // too short
} catch (e: JSONException) {
    throw IOException("Réponse illisible", e)
}

private fun DataOutputStream.block(bytes: ByteArray) { writeInt(bytes.size); write(bytes); flush() }
private fun DataInputStream.block(max: Int = MAX_BYTES): ByteArray {
    val size = readInt()
    if (size !in 0..max) throw IOException("Message invalide")
    // Not all at once: anyone on the network can announce a big one
    val out = ByteArrayOutputStream()
    val buffer = ByteArray(64 * 1024)
    while (out.size() < size) {
        val n = read(buffer, 0, minOf(buffer.size, size - out.size()))
        if (n < 0) throw IOException("Connexion coupée")
        out.write(buffer, 0, n)
    }
    return out.toByteArray()
}

/** What a device answers to the others. */
interface SyncHost {
    val group: SyncGroup?
    /** Shown on the screen now, or null. */
    val code: String?
    fun wrongCode()
    fun joined(deviceName: String)
    val deviceId: String
    val deviceName: String
    /** Those of the group, for the new device to tell which are its own. */
    fun profiles(): List<Pair<String, ProfileLook>>
    /** Merges what the other device knows, then returns all we know. */
    fun exchange(from: String, name: String, records: List<SyncRecord>): List<SyncRecord>
    fun now(): Long = System.currentTimeMillis()
}

private fun SyncHost.hello() = JSONObject().put("now", now()).put("device", deviceId).put("name", deviceName)
private fun SyncHost.sameTime(other: JSONObject) = kotlin.math.abs(other.getLong("now") - now()) <= MAX_CLOCK_DIFFERENCE_MS

/** Answers one connection. */
fun SyncHost.serve(socket: Socket) = socket.use {
    it.soTimeout = 15_000
    val input = DataInputStream(it.getInputStream().buffered())
    val output = DataOutputStream(it.getOutputStream().buffered())
    try {
        when (input.readUTF()) {
            "sync" -> {
                val group = group ?: return
                if (input.readUTF() != group.id) return
                val question = open(group.secret, QUESTION, input.block()) ?: return
                val answer = hello()
                // The other one sees the difference too, and says so
                answer.put("records", if (!sameTime(question)) JSONArray()
                    else exchange(question.getString("device"), question.getString("name"), syncRecords(question.getJSONArray("records"))).toJson())
                output.block(seal(group.secret, ANSWER, answer))
            }
            "join" -> {
                val shown = code
                val group = group
                val salt = input.block(SALT_BYTES)
                val sealed = input.block(10_000)
                if (shown == null || group == null) return output.block(ByteArray(0))
                val key = codeKey(shown, salt)
                val question = open(key, QUESTION, sealed)
                if (question == null) {
                    wrongCode()
                    return output.block(ByteArray(0))
                }
                val answer = hello().put("id", group.id).put("key", group.key).put("profiles", JSONArray().also { all ->
                    profiles().forEach { (id, look) -> all.put(JSONObject().put("id", id).put("look", look.toValue())) }
                })
                output.block(seal(key, ANSWER, answer))
                if (sameTime(question)) joined(question.getString("name"))
            }
        }
    } catch (e: JSONException) {
        throw IOException("Message invalide", e)
    }
}

private fun <T> ask(address: InetSocketAddress, talk: (DataInputStream, DataOutputStream) -> T): T = Socket().use {
    it.connect(address, 4_000)
    it.soTimeout = 20_000
    try {
        talk(DataInputStream(it.getInputStream().buffered()), DataOutputStream(it.getOutputStream().buffered()))
    } catch (e: JSONException) {
        throw IOException("Réponse illisible", e)
    }
}

class SyncAnswer(val device: String, val name: String, val records: List<SyncRecord>)

/** Gives [records] to another device of the group, and gets all it knows. */
fun SyncHost.syncWith(address: InetSocketAddress, group: SyncGroup, records: List<SyncRecord>): SyncAnswer = ask(address) { input, output ->
    output.writeUTF("sync")
    output.writeUTF(group.id)
    output.block(seal(group.secret, QUESTION, hello().put("records", records.toJson())))
    val answer = open(group.secret, ANSWER, input.block()) ?: throw IOException("Réponse illisible")
    if (!sameTime(answer)) throw ClockException()
    SyncAnswer(answer.getString("device"), answer.getString("name"), syncRecords(answer.getJSONArray("records")))
}

class JoinOffer(val group: SyncGroup, val deviceName: String, val profiles: List<Pair<String, ProfileLook>>)

/** Asks a device showing [code] to join its group. */
fun SyncHost.askToJoin(address: InetSocketAddress, code: String): JoinOffer = ask(address) { input, output ->
    val salt = ByteArray(SALT_BYTES).also(random::nextBytes)
    val key = codeKey(code, salt)
    output.writeUTF("join")
    output.block(salt)
    output.block(seal(key, QUESTION, hello()))
    val answer = open(key, ANSWER, input.block()) ?: throw WrongCodeException()
    if (!sameTime(answer)) throw ClockException()
    val profiles = answer.getJSONArray("profiles")
    JoinOffer(SyncGroup(answer.getString("id"), answer.getString("key")), answer.getString("name"),
        List(profiles.length()) { profiles.getJSONObject(it) }.mapNotNull { p -> ProfileLook.parse(p.getString("look"))?.let { p.getString("id") to it } })
}
