using System.ComponentModel;
using System.IO;
using System.Windows;
using System.Windows.Automation;
using System.Windows.Controls;
using System.Windows.Controls.Primitives;
using System.Windows.Input;
using System.Windows.Media;
using System.Windows.Threading;
using Trinity.Engine;

namespace Trinity.Pages;

/// <summary>The four workflows share one canvas, one dock and one settings panel.</summary>
public partial class CreatePage : UserControl, IPage
{
    readonly MainWindow window;
    readonly Studio studio;
    readonly DispatcherTimer framing = new() { Interval = TimeSpan.FromMilliseconds(260) };
    static readonly string[] IdeaList =
    [
        "a lighthouse in a storm, huge waves, warm light in the window", "a glass greenhouse on the moon, earthrise behind it",
        "a red fox asleep in tall autumn grass, morning mist", "a tiny ramen shop on a rainy night street, glowing sign",
        "an ancient library inside a hollow tree, floating lanterns", "a blue ceramic teapot on a linen cloth, window light",
        "a mountain lake at first light, mirror reflection, pine forest", "a brass robot tending a rooftop garden",
        "a hot air balloon over lavender fields, golden hour", "an underwater city of coral and glass, sun rays",
        "a black cat on a windowsill, city lights behind, soft rain", "a paper boat on a galaxy river, swirling stars"
    ];
    CancellationTokenSource? loading;
    RenderJob? live;
    string shown = "";     // full path of the result on the canvas, or empty
    bool filling, picking, painting;

    internal string Mode { get; private set; } = "";
    internal Draft Draft => studio.Settings.Drafts[Mode];
    internal string Shown => shown;
    bool Still => Mode.EndsWith("image", StringComparison.Ordinal);

    internal CreatePage(MainWindow window)
    {
        this.window = window;
        studio = window.Studio;
        Mode = studio.Settings.Mode;
        InitializeComponent();
        StyleBox.ItemsSource = Styles.Names; SamplerBox.ItemsSource = RenderPlan.Samplers; MoveBox.ItemsSource = RenderPlan.Moves;
        TravelBox.ItemsSource = RenderPlan.Travels; LookBox.ItemsSource = RenderPlan.Grades; FpsBox.ItemsSource = new[] { 12, 24, 25, 30, 60 };
        EnhanceBox.ToolTip = $"Adds: {Styles.EnhanceWords}. Leaves out: {Styles.EnhanceAvoid}.";
        foreach (var (name, steps) in new[] { ("Fast", 14), ("Balanced", 22), ("Fine", 34) }) Qualities.Children.Add(Pick(name, "Quality", steps, () => Draft.Steps = steps));
        foreach (int n in new[] { 1, 2, 3, 4, 8 }) Counts.Children.Add(Pick(n.ToString(), "Count", n, () => Draft.Count = n));
        framing.Tick += async (_, _) => { framing.Stop(); await ShowSource(); };
        foreach (var draft in studio.Settings.Drafts.Values) draft.PropertyChanged += DraftChanged;
        studio.Queue.Changed += ShowQueue;
        studio.Settings.PropertyChanged += (_, _) => Rain.Paused = !studio.Settings.Rain;
        Rain.Paused = !studio.Settings.Rain;
        window.FilesChanged += FillRecent;
        Painter.Changed += ShowPaint;
        Picture.Clicked += () => { if (shown != "") OpenViewer(); };
        PromptBox.PreviewKeyDown += (_, e) => { if (e.Key == System.Windows.Input.Key.Enter && Keyboard.Modifiers == ModifierKeys.None) { e.Handled = true; Start(); } };
        // A small window gives its room to the canvas and the description.
        SizeChanged += (_, _) => Strip.Visibility = SourceText.Visibility = Ui.Show(ActualWidth > 1000);
        SetMode(Mode, true);
        FillModels();
    }

    static RadioButton Pick(string text, string group, object tag, Action choose)
    {
        var item = new RadioButton { Content = text, GroupName = group, Tag = tag, Style = Ui.Style("Segment"), Padding = new(4, 0, 4, 0) };
        item.Click += (_, _) => choose();
        return item;
    }

    public void Entered() { FillModels(); }

    public bool Key(Key key, bool ctrl)
    {
        if (ctrl && key == System.Windows.Input.Key.Enter) Start();
        else if (ctrl && key == System.Windows.Input.Key.O) Choose();
        else if (ctrl && key == System.Windows.Input.Key.H) window.ShowDescriptions();
        else if (ctrl && key == System.Windows.Input.Key.S && shown != "") _ = window.SaveCopy(shown);
        else if (key == System.Windows.Input.Key.Escape && painting) PaintDone(this, new());
        else return false;
        return true;
    }

    // Workflow
    void ModeChecked(object sender, RoutedEventArgs e) { if (!filling && window != null) SetMode((string)((RadioButton)sender).Tag); }

    internal void SetMode(string mode, bool force = false)
    {
        if (window.IsLoaded) window.Go("Create");
        if (mode == Mode && !force) return;
        StopPainting();
        Mode = studio.Settings.Mode = mode;
        window.SaveSoon();
        filling = true;
        foreach (RadioButton item in ModeRow.Children) item.IsChecked = (string)item.Tag == mode;
        DataContext = Draft;
        bool motion = mode == "image-to-video", color = mode == "video-to-video", edit = mode == "image-to-image";
        StillPanel.Visibility = QualityPanel.Visibility = StillAdvanced.Visibility = Ui.Show(Still);
        EditPanel.Visibility = Ui.Show(edit);
        MovePanel.Visibility = FpsPanel.Visibility = Ui.Show(motion);
        LookPanel.Visibility = Ui.Show(color);
        SoundPanel.Visibility = Ui.Show(!Still);
        SizePanel.Visibility = CustomSize.Visibility = Advanced.Visibility = Ui.Show(!color);
        FitRow.Visibility = Ui.Show(edit || motion);
        PromptBox.Visibility = Ui.Show(Still);
        PastButton.Visibility = Ui.Show(Still);
        IdeaButton.Visibility = Ui.Show(mode == "text-to-image");
        DockNote.Visibility = ProofButton.Visibility = Ui.Show(!Still);
        Ui.SetHint(PromptBox, edit ? "Describe how the finished picture should look" : "Describe a picture");
        SoundBox.Items.Clear();
        if (color) SoundBox.Items.Add(new ComboBoxItem { Content = "Keep the original sound", Tag = "Keep" });
        SoundBox.Items.Add(new ComboBoxItem { Content = "No sound", Tag = "Mute" });
        SoundBox.Items.Add(new ComboBoxItem { Content = "Compose ambient music", Tag = "Score" });
        SoundBox.Items.Add(new ComboBoxItem { Content = "Use my music file", Tag = "Track" });
        SoundBox.SelectedItem = SoundBox.Items.Cast<ComboBoxItem>().FirstOrDefault(i => (string)i.Tag == Draft.Audio);
        Sizes.Children.Clear();
        Sizes.Columns = motion ? 5 : 4;
        foreach (var (w, h, name) in motion ? Shapes.Motion : Shapes.Still) Sizes.Children.Add(Shape(w, h, name));
        Honest.Text = motion ? "This moves a camera across your picture. It does not invent new movement inside it."
            : color ? "Color changes run on the processor and keep the picture size, timing and sound."
            : edit ? "Trinity redraws the picture around your words. Paint an area to keep the rest untouched." : "";
        filling = false;
        _ = ShowChip();
        Echo();
        Home();
    }

    RadioButton Shape(int w, int h, string name)
    {
        double scale = 22d / Math.Max(w, h);
        var body = new StackPanel();
        body.Children.Add(new Border { Height = 26, Child = new Border { Width = w * scale, Height = h * scale, CornerRadius = new(3), BorderThickness = new(1.6), BorderBrush = Ui.Brush("Ice"), VerticalAlignment = VerticalAlignment.Center, HorizontalAlignment = HorizontalAlignment.Center } });
        body.Children.Add(new TextBlock { Text = name, FontSize = 11.5, HorizontalAlignment = HorizontalAlignment.Center, Margin = new(0, 4, 0, 0) });
        var item = Pick("", "Shape", (w, h), () => (Draft.Width, Draft.Height) = (w, h));
        item.Content = body; item.Height = 60; item.Margin = new(3); item.ToolTip = $"{w} × {h}";
        AutomationProperties.SetName(item, $"{name}, {w} by {h}");
        return item;
    }

    void DraftChanged(object? sender, PropertyChangedEventArgs e)
    {
        if (!ReferenceEquals(sender, Draft) || filling) return;
        Echo();
        if (e.PropertyName is nameof(Draft.Width) or nameof(Draft.Height) or nameof(Draft.Fit) && Mode is "image-to-image" or "image-to-video" && Draft.Source != null)
        {
            StopPainting();
            Painter.Clear();
            framing.Stop(); framing.Start();
        }
    }

    // Keep the controls that are not bound in step with the draft.
    void Echo()
    {
        var d = Draft;
        filling = true;
        foreach (RadioButton item in Sizes.Children) item.IsChecked = item.Tag is ValueTuple<int, int> size && size == (d.Width, d.Height);
        foreach (RadioButton item in Qualities.Children) item.IsChecked = (int)item.Tag == d.Steps;
        foreach (RadioButton item in Counts.Children) item.IsChecked = (int)item.Tag == d.Count;
        (d.Fit ? FitChoice : FillChoice).IsChecked = true;
        filling = false;
        SizeText.Text = $"{d.Width} × {d.Height}";
        LengthText.Text = $"{d.Length * (d.Loop ? 2 : 1):0.#} s";
        TrackButton.Visibility = Ui.Show(d.Audio == "Track");
        TrackButton.Content = d.Track == null ? "Choose a music file" : Path.GetFileName(d.Track);
        SoundNote.Text = d.Audio switch
        {
            "Score" => "Trinity writes a gentle original piece that fits the length.",
            "Track" => "WAV, MP3, M4A or FLAC. It repeats if it is shorter than the video and fades at the end.",
            _ => ""
        };
        SoundNote.Visibility = Ui.Show(SoundNote.Text != "");
        DockNote.Text = d.Source == null ? (Mode == "video-to-video" ? "Choose a video, then pick a color look." : "Choose a picture, then pick a camera move.")
            : Mode == "video-to-video" ? $"{d.Look} at {d.Amount:P0}" : $"{d.Move}  ·  {d.Length * (d.Loop ? 2 : 1):0.#} seconds  ·  {d.Width} × {d.Height}";
        Go.Content = studio.Queue.Active > 0 ? "Add to queue" : Mode switch { "text-to-image" => d.Count > 1 ? $"Create {d.Count}" : "Create", "image-to-image" => d.Count > 1 ? $"Make {d.Count} edits" : "Apply edit", "image-to-video" => "Make video", _ => "Apply color" };
        Go.IsEnabled = !Still || !string.IsNullOrWhiteSpace(d.Prompt);
        SourceChip.Visibility = Ui.Show(Mode != "text-to-image" && d.Source != null);
        PaintButton.IsEnabled = d.Source != null;
        ProofButton.IsEnabled = d.Source != null;
    }

    void FitChecked(object sender, RoutedEventArgs e) { if (!filling && window != null) Draft.Fit = sender == FitChoice; }

    // Canvas
    void Hide(params UIElement[] parts) { foreach (var part in parts) part.Visibility = Visibility.Collapsed; }

    /// <summary>The canvas before anything is made: ideas, a place to drop a file, or the chosen source.</summary>
    internal void Home()
    {
        loading?.Cancel();
        shown = "";
        picking = true; Recent.SelectedItem = null; picking = false;
        Hide(Picture, Video, ActionBar, Painter, PaintBar, Batch);
        Video.Open(null);
        if (live?.State == JobState.Running && live.Plan.Mode == Mode) { ShowLive(); return; }
        if (Mode != "text-to-image" && Draft.Source != null) { _ = ShowSource(); return; }
        (WelcomeTitle.Text, WelcomeText.Text) = Mode switch
        {
            "text-to-image" => ("What do you want to see?", "Describe it below, or start from one of these."),
            "image-to-image" => ("Change a picture", "Restyle all of it, or paint only the part you want changed."),
            "image-to-video" => ("Bring a picture to life", "Glide a camera across a still and add music."),
            _ => ("Give a video a new look", "Color it, steady it, and keep or replace its sound.")
        };
        ChooseButton.Content = Mode == "video-to-video" ? "Choose a video" : "Choose a picture";
        DropZone.Visibility = Ui.Show(Mode != "text-to-image");
        Ideas.Visibility = Ui.Show(Mode == "text-to-image");
        Ideas.Children.Clear();
        foreach (string idea in IdeaList.OrderBy(_ => Random.Shared.Next()).Take(4))
        {
            var chip = Ui.Button(idea, "", () => { Draft.Prompt = idea; PromptBox.Focus(); PromptBox.CaretIndex = idea.Length; }, "Chip");
            chip.HorizontalAlignment = HorizontalAlignment.Center;
            Ideas.Children.Add(chip);
        }
        Welcome.Visibility = Rain.Visibility = Visibility.Visible;
    }

    async Task ShowSource()
    {
        var d = Draft;
        if (d.Source == null || Mode == "text-to-image") return;
        string mode = Mode;
        shown = "";
        Hide(Welcome, ActionBar, Batch);
        loading?.Cancel();
        var stop = loading = new();
        await window.Try(async () =>
        {
            if (mode == "video-to-video")
            {
                Hide(Picture, Rain);
                Video.Visibility = Visibility.Visible;
                Video.Open(d.Source);
                return;
            }
            var png = await studio.Renderer.FramingPreview(d.Source, d.Width, d.Height, d.Fit, stop.Token, d.Stamp);
            if (stop.IsCancellationRequested || Mode != mode || shown != "" || live?.State == JobState.Running && live.Plan.Mode == Mode) return;
            Hide(Video, Rain);
            Picture.Show(Pictures.Decode(png));
            Picture.Visibility = Visibility.Visible;
        });
        if (!stop.IsCancellationRequested && Mode == mode && mode != "video-to-video" && Picture.Visibility != Visibility.Visible && shown == "") Rain.Visibility = Visibility.Visible;
    }

    // Source files
    void ChooseClick(object sender, RoutedEventArgs e) { e.Handled = true; Choose(); }
    void DropZoneClick(object sender, MouseButtonEventArgs e) => Choose();
    void Choose()
    {
        if (Mode == "text-to-image") return;
        bool video = Mode == "video-to-video";
        if (window.PickFile(video ? MainWindow.VideoFilter : MainWindow.PictureFilter, video ? "Choose a video" : "Choose a picture") is { } file) Use(file, Mode);
    }

    internal async void Use(string file, string mode) => await UseAsync(file, mode);
    internal async Task UseAsync(string file, string mode)
    {
        SetMode(mode);
        window.Go("Create");
        await window.Try(async () =>
        {
            MediaStamp stamp;
            using (var held = await Task.Run(() => Renderer.LockSource(file))) stamp = MediaStamp.Read(held);
            var info = await Upscaler.InspectAsync(file);
            if (info.Video != (mode == "video-to-video")) throw new TrinityException(info.Video ? "This workflow needs a picture." : "This workflow needs a video.");
            var d = studio.Settings.Drafts[mode];
            Painter.Clear();
            StopPainting();
            (d.Stamp, d.Info) = (stamp, info);
            d.Source = file;
            if (mode != "video-to-video") Nearest(d, info);
            await ShowChip();
            Echo();
            framing.Stop();
            await ShowSource();
        });
    }

    // Each workflow has its own source, so the chip follows the workflow.
    async Task ShowChip()
    {
        var d = Draft;
        if (d.Source is not { } file || d.Info is not { } info || d.Stamp is not { } stamp) return;
        SourceName.Text = studio.Name(file, window.Files);
        SourceInfo.Text = $"{info.Width} × {info.Height}" + (info.Video ? $"  ·  {Text.Clock(info.Seconds)}" : "");
        SourceThumb.ImageSource = null;
        var image = await studio.Pictures.Thumbnail(file, stamp.Modified, 92);
        if (Draft == d && d.Source == file) SourceThumb.ImageSource = image;
    }

    // Start from the output shape closest to the source, so little is cropped.
    void Nearest(Draft d, MediaInfo info)
    {
        double ratio = (double)info.Width / info.Height;
        var best = (d.Mode == "image-to-video" ? Shapes.Motion : Shapes.Still).MinBy(s => Math.Abs(Math.Log((double)s.W / s.H / ratio)));
        (d.Width, d.Height) = (best.W, best.H);
    }

    // Painting
    void PaintClick(object sender, RoutedEventArgs e)
    {
        if (painting) { PaintDone(sender, e); return; }
        if (Draft.Source == null) return;
        if (shown != "") { shown = ""; Hide(ActionBar); _ = ShowSource(); }
        Picture.Show(Picture.Image);
        Painter.Frame(Draft.Width, Draft.Height);
        painting = true;
        Painter.Visibility = PaintBar.Visibility = Visibility.Visible;
        ShowPaint();
    }
    void BrushChanged(object sender, RoutedPropertyChangedEventArgs<double> e) => Painter?.Brush(e.NewValue);
    void PaintUndo(object sender, RoutedEventArgs e) => Painter.Undo();
    void PaintClear(object sender, RoutedEventArgs e) => Painter.Clear();
    void PaintDone(object sender, RoutedEventArgs e)
    {
        painting = false;
        PaintBar.Visibility = Visibility.Collapsed;
        // Leave finished paint in sight so it is clear what will change.
        Painter.IsHitTestVisible = false;
        if (!Painter.HasPaint) Painter.Visibility = Visibility.Collapsed;
        ShowPaint();
    }
    void StopPainting()
    {
        painting = false;
        Hide(Painter, PaintBar);
        ShowPaint();
    }
    void ShowPaint()
    {
        Painter.IsHitTestVisible = painting;
        PaintButton.Content = painting ? "Finish painting" : Painter.HasPaint ? "Change the painted area" : "Paint an area to change";
    }

    // Music
    async void TrackClick(object sender, RoutedEventArgs e)
    {
        if (window.PickFile("Music|*.wav;*.mp3;*.m4a;*.flac", "Choose music") is not { } file) return;
        await window.Try(async () =>
        {
            using var held = Renderer.LockSource(file);
            await Soundtrack.Check(new MediaTools(Installation.MediaRoot), file, default);
            Draft.Track = file;
        });
    }

    // Models
    internal void FillModels()
    {
        filling = true;
        try
        {
            var models = studio.Models.Installed();
            ModelBox.ItemsSource = models;
            ModelBox.SelectedItem = models.FirstOrDefault(m => m.Selected);
        }
        catch (Exception ex) when (MainWindow.Known(ex)) { ModelBox.ItemsSource = null; }
        filling = false;
    }

    async void ModelChosen(object sender, SelectionChangedEventArgs e)
    {
        if (filling || ModelBox.SelectedItem is not InstalledModel model || model.Selected) return;
        ModelBox.IsEnabled = false;
        if (await window.Try(() => studio.Models.SelectAsync(model, null, default))) window.Toast(model.Name + " is ready");
        ModelBox.IsEnabled = true;
        FillModels();
    }

    // Rendering
    void IdeaClick(object sender, RoutedEventArgs e) => Draft.Prompt = IdeaList.Where(i => i != Draft.Prompt).OrderBy(_ => Random.Shared.Next()).First();
    void GoClick(object sender, RoutedEventArgs e) => Start();
    void QueueClick(object sender, RoutedEventArgs e) => window.ShowQueue();
    void PastClick(object sender, RoutedEventArgs e) => window.ShowDescriptions();
    void StopClick(object sender, RoutedEventArgs e) { if (live != null) studio.Queue.Cancel(live); }

    internal bool Start()
    {
        var d = Draft;
        if (!Go.IsEnabled) { PromptBox.Focus(); return false; }
        try
        {
            string model = "";
            if (Still) model = (studio.Renderer.Selected() ?? throw new TrinityException("Open Models and choose a picture model first.")).FileName;
            if (Still && !d.SeedLocked) d.NewSeed();
            byte[]? mask = Mode == "image-to-image" && Painter.HasPaint ? Painter.Png() : null;
            var jobs = new List<RenderJob>();
            for (int i = 0; i < (Still ? d.Count : 1); i++)
            {
                jobs.Add(studio.Queue.Add(d.Plan(model, mask, i)));
            }
            StopPainting();
            if (jobs.Count > 1) ShowBatch(jobs);
            if (jobs[0].State == JobState.Running) Follow(jobs[0]);
            else if (jobs.Count == 1) window.Toast("Added to the queue");
            return true;
        }
        catch (Exception ex) when (MainWindow.Known(ex)) { window.Toast(MainWindow.Explain(ex), true); return false; }
    }

    // A batch fills a grid, so the pictures can be compared before one is opened.
    List<RenderJob> batch = [];
    UniformGrid? batchPanel;
    void BatchLoaded(object sender, RoutedEventArgs e) { batchPanel = (UniformGrid)sender; ArrangeBatch(); }
    void BatchSized(object sender, SizeChangedEventArgs e) => ArrangeBatch();
    void ArrangeBatch()
    {
        MakeRoom();
        if (batchPanel == null || batch.Count == 0 || Batch.ActualWidth < 1 || Batch.ActualHeight < 1) return;
        // Use the number of columns that shows this shape largest in this window.
        double shape = (double)batch[0].Plan.Width / batch[0].Plan.Height;
        batchPanel.Columns = Enumerable.Range(1, batch.Count).MaxBy(c => Math.Min(Batch.ActualWidth / c, Batch.ActualHeight / Math.Ceiling(batch.Count / (double)c) * shape));
    }
    /// <summary>Puts a render that is running again back in its place in the batch.</summary>
    internal void Replace(RenderJob old, RenderJob again)
    {
        int at = batch.IndexOf(old);
        if (at < 0) return;
        bool open = Batch.IsVisible;
        batch = [.. batch[..at], again, .. batch[(at + 1)..]];
        if (open) ShowBatch(batch);
    }

    /// <summary>Four new pictures from the same words and settings, each with its own seed.</summary>
    internal void MoreLike(Recipe recipe)
    {
        UseSettings(recipe, true);
        (Draft.SeedLocked, Draft.Count) = (false, 4);
        Start();
    }
    // The progress card sits below the grid, not on it.
    void MakeRoom() => Batch.Margin = new(0, 0, 0, Progress.Visibility == Visibility.Visible ? 112 : 0);
    internal void ShowBatch(List<RenderJob> jobs)
    {
        batch = jobs;
        shown = "";
        loading?.Cancel();
        Hide(Welcome, Picture, Video, Painter, PaintBar, ActionBar, Rain);
        Video.Open(null);
        picking = true;
        Batch.ItemsSource = jobs;
        Batch.SelectedItem = null;
        Recent.SelectedItem = null;
        picking = false;
        Batch.Visibility = Visibility.Visible;
        Batch.UpdateLayout();
        ArrangeBatch();
    }
    void BatchChosen(object sender, SelectionChangedEventArgs e)
    {
        if (picking || Batch.SelectedItem is not RenderJob job) return;
        if (job.State == JobState.Done) { ShowJob(job); return; }
        picking = true; Batch.SelectedItem = null; picking = false;
    }
    void FillBar(string file)
    {
        window.FillActions(Actions, file, false);
        if (batch.Any(j => j.Result?.File == file)) Actions.Children.Insert(0, Ui.Button(null, "\uE80A", () => ShowBatch(batch), "IconButton", "Back to the whole batch"));
    }

    void ShowQueue()
    {
        var current = studio.Queue.Current;
        if (current != null && current != live) Follow(current);
        if (current == null && live != null) { live.PropertyChanged -= LiveChanged; live = null; Progress.Visibility = Visibility.Collapsed; }
        int waiting = studio.Queue.Jobs.Count(j => j.State == JobState.Waiting);
        Waiting.Content = waiting == 0 ? "" : waiting == 1 ? "1 more is waiting" : $"{waiting} more are waiting";
        Waiting.Visibility = Ui.Show(waiting > 0);
        MakeRoom();
        Echo();
    }

    void Follow(RenderJob job)
    {
        if (live == job) return;
        if (live != null) live.PropertyChanged -= LiveChanged;
        live = job;
        job.PropertyChanged += LiveChanged;
        Progress.DataContext = job;
        Progress.Visibility = Visibility.Visible;
        MakeRoom();
        Bar.IsIndeterminate = true;
        if (job.Plan.Mode == Mode && !painting) ShowLive();
    }

    void ShowLive()
    {
        if (Batch.IsVisible && batch.Contains(live!)) return;
        shown = "";
        Hide(ActionBar, Batch);
        if (live?.Preview != null) { Hide(Welcome, Video, Rain); Picture.Show(live.Preview); Picture.Visibility = Visibility.Visible; }
        else if (Mode == "text-to-image") { Hide(Picture, Video, Welcome); Rain.Visibility = Visibility.Visible; }
        else Hide(Welcome);
    }

    void LiveChanged(object? sender, PropertyChangedEventArgs e)
    {
        if (live == null) return;
        Bar.IsIndeterminate = !live.Measured;
        if (e.PropertyName == nameof(RenderJob.Preview) && live.Preview != null && live.Plan.Mode == Mode && !painting && shown == "" && !Batch.IsVisible)
        {
            Hide(Welcome, Video, Rain);
            Picture.Show(live.Preview, keepView: true);
            Picture.Visibility = Visibility.Visible;
        }
    }

    internal void JobFinished(RenderJob job)
    {
        if (Batch.IsVisible && batch.Contains(job)) return;
        // Someone who opened one picture of a batch keeps looking at it while the rest finish.
        if (shown != "" && batch.Contains(job) && batch.Any(j => j.Result?.File == shown)) return;
        if (job.State == JobState.Done && job.Plan.Mode == Mode && !painting) ShowJob(job);
        else if (shown == "" && job.Plan.Mode == Mode && studio.Queue.Current == null && !painting) Home();
    }

    // Results
    internal async void ShowJob(RenderJob job)
    {
        if (job.Result is not { } result) return;
        if (job.Plan.Mode != Mode) SetMode(job.Plan.Mode);
        await ShowFile(result.File, job.Plan);
    }

    internal async Task ShowFile(string file, RenderPlan? plan = null)
    {
        shown = file;
        loading?.Cancel();
        StopPainting();
        Hide(Welcome, Batch);
        FillBar(file);
        if (studio.History.Find(file) is { } entry && plan == null) Actions.Children.Insert(0, Ui.Button(null, "\uE81C", () => UseSettings(entry.Recipe), "IconButton", "Use the settings that made this"));
        if (Upscaler.IsVideo(file))
        {
            Hide(Picture, Rain);
            Video.Visibility = ActionBar.Visibility = Visibility.Visible;
            Video.Open(file);
        }
        else await window.Try(async () =>
        {
            var image = await Pictures.Full(file);
            ImageSource? before = null;
            if (plan is { Mode: "image-to-image", Source: not null })
                try { before = Pictures.Decode(await studio.Renderer.FramingPreview(plan.Source, plan.Width, plan.Height, plan.Fit, default, plan.ExpectedSource)); }
                catch (TrinityException) { /* The source moved after rendering. Show the result alone. */ }
            if (shown != file) return;
            Hide(Video, Rain);
            Video.Open(null);
            Picture.Show(image, before, "Original", "Edited");
            Picture.Visibility = ActionBar.Visibility = Visibility.Visible;
        });
        picking = true;
        Recent.SelectedItem = Recent.Items.OfType<Tile>().FirstOrDefault(t => t.File.FullPath == file);
        picking = false;
    }

    void OpenViewer()
    {
        var files = Recent.Items.OfType<Tile>().Select(t => t.File).ToList();
        int index = files.FindIndex(f => f.FullPath == shown);
        if (index >= 0 && !Picture.Comparing) window.ShowViewer(files, index);
    }

    /// <summary>Releases a file that is about to be moved or removed.</summary>
    internal void LetGo(string file) { if (shown == file) Home(); }

    void FillRecent()
    {
        picking = true;
        var old = Recent.Items.OfType<Tile>().ToDictionary(t => t.File);
        Recent.ItemsSource = window.Files.Take(24).Select(f => old.GetValueOrDefault(f) ?? new Tile(f, studio, 144)).ToList();
        Recent.SelectedItem = Recent.Items.OfType<Tile>().FirstOrDefault(t => t.File.FullPath == shown);
        picking = false;
        if (shown != "" && ActionBar.Visibility == Visibility.Visible) FillBar(shown);
    }

    async void RecentChosen(object sender, SelectionChangedEventArgs e) { if (!picking && Recent.SelectedItem is Tile tile) await ShowFile(tile.File.FullPath); }

    async void ProofClick(object sender, RoutedEventArgs e)
    {
        ProofButton.IsEnabled = false;
        var plan = Draft.Plan("");
        string mode = Mode;
        await window.Try(async () =>
        {
            var (first, second) = await Task.Run(() => studio.Renderer.Proof(plan, default));
            if (Mode != mode) return;
            // A source that is still loading must not cover this when it arrives.
            loading?.Cancel();
            Hide(Welcome, Video, Rain, ActionBar, Batch);
            Video.Open(null);
            shown = "";
            Picture.Show(Pictures.Decode(second), Pictures.Decode(first), plan.Motion ? "First frame" : "Original", plan.Motion ? "Last frame" : plan.Treatment);
            Picture.Visibility = Visibility.Visible;
        });
        Echo();
    }

    // Recipes
    internal void UseSettings(Recipe recipe, bool quiet = false)
    {
        SetMode(recipe.Workflow);
        Draft.Apply(recipe.Plan());
        DataContext = null; DataContext = Draft;
        Echo();
        if (Still && studio.Renderer.Selected()?.FileName != recipe.Model)
            window.Toast(studio.Models.Installed().Any(m => m.FileName == recipe.Model) ? "These settings used a different installed model. Choose it under Model for a matching result." : "These settings used a model that is not installed here.", true);
        else if (!quiet) window.Toast(recipe.Painted ? "Settings restored. Paint the area again before editing." : "Settings restored");
        if (recipe.Workflow != "text-to-image" && Draft.Source == null) Home();
    }

    void SaveRecipeClick(object sender, RoutedEventArgs e) => SaveRecipe();
    void OpenRecipeClick(object sender, RoutedEventArgs e) => OpenRecipe(null);
    internal async void SaveRecipe() => await window.Try(() =>
    {
        var d = Draft;
        if (Still && !d.SeedLocked && d.Seed == 0) d.NewSeed();
        var plan = d.Plan(studio.Renderer.Selected()?.FileName ?? "") with { Source = Mode == "text-to-image" ? null : "required", Track = "required", Audio = Enum.Parse<Sound>(d.Audio) };
        var recipe = Recipe.From(plan);
        var dialog = new Microsoft.Win32.SaveFileDialog { Filter = "Trinity recipe|*.trinity.json", FileName = "My recipe.trinity.json", OverwritePrompt = false, Title = "Save recipe" };
        if (dialog.ShowDialog(window) == true) { recipe.Save(dialog.FileName); window.Toast("Recipe saved"); }
        return Task.CompletedTask;
    });
    internal async void OpenRecipe(string? file)
    {
        file ??= window.PickFile("Trinity recipe|*.trinity.json", "Open recipe");
        if (file != null) await window.Try(() => { UseSettings(Recipe.Read(file)); return Task.CompletedTask; });
    }

    internal async Task Reset()
    {
        if (!await window.Ask("Start this workflow over?", "This clears its description and settings. Your files stay where they are.", "Start over", true)) return;
        var fresh = Draft.Default(Mode);
        Draft.PropertyChanged -= DraftChanged;
        fresh.PropertyChanged += DraftChanged;
        fresh.PropertyChanged += (_, _) => window.SaveSoon();
        studio.Settings.Drafts[Mode] = fresh;
        Painter.Clear();
        SetMode(Mode, true);
        window.SaveSoon();
    }
}
