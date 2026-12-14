package com.droidconvert.core

import android.content.Context
import android.provider.MediaStore

data class MediaStoreItem(val uri: String, val displayName: String, val mimeType: String?, val size: Long, val modifiedSeconds: Long, val collection: String)

class MediaStoreFileCatalog(private val context: Context) {
    fun queryImages() = query(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, "Images")
    fun queryVideos() = query(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, "Videos")
    fun queryAudio() = query(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, "Audio")
    fun queryFiles() = query(MediaStore.Files.getContentUri("external"), "Files")

    private fun query(collection: android.net.Uri, label: String): List<MediaStoreItem> {
        val columns = arrayOf(MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DISPLAY_NAME,
            MediaStore.MediaColumns.MIME_TYPE, MediaStore.MediaColumns.SIZE, MediaStore.MediaColumns.DATE_MODIFIED)
        val result = mutableListOf<MediaStoreItem>()
        context.contentResolver.query(collection, columns, null, null, "${MediaStore.MediaColumns.DATE_MODIFIED} DESC")?.use { cursor ->
            val id = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns._ID)
            val name = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.DISPLAY_NAME)
            val mime = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.MIME_TYPE)
            val size = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.SIZE)
            val modified = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.DATE_MODIFIED)
            while (cursor.moveToNext()) {
                val uri = android.content.ContentUris.withAppendedId(collection, cursor.getLong(id))
                result += MediaStoreItem(uri.toString(), cursor.getString(name) ?: "(unnamed)",
                    if (cursor.isNull(mime)) null else cursor.getString(mime),
                    if (cursor.isNull(size)) 0L else cursor.getLong(size),
                    if (cursor.isNull(modified)) 0L else cursor.getLong(modified), label)
            }
        }
        return result
    }
}
