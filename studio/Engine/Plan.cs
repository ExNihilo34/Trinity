namespace Trinity.Engine;

/// <summary>What the soundtrack of a finished video should be.</summary>
internal enum Sound { Keep, Mute, Track, Score }

/// <summary>An immutable description of one render. The renderer never reads the screen.</summary>
internal sealed record RenderPlan(
    string Mode, string Prompt = "", string Negative = "", string? Source = null,
    int Width = 512, int Height = 512, int? Seed = null, int Steps = 20, double Guidance = 7,
    double Strength = .25, int Frames = 48, int Fps = 24, string Treatment = "Push in",
    bool KeepAudio = true, bool Fit = false, string Model = "")
{
    // Session only. Recipes never contain a file, a mask or a file identity.
    internal MediaStamp? ExpectedSource { get; init; }
    internal byte[]? Mask { get; init; }
    internal string? Track { get; init; }

    internal string Sampler { get; init; } = "Euler a";
    internal string Style { get; init; } = Styles.None;
    internal bool Enhance { get; init; }
    internal bool Seamless { get; init; }
    internal string Travel { get; init; } = "Standard";
    internal bool Loop { get; init; }
    internal double Amount { get; init; } = 1;
    internal bool Steady { get; init; }
    internal Sound Audio { get; init; } = Sound.Keep;

    internal bool Still => Mode is "text-to-image" or "image-to-image";
    internal bool Motion => Mode == "image-to-video";
    internal Sound EffectiveAudio => Audio == Sound.Keep && !KeepAudio ? Sound.Mute : Audio;
    internal int TotalFrames => Motion && Loop ? Frames * 2 - 2 : Frames;
    internal double Seconds => (double)TotalFrames / Fps;
    internal string FinalPrompt => Styles.Compose(Prompt, Style, Enhance);
    internal string FinalNegative => Styles.ComposeNegative(Negative, Style, Enhance);

    internal static readonly string[] Moves =
        ["Push in", "Pull back", "Pan left", "Pan right", "Tilt up", "Tilt down", "Drift", "Hold"];
    internal static readonly string[] Travels = ["Gentle", "Standard", "Bold"];
    internal static readonly string[] Grades =
        ["Cool shadows", "Warm film", "Monochrome", "High contrast", "Soft fade", "Matrix blue", "Teal and amber", "Noir", "Vintage"];
    internal static readonly string[] Samplers = ["DPM++ 2M", "Euler a", "Euler", "Heun"];

    internal static void ValidateSize(int width, int height, bool motion)
    {
        int max = motion ? 1920 : 1536;
        if (width < 64 || height < 64 || width > max || height > max || width % 8 != 0 || height % 8 != 0)
            throw new TrinityException($"Use multiples of 8 from 64 to {max} pixels per side.");
        if (motion && width * height > 2073600)
            throw new TrinityException("Choose at most 2,073,600 pixels per video frame.");
    }

    static void PlainText(string text)
    {
        if (text.TrimStart().StartsWith('-') || text.TrimStart().StartsWith('@') ||
            text.IndexOfAny(['<', '>', '\\', '\0']) >= 0)
            throw new TrinityException("Describe the picture in plain words. Leave out < > \\ and a leading - or @.");
    }

    internal void Validate()
    {
        if (!Protocol.IsMode(Mode) || Mode == "text-to-image" != (Source == null))
            throw new TrinityException(Mode == "video-to-video" ? "Choose a video first." : "Choose a picture first.");
        if (Still)
        {
            if (string.IsNullOrWhiteSpace(Prompt))
                throw new TrinityException("Describe the picture you want first.");
            if (Prompt.Length > 2000 || Negative.Length > 2000)
                throw new TrinityException("Keep each description under 2,000 characters.");
            if (Protocol.Sensitive(Prompt) || Protocol.Sensitive(Negative))
                throw new TrinityException("That looks like a password or key. Keep credentials out of descriptions.");
            PlainText(Prompt);
            PlainText(Negative);
            if (Seed < 0 || Steps is < 1 or > 80 || !double.IsFinite(Guidance) || Guidance is < 0 or > 30 ||
                !double.IsFinite(Strength) || Strength is < .01 or > 1)
                throw new TrinityException("Check the seed, steps, guidance and change amount.");
            if (!Samplers.Contains(Sampler) || !Styles.Names.Contains(Style))
                throw new TrinityException("Choose a listed style and sampler.");
            if (Mask != null && Mode != "image-to-image")
                throw new TrinityException("Choose a picture before painting an area to change.");
        }
        if (Still || Motion) ValidateSize(Width, Height, Motion);
        if (Motion)
        {
            if (!Moves.Contains(Treatment) || !Travels.Contains(Travel) || Frames is < 2 or > 600 || Fps is < 1 or > 60)
                throw new TrinityException("Choose a camera move, 2 to 600 frames and 1 to 60 frames per second.");
            if (Loop && (Frames < 3 || (long)Width * Height * 3 / 2 * Frames > 1_500_000_000))
                throw new TrinityException("Looping needs the whole clip in memory. Choose a shorter clip or a smaller size.");
        }
        if (Mode == "video-to-video" && (!Grades.Contains(Treatment) || !double.IsFinite(Amount) || Amount is < .05 or > 1))
            throw new TrinityException("Choose a color look and an amount from 5% to 100%.");
        if (!Still && Audio == Sound.Track && string.IsNullOrEmpty(Track))
            throw new TrinityException("Choose a music file, or pick another sound option.");
    }
}

/// <summary>Plain-language looks. Each one only adds descriptive words that Settings and tooltips show in full.</summary>
internal static class Styles
{
    internal const string None = "No style";
    internal sealed record Look(string Name, string Words, string Avoid);
    internal static readonly Look[] All =
    [
        new(None, "", ""),
        new("Photo", "natural light photograph, 50mm lens, fine detail, realistic skin and materials", "painting, illustration, cartoon, 3d render"),
        new("Cinematic", "cinematic film still, dramatic lighting, shallow depth of field, anamorphic, color graded", "flat lighting, cartoon"),
        new("Anime", "anime key visual, clean line art, vivid cel shading, detailed background", "photograph, realistic, 3d render"),
        new("Watercolor", "loose watercolor painting, soft washes, textured paper, delicate edges", "photograph, 3d render"),
        new("Oil painting", "oil painting, visible brush strokes, rich pigment, classical composition", "photograph, 3d render"),
        new("3D render", "polished 3d render, soft studio lighting, global illumination, smooth materials", "sketch, painting"),
        new("Neon city", "neon lit cyberpunk scene, rain reflections, blue and magenta glow, night", "daylight, washed out"),
        new("Fantasy", "epic fantasy concept art, volumetric light, intricate detail, sweeping scale", "modern objects"),
        new("Line art", "clean black ink line art on white paper, crisp contours, minimal shading", "color, photograph, blurry"),
        new("Pixel art", "16-bit pixel art, limited palette, crisp pixels, retro game scene", "photograph, blurry, smooth gradient")
    ];
    internal static readonly string[] Names = All.Select(s => s.Name).ToArray();
    internal const string EnhanceWords = "highly detailed, sharp focus, balanced composition";
    internal const string EnhanceAvoid = "lowres, blurry, deformed, bad anatomy, extra fingers, watermark, signature, text, jpeg artifacts";

    static Look Find(string name) => All.FirstOrDefault(s => s.Name == name) ?? All[0];
    static string Join(params string[] parts) =>
        string.Join(", ", parts.Select(p => p.Trim().TrimEnd(',')).Where(p => p.Length > 0));
    internal static string Compose(string prompt, string style, bool enhance) =>
        Join(prompt, Find(style).Words, enhance ? EnhanceWords : "");
    internal static string ComposeNegative(string avoid, string style, bool enhance) =>
        Join(avoid, Find(style).Avoid, enhance ? EnhanceAvoid : "");
}

internal sealed record RenderResult(string Id, string File, MediaInfo Info, RenderPlan Plan, DateTime FinishedUtc, TimeSpan Took)
{
    internal bool CleanupPending { get; init; }
    internal bool Video => Info.Video;
}

/// <summary>A progress update. Fraction is null while the length of a stage is unknown.</summary>
internal sealed record RenderProgress(string Stage, double? Fraction = null, double? SecondsLeft = null, byte[]? Preview = null);
