package com.droidconvert.core

import android.content.Context

/**
 * APK-only export gate.
 *
 * A single installed APK is already a standalone package and is copied byte-for-byte.
 * Installed split APKs are inspected as a complete component set. They are not merged
 * by concatenating ZIP entries: Android does not expose the original AAB module graph,
 * bundle config, resource merge instructions or feature-fusion declarations from the
 * installed files. Until those build inputs are available, creating a universal APK
 * would risk silently dropping resources, code, ABI libraries or dynamic features.
 */
object UniversalApkReconstructionEngine {
    fun inspectInstalled(item: InstalledPackage, context: Context): InstalledSplitAnalysis {
        val analysis = InstalledSplitAnalyzer.analyze(item, context)
        if (!item.isSplitPackage) return analysis
        val extraFindings = buildList {
            if (item.splitApkNames.size != item.splitApkPaths.size) {
                add("Split inventory is incomplete: split names and file paths do not have a one-to-one mapping.")
            }
            if (analysis.components.size != item.allApkPaths.size) {
                add("Not every installed component could be opened and inspected.")
            }
            if (analysis.components.any { !it.hasManifest }) {
                add("At least one component has no readable AndroidManifest.xml.")
            }
            if (analysis.components.any { it.packageName != null && it.packageName != item.packageName }) {
                add("At least one component belongs to a different package.")
            }
            if (analysis.components.mapNotNull { it.signerSha256 }.distinct().size > 1) {
                add("Components have different signing certificate digests.")
            }
        }
        return analysis.copy(
            missingComponents = (analysis.missingComponents + extraFindings).distinct(),
            canProduceUniversalApk = false,
            limitation = analysis.limitation +
                "\n\nReconstruction decision: BLOCKED. The installed APK set is not a source App Bundle. " +
                "AAPT2/Apktool/DEX inspection can inspect individual components, but cannot infer the original " +
                "bundle resource merge graph, feature fusing rules, or module dependency metadata. " +
                "No component is discarded and no APK is emitted for this split installation. " +
                "Supply the original AAB or an APK Set that already contains a validated universal.apk."
        )
    }
}
