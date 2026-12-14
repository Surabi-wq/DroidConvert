# Play Store APK access, extraction and export

DroidConvert reads installed package metadata and only the APK source paths exposed by Android PackageManager. It does not access another application's private data directory, credentials or account state.

## PackageManager inventory

The inventory uses PackageInfo and ApplicationInfo and records:
- package name, label, version name and version code;
- first install and last update timestamps;
- min/target SDK metadata and native library directory;
- base sourceDir with publicSourceDir fallback;
- splitSourceDirs, splitPublicSourceDirs and splitNames;
- shared-library metadata, source sizes and native ABIs.

The source path arrays and split-name array are checked for mapping discrepancies. A missing or unreadable path is reported as an access/inventory finding, not proof that the component was never installed. Ordinary storage permissions do not grant access to another package's private data.

## Access fallback

1. Read an exposed path directly when the DroidConvert process can read it.
2. When the source path exists but is not readable, use the user-authorized Shizuku file service if it is connected and authorized.
3. Do not silently skip an inaccessible component. Stop export and report its exact state when no supported source adapter can read it.

Shizuku is optional and is not a universal Android permission bypass. No root access is assumed.

## Component inventory

For each PackageManager-reported component, the inventory records ID/name, type, original source path, source filename, size, SHA-256, package/version, ABI, density/language classification, DEX count, resource-table presence, manifest presence, extraction state, validation state and diagnostic text.

The evidence graph records the installed base-to-split relationship. Original AAB module dependencies, delivery conditions and feature-fusion metadata are not available from PackageManager and are reported as unresolved.

## Export decision

### Single APK

If Android reports one APK, DroidConvert exports the original APK bytes without re-signing. The output is named after the application and is verified with destination read-back SHA-256.

### Split installation: attempt one APK

DroidConvert inventories and stages all reported components, then runs the ARSCLib structural reconstruction attempt. The output is accepted only after APK archive, manifest, package/version, DEX/resources/native libraries and apksig signature checks. This is an experimental reconstruction path, not proof that every Play Store package can be transformed into a universal APK.

### Split installation: complete fallback

When the single-APK reconstruction fails or does not pass preflight, DroidConvert offers a separate .apks export. This archive contains the original base and all readable/reported split APKs byte-for-byte, a component manifest, metadata and SHA-256 digests. It is not renamed to .apk and is not described as universal.

The archive can be installed using Android PackageInstaller in one session. Android still enforces signature, downgrade, compatibility and user-confirmation rules. The export does not bypass publisher signing or Play licensing.

## Signing

The complete split archive preserves original APK signatures because APK bytes are not modified. A reconstructed standalone APK is modified and re-signed with DroidConvert's persistent local key. Its signer therefore differs from the original Play publisher; it cannot normally update the original installation and may require uninstalling the original before installing the reconstructed copy.

## Permission and distribution review

- QUERY_ALL_PACKAGES is used only for the core installed-app inventory and remains subject to Google Play's restricted-permission declaration and review.
- REQUEST_INSTALL_PACKAGES is used for explicit user-initiated installation and remains subject to Play declaration/review.
- SAF is used for user-selected export/import destinations.
- MANAGE_EXTERNAL_STORAGE and media permissions do not grant access to app-private APK/data areas. Their use must be justified separately by file-management features and distribution policy; they are not an APK-source access workaround.

## Verification matrix

CI verifies source compilation, unit tests, DroidConvert APK ZIP integrity and APK signature structure. Release qualification still requires physical-device/emulator testing across single APK, ABI/density/language splits, dynamic-feature cases, Android API levels, PackageInstaller success and failure paths, and app launch after install. These device tests must not be claimed based only on CI compilation.
