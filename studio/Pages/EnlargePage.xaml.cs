using System.IO;
using System.Windows;
using System.Windows.Controls;
using System.Windows.Input;
using Trinity.Engine;

namespace Trinity.Pages;

/// <summary>Makes larger copies and shows the difference.</summary>
public partial class EnlargePage : UserControl, IPage
{
    readonly MainWindow window;
    CancellationTokenSource? stop;
    string? source, result;
    MediaInfo? info;
    internal Task Work { get; private set; } = Task.CompletedTask;
    internal bool Busy => stop != null;
    internal string? Result => result;

    internal EnlargePage(MainWindow window) { this.window = window; InitializeComponent(); Refresh(); }
    public void Entered() { }
    public bool Key(Key key, bool ctrl)
    {
        if (ctrl && key == System.Windows.Input.Key.O) ChooseClick(this, new());
        else if (ctrl && key == System.Windows.Input.Key.Enter) GoClick(this, new());
        else if (ctrl && key == System.Windows.Input.Key.S && result != null) _ = window.SaveCopy(result);
        else return false;
        return true;
    }

    void ChooseClick(object sender, RoutedEventArgs e)
    {
        if (window.PickFile("Pictures and videos|*.png;*.jpg;*.jpeg;*.webp;*.mp4;*.mov;*.m4v;*.webm;*.mkv", "Choose a file to enlarge") is { } file) _ = Open(file);
    }

    internal async Task Open(string file)
    {
        if (Busy) { window.Toast("Wait for this enlargement to finish, or stop it first.", true); return; }
        await window.Try(async () =>
        {
            using (await Task.Run(() => Renderer.LockSource(file))) { }
            var found = await Upscaler.InspectAsync(file);
            (source, info, result) = (file, found, null);
            Actions.Children.Clear();
            Welcome.Visibility = Visibility.Collapsed;
            Picture.Visibility = Ui.Show(!found.Video); Video.Visibility = Ui.Show(found.Video);
            Video.Open(found.Video ? file : null, false);
            if (!found.Video) Picture.Show(await Pictures.Full(file));
            (Upscaler.AiAvailable && Upscaler.MaxScale(found, true) > 0 ? Ai : Exact).IsChecked = true;
            Refresh();
        });
    }

    void OptionChanged(object sender, RoutedEventArgs e) { if (IsInitialized) Refresh(); }

    void Refresh()
    {
        bool ai = Ai.IsChecked == true;
        int most = info == null ? 4 : Upscaler.MaxScale(info, ai);
        Ai.IsEnabled = Upscaler.AiAvailable && (info == null || Upscaler.MaxScale(info, true) > 0);
        if (ai && !Ai.IsEnabled) { Exact.IsChecked = true; return; }
        Four.IsEnabled = most >= 4;
        if (Four.IsChecked == true && !Four.IsEnabled) { Two.IsChecked = true; return; }
        int scale = Four.IsChecked == true ? 4 : 2;
        FileName.Text = source == null ? "Nothing chosen" : window.Studio.Name(source, window.Files);
        FileInfoText.Text = info == null ? "" : $"{info.Width} × {info.Height}" + (info.Video ? $"  ·  {Text.Clock(info.Seconds)}" : "");
        Outcome.Text = info == null || most == 0 ? "" : $"{info.Width * scale} × {info.Height * scale}";
        Another.Content = source == null ? "Choose a file" : "Choose another file";
        Hint.Text = info != null && most == 0 ? "This file is already too large to enlarge." : ai ? "Adds believable detail with Real-ESRGAN. Fine textures can change, so compare before you use it."
            : !Upscaler.AiAvailable ? "Sharp, faithful scaling. AI detail needs the Real-ESRGAN model, which is not installed." : info?.Video == true ? "Sharp, faithful scaling with the original sound. AI detail works on pictures only."
            : info?.Alpha == true ? "Sharp, faithful scaling that keeps transparency. AI detail needs a picture without transparency." : "Sharp, faithful scaling. Nothing is invented.";
        Go.IsEnabled = source != null && most > 0 && !Busy;
    }

    void GoClick(object sender, RoutedEventArgs e) { if (Go.IsEnabled) Work = Run(); }
    internal void Stop() => stop?.Cancel();
    void StopClick(object sender, RoutedEventArgs e) { Stage.Text = "Stopping"; Stop(); }

    async Task Run()
    {
        string file = source!;
        int scale = Four.IsChecked == true ? 4 : 2;
        bool ai = Ai.IsChecked == true, video = info!.Video;
        stop = new();
        var token = stop.Token;
        Progress.Visibility = Visibility.Visible;
        Actions.Children.Clear();
        Refresh();
        var progress = new Progress<(double Fraction, string Detail)>(p => { if (token.IsCancellationRequested) return; Bar.Value = p.Fraction; Bar.IsIndeterminate = ai && p.Fraction is > .19 and < .8; Stage.Text = p.Detail.TrimEnd('…'); });
        bool done = await window.Try(async () =>
        {
            string output = Path.Combine(window.Studio.Library.EnsureOutputFolder(), $"Trinity-Enlarged-{scale}x-{Guid.NewGuid().ToString("N")[..12]}{(video ? ".mp4" : ".png")}");
            await Task.Run(() => Upscaler.RunAsync(file, output, scale, ai, progress, token), token);
            result = output;
            if (video) Video.Open(output, false);
            else Picture.Show(await Pictures.Full(output), await Pictures.Full(file), "Original", $"{scale}× {(ai ? "AI detail" : "faithful")}");
        });
        stop.Dispose();
        stop = null;
        Progress.Visibility = Visibility.Collapsed;
        await window.RefreshFiles();
        if (done) { window.FillActions(Actions, result!, true); window.Toast("Enlarged copy saved to your gallery"); }
        Refresh();
    }
}
