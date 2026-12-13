package com.droidconvert.core

enum class CompatibilityStatus { COMPATIBLE, PARTIALLY_COMPATIBLE, INCOMPATIBLE, UNKNOWN }

data class ApkRequirements(
    val minSdk: Int?,
    val requiredAbis: Set<String>?,
    val requiredFeatures: Set<String>?,
    val requiresGooglePlayServices: Boolean?
)
data class RuntimeFacts(
    val androidApi: Int?,
    val supportedAbis: Set<String>?,
    val availableFeatures: Set<String>?,
    val googlePlayServicesAvailable: Boolean?
)
data class CompatibilityReport(
    val status: CompatibilityStatus,
    val reasons: List<String>,
    val missingRequirements: List<String>
)

object CompatibilityAnalyzer {
    fun analyze(apk: ApkRequirements, runtime: RuntimeFacts): CompatibilityReport {
        val reasons = mutableListOf<String>()
        val missing = mutableListOf<String>()
        var conflict = false
        var satisfied = 0
        var unknown = false

        if (apk.minSdk == null || runtime.androidApi == null) {
            unknown = true
            missing += "APK minSdk or runtime API is unknown"
        } else if (runtime.androidApi < apk.minSdk) {
            conflict = true
            reasons += "Runtime API is below APK minSdk"
            missing += "Android API " + apk.minSdk + "+"
        } else { satisfied++; reasons += "Android API requirement met" }

        if (apk.requiredAbis == null || runtime.supportedAbis == null) {
            unknown = true
            missing += "ABI evidence is incomplete"
        } else if (apk.requiredAbis.isNotEmpty() && apk.requiredAbis.intersect(runtime.supportedAbis).isEmpty()) {
            conflict = true
            reasons += "No required native ABI is supported"
            missing += "One of " + apk.requiredAbis.sorted().joinToString()
        } else { satisfied++; reasons += "ABI requirement met" }

        if (apk.requiredFeatures == null || runtime.availableFeatures == null) {
            unknown = true
            missing += "Device feature evidence is incomplete"
        } else {
            val absent = apk.requiredFeatures - runtime.availableFeatures
            if (absent.isNotEmpty()) {
                conflict = true
                reasons += "Required device features are absent"
                missing += absent.sorted().joinToString()
            } else { satisfied++; reasons += "Declared device features available" }
        }

        if (apk.requiresGooglePlayServices == null || runtime.googlePlayServicesAvailable == null) {
            unknown = true
            missing += "Google Play Services evidence is incomplete"
        } else if (apk.requiresGooglePlayServices && !runtime.googlePlayServicesAvailable) {
            conflict = true
            reasons += "Google Play Services required but unavailable"
            missing += "Google Play Services"
        } else { satisfied++; reasons += "Google Play Services requirement met or not required" }

        val status = when {
            conflict -> CompatibilityStatus.INCOMPATIBLE
            unknown && satisfied > 0 -> CompatibilityStatus.PARTIALLY_COMPATIBLE
            unknown -> CompatibilityStatus.UNKNOWN
            else -> CompatibilityStatus.COMPATIBLE
        }
        return CompatibilityReport(status, reasons, missing)
    }
}
