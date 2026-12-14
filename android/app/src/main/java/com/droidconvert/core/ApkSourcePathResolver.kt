package com.droidconvert.core

import java.io.File

data class ApkSourcePathResolution(
    val basePath: String?,
    val splitPaths: List<String>,
    val warnings: List<String>
)

/**
 * Resolves direct and public PackageManager APK paths without assuming that a
 * non-empty sourceDir is valid. Split array indices are preserved because
 * splitNames and splitSourceDirs are positionally related in PackageInfo.
 */
object ApkSourcePathResolver {
    fun resolve(
        sourceDir: String?,
        publicSourceDir: String?,
        splitSourceDirs: List<String>,
        splitPublicSourceDirs: List<String>,
        splitNames: List<String>
    ): ApkSourcePathResolution {
        val warnings = mutableListOf<String>()
        val base = choose(sourceDir, publicSourceDir)
        if (base == null) {
            warnings += "PackageManager did not expose a usable base APK path."
        } else if (base != sourceDir) {
            warnings += "Base APK path resolved through publicSourceDir fallback."
        }

        if (splitSourceDirs.isNotEmpty() && splitPublicSourceDirs.isNotEmpty() &&
            splitSourceDirs.size != splitPublicSourceDirs.size
        ) {
            warnings += "splitSourceDirs and splitPublicSourceDirs have different lengths; each index was resolved independently."
        }

        val slots = maxOf(splitSourceDirs.size, splitPublicSourceDirs.size)
        val splits = ArrayList<String>(slots)
        for (index in 0 until slots) {
            val direct = splitSourceDirs.getOrNull(index)
            val public = splitPublicSourceDirs.getOrNull(index)
            val selected = choose(direct, public)
            if (selected == null) {
                warnings += "Split path at index $index is blank in both PackageManager source arrays."
            } else {
                if (selected != direct) {
                    warnings += "Split path at index $index resolved through splitPublicSourceDirs fallback."
                }
                splits += selected
            }
        }

        if (splitNames.size != splits.size) {
            warnings += "PackageManager reported \${splits.size} usable split paths and \${splitNames.size} split names."
        }
        val duplicatePaths = (listOfNotNull(base) + splits).groupingBy { it }.eachCount()
            .filterValues { it > 1 }.keys
        if (duplicatePaths.isNotEmpty()) {
            warnings += "PackageManager source metadata contains duplicate APK paths: \${duplicatePaths.joinToString()}."
        }
        return ApkSourcePathResolution(base, splits, warnings.distinct())
    }

    private fun choose(primary: String?, fallback: String?): String? {
        val candidates = listOf(primary, fallback).filterNot { it.isNullOrBlank() }.distinct()
        return candidates.firstOrNull { File(it).isFile && File(it).canRead() }
            ?: candidates.firstOrNull { File(it).isFile }
            ?: candidates.firstOrNull()
    }
}
