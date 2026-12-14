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
                    ?? throw new InvalidDataException("This .apks archive does not contain universal.apk. It contains split/device-targeted components only; obtain the original .aab and use bundletool to build a universal APK.");
                cancellationToken.ThrowIfCancellationRequested();
                await using var source = entry.Open();
                await using var destination = new FileStream(temporary, FileMode.CreateNew, FileAccess.Write, FileShare.None, 128 * 1024, useAsync: true);
                await source.CopyToAsync(destination, 128 * 1024, cancellationToken);
                await destination.FlushAsync(cancellationToken);
            }

            ValidateUniversalApk(temporary);
            cancellationToken.ThrowIfCancellationRequested();
            if (File.Exists(output)) File.Delete(output);
            File.Move(temporary, output);
            progress?.Report("Existing universal.apk extracted and structurally validated.");
        }
        finally
        {
            try { if (File.Exists(temporary)) File.Delete(temporary); } catch { }
        }
    }

    private static void ValidateUniversalApk(string apkPath)
    {
        using var apk = ZipFile.OpenRead(apkPath);
        if (apk.GetEntry("AndroidManifest.xml") is null)
            throw new InvalidDataException("Generated file is not a valid APK container: AndroidManifest.xml is missing.");
        if (!apk.Entries.Any(entry => entry.FullName.EndsWith(".dex", StringComparison.OrdinalIgnoreCase)))
            throw new InvalidDataException("Generated APK contains no DEX bytecode; refusing to publish an incomplete output.");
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
            progress?.Report("Running bundletool to generate universal APK set…");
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

            progress?.Report("Extracting and validating universal.apk…");
            using (var archive = ZipFile.OpenRead(apksPath))
            {
                var entry = archive.GetEntry("universal.apk")
                    ?? throw new InvalidDataException("bundletool did not produce universal.apk. The bundle may contain unsupported module configuration.");
                await using var source = entry.Open();
                await using var destination = new FileStream(extractedPath, FileMode.CreateNew, FileAccess.Write, FileShare.None, 128 * 1024, useAsync: true);
                await source.CopyToAsync(destination, 128 * 1024, cancellationToken);
                await destination.FlushAsync(cancellationToken);
            }

            ValidateUniversalApk(extractedPath);

            cancellationToken.ThrowIfCancellationRequested();
            if (File.Exists(output)) File.Delete(output);
            File.Move(extractedPath, output);
            progress?.Report("Universal APK created and structurally validated. Review its signing identity before installation.");
        }
        finally
        {
            try { if (File.Exists(extractedPath)) File.Delete(extractedPath); } catch { }
            try { if (Directory.Exists(work)) Directory.Delete(work, recursive: true); } catch { }
        }
    }
}
