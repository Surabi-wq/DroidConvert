package com.droidconvert.core

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import java.io.File
import java.security.MessageDigest
import java.util.zip.ZipFile

data class SplitComponentReport(
    val fileName: String,
    val splitName: String,
    val bytes: Long,
    val hasManifest: Boolean,
    val dexCount: Int,
    val hasResourcesTable: Boolean,
    val assetCount: Int,
    val nativeAbis: Set<String>,
    val packageName: String?,
    val versionCode: Long?,
    val signerSha256: String?,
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
            appendLine("   Package metadata: ${component.packageName ?: "not parsed"}")
            appendLine("   Version code: ${component.versionCode ?: "not parsed"}")
            appendLine("   Manifest: ${if (component.hasManifest) "present" else "MISSING"}")
            appendLine("   DEX files: ${component.dexCount}")
            appendLine("   resources.arsc: ${if (component.hasResourcesTable) "present" else "not present"}")
            appendLine("   Assets: ${component.assetCount}")
            appendLine("   Native ABIs: ${component.nativeAbis.sorted().joinToString().ifBlank { "none detected" }}")
            appendLine("   Signer SHA-256: ${component.signerSha256 ?: "not parsed"}")
            component.issue?.let { appendLine("   Problem: $it") }
        }
        if (missingComponents.isNotEmpty()) {
            appendLine()
            appendLine("Validation findings:")
            missingComponents.forEach { appendLine("• $it") }
        }
        appendLine()
        appendLine("Standalone APK reconstruction preflight: ${if (canProduceUniversalApk) "READY TO ATTEMPT" else "BLOCKED"}")
        appendLine(limitation)
        appendLine("Final build status is determined only after ARSCLib merge, signing, APK structure validation and signature verification.")
    }
}

object InstalledSplitAnalyzer {
    @Suppress("DEPRECATION")
    fun analyze(item: InstalledPackage, context: Context? = null): InstalledSplitAnalysis {
        val components = mutableListOf<SplitComponentReport>()
        val findings = mutableListOf<String>()
        val paths = item.allApkPaths
        if (item.splitApkNames.size != item.splitApkPaths.size) {
            findings += "Android returned ${item.splitApkPaths.size} split paths but ${item.splitApkNames.size} split names."
        }

        var basePackageName: String? = null
        var baseVersionCode: Long? = null
        var baseSigner: String? = null
        paths.forEachIndexed { index, path ->
            val file = File(path)
            val splitName = if (index == 0) "base" else item.splitApkNames.getOrNull(index - 1) ?: "unknown-split-${index}"
            if (!file.isFile || !file.canRead()) {
                findings += "$splitName: file missing or unreadable at $path"
                return@forEachIndexed
            }
            try {
                val names = ZipFile(file).use { apk -> apk.entries().asSequence().map { it.name }.toList() }
                val hasManifest = names.any { it.equals("AndroidManifest.xml", true) }
                val dexCount = names.count { Regex("(^|/)classes(\\d*)\\.dex$", RegexOption.IGNORE_CASE).matches(it) }
                val hasResourcesTable = names.any { it == "resources.arsc" }
                val assetCount = names.count { it.startsWith("assets/") && !it.endsWith("/") }
                val abis = names.mapNotNull { name ->
                    val parts = name.split('/')
                    if (parts.size >= 3 && parts[0] == "lib" && parts.last().endsWith(".so", true)) parts[1] else null
                }.toSet()

                var parsedPackage: String? = null
                var parsedVersion: Long? = null
                var signerDigest: String? = null
                var metadataIssue: String? = null
                if (context != null) {
                    val flags = if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES else PackageManager.GET_SIGNATURES
                    val parsed = context.packageManager.getPackageArchiveInfo(file.absolutePath, flags)
                    if (parsed == null) {
                        metadataIssue = "Android PackageManager could not parse package metadata for this component."
                    } else {
                        parsedPackage = parsed.packageName
                        parsedVersion = if (Build.VERSION.SDK_INT >= 28) parsed.longVersionCode else parsed.versionCode.toLong()
                        val signatures = if (Build.VERSION.SDK_INT >= 28) {
                            parsed.signingInfo?.apkContentsSigners
                        } else {
                            parsed.signatures
                        }
                        signerDigest = signatures?.map { signature ->
                            MessageDigest.getInstance("SHA-256").digest(signature.toByteArray())
                                .joinToString("") { byte -> "%02x".format(byte) }
                        }?.sorted()?.joinToString(",")
                        if (signerDigest.isNullOrBlank()) metadataIssue = "PackageManager did not expose a signing certificate."
                        if (parsedPackage != item.packageName) metadataIssue = "Package name mismatch: expected ${item.packageName}, found ${parsedPackage ?: "unknown"}."
                        if (parsedVersion != item.versionCode) metadataIssue = "Version code mismatch: expected ${item.versionCode}, found ${parsedVersion ?: "unknown"}."
                    }
                }

                if (index == 0) {
                    basePackageName = parsedPackage
                    baseVersionCode = parsedVersion
                    baseSigner = signerDigest
                } else {
                    if (basePackageName != null && parsedPackage != null && basePackageName != parsedPackage)
                        findings += "$splitName: package name differs from base APK."
                    if (baseVersionCode != null && parsedVersion != null && baseVersionCode != parsedVersion)
                        findings += "$splitName: version code differs from base APK."
                    if (baseSigner != null && signerDigest != null && baseSigner != signerDigest)
                        findings += "$splitName: signing certificate differs from base APK."
                }

                val issue = when {
                    !hasManifest -> "AndroidManifest.xml is missing."
                    index == 0 && dexCount == 0 -> "Base APK contains no DEX bytecode."
                    metadataIssue != null -> metadataIssue
                    else -> null
                }
                if (issue != null) findings += "$splitName: $issue"
                components += SplitComponentReport(
                    file.name, splitName, file.length(), hasManifest, dexCount,
                    hasResourcesTable, assetCount, abis, parsedPackage, parsedVersion,
                    signerDigest, classify(splitName, index), issue
                )
            } catch (error: Exception) {
                findings += "$splitName: cannot inspect APK component (${error.message ?: "invalid APK"})."
            }
        }

        val limitation = if (item.isSplitPackage) {
            "PackageManager exposes the installed base and split APK files, but it does not expose the original App Bundle module graph, bundle configuration, resource merge instructions, or feature-fusion declarations. Those build inputs are required to safely rebuild a standalone universal APK. APK-level inspection cannot infer missing resource merge rules or convert independently compiled feature manifests into the original bundle."
        } else {
            "This installation has one APK component. It can be exported byte-for-byte as a standalone APK; no reconstruction is required."
        }
        return InstalledSplitAnalysis(
            item.packageName, item.versionCode, components, findings,
            canProduceUniversalApk = !item.isSplitPackage && findings.isEmpty(),
            limitation
        )
    }

    private fun classify(name: String, index: Int): String {
        if (index == 0) return "Base APK"
        val normalized = name.lowercase()
        return when {
            Regex("config\\.(arm|x86|mips)").containsMatchIn(normalized) -> "ABI configuration split"
            Regex("config\\.(ldpi|mdpi|hdpi|xhdpi|xxhdpi|xxxhdpi)").containsMatchIn(normalized) -> "Density configuration split"
            Regex("config\\.[a-z]{2}([_-][a-z]{2})?").containsMatchIn(normalized) -> "Language configuration split"
            normalized.startsWith("config.") -> "Configuration split"
            else -> "Feature / install-time split (requires bundle metadata to classify)"
        }
    }
}
