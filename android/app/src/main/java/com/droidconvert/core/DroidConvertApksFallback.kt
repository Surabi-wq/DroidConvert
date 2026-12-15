package com.droidconvert.core

import org.json.JSONObject
import java.io.File
import java.security.MessageDigest
import java.util.zip.ZipFile

/**
 * Strict fallback for DroidConvert's own APKS container when bundletool toc.pb is absent.
 * This is not a generic ZIP heuristic: the private manifest, exact APK inventory, sizes,
 * SHA-256 digests and each extracted APK are all verified before use.
 */
internal object DroidConvertApksFallback {
    fun extract(archive: File, destination: File): List<File> {
        require(destination.exists() || destination.mkdirs()) { "Cannot create alternate APKS extraction directory." }
        return ZipFile(archive).use { zip ->
            val manifestEntry = zip.getEntry("droidconvert-manifest.json")
                ?: error("Unsupported APKS layout: no bundletool toc.pb or recognized DroidConvert manifest.")
            val manifest = zip.getInputStream(manifestEntry).buffered().use { input ->
                val bytes = input.readBytes()
                require(bytes.size <= 1024 * 1024) { "APKS manifest exceeds the 1 MiB limit." }
                JSONObject(bytes.toString(Charsets.UTF_8))
            }
            require(manifest.optString("format") == "droidconvert-apks-v1") {
                "Unsupported DroidConvert APKS manifest version."
            }
            val entries = manifest.optJSONArray("components")
                ?: error("APKS manifest has no component inventory.")
            require(entries.length() in 1..512) { "APKS component count is invalid." }
            val declared = linkedSetOf<String>()
            val output = mutableListOf<File>()
            for (index in 0 until entries.length()) {
                val component = entries.getJSONObject(index)
                val path = component.getString("path")
                require(path == "base.apk" || (
                    path.startsWith("splits/") && path.endsWith(".apk") &&
                        !path.startsWith("/") && !path.split('/').contains("..")
                )) { "Unsafe component path in APKS manifest: $path" }
                require(declared.add(path)) { "Duplicate component path in APKS manifest: $path" }
                val entry = zip.getEntry(path) ?: error("APKS component is missing: $path")
                val target = File(destination, if (path == "base.apk") "base.apk" else "component-$index.apk")
                val digest = MessageDigest.getInstance("SHA-256")
                var copied = 0L
                zip.getInputStream(entry).buffered().use { input ->
                    target.outputStream().buffered().use { out ->
                        val buffer = ByteArray(64 * 1024)
                        while (true) {
                            val count = input.read(buffer)
                            if (count < 0) break
                            out.write(buffer, 0, count)
                            digest.update(buffer, 0, count)
                            copied += count
                        }
                    }
                }
                val actualHash = digest.digest().joinToString("") { "%02x".format(it) }
                require(copied == component.getLong("size") &&
                    actualHash == component.getString("sha256")) {
                    "APKS component integrity check failed: $path"
                }
                output += target
            }
            val actualApks = zip.entries().asSequence()
                .filter { !it.isDirectory && it.name.endsWith(".apk", true) }
                .map { it.name }.toSet()
            require(actualApks == declared) {
                "APKS archive contains undeclared or missing APK entries."
            }
            require(output.any { it.name == "base.apk" }) { "APKS archive is missing Base APK." }
            output
        }
    }
}
