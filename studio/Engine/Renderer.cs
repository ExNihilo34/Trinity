using System.Buffers.Binary;
using System.Diagnostics;
using System.Globalization;
using System.IO;
using System.Security.Cryptography;
using System.Text.RegularExpressions;

namespace Trinity.Engine;

/// <summary>Turns a plan into one finished, verified file. Everything runs in child processes on this PC.</summary>
internal sealed partial class Renderer(MediaTools? mediaTools = null, ModelLibrary? modelLibrary = null)
{
    readonly MediaTools tools = mediaTools ?? new(Installation.MediaRoot);
    readonly ModelLibrary models = modelLibrary ?? new();
    internal const string CleanupWarning =
        "Some temporary files remain. Check the .work folder inside your output folder after closing Trinity.";

    internal InstalledModel? Selected() => models.Installed().SingleOrDefault(m => m.Selected);
    internal bool HasMedia => tools.HasVideoTools;
    internal bool HasAi => tools.HasDiffusion;

    static string Decimal(double value) => value.ToString("0.########", CultureInfo.InvariantCulture);
    static string[] Png(string path) => ["-an", "-map_metadata", "-1", "-frames:v", "1", "-c:v", "png",
        "-threads", "3", "-f", "image2", "-update", "1", path];

    internal static FileStream LockSource(string path, MediaStamp? expected = null)
    {
        if (!Path.IsPathFullyQualified(path) || path[1] != ':' || path.AsSpan(2).Contains(':') ||
            new DriveInfo(Path.GetPathRoot(path)!).DriveType == DriveType.Network)
            throw new TrinityException("Choose a regular file on this PC.");
        for (string? item = Path.GetFullPath(path); item != null; item = Path.GetDirectoryName(item))
            if (File.GetAttributes(item).HasFlag(FileAttributes.ReparsePoint))
                throw new TrinityException("Choose a local file without links.");
        var stream = File.Open(path, FileMode.Open, FileAccess.Read, FileShare.Read);
        try
        {
            if (expected is { } stamp)
            {
                if (MediaStamp.Read(stream) != stamp)
                    throw new TrinityException("This source changed. Choose the file again to review it.");
            }
            else MediaLibrary.CheckHandle(stream.SafeFileHandle);
            return stream;
        }
        catch { stream.Dispose(); throw; }
    }

    // Checking a 2 GB model takes seconds, so do it once. The open handle denies writes and
    // replacement for as long as the result of that check is trusted.
    static readonly SemaphoreSlim warmGate = new(1, 1);
    static (string Path, InstalledModel Model, FileStream Handle)? warm;

    async Task<InstalledModel> Prepare(string fileName, CancellationToken ct)
    {
        var chosen = Selected();
        if (chosen == null) throw new TrinityException("Open Models and choose a picture model first.");
        if (chosen.FileName != fileName)
            throw new TrinityException("The selected model changed. Check it in Models, then try again.");
        string path = Path.Combine(models.Folder, chosen.FileName);
        await warmGate.WaitAsync(ct).ConfigureAwait(false);
        try
        {
            if (warm is { } held && held.Path == path && held.Model.Stamp == chosen.Stamp && held.Model.Hash == chosen.Hash)
                return chosen;
            warm?.Handle.Dispose();
            warm = null;
            var locked = LockSource(path);
            try { await models.VerifyAsync(chosen, null, ct).ConfigureAwait(false); }
            catch { locked.Dispose(); throw; }
            warm = (path, chosen, locked);
            return chosen;
        }
        finally { warmGate.Release(); }
    }

    /// <summary>Lets go of the checked model so the Models page can replace or remove files.</summary>
    internal static void ReleaseModel()
    {
        warmGate.Wait();
        try { warm?.Handle.Dispose(); warm = null; }
        finally { warmGate.Release(); }
    }

    // Output and scratch share a volume. A file gets its final name only after it passes inspection.
    internal async Task<RenderResult> Run(RenderPlan input, string outputFolder, IProgress<RenderProgress> progress, CancellationToken ct)
    {
        input.Validate();
        ct.ThrowIfCancellationRequested();
        if (!HasMedia) throw new TrinityException("Trinity's media tools are missing. Open Settings to see what to restore.");
        var clock = Stopwatch.StartNew();
        string id = Guid.NewGuid().ToString("N");
        string ext = input.Still ? ".png" : ".mp4";
        string final = Path.Combine(outputFolder, "Trinity-" + id + "-1" + ext);
        var drive = new DriveInfo(Path.GetPathRoot(final)!);
        if (!Directory.Exists(outputFolder) || drive.AvailableFreeSpace < (256L << 20))
            throw new TrinityException("Trinity needs a local output folder with at least 256 MB free.");
        string scratch = Path.Combine(outputFolder, ".work-" + id);
        string result = Path.Combine(scratch, "finished" + ext);
        var p = input with { Seed = input.Still ? input.Seed ?? RandomNumberGenerator.GetInt32(int.MaxValue) : 0 };

        progress.Report(new("Checking your source"));
        using var locked = p.Source == null ? null : LockSource(p.Source, p.ExpectedSource);
        var original = p.Source == null ? null : await Upscaler.Inspect(tools, p.Source, ct);
        if (original != null && original.Video != (p.Mode == "video-to-video"))
            throw new TrinityException(original.Video ? "This workflow needs a picture, not a video." : "This workflow needs a video, not a picture.");
        if (original?.Video == true && drive.AvailableFreeSpace < locked!.Length + (128L << 20))
            throw new TrinityException("Free up at least the size of your video plus 128 MB first.");

        RenderResult completed;
        bool clean;
        Directory.CreateDirectory(scratch);
        try
        {
            if (p.Still) await Still(p, scratch, result, progress, ct);
            else await Movie(p, original!, scratch, result, progress, ct);
            progress.Report(new("Checking the result", 1));
            var info = await Upscaler.Inspect(tools, result, ct);
            CheckResult(p, original, info);
            ct.ThrowIfCancellationRequested();
            File.Move(result, final, false);
            completed = new(id, final, info, p, DateTime.UtcNow, clock.Elapsed);
        }
        finally
        {
            // Cleanup never undoes a finished file or hides the original error.
            clean = await ClearScratch(scratch);
        }
        return completed with { CleanupPending = !clean };
    }

    static void CheckResult(RenderPlan p, MediaInfo? original, MediaInfo info)
    {
        bool sound = p.EffectiveAudio switch
        {
            Sound.Keep => original is { Video: true, Audio: not "" },
            Sound.Mute => false,
            _ => true
        };
        bool ok = info.Video != p.Still;
        if (p.Still || p.Motion) ok &= info.Width == p.Width && info.Height == p.Height;
        if (p.Motion) ok &= info.Frames == p.TotalFrames;
        if (!p.Still) ok &= info.Audio != "" == sound;
        if (original is { Video: true })
            ok &= info.Width == original.Width && info.Height == original.Height &&
                (original.Frames <= 0 || original.Frames == info.Frames) &&
                (original.Seconds <= 0 || Math.Abs(original.Seconds - info.Seconds) <= .25);
        if (!ok) throw new TrinityException("The result failed its final size, timing or sound check. Your original is unchanged.");
    }

    // Windows may hold a child's last handle briefly after cancellation. Only this job's own folder is touched.
    static async Task<bool> ClearScratch(string scratch)
    {
        for (int attempt = 0; attempt < 8; attempt++)
        {
            if (attempt > 0) await Task.Delay(40 * attempt).ConfigureAwait(false);
            try
            {
                if (File.GetAttributes(scratch).HasFlag(FileAttributes.ReparsePoint)) return false;
                foreach (string file in Directory.GetFiles(scratch)) File.Delete(file);
                Directory.Delete(scratch);
                return true;
            }
            catch (Exception ex) when (ex is DirectoryNotFoundException or FileNotFoundException) { return true; }
            catch (Exception ex) when (ex is IOException or UnauthorizedAccessException) { }
        }
        return false;
    }

    static string Frame(int width, int height, bool fit)
    {
        string dim = $"{width}:{height}";
        return fit
            ? $"scale={dim}:force_original_aspect_ratio=decrease:flags=lanczos,pad={dim}:(ow-iw)/2:(oh-ih)/2:black,setsar=1"
            : $"scale={dim}:force_original_aspect_ratio=increase:flags=lanczos,crop={dim},setsar=1";
    }

    // A framing preview and an edit share this exact filter, so the preview is never a guess.
    static string StillFrame(int width, int height, bool fit) => Frame(width, height, fit) + ",format=rgb24";
    static string PadTo(int width, int height, int w, int h) =>
        width == w && height == h ? "" : $",pad={w}:{h}:(ow-iw)/2:(oh-ih)/2:black";
    internal static string StillFilter(RenderPlan plan, int w, int h) =>
        StillFrame(plan.Width, plan.Height, plan.Fit) + PadTo(plan.Width, plan.Height, w, h);

    static string[] SamplerArgs(string name) => name switch
    {
        "DPM++ 2M" => ["--sampling-method", "dpm++2m", "--scheduler", "karras"],
        "Euler" => ["--sampling-method", "euler"],
        "Heun" => ["--sampling-method", "heun"],
        _ => ["--sampling-method", "euler_a"]
    };

    [GeneratedRegex(@"\|\s*(\d+)/(\d+)\s*-\s*([\d.]+)(it/s|s/it)")]
    private static partial Regex StepLine();

    async Task Still(RenderPlan p, string folder, string result, IProgress<RenderProgress> progress, CancellationToken ct)
    {
        if (Upscaler.Gpu.CurrentCount == 0) progress.Report(new("Waiting for the graphics card"));
        await Upscaler.Gpu.WaitAsync(ct);
        try
        {
            progress.Report(new("Checking the model"));
            var model = await Prepare(p.Model, ct);
            string file = Path.Combine(models.Folder, model.FileName);
            int w = (p.Width + 63) / 64 * 64, h = (p.Height + 63) / 64 * 64;
            bool large = w * h > 786432;
            bool second = large && p.Source == null;
            int First(int side) => second ? Math.Max(64, 64 * (int)Math.Round(12d * side / Math.Max(w, h))) : side;
            int refine = Math.Min(24, p.Steps);
            List<string> args = ["-m", file, "--mmap", "--disable-image-metadata", .. SamplerArgs(p.Sampler),
                "-W", First(w).ToString(), "-H", First(h).ToString(), "-s", p.Seed!.Value.ToString(),
                "--steps", p.Steps.ToString(), "--cfg-scale", Decimal(p.Guidance), "-p", p.FinalPrompt,
                "--preview", "proj", "--preview-path", "preview.png", "--preview-interval", "1", "-o", "result.png"];
            if (large) args.AddRange(["--vae-tiling", "--vae-tile-size", "256", "--vae-tile-overlap", "0.25", "--batched-cfg", "off"]);
            if (second) args.AddRange(["--hires", "--hires-upscaler", "Lanczos", "--hires-denoising-strength", "0.35",
                "--hires-width", w.ToString(), "--hires-height", h.ToString(), "--hires-steps", refine.ToString()]);
            if (p.Seamless) args.Add("--circular");
            if (p.FinalNegative.Length > 0) args.AddRange(["-n", p.FinalNegative]);
            if (p.Source != null)
            {
                progress.Report(new("Preparing your picture"));
                await tools.Encode([.. Upscaler.Input(p.Source), "-vf", StillFilter(p, w, h), .. Png(Path.Combine(folder, "source.png"))], ct);
                args.AddRange(["-i", "source.png", "--strength", Decimal(p.Strength)]);
                if (p.Mask != null)
                {
                    await WriteMask(p, folder, w, h, ct);
                    args.AddRange(["--mask", "mask.png"]);
                }
            }

            progress.Report(new("Loading " + model.Name));
            var steps = new StepReporter(progress, folder, second ? p.Steps + refine : 0, second ? 2 : 1);
            try { await tools.Diffuse(["--backend", "vulkan0", .. args], folder, ct, steps.Line); }
            catch (TrinityException) when (!ct.IsCancellationRequested && !File.Exists(Path.Combine(folder, "result.png")))
            {
                // Finishing on the processor needs far less graphics memory. It is slower but it works.
                progress.Report(new("Low graphics memory. Trying a gentler way"));
                await tools.Diffuse(["--backend", "te=cpu,vae=cpu,diffusion=vulkan0", .. args], folder, ct, steps.Restart().Line);
            }
            var raw = Path.Combine(folder, "result.png");
            var check = await Upscaler.Inspect(tools, raw, ct);
            if (check.Width != w || check.Height != h) throw new TrinityException("The model returned the wrong picture size.");
            progress.Report(new("Finishing", .98));
            string crop = w == p.Width && h == p.Height ? "" : $"crop={p.Width}:{p.Height}";
            if (p.Mask != null)
            {
                // Outside the painted area, every pixel comes from the original.
                await tools.Encode([.. Upscaler.Input(raw), .. Upscaler.Input(Path.Combine(folder, "source.png")),
                    .. Upscaler.Input(Path.Combine(folder, "mask.png")), "-filter_complex",
                    "[0]format=gbrp[new];[1]format=gbrp[old];[2]format=gray,gblur=sigma=5,format=gbrp[area];[old][new][area]maskedmerge" +
                    (crop == "" ? "" : "," + crop) + ",format=rgb24[out]", "-map", "[out]", .. Png(result)], ct);
            }
            else if (crop == "") File.Move(raw, result);
            else await tools.Encode([.. Upscaler.Input(raw), "-vf", crop, .. Png(result)], ct);
        }
        finally { Upscaler.Gpu.Release(); }
    }

    async Task WriteMask(RenderPlan p, string folder, int w, int h, CancellationToken ct)
    {
        string raw = Path.Combine(folder, "painted.png");
        await File.WriteAllBytesAsync(raw, p.Mask!, ct);
        var info = await Upscaler.Inspect(tools, raw, ct);
        if (info.Width != p.Width || info.Height != p.Height)
            throw new TrinityException("The painted area no longer matches the picture size. Paint it again.");
        await tools.Encode([.. Upscaler.Input(raw), "-vf", "format=gray" + PadTo(p.Width, p.Height, w, h), .. Png(Path.Combine(folder, "mask.png"))], ct);
    }

    /// <summary>Reads the engine's own step counter and its rough in-progress picture.</summary>
    sealed class StepReporter(IProgress<RenderProgress> progress, string folder, int knownTotal, int passes)
    {
        int pass, last;
        internal StepReporter Restart() { pass = last = 0; return this; }
        internal void Line(string line)
        {
            if (line.Contains("vae_decode", StringComparison.Ordinal) || line.Contains("sample completed", StringComparison.Ordinal))
            {
                if (pass >= passes || passes == 1 && last > 0) progress.Report(new("Developing the picture", .95));
                return;
            }
            var match = StepLine().Match(line);
            if (!match.Success) return;
            int step = int.Parse(match.Groups[1].Value), count = int.Parse(match.Groups[2].Value);
            if (step <= last || pass == 0) pass++;
            last = step;
            int total = knownTotal > 0 ? knownTotal : count;
            int done = Math.Min(total, passes > 1 && pass > 1 ? total - count + step : step);
            double rate = double.Parse(match.Groups[3].Value, CultureInfo.InvariantCulture);
            double each = match.Groups[4].Value == "it/s" ? (rate > 0 ? 1 / rate : 0) : rate;
            string stage = passes > 1 && pass > 1 ? $"Adding detail  ·  step {step} of {count}" : $"Step {step} of {count}";
            // The first step includes warm-up time, so do not extrapolate from it.
            progress.Report(new(stage, .04 + .9 * done / total, step > 1 ? each * (total - done) + 2 : null, ReadPreview()));
        }
        byte[]? ReadPreview()
        {
            try
            {
                using var file = new FileStream(Path.Combine(folder, "preview.png"), FileMode.Open, FileAccess.Read, FileShare.ReadWrite | FileShare.Delete);
                if (file.Length is < 45 or > 4 << 20) return null;
                var bytes = new byte[file.Length];
                file.ReadExactly(bytes);
                return ValidPng(bytes) ? bytes : null;
            }
            catch (Exception ex) when (ex is IOException or UnauthorizedAccessException) { return null; }
        }
    }

    internal static bool ValidPng(ReadOnlySpan<byte> png) => png.Length >= 45 &&
        BinaryPrimitives.ReadUInt64BigEndian(png) == 0x89504E470D0A1A0AUL &&
        png.Slice(12, 4).SequenceEqual("IHDR"u8) && png.Slice(png.Length - 8, 4).SequenceEqual("IEND"u8);
}
