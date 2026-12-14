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
     * On Android 11+, package visibility is controlled by QUERY_ALL_PACKAGES
     * or by packages/intents declared in the manifest's queries element.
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
                    packageManager.getPackageInfo(info.packageName, PackageManager.PackageInfoFlags.of(PackageManager.GET_SHARED_LIBRARY_FILES.toLong()))
                } else {
                    packageManager.getPackageInfo(info.packageName, PackageManager.GET_SHARED_LIBRARY_FILES)
                }
                val app = pkg.applicationInfo ?: info
                val applicationSplitNames = app.splitNames?.toList().orEmpty()
                val packageSplitNames = pkg.splitNames?.toList().orEmpty()
                val splitNames = applicationSplitNames.ifEmpty { packageSplitNames }
                val resolvedPaths = ApkSourcePathResolver.resolve(
                    app.sourceDir,
                    app.publicSourceDir,
                    app.splitSourceDirs.orEmpty().toList(),
                    app.splitPublicSourceDirs.orEmpty().toList(),
                    splitNames
                )
                val base = resolvedPaths.basePath ?: return@mapNotNull null
                val splits = resolvedPaths.splitPaths
                val warnings = buildList {
                    addAll(resolvedPaths.warnings)
                    if (applicationSplitNames.isNotEmpty() && packageSplitNames.isNotEmpty() &&
                        applicationSplitNames != packageSplitNames
                    ) {
                        add("ApplicationInfo.splitNames and PackageInfo.splitNames disagree; ApplicationInfo order was used.")
                    }
                }
                val sourcePaths = listOf(base) + splits
                val versionCode = if (Build.VERSION.SDK_INT >= 28) pkg.longVersionCode else pkg.versionCode.toLong()

                InstalledPackage(
                    label = packageManager.getApplicationLabel(app).toString(),
                    packageName = app.packageName ?: info.packageName,
                    versionName = pkg.versionName,
                    versionCode = versionCode,
                    baseApkPath = base,
                    splitApkPaths = splits,
                    splitApkNames = splitNames,
                    totalSourceBytes = sourcePaths.sumOf { path ->
                        File(path).takeIf { it.isFile && it.canRead() }?.length() ?: 0L
                    },
                    nativeAbis = detectNativeAbis(sourcePaths),
                    firstInstallTime = pkg.firstInstallTime,
                    lastUpdateTime = pkg.lastUpdateTime,
                    minSdkVersion = app.minSdkVersion,
                    targetSdkVersion = app.targetSdkVersion,
                    nativeLibraryDir = app.nativeLibraryDir,
                    sharedLibraryFiles = app.sharedLibraryFiles?.toList().orEmpty(),
                    inventoryWarnings = warnings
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
