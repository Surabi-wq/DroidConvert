package com.droidconvert.core

import org.json.JSONObject
import java.io.File
import java.io.OutputStream
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

data class ApkArchiveInput(val role: String, val file: File)
data class ArchiveReceipt(val bytesWritten: Long, val components: Int, val sha256ByEntry: Map<String, String>)

/**
 * Writes a portable DroidConvert APKS ZIP. Each APK remains byte-for-byte unchanged.
 * The manifest records split targeting metadata so a different device can select compatible components.
 */
object ApksArchiveBuilder {
    fun write(inputs: List<ApkArchiveInput>, destination: OutputStream, control: ExportControl = ExportControl(), sourceDevice: JSONObject = JSONObject()): ArchiveReceipt {
        require(inputs.isNotEmpty()) { "At least one APK component is required" }
        require(inputs.count { it.role == "base" } == 1) { "Exactly one base APK is required" }
        require(inputs.map { it.role }.distinct().size == inputs.size) { "Component roles must be unique" }
        inputs.forEach { input -> ApkSourceValidator.validate(input.file, requireManifest = true) }

        val digests = linkedMapOf<String, String>()
        val manifestItems = mutableListOf<JSONObject>()
        var total = 0L
        val expectedBytes = inputs.sumOf { it.file.length() }
        ZipOutputStream(destination.buffered()).use { zip ->
            inputs.forEach { input ->
                val entryName = if (input.role == "base") "base.apk" else "splits/" + safeName(input.role) + ".apk"
                require(!digests.containsKey(entryName)) { "Duplicate archive entry" }
                val targeting = inspectTargeting(input)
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
                manifestItems += JSONObject().apply {
                    put("path", entryName)
                    put("size", size)
                    put("sha256", hash)
                    put("splitName", targeting.splitName ?: JSONObject.NULL)
                    put("kind", targeting.kind)
                    put("abis", targeting.abis)
                    put("density", targeting.density ?: JSONObject.NULL)
                    put("language", targeting.language ?: JSONObject.NULL)
                }
            }
            control.checkCancelled()
            control.report(expectedBytes, expectedBytes, "Finalizing archive")
            val manifest = JSONObject().apply {
                put("format", "droidconvert-apks-v2")
                put("components", org.json.JSONArray(manifestItems))
                put("targetingMetadata", "abi,density,language,split")
                put("sourceScope", "installed-components-only")
                put("sourceDevice", sourceDevice)
            }
            zip.putNextEntry(ZipEntry("droidconvert-manifest.json"))
            zip.write(manifest.toString().toByteArray(Charsets.UTF_8))
            zip.closeEntry()
            zip.finish()
        }
        return ArchiveReceipt(total, inputs.size, digests)
    }

    private data class Targeting(val splitName: String?, val kind: String, val abis: List<String>, val density: String?, val language: String?)

    private fun inspectTargeting(input: ApkArchiveInput): Targeting {
        val split = if (input.role == "base") null else input.role.substringAfter("split_", input.role).substringAfter("_", input.role)
        val nativeAbis = ZipFile(input.file).use { zip ->
            val result = linkedSetOf<String>()
            val entries = zip.entries()
            while (entries.hasMoreElements()) {
                val parts = entries.nextElement().name.split('/')
                if (parts.size >= 3 && parts[0] == "lib" && parts.last().endsWith(".so")) result += parts[1]
            }
            result.toList()
        }
        val lower = (input.role + " " + (split ?: "")).lowercase()
        val abiTokens = listOf("arm64-v8a", "armeabi-v7a", "armeabi", "x86_64", "x86", "mips64", "mips")
        val declaredAbis = (nativeAbis + abiTokens.filter { token ->
            lower.contains(token) || lower.contains(token.replace('-', '_'))
        }).distinct()
        val density = Regex("(xxxhdpi|xxhdpi|xhdpi|hdpi|tvdpi|mdpi|ldpi)").find(lower)?.value
        val language = Regex("(?:^|[._-])([a-z]{2,3}(?:[-_][a-z]{2})?)(?:$|[._-])")
            .find(split?.lowercase() ?: "")?.groupValues?.getOrNull(1)
        val isConfigSplit = split?.startsWith("config.", true) == true ||
            split?.contains(".config.", ignoreCase = true) == true
        val kind = when {
            split == null -> "BASE"
            isConfigSplit && declaredAbis.isNotEmpty() -> "ABI"
            density != null -> "DENSITY"
            language != null -> "LANGUAGE"
            isConfigSplit -> "CONFIGURATION"
            else -> "FEATURE"
        }
        return Targeting(split, kind, declaredAbis, density, language)
    }

    private fun safeName(value: String): String {
        require(value.matches(Regex("[A-Za-z0-9._-]{1,100}"))) { "Unsafe split component name" }
        return value
    }
}
