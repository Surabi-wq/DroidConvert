package com.droidconvert.core

import java.io.File
import java.io.OutputStream
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

data class ApkArchiveInput(val role: String, val file: File)
data class ArchiveReceipt(val bytesWritten: Long, val components: Int, val sha256ByEntry: Map<String, String>)

/** Creates an APKS-style ZIP container with original APK bytes; it does not merge or resign APKs. */
object ApksArchiveBuilder {
    fun write(inputs: List<ApkArchiveInput>, destination: OutputStream, control: ExportControl = ExportControl()): ArchiveReceipt {
        require(inputs.isNotEmpty()) { "At least one APK component is required" }
        require(inputs.count { it.role == "base" } == 1) { "Exactly one base APK is required" }
        require(inputs.map { it.role }.distinct().size == inputs.size) { "Component roles must be unique" }
        inputs.forEach { input -> ApkSourceValidator.validate(input.file, requireManifest = input.role == "base") }

        val digests = linkedMapOf<String, String>()
        val manifestItems = mutableListOf<String>()
        var total = 0L
        val expectedBytes = inputs.sumOf { it.file.length() }
        ZipOutputStream(destination.buffered()).use { zip ->
            inputs.forEach { input ->
                val entryName = if (input.role == "base") "base.apk" else "splits/" + safeName(input.role) + ".apk"
                require(!digests.containsKey(entryName)) { "Duplicate archive entry" }
                val digest = MessageDigest.getInstance("SHA-256")
                var size = 0L
                zip.putNextEntry(ZipEntry(entryName))
                input.file.inputStream().buffered().use { stream ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        control.checkCancelled()
                        val n = stream.read(buffer)
                        if (n < 0) break
                        zip.write(buffer, 0, n)
                        digest.update(buffer, 0, n)
                        size += n
                        control.report(total + size, expectedBytes, "Adding ${input.file.name}")
                    }
                }
                zip.closeEntry()
                total += size
                val hash = digest.digest().joinToString("") { "%02x".format(it) }
                digests[entryName] = hash
                manifestItems += """{"path":"$entryName","size":$size,"sha256":"$hash"}"""
            }
            control.checkCancelled()
            control.report(expectedBytes, expectedBytes, "Finalizing archive")
            zip.putNextEntry(ZipEntry("droidconvert-manifest.json"))
            zip.write("""{"format":"droidconvert-apks-v1","components":[${manifestItems.joinToString(",")}]}""".toByteArray(Charsets.UTF_8))
            zip.closeEntry()
            zip.finish()
        }
        return ArchiveReceipt(total, inputs.size, digests)
    }

    private fun safeName(value: String): String {
        require(value.matches(Regex("[A-Za-z0-9._-]{1,100}"))) { "Unsafe split component name" }
        return value
    }
}
