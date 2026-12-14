plugins {
    id("com.android.application")
}
android {
    namespace = "com.droidconvert.splitfixture"
    compileSdk = 35
    dynamicFeatures += setOf(":split-feature")
    defaultConfig {
        applicationId = "com.droidconvert.splitfixture"
        minSdk = 26
        targetSdk = 35
        versionCode = 1
        versionName = "1.0"
    }
}
