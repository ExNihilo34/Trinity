using System.Windows;
using System.Windows.Controls;
using System.Windows.Input;
using Trinity.Engine;

namespace Trinity.Pages;

public partial class SettingsPage : UserControl, IPage
{
    readonly MainWindow window;
    internal SettingsPage(MainWindow window)
    {
        this.window = window;
        InitializeComponent();
        DataContext = window.Studio.Settings;
        About.Text = "Trinity " + Studio.Version;
    }

    public void Entered()
    {
        int count = window.Studio.History.Count;
        Folders.Text = $"Results: {window.Studio.Library.OutputFolder}\nNames, drafts and preferences: {window.Studio.DataFolder}\nRemembered settings: {count} result{(count == 1 ? "" : "s")}";
        Forget.IsEnabled = count > 0;
    }
    public bool Key(Key key, bool ctrl) => false;

    void CheckClick(object sender, RoutedEventArgs e) => _ = CheckSetup();
    internal async Task<bool> CheckSetup()
    {
        if (!CheckButton.IsEnabled) return false;
        CheckButton.IsEnabled = false;
        SetupText.Text = "Reading and comparing each tool. This takes a few seconds.";
        Checks.Children.Clear();
        var tools = new MediaTools(Installation.MediaRoot);
        bool all = true;
        async Task Line(string name, string good, Func<Task> check)
        {
            string detail = good;
            bool ok = true;
            try { await Task.Run(check); }
            catch (Exception ex) when (MainWindow.Known(ex)) { (ok, detail) = (false, MainWindow.Explain(ex)); }
            all &= ok;
            var row = new DockPanel { Margin = new(0, 9, 0, 0) };
            row.Children.Add(new TextBlock { Text = ok ? "\uE73E" : "\uE7BA", FontFamily = (System.Windows.Media.FontFamily)FindResource("Symbols"), Foreground = Ui.Brush(ok ? "Good" : "Warn"), Width = 28, VerticalAlignment = VerticalAlignment.Center });
            row.Children.Add(new TextBlock { Text = name, Width = 170, FontWeight = FontWeights.SemiBold });
            row.Children.Add(Ui.Words(detail));
            Checks.Children.Add(row);
        }
        await Line("Video tools", "FFmpeg and FFprobe are ready", tools.CheckVideo);
        await Line("Picture engine", "The local AI engine is unchanged", tools.CheckEngine);
        await Line("Picture model", window.Studio.Renderer.Selected() is { } m ? m.Name + " is chosen" : "", () => window.Studio.Renderer.Selected() == null ? throw new TrinityException("Open Models and choose one.") : Task.CompletedTask);
        await Line("AI detail", "Real-ESRGAN is installed", () => Upscaler.AiAvailable ? Task.CompletedTask : throw new TrinityException("Optional. Faithful enlarging still works without it."));
        await Line("Results folder", "Ready to save", () => { window.Studio.Library.EnsureOutputFolder(); return Task.CompletedTask; });
        SetupText.Text = all ? "Everything is ready." : "Something needs attention.";
        CheckButton.IsEnabled = true;
        return all;
    }

    void ResultsClick(object sender, RoutedEventArgs e) => window.OpenResults();
    void ShortcutsClick(object sender, RoutedEventArgs e) => window.ShowShortcuts();
    async void ForgetClick(object sender, RoutedEventArgs e)
    {
        if (!await window.Ask("Forget remembered settings?", "Your pictures and videos stay, but the gallery can no longer show how they were made.", "Forget", true)) return;
        await window.Try(() => { window.Studio.History.Clear(); return Task.CompletedTask; });
        Entered();
    }
}
