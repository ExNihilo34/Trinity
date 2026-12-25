using System.IO;
using System.Text.Json;

namespace Trinity;

/// <summary>Preferences and unfinished drafts, kept in one small file on this PC.</summary>
public sealed class Settings : Observable
{
    internal static readonly string[] Modes = ["text-to-image", "image-to-image", "image-to-video", "video-to-video"];
    static readonly JsonSerializerOptions Options = new() { WriteIndented = true };
    bool rain = true, remember = true, chime, phone;
    double thumbs = 210, scale = 1;
    internal static readonly double[] Scales = [.9, 1, 1.15, 1.3, 1.5];

    public bool Rain { get => rain; set => Set(ref rain, value); }
    public bool Remember { get => remember; set => Set(ref remember, value); }
    public bool Chime { get => chime; set => Set(ref chime, value); }
    /// <summary>Off until someone turns it on. A phone still has to pair.</summary>
    public bool Phone { get => phone; set => Set(ref phone, value); }
    public double Thumbs { get => thumbs; set => Set(ref thumbs, double.IsFinite(value) ? Math.Clamp(value, 140, 360) : 210); }
    /// <summary>How large the whole interface is drawn.</summary>
    public double Scale { get => scale; set => Set(ref scale, Scales.Contains(value) ? value : 1); }
    internal void Step(int by) => Scale = Scales[Math.Clamp(Array.IndexOf(Scales, Scale) + by, 0, Scales.Length - 1)];
    public string Mode { get; set; } = Modes[0];
    public double Width { get; set; }
    public double Height { get; set; }
    public bool Maximized { get; set; }
    public Dictionary<string, Draft> Drafts { get; set; } = [];

    string path = "";

    internal static Settings Load(string folder)
    {
        string path = Path.Combine(folder, "studio.json");
        Settings? value = null;
        try
        {
            if (File.Exists(path) && new FileInfo(path).Length < 1 << 20)
                value = JsonSerializer.Deserialize<Settings>(File.ReadAllText(path));
        }
        catch (Exception ex) when (ex is IOException or UnauthorizedAccessException or JsonException or NotSupportedException)
        {
            // Keep the unreadable copy for a person to look at, and start with defaults.
            try { File.Copy(path, path + ".unreadable", true); } catch (Exception e) when (e is IOException or UnauthorizedAccessException) { }
        }
        value ??= new();
        value.path = path;
        if (!Modes.Contains(value.Mode)) value.Mode = Modes[0];
        var saved = value.Drafts ?? [];
        value.Drafts = Modes.ToDictionary(m => m, m => (saved.GetValueOrDefault(m) is { } d && d.Mode == m ? d : Draft.Default(m)).Repair());
        return value;
    }

    internal bool Save()
    {
        string temp = path + ".tmp";
        try
        {
            Directory.CreateDirectory(Path.GetDirectoryName(path)!);
            File.WriteAllText(temp, JsonSerializer.Serialize(this, Options));
            File.Move(temp, path, true);
            return true;
        }
        catch (Exception ex) when (ex is IOException or UnauthorizedAccessException) { return false; }
    }
}
