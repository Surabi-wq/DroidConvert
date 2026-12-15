# DroidConvert implementation status

Last updated: 15 December 2026
Target: DroidConvert 0.8.5 single-APK reconstruction

## Implemented in source

| Area | Implementation |
|---|---|
| PackageManager inventory | Uses PackageInfo/ApplicationInfo, direct and public APK source paths, split names, install/update timestamps, min/target SDK, native library directory and shared-library metadata. |
| Component inventory | InstalledComponentInventoryEngine records component IDs/names/types, original paths, file sizes, SHA-256, package/version, ABI, density/language classification, manifest, DEX, resources and extraction/validation state. |
| Dependency graph | Records only the base-to-installed-split relationship evidenced by PackageManager. Original AAB module dependencies remain unknown. |
| Authorized extraction | Direct process read with an already-authorized Shizuku staging adapter as the controlled fallback. |
| Default split-to-single reconstruction | ARSCLib merges the base APK and every installed split, sanitizes split-only manifest metadata, validates DEX/resources/native libraries, signs with the DroidConvert export key and verifies the resulting APK. The user explicitly acknowledges signing/behavior risks before export. |
| Single-file output | Both single and split installations produce one `.apk`. Single APKs are copied byte-for-byte; split APKs are reconstructed into one APK and re-signed with DroidConvert's export certificate. |
| Installation | Reconstructed `.apk` files are passed to Android PackageInstaller. Legacy `.apks` history records remain installable for backward compatibility. |
| Permissions | No broad storage permission was added as a workaround. Existing permissions remain subject to feature and distribution-policy review. |
| UI metadata | App detail view now shows reported install/update dates, min/target SDK, native library directory, shared libraries and inventory warnings. |
| Tests | Added component inventory tests for hash/type/graph, missing files and names without source paths. |

## Export flow

    Installed app
      → PackageManager discovery
      → base + every installed split component staged
      → package/version/signer + ZIP/CRC + DEX dependency validation
          ├─ one APK → byte-preserving .apk (original signer retained)
          └─ split installation
               → ARSCLib binary resource/manifest/DEX/native merge
               → remove split-only metadata and dependencies
               → validate merged resources, DEX and native libraries
               → sign with DroidConvert export certificate
               → apksig cryptographic verification
               → PackageManager metadata + output ZIP validation
               → copy to destination + SHA-256 read-back verification
               → one standalone .apk

    Split exports require an explicit user risk acknowledgement. Re-signing changes
    publisher identity and may break signature-bound services, purchases, login,
    updates, DRM, anti-tamper checks and privileged permissions.

## Validation status

- Single-APK reconstruction changes are on branch `fix/compatibility-first-export-0.8.4`; Android release build and emulator qualification are pending.
- JVM unit tests cover synthetic APK/ZIP fixtures; they do not prove Play Store package compatibility.
- Physical installation/runtime tests across real Android API levels remain pending until a connected device/emulator matrix is executed.
- Universal APK reconstruction from arbitrary installed split sets is not guaranteed. Bundletool universal mode requires original AAB/build input or a legitimate existing universal artifact.
- A reconstructed single APK is not guaranteed to preserve the original publisher signing identity or runtime behavior. The user must acknowledge this risk before starting a split merge.
- Components/features that were never installed or delivered to this device cannot be recovered from the installed file set.
