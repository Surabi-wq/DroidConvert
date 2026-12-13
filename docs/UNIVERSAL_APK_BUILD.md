# Universal APK generation

## Supported, reproducible route

DroidConvert's Windows companion can generate one universal `.apk` from the
original Android App Bundle (`.aab`) using Google's official `bundletool`.

Requirements:

- The original publisher/build pipeline `.aab` file.
- Java runtime available as `java` on PATH.
- The official `bundletool-all.jar` downloaded from the Google bundletool
  release page: https://github.com/google/bundletool/releases

In DroidConvert for Windows:

- From an original `.aab`: add or select the bundle, choose **Build Universal APK**,
  select the official bundletool JAR, choose the output `.apk` filename, review
  the signing notice, and run the build.
- From an existing `.apks` file: select it and choose **Build Universal APK**.
  DroidConvert extracts `universal.apk` only if that exact entry is already
  present, then validates the APK without changing its signature. If the APK
  set contains only device-targeted split components, the operation stops and
  asks for the original `.aab`.

The workflow invokes:

```sh
java -jar bundletool-all.jar build-apks \
  --bundle=application.aab \
  --output=generated.apks \
  --mode=universal \
  --overwrite
```

DroidConvert extracts only `universal.apk` from the generated APK set,
checks that it contains an Android manifest and DEX bytecode, then moves the
validated file to the selected `.apk` destination. Temporary files are
removed after success, failure, or cancellation.

## Signing limitations

The current UI does not collect a publisher keystore. When no keystore is
provided, bundletool uses its default debug signing key. The result is a
genuine installable APK, but it is not signed with the original Google Play
App Signing key and cannot update the Play-installed copy. It is suitable for
a fresh installation/test only. A future signing workflow should accept a
user-selected keystore and alias, keep passwords out of command-line arguments
and logs, and never upload private signing material.

## Why installed split APKs cannot simply be merged

A Play-installed split set is an output of the publisher's build pipeline, not
a reversible copy of the original AAB. Splits may contain configuration-targeted
resources, ABI-specific native libraries, feature modules and module dependency
metadata. The installed files do not necessarily retain all build inputs or
metadata needed to reconstruct a publisher-equivalent universal package.

Therefore DroidConvert explicitly refuses to claim that concatenating, renaming,
or repacking `.apk`/ `.apks` components produces a universal APK. If only
installed split files are available, use the existing split-aware installation
path or obtain the original `.aab`/a genuine universal release artifact from
the publisher. A universal APK generated from an AAB includes only feature
modules configured for fusing into the universal APK by their manifests.

## Verification scope

The builder validates AAB structure before invoking bundletool and validates
the resulting APK container for `AndroidManifest.xml` and DEX bytecode before
publishing it. This structural validation is not a cryptographic certificate
trust check, malware scan, or proof of runtime compatibility on every device.
