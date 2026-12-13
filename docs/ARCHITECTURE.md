# Architecture

Android Kotlin application is divided into platform adapters and core domain logic. PackageManager enumerates visible installed packages and provides base/split APK paths. SAF supplies user-selected export destinations. The exporter streams bytes and computes SHA-256.

The package model retains base APK and every split APK separately. APKS-style packaging is a ZIP containing original APK byte streams and a manifest; it does not merge, modify, or resign APKs.

Compatibility inspection reads the APK archive metadata exposed by Android PackageManager and combines it with device API level, supported ABIs, declared system features and Google Play Services availability. The analyzer reports only evidence-backed results. Missing manifest declarations or inaccessible runtime facts remain unknown; this is not equivalent to testing the package in an emulator.

Windows integration is isolated in a .NET companion. It must invoke a user-configured emulator/ADB executable without shell interpolation. It is a launcher, not an APK-to-native conversion engine.
