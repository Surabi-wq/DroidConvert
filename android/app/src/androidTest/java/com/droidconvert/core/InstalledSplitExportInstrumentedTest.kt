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
