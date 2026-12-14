# Universal APK build and export

## Output contract

A successful operation writes exactly one standalone `.apk` file. The file must contain an Android binary manifest and DEX bytecode and must pass Android SDK `apksigner verify`. The output is not an `.apks` container renamed to `.apk`.

## Supported source inputs

DroidConvert supports two lossless routes:

1. **Original Android App Bundle (`.aab`)** — the official bundletool builds in `--mode=universal`. This is the supported route for generating a universal APK that combines modules and configuration resources according to the publisher's bundle metadata and module fusion declarations.
2. **Existing `universal.apk` in an APK Set (`.apks`)** — DroidConvert extracts that exact APK payload without repacking it, then validates its structure and signature.

A device-targeted `.apks` archive containing only `base.apk` and configuration/feature splits is not a valid universal-APK source. Installed split APK files do not preserve all original AAB metadata, module build inputs, resource-merging instructions, or feature-fusion declarations. DroidConvert therefore refuses to concatenate, rename, ZIP-repack, or otherwise guess how to merge those files. Obtain the original publisher/build `.aab` or a publisher-provided universal APK.

## Windows requirements

- Original publisher/build `.aab` (unless the APK Set already contains `universal.apk`).
- Java runtime available as `java` on PATH.
- Official `bundletool-all.jar`: https://github.com/google/bundletool/releases
- Android SDK Build-Tools installed, including `lib/apksigner.jar`.
- `ANDROID_SDK_ROOT` or `ANDROID_HOME` set to the Android SDK directory.

## Build workflow

1. Select the original `.aab`.
2. Choose **Build Universal APK**.
3. Select the official bundletool JAR.
4. Choose the output filename ending in `.apk`.
5. Review the signing notice and run the build.

The build invokes:

```sh
java -jar bundletool-all.jar build-apks \
  --bundle=application.aab \
  --output=generated.apks \
  --mode=universal \
  --overwrite
```

DroidConvert extracts the root `universal.apk` from bundletool's output, validates `AndroidManifest.xml` and DEX bytecode, and runs:

```sh
java -jar <android-sdk>/build-tools/<version>/lib/apksigner.jar \
  verify --verbose --print-certs universal.apk
```

The final file is published only if structural validation and cryptographic signature verification both pass. If apksigner is unavailable or rejects the APK, no successful output is reported and the temporary file is removed. An existing `universal.apk` extracted from an APK Set undergoes the same checks.

## Signing, metadata and compatibility

Without a publisher keystore, bundletool uses its default debug signing key. This creates a signed APK for fresh installation on a compatible device; it is not signed with the original Google Play App Signing key and cannot update the Play-installed app as the same signer. The user may need to uninstall the Play version first, which can remove app data. DroidConvert does not bypass Android's package installer or signature enforcement.

The bundletool universal build preserves package identity and version metadata from the source bundle and includes modules eligible for universal fusion. ABI-specific native libraries and configuration resources are included according to bundletool's universal mode. Universal APKs can be larger than device-targeted split sets. Apps with modules that cannot be fused, device-specific hardware requirements, unsupported native ABI requirements, minimum-SDK constraints, or server-side licensing restrictions may still fail on a target device.

## Installed split APK limitation

A Google Play installation may consist of a base APK plus ABI, density, language, and feature splits. DroidConvert's Android extractor inventories and exports all Android-reported split components into a complete `.apks` set and can submit that set together through Android PackageInstaller. That preserves the installed set for compatible-device installation, but it does **not** create one standalone universal APK.

There is no generally reliable Android SDK Build Tools command that reverses arbitrary installed split APKs into the original AAB or a universal APK. AAB-to-universal conversion requires the original AAB or a prebuilt universal payload. When only installed splits are available, DroidConvert must report that limitation rather than silently omit components or create an invalid APK.

## Validation and test status

Automated checks performed by this builder:
- APK ZIP container opens successfully.
- Every non-directory ZIP entry is fully streamed and decompressed, allowing CRC/decompression errors and entry-size mismatches to be detected; duplicate entry names and excessive entry counts are rejected.
- Binary `AndroidManifest.xml` exists.
- At least one DEX file exists.
- Android SDK `apksigner verify --verbose --print-certs` succeeds.
- Temporary output is removed if validation fails.

These checks do not prove runtime behavior on every Android device. APK Analyzer inspection, ADB installation, and app-launch testing require a representative Android SDK/device test environment and have not been represented as completed merely because a build succeeded.

## Android application workflow

The Android app now includes an **Extract Universal APK from APK Set** action. It searches for the exact root entry `universal.apk`, extracts that payload to a private temporary file, checks APK ZIP structure, manifest and DEX presence, asks Android PackageManager to parse package metadata and return signing-certificate information, and then copies the unchanged APK bytes to the selected destination with SHA-256 read-back verification. Temporary files are deleted after success or failure. This path does not rebuild or re-sign the APK.

For installed split applications, the Android app provides **Universal APK check**. It inventories each PackageManager-reported base/split path, checks readability and APK ZIP structure, reports manifest/DEX/native ABI data, and classifies recognizable ABI, density, and language split names. It reports that a universal APK cannot be safely reconstructed from installed split files alone and explains why. The complete `.apks` export and PackageInstaller-based split installation remain available as the compatible fallback.

The Android app does not currently execute bundletool's AAB-to-universal build. Bundletool is a desktop JVM tool with a separate runtime/dependency model; the Windows companion remains the supported AAB build path. The Android app can consume the resulting `.apks` only when that archive contains `universal.apk`. A device-targeted split-only APK Set is not converted by guessing or ZIP repacking.

## Android split analysis scope

The split analyzer reports component count, component names, file sizes, manifest presence, DEX count, native ABI directories, and obvious configuration split labels. These are structural observations, not proof of full resource dependency resolution, package signature equivalence, feature-module fusion, or runtime compatibility. Android PackageInstaller remains the authoritative installation path for the complete split set.

The Android installed-split report also asks PackageManager to parse each component and reports package name, version code, signer SHA-256, resource-table presence, asset count, DEX count, and native ABI directories. It flags component package/version/signer mismatches where PackageManager exposes the metadata. These are diagnostic checks; they do not reconstruct bundle-level resource relationships.


## APK-only Android export policy (2026-12)

The Android app uses a source-aware export policy. A single-APK installation is exported as one `.apk` byte-for-byte. A split installation is exported as one complete `.apks` package in DroidConvert's `droidconvert-apks-v1` format. The package contains `base.apk`, every PackageManager-reported split under `splits/split_<splitName>.apk`, and `droidconvert-manifest.json` with package/version metadata, component paths, sizes, and SHA-256 hashes. The archive itself is SHA-256 read-back verified. The complete set is installed by staging every APK in one Android PackageInstaller session; it is not a universal APK.

- A single installed APK is copied byte-for-byte and SHA-256 verified after writing.
- An APK Set may be used as an input source only when it contains a genuine `universal.apk`; the extracted APK is validated and copied unchanged.
- Installed split packages are inspected by `UniversalApkReconstructionEngine`, `InstalledSplitAnalyzer`, and `SmartBuildEngine`. When every component and split-name mapping passes validation, `CompleteSplitPackageExporter` exports the complete installed set. It does not claim to rebuild a split-only installation into a universal APK and never emits a partial/base-only APK.
- The original AAB-to-universal Bundletool build is not yet integrated into the Android application. Windows companion support remains separate.
- The engine deliberately refuses to infer resource merge rules, dynamic-feature fusing, module dependencies, or original bundle configuration from installed APK files alone. AAPT2/Apktool/DEX inspection does not recreate those missing bundle inputs.
- Legacy split archive import/installation code, where present, is an input/install capability and is not an export format.

Do not describe split reconstruction, AAB conversion on Android, or runtime compatibility as complete until the relevant source pipeline and device/emulator tests are implemented and pass.


Current implementation note: The APK export function has a single destination path and no archive-output argument. The installed split action runs reconstruction inspection and does not create a base-only APK.


## Smart export and complete split-package fallback (Android 0.4.0)

The Android app now routes installed packages using `SmartBuildEngine`:

- A complete single-APK installation → direct byte-preserving `.apk` export.
- A complete installed split set → complete `.apks` export through `CompleteSplitPackageExporter`.
- An incomplete component inventory, missing split-name mapping, unreadable component, invalid manifest, package/version mismatch, or signer mismatch → export is blocked with diagnostics.
- An installed split set is never represented as a universal APK. The original AAB module graph and bundle-level resource/fusing metadata are not recoverable in general from installed APKs.

The DroidConvert split archive is a documented app-specific container (`droidconvert-apks-v1`), not a claim of byte-for-byte compatibility with Bundletool's internal `.apks` ZIP layout. Its manifest is validated by `ApkPackageInstaller`, which checks every listed component's size and SHA-256 and stages all components in one PackageInstaller session. Android remains responsible for signature enforcement, package compatibility, and user confirmation.

Each source component is structurally validated before packaging. The exporter streams component bytes, calculates SHA-256, checks that source size and modification time did not change during export, and hashes the complete output again after reading it back from the selected document provider. The package manifest is stored as the final ZIP entry; the installer accepts entries in this order and validates the manifest after all component streams have been staged.

Automated routing tests cover direct single APK export, complete split-package fallback, and incomplete inventory rejection. These tests do not replace physical-device installation tests.

## Android 0.5.0 — on-device standalone split reconstruction

The installed-app export action now targets exactly one `.apk` for both single-APK and split-APK installations.

### Split reconstruction pipeline

1. Read PackageManager base and split paths/names.
2. Stage every reported component into a private workspace (streaming; Shizuku is used only when the app UID cannot read a source path and the user has authorized it).
3. Validate each component's ZIP payload, manifest, package name, version code and signing-certificate digest.
4. Load all component APKs as ARSCLib modules.
5. Merge binary resources, binary XML manifests, DEX entries, assets and native libraries using `ApkBundle.mergeModules(true)`.
6. Remove split-only manifest declarations and split-delivery metadata from the merged manifest.
7. Write a new unsigned APK, sign it with the app's persistent AndroidKeyStore signing identity using apksig v1/v2/v3, and verify the signature.
8. Re-parse the output with Android PackageManager, validate the APK ZIP payload, and verify that native library entries and DEX are present.
9. Export one `.apk` to the SAF destination and verify the saved bytes by SHA-256 read-back.

### Dependencies and provenance

- `io.github.reandroid:ARSCLib:1.4.0` — Apache-2.0; binary Android resource table, manifest and APK module operations.
- `com.android.tools.build:apksig:8.7.3` — APK signing and signature verification.
- REA is MIT-licensed, but its Android APK decompilation workflow runs as a host-side Node/MCP workflow with JADX and a full JDK; it is not a drop-in Android library. The on-device implementation uses ARSCLib-based structural evidence and does not claim that the REA MCP runtime is embedded.
- ApkRepacker-Revived is GPL-3.0. Its source was reviewed as a technical reference only; its GPL implementation code is not copied into DroidConvert.

### Signature and installation identity

A reconstructed APK cannot retain the original Play Store signature after binary modification. DroidConvert signs the output with a persistent app-private AndroidKeyStore key. The output is a valid newly signed APK if all validation passes, but it will not be accepted as an update over the publisher-signed Play Store installation when the signing identities differ. The user may need to uninstall the original before installing the reconstructed copy. This is normal Android package-signature enforcement, not a file-format difference.

### Scope of the result

The merger operates on the complete component set reported by PackageManager and refuses missing/unreadable components, package/version mismatches or signer inconsistencies. Dynamic feature modules that were not installed on the device are not present in that source set. A successful structural/signature validation is not a substitute for installation and runtime testing on a target device. PairIP/anti-tamper checks, Play licensing, server-side entitlements and DRM are not bypassed.
