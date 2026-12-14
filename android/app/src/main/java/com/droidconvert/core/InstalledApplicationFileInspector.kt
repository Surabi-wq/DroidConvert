package com.droidconvert.core

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import java.io.File

data class InstalledApplicationFiles(
    val packageName: String,
    val versionName: String?,
    val versionCode: Long,
    val baseApk: File?,
    val splitApks: List<File>,
    val nativeLibraryDirectory: File?,
    val readableComponents: List<File>,
    val inaccessiblePaths: List<String>
)

class InstalledApplicationFileInspector(private val context: Context) {
    @Suppress("DEPRECATION")
    fun inspect(packageName: String): InstalledApplicationFiles {
        val pm = context.packageManager
        val flags = if (Build.VERSION.SDK_INT >= 33) {
            PackageManager.PackageInfoFlags.of(PackageManager.GET_SHARED_LIBRARY_FILES.toLong())
        } else null
        val info = if (Build.VERSION.SDK_INT >= 33) {
            pm.getPackageInfo(packageName, flags!!)
        } else pm.getPackageInfo(packageName, PackageManager.GET_SHARED_LIBRARY_FILES)
        val app = info.applicationInfo
        val resolved = ApkSourcePathResolver.resolve(
            app?.sourceDir,
            app?.publicSourceDir,
            app?.splitSourceDirs.orEmpty().toList(),
            app?.splitPublicSourceDirs.orEmpty().toList(),
            app?.splitNames?.toList().orEmpty().ifEmpty { info.splitNames?.toList().orEmpty() }
        )
        val base = resolved.basePath?.let(::File)
        val splits = resolved.splitPaths.map(::File)
        val all = listOfNotNull(base) + splits
        val readable = all.filter { it.isFile && it.canRead() }
        val inaccessible = all.filterNot { it.isFile && it.canRead() }.map { it.absolutePath }
        return InstalledApplicationFiles(
            packageName, info.versionName,
            if (Build.VERSION.SDK_INT >= 28) info.longVersionCode else info.versionCode.toLong(),
            base, splits, app?.nativeLibraryDir?.let(::File), readable, inaccessible
        )
    }
}
