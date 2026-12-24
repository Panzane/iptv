package com.panzane.iptv.data

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

/** Keeps what was found about each title, so that it is only looked up once. */
class TitleStore(context: Context) : SQLiteOpenHelper(context, "titles.db", null, 1) {

    override fun onCreate(db: SQLiteDatabase) = db.execSQL(
        """CREATE TABLE titles (
            key TEXT PRIMARY KEY, checked_at INTEGER NOT NULL, tmdb_id INTEGER, imdb_id TEXT, title TEXT, overview TEXT,
            year INTEGER, runtime INTEGER, genres TEXT, poster TEXT, backdrop TEXT,
            tmdb_rating REAL, tmdb_votes INTEGER, imdb_rating REAL, imdb_votes INTEGER
        )"""
    )

    /** Everything here can be downloaded again. */
    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        db.execSQL("DROP TABLE titles")
        onCreate(db)
    }

    fun all(): Map<String, TitleInfo> = readableDatabase.query("titles", null, null, null, null, null, null).use { c ->
        buildMap(c.count) {
            while (c.moveToNext()) {
                val info = TitleInfo(
                    key = c.text("key")!!,
                    checkedAt = c.getLong(c.getColumnIndexOrThrow("checked_at")),
                    tmdbId = c.int("tmdb_id"),
                    imdbId = c.text("imdb_id"),
                    title = c.text("title"),
                    overview = c.text("overview"),
                    year = c.int("year"),
                    runtimeMinutes = c.int("runtime"),
                    genres = c.text("genres")?.split('\n').orEmpty(),
                    poster = c.text("poster"),
                    backdrop = c.text("backdrop"),
                    tmdbRating = c.rating("tmdb_rating", "tmdb_votes"),
                    imdbRating = c.rating("imdb_rating", "imdb_votes"),
                )
                put(info.key, info)
            }
        }
    }

    fun save(infos: Collection<TitleInfo>) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            infos.forEach { i ->
                val row = ContentValues().apply {
                    put("key", i.key)
                    put("checked_at", i.checkedAt)
                    put("tmdb_id", i.tmdbId)
                    put("imdb_id", i.imdbId)
                    put("title", i.title)
                    put("overview", i.overview)
                    put("year", i.year)
                    put("runtime", i.runtimeMinutes)
                    put("genres", i.genres.joinToString("\n").ifEmpty { null })
                    put("poster", i.poster)
                    put("backdrop", i.backdrop)
                    put("tmdb_rating", i.tmdbRating?.value)
                    put("tmdb_votes", i.tmdbRating?.votes)
                    put("imdb_rating", i.imdbRating?.value)
                    put("imdb_votes", i.imdbRating?.votes)
                }
                db.insertWithOnConflict("titles", null, row, SQLiteDatabase.CONFLICT_REPLACE)
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    private fun Cursor.text(name: String) = getColumnIndexOrThrow(name).let { if (isNull(it)) null else getString(it) }
    private fun Cursor.int(name: String) = getColumnIndexOrThrow(name).let { if (isNull(it)) null else getInt(it) }
    private fun Cursor.rating(value: String, votes: String) =
        int(votes)?.let { Rating(getFloat(getColumnIndexOrThrow(value)), it) }
}
