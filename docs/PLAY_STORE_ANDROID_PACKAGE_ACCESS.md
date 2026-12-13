# Play Store release requirements for APK inventory and installation

DroidConvert reads installed package metadata and the APK paths exposed by Android's
PackageManager. It copies the original APK bytes; it does not repackage, merge, or
re-sign another developer's application.

## Restricted permissions

The Android manifest declares:

- `QUERY_ALL_PACKAGES`: needed only when the product's core user-facing function
  genuinely requires a complete installed-app inventory. Google Play restricts this
  permission and requires the developer to submit the Permissions Declaration Form
  in Play Console. Approval is a Play review decision, not something the app can
  grant itself. If broad visibility is unavailable, DroidConvert can only show apps
  made visible by Android's normal rules and the launcher-intent query fallback.
- `REQUEST_INSTALL_PACKAGES`: used for user-initiated package installation through
  Android's native PackageInstaller. The developer must submit the corresponding
  Play Console declaration when required. Installation remains explicitly user
  initiated and Android displays/controls confirmation and compatibility checks.

The app displays a local-use disclosure before its first inventory scan. Do not
remove or hide that disclosure. Keep the Play Store listing, privacy policy, Data
safety answers, and permission declarations accurate. The app must not upload or
monetize the installed-app inventory unless the relevant policies and disclosures
explicitly permit that processing.

## Export format and installer behavior

- A package with one APK source is exported as a standalone `.apk`.
- A package with a base APK plus split APKs is exported as a DroidConvert `.apks`
  ZIP container. It retains each original APK byte-for-byte and includes a SHA-256
  manifest. It is not a standalone APK and Android's generic file installer does
  not install the ZIP by tapping it.
- Use **Install package** in DroidConvert's export history. DroidConvert verifies
  the archive manifest and streams the base and split APKs into one native
  PackageInstaller session. Android still enforces signing identity, SDK/ABI
  compatibility, downgrade rules, storage and user confirmation.
- A universal standalone APK cannot safely be manufactured from an installed
  split set by renaming or concatenating the split files. That would require a
  legitimate universal build and signing process controlled by the original app
  publisher. DroidConvert must not claim otherwise.
- APK export does not include private application data, credentials, or app state.

## Release validation checklist

1. Build and test both the debug variant and minified release variant.
2. Install the Play-distributed build from an internal testing track and verify
   package visibility on Android 11+ with the Play Console declarations approved.
3. Test a single-APK package and multiple split-package shapes (ABI, density,
   language, and feature splits) on physical devices or emulators.
4. Confirm exported APK bytes and split-component hashes match their sources.
5. Install through DroidConvert's native PackageInstaller session and record the
   system result for success, user cancellation, signature mismatch, downgrade,
   insufficient storage, and incompatible device.
6. Test the exact release signing configuration. Updates require the same signing
   identity as the installed application.
7. Verify the Google Play Data safety form, privacy policy, prominent disclosure,
   and both restricted-permission declarations before production rollout.

CI compilation and unit tests do not replace physical-device testing or Play Console
permission approval.
