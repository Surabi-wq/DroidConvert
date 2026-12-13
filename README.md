# DroidConvert

Android APK inspection, byte-preserving extraction, split-package archiving, user-authorized file export, and evidence-based compatibility analysis.

## Layout
- android/: Kotlin Android application and core services.
- windows/: Windows .NET 8 Android Emulator bridge, AVD setup script and EXE publishing workflow.
- docs/: architecture, security boundaries, testing and implementation status.

## Platform constraints
Android package visibility applies. SAF is used for user-selected destinations and documents. Private application sandbox data is not accessed. APK signatures are not bypassed. APKS is a ZIP container holding APK components, not a universal APK. An EXE wrapper launches an installed Android runtime; renaming APK to EXE is not conversion. Native Windows porting requires source code and an app-specific rewrite.

## Build
Requires JDK 17, Android SDK 35, Gradle 8.9+. In android/, generate the Gradle wrapper with gradle wrapper --gradle-version 8.9, then run ./gradlew testDebugUnitTest assembleDebug.

Initial implementation status is documented in docs/IMPLEMENTATION_STATUS.md. No build or device test is claimed as passed until CI/device evidence exists.
