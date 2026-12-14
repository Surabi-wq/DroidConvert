# DroidConvert implementation status

Last updated: 2026-12-14

## Android 0.5.0

| Area | Status |
|---|---|
| Installed package inventory | PackageManager base/split paths, split names, version, app label, size and ABI inventory. |
| Single APK export | Copies the original APK byte-for-byte, validates its ZIP payload and manifest, and verifies destination read-back with SHA-256. |
| Split APK analysis | Inspects every PackageManager-reported component for manifest, DEX, resource table, assets, ABI, package/version and signer metadata. |
| Smart Build Engine | Routes single APKs to direct export, complete split sets to standalone reconstruction, and incomplete inventories to a hard failure. |
| Binary split merger | Added `AntiSplitReconstructionEngine` using ARSCLib 1.4.0 `ApkBundle.mergeModules(true)`. Merges binary resource tables, manifests, DEX entries and APK file entries; it does not concatenate ZIP archives. |
| Manifest sanitation | Removes split-only manifest attributes and known Play split-delivery metadata from the merged manifest before writing. |
| Conflict protection | Rejects conflicting duplicate non-structural ZIP paths; requires byte-identical duplicates. Verifies merged DEX inventory, resource table presence and native library paths. |
| APK signing | Signs reconstructed output using an app-private persistent AndroidKeyStore key with apksig v1/v2/v3 support. |
| APK validation | Reads all ZIP entries, checks manifest and package/version metadata, verifies signer cryptographically with apksig, and verifies the exported file by SHA-256 read-back. |
| Export UI | Installed single and split apps now use one export action and a single `.apk` destination filename. |
| Shizuku source staging | Uses the already-authorized Shizuku file service only when the app UID cannot read an installed APK source path. |
| REA | REA source/docs were audited. REA is MIT-licensed but its Android decompilation flow is host-side Node/MCP with JADX and JDK; that MCP runtime is not embedded in the Android APK. DroidConvert performs on-device structural analysis with ARSCLib and PackageManager. |
| Device verification | CI can verify compilation and JVM tests. Physical-device installation and app runtime tests are still required and are not claimed as completed. |

## Reconstruction pipeline

1. Discover PackageManager base APK and every reported split APK.
2. Stage all source components in a private workspace.
3. Validate ZIP structure, manifest, package identity, version and source signer consistency.
4. Load APK modules with ARSCLib.
5. Merge module resources, manifests, DEX and file entries structurally.
6. Sanitize split-only manifest declarations.
7. Sign the rebuilt APK with DroidConvert's persistent AndroidKeyStore key.
8. Verify ZIP integrity, package/version metadata, DEX, resource table, native library paths and APK signature.
9. Export exactly one `.apk` and verify its saved SHA-256.

## Signature and compatibility

The output of a reconstructed split set is a newly signed APK. The original Play Store signature cannot remain valid after the APK contents are changed. The new signing identity is stable for future exports from the same DroidConvert installation, but it differs from the publisher's Play App Signing identity. Android therefore will not accept the reconstructed APK as an update over the original publisher-signed installation; the original app may need to be uninstalled before installing the reconstructed copy.

Only components actually installed and exposed by PackageManager can be merged. Dynamic feature modules that were never installed are not in the available component set. Play licensing, DRM and anti-tamper checks are not bypassed.

## Windows companion

| Area | Status |
|---|---|
| Desktop package workspace | Branded WPF application with queue and safe extraction for APK/APKS/APKM/XAPK/ZIP/AAB. |
| AAB to universal APK | Uses official bundletool `build-apks --mode=universal`, then extracts the generated universal.apk. |
| Existing APKS universal extraction | Extracts a root universal.apk when already present; it does not claim that device-targeted splits are universal. |
| Universal APK validation | ZIP structure, duplicate entries, size limits, manifest, DEX, resources, ABI, aapt package metadata and apksigner signature validation. |
| Windows Android Emulator bridge | Can install a single APK or a complete split set to an existing AVD and optionally launch it. |
| Native Windows conversion | Not implemented. DEX/ART and Android .so libraries are not converted into native Windows EXE/DLL binaries. |

## Verification policy

A successful CI run proves only the tasks actually configured in that run. It does not prove that a reconstructed APK installs and runs on every Android device. The current reconstruction pipeline still requires real-device/emulator verification with representative Play Store applications, including configuration splits, feature splits, native ABIs and Android versions.

The APK merger dependency is Apache-2.0 (ARSCLib). REA is MIT. ApkRepacker-Revived is GPL-3.0 and was reviewed as a reference only; its GPL source is not copied into DroidConvert.
