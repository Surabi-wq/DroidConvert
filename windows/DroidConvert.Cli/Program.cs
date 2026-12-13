using System.Diagnostics;

static string? Value(string[] args, string key)
{
    var index = Array.IndexOf(args, key);
    return index >= 0 && index + 1 < args.Length ? args[index + 1] : null;
}

if (args.Length == 0 || args[0] is "--help" or "-h")
{
    Console.WriteLine("DroidConvert Windows runtime launcher");
    Console.WriteLine("install --adb <adb.exe> --serial <device> --package <applicationId> --apk <base.apk> [--apk <split.apk> ...]");
    Console.WriteLine("This installs original APK components on a connected Android runtime. It does not convert APK to a native EXE.");
    return;
}
if (args[0] != "install")
{
    Console.Error.WriteLine("Unknown command. Use --help.");
    Environment.ExitCode = 2;
    return;
}

var adb = Value(args, "--adb");
var serial = Value(args, "--serial");
var packageId = Value(args, "--package");
var apkPaths = new List<string>();
for (var i = 0; i < args.Length - 1; i++)
    if (args[i] == "--apk") apkPaths.Add(args[i + 1]);

if (string.IsNullOrWhiteSpace(adb) || string.IsNullOrWhiteSpace(serial) ||
    string.IsNullOrWhiteSpace(packageId) || apkPaths.Count == 0)
{
    Console.Error.WriteLine("Missing required arguments. Use --help.");
    Environment.ExitCode = 2;
    return;
}
if (!File.Exists(adb) || apkPaths.Any(p => !File.Exists(p)))
{
    Console.Error.WriteLine("ADB executable or one or more APK files do not exist.");
    Environment.ExitCode = 2;
    return;
}

var start = new ProcessStartInfo(adb) { UseShellExecute = false };
start.ArgumentList.Add("-s");
start.ArgumentList.Add(serial);
start.ArgumentList.Add(apkPaths.Count == 1 ? "install" : "install-multiple");
start.ArgumentList.Add("-r");
foreach (var path in apkPaths) start.ArgumentList.Add(path);

using var process = Process.Start(start);
if (process is null)
{
    Console.Error.WriteLine("Could not start ADB.");
    Environment.ExitCode = 1;
    return;
}
await process.WaitForExitAsync();
if (process.ExitCode != 0)
{
    Console.Error.WriteLine("ADB installation failed with exit code " + process.ExitCode + ".");
    Environment.ExitCode = process.ExitCode;
    return;
}
Console.WriteLine("APK component installation completed for " + packageId + ". Launch the app from the runtime UI.");
