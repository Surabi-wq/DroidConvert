package com.droidconvert.core

import android.content.ContentResolver
import android.net.Uri
import java.io.File
import java.security.MessageDigest

data class ExportReceipt(val bytes: Long, val sha256: String)

object ApkExporter {
    /** Copies an APK byte-for-byte to a user-selected SAF destination and verifies read-back. */
    fun export(source: File, destination: Uri, resolver: ContentResolver, control: ExportControl = ExportControl()): ExportReceipt {
        require(source.isFile && source.canRead()) { "Source APK is not readable" }
        val sourceDigest = MessageDigest.getInstance("SHA-256")
        val totalBytes = source.length()
        var written = 0L
        resolver.openOutputStream(destination, "w")?.use { sink ->
            source.inputStream().buffered().use { input ->
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    control.checkCancelled()
                    val n = input.read(buffer)
                    if (n < 0) break
                    sink.write(buffer, 0, n)
                    sourceDigest.update(buffer, 0, n)
                    written += n
                    control.report(written, totalBytes, "Copying APK")
                }
                sink.flush()
            }
        } ?: error("Unable to open selected destination")

        val expectedHash = sourceDigest.digest().toHex()
        control.report(written, totalBytes, "Verifying saved APK")
        val outputDigest = MessageDigest.getInstance("SHA-256")
        var readBack = 0L
        resolver.openInputStream(destination)?.use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                control.checkCancelled()
                val n = input.read(buffer)
                if (n < 0) break
                outputDigest.update(buffer, 0, n)
                readBack += n
                control.report(readBack, written, "Verifying saved APK")
            }
        } ?: error("Unable to verify exported destination")
        val actualHash = outputDigest.digest().toHex()
        check(readBack == written && actualHash == expectedHash) {
            "Export verification failed: source and destination differ"
        }
        return ExportReceipt(written, actualHash)
    }

    private fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }
}
