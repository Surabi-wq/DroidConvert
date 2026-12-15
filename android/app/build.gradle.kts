import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import org.gradle.api.artifacts.component.ModuleComponentIdentifier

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
val bundletoolRuntime by configurations.creating
// Guava already contains ListenableFuture; exclude the legacy duplicate stub JAR
// from every dependency graph, including transitive Android libraries.
configurations.configureEach {
    exclude(group = "com.google.guava", module = "listenablefuture")
}
val bundletoolJarProvider = providers.provider {
    bundletoolRuntime.resolvedConfiguration.resolvedArtifacts.single {
        it.moduleVersion.id.group == "com.android.tools.build" &&
            it.moduleVersion.id.name == "bundletool"
    }.file
}
val bundletoolTransitiveArtifacts = bundletoolRuntime.incoming.artifactView {
    componentFilter { id ->
        id !is ModuleComponentIdentifier ||
            ((id.group != "com.android.tools.build" || id.module != "bundletool") &&
                (id.group != "org.slf4j" || id.module != "slf4j-api"))
    }
}.files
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
                    val isUnusedR8ServiceDescriptor =
                        entry.name.startsWith("META-INF/services/com.android.tools.r8.")
                    // Bundletool fat JAR embeds SLF4J API classes; Android also gets
                    // the canonical API through slf4j-nop, so remove this duplicate.
                    val isEmbeddedSlf4jApi = entry.name.startsWith("org/slf4j/")
                    if (isArchiveModeDex || isUnusedR8ServiceDescriptor || isEmbeddedSlf4jApi) {
                        if (isArchiveModeDex) removedDexEntries++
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
    // Bundletool uses the SLF4J 1.7 API; provide a no-op Android-safe binding so
    // LoggerFactory.bind() does not fail at runtime or during R8 missing-class checks.
    implementation("org.slf4j:slf4j-nop:1.7.30")
    // Official bundletool APK-set parser and device-targeting matcher. Strip only its
    // unused archive-mode DEX payload; retain the Java implementation and all other resources.
    bundletoolRuntime("com.android.tools.build:bundletool:1.17.2")
    // Preserve the dependency versions previously used by the Android integration.
    bundletoolRuntime("com.google.guava:guava:33.3.1-android")
    bundletoolRuntime("com.google.protobuf:protobuf-java:3.25.5")
    bundletoolRuntime("com.google.protobuf:protobuf-java-util:3.25.5")
    // Keep bundletool's POM dependencies, but replace only its root JAR with the sanitized copy.
    implementation(bundletoolTransitiveArtifacts)
    implementation(files(sanitizedBundletoolJar).builtBy(sanitizeBundletoolArchiveDex))
    testImplementation("junit:junit:4.13.2")
    // Android's org.json stub throws in local JVM tests; use the real implementation for tests.
    testImplementation("org.json:json:20240303")
    androidTestImplementation("androidx.test:runner:1.6.2")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
}
