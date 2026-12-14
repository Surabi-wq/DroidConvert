# DroidConvert implementation status

Last updated: 2026-12-14

## Android application

| Area | Status |
|---|---|
| Installed package inventory | Implemented with PackageManager source paths, base/split detection, app label/icon, version, size and ABI discovery. Android package-visibility policy still limits what can be listed. |
| App navigation and interface | Dashboard, Apps, Analyze, History and Settings; light/dark system theme; search, package-type filters, sorting, details and compatibility report. |
| Single APK export | Implemented. Copies original APK bytes without rebuilding or re-signing, validates ZIP payload and manifest, then verifies destination read-back using SHA-256. Output filename uses the application label and extension .apk. |
| Installed split analysis | Implemented. Inspects available components for manifest, DEX, resources table, assets, native ABIs, package/version metadata and signer digest. |
| Smart Build Engine | Implemented. Routes a complete single APK to byte-preserving export, a complete installed split set to complete split-package export, and incomplete inventories to a blocked diagnostic result. It never labels an installed split set as a universal APK. |\n| Complete split-package export | Implemented in Android 0.4.0. Streams the original base APK and every PackageManager-reported split into one DroidConvert `.apks` container, records split names, package/version, sizes and SHA-256 digests in `droidconvert-manifest.json`, and verifies the archive by SHA-256 read-back. Requires complete split-name mapping and successful component/package/signature inspection. |\n| Installed split to universal APK | Deliberately blocked when only installed split files are available. Original AAB module graph, bundle configuration, resource merge instructions and feature-fusing metadata cannot reliably be recovered from installed APK outputs. The app reports findings and does not emit a misleading base-only APK. |
| APK Set input | Implemented for installation of DroidConvert `droidconvert-apks-v1` complete split containers and extraction of an existing root `universal.apk`. The universal APK is structurally validated and copied unchanged; archives without it are not merged. |
| APK validation | Reads every non-directory ZIP entry to EOF, verifies decompressed byte counts and CRC values, rejects duplicate names and limits entry count. PackageManager parses extracted APK metadata and exposes signer information. Structural validation is not a substitute for apksigner cryptographic verification. |
| Export feedback | Progress, cancellation, SHA-256 read-back checks and local history for successful/failed/cancelled exports. History can submit exported `.apk` or `.apks` files to Android PackageInstaller. |
| UI/device verification | CI compilation and JVM unit tests are automated. Physical-device installation, runtime, OEM document-provider and TalkBack testing remain pending. |

## Windows companion

| Area | Status |
|---|---|
| Desktop package workspace | Branded WPF application; drag/drop and queue for APK, APKS, APKM, XAPK, ZIP and AAB inputs; archive inspection and safe extraction. |
| AAB to universal APK | Implemented using official bundletool build-apks --mode=universal, followed by extraction of generated universal.apk. Requires Java, official bundletool JAR and Android SDK Build-Tools. |
| Existing APKS universal extraction | Implemented only when the archive contains root universal.apk; does not combine device-targeted splits. |
| Universal APK validation | Checks ZIP structure, duplicate entries, entry sizes, aggregate expanded size, manifest, DEX, resources table and native ABI inventory; uses Android aapt dump badging for package/version metadata and Android SDK apksigner for cryptographic signature verification. |
| Signing identity | AAB universal builds currently use bundletool default debug key unless a publisher keystore workflow is added. The generated APK is not signed with the original Play App Signing key and cannot update the Play-installed app. |
| Windows Android Emulator bridge | .NET CLI provisions/uses an existing AVD, installs a single APK or complete verified split set, checks package presence and optionally launches it. |
| Native Windows conversion | Not implemented. Android DEX/ART code and .so libraries are not mechanically converted into native Windows EXE/DLL binaries. |

## Output policy

- A successful Android installed-app export produces one .apk file.
- The app does not export a ZIP/APKS substitute for an installed split package.
- An installed single APK is copied byte-for-byte; no signature changes occur.
- A universal APK can be produced from the original .aab on Windows, or extracted unchanged from an APK Set that already contains universal.apk.
- An APK is never created by renaming a split archive, copying only base.apk, or concatenating ZIP entries.

## Verification policy

GitHub Actions checks Android unit tests/Kotlin compilation/release bundle assembly, Android APK packaging, Windows desktop/CLI builds and the APKS inspector. A green CI run proves those configured tasks completed for its commit. It does not prove every generated APK installs or runs on physical Android devices.

Latest verified smart-export CI run: GitHub Actions run ID `49252941686`; all five jobs succeeded, including Android unit tests/Kotlin compilation, Android APK packaging, Windows desktop/CLI builds, and APKS inspector. The APK package artifact was produced by the `android-package` job. This CI run does not replace physical-device installation and runtime testing.

## Known remaining engineering work

1. Complete Windows universal APK validator CI after the latest metadata-validation changes.
2. Add instrumented Android tests and verify install/launch on real devices or emulators.
3. Add an optional user-provided publisher keystore workflow if an AAB-derived APK must update an existing publisher-signed installation.
4. Do not implement split-to-universal merging unless the original AAB/build metadata or another authoritative reconstruction source is supplied.
