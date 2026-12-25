using System.IO;
using System.Windows;
using System.Windows.Controls;
using System.Windows.Input;
using Trinity.Engine;

namespace Trinity.Pages;

/// <summary>Saves exact full-size frames from a video.</summary>
public partial class FramesPage : UserControl, IPage
{
    readonly MainWindow window;
    string? source;
    MediaInfo? info;
    bool saving;
    double at;
    internal string? Result { get; private set; }
    internal FramesPage(MainWindow window)
    {
        this.window = window;
        InitializeComponent();
        Video.Moved += seconds => { at = seconds; Moment.Text = Text.Clock(seconds); };
        Refresh();
    }
    public void Entered() { }
    public bool Key(Key key, bool ctrl)
    {
        if (ctrl && key == System.Windows.Input.Key.O) ChooseClick(this, new());
        else if (ctrl && key == System.Windows.Input.Key.Enter) SaveClick(this, new());
        else return false;
        return true;
    }

    void ChooseClick(object sender, RoutedEventArgs e) { if (window.PickFile(MainWindow.VideoFilter, "Choose a video") is { } file) _ = Open(file); }

    internal Task<bool> Open(string file) => window.Try(async () =>
    {
        using (await Task.Run(() => Renderer.LockSource(file))) { }
        var found = await Upscaler.InspectAsync(file);
        if (!found.Video) throw new TrinityException("Choose a video to save frames from.");
        (source, info, at) = (file, found, 0);
        Welcome.Visibility = Visibility.Collapsed;
        Video.Visibility = Visibility.Visible;
        Video.Open(file, false);
        Refresh();
    });

    double Step => info is { Frames: > 0, Seconds: > 0 } ? info.Seconds / info.Frames : 1d / 30;
    void Refresh()
    {
        FileName.Text = source == null ? "Nothing chosen" : Path.GetFileName(source);
        Info.Text = info == null ? "" : $"{info.Width} × {info.Height}  ·  {Text.Clock(info.Seconds)}" + (info.Frames > 0 ? $"  ·  {info.Frames} frames" : "");
        Another.Content = source == null ? "Choose a video" : "Choose another video";
        Save.IsEnabled = Back.IsEnabled = Ahead.IsEnabled = source != null && !saving;
    }
    void Move(double seconds) { Video.Pause(); Video.Seek(seconds); }
    void BackClick(object sender, RoutedEventArgs e) => Move(at - Step);
    void AheadClick(object sender, RoutedEventArgs e) => Move(at + Step);
    void SaveClick(object sender, RoutedEventArgs e) { if (Save.IsEnabled) { Video.Pause(); _ = SaveAt(at); } }

    internal async Task<bool> SaveAt(double seconds)
    {
        saving = true;
        Refresh();
        bool done = await window.Try(async () =>
        {
            string output = Path.Combine(window.Studio.Library.EnsureOutputFolder(), $"Trinity-Frame-{Guid.NewGuid().ToString("N")[..12]}.png");
            // The very last instant has no picture after it, so stay one frame inside the video.
            double moment = Math.Clamp(seconds, 0, Math.Max(0, info!.Seconds - Step));
            await Task.Run(() => window.Studio.Renderer.FrameAt(source!, moment, output, default));
            Result = output;
            Picture.Show(await Pictures.Full(output));
            Picture.Visibility = SavedTitle.Visibility = Visibility.Visible;
        });
        saving = false;
        Refresh();
        if (!done) return false;
        await window.RefreshFiles();
        window.FillActions(Actions, Result!, true);
        window.Toast("Frame saved to your gallery");
        return true;
    }
}
