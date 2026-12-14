# Droid APKS Inspector

Standalone .NET 8 command-line utility for inspecting Android package containers independently from the DroidConvert Android app.

## What it detects
- Google bundletool .apks archives containing toc.pb.
- DroidConvert APKS archives containing droidconvert-manifest.json.
- Generic ZIP-like containers containing APK payloads.
- APK component paths, sizes, SHA-256 hashes and presence of the binary AndroidManifest.xml.

## Usage
    dotnet run --project tools/DroidApksInspector -- inspect path/to/package.apks --json report.json --extract extracted-apks

Publish a standalone Windows executable:
    dotnet publish tools/DroidApksInspector/DroidApksInspector.csproj -c Release -r win-x64 --self-contained true -p:PublishSingleFile=true -o artifacts/droid-apks-inspector

## Important compatibility boundary
Inspection is not installation. A bundletool archive can contain multiple device variants and alternative APK sets. The presence of toc.pb is detected, but this utility deliberately does not install every APK in the archive together, because that can combine mutually exclusive variants or incompatible configurations. Correct device-specific selection requires parsing bundletool's table of contents and matching the target device specification. APK signature verification and Android PackageInstaller remain separate checks. DroidConvert's Android app continues to install its own verified archive format through Android PackageInstaller.
