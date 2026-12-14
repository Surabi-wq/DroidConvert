# Implementation status

Last updated: 2026-12-13

## Android application

| Area | Status |
|---|---|
| Multi-page navigation | Implemented: Dashboard, Installed Applications, Compatibility Analyzer, Export History and Settings |
| Visual system | Implemented: consistent spacing, cards, typography hierarchy, surfaces, borders and blue accent |
| Light and dark appearance | Implemented: Android system theme resources plus runtime palette selection |
| Dashboard | Implemented: detected package count, aggregate APK source size, device-volume free-space context, quick actions and truthful empty activity state |
| Installed applications | Implemented: app icon, label, package ID, version, size, package type, search, single/split filter, name/size sorting, refresh, details dialog, analyze/export actions, checkbox multi-selection, select-visible and clear-selection controls |
| Compatibility Analyzer | Implemented: package selection and detailed findings/evidence dialog using the existing analyzer; static-only limitation is disclosed |
| Export feedback | Implemented: byte-based progress and phase/status reporting for single APK, complete split APK set and batch ZIP export; cooperative cancellation checks during streaming; cancellation is recorded separately in history; incomplete SAF destination deletion is best-effort; SHA-256 read-back verification for APK and split archive exports |
| Application details | Implemented: version, version code, base APK path, Android split manifest names and source paths/sizes, aggregate source size and detected native ABIs |
| Inventory controls | Implemented: manual refresh, search, package-type filter and sort order; filter state remains in memory while the Activity is alive |
| Settings and capability disclosure | Implemented: theme behavior, export verification and explicit disclosure of unavailable features |
| Persistent export history | Implemented: locally stores up to 100 export attempts with filename, destination URI, timestamp, outcome and verification/error summary; supports filename search, outcome filters, best-effort open-file action for successful exports, and clearing records without deleting exported files |
| Application private-data backup/restore | Not implemented; private app data is not represented as exportable |
| APK repackaging/conversion studio | Not implemented |
| Full split/base APK visual breakdown | Not implemented; current UI identifies single versus split package and exports verified APKS archive |
| Responsive validation | Layout uses scrollable native Android views and weighted navigation; physical-device/resolution testing remains pending |
| Accessibility audit | Larger 48dp touch targets, tab content descriptions and status announcements added; TalkBack, contrast and large-font audit pending |
| UI instrumentation tests | Pending |
| Physical-device runtime verification | Pending |

## Package inventory and export

| Feature | Status |
|---|---|
| Installed Android package inventory | Implemented using PackageManager; package-level access failures are isolated |
| Label, package ID, version, source size and icon | Integrated into Android inventory |
| Base and split APK detection | Implemented from PackageManager source paths |
| Native ABI discovery | Implemented by inspecting APK ZIP library paths |
| Single APK export | SAF Create Document UI; streamed copy with byte-level progress and cancellation checks; SHA-256 and read-back verification |
| Split APK export | SAF Create Document UI; APKS-style ZIP retains base and split APK bytes; byte-level archive progress, cooperative cancellation, then component/hash/manifest verification after reading destination back |
| Multi-application batch export | Implemented: select multiple installed packages and export one ZIP with per-package folders, original base/split APK bytes, JSON manifest, byte-level progress, cooperative cancellation, streamed SHA-256 generation and read-back verification |
| APK signature verification | Not implemented; exported APK bytes are not modified |
| Compatibility analysis | Static analyzer integrated into UI; reads minSdk, required features, APK native ABIs, Android API, device features and Google Play Services availability. This is not a full runtime/emulator prediction |

## Windows companion

| Feature | Status |
|---|---|
| Windows ADB install bridge | Implemented in .NET 8 CLI |
| Windows Android Emulator orchestration | Starts configured AVD, waits for boot, validates package IDs, installs single APK or hash-verified DroidConvert APKS, verifies installed package and optionally launches it |
| Windows emulator setup | PowerShell provisioning script added; requires Android Studio SDK command-line tools and hardware virtualization |
| Windows EXE distribution | CI publishes a branded self-contained WPF desktop extractor as `DroidConvert.exe`; accepts APK/APKS/APKM/XAPK/ZIP, drag-and-drop, multi-file extraction, progress and cancellation. A separate CLI EXE bridges ADB/Android Emulator installation; runtime emulator test still requires an installed SDK/AVD |
| Native Windows porting | Not implemented; Android APK code cannot be mechanically converted into a native Windows EXE/DLL. The Windows desktop EXE is a separate extractor application; Android native `.so` libraries remain Android binaries |

## Universal APK generation

| Feature | Status |
|---|---|
| Windows AAB input | Implemented: .aab accepted by package queue and validated for BundleConfig.pb and base manifest |
| Universal APK build | Implemented: invokes official bundletool with --mode=universal, extracts universal.apk from the temporary APK set |
| Existing APK set universal extraction | Implemented: extracts and validates an existing universal.apk entry from .apks without modifying its signature; fails clearly when absent |
| Output validation | Implemented: requires AndroidManifest.xml and DEX bytecode before publishing; temporary output is removed on cancellation/failure |
| Installed split APK reverse-merge | Not implemented and not claimed: installed split outputs do not provide a reliable reversible path to the original universal package |
| Publisher signing identity | Not implemented: current build uses bundletool default debug signing when no keystore is supplied; output cannot update the Play-signed app |
| Runtime/device validation | Pending: CI build is not proof of install/runtime compatibility |

## Verification policy

A CI run marked successful proves only that the configured build and automated tests completed for that commit. It does not prove runtime behavior on physical devices, accessibility compliance or responsive behavior across all screen sizes. UI instrumentation, physical-device and integration evidence are still required before calling the UI production-ready.

The Windows desktop extractor is now part of the product source and CI build. No APK release artifact is being generated as part of this work. The current phase adds application details, inventory controls, searchable/filterable local export history with a best-effort open-file action, and accessibility improvements; progress reporting and cooperative cancellation are now implemented for all three export paths; full conversion workflow and Conversion Studio remain separate engineering tasks.


## Compatible installed-app export (0.2.0)

- Single-APK installations are exported as `.apk` with original bytes/signature preserved and SHA-256 read-back verification.
- Split installations are exported as `.apks` containing `base.apk` plus every installed split component. The archive retains each Android split name as `split_<splitName>.apk`; it is not falsely presented as a standalone APK.
- Export history provides an **Install complete APK set** action. DroidConvert validates the archive and stages all components in one Android `PackageInstaller` session. Android retains final control over signature, downgrade, device compatibility and user confirmation.
- Universal single-APK reconstruction from installed split files is not claimed; the original publisher `.aab` is required for a bundletool universal APK build.
- Runtime device testing remains required for OEM-specific document providers and installation policies.