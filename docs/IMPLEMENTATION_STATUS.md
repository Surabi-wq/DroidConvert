# Implementation status

Last updated: 2026-12-13

| Feature | Status |
|---|---|
| Installed Android package inventory | Implemented using PackageManager; package-level access failures are isolated |
| Label, package ID, version, source size and icon | Integrated into Android inventory UI |
| Base and split APK detection | Implemented from PackageManager source paths |
| Native ABI discovery | Implemented by inspecting APK ZIP library paths |
| Single APK export | SAF Create Document UI; streamed copy; SHA-256 and read-back verification |
| Split APK export | SAF Create Document UI; APKS-style ZIP retains base and split APK bytes, then verifies component hashes and manifest after reading the selected destination back |
| Archive manifest and component hashes | Implemented; builder and verifier unit tests included |
| APK signature verification | Not implemented; exported APK bytes are not modified |
| Compatibility analysis | Analyzer is integrated with an Analyze action; reads minSdk, declared required features, APK native ABIs, Android API, device features and Google Play Services availability. Unknown declarations remain unknown; this is not a full emulator prediction; decision tests included |
| User-selected document/media export and backup history | Not implemented |
| Windows ADB install bridge | Implemented in .NET 8 CLI |
| Windows Android Emulator orchestration | Implemented in CLI source: starts configured AVD, waits for boot, validates package IDs, installs single APK or hash-verified DroidConvert APKS, verifies installed package and optionally launches it |
| Windows emulator setup | PowerShell provisioning script added; requires Android Studio SDK command-line tools and hardware virtualization |
| Windows EXE distribution | CI publishes self-contained win-x64 single-file launcher and runs a published-EXE help smoke test; emulator and Android SDK are separate prerequisites; emulator runtime verification pending |
| Native Windows porting | Not implemented; requires source code and application-specific port |
| Device-level functional, integration and performance testing | Pending; no physical Android device test claimed |
| Release APK build and naming | CI is configured to build an unsigned release APK and publish it as DroidConvert-release-unsigned.apk; signing with the user's private release key is still pending and the artifact must not be treated as install-ready until signed |

| Windows APKS input hardening | Duplicate ZIP entries, unsafe paths, malformed SHA-256 values, oversized components, hash/size mismatches and split sets without base.apk are rejected |\n\n## Verification policy

A CI run marked successful proves only that the configured build and automated tests completed for that commit. It does not prove runtime behavior on physical devices or Windows emulator configurations. Release readiness requires device and integration evidence.
