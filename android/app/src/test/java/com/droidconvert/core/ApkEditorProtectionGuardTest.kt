package com.droidconvert.core

import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ApkEditorProtectionGuardTest {
    @Test
    fun ordinaryApkEntriesAreNotProtected() {
        val apk = createApk("AndroidManifest.xml", "classes.dex", "resources.arsc")
        try {
            assertFalse(AntiSplitReconstructionEngine.hasApkEditorProtectedEntries(apk))
        } finally {
            apk.delete()
        }
    }

    @Test
    fun apkEditorProtectionMarkerUnderDexIsDetected() {
        val apk = createApk("classes.dex/protected.marker")
        try {
            assertTrue(AntiSplitReconstructionEngine.hasApkEditorProtectedEntries(apk))
        } finally {
            apk.delete()
        }
    }

    @Test
    fun apkEditorProtectionMarkerUnderManifestIsDetected() {
        val apk = createApk("AndroidManifest.xml/protected.marker")
        try {
            assertTrue(AntiSplitReconstructionEngine.hasApkEditorProtectedEntries(apk))
        } finally {
            apk.delete()
        }
    }

    private fun createApk(vararg entries: String): File {
        val file = File.createTempFile("droidconvert-protection-", ".apk")
        ZipOutputStream(file.outputStream()).use { zip ->
            entries.forEach { name ->
                zip.putNextEntry(ZipEntry(name))
                zip.write(byteArrayOf(1, 2, 3))
                zip.closeEntry()
            }
        }
        return file
    }
}
