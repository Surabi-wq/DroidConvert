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
    val nativeAbis: Set<String>
) {
    val isSplitPackage: Boolean get() = splitApkPaths.isNotEmpty()
    val allApkPaths: List<String> get() = listOf(baseApkPath) + splitApkPaths
}
