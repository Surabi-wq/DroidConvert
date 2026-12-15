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


    @Test fun installerFallbackKeepsFeatureModuleThatContainsSupportedNativeLibrary() {
        val base = ApkTestFixture.create("base")
        val feature = ApkTestFixture.create("feature", manifest = true, nativeAbi = "arm64-v8a")
        val arm = ApkTestFixture.create("arm", manifest = true)
        val x86 = ApkTestFixture.create("x86", manifest = true)
        val archive = File.createTempFile("droidconvert-feature-abi-", ".apks")
        val extracted = File.createTempFile("droidconvert-feature-abi-out-", "dir").apply { delete(); mkdirs() }
        try {
            archive.outputStream().use { output ->
                ApksArchiveBuilder.write(
                    listOf(
                        ApkArchiveInput("base", base),
                        ApkArchiveInput("split_001_feature", feature),
                        ApkArchiveInput("split_002_config.arm64_v8a", arm),
                        ApkArchiveInput("split_003_config.x86", x86)
                    ),
                    output
                )
            }
            val components = DroidConvertApksFallback.extract(
                archive, extracted, listOf("arm64-v8a"), 420, listOf("en-US")
            )
            assertEquals(3, components.size)
            assertTrue(components.any { it.readBytes().contentEquals(feature.readBytes()) })
            assertTrue(components.any { it.readBytes().contentEquals(arm.readBytes()) })
            assertTrue(components.none { it.readBytes().contentEquals(x86.readBytes()) })
        } finally {
            listOf(base, feature, arm, x86, archive).forEach { it.delete() }
            extracted.deleteRecursively()
        }
    }

    @Test fun installerFallbackRejectsFeatureModuleWithUnsupportedNativeAbi() {
        val base = ApkTestFixture.create("base")
        val feature = ApkTestFixture.create("feature", manifest = true, nativeAbi = "arm64-v8a")
        val archive = File.createTempFile("droidconvert-feature-abi-mismatch-", ".apks")
        val extracted = File.createTempFile("droidconvert-feature-abi-mismatch-out-", "dir").apply { delete(); mkdirs() }
        try {
            archive.outputStream().use { output ->
                ApksArchiveBuilder.write(
                    listOf(ApkArchiveInput("base", base), ApkArchiveInput("split_001_feature", feature)),
                    output
                )
            }
            try {
                DroidConvertApksFallback.extract(
                    archive, extracted, listOf("x86"), 420, listOf("en-US")
                )
                throw AssertionError("A feature module with unsupported native libraries must be rejected.")
            } catch (expected: IllegalArgumentException) {
                assertTrue(expected.message.orEmpty().contains("native libraries incompatible"))
            }
        } finally {
            base.delete(); feature.delete(); archive.delete(); extracted.deleteRecursively()
        }
    }

    @Test fun installerFallbackSelectsMatchingDensityAndLocaleSplits() {
        val base = ApkTestFixture.create("base")
        val xxhdpi = ApkTestFixture.create("density", manifest = true)
        val mdpi = ApkTestFixture.create("density-mdpi", manifest = true)
        val english = ApkTestFixture.create("language-en", manifest = true)
        val french = ApkTestFixture.create("language-fr", manifest = true)
        val archive = File.createTempFile("droidconvert-config-", ".apks")
        val extracted = File.createTempFile("droidconvert-config-out-", "dir").apply { delete(); mkdirs() }
        try {
            archive.outputStream().use { output ->
                ApksArchiveBuilder.write(
                    listOf(
                        ApkArchiveInput("base", base),
                        ApkArchiveInput("split_001_config.xxhdpi", xxhdpi),
                        ApkArchiveInput("split_002_config.mdpi", mdpi),
                        ApkArchiveInput("split_003_config.en", english),
                        ApkArchiveInput("split_004_config.fr", french)
                    ),
                    output
                )
            }
            val components = DroidConvertApksFallback.extract(
                archive, extracted, listOf("arm64-v8a"), 420, listOf("en-US")
            )
            assertEquals(3, components.size)
            assertTrue(components.any { it.readBytes().contentEquals(xxhdpi.readBytes()) })
            assertTrue(components.any { it.readBytes().contentEquals(english.readBytes()) })
            assertTrue(components.none { it.readBytes().contentEquals(mdpi.readBytes()) })
            assertTrue(components.none { it.readBytes().contentEquals(french.readBytes()) })
        } finally {
            listOf(base, xxhdpi, mdpi, english, french, archive).forEach { it.delete() }
            extracted.deleteRecursively()
        }
    }

    @Test fun installerFallbackRejectsArchiveWithoutCompatibleAbi() {
        val base = ApkTestFixture.create("base")
        val x86 = ApkTestFixture.create("x86", manifest = true)
        val archive = File.createTempFile("droidconvert-abi-mismatch-", ".apks")
        val extracted = File.createTempFile("droidconvert-abi-mismatch-out-", "dir").apply { delete(); mkdirs() }
        try {
            archive.outputStream().use { output ->
                ApksArchiveBuilder.write(
                    listOf(
                        ApkArchiveInput("base", base),
                        ApkArchiveInput("split_001_config.x86", x86)
                    ),
                    output
                )
            }
            try {
                DroidConvertApksFallback.extract(
                    archive, extracted, listOf("arm64-v8a"), 420, listOf("en-US")
                )
                throw AssertionError("An x86-only package must not be accepted on an ARM64-only device.")
            } catch (expected: IllegalArgumentException) {
                assertTrue(expected.message.orEmpty().contains("No compatible ABI"))
            }
        } finally {
            base.delete(); x86.delete(); archive.delete(); extracted.deleteRecursively()
        }
    }

    @Test fun installerFallbackMapsLegacyIndonesianSplitToModernLocale() {
        val base = ApkTestFixture.create("base")
        val indonesian = ApkTestFixture.create("language-in", manifest = true)
        val archive = File.createTempFile("droidconvert-language-in-", ".apks")
        val extracted = File.createTempFile("droidconvert-language-in-out-", "dir").apply {
            delete()
            mkdirs()
        }
        try {
            archive.outputStream().use { output ->
                ApksArchiveBuilder.write(
                    listOf(
                        ApkArchiveInput("base", base),
                        ApkArchiveInput("split_001_config.in", indonesian)
                    ),
                    output
                )
            }
            val components = DroidConvertApksFallback.extract(
                archive, extracted, listOf("arm64-v8a"), 420, listOf("id-ID")
            )
            assertEquals(2, components.size)
            assertTrue(components.any { it.readBytes().contentEquals(indonesian.readBytes()) })
        } finally {
            base.delete()
            indonesian.delete()
            archive.delete()
            extracted.deleteRecursively()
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
