using System;
using System.Buffers.Binary;
using System.Collections.Generic;
using System.IO;
using System.Linq;
using System.Runtime.InteropServices;
using System.Security.Cryptography;
using System.Text;
using System.Text.Json;
using System.Threading;
using System.Threading.Tasks;
using Microsoft.Win32.SafeHandles;

namespace TrinityNative.Core;

/// <summary>The on-disk library is shared with Trinity's Java renderer.</summary>
public sealed class ModelLibrary
{
    const string Extension = ".safetensors", Prefix = "trinity-", Choice = "trinity-selection.txt";
    const long Minimum = 1_500_000_000, Maximum = 5_500_000_000, Reserve = 256L << 20;
    static readonly JsonDocumentOptions JsonOptions = new() { MaxDepth = 8, AllowDuplicateProperties = false };
    // Only the three original releases have fixed legacy filenames. Later catalog entries use
    // the same digest-derived identity and optional JSON sidecar as any other imported model.
    static IEnumerable<ModelOffer> Pins => ModelDownloads.Catalog.Take(3);
    public string Folder { get; }
    public long FreeBytes => new DriveInfo(Path.GetPathRoot(Folder)!).AvailableFreeSpace;

    public ModelLibrary(string? folder = null)
    {
        Folder = LocalPath(folder ?? Path.Combine(TrinityClient.InstallationRoot, "java-tools", "trinity-ai", "models"));
    }

    static string LocalPath(string path)
    {
        if (!Path.IsPathFullyQualified(path) || path.StartsWith('\\') || path.StartsWith('/') ||
            path.AsSpan(2).Contains(':') || new DriveInfo(Path.GetPathRoot(path)!).DriveType == DriveType.Network)
            throw new TrinityException("Choose a file on a local drive.");
        var full = Path.GetFullPath(path);
        CheckPath(full);
        return full;
    }

    // Check parents as well as the leaf. A junction pointing out of the library is not a model folder.
    static void CheckPath(string path)
    {
        for (string? p = path; p != null; p = Path.GetDirectoryName(p))
        {
            try
            {
                if ((File.GetAttributes(p) & FileAttributes.ReparsePoint) != 0)
                    throw new TrinityException("Choose a local model folder and files without links.");
            }
            catch (FileNotFoundException) { }
            catch (DirectoryNotFoundException) { }
        }
    }

    // ReparsePoint does not cover NTFS hard links. Read link counts from the open handle.
    [StructLayout(LayoutKind.Sequential, Pack = 4)]
    struct FileInfoWindows
    {
        public uint Attributes;
        public long Created, Accessed, Modified;
        public uint Volume, SizeHigh, SizeLow, Links, IndexHigh, IndexLow;
    }
    [DllImport("kernel32.dll", SetLastError = true)]
    static extern bool GetFileInformationByHandle(SafeFileHandle handle, out FileInfoWindows info);

    static FileStream OpenFile(string path, bool forLock = false)
    {
        CheckPath(path);
        var stream = forLock
            ? new FileStream(path, FileMode.OpenOrCreate, FileAccess.Write, FileShare.ReadWrite)
            : new FileStream(path, FileMode.Open, FileAccess.Read, FileShare.Read, 65536,
                FileOptions.Asynchronous | FileOptions.SequentialScan);
        try
        {
            if (OperatingSystem.IsWindows() && (!GetFileInformationByHandle(stream.SafeFileHandle, out var info)
                || info.Links != 1 || ((FileAttributes)info.Attributes & FileAttributes.ReparsePoint) != 0))
                throw new TrinityException("Choose an ordinary model file without links.");
            return stream;
        }
        catch { stream.Dispose(); throw; }
    }

    public IDisposable Lock()
    {
        CheckPath(Folder);
        Directory.CreateDirectory(Folder);
        var handle = OpenFile(Path.Combine(Folder, ".trinity-models.lock"), forLock: true);
        try
        {
            if (!OperatingSystem.IsWindows()) throw new PlatformNotSupportedException();
            handle.Lock(0, long.MaxValue); // Same region as ModelLibraryTransfer.java's FileChannel.tryLock().
            return handle;
        }
        catch (IOException)
        {
            handle.Dispose();
            throw new TrinityException("Another model operation is in progress. Wait, then refresh.");
        }
        catch { handle.Dispose(); throw; }
    }

    static bool Digest(string hash) => hash is { Length: 64 } && hash.All(c => c is >= 'a' and <= 'f' or >= '0' and <= '9');
    static string? ExpectedHash(string file)
    {
        var pin = Pins.FirstOrDefault(p => p.FileName == file);
        if (pin != null) return pin.Hash;
        if (file.Length != Prefix.Length + 64 + Extension.Length ||
            !file.StartsWith(Prefix, StringComparison.Ordinal) || !file.EndsWith(Extension, StringComparison.Ordinal)) return null;
        var hash = file.Substring(Prefix.Length, 64);
        return Digest(hash) ? hash : null;
    }

    static string SafeName(string name, string hash)
    {
        name = name.Trim();
        return name.Length is > 0 and <= 160 && !name.Any(char.IsControl) && !Protocol.Sensitive(name)
            && name.IndexOfAny(['/', '\\', '?', '=', '@']) < 0
            ? name : $"Local SD 1.5 · {hash[..12]}";
    }

    static string PublicLink(string text)
    {
        if (text == "https://civitai.com/models/4384/dreamshaper") return text;
        if (text.Length > 2048 || !text.StartsWith("https://huggingface.co/", StringComparison.Ordinal)
            || text.Any(char.IsControl) || text.Contains('\\') || Protocol.Sensitive(text)
            || !Uri.TryCreate(text, UriKind.Absolute, out var url) || url.Host != "huggingface.co" ||
            url.UserInfo != "" || url.Query != "" || url.Fragment != "") return "";
        return url.AbsoluteUri;
    }

    static byte[] ReadSmall(string path, int limit)
    {
        using var stream = OpenFile(path);
        if (stream.Length > limit) throw new TrinityException("Check the model library metadata.");
        var bytes = new byte[(int)stream.Length];
        stream.ReadExactly(bytes);
        return bytes;
    }

    internal sealed record ModelStamp(string Identity, long Length, DateTime ModifiedUtc);
    internal sealed record InventorySnapshot(List<InstalledModel> Models, string Warning);

    static ModelStamp? StampOf(FileStream file)
    {
        var handle = file.SafeFileHandle;
        var id = MediaLibrary.CheckedIdentity(handle);
        return id == "" ? null : new(id, file.Length, File.GetLastWriteTimeUtc(handle));
    }

    static bool Unavailable(Exception error) =>
        error is IOException or UnauthorizedAccessException or TrinityException;

    // Only an absent marker means "use the original Java default". An inaccessible
    // or damaged marker must never choose a different checkpoint on the user's behalf.
    string SelectedFile(out bool explicitChoice)
    {
        var path = Path.Combine(Folder, Choice);
        explicitChoice = true;
        try
        {
            var name = Encoding.ASCII.GetString(ReadSmall(path, 128)).Trim();
            if (ExpectedHash(name) != null) return name;
        }
        catch (Exception error) when (error is FileNotFoundException or DirectoryNotFoundException)
        {
            explicitChoice = false;
            return Pins.First().FileName;
        }
        catch (Exception error) when (Unavailable(error)) { }
        return "";
    }

    InstalledModel Inspect(string file, string selected, out bool ignoredMetadata)
    {
        ignoredMetadata = false;
        string hash = ExpectedHash(file) ?? throw new TrinityException("Choose an installed Trinity model.");
        var path = Path.Combine(Folder, file);
        using var stream = OpenFile(path);
        var pin = ModelDownloads.Catalog.FirstOrDefault(p => p.FileName == file && p.Hash == hash);
        string name = pin?.Name ?? "", source = pin?.Source ?? "", terms = pin?.Terms ?? "";
        if (pin == null)
        {
            try
            {
                using var json = JsonDocument.Parse(ReadSmall(path + ".json", 16384), JsonOptions);
                var root = json.RootElement;
                if (root.ValueKind != JsonValueKind.Object) throw new JsonException();
                (name, source, terms) = (root.Text("name", 160), PublicLink(root.Text("source", 2048)),
                    PublicLink(root.Text("terms", 2048)));
            }
            catch (Exception error) when (error is FileNotFoundException or DirectoryNotFoundException) { }
            catch (Exception error) when (Unavailable(error) || error is JsonException or InvalidOperationException)
            {
                // Optional metadata can contain broken Unicode even after JSON parsing succeeds.
                ignoredMetadata = true;
            }
        }
        return new(SafeName(name, hash), file, hash, stream.Length, selected == file, source, terms)
            { Stamp = StampOf(stream) };
    }

    public List<InstalledModel> Installed() => Inventory().Models;

    internal InventorySnapshot Inventory()
    {
        CheckPath(Folder);
        if (!Directory.Exists(Folder)) return new([], "");
        var selected = SelectedFile(out bool explicitChoice);
        int skipped = 0, ignored = 0;
        var found = new List<InstalledModel>();
        foreach (string path in Directory.EnumerateFiles(Folder, "*" + Extension))
        {
            var file = Path.GetFileName(path);
            if (ExpectedHash(file) == null) continue;
            try
            {
                found.Add(Inspect(file, selected, out bool badMetadata));
                if (badMetadata) ignored++;
            }
            catch (Exception error) when (Unavailable(error)) { skipped++; }
        }
        var warnings = new List<string>();
        if (explicitChoice && !found.Any(m => m.Selected))
            warnings.Add("The saved selection is unavailable. Refresh or choose Use on another model.");
        if (skipped > 0) warnings.Add("Some model files are locked or unreadable. Close any editor and refresh.");
        if (ignored > 0) warnings.Add("Some model details could not be read. The checkpoints are unchanged.");
        var models = found.OrderByDescending(x => x.Selected).ThenBy(x => x.Name, StringComparer.OrdinalIgnoreCase).ToList();
        return new(models, string.Join(" ", warnings));
    }

    static TrinityException InvalidModel() =>
        new("Choose a complete SD 1.5 Safetensors checkpoint between 1.5 and 5.5 GB with its text encoder and VAE.")
            { InvalidCheckpoint = true };

    // These layers distinguish SD 1.5 from inpainting, SD 2, SDXL, LoRA and standalone VAE files.
    static readonly Dictionary<string, long[]> Required = new(StringComparer.Ordinal)
    {
        ["model.diffusion_model.input_blocks.0.0.weight"] = [320, 4, 3, 3],
        ["model.diffusion_model.input_blocks.1.1.transformer_blocks.0.attn2.to_k.weight"] = [320, 768],
        ["first_stage_model.decoder.conv_out.weight"] = [3, 128, 3, 3],
        ["cond_stage_model.transformer.text_model.embeddings.token_embedding.weight"] = [49408, 768]
    };

    internal static void ValidateHeader(ReadOnlyMemory<byte> header, long total)
    {
        if (total is < Minimum or > Maximum || header.Length is < 2 or > (8 << 20) || header.Span[0] != '{')
            throw InvalidModel();
        long body = total - 8 - header.Length;
        try
        {
            using var json = JsonDocument.Parse(header, JsonOptions);
            List<(long Start, long End)> ranges = [];
            int matched = 0, diffusion = 0, vae = 0, text = 0;
            foreach (var entry in json.RootElement.EnumerateObject())
            {
                var value = entry.Value;
                if (entry.NameEquals("__metadata__"))
                {
                    if (value.EnumerateObject().Any(p => p.Value.ValueKind != JsonValueKind.String)) throw InvalidModel();
                    continue;
                }
                if (ranges.Count >= 32768 || entry.Name.Length is 0 or > 512 || entry.Name.Any(char.IsControl) ||
                    value.EnumerateObject().Count() != 3) throw InvalidModel();
                var dtype = value.GetProperty("dtype").GetString();
                int width = dtype switch
                {
                    "F16" or "BF16" or "I16" or "U16" => 2,
                    "F32" or "I32" or "U32" => 4,
                    "I64" or "U64" or "F64" => 8,
                    "BOOL" or "I8" or "U8" => 1,
                    _ => throw InvalidModel()
                };
                var shape = value.GetProperty("shape");
                if (shape.GetArrayLength() > 8) throw InvalidModel();
                long length = width;
                foreach (var dim in shape.EnumerateArray())
                {
                    long n = dim.GetInt64();
                    if (n < 1 || n > body / length) throw InvalidModel();
                    length *= n;
                }
                var offsets = value.GetProperty("data_offsets");
                if (offsets.GetArrayLength() != 2) throw InvalidModel();
                long first = offsets[0].GetInt64(), last = offsets[1].GetInt64();
                if (first < 0 || last > body || last <= first || last - first != length) throw InvalidModel();
                ranges.Add((first, last));
                if (Required.TryGetValue(entry.Name, out var expected))
                {
                    if (!shape.EnumerateArray().Select(d => d.GetInt64()).SequenceEqual(expected)) throw InvalidModel();
                    matched++;
                }
                if (entry.Name.EndsWith(".weight", StringComparison.Ordinal) && dtype is not ("F16" or "F32" or "BF16"))
                    throw InvalidModel();
                if (entry.Name.StartsWith("model.diffusion_model.", StringComparison.Ordinal)) diffusion++;
                if (entry.Name.StartsWith("first_stage_model.", StringComparison.Ordinal)) vae++;
                if (entry.Name.StartsWith("cond_stage_model.transformer.text_model.", StringComparison.Ordinal)) text++;
            }
            // A full checkpoint includes 686 U-Net, 248 VAE and 196+ text encoder tensors.
            if (matched != Required.Count || diffusion < 686 || vae < 248 || text < 196) throw InvalidModel();
            ranges.Sort();
            long end = 0;
            foreach (var range in ranges)
            {
                if (range.Start != end) throw InvalidModel();
                end = range.End;
            }
            if (end != body) throw InvalidModel();
        }
        catch (Exception e) when (e is JsonException or InvalidOperationException or KeyNotFoundException or FormatException)
        { throw InvalidModel(); }
    }

    static async Task CheckHeaderAsync(FileStream input, CancellationToken ct)
    {
        if (input.Length is < Minimum or > Maximum) throw InvalidModel();
        var size = new byte[8];
        await input.ReadExactlyAsync(size, ct).ConfigureAwait(false);
        long count = BinaryPrimitives.ReadInt64LittleEndian(size);
        if (count is < 2 or > (8 << 20)) throw InvalidModel();
        var header = new byte[(int)count];
        await input.ReadExactlyAsync(header, ct).ConfigureAwait(false);
        ValidateHeader(header, input.Length);
        input.Position = 0;
    }

    static async Task<string> HashAsync(FileStream input, IProgress<ModelProgress>? progress, CancellationToken ct,
                                        FileStream? copy = null)
    {
        const int Chunk = 1 << 20;
        var buffer = new byte[Chunk];
        using var digest = IncrementalHash.CreateHash(HashAlgorithmName.SHA256);
        long total = input.Length, done = 0, next = 0;
        string stage = copy == null ? "Verifying" : "Importing";
        while (done < total)
        {
            ct.ThrowIfCancellationRequested();
            int count = await input.ReadAsync(buffer.AsMemory(0, (int)Math.Min(total - done, Chunk)), ct).ConfigureAwait(false);
            if (count == 0) throw InvalidModel();
            digest.AppendData(buffer, 0, count);
            if (copy != null) await copy.WriteAsync(buffer.AsMemory(0, count), ct).ConfigureAwait(false);
            done += count;
            if (done >= next || done == total)
            {
                progress?.Report(new(stage, done, total));
                next = done + (16 << 20);
            }
        }
        ct.ThrowIfCancellationRequested();
        return Convert.ToHexStringLower(digest.GetHashAndReset());
    }

    static async Task VerifyBytesAsync(FileStream input, long size, string expected,
                                       IProgress<ModelProgress>? progress, CancellationToken ct)
    {
        if (input.Length != size) throw new TrinityException("The model size changed. Refresh the library and check the file.");
        await CheckHeaderAsync(input, ct).ConfigureAwait(false);
        if (await HashAsync(input, progress, ct).ConfigureAwait(false) != expected)
            throw new TrinityException("The model failed its SHA-256 check. Install a fresh copy from a trusted source.")
                { InvalidCheckpoint = true };
    }

    static void CheckIdentity(InstalledModel model)
    {
        if (ExpectedHash(model.FileName) is not { } hash || model.Hash != hash)
            throw new TrinityException("This model does not match its library entry. Refresh and check the file.");
    }

    internal ModelStamp? ReadStamp(InstalledModel model)
    {
        try
        {
            CheckIdentity(model);
            using var input = OpenFile(Path.Combine(Folder, model.FileName));
            return input.Length == model.Size ? StampOf(input) : null;
        }
        catch (Exception error) when (Unavailable(error)) { return null; }
    }

    static void CheckStamp(FileStream input, InstalledModel model)
    {
        if (model.Stamp is { } expected && StampOf(input) != expected)
            throw new TrinityException("This model changed. Refresh Models and review the new file.");
    }

    static async Task VerifyInstalledAsync(FileStream input, InstalledModel model,
                                           IProgress<ModelProgress>? progress, CancellationToken ct)
    {
        CheckStamp(input, model);
        if (Pins.Any(p => p.FileName == model.FileName && p.Size != model.Size)) throw InvalidModel();
        await VerifyBytesAsync(input, model.Size, model.Hash, progress, ct).ConfigureAwait(false);
        CheckStamp(input, model);
    }

    public async Task VerifyAsync(InstalledModel model, IProgress<ModelProgress>? progress, CancellationToken ct)
    {
        ct.ThrowIfCancellationRequested();
        CheckIdentity(model);
        using var input = OpenFile(Path.Combine(Folder, model.FileName));
        await VerifyInstalledAsync(input, model, progress, ct).ConfigureAwait(false);
    }

    void WriteSmall(string file, byte[] bytes, bool replace)
    {
        var destination = Path.Combine(Folder, file);
        CheckPath(destination);
        string temp = Path.Combine(Folder, $".trinity-{Guid.NewGuid():N}.tmp");
        bool owned = false;
        try
        {
            using (var output = new FileStream(temp, FileMode.CreateNew, FileAccess.Write, FileShare.None))
            {
                owned = true;
                output.Write(bytes);
                output.Flush(true);
            }
            File.Move(temp, destination, replace);
            owned = false;
        }
        finally { if (owned) File.Delete(temp); }
    }

    public async Task SelectAsync(InstalledModel model, IProgress<ModelProgress>? progress, CancellationToken ct)
    {
        ct.ThrowIfCancellationRequested();
        CheckIdentity(model);
        using var held = Lock();
        using var input = OpenFile(Path.Combine(Folder, model.FileName));
        await VerifyInstalledAsync(input, model, progress, ct).ConfigureAwait(false);
        ct.ThrowIfCancellationRequested();
        WriteSmall(Choice, Encoding.ASCII.GetBytes(model.FileName), replace: true);
    }

    // Caller confirms permanent removal and checks the queue first. Never trust stale UI selection flags.
    public void Remove(InstalledModel model)
    {
        CheckIdentity(model);
        using var held = Lock();
        string selected = SelectedFile(out _);
        if (selected == "") throw new TrinityException("Choose a model before removing files. The saved selection is unreadable.");
        if (model.Selected || selected == model.FileName)
            throw new TrinityException("Choose another model before removing this one.");
        string path = Path.Combine(Folder, model.FileName), sidecar = path + ".json";
        bool hasMetadata = model.FileName.StartsWith(Prefix, StringComparison.Ordinal) && File.Exists(sidecar);
        if (hasMetadata) using (OpenFile(sidecar)) { }
        VerifyAsync(model, null, CancellationToken.None).GetAwaiter().GetResult();
        if (SelectedFile(out _) != selected) throw new TrinityException("The selection changed. Please refresh.");
        CheckPath(path);
        File.Delete(path);
        if (hasMetadata) { CheckPath(sidecar); File.Delete(sidecar); }
    }

    // Downloads arrive as a sibling under the caller's existing Java-compatible lock.
    public async Task<InstalledModel> PublishAsync(string partial, ModelOffer offer, IProgress<ModelProgress>? progress,
                                                    CancellationToken ct)
    {
        ct.ThrowIfCancellationRequested();
        if (!Digest(offer.Hash) || partial != Path.Combine(Folder, $".trinity-{offer.Hash}.part"))
            throw new TrinityException("Unexpected model download. Refresh the library.");
        using (var input = OpenFile(partial))
            await VerifyBytesAsync(input, offer.Size, offer.Hash, progress, ct).ConfigureAwait(false);
        return await PublishCheckedAsync(partial, offer, progress, ct).ConfigureAwait(false);
    }

    async Task<InstalledModel> PublishCheckedAsync(string staged, ModelOffer offer, IProgress<ModelProgress>? progress,
                                                   CancellationToken ct)
    {
        var pin = Pins.FirstOrDefault(p => p.Hash == offer.Hash);
        string file = pin?.FileName ?? Prefix + offer.Hash + Extension;
        string target = Path.Combine(Folder, file);
        CheckPath(target);
        if (File.Exists(target))
        {
            var existing = Inspect(file, SelectedFile(out _), out _);
            await VerifyAsync(existing, progress, ct).ConfigureAwait(false);
            ct.ThrowIfCancellationRequested();
            File.Delete(staged);
            return existing;
        }
        ct.ThrowIfCancellationRequested();
        if (pin != null && offer.Size != pin.Size) throw InvalidModel();
        string selected = SelectedFile(out _);
        // A previous install may have stopped between the metadata write and the
        // checkpoint move. Its digest-named sidecar belongs to the same bytes.
        bool createdMetadata = false;
        if (pin == null && !File.Exists(target + ".json"))
        {
            var metadata = new { name = SafeName(offer.Name, offer.Hash), source = PublicLink(offer.Source), terms = PublicLink(offer.Terms) };
            WriteSmall(file + ".json", JsonSerializer.SerializeToUtf8Bytes(metadata), replace: false);
            createdMetadata = true;
        }
        try { File.Move(staged, target); }
        catch
        {
            if (createdMetadata) File.Delete(target + ".json");
            throw;
        }
        return Inspect(file, selected, out _);
    }

    public async Task<InstalledModel> ImportAsync(string path, IProgress<ModelProgress>? progress, CancellationToken ct)
    {
        ct.ThrowIfCancellationRequested();
        path = LocalPath(path);
        if (!path.EndsWith(Extension, StringComparison.OrdinalIgnoreCase)) throw InvalidModel();
        using var input = OpenFile(path);
        await CheckHeaderAsync(input, ct).ConfigureAwait(false);
        using var held = Lock();
        if (FreeBytes < input.Length + Reserve)
            throw new TrinityException("Free up room for the model and at least 256 MB of extra space.");
        string temp = Path.Combine(Folder, $".trinity-{Guid.NewGuid():N}.tmp");
        bool owned = false;
        try
        {
            string hash;
            using (var copy = new FileStream(temp, FileMode.CreateNew, FileAccess.Write, FileShare.None, 65536, true))
            {
                owned = true;
                hash = await HashAsync(input, progress, ct, copy).ConfigureAwait(false);
                copy.Flush(true);
            }
            using (var staged = OpenFile(temp))
                await VerifyBytesAsync(staged, input.Length, hash, progress, ct).ConfigureAwait(false);
            var offer = new ModelOffer(Path.GetFileNameWithoutExtension(path), "", "", hash, input.Length, "", "", "");
            var installed = await PublishCheckedAsync(temp, offer, progress, ct).ConfigureAwait(false);
            owned = false;
            return installed;
        }
        finally { if (owned) File.Delete(temp); }
    }
}
