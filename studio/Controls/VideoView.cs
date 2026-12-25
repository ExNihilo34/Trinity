using System.Windows;
using System.Windows.Automation;
using System.Windows.Controls;
using System.Windows.Input;
using System.Windows.Media;
using System.Windows.Threading;

namespace Trinity;

/// <summary>Plays one local video with a scrubber, loop and sound controls.</summary>
public sealed class VideoView : Grid
{
    readonly MediaElement media = new() { LoadedBehavior = MediaState.Manual, UnloadedBehavior = MediaState.Close, Stretch = Stretch.Uniform, ScrubbingEnabled = true };
    readonly Slider bar = new() { Minimum = 0, Margin = new(12, 0, 12, 0), VerticalAlignment = VerticalAlignment.Center };
    readonly TextBlock clock = new() { VerticalAlignment = VerticalAlignment.Center, FontSize = 12 };
    readonly TextBlock trouble = new() { HorizontalAlignment = HorizontalAlignment.Center, VerticalAlignment = VerticalAlignment.Center, TextWrapping = TextWrapping.Wrap, Visibility = Visibility.Collapsed };
    readonly Button play, sound;
    readonly DispatcherTimer timer = new() { Interval = TimeSpan.FromMilliseconds(100) };
    bool playing, updating;
    internal event Action<double>? Moved;
    internal double Position => media.Position.TotalSeconds;
    internal double Length { get; private set; }
    internal bool Opened { get; private set; }
    internal bool Playing => playing;

    public VideoView()
    {
        RowDefinitions.Add(new());
        RowDefinitions.Add(new() { Height = GridLength.Auto });
        play = Ui.Button(null, "\uE768", Toggle, "IconButton", "Play or pause  ·  Space");
        sound = Ui.Button(null, "\uE767", () => { media.IsMuted = !media.IsMuted; Ui.SetIcon(sound!, media.IsMuted ? "\uE74F" : "\uE767"); }, "IconButton", "Sound on or off");
        clock.FontFamily = (FontFamily)Application.Current.FindResource("Mono");
        AutomationProperties.SetName(bar, "Position in the video");
        var controls = new DockPanel { Margin = new(8, 4, 12, 4), LastChildFill = true };
        DockPanel.SetDock(play, Dock.Left);
        DockPanel.SetDock(sound, Dock.Right);
        DockPanel.SetDock(clock, Dock.Right);
        controls.Children.Add(play); controls.Children.Add(sound); controls.Children.Add(clock); controls.Children.Add(bar);
        var dock = new Border { Style = Ui.Style("Floating"), Child = controls, Margin = new(0, 12, 0, 0), MaxWidth = 900 };
        SetRow(dock, 1);
        Children.Add(media); Children.Add(trouble); Children.Add(dock);
        media.MediaOpened += (_, _) =>
        {
            Opened = true;
            Length = media.NaturalDuration.HasTimeSpan ? media.NaturalDuration.TimeSpan.TotalSeconds : 0;
            bar.Maximum = Math.Max(.1, Length);
            bar.SmallChange = .1;
            _ = Measure(media.Source);
            sound.Visibility = Ui.Show(media.HasAudio);
            Tick();
        };
        media.MediaEnded += (_, _) => { media.Position = TimeSpan.Zero; if (playing) media.Play(); };
        media.MediaFailed += (_, _) =>
        {
            trouble.Text = "Windows can't play this video here. The file itself is fine to save or open in another player.";
            trouble.Visibility = Visibility.Visible;
        };
        media.MouseLeftButtonUp += (_, _) => Toggle();
        bar.ValueChanged += (_, _) => { if (!updating) { media.Position = TimeSpan.FromSeconds(bar.Value); Report(); } };
        timer.Tick += (_, _) => Tick();
        IsVisibleChanged += (_, _) => { if (!IsVisible) Pause(); };
        Focusable = true;
        FocusVisualStyle = null;
        KeyDown += (_, e) => { if (e.Key == Key.Space) { Toggle(); e.Handled = true; } };
    }

    internal void Open(string? file, bool start = true)
    {
        timer.Stop();
        (Opened, playing, Length) = (false, false, 0);
        trouble.Visibility = Visibility.Collapsed;
        media.Close();
        media.Source = file == null ? null : new Uri(file);
        if (file == null) return;
        // Play then pause makes Windows load the first frame.
        media.Play();
        if (start) { playing = true; timer.Start(); } else media.Pause();
        Ui.SetIcon(play, playing ? "\uE769" : "\uE768");
    }

    // Windows rounds the length of short clips down to whole seconds, which hid the end of the scrubber.
    async Task Measure(Uri? source)
    {
        if (source == null) return;
        try
        {
            var info = await Trinity.Engine.Upscaler.InspectAsync(source.LocalPath);
            if (media.Source != source || info.Seconds <= 0) return;
            Length = info.Seconds;
            bar.Maximum = Math.Max(.1, Length);
            Report();
        }
        catch (Exception ex) when (ex is Trinity.Engine.TrinityException or System.IO.IOException or UnauthorizedAccessException) { /* Windows' own figure stays. */ }
    }

    void Tick() { updating = true; bar.Value = Position; updating = false; Report(); }
    void Report() { clock.Text = $"{Text.Clock(Position)} / {Text.Clock(Length)}"; Moved?.Invoke(Position); }
    internal void Pause() { if (playing) Toggle(); }
    internal void Seek(double seconds) { bar.Value = Math.Clamp(seconds, 0, bar.Maximum); }

    internal void Toggle()
    {
        if (media.Source == null) return;
        playing = !playing;
        if (playing) { media.Play(); timer.Start(); } else { media.Pause(); timer.Stop(); Tick(); }
        Ui.SetIcon(play, playing ? "\uE769" : "\uE768");
    }
}
