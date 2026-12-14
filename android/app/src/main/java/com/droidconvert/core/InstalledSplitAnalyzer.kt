package com.droidconvert.core

import java.io.File
import java.util.zip.ZipFile

data class SplitComponentReport(
    val fileName: String,
    val splitName: String,
    val bytes: Long,
    val hasManifest: Boolean,
    val dexCount: Int,
    val nativeAbis: Set<String>,
    val category: String,
    val issue: String? = null
)

data class InstalledSplitAnalysis(
    val packageName: String,
    val versionCode: Long,
    val components: List<SplitComponentReport>,
    val missingComponents: List<String>,
    val canProduceUniversalApk: Boolean,
    val limitation: String
) {
    fun toUserReport(): String = buildString {
        appendLine("Package: $packageName")
        appendLine("Version code: $versionCode")
        appendLine("Components found: ${components.size}")
        components.forEachIndexed { index, component ->
            appendLine()
            appendLine("${index + 1}. ${component.fileName}")
            appendLine("   Split: ${component.splitName}")
            appendLine("   Type: ${component.category}")
            appendLine("   Size: ${component.bytes} bytes")
            appendLine("   Manifest: ${if (component.hasManifest) "present" else "MISSING"}")
            appendLine("   DEX files: ${component.dexCount}")
            appendLine("   Native ABIs: ${component.nativeAbis.sorted().joinToString().ifBlank { "none detected" }}")
            component.issue?.let { appendLine("   Problem: $it") }
        }
        if (missingComponents.isNotEmpty()) {
            appendLine()
            appendLine("Missing component metadata:")
            missingComponents.forEach { appendLine("• $it") }
        }
        appendLine()
        appendLine("Universal APK reconstruction: NOT SAFE FROM INSTALLED SPLITS")
        appendLine(limitation)
        appendLine("Alternative: export the complete .apks set for split-aware installation, or provide the original .aab / an APK Set containing universal.apk.")
    }
}

object InstalledSplitAnalyzer {
    fun analyze(item: InstalledPackage): InstalledSplitAnalysis {
        val components = mutableListOf<SplitComponentReport>()
        val missing = mutableListOf<String>()
        val paths = item.allApkPaths
        if (item.splitApkNames.size != item.splitApkPaths.size) {
            missing += "Android returned ${item.splitApkPaths.size} split paths but ${item.splitApkNames.size} split names."
        }
        paths.forEachIndexed { index, path ->
            val file = File(path)
            val splitName = if (index == 0) "base" else item.splitApkNames.getOrNull(index - 1) ?: "unknown-split-${index}"
            if (!file.isFile || !file.canRead()) {
                missing += "$splitName: file missing or unreadable at $path"
                return@forEachIndexed
            }
            try {
                ZipFile(file).use { apk ->
                    val names = apk.entries().asSequence().map { it.name }.toList()
                    val hasManifest = names.any { it.equals("AndroidManifest.xml", true) }
                    val dexCount = names.count { Regex("(^|/)classes(\\d*)\\.dex$", RegexOption.IGNORE_CASE).matches(it) }
                    val abis = names.mapNotNull { name ->
                        val parts = name.split('/')
                        if (parts.size >= 3 && parts[0] == "lib" && parts.last().endsWith(".so", true)) parts[1] else null
                    }.toSet()
                    val issue = when {
                        !hasManifest -> "AndroidManifest.xml is missing."
                        index == 0 && dexCount == 0 -> "Base APK contains no DEX bytecode."
                        else -> null
                    }
                    if (issue != null) missing += "$splitName: $issue"
                    components += SplitComponentReport(
                        file.name, splitName, file.length(), hasManifest, dexCount, abis,
                        classify(splitName, index), issue
                    )
                }
            } catch (error: Exception) {
                missing += "$splitName: cannot read APK container (${error.message ?: "invalid ZIP"})."
            }
        }

        val limitation = if (item.isSplitPackage) {
            "PackageManager exposes the installed base and split APK files, but it does not expose the original App Bundle module graph, bundle configuration, resource merge instructions, or feature-fusion declarations. These are required to safely rebuild a standalone universal APK. Repacking these split files would not merge resources or manifests and would produce an unreliable package."
        } else {
            "This installation has one APK component. It can be exported byte-for-byte as a standalone APK; no reconstruction is required."
        }
        return InstalledSplitAnalysis(
            item.packageName, item.versionCode, components, missing,
            canProduceUniversalApk = !item.isSplitPackage && missing.isEmpty(),
            limitation
        )
    }

    private fun classify(name: String, index: Int): String {
        if (index == 0) return "Base APK"
        val normalized = name.lowercase()
        return when {
            normalized.contains("config.") && normalized.contains("abi") -> "ABI configuration split"
            normalized.contains("config.") && Regex("config\\.(arm|x86|mips)").containsMatchIn(normalized) -> "ABI configuration split"
            normalized.contains("config.") && Regex("config\\.(ldpi|mdpi|hdpi|xhdpi|xxhdpi|xxxhdpi)").containsMatchIn(normalized) -> "Density configuration split"
            normalized.contains("config.") && Regex("config\\.[a-z]{2}([_-][a-z]{2})?").containsMatchIn(normalized) -> "Language configuration split"
            normalized.startsWith("config.") -> "Configuration split"
            else -> "Feature / install-time split (requires bundle metadata to classify)"
        }
    }
}
