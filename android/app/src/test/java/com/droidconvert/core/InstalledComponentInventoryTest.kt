package com.droidconvert.core

import java.io.File
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.*
import org.junit.Test

class InstalledComponentInventoryTest {
    @Test
    fun recordsComponentHashesTypesAndObservedBaseRelationships() {
        val directory = createTempDir(prefix = "droidconvert-inventory-")
        try {
            val base = File(directory, "base.apk").apply { writeApk("AndroidManifest.xml", "classes.dex") }
            val abi = File(directory, "config.arm64_v8a.apk").apply {
                writeApk("AndroidManifest.xml", "lib/arm64-v8a/libsample.so")
            }
            val density = File(directory, "config.xxhdpi.apk").apply {
                writeApk("AndroidManifest.xml", "resources.arsc")
            }
            val language = File(directory, "config.en.apk").apply {
                writeApk("AndroidManifest.xml", "resources.arsc")
            }
            val item = InstalledPackage(
                "Sample", "com.example.sample", "1", 9L, base.absolutePath,
                listOf(abi.absolutePath, density.absolutePath, language.absolutePath),
                listOf("config.arm64_v8a", "config.xxhdpi", "config.en"),
                base.length() + abi.length() + density.length() + language.length(),
                setOf("arm64-v8a")
            )

            val report = InstalledComponentInventoryEngine.inspect(item)

            assertTrue(report.toUserReport(), report.isComplete)
            assertEquals(4, report.components.size)
            assertEquals("ABI_CONFIGURATION_SPLIT", report.components[1].componentType)
            assertEquals("DENSITY_CONFIGURATION_SPLIT", report.components[2].componentType)
            assertEquals("LANGUAGE_CONFIGURATION_SPLIT", report.components[3].componentType)
            assertEquals(3, report.dependencyGraph.size)
            assertEquals(sha256(base), report.components.first().sha256)
            assertTrue(report.unresolvedDependencies.any { it.contains("App Bundle") })
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test
    fun missingReportedPathIsNotMisclassifiedAsNotInstalled() {
        val directory = createTempDir(prefix = "droidconvert-inventory-missing-")
        try {
            val base = File(directory, "base.apk").apply { writeApk("AndroidManifest.xml", "classes.dex") }
            val missing = File(directory, "split_config.en.apk")
            val item = InstalledPackage(
                "Incomplete", "com.example.incomplete", null, 1L,
                base.absolutePath, listOf(missing.absolutePath), listOf("config.en"),
                base.length(), emptySet()
            )

            val report = InstalledComponentInventoryEngine.inspect(item)

            assertFalse(report.isComplete)
            assertEquals("MISSING", report.components[1].extractionStatus)
            assertTrue(report.toUserReport().contains("does not prove the split was never installed"))
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test
    fun splitNameWithoutPackageManagerPathRemainsVisibleInInventory() {
        val directory = createTempDir(prefix = "droidconvert-inventory-unmapped-")
        try {
            val base = File(directory, "base.apk").apply { writeApk("AndroidManifest.xml", "classes.dex") }
            val item = InstalledPackage(
                "Unmapped", "com.example.unmapped", null, 1L,
                base.absolutePath, emptyList(), listOf("config.en"), base.length(), emptySet()
            )

            val report = InstalledComponentInventoryEngine.inspect(item)

            assertFalse(report.isComplete)
            assertEquals("NOT_EXPOSED_BY_PACKAGE_MANAGER", report.components[1].extractionStatus)
            assertTrue(report.findings.any { it.contains("without a matching splitSourceDirs path") })
        } finally {
            directory.deleteRecursively()
        }
    }

    private fun File.writeApk(vararg entries: String) {
        ZipOutputStream(outputStream()).use { zip ->
            entries.forEach { name ->
                zip.putNextEntry(ZipEntry(name))
                zip.write(byteArrayOf(1, 2, 3))
                zip.closeEntry()
            }
        }
    }

    private fun sha256(file: File): String = MessageDigest.getInstance("SHA-256").digest(file.readBytes())
        .joinToString("") { "%02x".format(it) }
}
