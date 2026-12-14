# Architecture

DroidConvert separates Android platform access, package inventory, APK analysis, reconstruction and export.

## Runtime dependency map

    Android PackageManager
      └─ PackageInventory
           └─ InstalledPackage
                ├─ InstalledComponentInventoryEngine
                │    └─ SHA-256 + APK structure + split classification + observed graph
                ├─ InstalledApplicationFileInspector
                │    └─ direct source paths / package metadata
                ├─ ShizukuFileAccessSession (only when already authorized)
                │    └─ private staged component copies
                ├─ UniversalApkReconstructionEngine
                │    └─ InstalledSplitAnalyzer → SmartBuildEngine
                │         └─ AntiSplitReconstructionEngine (ARSCLib)
                │              └─ manifest sanitation → local signing → apksig verification
                └─ CompleteSplitPackageExporter
                     └─ byte-preserving .apks + component manifest + hashes
                          └─ ApkPackageInstaller / PackageInstaller session

## Export contracts

- A single original APK is copied byte-for-byte and retains its source signature.
- A reconstructed standalone APK is a newly signed derivative and is accepted only after structural and cryptographic verification.
- A complete split archive retains original APK bytes and is not represented as a universal APK.
- Original App Bundle module dependencies are not inferred from split filenames. The inventory graph contains only observed installation relationships.

## Security and platform boundaries

PackageManager package visibility and file access are separate capabilities. QUERY_ALL_PACKAGES controls which packages may be queried; it does not grant private-data access. SAF is used for user-selected destinations. Shizuku is an optional, user-authorized file-source adapter, not a default privilege assumption.

Windows AAB-to-universal conversion remains in the desktop companion and uses Bundletool with a real AAB input. The Android app does not synthesize AAB metadata from installed APKs.
