using System.IO;
using System.Runtime.InteropServices;
using System.Security.Cryptography;
using System.Text.Json;
using System.Text.Json.Serialization;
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
    internal string Identity { get; init; } = "";
}

internal sealed class LibrarySearch(string query,
    System.Runtime.CompilerServices.ConditionalWeakTable<LibraryFile, string>? index = null)
{
    readonly string[] terms = query.Split((char[]?)null, StringSplitOptions.RemoveEmptyEntries);

    static string Describe(LibraryFile file)
    {
        var date = file.ModifiedUtc.ToLocalTime();
        var isoDate = date.ToString("yyyy-MM-dd", System.Globalization.CultureInfo.InvariantCulture);
        return $"{file.Label} {file.Name} {(file.Video ? "video" : "image")} v{file.Version} {isoDate} {date:MMM d, yyyy}";
    }

    internal bool Matches(LibraryFile file)
    {
        if (terms.Length == 0) return true;
        var searchable = index?.GetValue(file, Describe) ?? Describe(file);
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

    // FILE_ID_INFO is the volume serial number followed by 16 opaque bytes.
    // ReFS uses all 128 bits, so the legacy file index alone is insufficient.
    [StructLayout(LayoutKind.Sequential)]
    struct FileIdentifier
    {
        public ulong Volume, Low, High;
    }
    [DllImport("kernel32.dll", SetLastError = true)]
    static extern bool GetFileInformationByHandleEx(SafeFileHandle handle, int kind, out FileIdentifier id, int size);

    internal static void CheckHandle(SafeFileHandle handle) => CheckedInfo(handle);

    static FileInfoWindows CheckedInfo(SafeFileHandle handle)
    {
        if (!OperatingSystem.IsWindows()) return default;
        if (!GetFileInformationByHandle(handle, out var info) ||
            info.Links != 1 || ((FileAttributes)info.Attributes & FileAttributes.ReparsePoint) != 0)
            throw new TrinityException("Choose a local file without links.");
        return info;
    }

    internal static string CheckedIdentity(SafeFileHandle handle)
    {
        var basic = CheckedInfo(handle);
        if (!OperatingSystem.IsWindows()) return "";
        const int FileIdInfo = 18;
        bool extended = GetFileInformationByHandleEx(handle, FileIdInfo, out var id, Marshal.SizeOf<FileIdentifier>());
        // Don't silently switch identity formats on a transient error. Use the
        // older call only for unsupported requests or a missing extended ID.
        if (!extended && Marshal.GetLastWin32Error() is not (1 or 50 or 87 or 120)) return "";
        if (!extended || (id.Low | id.High) == 0)
        {
            // Some local file systems provide only the earlier 64-bit file index.
            id = new() { Volume = basic.Volume, Low = ((ulong)basic.IndexHigh << 32) | basic.IndexLow };
            if (id.Low == 0) return "";
        }
        // Hash only the fixed-size identifier. Never store a path or raw disk ID.
        var bytes = MemoryMarshal.AsBytes(MemoryMarshal.CreateReadOnlySpan(ref id, 1));
        return Convert.ToHexString(SHA256.HashData(bytes));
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
        var identity = CheckedIdentity(file);
        return new(path, version, RandomAccess.GetLength(file), File.GetLastWriteTimeUtc(file), false, "") { Identity = identity };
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
                        if (notes.Count != 0 && notes.TryGetValue(NoteKey(notes, item), out var note) && note.Matches(item))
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
        using var source = OpenValidated(item);
    }

    static bool Busy(IOException error) => (error.HResult & 0xffff) is 32 or 33;

    SafeFileHandle OpenValidated(LibraryFile item)
    {
        if (ValidNoteId(item.Id) && item.Size > 0 && item.ModifiedUtc.Kind == DateTimeKind.Utc &&
            Path.Combine(root, Prefix + item.Version, "output", item.Name).Equals(item.FullPath, StringComparison.OrdinalIgnoreCase))
        {
            SafeFileHandle? source = null;
            try
            {
                CheckPath(item.FullPath);
                source = File.OpenHandle(item.FullPath, FileMode.Open, FileAccess.Read, FileShare.Read);
                if (CheckedIdentity(source) == item.Identity &&
                    RandomAccess.GetLength(source) == item.Size && File.GetLastWriteTimeUtc(source) == item.ModifiedUtc)
                {
                    var verified = source;
                    source = null; // The caller owns the same checked handle until the operation finishes.
                    return verified;
                }
            }
            catch (IOException ex) when (Busy(ex))
            {
                throw new TrinityException("Another program is using this file. Close it there, then refresh Files.");
            }
            catch (UnauthorizedAccessException)
            {
                throw new TrinityException("Trinity cannot read this file. Check its permissions, then refresh Files.");
            }
            catch (Exception ex) when (Unavailable(ex)) { }
            finally { source?.Dispose(); }
        }
        throw new TrinityException("This file changed or is unavailable. Refresh Files and choose it again.");
    }

    static bool ValidIdentity(string? value) => value is { Length: 64 } &&
        !value.AsSpan().ContainsAnyExcept("0123456789ABCDEF");

    sealed record Note(long Size, DateTime ModifiedUtc, bool Favorite, string Label)
    {
        // A v2 row omits Identity. Only an explicit edit binds it to a file.
        [JsonIgnore(Condition = JsonIgnoreCondition.WhenWritingNull)]
        public string? Identity
        {
            get;
            init => field = ValidIdentity(value) ? value : throw new JsonException();
        }
        public bool BelongsTo(LibraryFile file) => Identity == null ? SameStamp(file) : Identity == file.Identity;
        public bool Matches(LibraryFile file) => SameStamp(file) && (Identity == null || Identity == file.Identity);
        bool SameStamp(LibraryFile file) => file.Size == Size && file.ModifiedUtc == ModifiedUtc;
    }

    static string NoteKey(Dictionary<string, Note> notes, LibraryFile item)
    {
        // A cleared primary must not hide or duplicate another installation's
        // existing note. The separator cannot occur in a Windows filename.
        string key = item.Id;
        string other = key + "|" + item.Identity;
        if (notes.ContainsKey(other)) return other;
        return notes.TryGetValue(key, out var primary) && !primary.BelongsTo(item) ? other : key;
    }
    static bool ValidLabel(string label)
    {
        if (label is not { Length: <= 120 } || Protocol.Sensitive(label)) return false;
        for (int i = 0; i < label.Length; i++)
        {
            if (char.IsControl(label[i])) return false;
            if (!char.IsSurrogate(label[i])) continue;
            if (!char.IsSurrogatePair(label, i)) return false;
            i++;
        }
        return true;
    }

    // A save rewrites the whole catalog. Reject anything that could be silently
    // discarded, defaulted or overwritten, including notes for files now offline.
    static readonly JsonSerializerOptions CatalogOptions = new()
    {
        MaxDepth = 3,
        AllowDuplicateProperties = false,
        RespectNullableAnnotations = true,
        RespectRequiredConstructorParameters = true,
        UnmappedMemberHandling = JsonUnmappedMemberHandling.Disallow
    };
    static readonly char[] InvalidNameChars = Path.GetInvalidFileNameChars();
    static bool ValidNoteId(string id)
    {
        int split = id.IndexOf('/');
        if (split <= 0 || !VersionNumber(id[..split])) return false;
        var name = id[(split + 1)..];
        return name.IndexOfAny(InvalidNameChars) < 0 && !name.Contains('\\') && Supported(name);
    }

    Dictionary<string, Note> ReadNotes()
    {
        CheckPath(metadata);
        // File.Exists also returns false on some access failures. Only a genuinely
        // absent catalog may be treated as a new one.
        FileStream file;
        try { file = new FileStream(metadata, FileMode.Open, FileAccess.Read, FileShare.Read | FileShare.Delete); }
        catch (FileNotFoundException) { return []; }
        catch (DirectoryNotFoundException) { return []; }
        using (file)
        {
            CheckHandle(file.SafeFileHandle);
            if (file.Length > MaxCatalogBytes) throw new TrinityException("The library catalog is too large to open.");
            var notes = JsonSerializer.Deserialize<Dictionary<string, Note>>(file, CatalogOptions) ?? throw new JsonException();
            foreach (var (key, note) in notes)
            {
                int split = key.IndexOf('|');
                string id = split < 0 ? key : key[..split];
                if (!ValidNoteId(id) || note == null || note.Size <= 0 ||
                    note.ModifiedUtc.Kind != DateTimeKind.Utc || !ValidLabel(note.Label))
                    throw new JsonException();
                if (split >= 0)
                {
                    // A v2 rewrite keeps the secondary key but omits the extra field.
                    // NoteKey only selects a secondary with this exact file identity.
                    var suffix = key[(split + 1)..];
                    if (!ValidIdentity(suffix) || (note.Identity != null && suffix != note.Identity) ||
                        notes.GetValueOrDefault(id)?.Identity == suffix)
                        throw new JsonException();
                }
            }
            return notes;
        }
    }

    public LibraryFile Update(LibraryFile item, bool favorite, string label)
    {
        using var source = OpenValidated(item);
        if (item.Identity.Length == 0)
            throw new TrinityException("This drive cannot identify the file reliably. Save a copy on a different local drive before labeling it.");
        var normalized = label?.Trim();
        if (normalized == null || !ValidLabel(normalized))
            throw new TrinityException("Use a single line of up to 120 characters without private credentials.");
        try { return SaveNote(item, favorite, normalized); }
        catch (JsonException)
        {
            throw new TrinityException("Trinity cannot safely read the labels and favorites. Restore a compatible catalog and refresh Files. Nothing was overwritten.");
        }
        catch (IOException ex) when (Busy(ex))
        {
            throw new TrinityException("The library catalog is busy. Wait a moment and try saving again.");
        }
        catch (UnauthorizedAccessException)
        {
            // Windows can also report access denied when a reader forbids replacement.
            throw new TrinityException("The library catalog may be busy or read-only. Close other editors and check write permissions, then try saving again.");
        }
    }

    LibraryFile SaveNote(LibraryFile item, bool favorite, string label)
    {
        CheckPath(metadata);
        Directory.CreateDirectory(Path.GetDirectoryName(metadata)!);
        // Serialize updates from multiple studio windows and replace only after a complete write.
        CheckPath(metadata + ".lock");
        using var held = new FileStream(metadata + ".lock", FileMode.OpenOrCreate, FileAccess.ReadWrite, FileShare.None);
        CheckHandle(held.SafeFileHandle);
        var notes = ReadNotes();
        // A second open window may have changed the label while this one was editing a favorite, or vice versa.
        var key = NoteKey(notes, item);
        var current = notes.GetValueOrDefault(key);
        if (current != null && !current.Matches(item)) current = null;
        if (item.Favorite != (current?.Favorite ?? false) || item.Label != (current?.Label ?? ""))
            throw new TrinityException("The label or favorite changed in another window. Refresh Files, then try again.");
        // A v2 save can strip the identity from a different file's primary
        // note. If the stamps coincide, removing this secondary would reveal
        // that unrelated label. Preserve the user's explicit blank in that case.
        bool masksLegacy = current != null && key != item.Id &&
            notes.GetValueOrDefault(item.Id) is { Identity: null } legacy && legacy.Matches(item);
        if (favorite || label.Length != 0 || masksLegacy)
            notes[key] = new(item.Size, item.ModifiedUtc, favorite, label) { Identity = item.Identity };
        else if (current != null) notes.Remove(key);
        else return item;

        var temp = metadata + "." + Guid.NewGuid().ToString("N") + ".tmp";
        bool created = false;
        try
        {
            using (var output = new FileStream(temp, FileMode.CreateNew, FileAccess.Write, FileShare.None))
            {
                created = true;
                JsonSerializer.Serialize(output, notes, CatalogOptions);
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
