using System.Diagnostics;
using System.Windows;
using System.Windows.Controls;
using System.Windows.Input;
using Trinity.Engine;

namespace Trinity.Pages;

/// <summary>Install, choose, check and remove picture models.</summary>
public partial class ModelsPage : UserControl, IPage
{
    readonly MainWindow window;
    readonly ModelLibrary models;
    readonly ModelDownloads downloads;
    CancellationTokenSource? stop;
    List<ModelOffer> found = [];
    internal bool Busy => stop != null;
    internal Task Work { get; private set; } = Task.CompletedTask;

    internal ModelsPage(MainWindow window)
    {
        this.window = window;
        (models, downloads) = (window.Studio.Models, window.Studio.Downloads);
        InitializeComponent();
    }
    public void Entered() => Fill();
    public bool Key(Key key, bool ctrl) => false;
    internal void Stop() => stop?.Cancel();
    void StopClick(object sender, RoutedEventArgs e) { Stage.Text = "Stopping"; Stop(); }

    internal void Fill()
    {
        Installed.Children.Clear();
        Offers.Children.Clear();
        try
        {
            var inventory = models.Inventory();
            foreach (var model in inventory.Models)
            {
                var buttons = new StackPanel { Orientation = Orientation.Horizontal };
                if (!model.Selected) buttons.Children.Add(Act("Use this", "\uE73E", "Checking " + model.Name, (p, ct) => models.SelectAsync(model, p, ct), model.Name + " is ready"));
                buttons.Children.Add(Act("Check", "\uE9F5", "Checking " + model.Name, (p, ct) => models.VerifyAsync(model, p, ct), model.Name + " is complete and unchanged", "Read the whole file and compare it with its fingerprint"));
                if (model.Source.StartsWith("https://", StringComparison.Ordinal)) buttons.Children.Add(Ui.Button("Page", "\uE8A7", () => Browse(model.Source), "Ghost", model.Source));
                buttons.Children.Add(Ui.Button("Remove", "\uE74D", async () => await Remove(model), "Ghost"));
                Installed.Children.Add(Row(model.Name, $"{Text.Size(model.Size)}{(model.Selected ? "  ·  In use" : "")}", model.Selected, buttons));
            }
            if (inventory.Models.Count == 0) Installed.Children.Add(Row("No models yet", "Download one below, or add a file you already have.", false, new StackPanel()));
            if (inventory.Warning != "") { var warning = Ui.Words(inventory.Warning); warning.Foreground = Ui.Brush("Warn"); Installed.Children.Add(warning); }
            Space.Text = $"{Text.Size(models.FreeBytes)} free on this drive";
            var have = inventory.Models.Select(m => m.Hash).ToHashSet();
            var paused = downloads.Paused();
            foreach (var offer in paused.Concat(found).Concat(ModelDownloads.Catalog).DistinctBy(o => o.Hash).Where(o => !have.Contains(o.Hash))) Offers.Children.Add(Offer(offer));
            if (Offers.Children.Count == 0) Offers.Children.Add(Ui.Words("You have every suggested model."));
        }
        catch (Exception ex) when (MainWindow.Known(ex)) { Installed.Children.Add(Row("Models are unavailable", MainWindow.Explain(ex), false, new StackPanel())); }
    }

    Border Offer(ModelOffer offer)
    {
        long saved = downloads.SavedBytes(offer);
        var buttons = new StackPanel { Orientation = Orientation.Horizontal };
        buttons.Children.Add(Ui.Button("Page", "\uE8A7", () => Browse(offer.Source), "Ghost", offer.Source));
        if (saved > 0) buttons.Children.Add(Ui.Button("Discard", "\uE74D", async () =>
        {
            if (downloads.RecordedPartial(offer) is not { } part || !await window.Ask("Discard this download?", $"This deletes the {Text.Size(saved)} already downloaded.", "Discard", true)) return;
            await window.Try(() => Task.Run(() => downloads.Discard(offer, part)));
            Fill();
        }, "Ghost"));
        var get = Ui.Button(saved > 0 ? "Resume" : "Download", "\uE896", () => { }, saved > 0 ? "" : "");
        get.Click += async (_, _) => await Download(offer, saved);
        get.IsEnabled = !Busy;
        buttons.Children.Add(get);
        return Row(offer.Name, $"{offer.Description.Replace(" • ", "  ·  ")}  ·  {Text.Size(offer.Size)}{(saved > 0 ? $"  ·  {Text.Size(saved)} already here" : "")}", false, buttons);
    }

    async Task Download(ModelOffer offer, long saved)
    {
        if (Busy || !await window.Ask($"Download {offer.Name}?", $"{Text.Size(offer.Size - saved)} from Hugging Face. Read the model page for its terms of use before you download:\n{offer.Terms}", "Download")) return;
        Work = Run("Downloading " + offer.Name, async (p, ct) => { await downloads.DownloadAsync(offer, p, ct); }, offer.Name + " is installed", "Pause");
        await Work;
    }

    static Border Row(string name, string detail, bool active, StackPanel buttons)
    {
        var grid = new Grid();
        grid.ColumnDefinitions.Add(new()); grid.ColumnDefinitions.Add(new() { Width = GridLength.Auto });
        var words = new StackPanel { VerticalAlignment = VerticalAlignment.Center };
        words.Children.Add(new TextBlock { Text = name, FontWeight = FontWeights.SemiBold, FontSize = 14.5, TextTrimming = TextTrimming.CharacterEllipsis });
        var note = Ui.Words(detail); note.Margin = new(0, 3, 16, 0); if (active) note.Foreground = Ui.Brush("Ice");
        words.Children.Add(note);
        foreach (FrameworkElement b in buttons.Children) { b.Margin = new(8, 0, 0, 0); b.VerticalAlignment = VerticalAlignment.Center; }
        Grid.SetColumn(buttons, 1);
        grid.Children.Add(words); grid.Children.Add(buttons);
        var card = new Border { Style = Ui.Style("Card"), Padding = new(20, 14, 14, 14), Margin = new(0, 0, 0, 8), Child = grid };
        if (active) card.BorderBrush = Ui.Brush("Ice");
        return card;
    }

    Button Act(string text, string icon, string stage, Func<IProgress<ModelProgress>, CancellationToken, Task> work, string done, string? tip = null)
    {
        var button = Ui.Button(text, icon, () => { if (!Busy) Work = Run(stage, work, done, "Stop"); }, "", tip);
        button.IsEnabled = !Busy;
        return button;
    }

    async Task Run(string stage, Func<IProgress<ModelProgress>, CancellationToken, Task> work, string done, string stopWord)
    {
        stop = new();
        StopButton.Content = stopWord;
        Ui.SetIcon(StopButton, stopWord == "Pause" ? "\uE769" : "\uE71A");
        Stage.Text = stage; Bar.Value = 0;
        Progress.Visibility = Visibility.Visible;
        Import.IsEnabled = FindButton.IsEnabled = false;
        Fill();
        var token = stop.Token;
        var progress = new Progress<ModelProgress>(p =>
        {
            if (token.IsCancellationRequested) return;
            Bar.Value = p.Total > 0 ? (double)p.Done / p.Total : 0;
            Stage.Text = p.Total > 0 ? $"{stage}  ·  {Text.Size(p.Done)} of {Text.Size(p.Total)}" : stage;
        });
        bool ok = await window.Try(() => Task.Run(() => work(progress, token), token));
        stop.Dispose();
        stop = null;
        Progress.Visibility = Visibility.Collapsed;
        Import.IsEnabled = FindButton.IsEnabled = true;
        if (ok) window.Toast(done);
        Fill();
        window.Create.FillModels();
    }

    async Task Remove(InstalledModel model)
    {
        if (Busy) return;
        if (window.Studio.Queue.Active > 0) { window.Toast("Wait for your renders to finish first.", true); return; }
        if (!await window.Ask($"Remove {model.Name}?", $"This permanently deletes the model file and frees {Text.Size(model.Size)}. Your pictures stay.", "Remove", true)) return;
        await window.Try(() => Task.Run(() => { Renderer.ReleaseModel(); models.Remove(model); }));
        Fill();
        window.Create.FillModels();
    }

    void ImportClick(object sender, RoutedEventArgs e)
    {
        if (!Busy && window.PickFile("Model files|*.safetensors", "Add a Stable Diffusion 1.5 model") is { } file)
            Work = Run("Adding the model", async (p, ct) => { await models.ImportAsync(file, p, ct); }, "The model is installed", "Stop");
    }

    void RepoKey(object sender, KeyEventArgs e) { if (e.Key == System.Windows.Input.Key.Enter) FindClick(sender, new()); }
    async void FindClick(object sender, RoutedEventArgs e)
    {
        if (Busy || string.IsNullOrWhiteSpace(Repo.Text)) return;
        FindButton.IsEnabled = false;
        FindButton.Content = "Looking";
        await window.Try(async () =>
        {
            found = await downloads.FindAsync(Repo.Text.Trim(), default);
            window.Toast(found.Count == 0 ? "That page has no model Trinity can use." : $"Found {found.Count} model file{(found.Count == 1 ? "" : "s")}", found.Count == 0);
        });
        FindButton.Content = "Look";
        FindButton.IsEnabled = true;
        Fill();
    }

    void Browse(string address)
    {
        if (!Uri.TryCreate(address, UriKind.Absolute, out var uri) || uri.Scheme != "https") return;
        try { Process.Start(new ProcessStartInfo(uri.AbsoluteUri) { UseShellExecute = true })?.Dispose(); }
        catch (System.ComponentModel.Win32Exception) { window.Toast("Windows could not open your web browser.", true); }
    }
}
