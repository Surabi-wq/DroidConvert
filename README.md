# DroidConvert

Android APK inspection, byte-preserving extraction, split-package archiving, user-authorized file export, evidence-based compatibility analysis, and a Windows desktop archive extractor.

## Layout
- android/: Kotlin Android application and core services.
- windows/: Windows .NET 8 desktop archive extractor (DroidConvert.exe), Android Emulator bridge (CLI EXE), AVD setup script and publishing workflow.
- docs/: architecture, security boundaries, testing and implementation status.

## Windows desktop extractor\nThe WPF desktop app accepts APK, APKS, APKM, XAPK and ZIP archives by file picker or drag-and-drop. It extracts original archive entries with path traversal/duplicate-entry checks, a 16 GiB expanded-size guard, progress feedback and cancellation. It does not rewrite APK contents or generate Windows-native binaries from Android code.\n\n## Platform constraints
Android package visibility applies. SAF is used for user-selected destinations and documents. Private application sandbox data is not accessed. APK signatures are not bypassed. APKS is a ZIP container holding APK components, not a universal APK. An EXE wrapper launches an installed Android runtime; renaming APK to EXE is not conversion. Native Windows porting requires source code and an app-specific rewrite.

## Build
Requires JDK 17, Android SDK 35, Gradle 8.9+. In android/, generate the Gradle wrapper with gradle wrapper --gradle-version 8.9, then run ./gradlew testDebugUnitTest assembleDebug. On Windows, build the desktop extractor with `dotnet publish windows/DroidConvert.Desktop/DroidConvert.Desktop.csproj -c Release -r win-x64 --self-contained true -p:PublishSingleFile=true -o artifacts/windows`.

Initial implementation status is documented in docs/IMPLEMENTATION_STATUS.md. No build or device test is claimed as passed until CI/device evidence exists.
