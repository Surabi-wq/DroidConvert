package com.droidconvert.core

enum class SmartBuildRoute {
    DIRECT_APK_EXPORT,
    COMPLETE_SPLIT_PACKAGE,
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
            SmartBuildRoute.COMPLETE_SPLIT_PACKAGE,
            "Complete split package",
            "All PackageManager-reported components are readable and validated. Export the base and every split into one DroidConvert .apks package for installation through a single PackageInstaller session. A universal APK still requires the original AAB or a prebuilt universal.apk.",
            analysis.components.size
        )
    }
}
