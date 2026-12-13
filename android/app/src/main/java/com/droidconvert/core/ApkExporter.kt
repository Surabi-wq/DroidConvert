package com.droidconvert.core

import android.content.ContentResolver
import android.net.Uri
import java.io.File
import java.security.MessageDigest

data class ExportReceipt(val bytes: Long, val sha256: String)

object ApkExporter {
    /** Copies an APK byte-for-byte to a user-selected SAF destination URI. */
    fun export(source: File, destination: Uri, resolver: ContentResolver): ExportReceipt {
        require(source.isFile && source.canRead()) { "Source APK is not readable" }
        val digest = MessageDigest.getInstance("SHA-256")
        var count = 0L
        val output = resolver.openOutputStream(destination, "w")
            ?: error("Unable to open selected destination")
        output.use { sink ->
            source.inputStream().buffered().use { input ->
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    sink.write(buffer, 0, n)
                    digest.update(buffer, 0, n)
                    count += n
                }
                sink.flush()
            }
        }
        return ExportReceipt(count, digest.digest().joinToString("") { "%02x".format(it) })
    }
}
