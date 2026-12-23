using System.IO;
using System.Runtime.InteropServices;
using System.Text.Json;
using System.Text.RegularExpressions;
using Microsoft.Win32.SafeHandles;

namespace TrinityNative.Core;

public sealed record LibraryFile(string FullPath, string Version, long Size, DateTime ModifiedUtc, bool Favorite, string Label)
{
    public string Name => Path.GetFileName(FullPath);
    public bool Video => Name.EndsWith(".mp4", StringComparison.OrdinalIgnoreCase);
    public string Title => Label.Length == 0 ? Name : Label;
    // Favorite is exclusively the writable Native catalog flag. Java's separate
    // star is read-only and must not appear in a new Native label or favorite.
    public bool JavaFavorite { get; init; }
    public bool AnyFavorite => Favorite || JavaFavorite;
    internal string Id => Version + "/" + Name;
}

internal sealed class LibrarySearch(string query)
{
    readonly string[] terms = query.Split((char[]?)null, StringSplitOptions.RemoveEmptyEntries);

    internal bool Matches(LibraryFile file)
    {
        if (terms.Length == 0) return true;
        var date = file.ModifiedUtc.ToLocalTime();
        var isoDate = date.ToString("yyyy-MM-dd", System.Globalization.CultureInfo.InvariantCulture);
        var searchable = $"{file.Label} {file.Name} {(file.Video ? "video" : "image")} v{file.Version} {isoDate} {date:MMM d, yyyy}";
        foreach (var term in terms)
            if (!searchable.Contains(term, StringComparison.OrdinalIgnoreCase)) return false;
        return true;
    }
}

internal sealed record LibrarySnapshot(IReadOnlyList<LibraryFile> Files, int SkippedJavaCatalogs, bool SkippedNativeCatalog);

/// <summary>Reads completed outputs in place. Only the separate, user-local catalog is editable.</summary>
public sealed class MediaLibrary
{
    const string Prefix = "Trinity-v";
    const string JavaCatalog = "library-stars.json";
    const int MaxJavaCatalogBytes = 1 << 20;
    const int MaxJavaStars = 25000;
    const int MaxCatalogBytes = 8 * 1024 * 1024;
    readonly string root, metadata;
    public string OutputFolder { get; }

    public MediaLibrary(string? installRoot = null, string? metadataPath = null)
    {
        var installed = MediaTools.Installed;
        root = Local(installRoot ?? Path.GetDirectoryName(installed)!);
        OutputFolder = Path.Combine(root, Path.GetFileName(installed), "output");
        metadata = Local(metadataPath ?? Path.Combine(
            Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData), "Trinity", "media-library.json"));
        if (!metadata.EndsWith(".json", StringComparison.OrdinalIgnoreCase) ||
            Path.GetFileName(metadata).Equals(JavaCatalog, StringComparison.OrdinalIgnoreCase))
            throw new TrinityException("Choose a separate JSON file for the library.");
    }

    static string Local(string path)
    {
        if (!Path.IsPathFullyQualified(path) || path.StartsWith(@"\\") || path.StartsWith("//") ||
            path.AsSpan(2).Contains(':') || new DriveInfo(Path.GetPathRoot(path)!).DriveType == DriveType.Network)
            throw new TrinityException("Keep the library on a local drive.");
        return Path.GetFullPath(path);
    }

    static void CheckPath(string path)
    {
        if (Path.GetDirectoryName(path) is string parent) CheckPath(parent);
        try
        {
            if ((File.GetAttributes(path) & FileAttributes.ReparsePoint) != 0)
                throw new TrinityException("Use local Trinity folders and files without links.");
        }
        catch (FileNotFoundException) { }
        catch (DirectoryNotFoundException) { }
    }

    public string EnsureOutputFolder()
    {
        CheckPath(OutputFolder);
        if (!Directory.Exists(Path.GetDirectoryName(OutputFolder)))
            throw new TrinityException("Trinity 2.81 is missing. Install the engine or use Save as to choose a folder.");
        Directory.CreateDirectory(OutputFolder);
        CheckPath(OutputFolder);
        return OutputFolder;
    }

    // Hard links are not reparse points. Check the same open handle used for file details.
    [StructLayout(LayoutKind.Sequential, Pack = 4)]
    struct FileInfoWindows
    {
        public uint Attributes;
        public long Created, Accessed, Modified;
        public uint Volume, SizeHigh, SizeLow, Links, IndexHigh, IndexLow;
    }
    [DllImport("kernel32.dll", SetLastError = true)]
    static extern bool GetFileInformationByHandle(SafeFileHandle handle, out FileInfoWindows info);

    internal static void CheckHandle(SafeFileHandle handle)
    {
        if (OperatingSystem.IsWindows() && (!GetFileInformationByHandle(handle, out var info) ||
            info.Links != 1 || ((FileAttributes)info.Attributes & FileAttributes.ReparsePoint) != 0))
            throw new TrinityException("Choose a local file without links.");
    }

    static bool VersionNumber(string value) => Regex.IsMatch(value, @"\A[0-9]+\.[0-9]+\.[0-9]+\z");
    static bool Supported(string name) => Path.GetExtension(name).ToLowerInvariant() is ".png" or ".jpg" or ".jpeg" or ".mp4"
        && !name.Contains(':') && !Protocol.Sensitive(name);
    static bool Unavailable(Exception e) => e is IOException or UnauthorizedAccessException or TrinityException;

    internal string CopyDestination(string source)
    {
        var path = Local(source);
        var name = Path.GetFileName(path);
        if (!Supported(name)) throw new TrinityException("Choose a local PNG, JPEG or MP4 file.");
        CheckPath(path);
        using var input = File.OpenRead(path);
        CheckHandle(input.SafeFileHandle);
        var ext = Path.GetExtension(name).ToLowerInvariant();
        Span<byte> header = stackalloc byte[12];
        if (input.Length < header.Length || input.Length > (ext == ".mp4" ? 16L << 30 : 512L << 20))
            throw new TrinityException("Choose a nonempty image up to 512 MiB or video up to 16 GiB.");
        input.ReadExactly(header);
        bool valid = ext switch {
            ".png" => header.StartsWith(new byte[]{137,80,78,71,13,10,26,10}),
            ".mp4" => header[4..8].SequenceEqual("ftyp"u8),
            _ => header[0] == 255 && header[1] == 216 && header[2] == 255
        };
        if (!valid) throw new TrinityException("Choose a PNG, JPEG or MP4 matching its filename.");
        var directory = EnsureOutputFolder();
        var target = Path.Combine(directory, name);
        if (File.Exists(target) || Directory.Exists(target))
            target = Path.Combine(directory,"Copy-"+Guid.NewGuid().ToString("N")[..10]+ext);
        return target;
    }

    static LibraryFile Inspect(string path, string version)
    {
        using var file = File.OpenHandle(path);
        CheckHandle(file);
        return new(path, version, RandomAccess.GetLength(file), File.GetLastWriteTimeUtc(file), false, "");
    }

    // Java RenderLibrary stores IDs per release, not paths. Match only its exact
    // output names. The catalog cannot direct us to any file outside this scan.
    static HashSet<string> ReadJavaStars(string release, CancellationToken ct)
    {
        var path = Path.Combine(release, JavaCatalog);
        CheckPath(path);
        if (!File.Exists(path)) return [];
        using var file = new FileStream(path, FileMode.Open, FileAccess.Read, FileShare.Read | FileShare.Delete);
        CheckHandle(file.SafeFileHandle);
        if (file.Length is < 2 or > MaxJavaCatalogBytes) throw new JsonException();
        using var doc = JsonDocument.Parse(file, new JsonDocumentOptions { MaxDepth = 3, AllowDuplicateProperties = false });
        var data = doc.RootElement;
        if (data.ValueKind != JsonValueKind.Object ||
            !data.TryGetProperty("version", out var version) || version.ValueKind != JsonValueKind.Number ||
            !version.TryGetInt32(out var value) || value != 1 ||
            !data.TryGetProperty("ids", out var ids) || ids.ValueKind != JsonValueKind.Array ||
            ids.GetArrayLength() > MaxJavaStars) throw new JsonException();
        var stars = new HashSet<string>(StringComparer.Ordinal);
        foreach (var item in ids.EnumerateArray())
        {
            ct.ThrowIfCancellationRequested();
            if (item.ValueKind != JsonValueKind.String || item.GetString() is not { Length: 32 } id ||
                id.AsSpan().ContainsAnyExcept("0123456789abcdef")) throw new JsonException();
            stars.Add(id);
        }
        return stars;
    }

    static bool JavaStarred(string name, HashSet<string> stars)
    {
        const string prefix = "Trinity-";
        return stars.Count > 0 && name.Length == prefix.Length + 32 + "-1.png".Length &&
            name.StartsWith(prefix, StringComparison.Ordinal) &&
            (name.EndsWith("-1.png", StringComparison.Ordinal) || name.EndsWith("-1.mp4", StringComparison.Ordinal)) &&
            stars.Contains(name.Substring(prefix.Length, 32));
    }

    public IReadOnlyList<LibraryFile> Scan(CancellationToken ct = default) => ScanWithStatus(ct).Files;

    internal LibrarySnapshot ScanWithStatus(CancellationToken ct = default)
    {
        ct.ThrowIfCancellationRequested();
        CheckPath(root);
        if (!Directory.Exists(root)) return new([], 0, false);
        int skippedJava = 0;
        bool skippedNative = false;
        Dictionary<string, Note> notes;
        try { notes = ReadNotes(); }
        catch (Exception ex) when (Unavailable(ex) || ex is JsonException) { notes = []; skippedNative = true; }

        var results = new List<LibraryFile>();
        var options = new EnumerationOptions { AttributesToSkip = FileAttributes.ReparsePoint | FileAttributes.Temporary };
        foreach (var dir in Directory.EnumerateDirectories(root, Prefix + "*", options))
        {
            ct.ThrowIfCancellationRequested();
            var version = Path.GetFileName(dir)[Prefix.Length..];
            if (!VersionNumber(version)) continue;
            var folder = Path.Combine(dir, "output");
            try
            {
                CheckPath(folder);
                if (!Directory.Exists(folder)) continue;
                HashSet<string> stars;
                try { stars = ReadJavaStars(dir, ct); }
                // JsonElement.GetString can reject a broken Unicode escape after parsing.
                catch (Exception ex) when (Unavailable(ex) || ex is JsonException or InvalidOperationException)
                {
                    stars = [];
                    skippedJava++;
                }
                foreach (var file in Directory.EnumerateFiles(folder, "*", options))
                {
                    ct.ThrowIfCancellationRequested();
                    if (!Supported(Path.GetFileName(file))) continue;
                    try
                    {
                        var item = Inspect(file, version);
                        if (item.Size == 0) continue;
                        if (JavaStarred(item.Name, stars)) item = item with { JavaFavorite = true };
                        if (notes.TryGetValue(item.Id, out var note) && note != null &&
                            note.Matches(item) && ValidLabel(note.Label))
                            item = item with { Favorite = note.Favorite, Label = note.Label };
                        results.Add(item);
                    }
                    catch (Exception ex) when (Unavailable(ex)) { /* Incomplete, moved or locked output. */ }
                }
            }
            catch (Exception ex) when (Unavailable(ex)) { /* Other releases can still be browsed. */ }
        }
        return new(results.OrderByDescending(item => item.ModifiedUtc).ThenBy(item => item.Id, StringComparer.Ordinal).ToList(),
            skippedJava, skippedNative);
    }

    public void Validate(LibraryFile item)
    {
        if (VersionNumber(item.Version) && Supported(item.Name) && item.Size > 0 &&
            Path.Combine(root, Prefix + item.Version, "output", item.Name).Equals(item.FullPath, StringComparison.OrdinalIgnoreCase))
        {
            try
            {
                CheckPath(item.FullPath);
                var current = Inspect(item.FullPath, item.Version);
                if (current.Size == item.Size && current.ModifiedUtc == item.ModifiedUtc) return;
            }
            catch (Exception ex) when (Unavailable(ex)) { }
        }
        throw new TrinityException("This file changed or is unavailable. Refresh Files and choose it again.");
    }

    sealed record Note(long Size, DateTime ModifiedUtc, bool Favorite, string Label)
    {
        public bool Matches(LibraryFile file) => file.Size == Size && file.ModifiedUtc == ModifiedUtc;
    }
    static bool ValidLabel(string label) => label is { Length: <= 120 } && !label.Any(char.IsControl) && !Protocol.Sensitive(label);

    Dictionary<string, Note> ReadNotes()
    {
        CheckPath(metadata);
        if (!File.Exists(metadata)) return [];
        using var file = new FileStream(metadata, FileMode.Open, FileAccess.Read, FileShare.Read | FileShare.Delete);
        CheckHandle(file.SafeFileHandle);
        if (file.Length > MaxCatalogBytes) throw new TrinityException("The library catalog is too large to open.");
        return JsonSerializer.Deserialize<Dictionary<string, Note>>(file) ?? throw new JsonException();
    }

    public LibraryFile Update(LibraryFile item, bool favorite, string label)
    {
        Validate(item);
        label = label.Trim();
        if (!ValidLabel(label))
            throw new TrinityException("Use a single line of up to 120 characters without private credentials.");
        CheckPath(metadata);
        Directory.CreateDirectory(Path.GetDirectoryName(metadata)!);
        // Serialize updates from multiple studio windows and replace only after a complete write.
        CheckPath(metadata + ".lock");
        using var held = new FileStream(metadata + ".lock", FileMode.OpenOrCreate, FileAccess.ReadWrite, FileShare.None);
        CheckHandle(held.SafeFileHandle);
        Dictionary<string, Note> notes;
        try { notes = ReadNotes(); }
        catch (JsonException) { throw new TrinityException("The library catalog is damaged. Your media files are unchanged."); }
        // A second open window may have changed the label while this one was editing a favorite, or vice versa.
        var current = notes.GetValueOrDefault(item.Id);
        if (current != null && (!current.Matches(item) || !ValidLabel(current.Label))) current = null;
        if (item.Favorite != (current?.Favorite ?? false) || item.Label != (current?.Label ?? ""))
            throw new TrinityException("The label or favorite changed in another window. Refresh Files, then try again.");
        if (favorite || label.Length != 0) notes[item.Id] = new(item.Size, item.ModifiedUtc, favorite, label);
        else notes.Remove(item.Id);

        var temp = metadata + "." + Guid.NewGuid().ToString("N") + ".tmp";
        bool created = false;
        try
        {
            using (var output = new FileStream(temp, FileMode.CreateNew, FileAccess.Write, FileShare.None))
            {
                created = true;
                JsonSerializer.Serialize(output, notes);
                if (output.Length > MaxCatalogBytes) throw new TrinityException("The library catalog is full.");
                output.Flush(true);
            }
            File.Move(temp, metadata, overwrite: true);
            created = false;
        }
        finally { if (created) File.Delete(temp); }
        return item with { Favorite = favorite, Label = label };
    }
}
