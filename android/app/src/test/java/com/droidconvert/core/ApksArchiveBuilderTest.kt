package com.droidconvert.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipInputStream

class ApksArchiveBuilderTest {
    @Test fun writesBaseSplitAndManifestWithoutChangingApkBytes() {
        val base = File.createTempFile("base", ".apk").apply { writeBytes(byteArrayOf(1, 2, 3)) }
        val split = File.createTempFile("config", ".apk").apply { writeBytes(byteArrayOf(4, 5)) }
        try {
            val output = ByteArrayOutputStream()
            val receipt = ApksArchiveBuilder.write(
                listOf(ApkArchiveInput("base", base), ApkArchiveInput("config.arm64_v8a", split)),
                output
            )
            assertEquals(2, receipt.components)
            assertEquals(5L, receipt.bytesWritten)
            val entries = mutableMapOf<String, ByteArray>()
            ZipInputStream(output.toByteArray().inputStream()).use { zip ->
                while (true) {
                    val entry = zip.nextEntry ?: break
                    entries[entry.name] = zip.readBytes()
                }
            }
            assertTrue(entries["base.apk"]!!.contentEquals(byteArrayOf(1, 2, 3)))
            assertTrue(entries["splits/config.arm64_v8a.apk"]!!.contentEquals(byteArrayOf(4, 5)))
            assertTrue(entries["droidconvert-manifest.json"]!!.toString(Charsets.UTF_8).contains("droidconvert-apks-v1"))
        } finally {
            base.delete()
            split.delete()
        }
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsArchiveWithoutBase() {
        val split = File.createTempFile("split", ".apk")
        try {
            ApksArchiveBuilder.write(listOf(ApkArchiveInput("config", split)), ByteArrayOutputStream())
        } finally {
            split.delete()
        }
    }
}
