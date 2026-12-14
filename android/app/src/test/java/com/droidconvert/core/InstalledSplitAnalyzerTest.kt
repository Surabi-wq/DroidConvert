package com.droidconvert.core

import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.*
import org.junit.Test

class InstalledSplitAnalyzerTest {
    @Test
    fun inventoriesBaseAndConfigurationSplitsForReconstructionPreflight() {
        val directory = createTempDir(prefix = "droidconvert-splits-")
        try {
            val base = File(directory, "base.apk").apply {
                writeApk("AndroidManifest.xml", "classes.dex")
            }
            val abi = File(directory, "split_config.arm64_v8a.apk").apply {
                writeApk("AndroidManifest.xml", "lib/arm64-v8a/libsample.so")
            }
            val language = File(directory, "split_config.en.apk").apply {
                writeApk("AndroidManifest.xml", "resources.arsc")
            }
            val item = InstalledPackage(
                label = "Test app",
                packageName = "com.example.test",
                versionName = "1",
                versionCode = 7L,
                baseApkPath = base.absolutePath,
                splitApkPaths = listOf(abi.absolutePath, language.absolutePath),
                splitApkNames = listOf("config.arm64_v8a", "config.en"),
                totalSourceBytes = base.length() + abi.length() + language.length(),
                nativeAbis = setOf("arm64-v8a")
            )

            val report = InstalledSplitAnalyzer.analyze(item)

            assertEquals(3, report.components.size)
            assertTrue(report.missingComponents.isEmpty())
            assertEquals("Base APK", report.components[0].category)
            assertEquals("ABI configuration split", report.components[1].category)
            assertEquals("Language configuration split", report.components[2].category)
            assertTrue("A complete, structurally readable split inventory should be eligible for the real merger", report.canProduceUniversalApk)
            assertTrue(report.limitation.contains("ARSCLib binary reconstruction"))
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test
    fun reportsMissingSplitNameMetadataAndDamagedComponents() {
        val directory = createTempDir(prefix = "droidconvert-incomplete-")
        try {
            val base = File(directory, "base.apk").apply {
                writeApk("AndroidManifest.xml", "classes.dex")
            }
            val missing = File(directory, "missing.apk")
            val item = InstalledPackage(
                "Incomplete", "com.example.incomplete", null, 1L,
                base.absolutePath, listOf(missing.absolutePath), emptyList(),
                base.length(), emptySet()
            )

            val report = InstalledSplitAnalyzer.analyze(item)

            assertFalse(report.canProduceUniversalApk)
            assertTrue(report.missingComponents.any { it.contains("split paths but 0 split names") })
            assertTrue(report.missingComponents.any { it.contains("missing or unreadable") })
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
}
