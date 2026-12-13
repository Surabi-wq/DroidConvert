package com.droidconvert.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipInputStream

class BatchApkArchiveTest {
    @Test fun writesMultipleAppsWithSeparateBaseAndSplitFoldersAndVerifiesBytes() {
        val firstBase = File.createTempFile("first-base", ".apk").apply { writeBytes(byteArrayOf(1, 2, 3)) }
        val firstSplit = File.createTempFile("first-config", ".apk").apply { writeBytes(byteArrayOf(4, 5)) }
        val secondBase = File.createTempFile("second-base", ".apk").apply { writeBytes(byteArrayOf(6, 7, 8, 9)) }
        try {
            val apps = listOf(
                BatchApkPackage("org.example.first", "First \"App\"", listOf(firstBase, firstSplit)),
                BatchApkPackage("org.example.second", "Second", listOf(secondBase))
            )
            val output = ByteArrayOutputStream()
            val receipt = BatchApkArchiveBuilder.write(apps, output)
            assertEquals(2, receipt.packageCount)
            assertEquals(3, receipt.componentCount)
            assertEquals(9L, receipt.bytesWritten)

            val entries = mutableMapOf<String, ByteArray>()
            ZipInputStream(ByteArrayInputStream(output.toByteArray())).use { zip ->
                while (true) {
                    val entry = zip.nextEntry ?: break
                    entries[entry.name] = zip.readBytes()
                }
            }
            assertTrue(entries["packages/org.example.first/base.apk"]!!.contentEquals(byteArrayOf(1, 2, 3)))
            assertTrue(entries.keys.any { it.startsWith("packages/org.example.first/splits/") })
            assertTrue(entries["packages/org.example.second/base.apk"]!!.contentEquals(byteArrayOf(6, 7, 8, 9)))
            val manifest = entries["droidconvert-batch-manifest.json"]!!.toString(Charsets.UTF_8)
            assertTrue(manifest.contains("droidconvert-batch-v1"))
            assertTrue(manifest.contains("First") && manifest.contains("\\\"App\\\""))

            val verified = BatchApkArchiveVerifier.verify(ByteArrayInputStream(output.toByteArray()), receipt)
            assertEquals(2, verified.verifiedApplications)
            assertEquals(3, verified.verifiedComponents)
            assertEquals(9L, verified.verifiedBytes)
        } finally {
            firstBase.delete(); firstSplit.delete(); secondBase.delete()
        }
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsEmptyBatch() {
        BatchApkArchiveBuilder.write(emptyList(), ByteArrayOutputStream())
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsInvalidPackageId() {
        val apk = File.createTempFile("batch", ".apk")
        try {
            BatchApkArchiveBuilder.write(listOf(BatchApkPackage("../unsafe", "Unsafe", listOf(apk))), ByteArrayOutputStream())
        } finally { apk.delete() }
    }
}
