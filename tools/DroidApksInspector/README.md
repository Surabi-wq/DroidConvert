# Droid APKS Inspector

Standalone .NET 8 command-line utility for inspecting Android package containers independently from the DroidConvert Android app.

## What it detects
- Google bundletool .apks archives containing toc.pb.
- DroidConvert APKS archives containing droidconvert-manifest.json.
- Generic ZIP-like containers containing APK payloads.
- APK component paths, sizes, SHA-256 hashes, AndroidManifest.xml and DEX presence.
- Whether the archive already contains a root-level universal.apk that can be extracted as a standalone APK.

## Usage
    dotnet run --project tools/DroidApksInspector -- inspect path/to/package.apks --json report.json --extract extracted-apks
    dotnet run --project tools/DroidApksInspector -- inspect path/to/package.apks --extract-universal MyApplication.apk

The universal extraction option only extracts an existing root-level universal.apk. It never merges split APKs or changes the APK signature. If the entry is absent, use the original .aab with DroidConvert for Windows and Google's bundletool.

Publish a standalone Windows executable:
    dotnet publish tools/DroidApksInspector/DroidApksInspector.csproj -c Release -r win-x64 --self-contained true -p:PublishSingleFile=true -o artifacts/droid-apks-inspector

## Important compatibility boundary
Inspection is not installation. A bundletool archive can contain multiple device variants and alternative APK sets. The inspector does not install every APK in the archive together, because that can combine mutually exclusive variants or incompatible configurations. A universal APK is a single APK payload; Android's normal package installer can install it without DroidConvert. APK signature policy, minimum Android version, ABI support, package conflicts and runtime behavior still apply.

A split-only archive cannot be transformed into a true universal APK by concatenation or repacking. For a universal build, the original publisher/build .aab or an already-built universal.apk is required.
