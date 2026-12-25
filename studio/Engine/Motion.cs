using System.Buffers.Binary;
using System.IO;

namespace Trinity.Engine;

internal sealed partial class Renderer
{
    /// <summary>A camera move across a still picture. This is not AI motion and the app says so.</summary>
    static string MotionFilter(RenderPlan p)
    {
        int frames = p.Frames;
        // Ease in and out so the move starts and stops gently.
        string raw = $"(on/{frames - 1})", t = $"({raw}*{raw}*(3-2*{raw}))";
        string depth = p.Travel switch { "Gentle" => "0.10", "Bold" => "0.34", _ => "0.18" };
        string zoom = p.Treatment switch
        {
            "Push in" => $"1+{depth}*{t}", "Pull back" => $"1+{depth}*(1-{t})", "Hold" => "1", "Drift" => $"1+{depth}*(0.6+0.4*{t})",
            _ => "1+" + depth
        };
        string x = p.Treatment switch
        {
            "Pan left" => $"(iw-iw/zoom)*(1-{t})", "Pan right" => $"(iw-iw/zoom)*{t}", "Drift" => $"(iw-iw/zoom)*(0.2+0.6*{t})", _ => "(iw-iw/zoom)/2"
        };
        string y = p.Treatment switch
        {
            "Tilt up" => $"(ih-ih/zoom)*(1-{t})", "Tilt down" => $"(ih-ih/zoom)*{t}", "Drift" => $"(ih-ih/zoom)*(0.7-0.4*{t})", _ => "(ih-ih/zoom)/2"
        };
        // zoompan moves in whole pixels. Working on an enlarged frame hides the steps.
        int scale = Math.Clamp(6000 / Math.Max(p.Width, p.Height), 2, 4);
        return Frame(p.Width, p.Height, p.Fit) + $",scale=iw*{scale}:ih*{scale}:flags=bicubic," +
            $"zoompan=z='{zoom}':x='{x}':y='{y}':d={frames}:s={p.Width}x{p.Height}:fps={p.Fps},setsar=1";
    }

    static string LoopFilter(int frames) =>
        $",split[out][back];[back]trim=start_frame=1:end_frame={frames - 1},reverse,setpts=PTS-STARTPTS[home];[out][home]concat=n=2:v=1";

    internal static string Grade(string name) => name switch
    {
        "Cool shadows" => "colorbalance=rs=-0.08:bs=0.16:bm=0.06",
        "Warm film" => "colorbalance=rm=0.10:bm=-0.08:rh=0.05,eq=saturation=1.08",
        "Monochrome" => "hue=s=0,eq=contrast=1.07",
        "High contrast" => "eq=contrast=1.22:saturation=1.12",
        "Soft fade" => "eq=contrast=0.86:brightness=0.04:saturation=0.8",
        "Matrix blue" => "colorbalance=rs=-0.22:gs=-0.02:bs=0.26:rm=-0.14:bm=0.14,eq=contrast=1.14:saturation=0.9",
        "Teal and amber" => "colorbalance=rs=-0.14:gs=0.03:bs=0.12:rh=0.12:bh=-0.10,eq=contrast=1.08:saturation=1.1",
        "Noir" => "hue=s=0,eq=contrast=1.38:brightness=-0.03,vignette=PI/4.6",
        "Vintage" => "colorbalance=rs=0.09:bs=-0.02:rh=0.07:bh=-0.13,eq=contrast=0.92:saturation=0.78,vignette=PI/5.5",
        _ => throw new TrinityException("Choose a named color look.")
    };

    static string GradeFilter(RenderPlan p)
    {
        string look = p.Amount >= .995 ? Grade(p.Treatment) :
            $"format=gbrp,split[plain][copy];[copy]{Grade(p.Treatment)},format=gbrp[look];[look][plain]blend=all_mode=normal:all_opacity={Decimal(p.Amount)}";
        return (p.Steady ? "deshake=rx=32:ry=32," : "") + look;
    }

    async Task Movie(RenderPlan p, MediaInfo media, string folder, string result, IProgress<RenderProgress> progress, CancellationToken ct)
    {
        if (media.Video && (media.Width % 2 != 0 || media.Height % 2 != 0 || (long)media.Width * media.Height > 33177600))
            throw new TrinityException("Choose a video with even width and height, up to 8K.");
        double duration = p.Motion ? p.Seconds : media.Seconds;
        List<string> args = [.. Upscaler.Input(p.Source!)];
        FileStream? music = null;
        try
        {
            string[] sound = ["-an"];
            switch (p.EffectiveAudio)
            {
                case Sound.Keep when media.Audio != "":
                    sound = ["-map", "0:a:0", "-c:a", media.Audio == "aac" ? "copy" : "aac"];
                    break;
                case Sound.Track or Sound.Score:
                    string track = p.Track ?? "";
                    if (p.EffectiveAudio == Sound.Score)
                    {
                        progress.Report(new("Composing the music"));
                        track = Path.Combine(folder, "score.wav");
                        await Task.Run(() => Score.Write(track, duration, p.Prompt, ct), ct);
                    }
                    music = LockSource(track);
                    await Soundtrack.Check(tools, track, ct);
                    double fade = Math.Min(1.5, duration / 4);
                    args.AddRange(["-stream_loop", "-1", .. Soundtrack.Input(track)]);
                    sound = ["-map", "1:a:0", "-c:a", "aac", "-b:a", "192k", "-ac", "2", "-ar", "48000",
                        "-af", $"afade=t=in:d={Decimal(Math.Min(.4, fade))},afade=t=out:st={Decimal(duration - fade)}:d={Decimal(fade)},atrim=duration={Decimal(duration)}"];
                    break;
            }
            string stage = p.Motion ? "Moving the camera" : "Coloring your video";
            progress.Report(new(stage, .02));
            string filter = (p.Motion ? MotionFilter(p) + (p.Loop ? LoopFilter(p.Frames) : "") : GradeFilter(p)) + ",format=yuv420p";
            string[] count = p.Motion ? ["-frames:v", p.TotalFrames.ToString()] : [];
            await tools.Encode([.. args, "-map", $"0:{media.Track}", .. sound, "-map_metadata", "-1", "-map_chapters", "-1",
                "-vf", filter, .. count, "-fps_mode", "passthrough", "-c:v", "libx264", "-preset", "fast", "-crf", "17",
                "-threads", "5", "-movflags", "+faststart", "-f", "mp4", result], ct, seconds =>
                {
                    if (duration > 0) progress.Report(new(stage, Math.Clamp(seconds / duration, .02, .97)));
                });
        }
        finally { music?.Dispose(); }
    }

    // Framing does not depend on the description, the model or the amount of change.
    internal async Task<byte[]> FramingPreview(string source, int width, int height, bool fit, CancellationToken ct, MediaStamp? expected = null)
    {
        ct.ThrowIfCancellationRequested();
        RenderPlan.ValidateSize(width, height, false);
        if (!HasMedia) throw new TrinityException("Trinity's media tools are missing. Open Settings to see what to restore.");
        using var limit = CancellationTokenSource.CreateLinkedTokenSource(ct);
        limit.CancelAfter(TimeSpan.FromSeconds(30));
        try
        {
            using var held = LockSource(source, expected);
            var media = await Upscaler.Inspect(tools, source, limit.Token).ConfigureAwait(false);
            if (media.Video) throw new TrinityException("Choose a still picture to preview the framing.");
            return await PreviewPng(source, media.Track, StillFrame(width, height, fit), limit.Token, (width, height)).ConfigureAwait(false);
        }
        catch (OperationCanceledException) when (!ct.IsCancellationRequested)
        {
            throw new TrinityException("The preview took too long. Try a smaller picture.");
        }
        catch (Exception ex) when (ex is IOException or UnauthorizedAccessException)
        {
            ct.ThrowIfCancellationRequested();
            throw new TrinityException("Trinity can't read this picture. Check the file and free disk space, then try again.");
        }
    }

    async Task<byte[]> PreviewPng(string source, int track, string filter, CancellationToken ct, (int Width, int Height)? expected = null)
    {
        ct.ThrowIfCancellationRequested();
        var scratch = Directory.CreateTempSubdirectory("Trinity-proof-");
        string path = Path.Combine(scratch.FullName, "frame.png");
        try
        {
            await tools.Encode([.. Upscaler.Input(source), "-map", $"0:{track}", "-vf", filter, .. Png(path)], ct).ConfigureAwait(false);
            byte[] png = await File.ReadAllBytesAsync(path, ct).ConfigureAwait(false);
            if (png.Length > 16777216 || !ValidPng(png)) throw new TrinityException("This frame can't be previewed. Try opening the source again.");
            int width = BinaryPrimitives.ReadInt32BigEndian(png.AsSpan(16)), height = BinaryPrimitives.ReadInt32BigEndian(png.AsSpan(20));
            if (width is < 1 or > 1536 || height is < 1 or > 1536 || expected.HasValue && expected.Value != (width, height))
                throw new TrinityException("The preview has an unexpected size. Check your output size.");
            return png;
        }
        finally
        {
            File.Delete(path);
            scratch.Delete();
        }
    }

    /// <summary>The first and last frame of a move, or one frame before and after a color look.</summary>
    internal async Task<(byte[] Before, byte[] After)> Proof(RenderPlan plan, CancellationToken ct)
    {
        plan = plan with { Audio = Sound.Mute };
        plan.Validate();
        if (plan.Still) throw new TrinityException("Choose a camera move or a color look first.");
        using var locked = LockSource(plan.Source!, plan.ExpectedSource);
        var media = await Upscaler.Inspect(tools, plan.Source!, ct);
        if (media.Video == plan.Motion) throw new TrinityException(plan.Motion ? "This workflow needs a picture." : "This workflow needs a video.");
        Task<byte[]> Shot(bool after)
        {
            string filter = plan.Motion ? MotionFilter(plan with { Frames = 2 }) + (after ? @",select=eq(n\,1)" : "")
                : after ? GradeFilter(plan with { Steady = false }) : "null";
            return PreviewPng(plan.Source!, media.Track, filter +
                ",format=yuv420p,scale='min(1440,iw)':'min(1440,ih)':force_original_aspect_ratio=decrease:flags=lanczos", ct);
        }
        var before = Shot(false);
        var end = Shot(true);
        await Task.WhenAll(before, end);
        return (await before, await end);
    }

    /// <summary>Saves the exact full-size frame at a moment in a video.</summary>
    internal async Task FrameAt(string source, double seconds, string output, CancellationToken ct)
    {
        using var input = LockSource(source);
        var media = await Upscaler.Inspect(tools, source, ct);
        if (!media.Video || !double.IsFinite(seconds) || seconds < 0 || seconds >= media.Seconds ||
            !Path.GetExtension(output).Equals(".png", StringComparison.OrdinalIgnoreCase))
            throw new TrinityException("Choose a moment inside the video.");
        string temp = Path.Combine(Path.GetDirectoryName(output)!, ".frame-" + Guid.NewGuid().ToString("N") + ".png");
        try
        {
            await tools.Encode(["-ss", Decimal(seconds), .. Upscaler.Input(source), "-map", $"0:{media.Track}", .. Png(temp)], ct);
            var still = await Upscaler.Inspect(tools, temp, ct);
            if (still.Width != media.Width || still.Height != media.Height) throw new TrinityException("The captured frame has an unexpected size.");
            ct.ThrowIfCancellationRequested();
            File.Move(temp, output, false);
        }
        finally { if (File.Exists(temp)) File.Delete(temp); }
    }

    /// <summary>A quick preview of one moment, scaled for the screen.</summary>
    internal async Task<byte[]> FramePreview(string source, double seconds, CancellationToken ct)
    {
        using var input = LockSource(source);
        var scratch = Directory.CreateTempSubdirectory("Trinity-frame-");
        string path = Path.Combine(scratch.FullName, "frame.png");
        try
        {
            await tools.Encode(["-ss", Decimal(Math.Max(0, seconds)), .. Upscaler.Input(source), "-map", "0:v:0", "-vf",
                "scale='min(1280,iw)':'min(1280,ih)':force_original_aspect_ratio=decrease", .. Png(path)], ct).ConfigureAwait(false);
            return await File.ReadAllBytesAsync(path, ct).ConfigureAwait(false);
        }
        finally { File.Delete(path); scratch.Delete(); }
    }
}
