package com.droidconvert.core

/**
 * Android's PackageInstaller split entry convention is split_<manifest splitName>.apk.
 * BCP-47 language split names legitimately contain '+' (for example config.b+en+US);
 * replacing that character breaks the name-to-manifest mapping and causes install failure.
 */
object SplitApkFileName {
    private val validSplitName = Regex("[A-Za-z0-9._+\\\\-]+")

    fun validate(splitName: String): String {
        require(splitName.isNotBlank() && validSplitName.matches(splitName)) {
            "Unsupported or unsafe Android split name: $splitName"
        }
        return splitName
    }

    fun sessionFileName(splitName: String): String = "split_\${validate(splitName)}.apk"

    fun isSessionFileName(fileName: String): Boolean =
        fileName.startsWith("split_") &&
            fileName.endsWith(".apk") &&
            validSplitName.matches(fileName.removePrefix("split_").removeSuffix(".apk"))
}
