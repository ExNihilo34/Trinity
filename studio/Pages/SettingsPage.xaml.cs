using System.Windows;
using System.Windows.Controls;
using System.Windows.Input;
using System.Windows.Threading;
using Trinity.Engine;

namespace Trinity.Pages;

public partial class SettingsPage : UserControl, IPage
{
    readonly MainWindow window;
    readonly DispatcherTimer countdown = new() { Interval = TimeSpan.FromSeconds(1) };
    DateTime codeEnds;
    internal SettingsPage(MainWindow window)
    {
        this.window = window;
        InitializeComponent();
        DataContext = window.Studio.Settings;
        About.Text = "Trinity " + Studio.Version;
        countdown.Tick += (_, _) => ShowCountdown();
        var s = window.Studio.Settings;
        foreach (double size in Trinity.Settings.Scales)
        {
            var choice = new RadioButton { Content = $"{size:0%}", GroupName = "Scale", Style = Ui.Style("Segment"), IsChecked = s.Scale == size };
            System.Windows.Automation.AutomationProperties.SetName(choice, $"Size {size:0%}");
            choice.Checked += (_, _) => s.Scale = size;
            s.PropertyChanged += (_, e) => { if (e.PropertyName == nameof(s.Scale)) choice.IsChecked = s.Scale == size; };
            Scales.Children.Add(choice);
        }
    }

    public void Entered()
    {
        int count = window.Studio.History.Count;
        Folders.Text = $"Results: {window.Studio.Library.OutputFolder}\nNames, drafts and preferences: {window.Studio.DataFolder}\nRemembered settings: {count} result{(count == 1 ? "" : "s")}";
        Forget.IsEnabled = count > 0;
        ShowPhone();
    }

    // Phone link
    async void PhoneClick(object sender, RoutedEventArgs e) => await SwitchPhone(PhoneSwitch.IsChecked == true);
    internal async Task SwitchPhone(bool on, bool thisPcOnly = false, int port = Phone.PhoneLink.Port)
    {
        PhoneSwitch.IsEnabled = false;
        bool ok = await window.Try(async () =>
        {
            if (on) await window.Phone.Start(thisPcOnly, port); else await window.Phone.Stop();
        });
        // A busy port should not switch the choice off for good, but a click that failed should show as off.
        if (ok || IsVisible) window.Studio.Settings.Phone = on && ok;
        PhoneSwitch.IsEnabled = true;
        HideCode();
        ShowPhone();
    }

    void ShowPhone()
    {
        bool on = window.Phone.Running;
        PhoneSwitch.IsChecked = on;
        PhonePanel.Visibility = Ui.Show(on);
        if (!on) return;
        window.Phone.Phones.Changed -= PhonesChanged;
        window.Phone.Phones.Changed += PhonesChanged;
        PhoneAddresses.Children.Clear();
        var addresses = Phone.PhoneLink.Addresses();
        foreach (var (address, tailscale) in addresses)
        {
            var row = new StackPanel { Orientation = Orientation.Horizontal, Margin = new(0, 2, 0, 2) };
            row.Children.Add(new TextBox { Text = address, IsReadOnly = true, Background = System.Windows.Media.Brushes.Transparent, BorderThickness = default, Padding = default, MinHeight = 0, Width = 150, FontFamily = (System.Windows.Media.FontFamily)FindResource("Mono"), FontSize = 15, Foreground = Ui.Brush("Ice") });
            row.Children.Add(Ui.Words(tailscale ? "Tailscale, works anywhere" : "Home network"));
            PhoneAddresses.Children.Add(row);
        }
        if (addresses.Length == 0) PhoneAddresses.Children.Add(Ui.Words("This PC is not connected to a network."));
        PhoneList.Children.Clear();
        foreach (var phone in window.Phone.Phones.Phones)
        {
            var row = new DockPanel { Margin = new(0, 8, 0, 0) };
            var remove = Ui.Button("Remove", "\uE74D", () => window.Phone.Phones.Remove(phone.Id), "Ghost", $"Remove {phone.Name}");
            DockPanel.SetDock(remove, Dock.Right);
            row.Children.Add(remove);
            var words = new StackPanel { VerticalAlignment = VerticalAlignment.Center };
            words.Children.Add(new TextBlock { Text = phone.Name, FontWeight = FontWeights.SemiBold });
            words.Children.Add(Ui.Words("Paired " + Text.When(phone.Added)));
            row.Children.Add(words);
            PhoneList.Children.Add(row);
        }
    }

    void PhonesChanged() => Dispatcher.InvokeAsync(() =>
    {
        int before = PhoneList.Children.Count;
        ShowPhone();
        if (PhoneList.Children.Count > before) { HideCode(); window.Toast("Phone paired"); }
    });

    void PairClick(object sender, RoutedEventArgs e)
    {
        (CodeText.Text, codeEnds) = window.Phone.Phones.NewCode();
        CodeCard.Visibility = Visibility.Visible;
        PairButton.Content = "New code";
        ShowCountdown();
        countdown.Start();
    }

    void ShowCountdown()
    {
        double left = (codeEnds - DateTime.UtcNow).TotalSeconds;
        if (left <= 0) { HideCode(); return; }
        CodeNote.Text = $"Works once, for the next {Text.Duration(left)}.";
    }

    void HideCode()
    {
        countdown.Stop();
        CodeCard.Visibility = Visibility.Collapsed;
        CodeText.Text = "";
        PairButton.Content = "Pair a phone";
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
