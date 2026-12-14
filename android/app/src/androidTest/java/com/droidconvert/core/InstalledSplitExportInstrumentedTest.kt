package com.droidconvert.core

import android.content.pm.PackageManager
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class InstalledSplitExportInstrumentedTest {
    @Test
    fun bundletoolInstalledConfigAndFeatureSplitsReconstructToInstallableApk() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val item = PackageInventory(context).listInstalledPackages()
            .firstOrNull { it.packageName == "com.droidconvert.splitfixture" }
        assertTrue("Bundletool split fixture is not visible to PackageManager.", item != null)
        val installed = item ?: error("Split fixture missing.")
        assertTrue("Fixture was not installed as a split package.", installed.isSplitPackage)
        assertTrue("Fixture is missing the French language split: ${installed.splitApkNames}", installed.splitApkNames.any { it.contains("fr", ignoreCase = true) })
        assertTrue("Fixture is missing the density split.", installed.splitApkNames.any { it.contains("xxhdpi") })
        assertTrue("Install-time feature split was not installed.", installed.splitApkNames.any { it.contains("feature", ignoreCase = true) })
        assertTrue("Split name/path mapping is incomplete.", installed.splitApkNames.size == installed.splitApkPaths.size)

        val receipt = AntiSplitReconstructionEngine.build(
            installed,
            installed.allApkPaths.map(::File),
            context,
            File(context.cacheDir, "bundletool-split-fixture-reconstruction")
        )
        assertTrue("Reconstructed APK is missing.", receipt.output.isFile && receipt.output.length() > 0L)
        assertTrue("Not all installed components were processed.", receipt.componentCount == installed.allApkPaths.size)
        assertTrue("Feature DEX was not merged into the standalone APK.", receipt.dexCount >= 2)
        assertTrue("DEX class analysis did not run.", receipt.dexClassCount >= 2)

        val archiveInfo = context.packageManager.getPackageArchiveInfo(
            receipt.output.absolutePath,
            PackageManager.GET_ACTIVITIES
        )
        assertNotNull("PackageManager could not inspect reconstructed APK.", archiveInfo)
        assertTrue(
            "Feature Activity is missing from the merged manifest.",
            archiveInfo?.activities.orEmpty().any { it.name.endsWith("FeatureActivity") }
        )

        val destination = File(context.getExternalFilesDir(null), "fixture-reconstructed.apk")
        receipt.output.copyTo(destination, overwrite = true)
        assertTrue("Reconstructed APK was not copied to the emulator test handoff path.", destination.length() > 0L)
    }
}
