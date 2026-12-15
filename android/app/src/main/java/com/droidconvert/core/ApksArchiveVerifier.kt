package com.droidconvert.core

import java.io.InputStream
import java.io.ByteArrayOutputStream
import java.security.MessageDigest
import java.util.zip.ZipInputStream
import org.json.JSONObject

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
        var manifestJson: JSONObject? = null
        val actualSizes = linkedMapOf<String, Long>()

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
                        manifestJson = JSONObject(manifest.toByteArray().toString(Charsets.UTF_8))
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
                        actualSizes[entry.name] = size
                        actual[entry.name] = digest.digest().toHex()
                    }
                    else -> error("Unexpected archive entry: ${entry.name}")
                }
                zip.closeEntry()
            }
        }

        require(manifestSeen) { "Archive manifest is missing" }
        require(actual.keys == expected.sha256ByEntry.keys) { "Archive component set does not match export receipt" }

        // Parse the manifest as JSON. Serialized-string matching is brittle across
        // platform org.json implementations and can reject otherwise valid paths.
        val componentArray = manifestJson?.optJSONArray("components")
            ?: error("Archive manifest has no component inventory")
        val manifestComponents = linkedMapOf<String, Pair<String, Long>>()
        for (index in 0 until componentArray.length()) {
            val component = componentArray.getJSONObject(index)
            val path = component.getString("path")
            require(!manifestComponents.containsKey(path)) { "Duplicate component in archive manifest: $path" }
            manifestComponents[path] = component.getString("sha256") to component.getLong("size")
        }
        require(manifestComponents.keys == expected.sha256ByEntry.keys) {
            "Manifest component set does not match exported APK entries"
        }
        actual.forEach { (path, hash) ->
            require(hash == expected.sha256ByEntry[path]) { "APK component verification failed: $path" }
            require(manifestComponents[path]?.first == hash) { "Manifest hash mismatch: $path" }
            require(manifestComponents[path]?.second == actualSizes[path]) { "Manifest size mismatch: $path" }
        }
        return ArchiveVerificationReceipt(actual.size, totalBytes, actual)
    }

    private fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }
}
