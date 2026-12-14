package com.droidconvert.core

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import java.io.File
import java.util.zip.ZipFile

class PackageInventory(context: Context) {
    private val appContext = context.applicationContext
    private val packageManager = appContext.packageManager

    /**
     * On Android 11+, the platform filters package queries unless broad visibility
     * is granted or a package matches a declared <queries> entry.
     */
    fun hasBroadPackageVisibility(): Boolean =
        Build.VERSION.SDK_INT < 30 ||
            appContext.checkSelfPermission(android.Manifest.permission.QUERY_ALL_PACKAGES) ==
            android.content.pm.PackageManager.PERMISSION_GRANTED

    @Suppress("DEPRECATION")
    fun listInstalledPackages(): List<InstalledPackage> {
        val apps = if (Build.VERSION.SDK_INT >= 33) {
            packageManager.getInstalledApplications(PackageManager.ApplicationInfoFlags.of(0))
        } else {
            packageManager.getInstalledApplications(0)
        }
        return apps.mapNotNull { info ->
            try {
                val pkg = if (Build.VERSION.SDK_INT >= 33) {
                    packageManager.getPackageInfo(info.packageName, PackageManager.PackageInfoFlags.of(0))
                } else {
                    packageManager.getPackageInfo(info.packageName, 0)
                }
                // Prefer the ApplicationInfo attached to PackageInfo: this keeps the
                // package metadata and the source/split paths from the same snapshot.
                val packageApp = pkg.applicationInfo ?: info
                val base = packageApp.sourceDir ?: return@mapNotNull null
                val splits = packageApp.splitSourceDirs?.toList().orEmpty()
                val paths = listOf(base) + splits
                val splitNames = pkg.splitNames?.toList().orEmpty()
                val code = if (Build.VERSION.SDK_INT >= 28) pkg.longVersionCode else pkg.versionCode.toLong()
                InstalledPackage(
                    label = packageManager.getApplicationLabel(info).toString(),
                    packageName = info.packageName,
                    versionName = pkg.versionName,
                    versionCode = code,
                    baseApkPath = base,
                    splitApkPaths = splits,
                    splitApkNames = splitNames,
                    totalSourceBytes = paths.sumOf { path -> File(path).takeIf { it.isFile && it.canRead() }?.length() ?: 0L },
                    nativeAbis = detectNativeAbis(paths)
                )
            } catch (_: PackageManager.NameNotFoundException) {
                null // Package changed while the inventory was being read.
            } catch (_: SecurityException) {
                null // Respect package-visibility and platform access restrictions.
            } catch (_: java.io.IOException) {
                null // Ignore an unreadable package archive without aborting the inventory.
            }
        }.sortedBy { it.label.lowercase() }
    }

    private fun detectNativeAbis(apkPaths: List<String>): Set<String> {
        val abis = linkedSetOf<String>()
        apkPaths.forEach { path ->
            // ABI inspection is advisory. A damaged or temporarily unreadable split must
            // not hide an otherwise installed package from the inventory.
            runCatching {
                ZipFile(path).use { zip ->
                    val entries = zip.entries()
                    while (entries.hasMoreElements()) {
                        val name = entries.nextElement().name
                        if (name.startsWith("lib/")) {
                            val parts = name.split('/')
                            if (parts.size >= 3 && parts[2].endsWith(".so")) abis += parts[1]
                        }
                    }
                }
            }
        }
        return abis
    }
}
