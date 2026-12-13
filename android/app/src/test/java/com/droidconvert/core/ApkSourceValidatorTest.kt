package com.droidconvert.core

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class ApkSourceValidatorTest {
    @Test fun acceptsBaseApkWithManifestAndDex() {
        val apk = ApkTestFixture.create("validapk")
        try {
            val result = ApkSourceValidator.validate(apk, requireManifest = true)
            assertTrue(result.fileBytes > 0)
            assertTrue(result.entryCount >= 2)
            assertTrue(result.hasAndroidManifest)
        } finally {
            apk.delete()
        }
    }

    @Test fun rejectsZipWithoutBaseManifest() {
        val apk = ApkTestFixture.create("splitapk", manifest = false)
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
}
