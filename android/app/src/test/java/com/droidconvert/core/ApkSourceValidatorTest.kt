package com.droidconvert.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class ApkSourceValidatorTest {
    @Test fun acceptsBaseApkAndReportsVerifiedPayloadSize() {
        val apk = createApk()
        try {
            val result = ApkSourceValidator.validate(apk, requireManifest = true)
            assertTrue(result.fileBytes > 0)
            assertEquals(2, result.entryCount)
            assertTrue(result.hasAndroidManifest)
            assertEquals("manifest-payload".length + "dex-payload".length, result.verifiedUncompressedBytes.toInt())
        } finally {
            apk.delete()
        }
    }

    @Test fun rejectsZipWithoutBaseManifest() {
        val apk = createApk(manifest = false)
        try {
            try {
                ApkSourceValidator.validate(apk, requireManifest = true)
                throw AssertionError("Expected missing manifest to be rejected")
            } catch (_: IllegalArgumentException) {
                // Expected: base APK must contain AndroidManifest.xml.
            }
        } finally {
            apk.delete()
        }
    }

    @Test fun rejectsNonZipInput() {
        val apk = File.createTempFile("brokenapk", ".apk").apply { writeBytes(byteArrayOf(1, 2, 3, 4)) }
        try {
            try {
                ApkSourceValidator.validate(apk, requireManifest = true)
                throw AssertionError("Expected malformed APK to be rejected")
            } catch (_: java.util.zip.ZipException) {
                // Expected: APK container must be a readable ZIP archive.
            }
        } finally {
            apk.delete()
        }
    }

    @Test fun rejectsCorruptedCompressedEntryPayload() {
        val apk = createApk()
        try {
            val bytes = apk.readBytes()
            val signature = byteArrayOf(0x50, 0x4b, 0x03, 0x04)
            val header = bytes.indices.first { index ->
                index + signature.size <= bytes.size &&
                    signature.indices.all { bytes[index + it] == signature[it] }
            }
            val nameLength = (bytes[header + 26].toInt() and 0xff) or
                ((bytes[header + 27].toInt() and 0xff) shl 8)
            val extraLength = (bytes[header + 28].toInt() and 0xff) or
                ((bytes[header + 29].toInt() and 0xff) shl 8)
            val payloadStart = header + 30 + nameLength + extraLength
            bytes[payloadStart] = (bytes[payloadStart].toInt() xor 0x40).toByte()
            apk.writeBytes(bytes)

            val error = runCatching { ApkSourceValidator.validate(apk, requireManifest = true) }.exceptionOrNull()
            assertTrue("Corrupted compressed data must fail validation", error != null)
        } finally {
            apk.delete()
        }
    }

    private fun createApk(manifest: Boolean = true): File {
        val file = File.createTempFile("droidconvert-validator-", ".apk")
        ZipOutputStream(file.outputStream()).use { zip ->
            if (manifest) {
                val manifestBytes = "manifest-payload".toByteArray()
                val manifestEntry = ZipEntry("AndroidManifest.xml").apply {
                    method = ZipEntry.STORED
                    size = manifestBytes.size.toLong()
                    compressedSize = manifestBytes.size.toLong()
                    crc = CRC32().apply { update(manifestBytes) }.value
                }
                zip.putNextEntry(manifestEntry)
                zip.write(manifestBytes)
                zip.closeEntry()
            }
            zip.putNextEntry(ZipEntry("classes.dex"))
            zip.write("dex-payload".toByteArray())
            zip.closeEntry()
        }
        return file
    }
}
