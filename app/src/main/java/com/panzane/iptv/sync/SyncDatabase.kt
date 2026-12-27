package com.panzane.iptv.sync

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

class SyncDatabase(context: Context) : SQLiteOpenHelper(context, "sync.db", null, 1), SyncStore {

    override fun onCreate(db: SQLiteDatabase) = db.execSQL(
        "CREATE TABLE records (profile TEXT NOT NULL, kind TEXT NOT NULL, key TEXT NOT NULL, time INTEGER NOT NULL, value TEXT NOT NULL, PRIMARY KEY (profile, kind, key))"
    )

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit

    override fun all(): List<SyncRecord> = read(null, emptyArray())

    override fun get(profile: String, kind: String, key: String): SyncRecord? =
        read("profile = ? AND kind = ? AND key = ?", arrayOf(profile, kind, key)).firstOrNull()

    private fun read(where: String?, args: Array<String>): List<SyncRecord> =
        readableDatabase.query("records", arrayOf("profile", "kind", "key", "time", "value"), where, args, null, null, null).use { c ->
            buildList(c.count) { while (c.moveToNext()) add(SyncRecord(c.getString(0), c.getString(1), c.getString(2), c.getLong(3), c.getString(4))) }
        }

    override fun put(records: List<SyncRecord>) {
        if (records.isEmpty()) return
        val db = writableDatabase
        db.beginTransaction()
        try {
            for (r in records) {
                val row = ContentValues().apply {
                    put("profile", r.profile); put("kind", r.kind); put("key", r.key); put("time", r.time); put("value", r.value)
                }
                db.insertWithOnConflict("records", null, row, SQLiteDatabase.CONFLICT_REPLACE)
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    override fun forgetContent(profile: String) {
        writableDatabase.delete("records", "profile = ? AND kind != ?", arrayOf(profile, SyncRecord.PROFILE))
    }

    override fun clear() {
        writableDatabase.delete("records", null, null)
    }
}
