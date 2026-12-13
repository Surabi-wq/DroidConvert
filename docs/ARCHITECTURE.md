# Architecture

Android Kotlin application is divided into platform adapters and core domain logic. PackageManager enumerates visible installed packages and provides base/split APK paths. SAF supplies user-selected export destinations. The exporter streams bytes and computes SHA-256.

The package model retains base APK and every split APK separately. APKS-style packaging is a ZIP containing original APK byte streams and a manifest; it does not merge, modify, or resign APKs.

Compatibility analysis consumes explicit APK requirements and runtime facts. Missing evidence is never inferred. Incompatible means a known hard conflict; Partially Compatible means some evidence is positive but other evidence is incomplete; Compatible requires all modeled facts to be known and satisfied; Unknown means evidence is insufficient.

Windows integration is isolated in a .NET companion. It must invoke a user-configured emulator/ADB executable without shell interpolation. It is a launcher, not an APK-to-native conversion engine.
