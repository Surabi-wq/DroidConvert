# Windows companion

The .NET 8 CLI is a runtime bridge, not a converter. It installs a single APK or a complete split set on a connected Android runtime through the configured ADB executable.

Build: dotnet build windows/DroidConvert.Cli/DroidConvert.Cli.csproj

Example:
DroidConvert.Cli.exe install --adb C:\Android\platform-tools\adb.exe --serial emulator-5554 --package com.example.app --apk base.apk --apk config.arm64_v8a.apk

Installation success is determined by ADB's exit code. Native Windows porting is not implemented.
