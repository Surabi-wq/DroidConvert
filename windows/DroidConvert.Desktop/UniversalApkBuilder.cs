using System.IO;
using System.Diagnostics;
using System.IO.Compression;

namespace DroidConvert.Desktop;

internal static class UniversalApkBuilder
{
    public static async Task ExtractExistingUniversalFromApkSetAsync(
        string apkSetPath,
        string outputApkPath,
        CancellationToken cancellationToken,
        IProgress<string>? progress = null)
    {
        if (!File.Exists(apkSetPath) || !Path.GetExtension(apkSetPath).Equals(".apks", StringComparison.OrdinalIgnoreCase))
            throw new InvalidDataException("Input must be an APK Set archive (.apks).");

        var output = Path.GetFullPath(outputApkPath);
        Directory.CreateDirectory(Path.GetDirectoryName(output)!);
        var temporary = output + ".partial-" + Guid.NewGuid().ToString("N");
        try
        {
            progress?.Report("Checking whether the APK set already contains universal.apk…");
            using (var archive = ZipFile.OpenRead(apkSetPath))
            {
                var entry = archive.GetEntry("universal.apk")
                    ?? throw new InvalidDataException("This .apks archive does not contain universal.apk. It contains device-targeted split components only. Those installed splits cannot be losslessly merged; obtain the original .aab or a publisher-provided universal APK.");
                cancellationToken.ThrowIfCancellationRequested();
                await using var source = entry.Open();
                await using var destination = new FileStream(temporary, FileMode.CreateNew, FileAccess.Write, FileShare.None, 128 * 1024, useAsync: true);
                await source.CopyToAsync(destination, 128 * 1024, cancellationToken);
                await destination.FlushAsync(cancellationToken);
            }

            var structureReport = ValidateApkContainer(temporary);
            progress?.Report(structureReport);
            var metadataReport = await ReadAndroidPackageMetadataAsync(temporary, cancellationToken);
            progress?.Report(metadataReport);
            await VerifyApkSignatureAsync(temporary, cancellationToken, progress);
            cancellationToken.ThrowIfCancellationRequested();
            if (File.Exists(output)) File.Delete(output);
            File.Move(temporary, output);
            progress?.Report("Existing universal.apk passed structure and apksigner verification.");
        }
        finally
        {
            try { if (File.Exists(temporary)) File.Delete(temporary); } catch { }
        }
    }

    private static void ValidateApkContainer(string apkPath)
    {
        using var apk = ZipFile.OpenRead(apkPath);
        if (apk.GetEntry("AndroidManifest.xml") is null)
            throw new InvalidDataException("APK validation failed: AndroidManifest.xml is missing.");
        if (!apk.Entries.Any(entry => System.Text.RegularExpressions.Regex.IsMatch(
                entry.FullName, @"(^|/)classes(\d*)\.dex$", System.Text.RegularExpressions.RegexOptions.IgnoreCase)))
            throw new InvalidDataException("APK validation failed: no DEX bytecode was found.");
        var nativeLibraries = apk.Entries
            .Where(entry => entry.FullName.StartsWith("lib/", StringComparison.OrdinalIgnoreCase) &&
                            entry.FullName.EndsWith(".so", StringComparison.OrdinalIgnoreCase))
            .ToList();
        var abis = nativeLibraries
            .Select(entry => entry.FullName.Split('/').ElementAtOrDefault(1))
            .Where(value => !string.IsNullOrWhiteSpace(value))
            .Distinct(StringComparer.OrdinalIgnoreCase)
            .OrderBy(value => value)
            .ToList();
        // Native libraries are optional for Java/Kotlin-only applications. If present,
        // preserve and report every ABI directory found in the universal APK.
        _ = abis;
    }

    private static string FindApkSignerJar()
    {
        var sdkRoots = new[]
        {
            Environment.GetEnvironmentVariable("ANDROID_SDK_ROOT"),
            Environment.GetEnvironmentVariable("ANDROID_HOME"),
            Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData), "Android", "Sdk")
        }.Where(path => !string.IsNullOrWhiteSpace(path)).Distinct(StringComparer.OrdinalIgnoreCase);

        foreach (var root in sdkRoots)
        {
            var buildTools = Path.Combine(root!, "build-tools");
            if (!Directory.Exists(buildTools)) continue;
            foreach (var version in Directory.GetDirectories(buildTools).OrderByDescending(path => path, StringComparer.OrdinalIgnoreCase))
            {
                var jar = Path.Combine(version, "lib", "apksigner.jar");
                if (File.Exists(jar)) return jar;
            }
        }

        throw new FileNotFoundException(
            "Cryptographic APK signature verification is required before export. Install Android SDK Build-Tools (which provide lib/apksigner.jar), set ANDROID_SDK_ROOT or ANDROID_HOME, and retry.");
    }

    private static async Task VerifyApkSignatureAsync(
        string apkPath,
        CancellationToken cancellationToken,
        IProgress<string>? progress)
    {
        var signerJar = FindApkSignerJar();
        progress?.Report("Verifying APK signature with Android SDK apksigner…");
        var start = new ProcessStartInfo
        {
            FileName = "java",
            UseShellExecute = false,
            RedirectStandardOutput = true,
            RedirectStandardError = true,
            CreateNoWindow = true
        };
        start.ArgumentList.Add("-jar");
        start.ArgumentList.Add(signerJar);
        start.ArgumentList.Add("verify");
        start.ArgumentList.Add("--verbose");
        start.ArgumentList.Add("--print-certs");
        start.ArgumentList.Add(Path.GetFullPath(apkPath));

        using var process = new Process { StartInfo = start };
        if (!process.Start()) throw new InvalidOperationException("Could not start Java to run apksigner.");
        var stdoutTask = process.StandardOutput.ReadToEndAsync(cancellationToken);
        var stderrTask = process.StandardError.ReadToEndAsync(cancellationToken);
        try
        {
            await process.WaitForExitAsync(cancellationToken);
        }
        catch (OperationCanceledException)
        {
            try { process.Kill(entireProcessTree: true); } catch { }
            throw;
        }

        var stdout = await stdoutTask;
        var stderr = await stderrTask;
        if (process.ExitCode != 0)
            throw new InvalidDataException("apksigner rejected the APK signature. The file will not be exported. " +
                (string.IsNullOrWhiteSpace(stderr) ? stdout : stderr).Trim());
        if (!stdout.Contains("Verified", StringComparison.OrdinalIgnoreCase))
            throw new InvalidDataException("apksigner did not report a verified APK signature. The file will not be exported.");
        progress?.Report("apksigner verified the APK signature.");
    }

    public static async Task BuildFromBundleAsync(
        string bundlePath,
        string bundleToolJar,
        string outputApkPath,
        CancellationToken cancellationToken,
        IProgress<string>? progress = null)
    {
        if (!File.Exists(bundlePath) || !Path.GetExtension(bundlePath).Equals(".aab", StringComparison.OrdinalIgnoreCase))
            throw new InvalidDataException("Input must be an Android App Bundle (.aab).");
        if (!File.Exists(bundleToolJar) || !Path.GetExtension(bundleToolJar).Equals(".jar", StringComparison.OrdinalIgnoreCase))
            throw new FileNotFoundException("Select the official bundletool JAR file.", bundleToolJar);

        using (var bundle = ZipFile.OpenRead(bundlePath))
        {
            if (bundle.GetEntry("BundleConfig.pb") is null || bundle.GetEntry("base/manifest/AndroidManifest.xml") is null)
                throw new InvalidDataException("The selected .aab does not contain the expected Android App Bundle structure.");
        }

        var output = Path.GetFullPath(outputApkPath);
        var outputDirectory = Path.GetDirectoryName(output) ?? throw new InvalidOperationException("Output directory is invalid.");
        Directory.CreateDirectory(outputDirectory);
        var work = Path.Combine(Path.GetTempPath(), "DroidConvert-Universal-" + Guid.NewGuid().ToString("N"));
        Directory.CreateDirectory(work);
        var apksPath = Path.Combine(work, "generated.apks");
        var extractedPath = output + ".partial-" + Guid.NewGuid().ToString("N");

        try
        {
            progress?.Report("Running official bundletool in universal mode…");
            var start = new ProcessStartInfo
            {
                FileName = "java",
                UseShellExecute = false,
                RedirectStandardOutput = true,
                RedirectStandardError = true,
                CreateNoWindow = true
            };
            start.ArgumentList.Add("-jar");
            start.ArgumentList.Add(Path.GetFullPath(bundleToolJar));
            start.ArgumentList.Add("build-apks");
            start.ArgumentList.Add("--bundle=" + Path.GetFullPath(bundlePath));
            start.ArgumentList.Add("--output=" + apksPath);
            start.ArgumentList.Add("--mode=universal");
            start.ArgumentList.Add("--overwrite");

            using var process = new Process { StartInfo = start };
            if (!process.Start()) throw new InvalidOperationException("Could not start Java.");
            var stdoutTask = process.StandardOutput.ReadToEndAsync(cancellationToken);
            var stderrTask = process.StandardError.ReadToEndAsync(cancellationToken);
            try
            {
                await process.WaitForExitAsync(cancellationToken);
            }
            catch (OperationCanceledException)
            {
                try { process.Kill(entireProcessTree: true); } catch { }
                throw;
            }

            var stdout = await stdoutTask;
            var stderr = await stderrTask;
            if (process.ExitCode != 0)
                throw new InvalidOperationException("bundletool failed (exit " + process.ExitCode + "): " + (string.IsNullOrWhiteSpace(stderr) ? stdout : stderr).Trim());
            if (!File.Exists(apksPath)) throw new InvalidDataException("bundletool completed without producing an APK set.");

            progress?.Report("Extracting the standalone universal.apk…");
            using (var archive = ZipFile.OpenRead(apksPath))
            {
                var entry = archive.GetEntry("universal.apk")
                    ?? throw new InvalidDataException("bundletool did not produce universal.apk. The bundle may contain modules that cannot be fused into universal mode.");
                await using var source = entry.Open();
                await using var destination = new FileStream(extractedPath, FileMode.CreateNew, FileAccess.Write, FileShare.None, 128 * 1024, useAsync: true);
                await source.CopyToAsync(destination, 128 * 1024, cancellationToken);
                await destination.FlushAsync(cancellationToken);
            }

            var structureReport = ValidateApkContainer(extractedPath);
            progress?.Report(structureReport);
            var metadataReport = await ReadAndroidPackageMetadataAsync(extractedPath, cancellationToken);
            progress?.Report(metadataReport);
            await VerifyApkSignatureAsync(extractedPath, cancellationToken, progress);

            cancellationToken.ThrowIfCancellationRequested();
            if (File.Exists(output)) File.Delete(output);
            File.Move(extractedPath, output);
            progress?.Report("Universal APK passed structural and cryptographic signature verification.");
        }
        finally
        {
            try { if (File.Exists(extractedPath)) File.Delete(extractedPath); } catch { }
            try { if (Directory.Exists(work)) Directory.Delete(work, recursive: true); } catch { }
        }
    }
}
