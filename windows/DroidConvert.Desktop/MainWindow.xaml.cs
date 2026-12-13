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
        var picker = new OpenFileDialog { Title = "Select Android package archives", Filter = "Supported archives|*.apk;*.apks;*.apkm;*.xapk;*.zip|All files|*.*", Multiselect = true };
        if (picker.ShowDialog() == true) AddPaths(picker.FileNames);
    }

    private void AddPaths(IEnumerable<string> paths)
    {
        var known = _files.Select(x => x.FullPath).ToHashSet(StringComparer.OrdinalIgnoreCase);
        foreach (var path in paths)
        {
            if (!File.Exists(path) || !known.Add(path)) continue;
            var ext = Path.GetExtension(path).ToLowerInvariant();
            if (ext is not (".apk" or ".apks" or ".apkm" or ".xapk" or ".zip"))
            {
                StatusText.Text = "Skipped unsupported file: " + Path.GetFileName(path);
                continue;
            }
            try
            {
                var info = new FileInfo(path);
                using var archive = ZipFile.OpenRead(path);
                var expandedLength = archive.Entries.Sum(entry => entry.Length);
                if (expandedLength > 16L * 1024 * 1024 * 1024) throw new InvalidDataException("Archive expands beyond the 16 GiB safety limit.");
                _files.Add(new QueuedFile(path, info.Length, expandedLength));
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
        catch (OperationCanceledException) { StatusText.Text = "Extraction cancelled. Incomplete output folders may remain."; }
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
        var seen = new HashSet<string>(StringComparer.OrdinalIgnoreCase);
        long total = archive.Entries.Sum(e => e.Length);
        if (total > 16L * 1024 * 1024 * 1024) throw new InvalidDataException("Archive expands beyond the 16 GiB safety limit.");
        long written = 0;
        int count = 0;
        var root = Path.GetFullPath(destination) + Path.DirectorySeparatorChar;
        foreach (var entry in archive.Entries)
        {
            token.ThrowIfCancellationRequested();
            var normalized = entry.FullName.Replace('\\', '/');
            if (string.IsNullOrWhiteSpace(normalized) || normalized.StartsWith('/') || Path.IsPathRooted(normalized) ||
                normalized.Split('/').Any(part => part is "." or "..") || normalized.Contains(':'))
                throw new InvalidDataException("Unsafe archive path detected: " + entry.FullName);
            if (!seen.Add(normalized)) throw new InvalidDataException("Duplicate archive entry: " + normalized);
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
                progress.Report((written, $"Extracting {Path.GetFileName(normalized)} · {written:N0}/{total:N0} bytes"));
                if (written > 16L * 1024 * 1024 * 1024) throw new InvalidDataException("Archive exceeded extraction safety limit.");
            }
            count++;
        }
        return count;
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
        public string SizeText => Length < 1024 * 1024 ? $"{Length / 1024d:N1} KB" : $"{Length / (1024d * 1024):N1} MB";
        public string Details => Path.GetExtension(FullPath).Trim('.').ToUpperInvariant() + " archive";
        public QueuedFile(string path, long length, long expandedLength) { FullPath = path; Length = length; ExpandedLength = expandedLength; }
    }
}