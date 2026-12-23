using System.Windows.Media.Imaging;
using TrinityNative.Core;

namespace TrinityNative;

/// <summary>
/// One in-memory workspace per window. A workflow owns its source and text. A renderer owns
/// its numeric settings. Moving between modes never carries over a different input or route.
/// </summary>
internal sealed class StudioWorkspace
{
    internal static readonly string[] Workflows =
        ["text-to-image", "image-to-image", "image-to-video", "video-to-video"];

    readonly Draft[] editors = Enumerable.Range(0, Workflows.Length).Select(i => new Draft(i)).ToArray();
    readonly Draft?[] previous = new Draft?[Workflows.Length];
    readonly List<HistoryEntry> history = [];
    internal IReadOnlyList<HistoryEntry> Results => history;
    internal int Mode { get; private set; }
    internal Draft Current => editors[Mode];
    internal Draft this[int index] => editors[index];
    internal bool CanSwap => previous[Mode] != null;

    internal Draft Activate(int index)
    {
        ArgumentOutOfRangeException.ThrowIfNegative(index);
        ArgumentOutOfRangeException.ThrowIfGreaterThanOrEqual(index, editors.Length);
        Mode = index;
        return Current;
    }

    internal void Replace(int index, Draft draft)
    {
        if (draft.Workflow != index) throw new ArgumentException("Draft belongs to a different workflow.");
        if (editors[index].HasEdits) previous[index] = editors[index];
        Update(index,draft);
    }

    internal void Update(int index, Draft draft)
    {
        if (draft.Workflow != index) throw new ArgumentException("Draft belongs to a different workflow.");
        editors[index] = draft;
    }

    internal bool Swap()
    {
        if (previous[Mode] is not { } prior) return false;
        previous[Mode] = Current;
        editors[Mode] = prior;
        return true;
    }

    internal string? AddResult(NativeResult result, MediaStamp stamp, BitmapSource? original)
    {
        history.Insert(0, new(result, stamp, original == null ? null : new(original)));
        if (history.Count <= 40) return null;
        string expired = history[^1].Result.Job.Id;
        history.RemoveAt(history.Count - 1);
        return expired;
    }

    internal HistoryEntry GetResult(string id)
    {
        var item = history.Find(entry => entry.Result.Job.Id == id);
        if (item == null || MainWindow.Stamp(item.Result.File) != item.Stamp)
            throw new TrinityException("This result changed or moved. Find the saved file in Files.");
        return item;
    }
}

// History can compare against the exact preview used at submission. It must never substitute
// another selection at the same path, nor retain 40 full-size private images in memory.
internal sealed record HistoryEntry(NativeResult Result, MediaStamp Stamp,
                                    WeakReference<BitmapSource>? Original)
{
    internal BitmapSource? ComparisonFor(Draft current) =>
        Original != null && Original.TryGetTarget(out var image) &&
        ReferenceEquals(image, current.SourcePreview) && current.File == Result.Plan.Source ? image : null;
}

internal sealed class Draft(int workflow)
{
    internal int Workflow { get; } = workflow;
    internal string Text = "", Avoid = "", Seed = "", Steps = "20", Cfg = "7", Frames = "33", Fps = "12",
        Segments = "1", File = "", Width = "512", Height = "512";
    internal Soundtrack? Track;
    internal int Renderer = 3, Choice, Count = 1, Size = workflow == 2 ? 1 : 0, Sound;
    internal double Strength = workflow == 1 ? 25 : workflow == 3 ? 80 : 35;
    internal bool Fit, Keep = true, Restricted = true, Stabilize = true, Advanced;
    internal Job? Origin;
    internal LibraryFile? LibrarySource;
    internal BitmapSource? SourcePreview;
    internal string Checkpoint = "";
    internal MediaStamp? SourceStamp;
    internal MediaStamp? ExpectedSource=>LibrarySource is {} item ? MediaStamp.From(item) : SourceStamp;
    internal (int Width,int Height)? SourceSize;

    sealed record Tuning(int Size, string Width, string Height, string Steps, string Cfg,
                         string Frames, string Fps, string Segments, double Strength);
    Dictionary<int, Tuning> settings = [];

    internal Draft Fork()
    {
        // All other references are immutable values or frozen previews shared in memory.
        var draft = (Draft)MemberwiseClone();
        draft.settings = new(settings);
        return draft;
    }

    internal void ChangeRenderer(int target)
    {
        if (target == Renderer) return;
        settings[Renderer] = new(Size, Width, Height, Steps, Cfg, Frames, Fps, Segments, Strength);
        Renderer = target;
        if (!settings.TryGetValue(target, out var preset))
        {
            // Camera segments, full-video grades and AI redraws have different constraints.
            // Start a new renderer at safe defaults without losing a user's last choice.
            var defaults = new Draft(Workflow);
            Size = defaults.Size;
            Width = defaults.Width;
            Height = defaults.Height;
            Steps = defaults.Steps;
            Cfg = defaults.Cfg;
            Frames = defaults.Frames;
            Fps = defaults.Fps;
            Segments = defaults.Segments;
            Strength = target == 1 ? 80 : Workflow == 1 ? 25 : 35;
            return;
        }
        Size = preset.Size;
        Width = preset.Width;
        Height = preset.Height;
        Steps = preset.Steps;
        Cfg = preset.Cfg;
        Frames = preset.Frames;
        Fps = preset.Fps;
        Segments = preset.Segments;
        Strength = preset.Strength;
    }

    internal bool HasEdits => Text.Length != 0 || Avoid.Length != 0 || File.Length != 0 || Origin != null ||
        Seed.Length != 0 || Track != null || Steps != "20" || Cfg != "7" || Choice != 0 ||
        Fit || !Keep || Count != 1 || Width != "512" || Height != "512" || Size != (Workflow == 2 ? 1 : 0) ||
        Fps != "12" || Frames != "33" || Segments != "1" || Sound != 0 || Checkpoint.Length > 0 ||
        Renderer != 3 || settings.Count > 0 || !Stabilize || !Restricted ||
        Strength != (Workflow == 1 ? 25 : Workflow == 3 ? 80 : 35);
}
