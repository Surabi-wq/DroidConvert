package com.droidconvert.core

data class InstalledPackage(
    val label: String,
    val packageName: String,
    val versionName: String?,
    val versionCode: Long,
    val baseApkPath: String,
    val splitApkPaths: List<String>,
    val splitApkNames: List<String>,
    val totalSourceBytes: Long,
    val nativeAbis: Set<String>,
    val firstInstallTime: Long = 0L,
    val lastUpdateTime: Long = 0L,
    val minSdkVersion: Int? = null,
    val targetSdkVersion: Int? = null,
    val nativeLibraryDir: String? = null,
    val sharedLibraryFiles: List<String> = emptyList(),
    val inventoryWarnings: List<String> = emptyList()
) {
    val isSplitPackage: Boolean get() = splitApkPaths.isNotEmpty()
    val allApkPaths: List<String> get() = listOf(baseApkPath) + splitApkPaths
}
