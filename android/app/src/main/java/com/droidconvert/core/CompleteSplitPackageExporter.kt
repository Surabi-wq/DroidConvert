package com.droidconvert.core

import android.content.ContentResolver
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import com.reandroid.apk.ApkModule
import android.net.Uri
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

data class SplitPackageExportReceipt(
    val bytes: Long,
    val sha256: String,
    val componentCount: Int,
    val componentBytes: Long,
    val packageName: String,
    val versionCode: Long
)

/**
 * Creates DroidConvert's installable split-package container.
 *
 * The archive is intentionally not presented as a universal APK. It contains every
 * PackageManager-reported installed APK component, byte-for-byte, plus a manifest
 * with component sizes and SHA-256 digests. ApkPackageInstaller validates this manifest
 * and stages every component in one PackageInstaller session.
 */
object CompleteSplitPackageExporter {
    private const val MANIFEST_ENTRY = "droidconvert-manifest.json"
    private const val BUFFER_SIZE = 64 * 1024

    fun export(
        item: InstalledPackage,
        sourceFiles: List<File>,
        destination: Uri,
        resolver: ContentResolver,
        context: Context,
        control: ExportControl = ExportControl()
    ): SplitPackageExportReceipt {
        require(item.isSplitPackage) { "This package has no split components; export its original APK instead." }
        require(sourceFiles.size == item.allApkPaths.size) {
            "The source file count does not match the PackageManager component inventory."
        }
        require(item.splitApkNames.size == item.splitApkPaths.size) {
            "Android did not provide a complete split-name mapping. Refusing to create an incomplete package."
        }
        val archivePaths = listOf("base.apk") + item.splitApkNames.map { splitName ->
            "splits/${splitSessionFileName(splitName)}"
        }
        require(archivePaths.toSet().size == archivePaths.size) {
            "Two split names map to the same safe archive filename. Refusing to create an ambiguous package."
        }
        val inventoryItem = item.copy(
            baseApkPath = sourceFiles.first().absolutePath,
            splitApkPaths = sourceFiles.drop(1).map(File::getAbsolutePath)
        )
        val inventory = InstalledComponentInventoryEngine.inspect(inventoryItem)
        require(inventory.isComplete) {
            "Complete split export requires every reported component to be readable and structurally valid.\n${inventory.toUserReport()}"
        }
        validatePackageIdentityAndSigners(context, item, sourceFiles)
        sourceFiles.forEachIndexed { index, file ->
            ApkSourceValidator.validate(file, requireManifest = true)
            require(file.isFile && file.canRead()) { "APK component is unreadable: ${file.name}" }
            if (index == 0) require(file.length() > 0L) { "Base APK is empty." }
        }

        val entries = mutableListOf<JSONObject>()
        val archiveDigest = MessageDigest.getInstance("SHA-256")
        var archiveBytes = 0L
        var componentBytes = 0L
        val total = sourceFiles.sumOf { it.length() }

        resolver.openOutputStream(destination, "w")?.use { raw ->
            val digesting = java.security.DigestOutputStream(raw, archiveDigest)
            val counting = CountingOutputStream(digesting)
            ZipOutputStream(counting.buffered()).use { zip ->
                sourceFiles.forEachIndexed { index, source ->
                    control.checkCancelled()
                    val beforeLength = source.length()
                    val beforeModified = source.lastModified()
                    val splitName = if (index == 0) "base" else item.splitApkNames[index - 1]
                    val sessionFileName = if (index == 0) "base.apk" else splitSessionFileName(splitName)
                    val archivePath = if (index == 0) "base.apk" else "splits/$sessionFileName"
                    val component = inventory.components[index]
                    val digest = MessageDigest.getInstance("SHA-256")
                    var copied = 0L
                    zip.putNextEntry(ZipEntry(archivePath))
                    source.inputStream().buffered().use { input ->
                        val buffer = ByteArray(BUFFER_SIZE)
                        while (true) {
                            control.checkCancelled()
                            val count = input.read(buffer)
                            if (count < 0) break
                            zip.write(buffer, 0, count)
                            digest.update(buffer, 0, count)
                            copied += count
                            componentBytes += count
                            control.report(componentBytes, total, "Packaging $splitName")
                        }
                    }
                    zip.closeEntry()
                    require(copied == beforeLength && source.length() == beforeLength && source.lastModified() == beforeModified) {
                        "Source component changed while exporting: ${source.name}"
                    }
                    val componentHash = digest.digest().toHex()
                    require(componentHash == component.sha256) {
                        "Component changed after inventory hashing: ${component.componentName}"
                    }
                    entries += JSONObject().apply {
                        put("componentId", component.componentId)
                        put("path", archivePath)
                        put("splitName", splitName)
                        put("componentType", component.componentType)
                        put("originalFileName", source.name)
                        put("packageName", item.packageName)
                        put("versionCode", item.versionCode)
                        put("size", copied)
                        put("sha256", componentHash)
                        put("nativeAbis", JSONArray(component.nativeAbis))
                        put("density", component.density ?: JSONObject.NULL)
                        put("language", component.language ?: JSONObject.NULL)
                        put("dexCount", component.dexCount)
                        put("hasResourcesTable", component.hasResourcesTable)
                        put("manifestPresent", component.manifestPresent)
                        put("extractionStatus", component.extractionStatus)
                        put("validationStatus", component.validationStatus)
                    }
                }

                val manifest = JSONObject().apply {
                    put("format", "droidconvert-apks-v1")
                    put("packageName", item.packageName)
                    put("versionName", item.versionName ?: JSONObject.NULL)
                    put("versionCode", item.versionCode)
                    put("createdAt", System.currentTimeMillis())
                    put("inventorySchemaVersion", 2)
                    put("components", JSONArray(entries))
                    put("dependencyGraph", JSONArray(inventory.dependencyGraph.map { edge ->
                        JSONObject().apply {
                            put("from", edge.fromComponentId)
                            put("to", edge.toComponentId)
                            put("relationship", edge.relationship)
                            put("evidence", edge.evidence)
                        }
                    }))
                    put("unresolvedDependencies", JSONArray(inventory.unresolvedDependencies))
                    put("diagnostics", JSONArray(inventory.findings))
                }
                zip.putNextEntry(ZipEntry(MANIFEST_ENTRY))
                zip.write(manifest.toString().toByteArray(Charsets.UTF_8))
                zip.closeEntry()
                zip.finish()
                zip.flush()
                archiveBytes = counting.count
            }
        } ?: error("Unable to open selected split-package destination.")

        control.report(archiveBytes, archiveBytes, "Verifying complete split package")
        val expectedHash = archiveDigest.digest().toHex()
        val readBackDigest = MessageDigest.getInstance("SHA-256")
        var readBackBytes = 0L
        resolver.openInputStream(destination)?.use { input ->
            val buffer = ByteArray(BUFFER_SIZE)
            while (true) {
                control.checkCancelled()
                val count = input.read(buffer)
                if (count < 0) break
                readBackDigest.update(buffer, 0, count)
                readBackBytes += count
            }
        } ?: error("Unable to read back the exported split package.")
        val actualHash = readBackDigest.digest().toHex()
        require(readBackBytes == archiveBytes && actualHash == expectedHash) {
            "Split-package archive read-back verification failed."
        }
        return SplitPackageExportReceipt(
            archiveBytes, actualHash, sourceFiles.size, componentBytes,
            item.packageName, item.versionCode
        )
    }

    @Suppress("DEPRECATION")
    private fun validatePackageIdentityAndSigners(
        context: Context,
        item: InstalledPackage,
        files: List<File>
    ) {
        var expectedSigner: String? = null
        files.forEachIndexed { index, file ->
            val expectedSplitName = if (index == 0) "" else item.splitApkNames[index - 1]
            ApkModule.loadApkFile(file).use { module ->
                require(module.packageName == item.packageName) {
                    "Package identity mismatch in ${file.name}: ${module.packageName}."
                }
                val moduleVersion = module.versionCode.toLong() and 0xffffffffL
                require(moduleVersion == (item.versionCode and 0xffffffffL)) {
                    "APK manifest version mismatch in ${file.name}: $moduleVersion."
                }
                val actualSplitName = module.split.orEmpty()
                require(actualSplitName == expectedSplitName) {
                    "Split identity mismatch in ${file.name}: expected '$expectedSplitName', found '$actualSplitName'."
                }
            }
            val flags = if (Build.VERSION.SDK_INT >= 28) {
                PackageManager.GET_SIGNING_CERTIFICATES
            } else PackageManager.GET_SIGNATURES
            val info = context.packageManager.getPackageArchiveInfo(file.absolutePath, flags)
                ?: error("Android cannot parse installed component ${file.name}.")
            require(info.packageName == item.packageName) {
                "Package identity mismatch in ${file.name}: ${info.packageName}."
            }
            val version = if (Build.VERSION.SDK_INT >= 28) info.longVersionCode else info.versionCode.toLong()
            require(version == item.versionCode) {
                "Version mismatch in ${file.name}: expected ${item.versionCode}, found $version."
            }
            val signatures = if (Build.VERSION.SDK_INT >= 28) {
                info.signingInfo?.apkContentsSigners
            } else info.signatures
            require(!signatures.isNullOrEmpty()) { "No signing certificate found in ${file.name}." }
            val signer = signatures.map { signature ->
                MessageDigest.getInstance("SHA-256").digest(signature.toByteArray()).toHex()
            }.sorted().joinToString(",")
            if (expectedSigner == null) expectedSigner = signer
            else require(expectedSigner == signer) {
                "Installed APK components have different signing certificates."
            }
        }
    }

    private fun splitSessionFileName(splitName: String): String =
        SplitApkFileName.sessionFileName(splitName)

    private fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }

    private class CountingOutputStream(output: java.io.OutputStream) : java.io.FilterOutputStream(output) {
        var count: Long = 0L
            private set
        override fun write(value: Int) {
            out.write(value)
            count++
        }
        override fun write(buffer: ByteArray, offset: Int, length: Int) {
            out.write(buffer, offset, length)
            count += length
        }
    }
}
