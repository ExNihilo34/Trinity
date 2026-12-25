using System.IO;

namespace Trinity.Engine;

/// <summary>Finds the one folder that holds the image engine, models, media tools and saved results.</summary>
internal static class Installation
{
    internal const string Release = "Trinity-v2.81.0";

    // Resolve one location for the whole session. Never mix the engine from one
    // installation with another installation's models, output or media tools.
    internal static string Find(string sibling, params string[] localDirectories)
    {
        string parent = Path.GetFullPath(sibling);
        static bool Complete(string path) =>
            File.Exists(Path.Combine(path, Release, "bin", "ffmpeg.exe")) &&
            File.Exists(Path.Combine(path, Release, "bin", "ffprobe.exe"));
        if (Complete(parent)) return parent;
        foreach (string local in localDirectories)
        {
            if (!Path.IsPathFullyQualified(local) || local.StartsWith(@"\\") || local.StartsWith("//")) continue;
            var installed = Path.GetFullPath(Path.Combine(local, "Programs", "Oracle"));
            if (Complete(installed)) return installed;
        }
        return parent;
    }

    internal static string Root { get; } = Find(
        Path.Combine(AppContext.BaseDirectory, ".."),
        Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData),
        Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.UserProfile), "AppData", "Local"));

    internal static string MediaRoot => Path.Combine(Root, Release);

    /// <summary>Labels, history and preferences. Shared by every version of the desktop app.</summary>
    internal static string DataFolder => Path.Combine(
        Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData), "Trinity");
}
