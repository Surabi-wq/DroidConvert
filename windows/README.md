# DroidConvert Windows Android Emulator Bridge

This companion runs extracted Android applications **inside an Android Virtual Device (AVD)** on Windows. It does not decompile/translate Android bytecode into native Windows code. Native Windows conversion requires application source code and a platform-specific port.

## 1. Prepare Android Emulator

1. Install Android Studio and its Android SDK Command-line Tools.
2. Set `ANDROID_SDK_ROOT` to the SDK folder (for example, `C:\\Users\\<you>\\AppData\\Local\\Android\\Sdk`).
3. Open PowerShell in the repository and run:

```powershell
.\windows\setup-emulator.ps1
```

The script installs Platform Tools, Emulator, Android 35 and a Google APIs x86_64 system image, then creates the `DroidConvert_API_35` AVD. Hardware virtualization must be enabled and supported by the PC. The first boot can take several minutes.

## 2. Build the Windows EXE

```powershell
dotnet publish .\windows\DroidConvert.Cli\DroidConvert.Cli.csproj -c Release -r win-x64 --self-contained true -p:PublishSingleFile=true -o .\artifacts\windows
```

Output: `artifacts\windows\DroidConvert.Cli.exe`.

The EXE is a self-contained .NET launcher, **not** a bundled Android Emulator. Android SDK/AVD remains a separate prerequisite.

## 3. Run an exported application

For a single APK:

```powershell
.\artifacts\windows\DroidConvert.Cli.exe run-emulator --adb "$env:ANDROID_SDK_ROOT\platform-tools\adb.exe" --emulator "$env:ANDROID_SDK_ROOT\emulator\emulator.exe" --avd "DroidConvert_API_35" --package "com.example.app" --apk ".\export\base.apk"
```

For a DroidConvert `.apks` archive (base + split APKs), use:

```powershell
.\artifacts\windows\DroidConvert.Cli.exe run-emulator --adb "$env:ANDROID_SDK_ROOT\platform-tools\adb.exe" --emulator "$env:ANDROID_SDK_ROOT\emulator\emulator.exe" --avd "DroidConvert_API_35" --package "com.example.app" --apks ".\export\application.apks"
```

The bridge validates the DroidConvert archive manifest, each component's size and SHA-256, starts the AVD if the target emulator is not already online, waits for Android boot, installs the original APK component(s), verifies the package is installed, and requests launch. Add `--no-launch` to install without opening the app. For an already-running AVD, the emulator executable is still required as a validated SDK path, but no new emulator process is started.

Use the real Android application ID shown by DroidConvert, not the display name. Android ABI, API level, hardware features, Google Play services, DRM, sensors, and app licensing can affect runtime compatibility. A successful install does not guarantee every feature works in an emulator.

## Security and scope

- APK bytes are not modified, merged, resigned, or patched.
- APKS ZIP entries are restricted to the expected base/split paths; duplicate entries, unlisted entries, invalid digests, oversized components, size/hash mismatches and split sets without base.apk are rejected. Package IDs are validated before ADB operations.
- Temporary extracted files are deleted after the install attempt.
- Private app sandbox data is not exported.
- The Windows EXE requires Android SDK/Emulator components installed separately and is not a native Windows reimplementation of the Android app.
