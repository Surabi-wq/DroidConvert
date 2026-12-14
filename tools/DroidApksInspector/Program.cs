using System.IO.Compression;
using System.Security.Cryptography;
using System.Text.Json;

const long MaxArchiveExpandedBytes = 8L * 1024 * 1024 * 1024;
const long MaxSingleEntryBytes = 3L * 1024 * 1024 * 1024;
const int MaxEntries = 100_000;

if (args.Length == 0 || args[0] is "--help" or "-h")
{
    Console.WriteLine("Droid APKS Inspector 1.1");
    Console.WriteLine("Inspect APKS containers and safely extract an existing universal.apk.");
    Console.WriteLine("Usage: DroidApksInspector inspect <archive> [--json <report.json>] [--extract <directory>] [--extract-universal <output.apk>]");
    return;
}
if (args[0] != "inspect" || args.Length < 2)
{
    Console.Error.WriteLine("Invalid command. Use --help.");
    Environment.ExitCode = 2;
    return;
}

var archivePath = Path.GetFullPath(args[1]);
string? jsonPath = Option(args, "--json");
string? extractPath = Option(args, "--extract");
string? universalOutput = Option(args, "--extract-universal");
try
{
    if (!File.Exists(archivePath)) throw new FileNotFoundException("Input archive not found.", archivePath);
    var report = Inspect(archivePath);
    Console.WriteLine($"Format: {report.Format}");
    Console.WriteLine($"Container: {report.ContainerName}");
    Console.WriteLine($"Entries: {report.EntryCount}; APK components: {report.ApkComponents.Count}");
    Console.WriteLine($"Expanded bytes: {report.ExpandedBytes:N0}");
    Console.WriteLine($"toc.pb: {(report.HasBundletoolToc ? "present" : "not present")}");
    Console.WriteLine($"Existing universal.apk: {(report.HasUniversalApk ? "available for standalone extraction" : "not present")}");
    foreach (var apk in report.ApkComponents)
        Console.WriteLine($"  {apk.Role,-10} {apk.Path} | {apk.Size:N0} bytes | SHA-256 {apk.Sha256} | manifest {(apk.HasAndroidManifest ? "OK" : "MISSING")}");
    foreach (var warning in report.Warnings) Console.WriteLine("WARNING: " + warning);
    Console.WriteLine("Standalone APK result: " + report.StandaloneResult);
    Console.WriteLine("Install readiness: " + report.Readiness);
    if (jsonPath is not null)
    {
        var target = Path.GetFullPath(jsonPath);
        Directory.CreateDirectory(Path.GetDirectoryName(target)!);
        await File.WriteAllTextAsync(target, JsonSerializer.Serialize(report, new JsonSerializerOptions { WriteIndented = true }));
        Console.WriteLine("JSON report: " + target);
    }
    if (extractPath is not null) ExtractApks(archivePath, Path.GetFullPath(extractPath), report);
    if (universalOutput is not null) ExtractUniversalApk(archivePath, Path.GetFullPath(universalOutput));
    if (report.ApkComponents.Count == 0 || report.ApkComponents.Any(x => !x.HasAndroidManifest))
        Environment.ExitCode = 1;
}
catch (Exception ex)
{
    Console.Error.WriteLine("Inspection failed: " + ex.Message);
    Environment.ExitCode = 1;
}

static string? Option(string[] args, string key)
{
    var index = Array.IndexOf(args, key);
    return index >= 0 && index + 1 < args.Length ? args[index + 1] : null;
}

static InspectionReport Inspect(string path)
{
    using var archive = ZipFile.OpenRead(path);
    if (archive.Entries.Count > MaxEntries) throw new InvalidDataException("Archive entry count exceeds safety limit.");
    var names = new HashSet<string>(StringComparer.Ordinal);
    var apks = new List<ApkComponent>();
    var warnings = new List<string>();
    long expanded = 0;
    bool toc = false, dcManifest = false, universal = false;
    foreach (var entry in archive.Entries)
    {
        var name = entry.FullName;
        if (!names.Add(name)) throw new InvalidDataException("Duplicate ZIP entry: " + name);
        if (name.StartsWith("/", StringComparison.Ordinal) || name.Contains('\\') ||
            name.Split('/').Any(part => part == "..") || name.Contains(':'))
            throw new InvalidDataException("Unsafe archive path: " + name);
        if (entry.Length < 0 || entry.Length > MaxSingleEntryBytes)
            throw new InvalidDataException("Entry exceeds size safety limit: " + name);
        expanded = checked(expanded + entry.Length);
        if (expanded > MaxArchiveExpandedBytes) throw new InvalidDataException("Expanded archive exceeds 8 GiB safety limit.");
        if (name == "toc.pb") toc = true;
        if (name == "droidconvert-manifest.json") dcManifest = true;
        if (name.Equals("universal.apk", StringComparison.OrdinalIgnoreCase)) universal = true;
        if (!name.EndsWith(".apk", StringComparison.OrdinalIgnoreCase)) continue;
        if (entry.Length == 0) { warnings.Add("Empty APK entry: " + name); continue; }
        string hash;
        using (var stream = entry.Open())
        using (var sha = SHA256.Create()) hash = Convert.ToHexString(sha.ComputeHash(stream)).ToLowerInvariant();
        var (hasManifest, hasDex) = InspectApkEntry(entry);
        apks.Add(new ApkComponent(name, entry.Length, hash, Classify(name), hasManifest, hasDex));
    }
    var format = toc ? "Google bundletool APKS (toc.pb)" :
        dcManifest ? "DroidConvert APKS archive" :
        apks.Count > 0 ? "Generic APK container (ZIP/APKS-like)" : "Unknown ZIP container";
    if (!toc && !dcManifest && apks.Count > 0)
        warnings.Add("No toc.pb or DroidConvert manifest. Split targeting/variant metadata cannot be established from this archive alone.");
    if (toc)
        warnings.Add("A bundletool APKS may contain alternative variants. Do not install every APK entry together.");
    if (!apks.Any(x => x.Role == "base")) warnings.Add("No clearly named base APK was detected.");
    var universalComponent = apks.FirstOrDefault(x => x.Path.Equals("universal.apk", StringComparison.OrdinalIgnoreCase));
    var standalone = universalComponent is null ? "NO — no root universal.apk; split components cannot be merged into a universal APK" :
        !universalComponent.HasAndroidManifest || !universalComponent.HasDex ? "NO — universal.apk failed structural validation" :
        "YES — an existing universal.apk is present; it can be extracted without changing its bytes or signature";
    var readiness = apks.Count == 0 ? "NOT READY — no APK payloads detected" :
        apks.Any(x => !x.HasAndroidManifest) ? "INVALID — one or more APK payloads lack AndroidManifest.xml" :
        toc ? "INSPECTED — device-specific variant selection is still required for split installation" :
        dcManifest ? "INSPECTED — DroidConvert manifest must also pass its integrity verifier" :
        "INSPECTED ONLY — package identity, split relationships and device compatibility are not proven";
    return new InspectionReport(Path.GetFileName(path), format, archive.Entries.Count, expanded, toc, dcManifest, universal, apks, warnings, standalone, readiness);
}

static (bool HasManifest, bool HasDex) InspectApkEntry(ZipArchiveEntry entry)
{
    // ZIP entry streams are not seekable; copy each APK to a temporary file before opening it as a ZIP.
    var temporary = Path.Combine(Path.GetTempPath(), "DroidApksInspector-" + Guid.NewGuid().ToString("N") + ".apk");
    try
    {
        using (var source = entry.Open())
        using (var target = new FileStream(temporary, FileMode.CreateNew, FileAccess.Write, FileShare.None))
            source.CopyTo(target);
        using var apk = ZipFile.OpenRead(temporary);
        var hasManifest = apk.GetEntry("AndroidManifest.xml") is not null;
        var hasDex = apk.Entries.Any(x => System.Text.RegularExpressions.Regex.IsMatch(
            x.FullName, @"(^|/)classes(\d*)\.dex$", System.Text.RegularExpressions.RegexOptions.IgnoreCase));
        return (hasManifest, hasDex);
    }
    finally { if (File.Exists(temporary)) File.Delete(temporary); }
}

static string Classify(string path)
{
    var file = Path.GetFileName(path);
    if (file.Equals("base.apk", StringComparison.OrdinalIgnoreCase)) return "base";
    if (path.Contains("/splits/", StringComparison.OrdinalIgnoreCase) || file.StartsWith("split_", StringComparison.OrdinalIgnoreCase)) return "split";
    if (file.Equals("universal.apk", StringComparison.OrdinalIgnoreCase)) return "universal";
    if (path.Contains("standalone", StringComparison.OrdinalIgnoreCase)) return "standalone";
    return "APK payload";
}

static void ExtractUniversalApk(string archivePath, string outputPath)
{
    using var archive = ZipFile.OpenRead(archivePath);
    var entry = archive.GetEntry("universal.apk")
        ?? throw new InvalidDataException("This archive has no root universal.apk. A split APK set cannot be converted into a universal APK by merging its parts. Obtain the original AAB or a universal APK from the publisher.");
    var directory = Path.GetDirectoryName(outputPath)!;
    Directory.CreateDirectory(directory);
    var temporary = outputPath + ".partial-" + Guid.NewGuid().ToString("N");
    try
    {
        using (var source = entry.Open())
        using (var target = new FileStream(temporary, FileMode.CreateNew, FileAccess.Write, FileShare.None))
            source.CopyTo(target);
        using (var apk = ZipFile.OpenRead(temporary))
        {
            if (apk.GetEntry("AndroidManifest.xml") is null ||
                !apk.Entries.Any(x => System.Text.RegularExpressions.Regex.IsMatch(x.FullName,
                    @"(^|/)classes(\d*)\.dex$", System.Text.RegularExpressions.RegexOptions.IgnoreCase)))
                throw new InvalidDataException("universal.apk is missing AndroidManifest.xml or DEX bytecode.");
        }
        if (File.Exists(outputPath)) File.Delete(outputPath);
        File.Move(temporary, outputPath);
        Console.WriteLine("Extracted existing universal APK without modifying its contents: " + outputPath);
        Console.WriteLine("SHA-256: " + Convert.ToHexString(SHA256.HashData(File.ReadAllBytes(outputPath))).ToLowerInvariant());
    }
    finally { if (File.Exists(temporary)) File.Delete(temporary); }
}

static void ExtractApks(string archivePath, string destination, InspectionReport report)
{
    if (Directory.Exists(destination) && Directory.EnumerateFileSystemEntries(destination).Any())
        throw new IOException("Extraction destination must be new or empty.");
    Directory.CreateDirectory(destination);
    using var archive = ZipFile.OpenRead(archivePath);
    foreach (var component in report.ApkComponents)
    {
        var entry = archive.GetEntry(component.Path) ?? throw new InvalidDataException("APK disappeared during extraction.");
        var output = Path.GetFullPath(Path.Combine(destination, component.Path.Replace('/', Path.DirectorySeparatorChar)));
        if (!output.StartsWith(destination + Path.DirectorySeparatorChar, StringComparison.OrdinalIgnoreCase))
            throw new InvalidDataException("Extraction path escaped destination.");
        Directory.CreateDirectory(Path.GetDirectoryName(output)!);
        using var input = entry.Open();
        using var target = File.Create(output);
        using var hash = IncrementalHash.CreateHash(HashAlgorithmName.SHA256);
        var buffer = new byte[64 * 1024];
        int read;
        while ((read = input.Read(buffer, 0, buffer.Length)) > 0)
        {
            target.Write(buffer, 0, read);
            hash.AppendData(buffer, 0, read);
        }
        if (!Convert.ToHexString(hash.GetHashAndReset()).Equals(component.Sha256, StringComparison.OrdinalIgnoreCase))
            throw new InvalidDataException("Extracted APK hash mismatch: " + component.Path);
    }
    Console.WriteLine("Verified APK components extracted to: " + destination);
}

sealed record ApkComponent(string Path, long Size, string Sha256, string Role, bool HasAndroidManifest, bool HasDex);
sealed record InspectionReport(string ContainerName, string Format, int EntryCount, long ExpandedBytes,
    bool HasBundletoolToc, bool HasDroidConvertManifest, bool HasUniversalApk, List<ApkComponent> ApkComponents,
    List<string> Warnings, string StandaloneResult, string Readiness);
