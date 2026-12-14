# DroidConvert 0.6.1 — Play Store split extraction and export

## Objective

Make the installed-package export path reliable for applications delivered as a base APK plus ABI, density, language and feature splits. The implementation uses only PackageManager-exposed APK sources and user-authorized file access. It does not read another application's private data directory.

## Changes

### 1. PackageManager source resolution

ApkSourcePathResolver resolves sourceDir with publicSourceDir fallback and resolves every split index using splitSourceDirs with splitPublicSourceDirs fallback. It prefers an existing readable file, then an existing file that may be readable by an authorized source adapter. It reports path/name count mismatches and duplicate paths instead of silently dropping them.

Package inventory requests GET_SHARED_LIBRARY_FILES so the shared-library metadata field is populated when Android provides it. Install/update timestamps, SDK levels, native library directory and split names remain part of package metadata.

### 2. Play split manifest sanitation

The reconstruction path now removes:
- manifest-level split, splitTypes and requiredSplitTypes declarations;
- application-level isSplitRequired;
- Play distribution metadata under com.android.vending.* and com.android.stamp.*;
- the base fused-module marker when it only describes the source base module;
- resource-table payload paths referenced by com.android.vending.splits.

The referenced resource entries are nulled without renumbering resource IDs, preserving IDs that DEX or other resources may still reference. The merge continues to use ARSCLib binary resource/manifest handling; it does not concatenate ZIP entries.

### 3. Exact split filename preservation

Android PackageInstaller uses split_<splitName>.apk. BCP-47 language split names can contain +, for example config.b+en+US. Earlier filename normalization replaced that character and broke the mapping between the APK filename and the split manifest. SplitApkFileName now preserves plus signs and rejects unsafe names rather than silently rewriting them. Unit tests cover language, ABI, density and unsafe names.

### 4. DEX dependency and class graph

ARSCLib's DEX parser now inspects every classes*.dex entry across the staged base and split APKs. The analysis counts defined classes, methods and fields, builds cross-component type-reference edges, detects duplicate class definitions, and reports unresolved references inside the application's own package namespace. Parse errors, duplicate definitions and unresolved in-package references block standalone reconstruction; the original complete split archive remains the recovery path. The analysis is cancellable and does not rewrite DEX bytecode.

### 4. Complete split archive validation

Before writing a complete .apks archive, DroidConvert checks every component's package name, version, exact manifest split name, signing certificate and ZIP/manifest structure. During export it verifies source length, modification time and SHA-256 again. The archive preserves the original APK bytes and includes a component manifest.

### 5. Install-session validation

The native PackageInstaller session remains user-confirmed. Android enforces package signature, downgrade and device compatibility rules. The .apks file is a complete split set, not a standalone APK.

## Export flow

    PackageManager
      → resolve base + reported split paths (direct/public fallback)
      → stage readable components
      → component inventory + SHA-256 + APK structure
      → preflight
          ├─ one APK: byte-preserving .apk
          └─ split set:
               → ARSCLib binary merge + Play metadata sanitation
               → local signing + apksig verification
                    ├─ verified: named merged .apk
                    └─ not feasible: original component .apks archive

## Validation

- JVM unit tests cover component inventory, path fallback, split-name mapping, BCP-47 language split naming, APK archive integrity, DEX parsing, duplicate class detection and cross-split class dependency edges.
- CI compiles debug/release, runs unit tests, assembles APK/AAB, validates APK ZIP/signature structure, and launches the app on an API 35 emulator.
- Emulator launch verifies that DroidConvert itself starts; it is not proof that every Play Store package can be reconstructed.
- A representative installed split-app matrix is still needed to qualify ABI, density, language, dynamic-feature, Android-version and post-install runtime behavior.

## Important platform limits

- PackageManager reports only components installed and available for the current user/device. An on-demand dynamic feature that was never delivered to the device cannot be extracted.
- PackageManager does not expose the original AAB module graph, bundle configuration, delivery conditions or all resource merge instructions. A complete universal APK cannot be guaranteed from arbitrary installed split files.
- A rebuilt standalone APK is signed with DroidConvert's local key. It cannot normally update the publisher-signed Play Store installation. The original .apks export preserves publisher signatures.
- For a guaranteed universal APK, the original AAB or a legitimate universal APK artifact is required; Bundletool is used for AAB input, not as a way to invent missing bundle metadata.

## APK size policy

The application package is not padded to an arbitrary 20 MB threshold. Size is increased only when a dependency or resource contributes a verified export, analysis or validation capability. A larger APK by itself does not improve reconstruction correctness.
