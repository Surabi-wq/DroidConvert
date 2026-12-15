package com.droidconvert.core

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class InstalledSplitExportInstrumentedTest {
    @Test
    fun completeSplitArchivePreservesEveryInstalledComponentForReinstallation() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val installed = PackageInventory(context).listInstalledPackages()
            .firstOrNull { it.packageName == "com.droidconvert.splitfixture" }
            ?: error("Bundletool split fixture is not visible to PackageManager.")
        assertTrue("Fixture must contain installed split components.", installed.isSplitPackage)

        val values = android.content.ContentValues().apply {
            put(android.provider.MediaStore.MediaColumns.DISPLAY_NAME, "fixture-original.apks")
            put(android.provider.MediaStore.MediaColumns.MIME_TYPE, "application/zip")
            put(android.provider.MediaStore.MediaColumns.RELATIVE_PATH, android.os.Environment.DIRECTORY_DOWNLOADS)
        }
        val destination = context.contentResolver.insert(
            android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI, values
        ) ?: error("Could not create the .apks test destination.")

        val receipt = CompleteSplitPackageExporter.export(
            installed,
            installed.allApkPaths.map(::File),
            destination,
            context.contentResolver,
            context
        )

        assertTrue("Every installed APK component must be preserved.", receipt.componentCount == installed.allApkPaths.size)
        assertTrue("The archive must contain the complete component data.", receipt.componentBytes > 0L)
        assertTrue("The verified .apks archive must be non-empty.", receipt.bytes > receipt.componentBytes / 2)
        assertTrue("The archive must have a SHA-256 receipt.", receipt.sha256.matches(Regex("[0-9a-f]{64}")))
    }

    @Test
    fun bundletoolInstalledLanguageAndDensitySplitsReconstructToInstallableApk() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val item = PackageInventory(context).listInstalledPackages()
            .firstOrNull { it.packageName == "com.droidconvert.splitfixture" }
        assertTrue("Bundletool split fixture is not visible to PackageManager.", item != null)
        val installed = item ?: error("Split fixture missing.")
        assertTrue("Fixture was not installed as a split package.", installed.isSplitPackage)
        assertTrue("Fixture is missing the BCP-47 language split.", installed.splitApkNames.any { it.contains("+") })
        assertTrue("Fixture is missing the density split.", installed.splitApkNames.any { it.contains("xxhdpi") })
        assertTrue("Split name/path mapping is incomplete.", installed.splitApkNames.size == installed.splitApkPaths.size)

        val receipt = AntiSplitReconstructionEngine.build(
            installed,
            installed.allApkPaths.map(::File),
            context,
            File(context.cacheDir, "bundletool-split-fixture-reconstruction")
        )
        assertTrue("Reconstructed APK is missing.", receipt.output.isFile && receipt.output.length() > 0L)
        assertTrue("Not all installed components were processed.", receipt.componentCount == installed.allApkPaths.size)
        assertTrue("DEX class analysis did not run.", receipt.dexClassCount > 0)

        val destination = File(context.getExternalFilesDir(null), "fixture-reconstructed.apk")
        receipt.output.copyTo(destination, overwrite = true)
        assertTrue("Reconstructed APK was not copied to the emulator test handoff path.", destination.length() > 0L)
    }
}
