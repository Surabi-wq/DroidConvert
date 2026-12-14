# Droid APKS Inspector

Droid APKS Inspector is a standalone diagnostic utility in tools/DroidApksInspector. It is intentionally separate from the Android application so archive diagnostics can be run on a desktop without changing installed-package state on a phone.

## Inspection pipeline
1. Open the ZIP container and reject duplicate or unsafe paths.
2. Enforce entry-count, per-entry and expanded-size limits.
3. Detect bundletool's toc.pb and DroidConvert's own archive manifest independently.
4. Enumerate APK payloads, compute SHA-256, and verify each APK is a readable ZIP containing AndroidManifest.xml; record DEX presence.
5. Detect whether a root-level universal.apk exists and whether it passes basic structural checks.
6. Emit a console summary and optional JSON report; optionally extract original APK bytes and re-check hashes.

## Standalone APK eligibility
The inspector can extract a pre-existing root-level universal.apk with --extract-universal output.apk. Extraction preserves the APK bytes and signature. It does not turn a split-only archive into a standalone APK.

For a new universal APK, use DroidConvert for Windows with the original publisher/build AAB and Google's official bundletool in universal mode. The resulting APK is one file and can be installed through Android's normal installer without DroidConvert, subject to Android version, ABI, signature and package constraints.

## Why APKS is not a single APK
A bundletool APKS file may contain several device variants and mutually exclusive APK sets. Installing every APK entry together is not a safe strategy. Device-specific selection requires selecting one compatible variant and its required splits using bundletool's table of contents and the target device specification. The inspector therefore reports inspection status separately from install readiness and does not claim to install arbitrary bundletool APKS files.

A Play-installed split set is not a reversible copy of the original AAB. If only installed split files are available, the original AAB or a genuine universal APK from the publisher is needed to produce a standalone APK.

## Build and run
See tools/DroidApksInspector/README.md. CI builds and smoke-tests the inspector on Windows.
