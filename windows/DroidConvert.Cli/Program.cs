using System.Diagnostics;
using System.IO.Compression;
using System.Security.Cryptography;
using System.Text.Json;
using System.Text.RegularExpressions;

static string? Value(string[] args, string key)
{
    var index = Array.IndexOf(args, key);
    return index >= 0 && index + 1 < args.Length ? args[index + 1] : null;
}

static List<string> Values(string[] args, string key)
{
    var result = new List<string>();
    for (var i = 0; i < args.Length - 1; i++)
        if (args[i] == key) result.Add(args[i + 1]);
    return result;
}

static async Task<(int ExitCode, string Output)> RunAsync(
    string executable, IEnumerable<string> arguments, int timeoutSeconds = 30)
{
    var start = new ProcessStartInfo(executable) { UseShellExecute = false, RedirectStandardOutput = true, RedirectStandardError = true, CreateNoWindow = true };
    foreach (var argument in arguments) start.ArgumentList.Add(argument);
    using var process = Process.Start(start) ?? throw new InvalidOperationException("Could not start " + executable);
    var stdout = process.StandardOutput.ReadToEndAsync();
    var stderr = process.StandardError.ReadToEndAsync();
    using var timeout = new CancellationTokenSource(TimeSpan.FromSeconds(timeoutSeconds));
    try { await process.WaitForExitAsync(timeout.Token); }
    catch (OperationCanceledException) { try { process.Kill(true); } catch { } throw new TimeoutException(Path.GetFileName(executable) + " timed out."); }
    return (process.ExitCode, (await stdout) + (await stderr));
}

static async Task<bool> IsDeviceOnline(string adb, string serial)
{
    var result = await RunAsync(adb, new[] { "-s", serial, "get-state" }, 10);
    return result.ExitCode == 0 && result.Output.Contains("device", StringComparison.OrdinalIgnoreCase);
}

static async Task WaitForEmulatorBoot(string adb, string serial, int timeoutSeconds = 240)
{
    var deadline = DateTime.UtcNow.AddSeconds(timeoutSeconds);
    while (DateTime.UtcNow < deadline)
    {
        if (await IsDeviceOnline(adb, serial))
        {
            var boot = await RunAsync(adb, new[] { "-s", serial, "shell", "getprop", "sys.boot_completed" }, 10);
            if (boot.ExitCode == 0 && boot.Output.Trim() == "1") return;
        }
        await Task.Delay(2000);
    }
    throw new TimeoutException("Android Emulator did not finish booting within " + timeoutSeconds + " seconds.");
}

static bool IsValidPackageId(string value) =>
    Regex.IsMatch(value, @"^[A-Za-z][A-Za-z0-9_]*(\.[A-Za-z][A-Za-z0-9_]*)+$", RegexOptions.CultureInvariant);

static List<string> ExtractVerifiedApks(string archivePath, string destination)
{
    using var zip = ZipFile.OpenRead(archivePath);
    var archiveNames = new HashSet<string>(StringComparer.Ordinal);
    foreach (var item in zip.Entries)
        if (!archiveNames.Add(item.FullName))
            throw new InvalidDataException("APKS archive contains duplicate ZIP entries: " + item.FullName);
    var manifestEntry = zip.GetEntry("droidconvert-manifest.json")
        ?? throw new InvalidDataException("APKS manifest is missing.");
    using var manifestStream = manifestEntry.Open();
    using var document = JsonDocument.Parse(manifestStream);
    var root = document.RootElement;
    if (root.GetProperty("format").GetString() != "droidconvert-apks-v1")
        throw new InvalidDataException("Unsupported DroidConvert APKS archive format.");
    var components = root.GetProperty("components").EnumerateArray().ToList();
    if (components.Count == 0) throw new InvalidDataException("APKS archive contains no APK components.");

    var allowed = new HashSet<string>(StringComparer.Ordinal) { "droidconvert-manifest.json" };
    var paths = new List<string>();
    var hasBase = false;
    foreach (var component in components)
    {
        var entryName = component.GetProperty("path").GetString() ?? "";
        if (entryName != "base.apk" &&
            !(entryName.StartsWith("splits/", StringComparison.Ordinal) &&
              entryName.EndsWith(".apk", StringComparison.Ordinal) &&
              entryName.Length > "splits/.apk".Length &&
              entryName[7..^4].All(c => char.IsAsciiLetterOrDigit(c) || c is '.' or '_' or '-')))
            throw new InvalidDataException("Unsafe or unsupported APK component path: " + entryName);
        if (!allowed.Add(entryName)) throw new InvalidDataException("Duplicate manifest component: " + entryName);
        if (entryName == "base.apk") hasBase = true;
        var entry = zip.GetEntry(entryName) ?? throw new InvalidDataException("APK component is missing: " + entryName);
        var expectedSize = component.GetProperty("size").GetInt64();
        var expectedHash = component.GetProperty("sha256").GetString() ?? "";
        if (expectedSize <= 0 || expectedSize > 2L * 1024 * 1024 * 1024)
            throw new InvalidDataException("APK component has an invalid or excessive declared size: " + entryName);
        if (!Regex.IsMatch(expectedHash, @"^[0-9a-fA-F]{64}$", RegexOptions.CultureInvariant))
            throw new InvalidDataException("APK component has an invalid SHA-256 value: " + entryName);
        var outputPath = Path.Combine(destination, entryName.Replace('/', Path.DirectorySeparatorChar));
        Directory.CreateDirectory(Path.GetDirectoryName(outputPath)!);
        using var input = entry.Open();
        using var output = File.Create(outputPath);
        using var sha = IncrementalHash.CreateHash(HashAlgorithmName.SHA256);
        var buffer = new byte[64 * 1024];
        long bytes = 0;
        int count;
        while ((count = input.Read(buffer, 0, buffer.Length)) > 0)
        {
            output.Write(buffer, 0, count);
            bytes += count;
            if (bytes > expectedSize)
                throw new InvalidDataException("APK component exceeds its declared size: " + entryName);
            sha.AppendData(buffer, 0, count);
        }
        var actualHash = Convert.ToHexString(sha.GetHashAndReset()).ToLowerInvariant();
        if (bytes != expectedSize || !actualHash.Equals(expectedHash, StringComparison.OrdinalIgnoreCase))
            throw new InvalidDataException("APK component integrity check failed: " + entryName);
        paths.Add(outputPath);
    }
    if (!hasBase) throw new InvalidDataException("APKS archive has no base.apk.");
    if (zip.Entries.Any(entry => !allowed.Contains(entry.FullName)))
        throw new InvalidDataException("APKS archive contains an unlisted entry.");
    return paths.OrderBy(path => Path.GetFileName(path) == "base.apk" ? 0 : 1).ToList();
}

static async Task<int> InstallAsync(string adb, string serial, string packageId, IReadOnlyList<string> apkPaths)
{
    var arguments = new List<string> { "-s", serial, "install" };
    if (apkPaths.Count > 1) arguments[2] = "install-multiple";
    arguments.Add("-r");
    arguments.AddRange(apkPaths);
    var result = await RunAsync(adb, arguments, 300);
    Console.WriteLine(result.Output.Trim());
    if (result.ExitCode != 0) return result.ExitCode;
    var verify = await RunAsync(adb, new[] { "-s", serial, "shell", "pm", "path", packageId }, 30);
    if (verify.ExitCode != 0 || !verify.Output.Contains("package:", StringComparison.Ordinal))
        throw new InvalidOperationException("ADB returned success, but the requested package could not be verified on the emulator.");
    return 0;
}

static void PrintHelp()
{
    Console.WriteLine("DroidConvert Windows Android Emulator Bridge");
    Console.WriteLine();
    Console.WriteLine("install --adb <adb.exe> --serial <device> --package <applicationId> --apk <base.apk> [--apk <split.apk> ...]");
    Console.WriteLine("run-emulator --adb <adb.exe> --emulator <emulator.exe> --avd <avd-name> --package <applicationId> (--apks <file.apks> | --apk <file.apk> [--apk <split.apk> ...]) [--serial emulator-5554] [--no-launch]");
    Console.WriteLine();
    Console.WriteLine("run-emulator starts an existing AVD when needed, waits for Android boot, verifies/extracts APKS components, installs the package and launches it.");
    Console.WriteLine("This runs Android apps inside an Android Emulator. It does not translate APK code into a native Windows application.");
}

if (args.Length == 0 || args[0] is "--help" or "-h")
{
    PrintHelp();
    return;
}

try
{
    if (args[0] == "install")
    {
        var adb = Value(args, "--adb");
        var serial = Value(args, "--serial");
        var packageId = Value(args, "--package");
        var apkPaths = Values(args, "--apk");
        if (string.IsNullOrWhiteSpace(adb) || string.IsNullOrWhiteSpace(serial) ||
            string.IsNullOrWhiteSpace(packageId) || !IsValidPackageId(packageId) || apkPaths.Count == 0)
            throw new ArgumentException("Missing required arguments. Use --help.");
        if (!File.Exists(adb) || apkPaths.Any(path => !File.Exists(path)))
            throw new FileNotFoundException("ADB executable or one or more APK files do not exist.");
        Environment.ExitCode = await InstallAsync(adb, serial, packageId, apkPaths);
        return;
    }

    if (args[0] != "run-emulator")
        throw new ArgumentException("Unknown command. Use --help.");

    var adbPath = Value(args, "--adb");
    var emulatorPath = Value(args, "--emulator");
    var avd = Value(args, "--avd");
    var appId = Value(args, "--package");
    var deviceSerial = Value(args, "--serial") ?? "emulator-5554";
    var archivePath = Value(args, "--apks");
    var directApks = Values(args, "--apk");
    if (string.IsNullOrWhiteSpace(adbPath) || string.IsNullOrWhiteSpace(emulatorPath) ||
        string.IsNullOrWhiteSpace(avd) || string.IsNullOrWhiteSpace(appId) || !IsValidPackageId(appId))
        throw new ArgumentException("Missing required emulator arguments. Use --help.");
    if (!File.Exists(adbPath) || !File.Exists(emulatorPath))
        throw new FileNotFoundException("ADB or Android Emulator executable was not found. Run windows/setup-emulator.ps1 first.");
    if ((archivePath is null && directApks.Count == 0) || (archivePath is not null && directApks.Count > 0))
        throw new ArgumentException("Provide exactly one of --apks or one/more --apk arguments.");
    if (archivePath is not null && !File.Exists(archivePath))
        throw new FileNotFoundException("APKS archive does not exist.", archivePath);
    if (directApks.Any(path => !File.Exists(path)))
        throw new FileNotFoundException("One or more APK files do not exist.");

    var tempDirectory = Path.Combine(Path.GetTempPath(), "DroidConvert-" + Guid.NewGuid().ToString("N"));
    Directory.CreateDirectory(tempDirectory);
    try
    {
        var installApks = archivePath is not null
            ? ExtractVerifiedApks(archivePath, tempDirectory)
            : directApks;
        if (installApks.Count > 1 && !installApks.Any(path =>
                Path.GetFileName(path).Equals("base.apk", StringComparison.OrdinalIgnoreCase)))
            throw new InvalidDataException("A split APK set must include its base.apk component.");

        if (!await IsDeviceOnline(adbPath, deviceSerial))
        {
            Console.WriteLine("Starting Android Virtual Device: " + avd);
            var start = new ProcessStartInfo(emulatorPath) { UseShellExecute = false };
            start.ArgumentList.Add("-avd");
            start.ArgumentList.Add(avd);
            start.ArgumentList.Add("-no-snapshot-load");
            using var emulator = Process.Start(start) ?? throw new InvalidOperationException("Could not start Android Emulator.");
        }
        Console.WriteLine("Waiting for Android Emulator boot...");
        await WaitForEmulatorBoot(adbPath, deviceSerial);
        Console.WriteLine("Installing " + appId + "...");
        var exitCode = await InstallAsync(adbPath, deviceSerial, appId, installApks);
        if (exitCode != 0) { Environment.ExitCode = exitCode; return; }

        if (!args.Contains("--no-launch"))
        {
            var launch = await RunAsync(adbPath, new[] { "-s", deviceSerial, "shell", "monkey", "-p", appId, "-c", "android.intent.category.LAUNCHER", "1" }, 30);
            Console.WriteLine(launch.Output.Trim());
            if (launch.ExitCode != 0)
                throw new InvalidOperationException("Package installed, but Android could not launch its launcher activity.");
        }
        Console.WriteLine("DroidConvert completed: Android app is installed in the emulator" + (args.Contains("--no-launch") ? "." : " and launch was requested."));
    }
    finally
    {
        try { Directory.Delete(tempDirectory, true); } catch { }
    }
}
catch (Exception error)
{
    Console.Error.WriteLine("DroidConvert: " + error.Message);
    Environment.ExitCode = 1;
}
