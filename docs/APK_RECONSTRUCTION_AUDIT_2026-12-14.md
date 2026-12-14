# APK Extraction & Reconstruction Technical Audit

Audit date: 14 December 2026
Repository: Surabi-wq/DroidConvert
Baseline commit: c9b995d6be25f4b144c18a508e45e5fe4325a212
Upgrade commit: 8a7a90a72f56915738ccf9d7000e24bc14ee18fd

## Executive result

The repository already contained PackageManager inventory, optional Shizuku staging, ZIP/manifest/DEX/resource/ABI inspection, an ARSCLib-based binary split merge attempt, AndroidKeyStore signing with apksig verification, a complete split archive exporter, and a PackageInstaller session installer. The main defect discovered in this pass was the connection between those parts: the active single-APK route did not use the dedicated universal reconstruction preflight, and its failure handler never invoked the complete split archive path even though the launcher and exporter already existed.

The upgrade connects these components and introduces a component-level inventory. The fallback is now a real .apks archive preserving original APK bytes; it is not labelled as a standalone or universal APK.

## Technical audit report

| Area | Baseline finding | Repair |
|---|---|---|
| PackageManager inventory | Used sourceDir and splitSourceDirs; omitted public path fallback and several ApplicationInfo/PackageInfo fields. | Added publicSourceDir and splitPublicSourceDirs fallback, install/update time, min/target SDK, native library directory and shared-library metadata. |
| Package visibility | QUERY_ALL_PACKAGES and launcher intent query are present. Visibility is separate from file access. | Kept existing package visibility model; did not add another broad permission. |
| File access | Direct file read with an already-authorized Shizuku adapter when required. | Retained controlled direct-read → authorized Shizuku staging; inaccessible components are not silently skipped. |
| Split mapping | Analyzer reported name/path count mismatches but lacked persistent per-component status for unmatched names. | Added an explicit component record for missing, unreadable, unavailable and malformed sources. |
| APK extraction | No unified inventory record containing size, SHA-256, component class and extraction/validation state. | Added streaming SHA-256 and per-component structural metadata. |
| Reverse engineering | Analyzer checks manifest presence, DEX count, resources table, assets, ABI and optional package/version/signer data. | Component inventory now surfaces ABI/density/language classification and evidence-based relationships. Original-source reconstruction data remains explicitly unknown. |
| Standalone builder | ARSCLib merge and apksig verification existed, but the active export route used the lower-level analyzer directly. | Active split export now uses UniversalApkReconstructionEngine preflight before ARSCLib. |
| Complete split export | Byte-preserving archive exporter and session installer existed. Main failure path did not offer the archive. Archive export was incorrectly coupled to reconstruction preflight. | Added automatic user-visible .apks fallback; archive path now checks original component inventory rather than requiring universal merge success. |
| Signing | Single source APK preserves its signature; rebuilt merged APK uses DroidConvert's local persistent signing key. | Preserved; signer identity difference is disclosed. |
| CI / QA | Android unit tests and Kotlin compilation were configured. No connected-device runtime matrix was configured. | Added component inventory tests and APK ZIP/signature validation to the packaging job. Physical-device qualification remains pending. |
| UI/UX | App details did not show install/update times or SDK metadata. | Application details now surface captured platform metadata and inventory warnings. |

## Root cause analysis

1. The active split-to-single-APK path called InstalledSplitAnalyzer.analyze directly. That analyzer is a low-level inspection component and deliberately does not certify universal reconstruction. The dedicated UniversalApkReconstructionEngine was not being used in this execution path.
2. The single-APK catch handler deleted the partial output and showed an error. It did not invoke the existing saveSplitPackage Activity Result launcher, so a complete split export could not be offered automatically.
3. The complete archive method called SmartBuildEngine and required the reconstruction route before archiving original APKs. This unnecessarily coupled byte-preserving export to binary merge feasibility.
4. PackageInventory did not retain source path fallbacks, install/update times, SDK targets or shared library metadata.
5. There was no one component inventory that kept path, source size, streamed SHA-256, classification, APK structural facts, access status and validation status together.
6. PackageManager does not expose original App Bundle module dependencies, bundle configuration, resource merge instructions, dynamic-feature delivery conditions or source build inputs. An installed split set cannot be treated as a guaranteed universal APK input.

## Architecture dependency map

    Android PackageManager
      └─ PackageInventory
           ├─ sourceDir / publicSourceDir
           ├─ splitSourceDirs / splitPublicSourceDirs / splitNames
           └─ InstalledPackage metadata
                ├─ InstalledComponentInventoryEngine
                │    ├─ access and extraction status
                │    ├─ ZIP / AndroidManifest presence checks
                │    ├─ DEX / resources / ABI / density / language
                │    ├─ streaming SHA-256 per component
                │    └─ observed base → installed-split graph
                ├─ authorized staging
                │    └─ direct read → authorized Shizuku adapter
                ├─ UniversalApkReconstructionEngine
                │    └─ ARSCLib merge → manifest sanitation
                │         → AndroidKeyStore signing → apksig verification
                └─ recovery after preflight/merge failure
                     └─ CompleteSplitPackageExporter
                          ├─ byte-preserving base + split entries
                          ├─ component manifest + SHA-256 values
                          └─ PackageInstaller session installer

## Prioritized repair plan and completion

| Priority | Work item | Result |
|---|---|---|
| P0 | Connect active single-APK reconstruction to dedicated feasibility preflight. | Implemented |
| P0 | Offer complete split export after single-APK preflight/build failure. | Implemented |
| P0 | Decouple original component archive export from merger success. | Implemented |
| P1 | Add PackageManager public path fallback and metadata capture. | Implemented |
| P1 | Add component-level inventory, streamed SHA-256 and explicit missing/unreadable states. | Implemented |
| P1 | Add evidence-based dependency relations and unresolved-dependency diagnostics. | Implemented |
| P1 | Add per-component metadata to the archive manifest. | Implemented |
| P2 | Add unit coverage and artifact ZIP/signature checks to CI. | Implemented; run #294 is the first validation of the upgrade commit. |
| P2 | Real Android installation and runtime matrix. | Still requires Android emulator/device execution. |

## Known limitations

- ARSCLib reconstruction is an attempted binary transformation, not a guarantee that every Play Store split set can become a universal standalone APK.
- Dynamic features that have not been delivered to the device are not present to extract.
- The graph reports only PackageManager-evidenced base-to-installed-split relationships; it does not invent the original AAB dependency graph.
- A reconstructed standalone APK is signed with DroidConvert's key and normally cannot update the publisher-signed Play Store installation.
- QUERY_ALL_PACKAGES and REQUEST_INSTALL_PACKAGES remain subject to Google Play declarations and review.
- CI is not a substitute for install-and-launch testing on representative Android devices.
