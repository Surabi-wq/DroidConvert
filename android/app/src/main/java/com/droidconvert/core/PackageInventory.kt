package com.droidconvert.core

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import java.io.File

class PackageInventory(context: Context) {
    private val packageManager = context.packageManager

    @Suppress("DEPRECATION")
    fun listInstalledPackages(): List<InstalledPackage> {
        val apps = if (Build.VERSION.SDK_INT >= 33) {
            packageManager.getInstalledApplications(PackageManager.ApplicationInfoFlags.of(0))
        } else {
            packageManager.getInstalledApplications(0)
        }
        return apps.mapNotNull { info ->
            val base = info.sourceDir ?: return@mapNotNull null
            val splits = info.splitSourceDirs?.toList().orEmpty()
            val paths = listOf(base) + splits
            val pkg = if (Build.VERSION.SDK_INT >= 33) {
                packageManager.getPackageInfo(info.packageName, PackageManager.PackageInfoFlags.of(0))
            } else {
                packageManager.getPackageInfo(info.packageName, 0)
            }
            val code = if (Build.VERSION.SDK_INT >= 28) pkg.longVersionCode else pkg.versionCode.toLong()
            InstalledPackage(
                packageManager.getApplicationLabel(info).toString(), info.packageName,
                pkg.versionName, code, base, splits, paths.sumOf { File(it).length() }
            )
        }.sortedBy { it.label.lowercase() }
    }
}
