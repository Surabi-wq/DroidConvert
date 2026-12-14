package com.droidconvert.core

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

class FileIndexDatabase(context: Context) : SQLiteOpenHelper(context, "droidconvert_file_index.db", null, 1) {
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("""CREATE TABLE file_index (
            path TEXT PRIMARY KEY NOT NULL, name TEXT NOT NULL, size INTEGER NOT NULL,
            mime TEXT NOT NULL, modified INTEGER NOT NULL, hidden INTEGER NOT NULL,
            sha256 TEXT, access_status TEXT NOT NULL, scanned_at INTEGER NOT NULL
        )""")
        db.execSQL("CREATE INDEX idx_file_index_name ON file_index(name)")
        db.execSQL("CREATE INDEX idx_file_index_modified ON file_index(modified)")
    }
    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        // Keep explicit migrations here; never discard an existing index silently.
    }
    fun upsert(entry: ScannedFile, sha256: String? = null, accessStatus: String = "READABLE") {
        val values = ContentValues().apply {
            put("path", entry.path); put("name", entry.name); put("size", entry.bytes)
            put("mime", entry.mimeType); put("modified", entry.modifiedMillis)
            put("hidden", if (entry.hidden) 1 else 0); put("sha256", sha256)
            put("access_status", accessStatus); put("scanned_at", System.currentTimeMillis())
        }
        writableDatabase.insertWithOnConflict("file_index", null, values, SQLiteDatabase.CONFLICT_REPLACE)
    }
    fun count(): Long = readableDatabase.rawQuery("SELECT COUNT(*) FROM file_index", null).use {
        if (it.moveToFirst()) it.getLong(0) else 0L
    }
}
