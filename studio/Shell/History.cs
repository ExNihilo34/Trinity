using System.IO;
using System.Text.Json;
using Trinity.Engine;

namespace Trinity;

/// <summary>Remembers the description and settings behind each result. It never stores source file names.</summary>
internal sealed class History
{
    internal sealed record Entry(string File, DateTime Finished, double Seconds, Recipe Recipe);
    const int MaximumLine = 32768, MaximumFile = 32 << 20;
    readonly string path;
    readonly Dictionary<string, Entry> entries = new(StringComparer.OrdinalIgnoreCase);
    internal int Count => entries.Count;
    internal int Skipped { get; private set; }

    internal History(string folder)
    {
        path = Path.Combine(folder, "history.jsonl");
        try
        {
            if (!File.Exists(path) || new FileInfo(path).Length > MaximumFile) return;
            foreach (string line in File.ReadLines(path))
            {
                // One damaged line must not hide the rest.
                try
                {
                    if (line.Length is 0 or > MaximumLine) continue;
                    if (JsonSerializer.Deserialize<Entry>(line, Recipe.Options) is { File: not null, Recipe: not null } entry)
                    {
                        entry.Recipe.Check();
                        entries[entry.File] = entry;
                    }
                }
                catch (Exception ex) when (ex is JsonException or TrinityException or NotSupportedException) { Skipped++; }
            }
        }
        catch (Exception ex) when (ex is IOException or UnauthorizedAccessException) { }
    }

    /// <summary>Descriptions used before, newest first.</summary>
    internal IEnumerable<Recipe> Descriptions() => entries.Values.OrderByDescending(e => e.Finished).Select(e => e.Recipe)
        .Where(r => r.Description.Length > 0).DistinctBy(r => r.Description, StringComparer.CurrentCultureIgnoreCase);

    internal Entry? Find(string file) => entries.GetValueOrDefault(Path.GetFileName(file));

    internal bool Add(RenderResult result)
    {
        try
        {
            var entry = new Entry(Path.GetFileName(result.File), result.FinishedUtc, Math.Round(result.Took.TotalSeconds, 1), Recipe.From(result.Plan));
            Directory.CreateDirectory(Path.GetDirectoryName(path)!);
            File.AppendAllText(path, JsonSerializer.Serialize(entry, Recipe.Compact) + "\n");
            entries[entry.File] = entry;
            return true;
        }
        catch (Exception ex) when (ex is IOException or UnauthorizedAccessException or TrinityException) { return false; }
    }

    internal void Clear()
    {
        File.Delete(path);
        entries.Clear();
    }
}
