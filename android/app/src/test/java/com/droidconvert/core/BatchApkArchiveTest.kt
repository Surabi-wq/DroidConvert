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
        val firstBase = ApkTestFixture.create("firstbase")
        val firstSplit = ApkTestFixture.create("firstconfig", manifest = false)
        val secondBase = ApkTestFixture.create("secondbase")
        try {
            val apps = listOf(
                BatchApkPackage("org.example.first", "First \"App\"", listOf(firstBase, firstSplit)),
                BatchApkPackage("org.example.second", "Second", listOf(secondBase))
            )
            val output = ByteArrayOutputStream()
            val receipt = BatchApkArchiveBuilder.write(apps, output)
            assertEquals(2, receipt.packageCount)
            assertEquals(3, receipt.componentCount)
            assertEquals(firstBase.length() + firstSplit.length() + secondBase.length(), receipt.bytesWritten)

            val entries = mutableMapOf<String, ByteArray>()
            ZipInputStream(ByteArrayInputStream(output.toByteArray())).use { zip ->
                while (true) {
                    val entry = zip.nextEntry ?: break
                    entries[entry.name] = zip.readBytes()
                }
            }
            assertTrue(entries["packages/org.example.first/base.apk"]!!.contentEquals(firstBase.readBytes()))
            assertTrue(entries.keys.any { it.startsWith("packages/org.example.first/splits/") })
            assertTrue(entries["packages/org.example.second/base.apk"]!!.contentEquals(secondBase.readBytes()))
            val manifest = entries["droidconvert-batch-manifest.json"]!!.toString(Charsets.UTF_8)
            assertTrue(manifest.contains("droidconvert-batch-v1"))
            assertTrue(manifest.contains("First") && manifest.contains("App"))

            val verified = BatchApkArchiveVerifier.verify(ByteArrayInputStream(output.toByteArray()), receipt)
            assertEquals(2, verified.verifiedApplications)
            assertEquals(3, verified.verifiedComponents)
            assertEquals(receipt.bytesWritten, verified.verifiedBytes)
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
        val apk = ApkTestFixture.create("batch")
        try {
            BatchApkArchiveBuilder.write(listOf(BatchApkPackage("../unsafe", "Unsafe", listOf(apk))), ByteArrayOutputStream())
        } finally { apk.delete() }
    }
}
