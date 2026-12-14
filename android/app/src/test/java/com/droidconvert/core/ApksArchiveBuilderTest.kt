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
            assertTrue(entries["droidconvert-manifest.json"]!!.toString(Charsets.UTF_8).contains("droidconvert-apks-v1"))
        } finally {
            base.delete()
            split.delete()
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
