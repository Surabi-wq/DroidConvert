package com.droidconvert.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipInputStream

class ApksArchiveBuilderTest {
    @Test fun writesBaseSplitAndManifestWithoutChangingApkBytes() {
        val base = ApkTestFixture.create("base")
        val split = ApkTestFixture.create("config", manifest = true)
        try {
            val output = ByteArrayOutputStream()
            val receipt = ApksArchiveBuilder.write(
                listOf(ApkArchiveInput("base", base), ApkArchiveInput("split_config.arm64_v8a", split)),
                output
            )
            assertEquals(2, receipt.components)
            assertEquals(base.length() + split.length(), receipt.bytesWritten)
            val entries = mutableMapOf<String, ByteArray>()
            ZipInputStream(output.toByteArray().inputStream()).use { zip ->
                while (true) {
                    val entry = zip.nextEntry ?: break
                    entries[entry.name] = zip.readBytes()
                }
            }
            assertTrue(entries["base.apk"]!!.contentEquals(base.readBytes()))
            assertTrue(entries["splits/split_config.arm64_v8a.apk"]!!.contentEquals(split.readBytes()))
            assertTrue(entries["droidconvert-manifest.json"]!!.toString(Charsets.UTF_8).contains("droidconvert-apks-v2"))
        } finally {
            base.delete()
            split.delete()
        }
    }


    @Test fun exportedDroidConvertApksArchiveIsAcceptedByInstallerFallback() {
        val base = ApkTestFixture.create("base")
        val split = ApkTestFixture.create("config", manifest = true)
        val archive = File.createTempFile("droidconvert-test-", ".apks")
        val extracted = File.createTempFile("droidconvert-extract-", "dir").apply {
            delete()
            mkdirs()
        }
        try {
            archive.outputStream().use { output ->
                ApksArchiveBuilder.write(
                    listOf(
                        ApkArchiveInput("base", base),
                        ApkArchiveInput("split_001_config.arm64_v8a", split)
                    ),
                    output
                )
            }
            val components = DroidConvertApksFallback.extract(archive, extracted)
            assertEquals(2, components.size)
            assertTrue(File(extracted, "base.apk").readBytes().contentEquals(base.readBytes()))
            assertTrue(components.single { it.name != "base.apk" }.readBytes().contentEquals(split.readBytes()))
        } finally {
            base.delete()
            split.delete()
            archive.delete()
            extracted.deleteRecursively()
        }
    }


    @Test fun installerFallbackSelectsOnlyPreferredAbiVariant() {
        val base = ApkTestFixture.create("base")
        val arm = ApkTestFixture.create("arm", manifest = true)
        val x86 = ApkTestFixture.create("x86", manifest = true)
        val archive = File.createTempFile("droidconvert-abi-", ".apks")
        val extracted = File.createTempFile("droidconvert-abi-out-", "dir").apply { delete(); mkdirs() }
        try {
            archive.outputStream().use { output ->
                ApksArchiveBuilder.write(
                    listOf(
                        ApkArchiveInput("base", base),
                        ApkArchiveInput("split_001_config.arm64_v8a", arm),
                        ApkArchiveInput("split_002_config.x86", x86)
                    ),
                    output
                )
            }
            val components = DroidConvertApksFallback.extract(
                archive, extracted, listOf("arm64-v8a", "armeabi-v7a"), 420, listOf("en-US")
            )
            assertEquals(2, components.size)
            assertTrue(File(extracted, "base.apk").exists())
        } finally {
            base.delete(); arm.delete(); x86.delete(); archive.delete(); extracted.deleteRecursively()
        }
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsArchiveWithoutBase() {
        val split = ApkTestFixture.create("split", manifest = false)
        try {
            ApksArchiveBuilder.write(listOf(ApkArchiveInput("config", split)), ByteArrayOutputStream())
        } finally {
            split.delete()
        }
    }
}
