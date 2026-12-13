package com.droidconvert.core

import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.security.MessageDigest
import java.util.zip.ZipInputStream

data class BatchArchiveVerification(val verifiedApplications: Int, val verifiedComponents: Int, val verifiedBytes: Long)

/** Streams a batch ZIP and checks exact component set and SHA-256 values against the builder receipt. */
object BatchApkArchiveVerifier {
    fun verify(input: InputStream, expected: BatchArchiveReceipt): BatchArchiveVerification {
        val actual = linkedMapOf<String, String>()
        var manifest: String? = null
        var total = 0L
        ZipInputStream(input.buffered()).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                require(!entry.isDirectory) { "Unexpected directory entry: ${entry.name}" }
                if (entry.name == "droidconvert-batch-manifest.json") {
                    require(manifest == null) { "Duplicate batch manifest" }
                    val out = ByteArrayOutputStream()
                    val buffer = ByteArray(8192)
                    while (true) {
                        val count = zip.read(buffer)
                        if (count < 0) break
                        require(out.size() + count <= 4 * 1024 * 1024) { "Batch manifest is too large" }
                        out.write(buffer, 0, count)
                    }
                    manifest = out.toByteArray().toString(Charsets.UTF_8)
                } else {
                    require(entry.name in expected.sha256ByEntry) { "Unexpected archive entry: ${entry.name}" }
                    require(!actual.containsKey(entry.name)) { "Duplicate archive entry: ${entry.name}" }
                    val digest = MessageDigest.getInstance("SHA-256")
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        val count = zip.read(buffer)
                        if (count < 0) break
                        digest.update(buffer, 0, count)
                        total += count
                    }
                    actual[entry.name] = digest.digest().joinToString("") { "%02x".format(it) }
                }
                zip.closeEntry()
            }
        }
        require(manifest != null) { "Batch manifest is missing" }
        require(actual.keys == expected.sha256ByEntry.keys) { "Archive component set does not match export receipt" }
        actual.forEach { (path, hash) ->
            require(hash == expected.sha256ByEntry[path]) { "SHA-256 verification failed: $path" }
            require(manifest.contains("\"path\":\"$path\"")) { "Manifest is missing component: $path" }
            require(manifest.contains("\"sha256\":\"$hash\"")) { "Manifest hash mismatch: $path" }
        }
        val appCount = actual.keys.map { it.substringAfter("packages/").substringBefore("/") }.distinct().size
        require(appCount == expected.packageCount) { "Application count mismatch in archive" }
        return BatchArchiveVerification(appCount, actual.size, total)
    }
}
