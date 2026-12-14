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

    fun listTree(uri: Uri): List<StorageEntry> = listChildren(uri, uri)

    fun listChildren(treeUri: Uri, parentDocumentUri: Uri): List<StorageEntry> {
        val documentId = if (DocumentsContract.isTreeUri(parentDocumentUri))
            DocumentsContract.getTreeDocumentId(parentDocumentUri)
        else DocumentsContract.getDocumentId(parentDocumentUri)
        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, documentId)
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
                    DocumentsContract.buildDocumentUriUsingTree(treeUri, id), name, mime,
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

    fun hasPersistedRead(uri: Uri): Boolean = hasTreeGrantFor(uri, write = false)
    fun hasPersistedWrite(uri: Uri): Boolean = hasTreeGrantFor(uri, write = true)

    private fun hasTreeGrantFor(uri: Uri, write: Boolean): Boolean =
        resolver.persistedUriPermissions.any { grant ->
            val permitted = if (write) grant.isWritePermission else grant.isReadPermission
            permitted && (grant.uri == uri || runCatching {
                if (!DocumentsContract.isTreeUri(grant.uri)) false
                else {
                    val root = DocumentsContract.buildDocumentUriUsingTree(
                        grant.uri, DocumentsContract.getTreeDocumentId(grant.uri)
                    )
                    DocumentsContract.isChildDocument(resolver, root, uri)
                }
            }.getOrDefault(false))
        }

 
    fun scanTree(
        treeUri: Uri,
        maxDepth: Int = 12,
        maxEntries: Int = 100_000,
        cancelled: () -> Boolean = { false },
        onEntry: (StorageEntry, Int) -> Unit
    ): Long {
        val queue = java.util.ArrayDeque<Pair<Uri, Int>>()
        val visited = HashSet<String>()
        queue.add(treeUri to 0)
        var count = 0L
        while (queue.isNotEmpty() && count < maxEntries && !cancelled()) {
            val (parent, depth) = queue.removeFirst()
            val id = runCatching {
                if (DocumentsContract.isTreeUri(parent)) DocumentsContract.getTreeDocumentId(parent)
                else DocumentsContract.getDocumentId(parent)
            }.getOrNull() ?: continue
            if (!visited.add(id)) continue
            val children = runCatching { listChildren(treeUri, parent) }.getOrDefault(emptyList())
            for (entry in children) {
                if (cancelled() || count >= maxEntries) break
                onEntry(entry, depth + 1)
                count++
                if (entry.isDirectory && depth < maxDepth) queue.add(entry.uri to depth + 1)
            }
        }
        return count
    }

    fun createDocument(parent: Uri, mimeType: String, displayName: String): Uri {
        require(hasPersistedWrite(parent)) { "A persisted write grant is required for this directory." }
        return DocumentsContract.createDocument(resolver, parent, mimeType, displayName)
            ?: throw IllegalStateException("Document provider refused to create the file.")
    }

    fun createDirectory(parent: Uri, displayName: String): Uri =
        createDocument(parent, DocumentsContract.Document.MIME_TYPE_DIR, displayName)

    fun renameDocument(uri: Uri, newName: String, explicitConfirmation: Boolean): Uri {
        require(explicitConfirmation) { "Explicit user confirmation is required before rename." }
        require(hasPersistedWrite(uri)) { "A persisted write grant is required." }
        return DocumentsContract.renameDocument(resolver, uri, newName)
            ?: throw IllegalStateException("Document provider refused to rename the file.")
    }

    fun deleteDocument(uri: Uri, explicitConfirmation: Boolean): Boolean {
        require(explicitConfirmation) { "Explicit user confirmation is required before deletion." }
        require(hasPersistedWrite(uri)) { "A persisted write grant is required." }
        return DocumentsContract.deleteDocument(resolver, uri)
    }

    fun moveDocument(source: Uri, sourceParent: Uri, targetParent: Uri, explicitConfirmation: Boolean): Uri {
        require(explicitConfirmation) { "Explicit user confirmation is required before moving a document." }
        require(hasPersistedRead(source) && hasPersistedWrite(source)) { "Read/write access to the source is required." }
        require(hasPersistedWrite(sourceParent) && hasPersistedWrite(targetParent)) { "Write access to both parent directories is required." }
        return DocumentsContract.moveDocument(resolver, source, sourceParent, targetParent)
            ?: throw IllegalStateException("Document provider does not support or refused this move.")
    }

    fun copyDocumentContents(source: Uri, destination: Uri, allowOverwrite: Boolean = false): Long {
        require(hasPersistedRead(source)) { "A persisted read grant is required for the source." }
        require(hasPersistedWrite(destination)) { "A persisted write grant is required for the destination." }
        val existingSize = resolver.query(destination, arrayOf(DocumentsContract.Document.COLUMN_SIZE), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst() && !cursor.isNull(0)) cursor.getLong(0) else null
        }
        require(existingSize == 0L || allowOverwrite) {
            "Destination may contain existing data; explicit overwrite authorization is required."
        }
        var copied = 0L
        openRead(source).use { input ->
            openWrite(destination, "wt").use { output ->
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    output.write(buffer, 0, n)
                    copied += n
                }
                output.flush()
            }
        }
        return copied
    }

    private fun Cursor.longOrNull(index: Int): Long? =
        if (isNull(index)) null else getLong(index)
}
