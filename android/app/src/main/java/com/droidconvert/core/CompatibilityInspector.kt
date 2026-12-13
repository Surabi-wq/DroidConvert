package com.droidconvert.core

import android.content.Context
import android.content.pm.PackageManager
import android.content.pm.FeatureInfo
import android.os.Build

/**
 * Reads only public package metadata and device capability facts.
 * Missing declarations remain unknown; the analyzer never guesses them.
 */
class CompatibilityInspector(context: Context) {
    private val packageManager = context.packageManager

    @Suppress("DEPRECATION")
    fun inspect(apkPath: String, installedAbis: Set<String>): CompatibilityReport {
        val archive = if (Build.VERSION.SDK_INT >= 33) {
            packageManager.getPackageArchiveInfo(
                apkPath,
                PackageManager.PackageInfoFlags.of((PackageManager.GET_META_DATA or PackageManager.GET_CONFIGURATIONS).toLong())
            )
        } else {
            packageManager.getPackageArchiveInfo(apkPath, PackageManager.GET_META_DATA or PackageManager.GET_CONFIGURATIONS)
        } ?: error("Android could not read the APK manifest")

        val appInfo = archive.applicationInfo ?: error("APK application metadata is missing")
        val minSdk = appInfo.minSdkVersion.takeIf { it > 0 }
        val requiredFeatures = archive.reqFeatures
            ?.filter { it.flags and FeatureInfo.FLAG_REQUIRED != 0 }
            ?.mapNotNull { it.name }
            ?.toSet()

        val metadata = appInfo.metaData
        val requiresGms = when {
            metadata?.containsKey("com.google.android.gms.version") == true -> true
            else -> null
        }

        val availableFeatures = packageManager.systemAvailableFeatures
            ?.mapNotNull { it.name }
            ?.toSet()
        val gmsAvailable = try {
            if (Build.VERSION.SDK_INT >= 33) {
                packageManager.getPackageInfo(
                    "com.google.android.gms",
                    PackageManager.PackageInfoFlags.of(0)
                )
            } else {
                packageManager.getPackageInfo("com.google.android.gms", 0)
            }
            true
        } catch (_: PackageManager.NameNotFoundException) {
            false
        } catch (_: SecurityException) {
            null
        }

        val requirements = ApkRequirements(
            minSdk = minSdk,
            requiredAbis = installedAbis,
            requiredFeatures = requiredFeatures,
            requiresGooglePlayServices = requiresGms
        )
        val runtime = RuntimeFacts(
            androidApi = Build.VERSION.SDK_INT,
            supportedAbis = Build.SUPPORTED_ABIS.toSet(),
            availableFeatures = availableFeatures,
            googlePlayServicesAvailable = gmsAvailable
        )
        return CompatibilityAnalyzer.analyze(requirements, runtime)
    }
}
