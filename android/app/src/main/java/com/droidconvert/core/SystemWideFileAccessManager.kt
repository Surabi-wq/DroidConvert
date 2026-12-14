package com.droidconvert.core

import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.DocumentsContract
import android.database.Cursor
import java.io.InputStream
import java.io.OutputStream

data class StorageGrant(val uri: Uri, val read: Boolean, val write: Boolean, val persisted: Boolean)
data class StorageEntry(val uri: Uri, val name: String, val mimeType: String, val size: Long?, val modified: Long?, val isDirectory: Boolean)

class SystemWideFileAccessManager(private val context: Context) {
    private val resolver: ContentResolver get() = context.contentResolver
    private val prefs = context.getSharedPreferences("system_file_access", Context.MODE_PRIVATE)

    fun hasAllFilesAccess(): Boolean = Build.VERSION.SDK_INT >= 30 && Environment.isExternalStorageManager()

    fun allFilesAccessSettingsIntent(): Intent? =
        if (Build.VERSION.SDK_INT >= 30) Intent(android.provider.Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION)
            .setData(Uri.parse("package:${context.packageName}"))
        else null

    fun takeTreeGrant(uri: Uri, flags: Int): StorageGrant {
        val read = flags and Intent.FLAG_GRANT_READ_URI_PERMISSION != 0
        val write = flags and Intent.FLAG_GRANT_WRITE_URI_PERMISSION != 0
        resolver.takePersistableUriPermission(uri, flags and (Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION))
        prefs.edit().putString("tree_uri", uri.toString()).putBoolean("tree_read", read).putBoolean("tree_write", write).apply()
        return StorageGrant(uri, read, write, true)
    }

    fun savedTreeGrant(): StorageGrant? {
        val raw = prefs.getString("tree_uri", null) ?: return null
        val uri = runCatching { Uri.parse(raw) }.getOrNull() ?: return null
        val persisted = resolver.persistedUriPermissions.firstOrNull { it.uri == uri } ?: return null
        return StorageGrant(uri, persisted.isReadPermission, persisted.isWritePermission, true)
    }

    fun listTree(uri: Uri): List<StorageEntry> {
        val documentId = DocumentsContract.getTreeDocumentId(uri)
        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(uri, documentId)
        val result = mutableListOf<StorageEntry>()
        resolver.query(childrenUri, arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
            DocumentsContract.Document.COLUMN_SIZE,
            DocumentsContract.Document.COLUMN_LAST_MODIFIED
        ), null, null, null)?.use { cursor ->
            while (cursor.moveToNext()) {
                val id = cursor.getString(0) ?: continue
                val name = cursor.getString(1) ?: "(unnamed)"
                val mime = cursor.getString(2) ?: "application/octet-stream"
                result += StorageEntry(
                    DocumentsContract.buildDocumentUriUsingTree(uri, id), name, mime,
                    cursor.longOrNull(3), cursor.longOrNull(4),
                    mime == DocumentsContract.Document.MIME_TYPE_DIR
                )
            }
        }
        return result
    }

    fun openRead(uri: Uri): InputStream = resolver.openInputStream(uri)
        ?: throw IllegalStateException("Provider did not open the selected document for reading.")

    fun openWrite(uri: Uri, mode: String = "wt"): OutputStream = resolver.openOutputStream(uri, mode)
        ?: throw IllegalStateException("Provider did not grant write access to the selected document.")

    fun hasPersistedRead(uri: Uri): Boolean = resolver.persistedUriPermissions.any { it.uri == uri && it.isReadPermission }
    fun hasPersistedWrite(uri: Uri): Boolean = resolver.persistedUriPermissions.any { it.uri == uri && it.isWritePermission }

    private fun Cursor.longOrNull(index: Int): Long? =
        if (isNull(index)) null else getLong(index)
}
