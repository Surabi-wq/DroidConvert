param(
    [string]$AvdName = "DroidConvert_API_35",
    [string]$Package = "system-images;android-35;google_apis;x86_64"
)
$ErrorActionPreference = "Stop"

$sdk = $env:ANDROID_SDK_ROOT
if ([string]::IsNullOrWhiteSpace($sdk)) { $sdk = $env:ANDROID_HOME }
if ([string]::IsNullOrWhiteSpace($sdk)) {
    throw "Set ANDROID_SDK_ROOT to your Android SDK directory before running this script."
}

$sdkManager = Join-Path $sdk "cmdline-tools\latest\bin\sdkmanager.bat"
$avdManager = Join-Path $sdk "cmdline-tools\latest\bin\avdmanager.bat"
if (!(Test-Path $sdkManager) -or !(Test-Path $avdManager)) {
    throw "Android SDK Command-line Tools are missing. Install cmdline-tools;latest using Android Studio SDK Manager."
}

& $sdkManager "platform-tools" "emulator" "platforms;android-35" "build-tools;35.0.0" $Package
if ($LASTEXITCODE -ne 0) { throw "sdkmanager failed with exit code $LASTEXITCODE." }

$existing = (& $avdManager list avd) -join "`n"
if ($existing -notmatch [regex]::Escape($AvdName)) {
    "no" | & $avdManager create avd --force --name $AvdName --package $Package --device "pixel_6"
    if ($LASTEXITCODE -ne 0) { throw "avdmanager failed to create the AVD." }
}

Write-Host "DroidConvert AVD ready: $AvdName"
Write-Host "ADB: $(Join-Path $sdk 'platform-tools\adb.exe')"
Write-Host "Emulator: $(Join-Path $sdk 'emulator\emulator.exe')"
Write-Host "Start from DroidConvert CLI using the run-emulator command."
