# Universal APK build and export

## Desired output

A universal APK is one standalone .apk file. After it is created and transferred to another Android device, the recipient can open it and use Android's normal package installer. DroidConvert and an APK-set installer are not required on the recipient device.

This is different from .apks, which is a container for one or more APK components and is not itself a standalone installable APK.

## Supported, reproducible route

DroidConvert's Windows companion can generate one universal .apk from the original Android App Bundle (.aab) using Google's official bundletool.

Requirements:
- The original publisher/build pipeline .aab file.
- Java runtime available as java on PATH.
- The official bundletool-all.jar downloaded from https://github.com/google/bundletool/releases.

In DroidConvert for Windows:
1. Select the original .aab.
2. Choose **Build Universal APK**.
3. Select the official bundletool JAR.
4. Choose the output .apk filename.
5. Review the signing notice and run the build.

From an existing .apks file, the feature extracts universal.apk only if that exact root-level entry already exists. If the archive contains only device-targeted split components, the operation stops and asks for the original .aab. The independent Droid APKS Inspector also supports --extract-universal output.apk for this exact pre-existing universal payload.

The workflow invokes:

```sh
java -jar bundletool-all.jar build-apks \
  --bundle=application.aab \
  --output=generated.apks \
  --mode=universal \
  --overwrite
```

DroidConvert extracts universal.apk, checks for AndroidManifest.xml and DEX bytecode, then moves the validated file to the selected .apk destination. Temporary files are removed after success, failure, or cancellation.

## Signing and device compatibility

The current UI does not collect a publisher keystore. When no keystore is provided, bundletool uses its default debug signing key. The result is a genuine signed APK suitable for a fresh installation on another compatible Android device. It is not signed with the original Google Play App Signing key and therefore cannot update the Play-installed copy with the same package identity. Android may also reject installation because of minimum SDK, ABI, device feature, package conflict or policy constraints. A universal build can be larger than a device-targeted split set.

## Why installed split APKs cannot simply be merged

A Play-installed split set is an output of the publisher's build pipeline, not a reversible copy of the original AAB. Splits may contain configuration-targeted resources, ABI-specific native libraries, feature modules and module dependency metadata. The installed files do not necessarily retain all build inputs or metadata needed to reconstruct a publisher-equivalent universal package.

Therefore DroidConvert does not claim that concatenating, renaming, or repacking .apk/.apks components produces a universal APK. If only installed split files are available, use the split-aware .apks export to preserve those components, or obtain the original .aab/a genuine universal release artifact from the publisher. A universal APK generated from an AAB includes feature modules configured for fusing into the universal APK by their manifests.

## Verification scope

The builder validates AAB structure before invoking bundletool and validates the resulting APK container for AndroidManifest.xml and DEX bytecode before publishing it. This structural validation is not a cryptographic certificate trust check, malware scan, or proof of runtime compatibility on every device. A real installation test on representative Android devices remains necessary.
