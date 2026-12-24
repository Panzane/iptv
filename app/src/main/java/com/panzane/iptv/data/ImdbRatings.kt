package com.panzane.iptv.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.lang.ref.SoftReference
import java.util.concurrent.TimeUnit
import java.util.zip.GZIPInputStream

/**
 * IMDb has no free API, but publishes all its ratings daily as a file, for personal and non-commercial use:
 * https://developer.imdb.com/non-commercial-datasets/
 */
class ImdbRatings(private val file: File, private val http: OkHttpClient, private val url: String = URL) {

    /** 1.7 million ratings, each packed in a Long (title number, votes, rating × 10) and sorted: 14 MB in memory. */
    class Table internal constructor(private val packed: LongArray) {
        val size get() = packed.size

        operator fun get(imdbId: String): Rating? {
            val id = number(imdbId) ?: return null
            val i = packed.binarySearch(id shl ID_SHIFT).let { if (it >= 0) it else -it - 1 }
            val row = packed.getOrNull(i)?.takeIf { it ushr ID_SHIFT == id } ?: return null
            return Rating((row and 0x7F) / 10f, ((row ushr VOTES_SHIFT) and VOTES_MASK).toInt())
        }
    }

    private val lock = Mutex()
    private var cached = SoftReference<Table>(null)

    val isFresh: Boolean get() = System.currentTimeMillis() - file.lastModified() < MAX_AGE_MS

    /** Null if there is no local copy and it can't (or, without [download], mustn't) be downloaded. */
    suspend fun load(download: Boolean): Table? = lock.withLock {
        withContext(Dispatchers.IO) {
            if (download && !isFresh) {
                try {
                    download()
                    cached.clear()
                } catch (_: IOException) {
                    // Keep the previous copy, if any; tried again next time
                }
            }
            cached.get() ?: try {
                if (file.exists()) file.inputStream().use(::parse).also { cached = SoftReference(it) } else null
            } catch (_: IOException) {
                file.delete()
                null
            }
        }
    }

    private fun download() {
        val tmp = File(file.path + ".tmp")
        try {
            http.newBuilder().readTimeout(60, TimeUnit.SECONDS).build().newCall(Request.Builder().url(url).build()).execute().use { resp ->
                if (!resp.isSuccessful) throw IOException("HTTP ${resp.code}")
                tmp.outputStream().use { out -> resp.body!!.byteStream().copyTo(out) }
            }
            if (tmp.inputStream().use(::parse).size == 0) throw IOException("Fichier de notes vide")
            if (!tmp.renameTo(file)) throw IOException("Enregistrement impossible")
        } finally {
            tmp.delete()
        }
    }

    companion object {
        const val URL = "https://datasets.imdbws.com/title.ratings.tsv.gz"
        private const val MAX_AGE_MS = 7 * 24 * 3600_000L
        private const val VOTES_SHIFT = 7
        private const val VOTES_MASK = 0x1FFFFFFL // 25 bits
        private const val ID_SHIFT = 32

        private fun number(imdbId: String): Long? = imdbId.removePrefix("tt").toLongOrNull()

        /**
         * Lines of `tconst <tab> averageRating <tab> numVotes`, after a header. Reads bytes rather than strings:
         * creating millions of them takes a phone more than 10 seconds.
         */
        fun parse(gzipped: InputStream): Table {
            var rows = LongArray(1 shl 16)
            var n = 0
            val fields = LongArray(3) // the digits of each column: "tt0111161", "9.3" and "3276938" give 111161, 93 and 3276938
            var column = 0
            var valid = false // the header has no digits
            fun endLine() {
                if (valid && column == 2) {
                    if (n == rows.size) rows = rows.copyOf(n * 2)
                    rows[n++] = (fields[0] shl ID_SHIFT) or (fields[2].coerceAtMost(VOTES_MASK) shl VOTES_SHIFT) or (fields[1] and 0x7F)
                }
                fields.fill(0)
                column = 0
                valid = false
            }
            GZIPInputStream(gzipped, 64 * 1024).use { input ->
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    for (i in 0 until count) {
                        when (val c = buffer[i].toInt()) {
                            '\n'.code -> endLine()
                            '\t'.code -> column++
                            in '0'.code..'9'.code -> if (column < 3) {
                                fields[column] = fields[column] * 10 + (c - '0'.code)
                                valid = true
                            }
                        }
                    }
                }
            }
            endLine()
            return Table(rows.copyOf(n).apply { sort() })
        }
    }
}
