package com.droidconvert.core

import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import java.io.File
import java.security.MessageDigest
import java.util.zip.ZipInputStream

data class UniversalApkExtractionReceipt(
    val bytes: Long,
    val sha256: String,
    val packageName: String,
    val versionCode: Long
)

/**
 * Android-side path for APK Sets that already contain a genuine universal.apk.
 * This extracts that APK unchanged; it does not attempt to merge device-targeted splits.
 */
object ApkSetUniversalExtractor {
    private const val MAX_UNIVERSAL_APK_BYTES = 2L * 1024L * 1024L * 1024L
    private const val DISK_RESERVE_BYTES = 32L * 1024L * 1024L
    fun extract(
        context: Context,
        source: Uri,
        destination: Uri,
        control: ExportControl = ExportControl()
    ): UniversalApkExtractionReceipt {
        val temp = File.createTempFile("droidconvert-universal-", ".apk", context.cacheDir)
        try {
            var found = false
            context.contentResolver.openInputStream(source)?.use { raw ->
                ZipInputStream(raw.buffered()).use { zip ->
                    while (true) {
                        control.checkCancelled()
                        val entry = zip.nextEntry ?: break
                        if (entry.name == "universal.apk" && !entry.isDirectory) {
                            check(!found) { "APK Set contains more than one root universal.apk entry." }
                            val available = context.cacheDir.usableSpace
                            val allowed = minOf(MAX_UNIVERSAL_APK_BYTES, (available - DISK_RESERVE_BYTES).coerceAtLeast(0L))
                            require(allowed > 0L) { "Insufficient temporary storage to safely extract universal.apk." }
                            temp.outputStream().buffered().use { output ->
                                val buffer = ByteArray(64 * 1024)
                                var copied = 0L
                                while (true) {
                                    control.checkCancelled()
                                    val read = zip.read(buffer)
                                    if (read < 0) break
                                    copied += read
                                    require(copied <= allowed) {
                                        "universal.apk exceeds the safe extraction limit or available temporary storage."
                                    }
                                    output.write(buffer, 0, read)
                                }
                                output.flush()
                            }
                            found = true
                        }
                        zip.closeEntry()
                    }
                }
            } ?: error("Cannot read the selected APK Set.")
            check(found) {
                "This APK Set does not contain universal.apk. Device-targeted base/configuration/feature splits cannot be safely merged on-device. Provide the original .aab or export the complete split set."
            }

            ApkSourceValidator.validate(temp, requireManifest = true)
            val dexCount = java.util.zip.ZipFile(temp).use { apk ->
                apk.entries().asSequence().count {
                    Regex("(^|/)classes(\\d*)\\.dex$", RegexOption.IGNORE_CASE).matches(it.name)
                }
            }
            check(dexCount > 0) { "Extracted universal.apk contains no DEX bytecode." }

            @Suppress("DEPRECATION")
            val flags = if (Build.VERSION.SDK_INT >= 28) {
                PackageManager.GET_SIGNING_CERTIFICATES
            } else {
                PackageManager.GET_SIGNATURES
            }
            @Suppress("DEPRECATION")
            val info = context.packageManager.getPackageArchiveInfo(temp.absolutePath, flags)
                ?: error("Android PackageManager could not parse the extracted APK manifest and package metadata.")
            val signerPresent = if (Build.VERSION.SDK_INT >= 28) {
                info.signingInfo?.apkContentsSigners?.isNotEmpty() == true
            } else {
                info.signatures?.isNotEmpty() == true
            }
            check(signerPresent) { "Android PackageManager did not return a signing certificate for the extracted APK." }

            val receipt = ApkExporter.export(temp, destination, context.contentResolver, control)
            return UniversalApkExtractionReceipt(
                receipt.bytes, receipt.sha256, info.packageName,
                if (Build.VERSION.SDK_INT >= 28) info.longVersionCode else info.versionCode.toLong()
            )
        } finally {
            runCatching { temp.delete() }
        }
    }
}
