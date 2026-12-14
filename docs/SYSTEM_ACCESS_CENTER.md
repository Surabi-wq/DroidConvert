# DroidConvert System Access Center

## Implemented architecture

- **SAF**: lets the user select a document tree, persists the granted URI permissions, enumerates direct children with DocumentsContract, and exposes content streams. A provider may grant read-only or read/write access; each operation must use the actual persisted grant.
- **MANAGE_EXTERNAL_STORAGE**: declared as special access and checked with Environment.isExternalStorageManager(). The System Access Center opens the per-app Settings page. This does not unlock another app's private /data/user/<id>/<package> sandbox.
- **MediaStore**: catalog queries for image, video, audio and MediaStore.Files collections; permission grants remain collection-specific. Runtime media permission prompts and mutation APIs are not yet wired into the UI.
- **PackageManager**: InstalledApplicationFileInspector reads sourceDir, splitSourceDirs, version information and nativeLibraryDir. It reports paths that the app process cannot read.
- **Shizuku**: official API/provider dependency, permission request, binder health checks, and a User Service that reports its actual UID and can inspect/list directories visible to that UID. UID 2000 is ADB shell; UID 0 is root. The User Service exposes directory listing, actual UID/capability probes, file-size inspection and bounded 512 KiB streaming reads. It is used to copy unreadable installed APK sources into private cache for analysis/export. It does not write or delete arbitrary source paths.
- **Filesystem explorer**: bounded recursive scan for paths readable by the app process, with depth/entry limits, cancellation, exclusions and symlink avoidance.
- **File operations**: streaming file copy, create, move, rename and delete through SAF when the provider supports the operation; destructive or overwrite operations require explicit confirmation and actual write access.
- **Local index**: SQLite metadata table for scanned file records. The index schema is in place; automatic incremental scheduling, duplicate-hash sweeps and stale-record reconciliation remain follow-up work.

## Security boundaries

Android permission declarations are not proof of access. A path may be hidden or denied by scoped storage, SELinux, filesystem permissions, user profile boundaries, removable-volume state or OEM policy. The UI therefore reports live probes and must not label unavailable access as granted.

Shizuku is not inherently root. ADB-started Shizuku normally runs User Services as shell (UID 2000); root is reported only when the User Service actually returns UID 0. No SELinux, app sandbox or package signature checks are bypassed.

MANAGE_EXTERNAL_STORAGE is subject to Android and distribution-store policy. It must be used only when it is essential to the app's core purpose and the distribution channel permits it. It is not a substitute for SAF and does not grant access to private app data.

## APK export integration

PackageManager inventory and the existing InstalledSplitAnalyzer remain the source of installed package component metadata. The expanded access modules improve discovery and inspection of files that are genuinely readable. They do not reconstruct original AAB bundle metadata, module dependency graphs, resource merge rules or feature-fusing declarations. Installed split APKs are not automatically merged into a universal APK. The export path continues to reject unsafe reconstruction and accepts a genuine single APK, an original AAB through the supported Bundletool workflow, or an APK Set containing a validated universal.apk.

## Verification still required

CI compilation/unit tests do not prove behavior on a physical device. Device testing remains required for Android versions/OEMs, SAF providers, SD/OTG volumes, all-files special access, Shizuku ADB mode, Shizuku root mode, package split variants and media permissions. Runtime installation tests must be conducted on test packages/devices with explicit user confirmation.
