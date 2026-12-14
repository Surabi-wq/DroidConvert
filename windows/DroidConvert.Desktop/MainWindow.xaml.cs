using System.Collections.ObjectModel;
using System.IO;
using System.Linq;
using System.Threading;
using System.Threading.Tasks;
using System.IO.Compression;
using System.Windows;
using Microsoft.Win32;

namespace DroidConvert.Desktop;

public partial class MainWindow : Window
{
    private readonly ObservableCollection<QueuedFile> _files = new();
    private CancellationTokenSource? _cancellation;
    private string _lastOutput = Environment.GetFolderPath(Environment.SpecialFolder.MyDocuments);

    public MainWindow()
    {
        InitializeComponent();
        FilesList.ItemsSource = _files;
        UpdateSummary();
    }

    private void AddFiles_Click(object sender, RoutedEventArgs e)
    {
        var picker = new OpenFileDialog { Title = "Select Android package archives", Filter = "Supported packages|*.apk;*.apks;*.apkm;*.xapk;*.zip;*.aab|All files|*.*", Multiselect = true };
        if (picker.ShowDialog() == true) AddPaths(picker.FileNames);
    }

    private void AddPaths(IEnumerable<string> paths)
    {
        var known = _files.Select(x => x.FullPath).ToHashSet(StringComparer.OrdinalIgnoreCase);
        foreach (var path in paths)
        {
            if (!File.Exists(path) || !known.Add(path)) continue;
            var ext = Path.GetExtension(path).ToLowerInvariant();
            if (ext is not (".apk" or ".apks" or ".apkm" or ".xapk" or ".zip" or ".aab"))
            {
                StatusText.Text = "Skipped unsupported file: " + Path.GetFileName(path);
                continue;
            }
            try
            {
                var info = new FileInfo(path);
                var inspection = InspectArchive(path);
                _files.Add(new QueuedFile(path, info.Length, inspection.ExpandedLength, inspection.EntryCount));
            }
            catch (Exception ex) { StatusText.Text = $"Could not read {Path.GetFileName(path)}: {ex.Message}"; }
        }
        UpdateSummary();
    }

    private void Window_DragOver(object sender, DragEventArgs e) =>
        e.Effects = e.Data.GetDataPresent(DataFormats.FileDrop) ? DragDropEffects.Copy : DragDropEffects.None;

    private void Window_Drop(object sender, DragEventArgs e)
    {
        if (e.Data.GetData(DataFormats.FileDrop) is string[] paths) AddPaths(paths);
    }

    private void InspectSelected_Click(object sender, RoutedEventArgs e)
    {
        if (FilesList.SelectedItems.Count != 1 || FilesList.SelectedItem is not QueuedFile selected)
        {
            MessageBox.Show(this, "Select exactly one archive to inspect.", "DroidConvert Inspector", MessageBoxButton.OK, MessageBoxImage.Information);
            return;
        }

        try
        {
            using var archive = ZipFile.OpenRead(selected.FullPath);
            var entries = archive.Entries;
            var names = entries.Select(entry => entry.FullName.Replace('\\', '/')).ToList();
            var dexFiles = names.Where(name => System.Text.RegularExpressions.Regex.IsMatch(name, @"(^|/)classes(\d*)\.dex$", System.Text.RegularExpressions.RegexOptions.IgnoreCase)).OrderBy(name => name).ToList();
            var nativeLibraries = names.Where(name => name.StartsWith("lib/", StringComparison.OrdinalIgnoreCase) && name.EndsWith(".so", StringComparison.OrdinalIgnoreCase)).ToList();
            var abis = nativeLibraries.Select(name => name.Split('/').ElementAtOrDefault(1)).Where(value => !string.IsNullOrWhiteSpace(value)).Distinct(StringComparer.OrdinalIgnoreCase).OrderBy(value => value).ToList();
            var nestedPackages = names.Where(name => name.EndsWith(".apk", StringComparison.OrdinalIgnoreCase)).ToList();
            var certFiles = names.Where(name => name.StartsWith("META-INF/", StringComparison.OrdinalIgnoreCase) &&
                (name.EndsWith(".RSA", StringComparison.OrdinalIgnoreCase) || name.EndsWith(".DSA", StringComparison.OrdinalIgnoreCase) || name.EndsWith(".EC", StringComparison.OrdinalIgnoreCase))).ToList();
            var manifest = names.FirstOrDefault(name => name.Equals("AndroidManifest.xml", StringComparison.OrdinalIgnoreCase));
            var isApk = Path.GetExtension(selected.FullPath).Equals(".apk", StringComparison.OrdinalIgnoreCase);
            var signingBlock = isApk && HasApkSigningBlock(selected.FullPath);
            var lines = new List<string>
            {
                "PACKAGE STRUCTURE REPORT",
                "",
                $"File: {selected.Name}",
                $"Archive type: {Path.GetExtension(selected.FullPath).Trim('.').ToUpperInvariant()}",
                $"Entries: {entries.Count:N0}",
                $"Expanded size: {entries.Sum(entry => entry.Length):N0} bytes",
                $"Android manifest: {(manifest is null ? "Not found" : "Present (binary XML may require Android tooling to decode)")}",
                $"DEX bytecode files: {dexFiles.Count}",
                dexFiles.Count == 0 ? "  None detected" : "  " + string.Join(", ", dexFiles),
                $"Native libraries: {nativeLibraries.Count}",
                $"ABIs: {(abis.Count == 0 ? "None detected" : string.Join(", ", abis))}",
                $"Nested APK files: {nestedPackages.Count}",
                nestedPackages.Count == 0 ? "  None detected" : "  " + string.Join(", ", nestedPackages.Take(20)),
                $"Legacy META-INF certificate files: {certFiles.Count}",
                certFiles.Count == 0 ? "  None detected" : "  " + string.Join(", ", certFiles),
                $"APK Signing Block: {(isApk ? (signingBlock ? "Present (presence only; signature not cryptographically verified)" : "Not detected") : "Not checked for this container format")}",
                "",
                "This report inspects archive structure only. It does not decode AndroidManifest.xml, verify signer identity, validate certificate trust, or prove that the package can run on a device."
            };
            MessageBox.Show(this, string.Join(Environment.NewLine, lines), "DroidConvert · Package Inspector", MessageBoxButton.OK, MessageBoxImage.Information);
        }
        catch (Exception ex)
        {
            MessageBox.Show(this, "Could not inspect this archive: " + ex.Message, "DroidConvert Inspector", MessageBoxButton.OK, MessageBoxImage.Error);
        }
    }

    private static bool HasApkSigningBlock(string apkPath)
    {
        const int maxEocdSearch = 65_557;
        byte[] signature = { 0x50, 0x4b, 0x05, 0x06 };
        byte[] magic = System.Text.Encoding.ASCII.GetBytes("APK Sig Block 42");
        using var stream = new FileStream(apkPath, FileMode.Open, FileAccess.Read, FileShare.Read);
        var length = stream.Length;
        if (length < 22) return false;
        var searchLength = (int)Math.Min(length, maxEocdSearch);
        var tail = new byte[searchLength];
        stream.Position = length - searchLength;
        stream.ReadExactly(tail);
        var eocd = -1;
        for (var i = tail.Length - 22; i >= 0; i--)
        {
            if (tail.AsSpan(i, 4).SequenceEqual(signature)) { eocd = i; break; }
        }
        if (eocd < 0 || eocd + 20 > tail.Length) return false;
        var centralDirectoryOffset = System.Buffers.Binary.BinaryPrimitives.ReadUInt32LittleEndian(tail.AsSpan(eocd + 16, 4));
        if (centralDirectoryOffset < 16 || centralDirectoryOffset > length) return false;
        stream.Position = centralDirectoryOffset - 16;
        Span<byte> foundMagic = stackalloc byte[16];
        return stream.Read(foundMagic) == 16 && foundMagic.SequenceEqual(magic);
    }


    private async void BuildUniversalApk_Click(object sender, RoutedEventArgs e)
    {
        string? bundlePath = null;
        string? apkSetPath = null;
        if (FilesList.SelectedItems.Count == 1 && FilesList.SelectedItem is QueuedFile selectedInput)
        {
            var extension = Path.GetExtension(selectedInput.FullPath);
            if (extension.Equals(".aab", StringComparison.OrdinalIgnoreCase)) bundlePath = selectedInput.FullPath;
            else if (extension.Equals(".apks", StringComparison.OrdinalIgnoreCase)) apkSetPath = selectedInput.FullPath;
            else
            {
                MessageBox.Show(this,
                    "A split APK/APKM/XAPK or installed split set cannot be losslessly reversed into a universal APK. A .apks archive can only provide a universal APK if it already contains universal.apk. Otherwise, select the original publisher/build .aab file.",
                    "Universal APK source required", MessageBoxButton.OK, MessageBoxImage.Information);
                return;
            }
        }
        else
        {
            var bundlePicker = new OpenFileDialog
            {
                Title = "Select the original Android App Bundle",
                Filter = "Android App Bundle (*.aab)|*.aab",
                Multiselect = false
            };
            if (bundlePicker.ShowDialog(this) != true) return;
            bundlePath = bundlePicker.FileName;
        }

        string? bundleToolPath = null;
        if (apkSetPath is null)
        {
            var toolPicker = new OpenFileDialog
            {
                Title = "Select the official bundletool JAR",
                Filter = "Java archive (*.jar)|*.jar",
                Multiselect = false
            };
            if (toolPicker.ShowDialog(this) != true) return;
            bundleToolPath = toolPicker.FileName;

            var signingChoice = MessageBox.Show(this,
                "bundletool will use its default debug signing key because no publisher keystore was supplied. DroidConvert will then verify the APK cryptographic signature with Android SDK Build-Tools apksigner. Set ANDROID_SDK_ROOT or ANDROID_HOME to an installed Android SDK. The resulting APK will NOT be signed with the original Play App Signing key and cannot update the Play-installed app. Continue?",
                "Universal APK · signing notice", MessageBoxButton.OKCancel, MessageBoxImage.Warning);
            if (signingChoice != MessageBoxResult.OK) return;
        }

        var sourceName = apkSetPath ?? bundlePath!;
        var outputPicker = new SaveFileDialog
        {
            Title = "Save universal APK",
            Filter = "Android application package (*.apk)|*.apk",
            FileName = Path.GetFileNameWithoutExtension(sourceName) + "_universal.apk",
            DefaultExt = ".apk",
            AddExtension = true
        };
        if (outputPicker.ShowDialog(this) != true) return;

        _cancellation = new CancellationTokenSource();
        var token = _cancellation.Token;
        CancelButton.Visibility = Visibility.Visible;
        ExtractButton.IsEnabled = false;
        BuildUniversalButton.IsEnabled = false;
        WorkProgress.Visibility = Visibility.Visible;
        WorkProgress.IsIndeterminate = true;
        StatusText.Text = "Preparing universal APK build…";
        var progress = new Progress<string>(message => StatusText.Text = message);
        try
        {
            if (apkSetPath is not null)
            {
                await UniversalApkBuilder.ExtractExistingUniversalFromApkSetAsync(apkSetPath, outputPicker.FileName, token, progress);
                StatusText.Text = "Universal APK extracted: " + Path.GetFileName(outputPicker.FileName);
                MessageBox.Show(this, "The APK set already contained universal.apk. DroidConvert extracted it and checked its APK structure without changing its signature.", "DroidConvert · Universal APK ready", MessageBoxButton.OK, MessageBoxImage.Information);
            }
            else
            {
                await UniversalApkBuilder.BuildFromBundleAsync(bundlePath!, bundleToolPath!, outputPicker.FileName, token, progress);
                StatusText.Text = "Universal APK created: " + Path.GetFileName(outputPicker.FileName);
                MessageBox.Show(this,
                    "A universal APK was generated and structurally validated. It was signed using bundletool's default debug key. It may be installed as a fresh app, but cannot update the original Play-signed installation.",
                    "DroidConvert · Build complete", MessageBoxButton.OK, MessageBoxImage.Information);
            }
        }
        catch (OperationCanceledException)
        {
            StatusText.Text = "Universal APK build cancelled; partial output removed.";
        }
        catch (Exception ex)
        {
            StatusText.Text = "Universal APK build failed.";
            MessageBox.Show(this, ex.Message, "DroidConvert · Universal APK error", MessageBoxButton.OK, MessageBoxImage.Error);
        }
        finally
        {
            _cancellation.Dispose();
            _cancellation = null;
            CancelButton.Visibility = Visibility.Collapsed;
            BuildUniversalButton.IsEnabled = true;
            WorkProgress.Visibility = Visibility.Collapsed;
            WorkProgress.IsIndeterminate = false;
            UpdateSummary();
        }
    }

    private void Remove_Click(object sender, RoutedEventArgs e)
    {
        foreach (QueuedFile item in FilesList.SelectedItems.Cast<QueuedFile>().ToList()) _files.Remove(item);
        UpdateSummary();
    }

    private void Clear_Click(object sender, RoutedEventArgs e) { _files.Clear(); UpdateSummary(); StatusText.Text = "Queue cleared"; }

    private void UpdateSummary()
    {
        QueueSummary.Text = _files.Count == 0 ? "No files added" : $"{_files.Count} file(s) · {_files.Sum(x => x.Length):N0} bytes";
        ExtractButton.IsEnabled = _files.Count > 0 && _cancellation is null;
        BuildUniversalButton.IsEnabled = _cancellation is null;
    }

    private async void Extract_Click(object sender, RoutedEventArgs e)
    {
        if (_files.Count == 0) return;
        var picker = new OpenFolderDialog { Title = "Choose a destination folder", InitialDirectory = Directory.Exists(_lastOutput) ? _lastOutput : Environment.GetFolderPath(Environment.SpecialFolder.MyDocuments), Multiselect = false };
        if (picker.ShowDialog(this) != true) return;
        _lastOutput = picker.FolderName;
        _cancellation = new CancellationTokenSource();
        var token = _cancellation.Token;
        ExtractButton.IsEnabled = false;
        BuildUniversalButton.IsEnabled = false;
        CancelButton.Visibility = Visibility.Visible;
        WorkProgress.Visibility = Visibility.Visible;
        WorkProgress.IsIndeterminate = false;
        WorkProgress.Value = 0;
        var files = _files.ToList();
        long total = files.Sum(x => x.ExpandedLength);
        long done = 0;
        try
        {
            foreach (var file in files)
            {
                token.ThrowIfCancellationRequested();
                var target = Path.Combine(_lastOutput, SafeFolderName(file.Name));
                var suffix = 2;
                while (Directory.Exists(target)) target = Path.Combine(_lastOutput, SafeFolderName(file.Name) + "_" + suffix++);
                var staging = target + ".partial-" + Guid.NewGuid().ToString("N");
                Directory.CreateDirectory(staging);
                var localBase = done;
                var progress = new Progress<(long Current, string Label)>(p =>
                {
                    var current = Math.Min(total, localBase + p.Current);
                    WorkProgress.Value = total == 0 ? 0 : current * 100d / total;
                    StatusText.Text = p.Label;
                });
                long extracted;
                try
                {
                    extracted = await Task.Run(() => ExtractArchive(file.FullPath, staging, token, progress), token);
                    token.ThrowIfCancellationRequested();
                    Directory.Move(staging, target);
                }
                catch
                {
                    try { if (Directory.Exists(staging)) Directory.Delete(staging, true); } catch { }
                    throw;
                }
                done += file.ExpandedLength;
                WorkProgress.Value = total == 0 ? 100 : done * 100d / total;
                StatusText.Text = $"Extracted {file.Name} · {extracted:N0} entries";
            }
            StatusText.Text = $"Completed · {files.Count} archive(s) extracted";
            MessageBox.Show(this, $"Extraction completed. Output folder:\n{_lastOutput}", "DroidConvert", MessageBoxButton.OK, MessageBoxImage.Information);
            System.Diagnostics.Process.Start(new System.Diagnostics.ProcessStartInfo("explorer.exe", _lastOutput) { UseShellExecute = true });
        }
        catch (OperationCanceledException) { StatusText.Text = $"Cancelled. Completed archives were kept; the active partial archive was discarded."; }
        catch (Exception ex) { StatusText.Text = "Extraction failed"; MessageBox.Show(this, ex.Message, "DroidConvert extraction error", MessageBoxButton.OK, MessageBoxImage.Error); }
        finally
        {
            _cancellation.Dispose();
            _cancellation = null;
            CancelButton.Visibility = Visibility.Collapsed;
            WorkProgress.Visibility = Visibility.Collapsed;
            UpdateSummary();
        }
    }

    private static long ExtractArchive(string source, string destination, CancellationToken token, IProgress<(long Current, string Label)> progress)
    {
        using var archive = ZipFile.OpenRead(source);
        var inspection = InspectEntries(archive.Entries);
        long total = inspection.ExpandedLength;
        long written = 0;
        int count = 0;
        var root = Path.GetFullPath(destination) + Path.DirectorySeparatorChar;
        foreach (var entry in archive.Entries)
        {
            token.ThrowIfCancellationRequested();
            var normalized = NormalizeAndValidateEntryPath(entry);
            // InspectEntries has already rejected duplicate paths and file/directory conflicts.
            var output = Path.GetFullPath(Path.Combine(destination, normalized.Replace('/', Path.DirectorySeparatorChar)));
            if (!output.StartsWith(root, StringComparison.OrdinalIgnoreCase)) throw new InvalidDataException("Archive entry escapes destination.");
            if (normalized.EndsWith('/')) { Directory.CreateDirectory(output); continue; }
            Directory.CreateDirectory(Path.GetDirectoryName(output)!);
            using var input = entry.Open();
            using var stream = new FileStream(output, FileMode.CreateNew, FileAccess.Write, FileShare.None, 64 * 1024, FileOptions.SequentialScan);
            var buffer = new byte[64 * 1024];
            int n;
            while ((n = input.Read(buffer, 0, buffer.Length)) > 0)
            {
                token.ThrowIfCancellationRequested();
                stream.Write(buffer, 0, n);
                written += n;
                if (written > total) throw new InvalidDataException("Archive data exceeded its declared expanded size.");
                progress.Report((written, $"Extracting {Path.GetFileName(normalized)} · {written:N0}/{total:N0} bytes"));
                if (written > 16L * 1024 * 1024 * 1024) throw new InvalidDataException("Archive exceeded extraction safety limit.");
            }
            if (new FileInfo(output).Length != entry.Length)
                throw new InvalidDataException("Extracted entry size did not match the archive directory: " + normalized);
            count++;
        }
        if (written != total) throw new InvalidDataException("Extracted byte count did not match the archive's declared expanded size.");
        return count;
    }

    private static (long ExpandedLength, int EntryCount) InspectArchive(string path)
    {
        using var archive = ZipFile.OpenRead(path);
        return InspectEntries(archive.Entries);
    }

    private static (long ExpandedLength, int EntryCount) InspectEntries(IReadOnlyCollection<ZipArchiveEntry> entries)
    {
        const long maxExpandedBytes = 16L * 1024 * 1024 * 1024;
        const int maxEntries = 100_000;
        const long ratioCheckThreshold = 16L * 1024 * 1024;
        const double maxCompressionRatio = 2_000d;
        if (entries.Count == 0) throw new InvalidDataException("Archive is empty.");
        if (entries.Count > maxEntries) throw new InvalidDataException($"Archive contains too many entries (limit: {maxEntries:N0}).");

        long expanded = 0;
        var paths = new Dictionary<string, bool>(StringComparer.OrdinalIgnoreCase);
        foreach (var entry in entries)
        {
            var normalized = NormalizeAndValidateEntryPath(entry);
            var isDirectory = normalized.EndsWith('/');
            var path = isDirectory ? normalized[..^1] : normalized;
            var segments = path.Split('/');
            var current = "";
            for (var i = 0; i < segments.Length; i++)
            {
                current = current.Length == 0 ? segments[i] : current + "/" + segments[i];
                var isFinal = i == segments.Length - 1;
                if (paths.TryGetValue(current, out var existingIsDirectory))
                {
                    if (!existingIsDirectory || (isFinal && !isDirectory))
                        throw new InvalidDataException("Archive contains duplicate or conflicting paths: " + current);
                }
                else
                {
                    paths[current] = isFinal ? isDirectory : true;
                }
            }

            try { expanded = checked(expanded + entry.Length); }
            catch (OverflowException) { throw new InvalidDataException("Archive expanded size is invalid or too large."); }
            if (expanded > maxExpandedBytes)
                throw new InvalidDataException("Archive expands beyond the 16 GiB safety limit.");
            if (entry.Length >= ratioCheckThreshold)
            {
                var ratio = entry.Length / (double)Math.Max(1, entry.CompressedLength);
                if (ratio > maxCompressionRatio)
                    throw new InvalidDataException($"Suspicious compression ratio in entry: {entry.FullName}");
            }
        }
        return (expanded, entries.Count);
    }

    private static string NormalizeAndValidateEntryPath(ZipArchiveEntry entry)
    {
        var normalized = entry.FullName.Replace('\\', '/');
        if (string.IsNullOrWhiteSpace(normalized) || normalized.StartsWith('/') ||
            Path.IsPathRooted(normalized) || normalized.Contains(':'))
            throw new InvalidDataException("Unsafe archive path detected: " + entry.FullName);

        var isDirectory = normalized.EndsWith('/');
        var path = isDirectory ? normalized[..^1] : normalized;
        if (path.Length == 0 || path.Split('/').Any(part => part.Length == 0 || part is "." or ".."))
            throw new InvalidDataException("Unsafe archive path detected: " + entry.FullName);
        if (path.Length > 240) throw new InvalidDataException("Archive path exceeds the 240-character safety limit.");
        foreach (var segment in path.Split('/'))
        {
            if (segment.Length > 255 || segment.EndsWith(' ') || segment.EndsWith('.'))
                throw new InvalidDataException("Archive contains a Windows-incompatible path: " + entry.FullName);
            if (segment.Any(ch => ch < 32 || "<>:\"|?*".Contains(ch)))
                throw new InvalidDataException("Archive contains an invalid Windows filename: " + entry.FullName);
            var stem = segment.Split('.')[0];
            if (stem.Equals("CON", StringComparison.OrdinalIgnoreCase) ||
                stem.Equals("PRN", StringComparison.OrdinalIgnoreCase) ||
                stem.Equals("AUX", StringComparison.OrdinalIgnoreCase) ||
                stem.Equals("NUL", StringComparison.OrdinalIgnoreCase) ||
                System.Text.RegularExpressions.Regex.IsMatch(stem, @"^(COM|LPT)[1-9]$", System.Text.RegularExpressions.RegexOptions.IgnoreCase))
                throw new InvalidDataException("Archive contains a reserved Windows device name: " + entry.FullName);
        }

        var unixMode = (entry.ExternalAttributes >> 16) & 0xF000;
        var windowsAttributes = entry.ExternalAttributes & 0xFFFF;
        if (unixMode == 0xA000 || (windowsAttributes & (int)FileAttributes.ReparsePoint) != 0)
            throw new InvalidDataException("Symbolic links and reparse points are not supported: " + entry.FullName);
        return normalized;
    }

    private void Cancel_Click(object sender, RoutedEventArgs e) => _cancellation?.Cancel();

    private static string SafeFolderName(string name)
    {
        foreach (var c in Path.GetInvalidFileNameChars()) name = name.Replace(c, '_');
        return string.IsNullOrWhiteSpace(name) ? "Extracted" : name;
    }

    private sealed class QueuedFile
    {
        public string FullPath { get; }
        public string Name => Path.GetFileName(FullPath);
        public long Length { get; }
        public long ExpandedLength { get; }
        public int EntryCount { get; }
        public string SizeText => Length < 1024 * 1024 ? $"{Length / 1024d:N1} KB" : $"{Length / (1024d * 1024):N1} MB";
        public string Details => Path.GetExtension(FullPath).Trim('.').ToUpperInvariant() + $" archive · {EntryCount:N0} entries · {ExpandedLength:N0} expanded bytes";
        public QueuedFile(string path, long length, long expandedLength, int entryCount) { FullPath = path; Length = length; ExpandedLength = expandedLength; EntryCount = entryCount; }
    }
}