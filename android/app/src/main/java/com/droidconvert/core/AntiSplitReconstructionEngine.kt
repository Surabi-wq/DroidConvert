package com.droidconvert.core

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import com.android.apksig.ApkSigner
import com.android.apksig.ApkVerifier
import com.reandroid.apk.ApkBundle
import com.reandroid.apk.ApkModule
import com.reandroid.arsc.value.ValueType
import java.io.File
import java.math.BigInteger
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.PrivateKey
import java.security.cert.X509Certificate
import java.util.Date
import java.util.zip.ZipFile
import javax.security.auth.x500.X500Principal

data class ReconstructionReceipt(
    val output: File, val bytes: Long, val packageName: String, val versionCode: Long,
    val componentCount: Int, val dexCount: Int, val dexClassCount: Int,
    val dexMethodCount: Int, val dexFieldCount: Int, val crossComponentDependencyCount: Int,
    val nativeLibraries: List<String>,
    val signerSha256: String,
    val unresolvedPackageTypeReferences: Int = 0
)

/** Binary split merger using ARSCLib, followed by manifest sanitation, AndroidKeyStore
 * signing, structural validation and apksig cryptographic verification. */
object AntiSplitReconstructionEngine {
    private const val SIGNING_ALIAS = "droidconvert.export.signing.v1"
    private const val ANDROID_NAME_ID = 0x01010003
    private const val ANDROID_VALUE_ID = 0x01010024
    private const val ANDROID_RESOURCE_ID = 0x01010025
    private val SPLIT_METADATA_NAMES = setOf(
        "com.android.vending.splits", "com.android.vending.splits.required",
        "com.android.vending.derived.apk.id", "com.android.stamp.source", "com.android.stamp.type"
    )

    fun build(item: InstalledPackage, componentFiles: List<File>, context: Context,
              workspace: File, control: ExportControl = ExportControl()): ReconstructionReceipt {
        require(item.isSplitPackage) { "Reconstruction is only needed for split installations." }
        require(item.splitApkNames.size == item.splitApkPaths.size) { "Split names and paths are not mapped one-to-one." }
        require(componentFiles.size == item.allApkPaths.size) { "The complete installed component set was not staged." }
        require(componentFiles.all { it.isFile && it.canRead() }) { "One or more APK components are unavailable." }
        require(workspace.exists() || workspace.mkdirs()) { "Cannot create reconstruction workspace." }

        componentFiles.forEach { file ->
            control.checkCancelled()
            require(!hasApkEditorProtectedEntries(file)) {
                "Reconstruction stopped because ${file.name} contains APKEditor protection markers. DroidConvert will not bypass an application's anti-editing protection."
            }
        }

        val signerSets = mutableListOf<String>()
        componentFiles.forEach { file ->
            control.checkCancelled()
            ApkSourceValidator.validate(file, requireManifest = true)
            val info = packageArchiveInfo(context, file) ?: error("PackageManager cannot parse component ${file.name}.")
            require(info.packageName == item.packageName) { "Package mismatch in ${file.name}: ${info.packageName}." }
            val version = if (Build.VERSION.SDK_INT >= 28) info.longVersionCode else info.versionCode.toLong()
            require(version == item.versionCode) { "Version mismatch in ${file.name}: $version." }
            val signatures = if (Build.VERSION.SDK_INT >= 28) info.signingInfo?.apkContentsSigners else info.signatures
            require(!signatures.isNullOrEmpty()) { "No signing certificate found in ${file.name}." }
            signerSets += signatures.map { sha256(it.toByteArray()) }.sorted().joinToString(",")
        }
        require(signerSets.distinct().size == 1) { "Installed components have inconsistent signing certificates." }

        val dexReport = DexDependencyAnalyzer.analyze(componentFiles, item.packageName, control)
        require(dexReport.warnings.isEmpty()) {
            "DEX structural analysis failed: ${dexReport.warnings.take(5).joinToString("; ")}"
        }
        require(dexReport.duplicateClassDefinitions.isEmpty()) {
            "Split components define duplicate classes: ${dexReport.duplicateClassDefinitions.take(10).joinToString("; ")}"
        }
        // Keep unresolved in-package references as diagnostics rather than a hard stop.
        // DEX type references can include optional/on-demand features and reflection-only
        // names that are not represented by a class_def in the currently installed split set.
        // The complete available split set is still merged, and APK/package/signature,
        // DEX integrity, resource and native-library validations below remain mandatory.
        require(dexReport.dexEntryCount > 0 && dexReport.definedClassCount > 0) {
            "No valid DEX classes were found in the installed component set."
        }

        validateDuplicatePaths(componentFiles)
        val stagedDir = File(workspace, "arsclib-input").apply {
            deleteRecursively()
            require(mkdirs()) { "Cannot create ARSCLib input directory." }
        }
        copyStreaming(componentFiles.first(), File(stagedDir, "base.apk"), control)
        val stagedSplitNames = HashSet<String>()
        componentFiles.drop(1).forEachIndexed { index, source ->
            val safeName = SplitApkFileName.validate(item.splitApkNames[index])
            require(stagedSplitNames.add(safeName) && safeName != "base") {
                "Duplicate or reserved split name in installed component inventory."
            }
            val target = File(stagedDir, "$safeName.apk")
            copyStreaming(source, target, control)
        }

        val unsigned = File(workspace, "reconstructed-unsigned.apk").apply { delete() }
        val signed = File(workspace, "reconstructed.apk").apply { delete() }
        val bundle = ApkBundle()
        try {
            bundle.loadApkDirectory(stagedDir, false)
            val modules = bundle.apkModuleList
            require(modules.size == componentFiles.size) {
                "ARSCLib loaded ${modules.size} modules for ${componentFiles.size} source APKs."
            }
            val baseModules = modules.filter { it.split == null }
            require(baseModules.size == 1) { "Expected exactly one base module; identified ${baseModules.size}." }
            modules.forEach { module ->
                require(module.hasAndroidManifest()) { "Module ${module.moduleName} has no binary manifest." }
                require(module.packageName == item.packageName) { "Module package mismatch: ${module.moduleName}." }
                val moduleVersion = module.versionCode.toLong() and 0xffffffffL
                val expectedVersion = item.versionCode and 0xffffffffL
                require(moduleVersion == expectedVersion) { "Module version mismatch: ${module.moduleName}." }
            }
            control.report(0, 1, "Merging binary resources, manifests, DEX and native files")
            val merged = bundle.mergeModules(true)
            try {
                sanitizeMergedManifest(merged)
                // Extract native libraries at install time; APK loading does not
                // depend on direct-from-APK ZIP alignment for native libraries.
                merged.setExtractNativeLibs(true)
                merged.refreshTable()
                merged.refreshManifest()
                merged.writeApk(unsigned)
            } finally {
                merged.close()
            }
        } finally {
            bundle.close()
        }

        control.checkCancelled()
        require(unsigned.isFile && unsigned.length() > 0L) { "ARSCLib did not produce an APK." }
        ApkSourceValidator.validate(unsigned, requireManifest = true)
        verifyMergedContents(componentFiles, unsigned)
        control.report(0, 1, "Signing reconstructed APK")
        sign(unsigned, signed)
        control.checkCancelled()

        ApkSourceValidator.validate(signed, requireManifest = true)
        val outputInfo = packageArchiveInfo(context, signed)
            ?: error("Android PackageManager rejected reconstructed APK metadata.")
        require(outputInfo.packageName == item.packageName) { "Reconstructed package identity changed." }
        val outputVersion = if (Build.VERSION.SDK_INT >= 28) outputInfo.longVersionCode else outputInfo.versionCode.toLong()
        require(outputVersion == item.versionCode) { "Reconstructed version code changed to $outputVersion." }
        val verification = ApkVerifier.Builder(signed).build().verify()
        require(verification.isVerified) { "APK signature verification failed: ${verification.errors.joinToString("; ")}" }
        val signerCert = verification.signerCertificates.firstOrNull() ?: error("No reconstructed signer certificate.")

        val nativePaths = listNativeLibraries(componentFiles)
        val missingNative = nativePaths - listNativeLibraries(listOf(signed))
        require(missingNative.isEmpty()) { "Merged APK is missing native libraries: ${missingNative.joinToString()}." }
        val dexCount = countDexFiles(signed)
        require(dexCount > 0) { "Reconstructed APK has no DEX bytecode." }

        unsigned.delete()
        stagedDir.deleteRecursively()
        return ReconstructionReceipt(signed, signed.length(), item.packageName, item.versionCode,
            componentFiles.size, dexCount, dexReport.definedClassCount,
            dexReport.declaredMethodCount, dexReport.declaredFieldCount,
            dexReport.crossComponentDependencies.size, nativePaths.sorted(), sha256(signerCert.encoded),
            dexReport.unresolvedPackageTypes.size)
    }

    /**
     * Split manifest sanitation adapted from REAndroid APKEditor's Apache-2.0 implementation (Copyright 2022 REAndroid; see THIRD_PARTY_NOTICES.md).
     * Merger implementation. It removes split-only manifest declarations and
     * resource-table references used by Play's split delivery metadata.
     */
    private fun sanitizeMergedManifest(module: ApkModule) {
        require(module.hasAndroidManifest()) { "Merged module has no AndroidManifest.xml." }
        val manifest = module.androidManifest
        val root = manifest.manifestElement ?: error("Merged manifest root is missing.")

        // Remove split-only manifest attributes from the fused standalone package.
        listOf(
            "split", "splitTypes", "requiredSplitTypes", "configForSplit",
            "isFeatureSplit", "isSplitRequired"
        ).forEach(root::removeAttributesWithName)
        root.removeAttributesWithId(0x0101064e) // android:requiredSplitTypes
        root.removeAttributesWithId(0x0101064f) // android:splitTypes
        root.removeAttributesWithId(0x01010591) // android:isSplitRequired

        // A standalone APK cannot retain dependencies on separately installed feature splits.
        val obsoleteUsesSplit = mutableListOf<com.reandroid.arsc.chunk.xml.ResXmlElement>()
        val usesSplitIterator = manifest.getElements("uses-split")
        while (usesSplitIterator.hasNext()) obsoleteUsesSplit += usesSplitIterator.next()
        obsoleteUsesSplit.forEach(manifest::remove)

        val application = manifest.applicationElement
        if (application != null) {
            application.removeAttributesWithName("isSplitRequired")
            application.removeAttributesWithId(0x01010591)

            val remove = mutableListOf<com.reandroid.arsc.chunk.xml.ResXmlElement>()
            val iterator = application.getElements("meta-data")
            while (iterator.hasNext()) {
                val element = iterator.next()
                val name = element.searchAttributeByResourceId(ANDROID_NAME_ID)?.valueAsString
                val dynamicFeatureMarker = name == "com.android.dynamic.apk.fused.modules"
                if (name == "com.android.vending.splits") {
                    removeSplitResourceEntries(element, module)
                    remove += element
                } else if (name in SPLIT_METADATA_NAMES || dynamicFeatureMarker) {
                    // Remove only the known Play split-delivery and stamp markers.
                    // Other com.android.vending metadata (for example billing
                    // integration metadata) must remain intact.
                    remove += element
                }
            }
            remove.forEach { application.remove(it) }
        }
        manifest.refresh()
        validateStandaloneManifest(module)
    }

    /** Ensure no known split-only declarations survive the standalone manifest merge. */
    private fun validateStandaloneManifest(module: ApkModule) {
        val manifest = module.androidManifest
        val root = manifest.manifestElement ?: error("Standalone manifest root is missing.")
        val forbiddenAttributes = listOf(
            "split", "splitTypes", "requiredSplitTypes", "configForSplit",
            "isFeatureSplit", "isSplitRequired"
        )
        val remainingAttributes = forbiddenAttributes.filter { root.getAttribute(it) != null }
        require(remainingAttributes.isEmpty()) {
            "Standalone manifest still contains split-only attributes: ${remainingAttributes.joinToString()}."
        }
        val usesSplit = manifest.getElements("uses-split")
        require(!usesSplit.hasNext()) {
            "Standalone manifest still declares a dependency on an external split module."
        }
        val application = manifest.applicationElement
        if (application != null) {
            val metadata = application.getElements("meta-data")
            while (metadata.hasNext()) {
                val element = metadata.next()
                val name = element.searchAttributeByResourceId(ANDROID_NAME_ID)?.valueAsString
                require(name !in SPLIT_METADATA_NAMES && name != "com.android.dynamic.apk.fused.modules") {
                    "Standalone manifest still contains split-delivery metadata: $name."
                }
            }
        }
    }

    /**
     * Remove only the resource files referenced by com.android.vending.splits.
     * Resource IDs are nulled, not renumbered, because DEX may still reference them.
     */
    private fun removeSplitResourceEntries(
        metadata: com.reandroid.arsc.chunk.xml.ResXmlElement,
        module: ApkModule
    ) {
        if (!module.hasTableBlock()) return
        val value = metadata.searchAttributeByResourceId(ANDROID_VALUE_ID)
            ?: metadata.searchAttributeByResourceId(ANDROID_RESOURCE_ID)
            ?: return
        if (value.valueType != ValueType.REFERENCE) return

        val resource = module.tableBlock.getResource(value.data) ?: return
        for (entry in resource) {
            val path = entry.valueAsString
            if (!path.isNullOrBlank()) module.zipEntryMap.remove(path)
            entry.setNull(true)
            entry.typeBlock?.parentSpecTypePair?.removeNullEntries(entry.id)
        }
    }

    /**
     * Mirrors APKEditor's documented protection guard: entries below
     * classes.dex/ or AndroidManifest.xml/ mark an APK as protected against editing.
     */
    internal fun hasApkEditorProtectedEntries(file: File): Boolean = ZipFile(file).use { zip ->
        val entries = zip.entries()
        var protected = false
        while (entries.hasMoreElements() && !protected) {
            val name = entries.nextElement().name
            protected = name.startsWith("classes.dex/") || name.startsWith("AndroidManifest.xml/")
        }
        protected
    }

    private fun verifyMergedContents(inputs: List<File>, output: File) {
        val expectedDexCount = inputs.sumOf { countDexFiles(it) }
        val actualDexCount = countDexFiles(output)
        require(actualDexCount >= expectedDexCount) {
            "DEX merge is incomplete: expected at least $expectedDexCount DEX files, found $actualDexCount."
        }
        val missing = listNativeLibraries(inputs) - listNativeLibraries(listOf(output))
        require(missing.isEmpty()) { "Native library merge incomplete: ${missing.joinToString()}." }
        val expectsResourceTable = inputs.any { file ->
            ZipFile(file).use { it.getEntry("resources.arsc") != null }
        }
        if (expectsResourceTable) {
            require(ZipFile(output).use { it.getEntry("resources.arsc") != null }) {
                "Merged APK lost resources.arsc."
            }
        }
    }

    /** Non-structural duplicate paths are accepted only when byte-identical. */
    private fun validateDuplicatePaths(inputs: List<File>) {
        val seen = HashMap<String, Pair<File, String>>()
        val dexPattern = Regex("classes(\\d*)\\.dex")
        inputs.forEach { file ->
            ZipFile(file).use { zip ->
                val entries = zip.entries()
                while (entries.hasMoreElements()) {
                    val entry = entries.nextElement()
                    if (entry.isDirectory) continue
                    val path = entry.name
                    val previous = seen[path]
                    if (previous == null) {
                        seen[path] = file to path
                    } else if (path == "AndroidManifest.xml" || path == "resources.arsc" ||
                        dexPattern.matches(path) || path.startsWith("META-INF/")) {
                        // These entries are merged structurally or replaced during APK signing.
                    } else {
                        val oldHash = hashEntry(previous.first, previous.second)
                        val newHash = hashEntry(file, path)
                        require(oldHash == newHash) {
                            "Conflicting duplicate APK entry '$path' in ${previous.first.name} and ${file.name}; refusing to discard either payload."
                        }
                    }
                }
            }
        }
    }

    private fun hashEntry(file: File, path: String): String {
        val digest = java.security.MessageDigest.getInstance("SHA-256")
        ZipFile(file).use { zip ->
            val entry = zip.getEntry(path) ?: error("Missing ZIP entry $path in ${file.name}.")
            zip.getInputStream(entry).use { input ->
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    digest.update(buffer, 0, count)
                }
            }
        }
        return digest.digest().toHex()
    }

    private fun sign(input: File, output: File) {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        if (!store.containsAlias(SIGNING_ALIAS)) {
            val now = System.currentTimeMillis()
            val generator = KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_RSA, "AndroidKeyStore")
            generator.initialize(KeyGenParameterSpec.Builder(
                SIGNING_ALIAS, KeyProperties.PURPOSE_SIGN or KeyProperties.PURPOSE_VERIFY
            ).setKeySize(2048)
                .setDigests(KeyProperties.DIGEST_SHA256, KeyProperties.DIGEST_SHA512)
                .setSignaturePaddings(KeyProperties.SIGNATURE_PADDING_RSA_PKCS1)
                .setCertificateSubject(X500Principal("CN=DroidConvert APK Export"))
                .setCertificateSerialNumber(BigInteger.ONE)
                .setCertificateNotBefore(Date(now - 86_400_000L))
                .setCertificateNotAfter(Date(now + 10L * 365 * 86_400_000L))
                .build())
            generator.generateKeyPair()
        }
        val privateKey = store.getKey(SIGNING_ALIAS, null) as? PrivateKey
            ?: error("DroidConvert signing key is unavailable.")
        val chain = store.getCertificateChain(SIGNING_ALIAS)?.map { it as X509Certificate }
            ?: error("DroidConvert signing certificate chain is unavailable.")
        val signer = ApkSigner.SignerConfig.Builder("DroidConvert", privateKey, chain).build()
        ApkSigner.Builder(listOf(signer)).setInputApk(input).setOutputApk(output)
            .setV1SigningEnabled(true).setV2SigningEnabled(true).setV3SigningEnabled(true)
            .build().sign()
    }

    @Suppress("DEPRECATION")
    private fun packageArchiveInfo(context: Context, file: File) = context.packageManager.getPackageArchiveInfo(
        file.absolutePath,
        if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES else PackageManager.GET_SIGNATURES
    )

    private fun copyStreaming(source: File, target: File, control: ExportControl) {
        source.inputStream().buffered().use { input ->
            target.outputStream().buffered().use { output ->
                val buffer = ByteArray(128 * 1024)
                while (true) {
                    control.checkCancelled()
                    val read = input.read(buffer)
                    if (read < 0) break
                    output.write(buffer, 0, read)
                }
                output.flush()
            }
        }
        require(target.length() == source.length()) { "Staging copy size mismatch for ${source.name}." }
    }

    private fun countDexFiles(file: File): Int = ZipFile(file).use { zip ->
        val entries = zip.entries()
        var count = 0
        while (entries.hasMoreElements()) if (Regex("classes(\\d*)\\.dex").matches(entries.nextElement().name)) count++
        count
    }

    private fun listNativeLibraries(files: List<File>): Set<String> {
        val result = linkedSetOf<String>()
        files.forEach { file ->
            ZipFile(file).use { zip ->
                val entries = zip.entries()
                while (entries.hasMoreElements()) {
                    val name = entries.nextElement().name
                    if (name.startsWith("lib/") && name.endsWith(".so")) result += name
                }
            }
        }
        return result
    }

    private fun sha256(bytes: ByteArray): String =
        java.security.MessageDigest.getInstance("SHA-256").digest(bytes).toHex()
    private fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }
}
