# DroidConvert implementation status

Last updated: 15 December 2026
Target: DroidConvert 0.8.4 compatibility-first export

## Implemented in source

| Area | Implementation |
|---|---|
| PackageManager inventory | Uses PackageInfo/ApplicationInfo, direct and public APK source paths, split names, install/update timestamps, min/target SDK, native library directory and shared-library metadata. |
| Component inventory | InstalledComponentInventoryEngine records component IDs/names/types, original paths, file sizes, SHA-256, package/version, ABI, density/language classification, manifest, DEX, resources and extraction/validation state. |
| Dependency graph | Records only the base-to-installed-split relationship evidenced by PackageManager. Original AAB module dependencies remain unknown. |
| Authorized extraction | Direct process read with an already-authorized Shizuku staging adapter as the controlled fallback. |
| Experimental standalone reconstruction | ARSCLib binary merge, manifest sanitation, DroidConvert-key signing and apksig verification remain available for controlled testing; this is not the default for split apps because re-signing changes publisher identity. |
| Compatibility-first split export | The default split-app export is a complete .apks archive containing the original base and every installed split byte-for-byte, with component metadata and SHA-256 values. Original publisher signatures are preserved. |
| Split installation | Existing PackageInstaller session validates the archive manifest/hashes and submits all components in one session with user action required. |
| Permissions | No broad storage permission was added as a workaround. Existing permissions remain subject to feature and distribution-policy review. |
| UI metadata | App detail view now shows reported install/update dates, min/target SDK, native library directory, shared libraries and inventory warnings. |
| Tests | Added component inventory tests for hash/type/graph, missing files and names without source paths. |

## Export flow

    Installed app
      → PackageManager discovery
      → component staging (direct read; authorized root/Shizuku only if needed)
      → per-component inventory + SHA-256 + structural checks
          ├─ one APK → byte-preserving .apk (original signer retained)
          └─ split installation → complete .apks archive
                                  (base + every installed split, original bytes/signers)
                                  → read-back SHA-256 verification
                                  → Android PackageInstaller one-session install

    Optional experimental route (not default): split → ARSCLib merge → DroidConvert signer
    This changes publisher signing identity and can break signature-bound integrations.

## Validation status

- Compatibility-first export changes are on branch `fix/compatibility-first-export-0.8.4`; Android release build and emulator qualification are pending.
- JVM unit tests cover synthetic APK/ZIP fixtures; they do not prove Play Store package compatibility.
- Physical installation/runtime tests across real Android API levels remain pending until a connected device/emulator matrix is executed.
- Universal APK reconstruction from arbitrary installed split sets is not guaranteed. Bundletool universal mode requires original AAB/build input or a legitimate existing universal artifact.
- A split `.apks` archive is a DroidConvert installable container, not a standalone `.apk`; it must be installed through DroidConvert so all components are submitted together. It preserves the original signer, unlike a reconstructed single APK.
- Components/features that were never installed or delivered to this device cannot be recovered from the installed file set.
