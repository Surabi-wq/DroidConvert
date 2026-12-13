package com.droidconvert.core

import java.io.File
import java.util.zip.ZipFile

data class ApkValidationReceipt(
    val fileBytes: Long,
    val entryCount: Int,
    val hasAndroidManifest: Boolean
)

/**
 * Performs a lightweight container validation before export.
 * This checks APK ZIP structure and the base manifest entry; it does not
 * cryptographically verify APK signing certificates or application behavior.
 */
object ApkSourceValidator {
    fun validate(file: File, requireManifest: Boolean = false): ApkValidationReceipt {
        require(file.isFile && file.canRead()) { "APK component is missing or unreadable: ${file.name}" }
        require(file.length() > 0L) { "APK component is empty: ${file.name}" }

        ZipFile(file).use { zip ->
            val names = HashSet<String>()
            var count = 0
            var manifestFound = false
            val entries = zip.entries()
            while (entries.hasMoreElements()) {
                val entry = entries.nextElement()
                require(names.add(entry.name)) { "APK contains a duplicate ZIP entry: ${entry.name}" }
                if (!entry.isDirectory) count++
                if (entry.name == "AndroidManifest.xml" && !entry.isDirectory) {
                    require(entry.size > 0L) { "APK AndroidManifest.xml is empty" }
                    manifestFound = true
                }
            }
            require(count > 0) { "APK contains no file entries: ${file.name}" }
            if (requireManifest) require(manifestFound) { "Base APK is missing AndroidManifest.xml" }
            return ApkValidationReceipt(file.length(), count, manifestFound)
        }
    }
}
