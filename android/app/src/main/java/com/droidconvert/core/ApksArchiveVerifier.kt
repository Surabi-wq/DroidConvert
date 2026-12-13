package com.droidconvert.core

import java.io.InputStream
import java.io.ByteArrayOutputStream
import java.security.MessageDigest
import java.util.zip.ZipInputStream

data class ArchiveVerificationReceipt(
    val verifiedComponents: Int,
    val verifiedBytes: Long,
    val sha256ByEntry: Map<String, String>
)

/** Verifies that the exported ZIP contains the exact APK component bytes recorded by the builder. */
object ApksArchiveVerifier {
    fun verify(input: InputStream, expected: ArchiveReceipt): ArchiveVerificationReceipt {
        val actual = linkedMapOf<String, String>()
        var totalBytes = 0L
        var manifestSeen = false
        var manifestText = ""

        ZipInputStream(input.buffered()).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                require(!entry.isDirectory) { "Unexpected directory entry: ${entry.name}" }
                when {
                    entry.name == "droidconvert-manifest.json" -> {
                        require(!manifestSeen) { "Duplicate archive manifest" }
                        manifestSeen = true
                        val manifest = ByteArrayOutputStream()
                        val buffer = ByteArray(8 * 1024)
                        while (true) {
                            val count = zip.read(buffer)
                            if (count < 0) break
                            require(manifest.size() + count <= 1024 * 1024) { "Archive manifest is unexpectedly large" }
                            manifest.write(buffer, 0, count)
                        }
                        manifestText = manifest.toByteArray().toString(Charsets.UTF_8)
                    }
                    entry.name in expected.sha256ByEntry -> {
                        require(!actual.containsKey(entry.name)) { "Duplicate APK component entry" }
                        val digest = MessageDigest.getInstance("SHA-256")
                        val buffer = ByteArray(64 * 1024)
                        var size = 0L
                        while (true) {
                            val count = zip.read(buffer)
                            if (count < 0) break
                            digest.update(buffer, 0, count)
                            size += count
                        }
                        totalBytes += size
                        actual[entry.name] = digest.digest().toHex()
                    }
                    else -> error("Unexpected archive entry: ${entry.name}")
                }
                zip.closeEntry()
            }
        }

        require(manifestSeen) { "Archive manifest is missing" }
        require(actual.keys == expected.sha256ByEntry.keys) { "Archive component set does not match export receipt" }
        actual.forEach { (path, hash) ->
            require(hash == expected.sha256ByEntry[path]) { "APK component verification failed: $path" }
            require(manifestText.contains("\"path\":\"$path\"")) { "Manifest is missing component: $path" }
            require(manifestText.contains("\"sha256\":\"$hash\"")) { "Manifest hash mismatch: $path" }
        }
        return ArchiveVerificationReceipt(actual.size, totalBytes, actual)
    }

    private fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }
}
