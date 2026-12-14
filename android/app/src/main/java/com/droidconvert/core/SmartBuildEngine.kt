package com.droidconvert.core

enum class SmartBuildRoute {
    DIRECT_APK_EXPORT,
    RECONSTRUCT_STANDALONE_APK,
    SOURCE_AAB_REQUIRED,
    INCOMPLETE_COMPONENT_SET
}

data class SmartBuildPlan(
    val route: SmartBuildRoute,
    val title: String,
    val explanation: String,
    val componentCount: Int
)

/**
 * Chooses the safest output from the source actually available on the device.
 * It never labels an installed split set as a universal APK.
 */
object SmartBuildEngine {
    fun planInstalled(item: InstalledPackage, analysis: InstalledSplitAnalysis): SmartBuildPlan {
        val complete = analysis.components.size == item.allApkPaths.size &&
            item.splitApkNames.size == item.splitApkPaths.size &&
            analysis.missingComponents.isEmpty()

        if (!complete) {
            return SmartBuildPlan(
                SmartBuildRoute.INCOMPLETE_COMPONENT_SET,
                "Component inventory is incomplete",
                "At least one APK component, split-name mapping, manifest, package identity, version, or signer check failed. Refresh the inventory or restore access before exporting.",
                analysis.components.size
            )
        }

        if (!item.isSplitPackage) {
            return SmartBuildPlan(
                SmartBuildRoute.DIRECT_APK_EXPORT,
                "Original standalone APK",
                "The installation contains one complete APK. Export it byte-for-byte to preserve its original signature.",
                analysis.components.size
            )
        }

        return SmartBuildPlan(
            SmartBuildRoute.RECONSTRUCT_STANDALONE_APK,
            "Reconstruct one standalone APK",
            "All PackageManager-reported components are readable and validated. Run the ARSCLib binary merger, sanitize split-only manifest declarations, sign the merged output, and validate package identity, DEX, native libraries and APK signature before exporting one .apk.",
            analysis.components.size
        )
    }
}
