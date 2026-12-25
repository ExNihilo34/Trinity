using System.IO;
using Trinity.Engine;

namespace Trinity;

/// <summary>The services that every page shares.</summary>
internal sealed class Studio
{
    internal const string Version = "4.4.1";
    internal string DataFolder { get; }
    internal Settings Settings { get; }
    internal MediaLibrary Library { get; }
    internal ModelLibrary Models { get; }
    internal ModelDownloads Downloads { get; }
    internal Renderer Renderer { get; }
    internal History History { get; }
    internal Pictures Pictures { get; }
    internal RenderQueue Queue { get; }

    /// <param name="data">Where preferences live. Tests pass their own folder.</param>
    /// <param name="library">The folder that holds the Trinity-v… result folders.</param>
    internal Studio(string? data = null, string? library = null,
        Func<RenderPlan, IProgress<RenderProgress>, CancellationToken, Task<RenderResult>>? render = null)
    {
        DataFolder = data ?? Installation.DataFolder;
        Settings = Settings.Load(DataFolder);
        Library = new(library, data == null ? null : Path.Combine(data, "media-library.json"));
        Models = new();
        Downloads = new(Models);
        Renderer = new(null, Models);
        History = new(DataFolder);
        Pictures = new(Renderer);
        Queue = new(render ?? ((plan, progress, ct) => Renderer.Run(plan, Library.EnsureOutputFolder(), progress, ct)));
    }

    /// <summary>The name a person gave it, or what it was made from, or what it is. Never a string of random letters.</summary>
    internal string Name(LibraryFile file)
    {
        if (file.Label.Length > 0) return file.Label;
        if (History.Find(file.Name)?.Recipe is { } recipe)
        {
            string words = recipe.Description.Length > 0 ? recipe.Description : recipe.Effect;
            return words.Length <= 90 ? words : words[..88].TrimEnd() + "…";
        }
        if (file.Name.StartsWith("Trinity-Enlarged-", StringComparison.Ordinal)) return "Enlarged " + (file.Video ? "video" : "picture");
        if (file.Name.StartsWith("Trinity-Frame-", StringComparison.Ordinal)) return "Saved frame";
        return file.Name.StartsWith("Trinity-", StringComparison.Ordinal) && file.Name.Length > 32 ? file.Video ? "Video" : "Picture" : file.Name;
    }

    /// <summary>The same friendly name for a file that may or may not be in the gallery.</summary>
    internal string Name(string path, IEnumerable<LibraryFile> files) => files.FirstOrDefault(f => f.FullPath == path) is { } known ? Name(known) : Path.GetFileName(path);
}
