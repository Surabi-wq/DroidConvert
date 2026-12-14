package com.droidconvert.core

import java.io.File
import java.util.zip.CRC32
import java.util.zip.ZipFile

data class ApkValidationReceipt(
    val fileBytes: Long,
    val entryCount: Int,
    val hasAndroidManifest: Boolean,
    val verifiedUncompressedBytes: Long
)

/**
 * Validates the APK ZIP container, required manifest entry, duplicate names and
 * every stored/deflated payload. Reading each entry to EOF makes ZipFile verify
 * decompression and CRC instead of merely trusting the central directory.
 *
 * This is structural integrity validation, not cryptographic APK signature
 * verification or proof that Android can install/run the package.
 */
object ApkSourceValidator {
    private const val MAX_ENTRY_COUNT = 100_000
    private const val BUFFER_SIZE = 64 * 1024

    fun validate(file: File, requireManifest: Boolean = false): ApkValidationReceipt {
        require(file.isFile && file.canRead()) { "APK component is missing or unreadable: ${file.name}" }
        require(file.length() > 0L) { "APK component is empty: ${file.name}" }

        ZipFile(file).use { zip ->
            val names = HashSet<String>()
            var count = 0
            var manifestFound = false
            var verifiedBytes = 0L
            val buffer = ByteArray(BUFFER_SIZE)
            val entries = zip.entries()
            while (entries.hasMoreElements()) {
                val entry = entries.nextElement()
                require(names.add(entry.name)) { "APK contains a duplicate ZIP entry: ${entry.name}" }
                if (entry.isDirectory) continue
                count++
                require(count <= MAX_ENTRY_COUNT) {
                    "APK contains too many ZIP entries (limit: $MAX_ENTRY_COUNT)."
                }
                if (entry.name == "AndroidManifest.xml") {
                    require(entry.size > 0L) { "APK AndroidManifest.xml is empty" }
                    manifestFound = true
                }

                var entryBytes = 0L
                val entryCrc = CRC32()
                zip.getInputStream(entry).use { input ->
                    while (true) {
                        val read = input.read(buffer)
                        if (read < 0) break
                        require(read > 0)
                        entryBytes += read
                        verifiedBytes += read
                        entryCrc.update(buffer, 0, read)
                    }
                }
                require(entry.size < 0L || entryBytes == entry.size) {
                    "APK ZIP entry size mismatch: ${entry.name}"
                }
                require(entry.crc < 0L || entryCrc.value == entry.crc) {
                    "APK ZIP entry CRC mismatch: ${entry.name}"
                }
            }
            require(count > 0) { "APK contains no file entries: ${file.name}" }
            if (requireManifest) require(manifestFound) { "Base APK is missing AndroidManifest.xml" }
            return ApkValidationReceipt(file.length(), count, manifestFound, verifiedBytes)
        }
    }
}
