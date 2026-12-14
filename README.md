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

Installed split APK files cannot be reversed into the original AAB because the original bundle graph and publisher build inputs are not present on the device. DroidConvert 0.8.0 can attempt a device-targeted standalone APK by merging every installed base/split module with ARSCLib and validating the result. This output is not publisher-equivalent and is re-signed locally, so it cannot update the publisher-signed Play installation. Modules/features that were never installed cannot be recovered.

## Deep filesystem access and Root Edition

The Android app includes a Root File Browser and a root-backed APK staging path. The System Access Center can check whether `su -c id -u` actually returns UID 0, scan and browse user-authorized paths such as `/storage/emulated/0/Android/data`, `/storage/emulated/0/Android/obb`, `/data/app`, `/data/user/0`, `/system` and `/vendor`, and export a selected readable file through Android's document picker. Access is requested through the installed superuser manager; DroidConvert does not root the device, unlock its bootloader, install a root daemon, or bypass SELinux/encryption.

The root browser is optional. Without root, DroidConvert continues to use PackageManager, SAF, MANAGE_EXTERNAL_STORAGE where granted, and Shizuku/ADB where authorized. Android 11+ storage restrictions remain in force for standard app access, especially Android/data and Android/obb. A root-capable device may expose more paths, but unreadable, encrypted, locked, transient, or SELinux-protected content can still be unavailable. Private app data under /data/user/0 is sensitive and is shown only through an explicit confirmation flow.

Android package visibility applies. APK signatures are not bypassed. APKS is a ZIP container holding APK components, not a universal standalone APK. DroidConvert exports single-component installs as APK and split installs as APKS; split archives created by DroidConvert are installed from Export History through Android PackageInstaller. Android still enforces signatures, downgrade rules, device compatibility and user confirmation.

## Build

Android: JDK 17, Android SDK 35, Gradle 8.9+.
Inspector: .NET 8 SDK; run the usage command above or publish a self-contained executable using dotnet publish.


## Android 0.8.0 — split APK reconstruction

The Android exporter stages every PackageManager-reported base and split APK before inspection. Readable private staging copies remain the source of truth for subsequent analysis; the inspector does not replace them with inaccessible original installation paths. Root and Shizuku remain optional, explicitly authorized sources for protected installed files.

Split reconstruction attempts to merge every available installed module with ARSCLib, then validates package identity, version, DEX readability, duplicate class definitions, native-library completeness, APK structure and the final signature. Unresolved package-local DEX type references are retained as diagnostics instead of being treated as an automatic hard failure; optional/on-demand components that were never installed cannot be recovered, so the export receipt warns that related app features may not work. This does not claim universal runtime compatibility for missing modules.

Settings is available from the persistent header button. The bottom bar is reserved for Home, Apps, Analyze and History.


## Android 0.8.1 — APK portability audit

For an installed single-APK application, DroidConvert validates the source APK and exports the original signed bytes unchanged. Rebuilding or re-signing a publisher APK without the publisher's key can break signature-bound services, shared UID relationships, privileged platform permissions, updates and OEM integrations.

Before export, the Android app now performs a portability audit covering ZIP/CRC integrity, PackageManager package/version metadata, apksig signature verification, DEX readability, minimum/target SDK, native ABIs, declared device features, shared-library dependencies, source system-app status and signature-protected permissions. The report is included in export history and the success receipt.

This audit identifies likely cross-device blockers; it does not emulate every Android version, vendor framework or hardware combination. A single APK is only portable to devices meeting its minimum SDK, ABI, feature, permission and shared-library requirements. Missing native binaries or OEM platform libraries cannot be generated from the APK. No claim is made that one APK can run on every Android device.


## DroidConvert 0.8.2 — experimental single-APK rebuild

Both installed single-APK and split-APK exports now pass through the ARSCLib reconstruction pipeline. For single APKs, the app stages the original APK as a one-module bundle, rebuilds the binary manifest/resource table and package contents, enables native-library extraction at install time, validates package identity/version, DEX and native payloads, and signs the rebuilt standalone APK with the DroidConvert export certificate. Split APKs continue to merge all installed base and split modules through the same validation/signing pipeline.

This is an aggressive compatibility experiment, not a universal portability guarantee. Re-signing changes the publisher certificate; signature-bound APIs, platform permissions, shared UID behavior, DRM/licensing, integrity checks, OEM camera/gallery services and system-app privileges can stop working. Native libraries remain architecture-specific; the pipeline can preserve and include available ABI variants but cannot translate machine code or synthesize missing vendor libraries. The portability report records these constraints.
