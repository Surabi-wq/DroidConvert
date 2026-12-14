# DroidConvert implementation status

Last updated: 14 December 2026
Target: Android 0.5.1 advanced extraction/export reliability upgrade

## Implemented in source

| Area | Implementation |
|---|---|
| PackageManager inventory | Uses PackageInfo/ApplicationInfo, direct and public APK source paths, split names, install/update timestamps, min/target SDK, native library directory and shared-library metadata. |
| Component inventory | InstalledComponentInventoryEngine records component IDs/names/types, original paths, file sizes, SHA-256, package/version, ABI, density/language classification, manifest, DEX, resources and extraction/validation state. |
| Dependency graph | Records only the base-to-installed-split relationship evidenced by PackageManager. Original AAB module dependencies remain unknown. |
| Authorized extraction | Direct process read with an already-authorized Shizuku staging adapter as the controlled fallback. |
| Standalone reconstruction | Uses UniversalApkReconstructionEngine preflight before ARSCLib binary merge, manifest sanitation, signing and apksig verification. |
| Complete split fallback | Failed/unavailable standalone reconstruction now offers a real .apks document export. The archive preserves original APK bytes and includes component metadata and SHA-256 values. |
| Split installation | Existing PackageInstaller session validates the archive manifest/hashes and submits all components in one session with user action required. |
| Permissions | No broad storage permission was added as a workaround. Existing permissions remain subject to feature and distribution-policy review. |
| UI metadata | App detail view now shows reported install/update dates, min/target SDK, native library directory, shared libraries and inventory warnings. |
| Tests | Added component inventory tests for hash/type/graph, missing files and names without source paths. |

## Export flow

    Installed app
      → PackageManager discovery
      → component staging (direct read; authorized Shizuku only if needed)
      → per-component inventory + SHA-256 + structural checks
          ├─ one APK → byte-preserving .apk
          └─ split installation
               → reconstruction preflight
               → ARSCLib merge + sign + APK validation
                    ├─ verified → named standalone .apk
                    └─ blocked/failed → user offered complete .apks
                                        (original APKs + manifest + hashes)

## Validation status

- Source changes are committed to main. CI run #294 is the first validation of commit 8a7a90a.
- JVM unit tests cover synthetic APK/ZIP fixtures; they do not prove Play Store package compatibility.
- Physical installation/runtime tests across real Android API levels remain pending until a connected device/emulator matrix is executed.
- Universal APK reconstruction from arbitrary installed split sets is not guaranteed. Bundletool universal mode requires original AAB/build input or a legitimate existing universal artifact.
- Reconstructed APK signer differs from the original Play signer; complete split archive export preserves original signatures.
