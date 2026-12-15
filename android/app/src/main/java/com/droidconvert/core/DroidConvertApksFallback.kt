package com.droidconvert.core

import org.json.JSONObject
import java.io.File
import java.security.MessageDigest
import java.util.Locale
import java.util.zip.ZipFile

/**
 * Strict fallback for DroidConvert APKS containers. V1 is retained for backward compatibility;
 * V2 carries targeting metadata and filters configuration splits for the receiving device.
 */
internal object DroidConvertApksFallback {
    fun extract(
        archive: File,
        destination: File,
        supportedAbis: List<String> = emptyList(),
        densityDpi: Int = 0,
        locales: List<String> = emptyList()
    ): List<File> {
        require(destination.exists() || destination.mkdirs()) { "Cannot create alternate APKS extraction directory." }
        return ZipFile(archive).use { zip ->
            val manifestEntry = zip.getEntry("droidconvert-manifest.json")
                ?: error("Unsupported APKS layout: no bundletool toc.pb or recognized DroidConvert manifest.")
            val manifest = zip.getInputStream(manifestEntry).buffered().use { input ->
                val bytes = input.readBytes()
                require(bytes.size <= 1024 * 1024) { "APKS manifest exceeds the 1 MiB limit." }
                JSONObject(bytes.toString(Charsets.UTF_8))
            }
            val format = manifest.optString("format")
            require(format == "droidconvert-apks-v1" || format == "droidconvert-apks-v2") {
                "Unsupported DroidConvert APKS manifest version."
            }
            val v2 = format == "droidconvert-apks-v2"
            val entries = manifest.optJSONArray("components")
                ?: error("APKS manifest has no component inventory.")
            require(entries.length() in 1..512) { "APKS component count is invalid." }

            val declared = linkedSetOf<String>()
            val metadata = (0 until entries.length()).map { index ->
                val component = entries.getJSONObject(index)
                val path = component.getString("path")
                require(path == "base.apk" || (
                    path.startsWith("splits/") && path.endsWith(".apk") &&
                        !path.startsWith("/") && !path.split('/').contains("..")
                )) { "Unsafe component path in APKS manifest: $path" }
                require(declared.add(path)) { "Duplicate component path in APKS manifest: $path" }
                component
            }
            val actualApks = zip.entries().asSequence()
                .filter { !it.isDirectory && it.name.endsWith(".apk", true) }
                .map { it.name }.toSet()
            require(actualApks == declared) { "APKS archive contains undeclared or missing APK entries." }
            require(declared.contains("base.apk")) { "APKS archive is missing Base APK." }

            val selected = if (v2) selectForDevice(metadata, supportedAbis, densityDpi, locales) else metadata
            require(selected.any { it.getString("path") == "base.apk" }) { "Device targeting removed the required base APK." }
            val output = mutableListOf<File>()
            for ((index, component) in selected.withIndex()) {
                val path = component.getString("path")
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
            output
        }
    }

    private fun selectForDevice(
        entries: List<JSONObject>,
        supportedAbis: List<String>,
        densityDpi: Int,
        locales: List<String>
    ): List<JSONObject> {
        val base = entries.filter { it.getString("path") == "base.apk" }
        val splits = entries.filter { it.getString("path") != "base.apk" }
        fun moduleKey(component: JSONObject): String {
            val split = component.optionalNonBlankString("splitName").orEmpty()
            return if (split.contains(".config.")) split.substringBefore(".config.") else ""
        }

        // Only config splits are ABI alternatives. Feature APKs can contain native
        // libraries too; they must remain installed, while their library ABIs are
        // checked against the receiving device instead of treating the feature as
        // a replaceable ABI split.
        val abiVariants = splits.filter { it.optString("kind") == "ABI" }
        val retainedModules = splits.filter { it.optString("kind") != "ABI" }
        val abiGroups = abiVariants.groupBy(::moduleKey)
        val selectedAbiVariants = abiGroups.values.flatMap { group ->
            val declared = group.flatMap { component ->
                val abis = component.optJSONArray("abis") ?: return@flatMap emptyList()
                (0 until abis.length()).map { abis.getString(it) }
            }.distinct()
            val chosen = supportedAbis.firstOrNull { it in declared }
            require(declared.isEmpty() || supportedAbis.isEmpty() || chosen != null) {
                "No compatible ABI variant is available for this device. Required variants: ${declared.joinToString()}."
            }
            group.filter { component ->
                val abis = component.optJSONArray("abis")
                val required = if (abis == null) emptyList() else
                    (0 until abis.length()).map { abis.getString(it) }
                required.isEmpty() || chosen == null || chosen in required
            }
        }
        (base + retainedModules).forEach { component ->
            val abis = component.optJSONArray("abis") ?: return@forEach
            val required = (0 until abis.length()).map { abis.getString(it) }
            require(required.isEmpty() || supportedAbis.isEmpty() || required.any { it in supportedAbis }) {
                val module = component.optString("splitName").ifBlank { "base APK" }
                "$module contains native libraries incompatible with this device."
            }
        }
        val abiCompatible = retainedModules + selectedAbiVariants

        // Density variants are selected independently for base/config and each feature module.
        // JSONObject.NULL can stringify to the literal "null" on Android. Never
        // use isNotBlank() alone for optional targeting metadata or ordinary
        // feature/ABI splits will be mistaken for density and language variants.
        val densityCandidates = abiCompatible.filter { it.optionalNonBlankString("density") != null }
        val densitySelected = when {
            densityDpi <= 0 -> densityCandidates
            else -> densityCandidates.groupBy(::moduleKey).values.mapNotNull { group ->
                val target = densityBucket(densityDpi)
                group.minByOrNull {
                    kotlin.math.abs(
                        densityValue(it.optionalNonBlankString("density").orEmpty()) -
                            densityValue(target)
                    )
                }
            }
        }

        val languageCandidates = abiCompatible.filter { it.optionalNonBlankString("language") != null }
        val languageSelected = if (locales.isEmpty()) {
            languageCandidates
        } else languageCandidates.filter { component ->
            val language = canonicalLanguage(component.optionalNonBlankString("language").orEmpty())
            locales.any { locale -> canonicalLanguage(locale) == language }
        }
        val specialPaths = (densityCandidates + languageCandidates).map { it.getString("path") }.toSet()
        val retained = abiCompatible.filter { it.getString("path") !in specialPaths }
        return base + retained + densitySelected + languageSelected
    }

    private fun JSONObject.optionalNonBlankString(name: String): String? {
        if (!has(name) || isNull(name)) return null
        return optString(name).takeIf { it.isNotBlank() && it != "null" }
    }

    /** Android historically used "in" for Indonesian before the modern "id" code. */
    private fun canonicalLanguage(value: String): String {
        val normalized = value.replace('_', '-').lowercase(Locale.ROOT)
        val language = normalized.removePrefix("b+").substringBefore('+').substringBefore('-')
        return when (language) {
            "in" -> "id"
            "iw" -> "he"
            "ji" -> "yi"
            else -> language
        }
    }

    private fun densityBucket(dpi: Int): String = when {
        dpi <= 120 -> "ldpi"
        dpi <= 160 -> "mdpi"
        dpi <= 213 -> "tvdpi"
        dpi <= 240 -> "hdpi"
        dpi <= 320 -> "xhdpi"
        dpi <= 480 -> "xxhdpi"
        else -> "xxxhdpi"
    }

    private fun densityValue(value: String): Int = when (value.lowercase(Locale.ROOT)) {
        "ldpi" -> 120
        "mdpi" -> 160
        "tvdpi" -> 213
        "hdpi" -> 240
        "xhdpi" -> 320
        "xxhdpi" -> 480
        "xxxhdpi" -> 640
        else -> 160
    }
}
