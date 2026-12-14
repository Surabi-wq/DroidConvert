plugins {
    id("com.android.dynamic-feature")
}
android {
    namespace = "com.droidconvert.splitfixture.feature"
    compileSdk = 35
}
dependencies {
    implementation(project(":split-fixture"))
}
