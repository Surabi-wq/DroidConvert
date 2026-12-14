# Droid APKS Inspector

Droid APKS Inspector is a standalone diagnostic utility in tools/DroidApksInspector. It is intentionally separate from the Android application so archive diagnostics can be run on a desktop without changing installed-package state on a phone.

## Inspection pipeline
1. Open the ZIP container and reject duplicate or unsafe paths.
2. Enforce entry-count, per-entry and expanded-size limits.
3. Detect bundletool's toc.pb and DroidConvert's own archive manifest independently.
4. Enumerate APK payloads, compute SHA-256, and verify that each APK is itself a readable ZIP containing AndroidManifest.xml.
5. Emit a console summary and optional JSON report; optionally extract original APK bytes and re-check hashes.

## Why APKS is not a single APK
A bundletool APKS file may contain several device variants and mutually exclusive APK sets. Installing every APK entry together is not a safe strategy. Device-specific installation requires selecting one compatible variant and its required splits using bundletool's table of contents and the target device specification. The inspector therefore reports inspection status separately from install readiness and does not claim to install arbitrary bundletool APKS files.

## Build and run
See tools/DroidApksInspector/README.md. CI builds and smoke-tests the inspector on Windows.
