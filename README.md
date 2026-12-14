# DroidConvert

Android APK inspection, byte-preserving export, complete installed split-package archiving, user-authorized PackageInstaller integration, evidence-based compatibility analysis, and a Windows desktop archive extractor.

## Layout
- android/: Kotlin Android application and core services.
- windows/: Windows .NET 8 desktop archive extractor (DroidConvert.exe), Android Emulator bridge (CLI EXE), AVD setup script and publishing workflow. The Windows companion also builds a single universal APK from an original Android App Bundle (.aab) using the official bundletool.
- docs/: architecture, security boundaries, testing and implementation status.

## Windows desktop extractor\nThe WPF desktop app accepts APK, APKS, APKM, XAPK and ZIP archives by file picker or drag-and-drop. It extracts original archive entries with path traversal/duplicate-entry checks, a 16 GiB expanded-size guard, progress feedback and cancellation. It does not rewrite APK contents or generate Windows-native binaries from Android code.\n\n## Universal APK generation

The Windows companion can build a genuine universal `.apk` from the original
publisher/build `.aab` using Google's official bundletool. It requires Java
and a locally supplied `bundletool-all.jar`. See
[Universal APK build guide](docs/UNIVERSAL_APK_BUILD.md).

Installed split APK files cannot reliably be reversed into the original AAB or
merged into a publisher-equivalent universal APK. The current builder does not
pretend otherwise. Without a publisher keystore, bundletool uses its default
debug key, so the result cannot update the Play-signed installation.

## Platform constraints
Android package visibility applies. SAF is used for user-selected destinations and documents. Private application sandbox data is not accessed. APK signatures are not bypassed. APKS is a ZIP container holding the original base APK and all split APK components, not a universal standalone APK. DroidConvert 0.2.0 exports single-component installs as `.apk` and split installs as `.apks`; split archives must be installed from DroidConvert Export History so every component is staged through Android PackageInstaller. APK bytes are preserved and SHA-256 read-back verified. Android still enforces package signatures, downgrade rules and user confirmation. An EXE wrapper launches an installed Android runtime; renaming APK to EXE is not conversion. Native Windows porting requires source code and an app-specific rewrite.

## Build
Requires JDK 17, Android SDK 35, Gradle 8.9+. In android/, generate the Gradle wrapper with gradle wrapper --gradle-version 8.9, then run ./gradlew testDebugUnitTest assembleDebug. On Windows, build the desktop extractor with `dotnet publish windows/DroidConvert.Desktop/DroidConvert.Desktop.csproj -c Release -r win-x64 --self-contained true -p:PublishSingleFile=true -o artifacts/windows`.

Initial implementation status is documented in docs/IMPLEMENTATION_STATUS.md. No build or device test is claimed as passed until CI/device evidence exists.
