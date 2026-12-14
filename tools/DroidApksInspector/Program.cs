using System.IO.Compression;
using System.Security.Cryptography;
using System.Text.Json;

const long MaxArchiveExpandedBytes = 8L * 1024 * 1024 * 1024;
const long MaxSingleEntryBytes = 3L * 1024 * 1024 * 1024;
const int MaxEntries = 100_000;

if (args.Length == 0 || args[0] is "--help" or "-h")
{
    Console.WriteLine("Droid APKS Inspector 1.0");
    Console.WriteLine("Inspect Android .apks/.apkm/.xapk/.zip containers without modifying APK payloads.");
    Console.WriteLine("Usage: DroidApksInspector inspect <archive> [--json <report.json>] [--extract <directory>]");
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
try
{
    if (!File.Exists(archivePath)) throw new FileNotFoundException("Input archive not found.", archivePath);
    var report = Inspect(archivePath);
    Console.WriteLine($"Format: {report.Format}");
    Console.WriteLine($"Container: {report.ContainerName}");
    Console.WriteLine($"Entries: {report.EntryCount}; APK components: {report.ApkComponents.Count}");
    Console.WriteLine($"Expanded bytes: {report.ExpandedBytes:N0}");
    Console.WriteLine($"toc.pb: {(report.HasBundletoolToc ? "present (bundletool metadata detected)" : "not present")}");
    Console.WriteLine($"DroidConvert manifest: {(report.HasDroidConvertManifest ? "present" : "not present")}");
    foreach (var apk in report.ApkComponents)
        Console.WriteLine($"  {apk.Role,-10} {apk.Path} | {apk.Size:N0} bytes | SHA-256 {apk.Sha256} | manifest {(apk.HasAndroidManifest ? "OK" : "MISSING")}");
    foreach (var warning in report.Warnings) Console.WriteLine("WARNING: " + warning);
    Console.WriteLine("Install readiness: " + report.Readiness);
    if (jsonPath is not null)
    {
        var target = Path.GetFullPath(jsonPath);
        Directory.CreateDirectory(Path.GetDirectoryName(target)!);
        await File.WriteAllTextAsync(target, JsonSerializer.Serialize(report, new JsonSerializerOptions { WriteIndented = true }));
        Console.WriteLine("JSON report: " + target);
    }
    if (extractPath is not null) ExtractApks(archivePath, Path.GetFullPath(extractPath), report);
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
    bool toc = false, dcManifest = false;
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
        if (!name.EndsWith(".apk", StringComparison.OrdinalIgnoreCase)) continue;
        if (entry.Length == 0) { warnings.Add("Empty APK entry: " + name); continue; }
        string hash;
        using (var stream = entry.Open())
        using (var sha = SHA256.Create()) hash = Convert.ToHexString(sha.ComputeHash(stream)).ToLowerInvariant();
        bool hasManifest;
        using (var apkStream = entry.Open())
        using (var apkZip = new ZipArchive(apkStream, ZipArchiveMode.Read, leaveOpen: false))
            hasManifest = apkZip.GetEntry("AndroidManifest.xml") is not null;
        apks.Add(new ApkComponent(name, entry.Length, hash, Classify(name), hasManifest));
    }
    var format = toc ? "Google bundletool APKS (toc.pb)" :
        dcManifest ? "DroidConvert APKS archive" :
        apks.Count > 0 ? "Generic APK container (ZIP/APKS-like)" : "Unknown ZIP container";
    if (!toc && !dcManifest && apks.Count > 0)
        warnings.Add("No toc.pb or DroidConvert manifest. Split targeting/variant metadata cannot be established from this archive alone.");
    if (toc)
        warnings.Add("toc.pb is present. This inspector inventories components but does not resolve device targeting or claim that every APK in every variant can be installed together.");
    if (!apks.Any(x => x.Role == "base")) warnings.Add("No clearly named base APK was detected.");
    var readiness = apks.Count == 0 ? "NOT READY — no APK payloads detected" :
        apks.Any(x => !x.HasAndroidManifest) ? "INVALID — one or more APK payloads lack AndroidManifest.xml" :
        toc ? "INSPECTED — bundletool variant/device selection still required before installation" :
        dcManifest ? "INSPECTED — DroidConvert manifest must also pass its integrity verifier" :
        "INSPECTED ONLY — package identity, split relationships and device compatibility are not proven";
    return new InspectionReport(Path.GetFileName(path), format, archive.Entries.Count, expanded, toc, dcManifest, apks, warnings, readiness);
}

static string Classify(string path)
{
    var file = Path.GetFileName(path);
    if (file.Equals("base.apk", StringComparison.OrdinalIgnoreCase)) return "base";
    if (path.Contains("/splits/", StringComparison.OrdinalIgnoreCase) || file.StartsWith("split_", StringComparison.OrdinalIgnoreCase)) return "split";
    if (path.Contains("standalone", StringComparison.OrdinalIgnoreCase)) return "standalone";
    if (path.Contains("universal", StringComparison.OrdinalIgnoreCase)) return "universal";
    return "APK payload";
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

sealed record ApkComponent(string Path, long Size, string Sha256, string Role, bool HasAndroidManifest);
sealed record InspectionReport(string ContainerName, string Format, int EntryCount, long ExpandedBytes,
    bool HasBundletoolToc, bool HasDroidConvertManifest, List<ApkComponent> ApkComponents,
    List<string> Warnings, string Readiness);
