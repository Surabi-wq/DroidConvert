package com.droidconvert.core

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import com.android.apksig.ApkVerifier
import java.io.File
import java.util.zip.ZipFile

data class ApkPortabilityReport(
    val packageName: String,
    val versionCode: Long,
    val minSdk: Int,
    val targetSdk: Int,
    val packagedAbis: Set<String>,
    val deviceAbis: List<String>,
    val requiredFeatures: List<String>,
    val sharedLibraries: List<String>,
    val dexCount: Int,
    val signerSha256: String,
    val warnings: List<String>
) {
    val hasNativeCode: Boolean get() = packagedAbis.isNotEmpty()
    val supportsCurrentDeviceAbi: Boolean
        get() = !hasNativeCode || packagedAbis.any { it in deviceAbis }
    val abiCoverage: String
        get() = if (!hasNativeCode) "No native libraries; ABI-independent package" else
            if (packagedAbis.size >= 4) "Multiple ABIs packaged: ${packagedAbis.sorted().joinToString()}" else
                "Limited native ABI coverage: ${packagedAbis.sorted().joinToString()}"
    fun toUserReport(): String = buildString {
        appendLine("Package: $packageName")
        appendLine("Version code: $versionCode")
        appendLine("Android SDK range: min $minSdk · target $targetSdk")
        appendLine("Native ABIs included: ${packagedAbis.sorted().joinToString().ifBlank { "none" }}")
        appendLine("Current device ABIs: ${deviceAbis.joinToString()}")
        appendLine("Current device ABI compatible: ${if (supportsCurrentDeviceAbi) "yes" else "no"}")
        appendLine("ABI coverage: $abiCoverage")
        appendLine("Required hardware/software features: ${requiredFeatures.joinToString().ifBlank { "none declared" }}")
        appendLine("Shared libraries: ${sharedLibraries.joinToString().ifBlank { "none reported" }}")
        appendLine("DEX files: $dexCount")
        appendLine("Verified signer SHA-256: $signerSha256")
        if (warnings.isNotEmpty()) {
            appendLine("Portability warnings:")
            warnings.forEach { appendLine("• $it") }
        }
        appendLine("A single APK can be installed on devices meeting its SDK, ABI, feature and shared-library requirements. No APK can be guaranteed to run on every Android device.")
    }
}

/**
 * Read-only portability and integrity audit for already-standalone APKs.
 * This deliberately preserves the original signed bytes: rewriting a working
 * standalone APK without the publisher's signing key can break signature-bound
 * services, shared UID relationships, updates and platform integration.
 */
object ApkPortabilityAnalyzer {
    @Suppress("DEPRECATION")
    fun analyze(file: File, context: Context, installed: InstalledPackage): ApkPortabilityReport {
        val structural = ApkSourceValidator.validate(file, requireManifest = true)
        val flags = PackageManager.GET_PERMISSIONS or PackageManager.GET_CONFIGURATIONS or
            if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES else PackageManager.GET_SIGNATURES
        val parsed = context.packageManager.getPackageArchiveInfo(file.absolutePath, flags)
            ?: error("Android PackageManager cannot parse standalone APK metadata.")
        require(parsed.packageName == installed.packageName) {
            "Standalone APK package identity mismatch: expected ${installed.packageName}, found ${parsed.packageName}."
        }
        val version = if (Build.VERSION.SDK_INT >= 28) parsed.longVersionCode else parsed.versionCode.toLong()
        require(version == installed.versionCode) {
            "Standalone APK version mismatch: expected ${installed.versionCode}, found $version."
        }

        val verification = ApkVerifier.Builder(file).build().verify()
        require(verification.isVerified) {
            "Standalone APK signature verification failed: ${verification.errors.joinToString("; ")}"
        }
        val signer = verification.signerCertificates.firstOrNull()
            ?: error("Standalone APK has no verified signing certificate.")
        val signerSha256 = java.security.MessageDigest.getInstance("SHA-256")
            .digest(signer.encoded).joinToString("") { "%02x".format(it) }

        val abis = linkedSetOf<String>()
        ZipFile(file).use { zip ->
            val entries = zip.entries()
            while (entries.hasMoreElements()) {
                val name = entries.nextElement().name
                val parts = name.split('/')
                if (parts.size >= 3 && parts[0] == "lib" && parts[1].isNotBlank() && parts.last().endsWith(".so", true)) {
                    abis += parts[1]
                }
            }
        }
        val minSdk = parsed.applicationInfo?.minSdkVersion?.takeIf { it > 0 } ?: 1
        val targetSdk = parsed.applicationInfo?.targetSdkVersion ?: 0
        val warnings = mutableListOf<String>()
        if (minSdk > Build.VERSION.SDK_INT) {
            warnings += "This APK requires Android API $minSdk, but the current device is API ${Build.VERSION.SDK_INT}."
        }
        if (abis.isNotEmpty() && abis.none { it in Build.SUPPORTED_ABIS }) {
            warnings += "The APK contains native code but none of its ABIs match this device (${Build.SUPPORTED_ABIS.joinToString()})."
        }
        if (abis.isNotEmpty() && abis.size < 4) {
            warnings += "Only some CPU architectures are packaged. Other devices may fail to load native libraries."
        }
        val requiredFeatures = parsed.reqFeatures.orEmpty().mapNotNull { feature ->
            feature.name ?: feature.glEsVersion?.let { "OpenGL ES ${it ushr 16}.${it and 0xffff}" }
        }.distinct()
        val sharedLibraries = installed.sharedLibraryFiles.distinct()
        if (sharedLibraries.isNotEmpty()) {
            warnings += "The installed app reports shared-library dependencies. Those libraries may not exist on another manufacturer's device."
        }
        val installedAppInfo = runCatching {
            if (Build.VERSION.SDK_INT >= 33) {
                context.packageManager.getApplicationInfo(
                    installed.packageName, PackageManager.ApplicationInfoFlags.of(0)
                )
            } else {
                @Suppress("DEPRECATION")
                context.packageManager.getApplicationInfo(installed.packageName, 0)
            }
        }.getOrNull()
        if (((installedAppInfo?.flags ?: 0) and android.content.pm.ApplicationInfo.FLAG_SYSTEM) != 0) {
            warnings += "This package is a system app on the source device; another device may not provide its privileged platform integration."
        }
        val signaturePermissions = parsed.requestedPermissions.orEmpty().filter { permission ->
            runCatching {
                val info = if (Build.VERSION.SDK_INT >= 33) {
                    context.packageManager.getPermissionInfo(
                        permission, PackageManager.PermissionInfoFlags.of(0)
                    )
                } else {
                    @Suppress("DEPRECATION")
                    context.packageManager.getPermissionInfo(permission, 0)
                }
                (info.protectionLevel and android.content.pm.PermissionInfo.PROTECTION_MASK_BASE) ==
                    android.content.pm.PermissionInfo.PROTECTION_SIGNATURE
            }.getOrDefault(false)
        }
        if (signaturePermissions.isNotEmpty()) {
            warnings += "The APK requests signature-protected platform permissions: ${signaturePermissions.joinToString()}. Other devices will not grant these to an APK signed with a different certificate."
        }
        if (!installed.sharedLibraryFiles.isNullOrEmpty()) {
            warnings += "The installed app reports shared-library dependencies. Those libraries may not exist on another manufacturer's device."
        }
        val dexReport = DexDependencyAnalyzer.analyze(listOf(file), installed.packageName)
        require(dexReport.warnings.isEmpty()) {
            "Standalone APK DEX validation failed: ${dexReport.warnings.take(5).joinToString("; ")}"
        }
        require(dexReport.dexEntryCount > 0 && dexReport.definedClassCount > 0) {
            "Standalone APK contains no readable DEX bytecode."
        }
        return ApkPortabilityReport(
            parsed.packageName, version, minSdk, targetSdk, abis,
            Build.SUPPORTED_ABIS.toList(), requiredFeatures, sharedLibraries,
            dexReport.dexEntryCount, signerSha256, warnings.distinct()
        )
    }
}
