# DroidConvert

Android APK inspection, byte-preserving export, complete installed split-package archiving, user-authorized PackageInstaller integration, evidence-based compatibility analysis, and Windows desktop companion tools.

## Repository layout
- android/: Kotlin Android application and package/archive services.
- windows/: Windows .NET 8 desktop archive extractor, Android Emulator bridge, and universal APK builder for original AAB files.
- tools/DroidApksInspector/: independent APKS container inspector for desktop diagnostics.
- docs/: architecture, security boundaries, testing and implementation status.

## Droid APKS Inspector

The standalone .NET 8 utility detects Google bundletool APKS archives (toc.pb), DroidConvert APKS archives, and generic ZIP containers. It inventories APK payloads, reports sizes and SHA-256 hashes, checks each APK for AndroidManifest.xml, exports JSON diagnostics, and can extract original APK bytes with hash verification.

Usage:
    dotnet run --project tools/DroidApksInspector -- inspect package.apks --json report.json --extract extracted-apks

See [Droid APKS Inspector guide](docs/APKS_INSPECTOR.md).

Important: inspection does not equal installation. Bundletool APKS archives can contain alternative device variants. The inspector detects toc.pb and inventories entries, but does not select a device-compatible variant or install all APKs indiscriminately. Device-specific selection must be performed before installation.

## Windows desktop extractor

The WPF desktop app accepts APK, APKS, APKM, XAPK and ZIP archives by file picker or drag-and-drop. It extracts original archive entries with path traversal/duplicate-entry checks, a 16 GiB expanded-size guard, progress feedback and cancellation.

## Universal APK generation

The Windows companion can build a genuine universal APK from the original publisher/build AAB using Google's official bundletool. It requires Java and a locally supplied bundletool-all.jar. See [Universal APK build guide](docs/UNIVERSAL_APK_BUILD.md).

Installed split APK files cannot reliably be reversed into the original AAB or merged into a publisher-equivalent universal APK. Without the publisher keystore, a generated universal APK cannot update the Play-signed installation.

## Platform constraints

Android package visibility applies. SAF is used for user-selected destinations and documents. Private application sandbox data is not accessed. APK signatures are not bypassed. APKS is a ZIP container holding APK components, not a universal standalone APK. DroidConvert exports single-component installs as APK and split installs as APKS; split archives created by DroidConvert are installed from Export History through Android PackageInstaller. Android still enforces signatures, downgrade rules, device compatibility and user confirmation.

## Build

Android: JDK 17, Android SDK 35, Gradle 8.9+.
Inspector: .NET 8 SDK; run the usage command above or publish a self-contained executable using dotnet publish.


## APK-only export behavior (0.6.2)

The Android app exports one standalone `.apk` file only. For a single-APK installation, it copies the original APK byte-for-byte. For an installed split application, it stages every PackageManager-reported base and split APK, validates package/version/signer identity, analyzes DEX dependencies, performs a binary module merge with ARSCLib (the same underlying resource/module library used by REAndroid APKEditor), removes only known split-delivery metadata, signs the reconstructed APK, and verifies the resulting package before saving it.

If the installed component set is incomplete, protected, conflicting, or fails validation, DroidConvert deletes the partial output and reports a human-readable reason. It does not export ZIP/APKS archives, loose split files, or renamed placeholder files. A reconstructed APK has a new signing identity; apps that enforce their original Play signing certificate may refuse to run or update over the Play Store version.
