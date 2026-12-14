package com.droidconvert.core

import java.io.File
import java.security.MessageDigest
import java.util.zip.ZipFile

data class InstalledComponentEntry(
    val componentId: String,
    val componentName: String,
    val componentType: String,
    val originalPath: String?,
    val originalFileName: String?,
    val fileSize: Long,
    val sha256: String?,
    val packageName: String,
    val versionCode: Long,
    val nativeAbis: List<String>,
    val density: String?,
    val language: String?,
    val dexCount: Int,
    val hasResourcesTable: Boolean,
    val manifestPresent: Boolean,
    val extractionStatus: String,
    val validationStatus: String,
    val diagnostic: String? = null
)

data class ComponentDependencyEdge(
    val fromComponentId: String,
    val toComponentId: String,
    val relationship: String,
    val evidence: String
)

data class InstalledComponentInventory(
    val packageName: String,
    val versionCode: Long,
    val components: List<InstalledComponentEntry>,
    val dependencyGraph: List<ComponentDependencyEdge>,
    val findings: List<String>,
    val unresolvedDependencies: List<String>
) {
    val isComplete: Boolean
        get() = components.any { it.componentId == "base" } &&
            components.isNotEmpty() &&
            findings.isEmpty() &&
            components.all {
                it.extractionStatus == "AVAILABLE" && it.validationStatus == "VALID" &&
                    !it.sha256.isNullOrBlank()
            }

    fun toUserReport(): String = buildString {
        appendLine("Package: $packageName")
        appendLine("Version code: $versionCode")
        appendLine("Components: ${components.size}")
        components.forEach { component ->
            appendLine("- ${component.componentName} [${component.componentType}]")
            appendLine("  Path: ${component.originalPath ?: "not exposed"}")
            appendLine("  Bytes: ${component.fileSize}; SHA-256: ${component.sha256 ?: "not calculated"}")
            appendLine("  Extraction: ${component.extractionStatus}; validation: ${component.validationStatus}")
            appendLine("  ABI: ${component.nativeAbis.joinToString().ifBlank { "none detected" }}; density: ${component.density ?: "not identified"}; language: ${component.language ?: "not identified"}")
            component.diagnostic?.let { appendLine("  Diagnostic: $it") }
        }
        findings.forEach { appendLine("Finding: $it") }
        unresolvedDependencies.forEach { appendLine("Unresolved dependency: $it") }
    }
}

/**
 * Inventories the exact APK paths exposed by PackageManager. A missing/unreadable path
 * is reported as an access/inventory finding; the engine never infers that Android
 * did not install a component merely because DroidConvert cannot currently read it.
 *
 * PackageManager exposes the installed split set, not the original AAB module dependency
 * graph. The graph therefore records only the evidenced base-to-installed-split relation.
 */
object InstalledComponentInventoryEngine {
    fun inspect(item: InstalledPackage): InstalledComponentInventory {
        val findings = mutableListOf<String>()
        if (item.splitApkNames.size != item.splitApkPaths.size) {
            findings += "PackageManager returned ${item.splitApkPaths.size} split paths but ${item.splitApkNames.size} split names; the mapping is incomplete."
        }

        val components = item.allApkPaths.mapIndexed { index, path ->
            val file = File(path)
            val name = if (index == 0) "base" else
                item.splitApkNames.getOrNull(index - 1) ?: "unknown-split-${index}"
            inspectFile(item, name, file, index == 0).also { entry ->
                if (entry.extractionStatus != "AVAILABLE") {
                    findings += "${entry.componentName}: ${entry.diagnostic ?: entry.extractionStatus}."
                } else if (entry.validationStatus != "VALID") {
                    findings += "${entry.componentName}: ${entry.diagnostic ?: "APK validation failed"}."
                }
            }
        }.toMutableList()

        // Preserve split names even when Android reports no corresponding source path.
        if (item.splitApkNames.size > item.splitApkPaths.size) {
            item.splitApkNames.drop(item.splitApkPaths.size).forEach { splitName ->
                val classification = classify(splitName)
                components += InstalledComponentEntry(
                    componentId = splitName,
                    componentName = splitName,
                    componentType = classification.type,
                    originalPath = null,
                    originalFileName = null,
                    fileSize = 0L,
                    sha256 = null,
                    packageName = item.packageName,
                    versionCode = item.versionCode,
                    nativeAbis = emptyList(),
                    density = classification.density,
                    language = classification.language,
                    dexCount = 0,
                    hasResourcesTable = false,
                    manifestPresent = false,
                    extractionStatus = "NOT_EXPOSED_BY_PACKAGE_MANAGER",
                    validationStatus = "NOT_CHECKED",
                    diagnostic = "A split name was reported without a matching splitSourceDirs path."
                )
                findings += "$splitName: PackageManager reported the name without a matching splitSourceDirs path."
            }
        }

        val edges = components.filter { it.componentId != "base" }.map {
            ComponentDependencyEdge(
                fromComponentId = "base",
                toComponentId = it.componentId,
                relationship = "installed-with-base",
                evidence = "ApplicationInfo splitSourceDirs and PackageInfo splitNames"
            )
        }
        return InstalledComponentInventory(
            packageName = item.packageName,
            versionCode = item.versionCode,
            components = components,
            dependencyGraph = edges,
            findings = findings.distinct(),
            unresolvedDependencies = if (item.isSplitPackage) {
                listOf("The original App Bundle module dependency graph and on-demand delivery declarations are not exposed by PackageManager.")
            } else emptyList()
        )
    }

    private fun inspectFile(item: InstalledPackage, splitName: String, file: File, isBase: Boolean): InstalledComponentEntry {
        val classification = if (isBase) Classification("BASE_APK", null, null) else classify(splitName)
        if (!file.exists() || !file.isFile) {
            return emptyEntry(item, splitName, file, classification, "MISSING", "NOT_CHECKED",
                "PackageManager-reported path does not currently exist; this does not prove the split was never installed.")
        }
        if (!file.canRead()) {
            return emptyEntry(item, splitName, file, classification, "UNREADABLE", "NOT_CHECKED",
                "The file exists but the app process cannot read it; an authorized access adapter may be required.")
        }

        return try {
            var manifest = false
            var resources = false
            var dex = 0
            val abis = linkedSetOf<String>()
            ZipFile(file).use { zip ->
                val entries = zip.entries()
                while (entries.hasMoreElements()) {
                    val name = entries.nextElement().name
                    if (name == "AndroidManifest.xml") manifest = true
                    if (name == "resources.arsc") resources = true
                    if (Regex("(^|/)classes(\\d*)\\.dex$", RegexOption.IGNORE_CASE).matches(name)) dex++
                    val parts = name.split('/')
                    if (parts.size >= 3 && parts[0] == "lib" && parts.last().endsWith(".so", true)) {
                        abis += parts[1]
                    }
                }
            }
            val digest = sha256(file)
            val validation = if (file.length() > 0L && manifest) "VALID" else "INVALID"
            val diagnostic = when {
                file.length() <= 0L -> "APK component is empty."
                !manifest -> "AndroidManifest.xml is missing."
                else -> null
            }
            InstalledComponentEntry(
                componentId = if (isBase) "base" else splitName,
                componentName = splitName,
                componentType = classification.type,
                originalPath = file.absolutePath,
                originalFileName = file.name,
                fileSize = file.length(),
                sha256 = digest,
                packageName = item.packageName,
                versionCode = item.versionCode,
                nativeAbis = abis.sorted(),
                density = classification.density,
                language = classification.language,
                dexCount = dex,
                hasResourcesTable = resources,
                manifestPresent = manifest,
                extractionStatus = "AVAILABLE",
                validationStatus = validation,
                diagnostic = diagnostic
            )
        } catch (error: Exception) {
            emptyEntry(item, splitName, file, classification, "AVAILABLE", "INVALID_ARCHIVE",
                "The source file is readable but its APK/ZIP structure could not be inspected: ${error.message ?: error.javaClass.simpleName}.")
        }
    }

    private fun emptyEntry(
        item: InstalledPackage,
        splitName: String,
        file: File,
        classification: Classification,
        extraction: String,
        validation: String,
        diagnostic: String
    ) = InstalledComponentEntry(
        componentId = if (splitName == "base") "base" else splitName,
        componentName = splitName,
        componentType = classification.type,
        originalPath = file.absolutePath,
        originalFileName = file.name,
        fileSize = file.takeIf { it.isFile }?.length() ?: 0L,
        sha256 = null,
        packageName = item.packageName,
        versionCode = item.versionCode,
        nativeAbis = emptyList(),
        density = classification.density,
        language = classification.language,
        dexCount = 0,
        hasResourcesTable = false,
        manifestPresent = false,
        extractionStatus = extraction,
        validationStatus = validation,
        diagnostic = diagnostic
    )

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().buffered().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private data class Classification(val type: String, val density: String?, val language: String?)

    private fun classify(name: String): Classification {
        val normalized = name.lowercase()
        val density = Regex("(ldpi|mdpi|hdpi|xhdpi|xxhdpi|xxxhdpi)").find(normalized)?.value
        if (normalized.contains("config.") && density != null) {
            return Classification("DENSITY_CONFIGURATION_SPLIT", density, null)
        }
        val abi = listOf("arm64_v8a", "armeabi_v7a", "armeabi", "x86_64", "x86", "mips")
            .firstOrNull { normalized.contains(it) }
        if (normalized.contains("config.") && abi != null) {
            return Classification("ABI_CONFIGURATION_SPLIT", null, null)
        }
        val language = Regex("""config\.((?:[a-z]{2,3})(?:[-_](?:r)?[a-z0-9]{2,8})?|b\+[a-z]{2,3}(?:\+[a-z0-9]+)*)""")
            .find(normalized)?.groupValues?.getOrNull(1)
        if (language != null) return Classification("LANGUAGE_CONFIGURATION_SPLIT", null, language)
        if (normalized.startsWith("config.")) return Classification("CONFIGURATION_SPLIT", null, null)
        return Classification("DYNAMIC_FEATURE_OR_UNKNOWN_SPLIT", null, null)
    }
}
