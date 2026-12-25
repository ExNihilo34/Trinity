using System.Diagnostics;
using System.ComponentModel;
using System.IO;
using System.Runtime.InteropServices;
using System.Windows;
using System.Windows.Automation;
using System.Windows.Automation.Peers;
using System.Windows.Controls;
using System.Windows.Input;
using System.Windows.Interop;
using System.Windows.Media;
using System.Windows.Media.Animation;
using System.Windows.Shell;
using System.Windows.Threading;
using Microsoft.Win32;
using Trinity.Engine;
using Trinity.Pages;

namespace Trinity;

/// <summary>The shell: navigation, messages, questions and everything pages do for each other.</summary>
public partial class MainWindow : Window
{
    internal const string PictureFilter = "Pictures|*.png;*.jpg;*.jpeg;*.webp";
    internal const string VideoFilter = "Videos|*.mp4;*.mov;*.m4v;*.webm;*.mkv";
    internal Studio Studio { get; }
    internal CreatePage Create { get; }
    internal GalleryPage Gallery { get; }
    internal EnlargePage Enlarge { get; }
    internal FramesPage Frames { get; }
    internal ModelsPage Models { get; }
    internal SettingsPage Settings { get; }
    internal Phone.PhoneLink Phone { get; }
    internal string Page { get; private set; } = "";
    internal IReadOnlyList<LibraryFile> Files { get; private set; } = [];
    internal event Action? FilesChanged;
    readonly DispatcherTimer save = new() { Interval = TimeSpan.FromSeconds(1) };
    readonly Dictionary<string, (RadioButton Rail, UserControl View)> pages;
    IInputElement? returnFocus;
    Action? dismiss;
    bool closing;

    internal MainWindow(Studio studio)
    {
        Studio = studio;
        InitializeComponent();
        Phone = new(this);
        Create = new(this); Gallery = new(this); Enlarge = new(this); Frames = new(this); Models = new(this); Settings = new(this);
        pages = new()
        {
            ["Create"] = (RailCreate, Create), ["Gallery"] = (RailGallery, Gallery), ["Enlarge"] = (RailEnlarge, Enlarge),
            ["Frames"] = (RailFrames, Frames), ["Models"] = (RailModels, Models), ["Settings"] = (RailSettings, Settings)
        };
        foreach (var page in pages.Values) { page.View.Visibility = Visibility.Collapsed; Pages.Children.Add(page.View); }
        var s = studio.Settings;
        var area = SystemParameters.WorkArea;
        // Fill a good part of an ultrawide screen without covering it.
        (Width, Height) = s.Width > 0 && s.Height > 0
            ? (Math.Clamp(s.Width, MinWidth, Math.Max(MinWidth, area.Width)), Math.Clamp(s.Height, MinHeight, Math.Max(MinHeight, area.Height)))
            : (Math.Clamp(area.Width * .72, 1180, 2300), Math.Clamp(area.Height * .88, 720, 1300));
        if (s.Maximized) WindowState = WindowState.Maximized;
        save.Tick += (_, _) => SaveNow();
        s.PropertyChanged += (_, e) => { SaveSoon(); if (e.PropertyName == nameof(s.Scale)) Magnify(); };
        foreach (var draft in s.Drafts.Values) draft.PropertyChanged += (_, _) => SaveSoon();
        studio.Queue.Finished += Finished;
        studio.Queue.Changed += ShowActivity;
        StateChanged += (_, _) => Frame();
        SourceInitialized += (_, _) => Frame();
        SizeChanged += (_, _) => Magnify();
        PreviewKeyDown += Keys;
        Closing += OnClosing;
        Loaded += async (_, _) => { await RefreshFiles(); if (s.Phone && !App.UnderTest) await Settings.SwitchPhone(true); };
        Closed += (_, _) => _ = Phone.DisposeAsync();
        AllowDrop = true;
        Drop += Dropped;
        Go("Create");
    }

    // A maximized window extends past the screen edge by the size of its border.
    void Frame()
    {
        bool max = WindowState == WindowState.Maximized;
        Root.Margin = max ? new Thickness(7) : default;
        MaxButton.Content = max ? "\uE923" : "\uE922";
    }

    // Everything grows together. The layout never gets less room than the smallest window gives it.
    void Magnify()
    {
        double size = Math.Min(Studio.Settings.Scale, Math.Max(1, Math.Min(ActualWidth / MinWidth, ActualHeight / MinHeight)));
        if (Root.LayoutTransform is ScaleTransform old && old.ScaleX == size) return;
        Root.LayoutTransform = new ScaleTransform(size, size);
        System.Windows.Shell.WindowChrome.GetWindowChrome(this).CaptionHeight = 38 * size;
    }

    // Navigation
    void RailChecked(object sender, RoutedEventArgs e) { if (pages != null) Go((string)((RadioButton)sender).Tag); }
    internal void Go(string name)
    {
        if (Page == name) return;
        Page = name;
        // Good news about the last page is old news here. Problems stay until they are read.
        foreach (var old in Toasts.Children.OfType<Border>().Where(t => t.Tag == null).ToArray()) Toasts.Children.Remove(old);
        foreach (var (key, page) in pages) page.View.Visibility = Ui.Show(key == name);
        pages[name].Rail.IsChecked = true;
        // Below the workflow switch on Create, level with the window buttons elsewhere. Never over a title.
        Toasts.Margin = name == "Create" ? new(92, 58, 450, 0) : new(92, 2, 150, 0);
        var view = pages[name].View;
        if (IsLoaded) Ui.Rise(view, 8);
        if (view is IPage target) target.Entered();
    }

    void Keys(object sender, KeyEventArgs e)
    {
        bool ctrl = Keyboard.Modifiers == ModifierKeys.Control;
        if (e.Key == Key.Escape && Overlay.Visibility == Visibility.Visible) { dismiss?.Invoke(); e.Handled = true; return; }
        if (Overlay.Visibility == Visibility.Visible) return;
        string? page = !ctrl ? null : e.Key switch { Key.D1 => "Create", Key.D2 => "Gallery", Key.D3 => "Enlarge", Key.D4 => "Frames", Key.D5 => "Models", Key.D6 => "Settings", _ => null };
        if (page != null) Go(page);
        else if (ctrl && e.Key == Key.K) ShowPalette();
        else if (ctrl && e.Key == Key.J) ShowQueue();
        else if (ctrl && e.Key is Key.OemPlus or Key.Add) Studio.Settings.Step(1);
        else if (ctrl && e.Key is Key.OemMinus or Key.Subtract) Studio.Settings.Step(-1);
        else if (ctrl && e.Key is Key.D0 or Key.NumPad0) Studio.Settings.Scale = 1;
        else if (e.Key == Key.F1) ShowShortcuts();
        else if (e.Key == Key.F6) { Go("Settings"); _ = Settings.CheckSetup(); }
        else if (e.Key == Key.F5) _ = RefreshFiles();
        else if (pages[Page].View is IPage view && view.Key(e.Key, ctrl)) { }
        else return;
        e.Handled = true;
    }

    // Files
    internal async Task RefreshFiles()
    {
        try
        {
            var snapshot = await Task.Run(() => Studio.Library.ScanWithStatus());
            Files = snapshot.Files;
            Gallery.Warn(snapshot);
        }
        catch (Exception ex) when (Known(ex)) { Toast(Explain(ex), true); }
        FilesChanged?.Invoke();
    }

    internal static bool Known(Exception ex) => ex is TrinityException or IOException or UnauthorizedAccessException or System.Runtime.InteropServices.ExternalException;
    internal static string Explain(Exception ex) => ex is TrinityException ? ex.Message : "Windows could not read or save that file. Check that it is not open elsewhere and that the disk has space.";

    async void Finished(RenderJob job)
    {
        if (job.State == JobState.Done && job.Result is { } result)
        {
            if (Studio.Settings.Remember && !Studio.History.Add(result))
                Toast("The result is saved, but its settings could not be remembered.", true);
            job.Picture = await Studio.Pictures.Thumbnail(result.File, File.GetLastWriteTimeUtc(result.File), 640);
            await RefreshFiles();
            if (Studio.Queue.Active == 0) Flash();
            if (Studio.Settings.Chime) System.Media.SystemSounds.Asterisk.Play();
            if (Page != "Create" || Create.Mode != job.Plan.Mode) Toast(job.Kind + " finished", false, "Show", () => { Go("Create"); Create.ShowJob(job); });
            if (result.CleanupPending) Toast(Renderer.CleanupWarning, true);
        }
        else if (job.State == JobState.Failed) Toast(job.Stage, true);
        Create.JobFinished(job);
    }

    // The taskbar button fills as a render goes along, so Trinity can stay in the background.
    RenderJob? watched;
    void Measure(object? sender, PropertyChangedEventArgs? e)
    {
        Taskbar.ProgressState = watched == null ? TaskbarItemProgressState.None : watched.Measured ? TaskbarItemProgressState.Normal : TaskbarItemProgressState.Indeterminate;
        Taskbar.ProgressValue = watched?.Fraction ?? 0;
    }

    // Flashes the taskbar button once when everything is finished and another window is in front.
    void Flash()
    {
        var handle = new WindowInteropHelper(this).Handle;
        if (!IsActive && handle != 0) FlashWindow(handle, true);
    }
    [DllImport("user32.dll")] static extern bool FlashWindow(nint window, bool invert);

    void ShowActivity()
    {
        if (watched != Studio.Queue.Current)
        {
            if (watched != null) watched.PropertyChanged -= Measure;
            watched = Studio.Queue.Current;
            if (watched != null) watched.PropertyChanged += Measure;
            Measure(null, null);
        }
        int active = Studio.Queue.Active;
        Title = active == 0 ? "Trinity" : $"Trinity  ·  {active} rendering";
        RailQueue.Visibility = Ui.Show(Studio.Queue.Jobs.Count > 0);
        RailQueue.DataContext = Studio.Queue.Current;
        RailQueue.Content = active == 0 ? "Queue" : active == 1 ? "1 to go" : $"{active} to go";
        AutomationProperties.SetName(RailQueue, active == 0 ? "Queue" : $"Queue, {active} to go");
    }

    /// <summary>Runs a file action and explains any problem in plain words.</summary>
    internal async Task<bool> Try(Func<Task> action)
    {
        try { await action(); return true; }
        catch (OperationCanceledException) { return false; }
        catch (Exception ex) when (Known(ex)) { Toast(Explain(ex), true); return false; }
    }

    internal string? PickFile(string filter, string title)
    {
        var dialog = new OpenFileDialog { Filter = filter, Title = title, CheckFileExists = true };
        return dialog.ShowDialog(this) == true ? dialog.FileName : null;
    }

    internal async Task SaveCopy(string file)
    {
        string ext = Path.GetExtension(file);
        var dialog = new SaveFileDialog { FileName = Path.GetFileName(file), DefaultExt = ext, Filter = $"{ext.TrimStart('.').ToUpperInvariant()} file|*{ext}", OverwritePrompt = false, Title = "Save a copy" };
        if (dialog.ShowDialog(this) != true) return;
        await Try(async () => { await MediaCopy.Save(file, dialog.FileName, default); Toast("Copy saved", false, "Show in folder", () => Reveal(dialog.FileName)); });
    }

    internal void Reveal(string file)
    {
        if (!File.Exists(file)) { Toast("That file has moved. Refresh the gallery.", true); return; }
        Process.Start(new ProcessStartInfo(Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.Windows), "explorer.exe"), $"/select,\"{file}\"") { UseShellExecute = false })?.Dispose();
    }

    internal async Task CopyToClipboard(params string[] files)
    {
        await Try(async () =>
        {
            var data = new DataObject();
            data.SetFileDropList([.. files]);
            if (files.Length == 1 && Upscaler.IsPicture(files[0]) && await Pictures.Full(files[0]) is { } image) data.SetImage(image);
            Clipboard.SetDataObject(data, true);
            Toast("Copied. Paste it anywhere.");
        });
    }

    internal async Task SaveCopies(LibraryFile[] files, string? folder = null)
    {
        if (folder == null)
        {
            var dialog = new OpenFolderDialog { Title = $"Save {files.Length} copies in" };
            if (dialog.ShowDialog(this) != true) return;
            folder = dialog.FolderName;
        }
        await Try(async () =>
        {
            foreach (var file in files)
            {
                string name = Path.GetFileNameWithoutExtension(file.Name), ext = Path.GetExtension(file.Name), target = Path.Combine(folder, file.Name);
                for (int i = 2; File.Exists(target); i++) target = Path.Combine(folder, $"{name} ({i}){ext}");
                await MediaCopy.Save(file.FullPath, target, default);
            }
            Toast($"{files.Length} copies saved", false, "Show in folder", () => Reveal(Path.Combine(folder, files[0].Name)));
        });
    }

    internal async Task Recycle(params LibraryFile[] files)
    {
        string what = files.Length == 1 ? $"“{Studio.Name(files[0])}” leaves your gallery. You can bring it back" : $"{files.Length} results leave your gallery. You can bring them back";
        if (!await Ask("Move to the Recycle Bin?", what + " from the Windows Recycle Bin.", "Move to Recycle Bin", true)) return;
        await Try(async () =>
        {
            foreach (var file in files) Studio.Library.Validate(file);
            Gallery.LetGo();
            foreach (var file in files)
            {
                Create.LetGo(file.FullPath);
                await Task.Run(() => Microsoft.VisualBasic.FileIO.FileSystem.DeleteFile(file.FullPath,
                    Microsoft.VisualBasic.FileIO.UIOption.OnlyErrorDialogs, Microsoft.VisualBasic.FileIO.RecycleOption.SendToRecycleBin, Microsoft.VisualBasic.FileIO.UICancelOption.ThrowException));
            }
            Toast("Moved to the Recycle Bin");
        });
        await RefreshFiles();
    }

    internal async Task Star(bool on, params LibraryFile[] files)
    {
        await Try(async () => { await Task.Run(() => { foreach (var file in files.Where(f => f.Favorite != on)) Studio.Library.Update(file, on, file.Label); }); });
        await RefreshFiles();
    }

    /// <summary>The same actions follow a result wherever it is shown.</summary>
    internal void FillActions(Panel panel, string file, bool words, Action? leave = null)
    {
        panel.Children.Clear();
        void Add(string text, string icon, Action click)
        {
            var button = words ? Ui.Button(text, icon, click) : Ui.Button(null, icon, click, "IconButton", text);
            if (words) button.Margin = new(0, 0, 8, 8);
            panel.Children.Add(button);
        }
        var item = Files.FirstOrDefault(f => f.FullPath == file);
        if (item != null) Add(item.Favorite ? "Remove favorite" : "Add to favorites", item.Favorite ? "\uE735" : "\uE734", async () => await Star(!item.Favorite, item));
        if (Upscaler.IsPicture(file))
        {
            if (Studio.History.Find(file)?.Recipe is { Workflow: "text-to-image" } recipe) Add("Make four more like this", "\uE710", () => { leave?.Invoke(); Go("Create"); Create.MoreLike(recipe); });
            Add("Edit this picture", "\uE70F", () => { leave?.Invoke(); Create.Use(file, "image-to-image"); });
            Add("Animate", "\uE805", () => { leave?.Invoke(); Create.Use(file, "image-to-video"); });
        }
        else
        {
            Add("Color this video", "\uE790", () => { leave?.Invoke(); Create.Use(file, "video-to-video"); });
            Add("Save a frame", "\uE8B2", () => { leave?.Invoke(); Go("Frames"); _ = Frames.Open(file); });
        }
        Add("Enlarge", "\uE740", () => { leave?.Invoke(); Go("Enlarge"); _ = Enlarge.Open(file); });
        Add("Save a copy", "\uE74E", async () => await SaveCopy(file));
        Add("Copy", "\uE8C8", async () => await CopyToClipboard(file));
        Add("Show in folder", "\uE8B7", () => Reveal(file));
        if (words && item != null) Add("Recycle", "\uE74D", async () => await Recycle(item));
    }

    void Dropped(object sender, DragEventArgs e)
    {
        if (e.Data.GetData(DataFormats.FileDrop) is not string[] { Length: > 0 } files || Overlay.Visibility == Visibility.Visible) return;
        e.Handled = true;
        string file = files[0];
        if (file.EndsWith(".trinity.json", StringComparison.OrdinalIgnoreCase)) { Go("Create"); Create.OpenRecipe(file); }
        else if (!Upscaler.IsPicture(file) && !Upscaler.IsVideo(file)) Toast("Drop a picture, a video or a Trinity recipe.", true);
        else if (Page == "Enlarge") _ = Enlarge.Open(file);
        else if (Page == "Frames" && Upscaler.IsVideo(file)) _ = Frames.Open(file);
        else Create.Use(file, Upscaler.IsVideo(file) ? "video-to-video" : Create.Mode == "image-to-video" ? "image-to-video" : "image-to-image");
    }

    // Preferences
    internal void SaveSoon() { save.Stop(); save.Start(); }
    internal bool SaveNow()
    {
        save.Stop();
        var s = Studio.Settings;
        s.Maximized = WindowState == WindowState.Maximized;
        if (!RestoreBounds.IsEmpty) (s.Width, s.Height) = (RestoreBounds.Width, RestoreBounds.Height);
        return s.Save();
    }

    // Messages and questions
    internal void Toast(string text, bool bad = false, string? action = null, Action? run = null)
    {
        var row = new StackPanel { Orientation = Orientation.Horizontal };
        row.Children.Add(new TextBlock { Text = bad ? "\uE7BA" : "\uE73E", FontFamily = (FontFamily)FindResource("Symbols"), FontSize = 16, Foreground = Ui.Brush(bad ? "Warn" : "Good"), VerticalAlignment = VerticalAlignment.Center, Margin = new(0, 0, 12, 0) });
        row.Children.Add(new TextBlock { Text = text, TextWrapping = TextWrapping.Wrap, MaxWidth = 520, VerticalAlignment = VerticalAlignment.Center });
        var card = new Border { Style = Ui.Style("Floating"), Background = Ui.Brush("Raised"), Padding = new(18, 12, 12, 12), Margin = new(0, 8, 0, 0), HorizontalAlignment = HorizontalAlignment.Center, Child = row, Tag = bad ? "bad" : null };
        AutomationProperties.SetName(card, text);
        Ui.Rise(card, -10);
        void Close() => Toasts.Children.Remove(card);
        if (action != null) row.Children.Add(Ui.Button(action, "", () => { Close(); run?.Invoke(); }, "Ghost"));
        row.Children.Add(Ui.Button(null, "\uE711", Close, "IconButton", "Dismiss"));
        while (Toasts.Children.Count >= 2) Toasts.Children.RemoveAt(0);
        Toasts.Children.Add(card);
        UIElementAutomationPeer.CreatePeerForElement(row.Children[1])?.RaiseAutomationEvent(AutomationEvents.LiveRegionChanged);
        var timer = new DispatcherTimer { Interval = TimeSpan.FromSeconds(bad ? 11 : 5) };
        timer.Tick += (_, _) => { if (card.IsMouseOver) return; timer.Stop(); Close(); };
        timer.Start();
    }

    void QueueClick(object sender, RoutedEventArgs e) => ShowQueue();
    internal void ShowQueue()
    {
        var card = Card(480, new QueuePanel(this));
        (card.HorizontalAlignment, card.VerticalAlignment, card.Margin, card.Padding) = (HorizontalAlignment.Left, VerticalAlignment.Bottom, new(100, 0, 0, 16), new(20));
        OpenOverlay(card, CloseOverlay);
        Ui.Rise(card, 12);
        card.MoveFocus(new(FocusNavigationDirection.First));
    }

    // A click beside a card closes it, as Esc does.
    void OverlayPressed(object sender, MouseButtonEventArgs e) { if (e.OriginalSource == Overlay) dismiss?.Invoke(); }

    internal void OpenOverlay(FrameworkElement content, Action onDismiss)
    {
        dismiss?.Invoke();
        returnFocus = Keyboard.FocusedElement;
        dismiss = onDismiss;
        Overlay.Children.Clear();
        Overlay.Children.Add(content);
        Overlay.Visibility = Visibility.Visible;
        Work.IsEnabled = false;
    }

    internal void CloseOverlay()
    {
        dismiss = null;
        Overlay.Children.Clear();
        Overlay.Visibility = Visibility.Collapsed;
        Work.IsEnabled = true;
        returnFocus?.Focus();
    }

    Border Card(double width, UIElement child) => new()
    {
        Style = Ui.Style("Floating"), Background = Ui.Brush("Panel"), Width = width, MaxHeight = Math.Max(400, ActualHeight - 80), Padding = new(26), Child = child,
        HorizontalAlignment = HorizontalAlignment.Center, VerticalAlignment = VerticalAlignment.Center
    };

    internal Task<bool> Ask(string title, string body, string yes, bool danger = false, string no = "Cancel")
    {
        var answer = new TaskCompletionSource<bool>();
        void Close(bool value) { CloseOverlay(); answer.TrySetResult(value); }
        var buttons = new StackPanel { Orientation = Orientation.Horizontal, HorizontalAlignment = HorizontalAlignment.Right, Margin = new(0, 24, 0, 0) };
        var cancel = Ui.Button(no, "", () => Close(false));
        cancel.Margin = new(0, 0, 10, 0); cancel.MinHeight = 40;
        var accept = Ui.Button(yes, "", () => Close(true), danger ? "Danger" : "Primary");
        accept.MinHeight = 40;
        buttons.Children.Add(cancel); buttons.Children.Add(accept);
        var stack = new StackPanel();
        stack.Children.Add(Ui.Words(title, "Heading"));
        var words = Ui.Words(body); words.Margin = new(0, 10, 0, 0); words.FontSize = 13.5; words.LineHeight = 20;
        stack.Children.Add(words); stack.Children.Add(buttons);
        OpenOverlay(Card(460, stack), () => Close(false));
        (danger ? cancel : accept).Focus();
        return answer.Task;
    }

    internal Task<string?> AskText(string title, string hint, string value, string yes)
    {
        var answer = new TaskCompletionSource<string?>();
        void Close(string? result) { CloseOverlay(); answer.TrySetResult(result); }
        var box = new TextBox { Text = value, MaxLength = 120, Margin = new(0, 14, 0, 0) };
        Ui.SetHint(box, hint);
        AutomationProperties.SetName(box, title);
        box.KeyDown += (_, e) => { if (e.Key == Key.Enter) { e.Handled = true; Close(box.Text); } };
        var accept = Ui.Button(yes, "", () => Close(box.Text), "Primary");
        accept.HorizontalAlignment = HorizontalAlignment.Right; accept.Margin = new(0, 20, 0, 0); accept.MinHeight = 40;
        var stack = new StackPanel();
        stack.Children.Add(Ui.Words(title, "Heading")); stack.Children.Add(box); stack.Children.Add(accept);
        OpenOverlay(Card(460, stack), () => Close(null));
        box.Focus(); box.SelectAll();
        return answer.Task;
    }

    static readonly (string Keys, string What)[] Shortcuts =
    [
        ("Ctrl + Enter", "Start rendering"), ("Ctrl + K", "Find anything"), ("Ctrl + 1 to 6", "Switch pages"), ("Ctrl and + or −", "Make everything larger or smaller"), ("Ctrl + J", "Show the queue"), ("Ctrl or Shift + click", "Pick several in the gallery"), ("Delete", "Recycle what is picked"), ("Ctrl + H", "Use an earlier description"), ("Ctrl + O", "Choose a source file"),
        ("Ctrl + S", "Save a copy of what is shown"), ("Esc", "Close a window, or stop comparing"), ("Arrow keys", "Compare, or go to the next result"),
        ("+ and −", "Zoom the picture"), ("Double-click", "Zoom in or out at the pointer"), ("Space", "Play or pause a video"), ("F2", "Name a gallery item"), ("F5", "Refresh the gallery"), ("F6", "Check the setup"), ("F1", "Show this list")
    ];

    internal void ShowShortcuts()
    {
        var grid = new Grid();
        grid.ColumnDefinitions.Add(new() { Width = GridLength.Auto }); grid.ColumnDefinitions.Add(new());
        foreach (var (keys, what) in Shortcuts)
        {
            int row = grid.RowDefinitions.Count;
            grid.RowDefinitions.Add(new() { Height = GridLength.Auto });
            var key = new Border { Background = Ui.Brush("Raised"), CornerRadius = new(6), Padding = new(9, 4, 9, 4), Margin = new(0, 4, 18, 4), HorizontalAlignment = HorizontalAlignment.Left, Child = new TextBlock { Text = keys, FontSize = 12, FontFamily = (FontFamily)FindResource("Mono"), Foreground = Ui.Brush("Ice") } };
            var text = new TextBlock { Text = what, VerticalAlignment = VerticalAlignment.Center };
            Grid.SetRow(key, row); Grid.SetRow(text, row); Grid.SetColumn(text, 1);
            grid.Children.Add(key); grid.Children.Add(text);
        }
        var stack = new StackPanel();
        var head = Ui.Words("Keyboard shortcuts", "Heading"); head.Margin = new(0, 0, 0, 14);
        var close = Ui.Button("Done", "", CloseOverlay); close.HorizontalAlignment = HorizontalAlignment.Right; close.Margin = new(0, 18, 0, 0);
        stack.Children.Add(head); stack.Children.Add(grid); stack.Children.Add(close);
        OpenOverlay(Card(520, stack), CloseOverlay);
        close.Focus();
    }

    // Everything the app can do, by name
    internal sealed record Command(string Name, string Detail, string Icon, Action Run);
    internal IEnumerable<Command> Commands()
    {
        yield return new("Create a picture", "From a description", "\uE8D4", () => Create.SetMode("text-to-image"));
        yield return new("Edit a picture", "Change a picture with words", "\uE70F", () => Create.SetMode("image-to-image"));
        yield return new("Animate a picture", "Add a camera move", "\uE805", () => Create.SetMode("image-to-video"));
        yield return new("Color a video", "Change its look", "\uE790", () => Create.SetMode("video-to-video"));
        yield return new("Open the gallery", "Everything you made", "\uE8B9", () => Go("Gallery"));
        yield return new("Make everything larger", "Ctrl and +", "\uE8E8", () => Studio.Settings.Step(1));
        yield return new("Make everything smaller", "Ctrl and −", "\uE8E7", () => Studio.Settings.Step(-1));
        yield return new("Show the queue", "What is rendering and waiting", "\uE9F5", ShowQueue);
        yield return new("Use an earlier description", "Words and settings you used before", "\uE81C", ShowDescriptions);
        yield return new("Enlarge a file", "2× or 4× bigger", "\uE740", () => Go("Enlarge"));
        yield return new("Save a video frame", "Full-size PNG", "\uE8B2", () => Go("Frames"));
        yield return new("Manage models", "Install, choose or remove", "\uF158", () => Go("Models"));
        yield return new("Check the setup", "Is everything working?", "\uE73E", () => { Go("Settings"); _ = Settings.CheckSetup(); });
        yield return new("Settings", "Motion, memory and storage", "\uE713", () => Go("Settings"));
        yield return new("Save these settings as a recipe", "A small file to reuse or share", "\uE74E", () => { Go("Create"); Create.SaveRecipe(); });
        yield return new("Open a recipe", "Bring back saved settings", "\uE8E5", () => { Go("Create"); Create.OpenRecipe(null); });
        yield return new("Start this workflow over", "Clear its description and settings", "\uE7A7", () => { Go("Create"); _ = Create.Reset(); });
        yield return new("Open the results folder", "In File Explorer", "\uE8B7", OpenResults);
        yield return new("Keyboard shortcuts", "F1", "\uE765", ShowShortcuts);
        foreach (string style in Styles.Names.Skip(1)) yield return new("Style: " + style, "Use this look", "\uE790", () => { if (!Create.Mode.EndsWith("image", StringComparison.Ordinal)) Create.SetMode("text-to-image"); Go("Create"); Create.Draft.Style = style; });
    }

    internal void OpenResults()
    {
        try { Process.Start(new ProcessStartInfo("explorer.exe", $"\"{Studio.Library.EnsureOutputFolder()}\"") { UseShellExecute = false })?.Dispose(); }
        catch (Exception ex) when (Known(ex) || ex is System.ComponentModel.Win32Exception) { Toast(Explain(ex), true); }
    }

    /// <summary>Descriptions used before, with their style, ready to use again.</summary>
    internal void ShowDescriptions()
    {
        var known = Studio.History.Descriptions().Take(200).Select(r => new Command(r.Description, r.Style == Styles.None ? "" : r.Style, "\uE81C", () =>
        {
            if (Create.Mode is not ("text-to-image" or "image-to-image")) Create.SetMode("text-to-image");
            Go("Create");
            (Create.Draft.Prompt, Create.Draft.Style) = (r.Description, r.Style);
            Create.PromptBox.Focus();
        })).ToArray();
        if (known.Length == 0) { Toast("Descriptions you use will be listed here."); return; }
        ShowPalette("Find an earlier description", known);
    }

    internal void ShowPalette() => ShowPalette("What do you want to do?", [.. Commands()]);
    void ShowPalette(string hint, Command[] all)
    {
        var box = new TextBox { FontSize = 16, MinHeight = 48, BorderThickness = new(0), Background = Brushes.Transparent };
        Ui.SetHint(box, hint);
        AutomationProperties.SetName(box, hint);
        var list = new ListBox { Background = Brushes.Transparent, BorderThickness = new(0), MaxHeight = 420, Margin = new(0, 8, 0, 0), Focusable = false };
        list.SetValue(ScrollViewer.HorizontalScrollBarVisibilityProperty, ScrollBarVisibility.Disabled);
        void Fill()
        {
            var words = box.Text.Split(' ', StringSplitOptions.RemoveEmptyEntries);
            list.Items.Clear();
            foreach (var c in all.Where(c => words.All(w => (c.Name + " " + c.Detail).Contains(w, StringComparison.CurrentCultureIgnoreCase))).Take(40))
            {
                var row = new DockPanel { Margin = new(4, 7, 8, 7) };
                row.Children.Add(new TextBlock { Text = c.Icon, FontFamily = (FontFamily)FindResource("Symbols"), FontSize = 16, Width = 34, Foreground = Ui.Brush("Ice"), VerticalAlignment = VerticalAlignment.Center });
                var detail = new TextBlock { Text = c.Detail, Foreground = Ui.Brush("Soft"), FontSize = 12.5, VerticalAlignment = VerticalAlignment.Center };
                DockPanel.SetDock(detail, Dock.Right);
                row.Children.Add(detail); row.Children.Add(new TextBlock { Text = c.Name, FontWeight = FontWeights.SemiBold, TextTrimming = TextTrimming.CharacterEllipsis, Margin = new(0, 0, 14, 0) });
                var item = new ListBoxItem { Content = row, Tag = c, HorizontalContentAlignment = HorizontalAlignment.Stretch, Style = Ui.Style("PaletteItem"), Focusable = false };
                AutomationProperties.SetName(item, c.Name);
                item.PreviewMouseLeftButtonUp += (_, _) => Run(c);
                list.Items.Add(item);
            }
            list.SelectedIndex = list.Items.Count > 0 ? 0 : -1;
        }
        void Run(Command c) { CloseOverlay(); c.Run(); }
        box.TextChanged += (_, _) => Fill();
        box.PreviewKeyDown += (_, e) =>
        {
            if (e.Key is Key.Down or Key.Up && list.Items.Count > 0)
            {
                list.SelectedIndex = Math.Clamp(list.SelectedIndex + (e.Key == Key.Down ? 1 : -1), 0, list.Items.Count - 1);
                list.ScrollIntoView(list.SelectedItem); e.Handled = true;
            }
            else if (e.Key == Key.Enter && list.SelectedItem is ListBoxItem { Tag: Command c }) { e.Handled = true; Run(c); }
        };
        Fill();
        var stack = new StackPanel();
        stack.Children.Add(box); stack.Children.Add(list);
        var card = Card(620, stack);
        card.Padding = new(14); card.VerticalAlignment = VerticalAlignment.Top; card.Margin = new(0, 90, 0, 0);
        OpenOverlay(card, CloseOverlay);
        box.Focus();
    }

    /// <summary>One result, as large as the window allows.</summary>
    internal async void ShowViewer(IReadOnlyList<LibraryFile> files, int index)
    {
        if (files.Count == 0) return;
        var light = new Glow();
        var picture = new PictureView { Margin = new(70, 60, 70, 88), Light = light };
        var video = new VideoView { Margin = new(70, 60, 70, 80) };
        var title = new TextBlock { HorizontalAlignment = HorizontalAlignment.Center, VerticalAlignment = VerticalAlignment.Top, Margin = new(0, 22, 0, 0), FontWeight = FontWeights.SemiBold };
        var grid = new Grid { Background = Ui.Brush("Bg") };
        var actions = new StackPanel { Orientation = Orientation.Horizontal };
        var bar = new Border { Style = Ui.Style("Floating"), Child = actions, HorizontalAlignment = HorizontalAlignment.Center, VerticalAlignment = VerticalAlignment.Bottom, Margin = new(0, 0, 0, 18), Padding = new(6) };
        void Fill()
        {
            FillActions(actions, files[index].FullPath, false, Close);
            actions.Children.Add(Ui.Button(null, "\uE74D", () => _ = Remove(), "IconButton", "Recycle  ·  Delete"));
        }
        // The question takes the place of the viewer, which then carries on with the next result.
        async Task Remove()
        {
            var file = files[index];
            Close();
            if (Files.FirstOrDefault(f => f.FullPath == file.FullPath) is { } current) await Recycle(current);
            var left = files.Where(f => Files.Any(x => x.FullPath == f.FullPath)).ToList();
            ShowViewer(left, Math.Min(index, left.Count - 1));
        }
        async Task Show(int next)
        {
            index = (next + files.Count) % files.Count;
            int mine = index;
            var file = files[index];
            Fill();
            title.Text = $"{Studio.Name(file)}   ·   {index + 1} of {files.Count}";
            picture.Visibility = Ui.Show(!file.Video); video.Visibility = Ui.Show(file.Video);
            video.Open(file.Video ? file.FullPath : null);
            if (file.Video) { video.Focus(); return; }
            await Try(async () => { var image = await Pictures.Full(file.FullPath); if (mine == index) picture.Show(image); });
            picture.Focus();
        }
        void Close() { video.Open(null); CloseOverlay(); }
        var back = Ui.Button(null, "\uE76B", () => _ = Show(index - 1), "IconButton", "Previous"); back.HorizontalAlignment = HorizontalAlignment.Left; back.Margin = new(16);
        var next = Ui.Button(null, "\uE76C", () => _ = Show(index + 1), "IconButton", "Next"); next.HorizontalAlignment = HorizontalAlignment.Right; next.Margin = new(16);
        var close = Ui.Button(null, "\uE711", Close, "IconButton", "Close  ·  Esc"); close.HorizontalAlignment = HorizontalAlignment.Right; close.VerticalAlignment = VerticalAlignment.Top; close.Margin = new(16);
        foreach (UIElement part in new UIElement[] { light, picture, video, title, back, next, close, bar }) grid.Children.Add(part);
        grid.PreviewKeyDown += (_, e) =>
        {
            if (e.Key == Key.Delete) { _ = Remove(); e.Handled = true; return; }
            if (e.OriginalSource is Slider || e.Key is not (Key.Left or Key.Right)) return;
            _ = Show(index + (e.Key == Key.Left ? -1 : 1)); e.Handled = true;
        };
        FilesChanged += Fill;
        grid.Unloaded += (_, _) => FilesChanged -= Fill;
        OpenOverlay(grid, Close);
        await Show(index);
    }

    // Window buttons
    void PaletteClick(object sender, RoutedEventArgs e) => ShowPalette();
    void MinimizeClick(object sender, RoutedEventArgs e) => WindowState = WindowState.Minimized;
    void MaximizeClick(object sender, RoutedEventArgs e) => WindowState = WindowState == WindowState.Maximized ? WindowState.Normal : WindowState.Maximized;
    void CloseClick(object sender, RoutedEventArgs e) => Close();

    async void OnClosing(object? sender, System.ComponentModel.CancelEventArgs e)
    {
        if (closing) return;
        bool downloading = Models.Busy, enlarging = Enlarge.Busy;
        if (Studio.Queue.Active == 0 && !downloading && !enlarging) { SaveNow(); return; }
        e.Cancel = true;
        // Let this event finish before opening a question over the window.
        await Dispatcher.Yield();
        string work = Studio.Queue.Active > 0 ? $"{Studio.Queue.Active} render{(Studio.Queue.Active == 1 ? "" : "s")}" : enlarging ? "an enlargement" : "a model task";
        if (!await Ask("Stop and close?", $"Trinity is still working on {work}. Closing stops it. Finished files stay in your gallery, and a paused download can continue later.", "Stop and close", true, "Keep working")) return;
        Studio.Queue.CancelAll(); Enlarge.Stop(); Models.Stop();
        await Task.WhenAny(Task.WhenAll(Studio.Queue.Work, Enlarge.Work, Models.Work), Task.Delay(15000));
        SaveNow();
        closing = true;
        Close();
    }
}

internal interface IPage
{
    void Entered();
    bool Key(Key key, bool ctrl);
}
