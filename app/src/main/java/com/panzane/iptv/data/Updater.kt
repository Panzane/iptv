package com.panzane.iptv.data

import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.core.content.FileProvider
import com.panzane.iptv.BuildConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.security.MessageDigest

/** A version published on GitHub. [sha256] is the APK's checksum, in lowercase hexadecimal. */
data class Release(val version: String, val apkUrl: String, val size: Long, val sha256: String?)

data class UpdateState(
    val checking: Boolean = false,
    /** Newer than the installed version */
    val available: Release? = null,
    /** From 0 to 1 while downloading */
    val progress: Float? = null,
    val upToDate: Boolean = false,
    val error: String? = null,
    /** "Later" was chosen: no more dialog until the app is restarted or a newer version comes out */
    val postponed: Boolean = false,
)

/** Looks for new versions on GitHub, then downloads them and hands them over to Android, which asks for confirmation. */
class Updater(private val context: Context, private val http: OkHttpClient) {
    private val scope = MainScope()
    private val _state = MutableStateFlow(UpdateState())
    val state: StateFlow<UpdateState> = _state
    private var lastCheck = 0L
    private var download: Job? = null

    /** To call each time the app is shown: a TV can keep it open for days. */
    fun checkIfDue() {
        // A debug build isn't signed with the same key: Android would refuse the update
        if (BuildConfig.DEBUG || System.currentTimeMillis() - lastCheck < CHECK_INTERVAL_MS) return
        check(silent = true)
    }

    /** @param silent don't report a failure, such as no network at startup */
    fun check(silent: Boolean = false) {
        if (_state.value.checking || _state.value.progress != null) return
        _state.update { it.copy(checking = true, upToDate = false, error = null) }
        scope.launch {
            try {
                val latest = withContext(Dispatchers.IO) { fetchLatest() }
                val newer = latest?.takeIf { isNewer(it.version, BuildConfig.VERSION_NAME) }
                if (newer == null) withContext(Dispatchers.IO) { apk.delete() }
                lastCheck = System.currentTimeMillis()
                _state.update {
                    UpdateState(available = newer, upToDate = newer == null, postponed = it.postponed && it.available?.version == newer?.version)
                }
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                Log.w(TAG, "check failed", e)
                _state.update { it.copy(checking = false, error = if (silent) null else "Impossible de vérifier les mises à jour") }
            }
        }
    }

    fun postpone() = _state.update { it.copy(postponed = true, error = null) }

    fun install() {
        val release = _state.value.available ?: return
        if (download?.isActive == true) return
        _state.update { it.copy(progress = 0f, error = null) }
        download = scope.launch {
            var error: String? = null
            try {
                withContext(Dispatchers.IO) { if (!isDownloaded(release)) download(release) }
                openInstaller()
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                Log.w(TAG, "update failed", e)
                error = "La mise à jour a échoué. Vérifie la connexion et réessaie."
            } finally {
                _state.update { it.copy(progress = null, error = error) }
            }
        }
    }

    fun cancel() {
        download?.cancel()
    }

    private fun fetchLatest(): Release? {
        val request = Request.Builder().url(LATEST_URL).header("Accept", "application/vnd.github+json").build()
        http.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw IOException("HTTP ${response.code}")
            return parseRelease(response.body!!.string())
        }
    }

    private val apk get() = File(context.cacheDir, "update/iptv-player.apk")

    /** Android may close the app when the user allows it to install APKs: no need to download again after that. */
    private fun isDownloaded(release: Release): Boolean =
        release.sha256 != null && apk.length() == release.size && sha256(apk) == release.sha256

    private suspend fun download(release: Release) = withContext(Dispatchers.IO) {
        apk.parentFile!!.mkdirs()
        http.newCall(Request.Builder().url(release.apkUrl).build()).execute().use { response ->
            if (!response.isSuccessful) throw IOException("HTTP ${response.code}")
            response.body!!.byteStream().use { input ->
                apk.outputStream().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    var done = 0L
                    while (true) {
                        ensureActive()
                        val n = input.read(buffer)
                        if (n < 0) break
                        output.write(buffer, 0, n)
                        done += n
                        val progress = (done.toFloat() / release.size).coerceIn(0f, 1f)
                        _state.update { it.copy(progress = progress) }
                    }
                }
            }
        }
        if (apk.length() != release.size || (release.sha256 != null && sha256(apk) != release.sha256)) {
            apk.delete()
            throw IOException("Incomplete or damaged download")
        }
    }

    // Android checks that the APK is signed with the same key as the installed app
    private fun openInstaller() {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", apk)
        context.startActivity(
            Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive")
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
        )
    }

    private companion object {
        const val TAG = "Updater"
        const val LATEST_URL = "https://api.github.com/repos/Panzane/iptv/releases/latest"
        const val CHECK_INTERVAL_MS = 6 * 3600 * 1000L
    }
}

/** Reads GitHub's answer; null if the version has no APK. */
fun parseRelease(json: String): Release? {
    val release = JSONObject(json)
    val assets = release.optJSONArray("assets") ?: return null
    val apk = (0 until assets.length()).map(assets::getJSONObject).firstOrNull { it.getString("name").endsWith(".apk") } ?: return null
    return Release(
        version = release.getString("tag_name").removePrefix("v"),
        apkUrl = apk.getString("browser_download_url"),
        size = apk.getLong("size"),
        sha256 = apk.optString("digest").takeIf { it.startsWith("sha256:") }?.removePrefix("sha256:")?.lowercase(),
    )
}

/** Compares versions such as 0.10.0 and 0.9.1, number by number. */
fun isNewer(version: String, installed: String): Boolean {
    fun numbers(v: String) = v.substringBefore('-').split('.').map { it.toIntOrNull() ?: 0 }
    val a = numbers(version)
    val b = numbers(installed)
    for (i in 0 until maxOf(a.size, b.size)) {
        val diff = a.getOrElse(i) { 0 } - b.getOrElse(i) { 0 }
        if (diff != 0) return diff > 0
    }
    return false
}

private fun sha256(file: File): String {
    val digest = MessageDigest.getInstance("SHA-256")
    file.inputStream().use { input ->
        val buffer = ByteArray(64 * 1024)
        while (true) {
            val n = input.read(buffer)
            if (n < 0) break
            digest.update(buffer, 0, n)
        }
    }
    return digest.digest().joinToString("") { "%02x".format(it) }
}
