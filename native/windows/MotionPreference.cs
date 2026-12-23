using System.IO;

namespace TrinityNative;

/// <summary>Only an explicit click writes the single, non-personal animation preference.</summary>
internal static class MotionPreference
{
    static string Location(string? root)
    {
        root ??= Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData), "Trinity");
        if (Directory.Exists(root) && File.GetAttributes(root).HasFlag(FileAttributes.ReparsePoint))
            throw new IOException();
        string path = Path.Combine(root, "code-rain.txt");
        if (File.Exists(path) && (File.GetAttributes(path).HasFlag(FileAttributes.ReparsePoint) ||
                                  new FileInfo(path).Length > 8))
            throw new IOException();
        return path;
    }

    internal static bool IsPaused(string? root = null)
    {
        try
        {
            string path = Location(root);
            return File.Exists(path) && File.ReadAllText(path) == "paused";
        }
        catch (Exception error) when (error is IOException or UnauthorizedAccessException) { return false; }
    }

    internal static bool Save(bool paused, string? root = null)
    {
        try
        {
            string path = Location(root);
            Directory.CreateDirectory(Path.GetDirectoryName(path)!);
            string temp = path + "." + Guid.NewGuid().ToString("N");
            using (var file = new FileStream(temp, FileMode.CreateNew, FileAccess.Write, FileShare.None))
                file.Write(paused ? "paused"u8 : "on"u8);
            try { File.Move(temp, path, true); }
            finally { File.Delete(temp); }
            return true;
        }
        catch (Exception error) when (error is IOException or UnauthorizedAccessException) { return false; }
    }
}
