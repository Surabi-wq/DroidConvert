import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}
android {
    namespace = "com.droidconvert"
    compileSdk = 35
    buildFeatures { aidl = true }
    defaultConfig {
        applicationId = "com.droidconvert"
        minSdk = 26
        targetSdk = 35
        versionCode = 20
        versionName = "0.9.2"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }
    buildTypes {
        release {
            isMinifyEnabled = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}
// Bundletool is distributed as a fat JAR containing archived-APK DEX payloads.
// DroidConvert only uses ExtractApksCommand; the embedded archive-mode DEX is not needed
// and makes Android's D8/R8 reject the mixed .class/.dex program archive.
val bundletoolArchive by configurations.creating {
    isTransitive = false
}
val bundletoolJarProvider = providers.provider { bundletoolArchive.singleFile }
val sanitizedBundletoolJar = layout.buildDirectory.file(
    "generated/bundletool/bundletool-1.17.2-android.jar"
)
val sanitizeBundletoolArchiveDex = tasks.register("sanitizeBundletoolArchiveDex") {
    inputs.file(bundletoolJarProvider)
    outputs.file(sanitizedBundletoolJar)
    doLast {
        val source = bundletoolJarProvider.get()
        val destination = sanitizedBundletoolJar.get().asFile
        destination.parentFile.mkdirs()
        var removedDexEntries = 0
        ZipFile(source).use { archive ->
            ZipOutputStream(destination.outputStream().buffered()).use { output ->
                val entries = archive.entries()
                while (entries.hasMoreElements()) {
                    val entry = entries.nextElement()
                    val isArchiveModeDex = entry.name.startsWith(
                        "com/android/tools/build/bundletool/archive/dex/"
                    ) && entry.name.endsWith(".dex")
                    if (isArchiveModeDex) {
                        removedDexEntries++
                        continue
                    }
                    val copy = ZipEntry(entry.name).apply {
                        if (entry.time >= 0L) time = entry.time
                        comment = entry.comment
                        extra = entry.extra
                    }
                    output.putNextEntry(copy)
                    archive.getInputStream(entry).use { it.copyTo(output) }
                    output.closeEntry()
                }
            }
        }
        check(removedDexEntries > 0) {
            "Expected bundletool's unused archive-mode DEX payload was not found; refusing an unverified Android JAR."
        }
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.activity:activity-ktx:1.9.3")
    implementation("dev.rikka.shizuku:api:13.1.5")
    implementation("dev.rikka.shizuku:provider:13.1.5")
    // Binary split/resource merger (Apache-2.0) and Android APK signing/verification.
    implementation("io.github.reandroid:ARSCLib:1.4.0")
    implementation("com.android.tools.build:apksig:8.7.3")
    // Official bundletool APK-set parser and device-targeting matcher. Strip only its
    // unused archive-mode DEX payload; retain the Java implementation and all other resources.
    bundletoolArchive("com.android.tools.build:bundletool:1.17.2")
    implementation(files(sanitizedBundletoolJar).builtBy(sanitizeBundletoolArchiveDex))
    // Runtime dependencies declared by bundletool's published POM. The root fat JAR
    // is supplied above in sanitized form, so preserve its dependency graph explicitly.
    implementation("com.android.tools.build:aapt2-proto:7.3.0-alpha07-8248216")
    implementation("com.google.auto.value:auto-value-annotations:1.6.2")
    implementation("com.google.dagger:dagger:2.28.3")
    implementation("com.google.errorprone:error_prone_annotations:2.3.1")
    implementation("javax.inject:javax.inject:1")
    implementation("org.bitbucket.b_c:jose4j:0.9.5")
    implementation("org.slf4j:slf4j-api:1.7.30")
    // Bundletool exposes these types in its public command and protobuf APIs.
    implementation("com.google.guava:guava:33.3.1-android")
    implementation("com.google.protobuf:protobuf-java:3.25.5")
    implementation("com.google.protobuf:protobuf-java-util:3.25.5")
    testImplementation("junit:junit:4.13.2")
    androidTestImplementation("androidx.test:runner:1.6.2")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
}
