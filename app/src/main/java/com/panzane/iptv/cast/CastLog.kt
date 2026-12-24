package com.panzane.iptv.cast

import android.content.Context
import android.os.Build
import android.util.Log
import java.io.File
import java.time.LocalDateTime
import java.util.concurrent.Executors

/**
 * Everything about casting goes under one tag (`adb logcat -s IptvCast`) and into a file that survives
 * unplugging and reboots: `adb exec-out run-as com.panzane.iptv cat no_backup/cast.log` (older: `cast.log.1`).
 */
internal object CastLog {
    private const val TAG = "IptvCast"
    private val urlRegex = Regex("""https?://[^\s"'<>]+""")
    private val streamId = Regex("""\d+(\.\w{1,5})?""")
    private val extension = Regex("""\.\w{1,5}$""")
    private val xtreamKinds = setOf("live", "movie", "series")

    private const val MAX_FILE_BYTES = 1_000_000L
    private val writer = Executors.newSingleThreadExecutor { Thread(it, "cast-log").apply { isDaemon = true } }
    @Volatile private var file: File? = null

    /** Start saving to the phone, crashes included. */
    fun init(context: Context) {
        file = File(context.noBackupFilesDir, "cast.log")
        val version = runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull()
        d("==== app started: version=$version ${Build.MODEL} Android ${Build.VERSION.RELEASE}")
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, e ->
            // Written right away: the process is about to die.
            append(line("E", "crash on ${thread.name}", e))
            previous?.uncaughtException(thread, e)
        }
    }

    fun d(msg: String) { Log.d(TAG, msg); save("D", msg, null) }
    fun w(msg: String, e: Throwable? = null) { Log.w(TAG, msg, e); save("W", msg, e) }

    private fun save(level: String, msg: String, e: Throwable?) {
        if (file == null) return
        val text = line(level, msg, e)
        writer.execute { append(text) }
    }

    private fun line(level: String, msg: String, e: Throwable?) =
        "${LocalDateTime.now()} $level $msg\n" + (e?.let { redactAll(it.stackTraceToString()) + "\n" } ?: "")

    /** Logging must never break the app: a full disk is silently ignored. */
    @Synchronized
    private fun append(text: String) {
        val f = file ?: return
        runCatching {
            if (f.length() > MAX_FILE_BYTES) f.renameTo(File(f.path + ".1"))
            f.appendText(text)
        }
    }

    /** IPTV URLs carry the account's credentials: keep only the host and the shape of the path. */
    fun redact(url: String): String {
        val scheme = url.substringBefore("://", "")
        if (scheme.isEmpty()) return "***"
        val rest = url.substringAfter("://").substringBefore('#')
        val beforeQuery = rest.substringBefore('?')
        val host = beforeQuery.substringBefore('/').substringAfterLast('@')
        val segments = beforeQuery.substringAfter('/', "").split('/').filter { it.isNotEmpty() }
        val path = segments.mapIndexed { i, s ->
            when {
                i == 0 && s in xtreamKinds -> s
                i == segments.lastIndex && i > 0 && streamId.matches(s) -> s
                i == segments.lastIndex -> "***" + (extension.find(s)?.value ?: "")
                else -> "***"
            }
        }
        val query = if ('?' in rest) "?***" else ""
        return "$scheme://$host/" + path.joinToString("/") + query
    }

    fun redactAll(text: String): String = urlRegex.replace(text) { redact(it.value) }
}
