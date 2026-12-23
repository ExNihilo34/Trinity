using System.Buffers.Binary;
using System.Runtime.InteropServices;
using System.Text;
using System.Text.Json;
using System.Text.Json.Nodes;
using TrinityNative.Core;

// No network, rendering or installed-file writes. Optional --installed <folder> verifies actual
// checkpoints read-only. --transfer also exercises imports on scratch files filled with zeros.
static class Checks
{
    [DllImport("kernel32.dll", CharSet = CharSet.Unicode, SetLastError = true)]
    static extern bool CreateHardLink(string linkName, string existing, IntPtr reserved);

    static void Check(bool ok, string why)
    {
        if (!ok) throw new InvalidOperationException(why);
    }
    static void Reject(Action call)
    {
        try { call(); } catch (TrinityException) { return; }
        throw new InvalidOperationException("An invalid operation was accepted.");
    }
    static async Task RejectAsync(Func<Task> call)
    {
        try { await call(); } catch (TrinityException) { return; }
        throw new InvalidOperationException("An invalid asynchronous operation was accepted.");
    }
    static async Task VerificationFailure(Func<Task> call, bool invalid)
    {
        try { await call(); }
        catch (TrinityException error)
        {
            Check(error.InvalidCheckpoint == invalid, "Incorrect checkpoint failure classification");
            return;
        }
        throw new InvalidOperationException("Unexpected verification success.");
    }
    sealed class Reports(Action<ModelProgress> report) : IProgress<ModelProgress>
    {
        public void Report(ModelProgress value) => report(value);
    }

    static void HeaderChecks(byte[] header, long length)
    {
        ModelLibrary.ValidateHeader(header, length);
        Reject(() => ModelLibrary.ValidateHeader(header, length - 1));
        Reject(() => ModelLibrary.ValidateHeader(header, length + 1));
        Reject(() => ModelLibrary.ValidateHeader(header, 1_499_999_999));
        Reject(() => ModelLibrary.ValidateHeader(header, 5_500_000_001));
        Reject(() => ModelLibrary.ValidateHeader("not-json"u8.ToArray(), length));
        const string input = "model.diffusion_model.input_blocks.0.0.weight";
        const string output = "model.diffusion_model.out.2.weight";
        void Invalid(Action<JsonObject> change)
        {
            var raw = JsonNode.Parse(header)!.AsObject();
            change(raw);
            byte[] edited = JsonSerializer.SerializeToUtf8Bytes(raw);
            Reject(() => ModelLibrary.ValidateHeader(edited, length + edited.Length - header.Length));
        }
        Invalid(root => root[input]!["shape"] = new JsonArray(4, 320, 3, 3)); // same bytes, wrong dimensions
        Invalid(root => root[output]!["dtype"] = "ZZZ");
        Invalid(root => root[input]!["dtype"] = "I16");
        Invalid(root => root[output]!["shape"] = new JsonArray(long.MaxValue, 4, 320, 3, 3));
        Invalid(root => root[output]!["data_offsets"] = root[input]!["data_offsets"]!.DeepClone());
        Invalid(root => root[output]!["data_offsets"]![1] = long.MaxValue);
        Invalid(root => root[output]!["data_offsets"]![0] = -1);
        Invalid(root => root[output]!["shape"] = null);
        Invalid(root => root[output]!["data_offsets"] = new JsonArray(1, 2, 3));
        Invalid(root => root["__metadata__"] = new JsonObject { ["invalid"] = 22 });
        string duplicate = "{\"__metadata__\":{},\"__metadata__\":{}," + Encoding.UTF8.GetString(header)[1..];
        var encoded = Encoding.UTF8.GetBytes(duplicate);
        Reject(() => ModelLibrary.ValidateHeader(encoded, length + encoded.Length - header.Length));
    }

    static async Task ScratchChecks(string folder)
    {
        var library = new ModelLibrary(folder);
        string hash = new('a', 64), file = $"trinity-{hash}.safetensors";
        string target = Path.Combine(folder, file), selection = Path.Combine(folder, "trinity-selection.txt");
        const string page = "https://huggingface.co/example/checkpoint";
        var offer = new ModelOffer("Scratch sample", "", file, hash, 1_600_000_000, page, page, "");
        using (library.Lock()) Reject(() => { using var other = new ModelLibrary(folder).Lock(); });
        File.WriteAllText(target, "bad checkpoint");
        File.WriteAllText(target + ".json", JsonSerializer.Serialize(new { name = "Example", source = page, terms = "file:///test" }));
        File.WriteAllText(Path.Combine(folder, $"trinity-{new string('B',64)}.safetensors"), "");
        string unknown = Path.Combine(folder, "another-file.safetensors");
        File.WriteAllText(unknown, "unmanaged");
        string linkName = Path.Combine(folder, $"trinity-{new string('c',64)}.safetensors");
        bool linked = CreateHardLink(linkName, unknown, IntPtr.Zero);
        if (!linked) Console.WriteLine($"SKIP optional hard-link fixture (Windows error {Marshal.GetLastWin32Error()})");
        File.WriteAllText(Path.Combine(folder, "trinity-abc.safetensors"), "");
        File.WriteAllText(Path.Combine(folder, ModelDownloads.Catalog[0].FileName), "incorrect length");
        var installed = library.Installed();
        Check(installed.Count == 2 && installed.Single(m => m.Selected).FileName == ModelDownloads.Catalog[0].FileName, "Pinned default");
        var row = installed.Single(m => m.FileName == file);
        Check(row.Name == "Example" && row.Source == page && row.Terms.Length == 0, "Unsafe terms URL");
        File.WriteAllText(target + ".json", "{\"name\":\"Another\\nline\",\"source\":\"https://huggingface.co.evil.example/\",\"terms\":\"https://huggingface.co/example?query\"}");
        var sanitized = library.Installed().Single(m => m.FileName == file);
        Check(!sanitized.Name.Contains('\n') && sanitized.Source == "" && sanitized.Terms == "", "Untrusted metadata");
        foreach (string text in new[] { new string('x', 129), "../other", "", "trinity-" + new string('d',64) + ".safetensors" })
        {
            File.WriteAllText(selection, text);
            var state = library.Inventory();
            Check(state.Models.Count == 2 && !state.Models.Any(m => m.Selected) &&
                state.Warning.Contains("saved selection"), "Bad selection must not hide or silently select a model.");
            Check(File.ReadAllText(selection) == text, "Scan rewrote a damaged choice.");
        }
        File.WriteAllText(selection, file, Encoding.ASCII);
        using (File.Open(selection, FileMode.Open, FileAccess.ReadWrite, FileShare.None))
        {
            var state = library.Inventory();
            Check(state.Models.Count == 2 && !state.Models.Any(m => m.Selected) &&
                state.Warning.Contains("saved selection"), "Unreadable choice must not select the default.");
        }
        string pin = Path.Combine(folder, ModelDownloads.Catalog[0].FileName);
        using (File.Open(pin, FileMode.Open, FileAccess.ReadWrite, FileShare.None))
        {
            var state = library.Inventory();
            Check(state.Models.Single().FileName == file && state.Models.Single().Selected &&
                  state.Warning.Contains("locked"), "An unrelated locked model hid the selected model.");
        }
        foreach (var broken in new[] { "[1]", "{invalid", "{\"name\":\"\\uD800\"}", new string('x',16385) })
        {
            File.WriteAllText(target + ".json", broken);
            var state = library.Inventory();
            var item = state.Models.Single(m => m.FileName == file);
            Check(item.Name.StartsWith("Local SD 1.5") && item.Selected && state.Warning.Contains("details") &&
                  File.ReadAllText(target + ".json") == broken, "Damaged optional details affected selection or were overwritten.");
        }
        Check(row.Stamp != null && row.Stamp == library.ReadStamp(row), "Missing stable model identity.");
        await VerificationFailure(() => library.VerifyAsync(row, null, default), true);
        await VerificationFailure(() => library.VerifyAsync(installed.Single(m => m.Selected), null, default), true);
        File.Copy(target, target + ".new");
        File.SetLastWriteTimeUtc(target + ".new", File.GetLastWriteTimeUtc(target));
        File.Move(target + ".new", target, true);
        var replacement = library.Installed().Single(m => m.FileName == file);
        Check(row.Stamp!.ModifiedUtc == replacement.Stamp!.ModifiedUtc && row.Size == replacement.Size &&
              row.Stamp.Identity != replacement.Stamp.Identity && library.ReadStamp(row) == replacement.Stamp,
              "Same-size/time replacement inherited verification.");
        await VerificationFailure(() => library.VerifyAsync(row, null, default), false);
        await VerificationFailure(() => library.SelectAsync(row, null, default), false);
        Console.WriteLine("PASS isolated selection and metadata errors, locked models, stable file identity and failure classification.");
        File.WriteAllText(selection, file, Encoding.ASCII);
        Check(library.Installed().Single(m => m.Selected).FileName == file, "Saved selection");
        Reject(() => library.Remove(row)); // UI row was read before this became the active selection
        Reject(() => library.Remove(row with { FileName = @"..\other.safetensors" }));
        Reject(() => library.Remove(row with { Hash = new string('b', 64) }));
        Reject(() => library.Remove(installed.First() with { Selected = false }));
        await RejectAsync(() => library.ImportAsync(target, null, default));
        await RejectAsync(() => library.ImportAsync(selection, null, default));
        await RejectAsync(() => library.VerifyAsync(row, null, default));
        await RejectAsync(() => library.SelectAsync(row, null, default));
        await RejectAsync(() => library.PublishAsync(target, offer, null, default));
        await RejectAsync(() => library.PublishAsync(target, offer with { Hash = "../" }, null, default));
        Check(File.ReadAllText(selection) == file && File.ReadAllText(target) == "bad checkpoint" &&
              File.ReadAllText(unknown) == "unmanaged" && (!linked || File.ReadAllText(linkName) == "unmanaged"), "Unexpected change after rejection");
        Check(!Directory.EnumerateFiles(folder, "*.tmp").Any(), "Staging debris");
    }

    static async Task ExerciseTransfer(string folder, byte[] header, long length)
    {
        var lib = new ModelLibrary(folder);
        Check(lib.FreeBytes > length * 2 + (512L << 20), "The optional transfer test needs 5 GB of temporary space.");
        string sample = Path.Combine(folder, "Synthetic.safetensors");
        SyntheticCheckpoint.Write(sample, header, length);
        using var cancel = new CancellationTokenSource();
        try
        {
            await lib.ImportAsync(sample, new Reports(_ => cancel.Cancel()), cancel.Token);
            throw new InvalidOperationException("Cancellation ignored.");
        }
        catch (OperationCanceledException) when (cancel.IsCancellationRequested) { }
        Check(!Directory.EnumerateFiles(folder, "*.tmp").Any(), "Interrupted copy retained");
        HashSet<string> finished = [];
        var row = await lib.ImportAsync(sample, new Reports(p => { if (p.Done == p.Total) finished.Add(p.Stage); }), default);
        Check(finished.Count == 2 && row.FileName == $"trinity-{row.Hash}.safetensors" && row.Name == "Synthetic", "Import failed");
        Check(row.Stamp != null && row.Stamp == lib.ReadStamp(row), "Imported file identity");
        string target = Path.Combine(folder, row.FileName);
        Check(File.Exists(sample) && File.Exists(target + ".json"), "Missing input or metadata");
        await lib.SelectAsync(row, null, default);
        Check(File.ReadAllBytes(Path.Combine(folder, "trinity-selection.txt")).SequenceEqual(Encoding.ASCII.GetBytes(row.FileName)), "Java selection format");
        Reject(() => lib.Remove(row));
        using (var edit = new FileStream(target, FileMode.Open, FileAccess.Write))
        {
            edit.Position = length - 1;
            edit.WriteByte(1);
        }
        await RejectAsync(() => lib.VerifyAsync(row, null, default));
        // This scratch model is synthetic. No method in this test operates on the user's library.
        File.WriteAllText(Path.Combine(folder, "trinity-selection.txt"), ModelDownloads.Catalog[0].FileName, Encoding.ASCII);
        Reject(() => lib.Remove(row)); // The file has the original length, but its digest changed.
        Check(File.Exists(target) && File.Exists(target + ".json"), "Removal ignored a digest mismatch");
        var partial = Path.Combine(folder, $".trinity-{row.Hash}.part");
        File.Move(target, partial);
        using (lib.Lock())
            await RejectAsync(() => lib.PublishAsync(partial, new ModelOffer("Invalid", "", "", row.Hash, row.Size, "", "", ""), null, default));
        Check(!File.Exists(target) && File.Exists(partial), "Bad download published");
        File.Move(sample, target);
        Reject(() => lib.Remove(row));
        Check(File.Exists(target) && File.Exists(target + ".json"), "Stale row removed a replacement.");
        var refreshed = lib.Installed().Single(m => m.FileName == row.FileName);
        lib.Remove(refreshed);
        Check(!File.Exists(target) && !File.Exists(target + ".json") && File.Exists(partial) &&
            File.ReadAllText(Path.Combine(folder, "another-file.safetensors")) == "unmanaged", "Removal scope");
        using (var edit = new FileStream(partial, FileMode.Open, FileAccess.Write))
        {
            edit.Position = length - 1;
            edit.WriteByte(0);
        }
        const string source = "https://huggingface.co/example/checkpoint";
        var good = new ModelOffer("Valid scratch sample", "", row.FileName, row.Hash, row.Size, source, source, "");
        using (lib.Lock())
        {
            var ready = await lib.PublishAsync(partial, good, null, default);
            Check(!ready.Selected && ready.Source == source && ready.Terms == source && ready.Name == good.Name, "Downloaded metadata");
            Check(ready.Stamp != null && ready.Stamp == lib.ReadStamp(ready), "Downloaded file identity");
        }
        Check(!File.Exists(partial) && File.Exists(target), "Valid download publication");
        // Simulate interruption after writing metadata and before publishing the verified bytes.
        File.Move(target, partial);
        byte[] original = File.ReadAllBytes(target + ".json");
        using (lib.Lock())
        {
            var recovered = await lib.PublishAsync(partial, good with { Name = "Another title" }, null, default);
            Check(recovered.Name == good.Name && File.ReadAllBytes(target + ".json").SequenceEqual(original) &&
                  File.Exists(target) && !File.Exists(partial), "Interrupted publication lost the previous metadata.");
        }
    }

    static async Task Main(string[] args)
    {
        string scratch = Directory.CreateTempSubdirectory("Trinity-model-checks-").FullName;
        try
        {
            await ScratchChecks(scratch);
            Console.WriteLine("PASS shared lock, names, selection, metadata, removal guards, invalid imports and paths");
            var synthetic = SyntheticCheckpoint.Build();
            HeaderChecks(synthetic.Header, synthetic.Total);
            Console.WriteLine("PASS deterministic synthetic header, ranges and malformed tensors.");
            if (args.Contains("--synthetic"))
            {
                await ExerciseTransfer(scratch, synthetic.Header, synthetic.Total);
                Console.WriteLine("PASS offline synthetic transfer, stale removal protection and interrupted publication recovery.");
            }
            if (args.Length >= 2 && args[0] == "--installed")
            {
                var installed = new ModelLibrary(Path.GetFullPath(args[1]));
                var rows = installed.Installed();
                byte[]? sample = null;
                long sampleSize = 0;
                foreach (var pin in ModelDownloads.Catalog.Take(3))
                {
                    var model = rows.Single(m => m.FileName == pin.FileName);
                    using var file = File.OpenRead(Path.Combine(installed.Folder, model.FileName));
                    byte[] prefix = new byte[8];
                    file.ReadExactly(prefix);
                    long count = BinaryPrimitives.ReadInt64LittleEndian(prefix);
                    Check(count is > 0 and <= (8 << 20), "Sample header length");
                    byte[] header = new byte[count];
                    file.ReadExactly(header);
                    HeaderChecks(header, file.Length);
                    await installed.VerifyAsync(model, null, default);
                    sample ??= header;
                    if (sampleSize == 0) sampleSize = file.Length;
                    Console.WriteLine($"PASS {model.Name} full SHA-256, tensor layout and malformed header cases");
                }
                if (args.Contains("--transfer"))
                {
                    await ExerciseTransfer(scratch, sample!, sampleSize);
                    Console.WriteLine("PASS synthetic import, cancellation, selection, full-file integrity, scoped removal, bad and good publication");
                }
            }
        }
        finally
        {
            foreach (string file in Directory.EnumerateFiles(scratch)) File.Delete(file);
            Directory.Delete(scratch);
        }
    }
}
