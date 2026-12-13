package com.droidconvert.core

import java.io.File
import java.io.OutputStream
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

data class BatchApkPackage(val packageName: String, val label: String, val apkFiles: List<File>)
data class BatchArchiveReceipt(val packageCount: Int, val componentCount: Int, val bytesWritten: Long, val sha256ByEntry: Map<String, String>)

/** Packages multiple installed apps into a single ZIP without modifying APK bytes. */
object BatchApkArchiveBuilder {
    fun write(packages: List<BatchApkPackage>, destination: OutputStream, control: ExportControl = ExportControl()): BatchArchiveReceipt {
        require(packages.isNotEmpty()) { "Select at least one application" }
        require(packages.map { it.packageName }.distinct().size == packages.size) { "Duplicate package IDs are not allowed" }
        packages.forEach { app ->
            require(app.packageName.matches(Regex("[A-Za-z0-9_]+(\\.[A-Za-z0-9_]+)+"))) { "Invalid package ID: ${app.packageName}" }
            require(app.apkFiles.isNotEmpty()) { "Application ${app.packageName} has no APK components" }
            require(app.apkFiles.all { it.isFile && it.canRead() }) { "An APK component for ${app.packageName} is unreadable" }
        }
        val hashes = linkedMapOf<String, String>()
        val manifestApps = mutableListOf<String>()
        var total = 0L
        val expectedBytes = packages.sumOf { app -> app.apkFiles.sumOf { it.length() } }
        ZipOutputStream(destination.buffered()).use { zip ->
            packages.sortedBy { it.packageName }.forEach { app ->
                val components = mutableListOf<String>()
                app.apkFiles.forEachIndexed { index, file ->
                    val name = if (index == 0) "base.apk" else "splits/${safeName(file.nameWithoutExtension)}_${index}.apk"
                    val entryName = "packages/${app.packageName}/$name"
                    require(!hashes.containsKey(entryName)) { "Duplicate archive entry: $entryName" }
                    val digest = MessageDigest.getInstance("SHA-256")
                    var size = 0L
                    zip.putNextEntry(ZipEntry(entryName))
                    file.inputStream().buffered().use { input ->
                        val buffer = ByteArray(64 * 1024)
                        while (true) {
                            control.checkCancelled()
                            val count = input.read(buffer)
                            if (count < 0) break
                            zip.write(buffer, 0, count)
                            digest.update(buffer, 0, count)
                            size += count
                            control.report(total + size, expectedBytes, "Adding ${app.packageName}/${file.name}")
                        }
                    }
                    zip.closeEntry()
                    total += size
                    val hash = digest.digest().toHex()
                    hashes[entryName] = hash
                    components += """{"path":"$entryName","size":$size,"sha256":"$hash"}"""
                }
                manifestApps += """{"packageName":"${jsonEscape(app.packageName)}","label":"${jsonEscape(app.label)}","components":[${components.joinToString(",")}]}"""
            }
            control.checkCancelled()
            control.report(expectedBytes, expectedBytes, "Finalizing batch archive")
            zip.putNextEntry(ZipEntry("droidconvert-batch-manifest.json"))
            zip.write("""{"format":"droidconvert-batch-v1","applications":[${manifestApps.joinToString(",")}]}""".toByteArray(Charsets.UTF_8))
            zip.closeEntry()
            zip.finish()
        }
        return BatchArchiveReceipt(packages.size, hashes.size, total, hashes)
    }

    private fun safeName(value: String): String {
        val cleaned = value.replace(Regex("[^A-Za-z0-9._-]"), "_").take(80)
        return cleaned.ifBlank { "split" }
    }
    private fun jsonEscape(value: String): String = buildString {
        value.forEach { c ->
            when (c) {
                '\\' -> append("\\\\")
                '"' -> append("\\\"")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\t' -> append("\\t")
                else -> if (c.code < 0x20) append("\\u%04x".format(c.code)) else append(c)
            }
        }
    }
    private fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }
}
