using System.Security.Cryptography;
using System.Text.Json.Serialization;
using Trinity.Engine;

namespace Trinity;

/// <summary>Everything typed or chosen for one workflow. Each workflow keeps its own draft.</summary>
public sealed class Draft : Observable
{
    public string Mode { get; init; } = "text-to-image";
    string prompt = "", avoid = "", sampler = "DPM++ 2M", style = Styles.None, move = "Push in", travel = "Standard", look = "Cool shadows", audio = "Keep";
    int width = 768, height = 512, steps = 22, seed, count = 1, fps = 24;
    double guidance = 7, strength = .45, length = 4, amount = 1;
    bool enhance = true, seamless, seedLocked, fit, loop, steady;
    string? source, track;

    public string Prompt { get => prompt; set => Set(ref prompt, value ?? ""); }
    public string Avoid { get => avoid; set => Set(ref avoid, value ?? ""); }
    public int Width { get => width; set => Set(ref width, value); }
    public int Height { get => height; set => Set(ref height, value); }
    public int Steps { get => steps; set => Set(ref steps, value); }
    public int Seed { get => seed; set => Set(ref seed, value); }
    public bool SeedLocked { get => seedLocked; set => Set(ref seedLocked, value); }
    public int Count { get => count; set => Set(ref count, Math.Clamp(value, 1, 8)); }
    public double Guidance { get => guidance; set => Set(ref guidance, Math.Round(value, 1)); }
    public double Strength { get => strength; set => Set(ref strength, Math.Round(value, 2)); }
    public string Sampler { get => sampler; set => Set(ref sampler, value ?? sampler); }
    public string Style { get => style; set => Set(ref style, value ?? style); }
    public bool Enhance { get => enhance; set => Set(ref enhance, value); }
    public bool Seamless { get => seamless; set => Set(ref seamless, value); }
    public bool Fit { get => fit; set => Set(ref fit, value); }
    public string Move { get => move; set => Set(ref move, value ?? move); }
    public string Travel { get => travel; set => Set(ref travel, value ?? travel); }
    public double Length { get => length; set => Set(ref length, Math.Round(value * 2) / 2); }
    public int Fps { get => fps; set => Set(ref fps, value); }
    public bool Loop { get => loop; set => Set(ref loop, value); }
    public string Look { get => look; set => Set(ref look, value ?? look); }
    public double Amount { get => amount; set => Set(ref amount, Math.Round(value, 2)); }
    public bool Steady { get => steady; set => Set(ref steady, value); }
    public string Audio { get => audio; set => Set(ref audio, value ?? audio); }

    // A chosen file, painted area or music track lasts for this session only.
    [JsonIgnore] public string? Source { get => source; set => Set(ref source, value); }
    [JsonIgnore] public string? Track { get => track; set => Set(ref track, value); }
    [JsonIgnore] internal MediaStamp? Stamp { get; set; }
    [JsonIgnore] internal MediaInfo? Info { get; set; }

    internal static Draft Default(string mode) => mode switch
    {
        "image-to-video" => new() { Mode = mode, Width = 1280, Height = 720, Audio = "Mute" },
        "video-to-video" => new() { Mode = mode },
        "image-to-image" => new() { Mode = mode, Enhance = true },
        _ => new() { Mode = mode }
    };

    internal void NewSeed() => Seed = RandomNumberGenerator.GetInt32(int.MaxValue);

    internal RenderPlan Plan(string model, byte[]? mask = null, int offset = 0) => new(
        Mode, Prompt.Trim(), Avoid.Trim(), Mode == "text-to-image" ? null : Source, Width, Height,
        Mode.EndsWith("image", StringComparison.Ordinal) ? (int)(((long)Seed + offset) % int.MaxValue) : 0,
        Steps, Guidance, Strength, Math.Clamp((int)Math.Round(Length * Fps), 2, 600), Fps,
        Mode == "image-to-video" ? Move : Look, true, Fit, model)
    {
        ExpectedSource = Mode == "text-to-image" ? null : Stamp, Mask = mask, Track = Track, Sampler = Sampler, Style = Style,
        Enhance = Enhance, Seamless = Seamless, Travel = Travel, Loop = Loop, Amount = Amount, Steady = Steady,
        Audio = Enum.TryParse<Sound>(Audio, out var sound) ? sound : Sound.Mute
    };

    /// <summary>Brings back saved settings. The current source file stays as it is.</summary>
    internal void Apply(RenderPlan p)
    {
        if (p.Still)
        {
            (Prompt, Avoid, Steps, Guidance, Sampler, Style) = (p.Prompt, p.Negative, p.Steps, p.Guidance, p.Sampler, p.Style);
            (Enhance, Seamless, Strength, Seed, SeedLocked) = (p.Enhance, p.Seamless, p.Strength, p.Seed ?? 0, true);
        }
        if (p.Still || p.Motion) (Width, Height, Fit) = (p.Width, p.Height, p.Fit);
        if (p.Motion) (Move, Travel, Fps, Length, Loop) = (p.Treatment, p.Travel, p.Fps, (double)p.Frames / p.Fps, p.Loop);
        if (p.Mode == "video-to-video") (Look, Amount, Steady) = (p.Treatment, p.Amount, p.Steady);
        if (!p.Still) Audio = p.EffectiveAudio.ToString();
    }

    /// <summary>A saved file can be edited by hand, so bring every value back into range.</summary>
    internal Draft Repair()
    {
        var clean = Default(Mode);
        if (Prompt.Length > 2000) Prompt = Prompt[..2000];
        if (Avoid.Length > 2000) Avoid = Avoid[..2000];
        int max = Mode == "image-to-video" ? 1920 : 1536;
        if (Width < 64 || Width > max || Width % 8 != 0 || Height < 64 || Height > max || Height % 8 != 0) (Width, Height) = (clean.Width, clean.Height);
        Steps = Math.Clamp(Steps, 1, 80);
        Guidance = double.IsFinite(Guidance) ? Math.Clamp(Guidance, 0, 30) : clean.Guidance;
        Strength = double.IsFinite(Strength) ? Math.Clamp(Strength, .05, 1) : clean.Strength;
        Amount = double.IsFinite(Amount) ? Math.Clamp(Amount, .05, 1) : 1;
        Length = double.IsFinite(Length) ? Math.Clamp(Length, 1, 20) : clean.Length;
        if (Fps is not (12 or 24 or 25 or 30 or 60)) Fps = 24;
        if (Seed < 0) Seed = 0;
        if (!RenderPlan.Samplers.Contains(Sampler)) Sampler = clean.Sampler;
        if (!Styles.Names.Contains(Style)) Style = clean.Style;
        if (!RenderPlan.Moves.Contains(Move)) Move = clean.Move;
        if (!RenderPlan.Travels.Contains(Travel)) Travel = clean.Travel;
        if (!RenderPlan.Grades.Contains(Look)) Look = clean.Look;
        if (!Enum.TryParse<Sound>(Audio, out _) || Audio == "Track" || Mode == "image-to-video" && Audio == "Keep") Audio = clean.Audio;
        return this;
    }
}
