using System.Windows;
using System.Windows.Controls;
using System.Windows.Input;
using System.Windows.Threading;
using Trinity.Engine;

namespace Trinity.Pages;

/// <summary>Every finished result on this PC, including those from older versions.</summary>
public partial class GalleryPage : UserControl, IPage
{
    const int Batch = 60;
    readonly MainWindow window;
    readonly DispatcherTimer typing = new() { Interval = TimeSpan.FromMilliseconds(180) };
    readonly System.Runtime.CompilerServices.ConditionalWeakTable<LibraryFile, string> index = [];
    readonly System.Collections.ObjectModel.ObservableCollection<Tile> tiles = [];
    List<LibraryFile> matches = [];
    string kind = "all";
    LibraryFile? selected;
    bool filling;
    internal int Matches => matches.Count;
    internal LibraryFile? Selected => selected;
    LibraryFile[] Picked => [.. List.SelectedItems.OfType<Tile>().Select(t => t.File)];

    internal GalleryPage(MainWindow window)
    {
        this.window = window;
        InitializeComponent();
        DataContext = window.Studio.Settings;
        List.ItemsSource = tiles;
        List.AddHandler(ScrollViewer.ScrollChangedEvent, new ScrollChangedEventHandler((_, e) => { if (e.VerticalOffset + e.ViewportHeight * 2 > e.ExtentHeight) More(); }));
        typing.Tick += (_, _) => { typing.Stop(); Filter(); };
        window.FilesChanged += Filter;
        Picture.Clicked += () => Open();
        // A small window keeps two columns of results. A wide one gives the preview more room.
        SizeChanged += (_, e) => { Side.Width = Math.Clamp(e.NewSize.Width * .3, 300, 560); Preview.Height = Side.Width * .8; };
    }

    public void Entered() => Filter();
    public bool Key(Key key, bool ctrl)
    {
        if (ctrl && key == System.Windows.Input.Key.F) { Search.Focus(); Search.SelectAll(); }
        else if (key == System.Windows.Input.Key.F2 && selected != null) RenameClick(this, new());
        else if (ctrl && key == System.Windows.Input.Key.S && selected != null) _ = window.SaveCopy(selected.FullPath);
        else if (key == System.Windows.Input.Key.Enter && List.IsKeyboardFocusWithin) Open();
        else if (key == System.Windows.Input.Key.Delete && List.IsKeyboardFocusWithin && Picked is { Length: > 0 } picked) _ = window.Recycle(picked);
        else return false;
        return true;
    }

    internal void Warn(LibrarySnapshot snapshot)
    {
        Warning.Text = snapshot.SkippedCatalog ? "Your names and favorites could not be read, so they are hidden. Nothing was changed."
            : snapshot.SkippedJavaCatalogs > 0 ? "Some favorites from an older version could not be read." : "";
        Warning.Visibility = Ui.Show(Warning.Text != "");
    }

    void SearchChanged(object sender, TextChangedEventArgs e) { if (!IsInitialized) return; typing.Stop(); typing.Start(); }
    void KindChecked(object sender, RoutedEventArgs e) { kind = (string)((RadioButton)sender).Tag; if (IsInitialized && window != null) Filter(); }

    internal void Find(string text, string show = "all") { Search.Text = text; kind = show; typing.Stop(); Filter(); }

    void Filter()
    {
        if (Visibility != Visibility.Visible) return;
        var search = new LibrarySearch(Search.Text, index);
        matches = window.Files.Where(f => (kind switch { "pictures" => !f.Video, "videos" => f.Video, "favorites" => f.AnyFavorite, _ => true }) &&
            (search.Matches(f) || Search.Text.Trim().Length > 2 && window.Studio.History.Find(f.Name)?.Recipe.Description.Contains(Search.Text.Trim(), StringComparison.CurrentCultureIgnoreCase) == true)).ToList();
        // Keep pictures that are already loaded, so a refresh does not flicker.
        var old = tiles.ToDictionary(t => t.File);
        filling = true;
        var keep = Picked.Select(f => f.FullPath).ToHashSet();
        if (selected != null) keep.Add(selected.FullPath);
        int wanted = Math.Max(Batch, tiles.Count);
        tiles.Clear();
        foreach (var file in matches.Take(wanted)) tiles.Add(old.GetValueOrDefault(file) ?? New(file));
        foreach (var tile in tiles.Where(t => keep.Contains(t.File.FullPath))) List.SelectedItems.Add(tile);
        filling = false;
        ShowPicked();
        int total = window.Files.Count;
        Count.Text = matches.Count == total ? $"{total} result{(total == 1 ? "" : "s")} on this PC" : $"{matches.Count} of {total} shown";
        Empty.Visibility = Ui.Show(matches.Count == 0);
        (EmptyTitle.Text, EmptyText.Text, EmptyButton.Content) = total == 0
            ? ("Nothing here yet", "Pictures and videos you make appear here.", "Create something")
            : ("Nothing matches", "Try another word, or show everything.", "Show everything");
    }

    Tile New(LibraryFile file) => new(file, window.Studio, 420);
    void More() { if (!filling && tiles.Count < matches.Count) foreach (var file in matches.Skip(tiles.Count).Take(Batch).ToArray()) tiles.Add(New(file)); }

    void EmptyClick(object sender, RoutedEventArgs e)
    {
        if (window.Files.Count == 0) { window.Go("Create"); return; }
        Find("");
    }

    void Chosen(object sender, SelectionChangedEventArgs e) { if (!filling) ShowPicked(); }

    void ShowPicked()
    {
        var picked = Picked;
        if (picked.Length == 0) LetGo();
        else if (picked.Length == 1) _ = Show(picked[0]);
        else ShowSeveral(picked);
    }

    // Several results share the actions that make sense for all of them.
    void ShowSeveral(LibraryFile[] files)
    {
        LetGo();
        Side.Visibility = Several.Visibility = Visibility.Visible;
        Several.ItemsSource = List.SelectedItems.OfType<Tile>().Take(4).ToList();
        Picture.Visibility = Video.Visibility = Made.Visibility = RenameButton.Visibility = Visibility.Collapsed;
        ItemName.Text = $"{files.Length} results";
        ItemInfo.Text = Text.Size(files.Sum(f => f.Size)) + " together";
        Actions.Children.Clear();
        void Add(string text, string icon, Func<Task> click) { var button = Ui.Button(text, icon, async () => await click()); button.Margin = new(0, 0, 8, 8); Actions.Children.Add(button); }
        bool all = files.All(f => f.Favorite);
        Add(all ? "Remove favorites" : "Add to favorites", all ? "\uE735" : "\uE734", () => window.Star(!all, files));
        Add("Save copies", "\uE74E", () => window.SaveCopies(files));
        Add("Copy", "\uE8C8", () => window.CopyToClipboard([.. files.Select(f => f.FullPath)]));
        Add("Recycle", "\uE74D", () => window.Recycle(files));
    }

    async Task Show(LibraryFile file)
    {
        bool same = selected?.FullPath == file.FullPath;
        selected = file;
        Side.Visibility = RenameButton.Visibility = Visibility.Visible;
        Several.Visibility = Visibility.Collapsed;
        ItemName.Text = window.Studio.Name(file);
        window.FillActions(Actions, file.FullPath, true);
        var entry = window.Studio.History.Find(file.Name);
        Made.Visibility = Ui.Show(entry != null);
        if (entry?.Recipe is { } r)
        {
            bool still = r.Workflow.EndsWith("image", StringComparison.Ordinal);
            MadeTitle.Text = still ? "Made from" : r.Workflow == "image-to-video" ? "Camera move" : "Color look";
            MadeWords.Text = still ? r.Description : r.Effect;
            MadeHow.Text = still ? $"{(r.Style == Styles.None ? "" : r.Style + "  ·  ")}{r.Steps} steps  ·  seed {r.Seed}  ·  {Text.Duration(entry.Seconds)}" : $"Made in {Text.Duration(entry.Seconds)}";
        }
        if (same) return;
        ItemInfo.Text = $"{Text.When(file.ModifiedUtc)}  ·  {Text.Size(file.Size)}";
        Picture.Visibility = Ui.Show(!file.Video);
        Video.Visibility = Ui.Show(file.Video);
        Video.Open(file.Video ? file.FullPath : null, false);
        await window.Try(async () =>
        {
            var image = file.Video ? null : await Pictures.Full(file.FullPath);
            var info = await Upscaler.InspectAsync(file.FullPath);
            if (selected != file) return;
            if (image != null) Picture.Show(image);
            ItemInfo.Text = $"{info.Width} × {info.Height}{(info.Video ? "  ·  " + Text.Clock(info.Seconds) : "")}  ·  {Text.Size(file.Size)}  ·  {Text.When(file.ModifiedUtc)}";
        });
    }

    internal void LetGo()
    {
        selected = null;
        Side.Visibility = Several.Visibility = Visibility.Collapsed;
        Several.ItemsSource = null;
        Video.Open(null);
        Picture.Show(null);
    }

    void Opened(object sender, MouseButtonEventArgs e) { if (e.OriginalSource is DependencyObject d && ItemsControl.ContainerFromElement(List, d) is ListBoxItem) Open(); }
    void Open() { if (selected != null) { Video.Pause(); window.ShowViewer(matches, Math.Max(0, matches.IndexOf(selected))); } }

    async void RenameClick(object sender, RoutedEventArgs e)
    {
        if (selected is not { } file || await window.AskText("Name this result", "A name you will recognize", file.Label, "Save name") is not { } name) return;
        await window.Try(async () => { await Task.Run(() => window.Studio.Library.Update(file, file.Favorite, name)); });
        await window.RefreshFiles();
    }

    void AgainClick(object sender, RoutedEventArgs e) { if (selected != null && window.Studio.History.Find(selected.Name) is { } entry) window.Create.UseSettings(entry.Recipe); }
}
