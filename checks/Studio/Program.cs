using System.IO;
using System.Windows;
using System.Windows.Automation;
using System.Windows.Controls;
using System.Windows.Controls.Primitives;
using System.Windows.Media;
using System.Windows.Media.Imaging;
using System.Windows.Threading;
using Trinity;
using Trinity.Engine;

// Drives the real window off screen, in its own folders. Usage: StudioChecks <shots folder> [ui|render]
static partial class Program
{
    static int passed, failed;
    static string shots = "", root = "";
    static MainWindow window = null!;

    static void Check(bool ok, string name) { if (ok) { passed++; return; } failed++; Console.WriteLine("FAIL  " + name); }

    [STAThread]
    static int Main(string[] args)
    {
        shots = Path.GetFullPath(args[0]);
        Directory.CreateDirectory(shots);
        root = Directory.CreateTempSubdirectory("Trinity-checks-").FullName;
        App.UnderTest = true;
        var app = new App { ShutdownMode = ShutdownMode.OnExplicitShutdown };
        app.InitializeComponent();
        app.DispatcherUnhandledException += (_, e) => { failed++; Console.WriteLine("CRASH " + e.Exception); e.Handled = true; app.Dispatcher.InvokeShutdown(); };
        KeepKeysOut();
        app.Dispatcher.InvokeAsync(async () =>
        {
            try { if (args.Contains("render")) await Render(); else if (args.Contains("phone")) await PhoneLinkChecks(args.Contains("real")); else await Interface(); }
            catch (Exception ex) { failed++; Console.WriteLine("CRASH " + ex); }
            window?.Hide();
            app.Dispatcher.InvokeShutdown();
        });
        Dispatcher.Run();
        try { Directory.Delete(root, true); } catch (IOException) { Console.WriteLine("Left behind " + root); }
        if (strayKeys > 0) Console.WriteLine($"Kept {strayKeys} key presses from this PC out of the test window.");
        Console.WriteLine($"{passed} passed, {failed} failed");
        return failed == 0 ? 0 : 1;
    }

    static string Library => Path.Combine(root, "library");
    static string Output => Path.Combine(Library, "Trinity-v2.81.0", "output");
    static string Data => Path.Combine(root, "data");

    static async Task Open(int width, int height, Func<RenderPlan, IProgress<RenderProgress>, CancellationToken, Task<RenderResult>>? render = null)
    {
        Directory.CreateDirectory(Output);
        window = new MainWindow(new Studio(Data, Library, render))
        {
            WindowStartupLocation = WindowStartupLocation.Manual, Left = -20000, Top = 0, ShowInTaskbar = false, ShowActivated = false, WindowState = WindowState.Normal, Width = width, Height = height
        };
        window.Show();
        await Settle();
    }

    static async Task Settle(int ms = 260) { await Task.Delay(ms); await Dispatcher.CurrentDispatcher.InvokeAsync(() => { }, DispatcherPriority.ApplicationIdle); }
    static async Task<bool> Until(Func<bool> done, int seconds = 20)
    {
        for (int i = 0; i < seconds * 20; i++) { if (done()) return true; await Task.Delay(50); }
        return false;
    }

    // Someone may be using this PC. Their keys must not reach the hidden test window.
    static int strayKeys;
    [System.Runtime.InteropServices.DllImport("user32.dll")] static extern bool PostMessage(IntPtr window, int message, IntPtr key, IntPtr detail);
    static void KeepKeysOut() => System.Windows.Interop.ComponentDispatcher.ThreadFilterMessage += (ref System.Windows.Interop.MSG m, ref bool handled) =>
    {
        if (m.message is < 0x0100 or > 0x0109) return;
        handled = true; if (m.message is 0x0100 or 0x0104) strayKeys++;
    };

    static async Task Shot(string name)
    {
        await Settle();
        var view = (FrameworkElement)window.Content;
        double scale = (view.LayoutTransform as ScaleTransform)?.ScaleX ?? 1; var size = new Rect(0, 0, view.ActualWidth * scale, view.ActualHeight * scale);
        var picture = new RenderTargetBitmap((int)size.Width, (int)size.Height, 96, 96, PixelFormats.Pbgra32);
        var back = new DrawingVisual();
        using (var dc = back.RenderOpen()) { dc.DrawRectangle(window.Background, null, size); dc.DrawRectangle(new VisualBrush(view) { Stretch = Stretch.None, ViewboxUnits = BrushMappingMode.Absolute, Viewbox = size }, null, size); }
        picture.Render(back);
        var png = new PngBitmapEncoder();
        png.Frames.Add(BitmapFrame.Create(picture));
        using var file = File.Create(Path.Combine(shots, name + ".png"));
        png.Save(file);
    }

    static IEnumerable<T> All<T>(DependencyObject parent) where T : DependencyObject
    {
        for (int i = 0; i < VisualTreeHelper.GetChildrenCount(parent); i++)
        {
            var child = VisualTreeHelper.GetChild(parent, i);
            if (child is T match) yield return match;
            foreach (var deeper in All<T>(child)) yield return deeper;
        }
    }

    static void Click(ButtonBase button) { button.RaiseEvent(new RoutedEventArgs(ButtonBase.ClickEvent)); if (button is RadioButton r) r.IsChecked = true; }
    static ButtonBase? Button(string name, DependencyObject? within = null) => All<ButtonBase>(within ?? window).FirstOrDefault(b => b.IsVisible && (b.Content as string == name || AutomationProperties.GetName(b) == name));

    // Every control must be reachable by name and none may be cut off by its page.
    static void Inspect(string screen)
    {
        foreach (var control in All<Control>(window).Where(c => c.IsVisible && c is ButtonBase or TextBox or ComboBox or Slider or ListBox && c.TemplatedParent == null))
        {
            var peer = System.Windows.Automation.Peers.UIElementAutomationPeer.CreatePeerForElement(control);
            Check(!string.IsNullOrWhiteSpace(peer?.GetName()) || control is ListBox, $"{screen}: a {control.GetType().Name} has no name ({control.Name})");
        }
        foreach (var words in All<TextBlock>(window).Where(t => t.IsVisible && t.Text.Length > 1 && t.TextTrimming == TextTrimming.None && t.TextWrapping == TextWrapping.NoWrap))
            Check(words.ActualWidth + .5 >= words.DesiredSize.Width - words.Margin.Left - words.Margin.Right, $"{screen}: cut off “{words.Text}”");
    }

    static string Sample(string name, int width, int height, Color a, Color b)
    {
        var visual = new DrawingVisual();
        using (var dc = visual.RenderOpen())
        {
            dc.DrawRectangle(new LinearGradientBrush(a, b, 60), null, new(0, 0, width, height));
            var random = new Random(name.Length * 31 + width);
            for (int i = 0; i < 9; i++) dc.DrawEllipse(new SolidColorBrush(Color.FromArgb(70, 255, 255, 255)), null, new(random.Next(width), random.Next(height)), random.Next(20, 150), random.Next(20, 150));
        }
        var image = new RenderTargetBitmap(width, height, 96, 96, PixelFormats.Pbgra32);
        image.Render(visual);
        var png = new PngBitmapEncoder(); png.Frames.Add(BitmapFrame.Create(image));
        string path = Path.Combine(Output, name);
        using (var file = File.Create(path)) png.Save(file);
        return path;
    }

    static async Task<RenderResult> Pretend(RenderPlan plan, IProgress<RenderProgress> progress, CancellationToken ct)
    {
        var preview = File.ReadAllBytes(Directory.GetFiles(Output, "a-*.png")[0]);
        for (int i = 1; i <= 10; i++) { await Task.Delay(60, ct); progress.Report(new($"Step {i} of 10", i / 10d, 10 - i, preview)); }
        if (plan.Prompt.Contains("fail")) throw new TrinityException("The model file changed. Check it in Models.");
        string id = Guid.NewGuid().ToString("N"), file = Path.Combine(Output, $"Trinity-{id}-1.png");
        File.Copy(Directory.GetFiles(Output, "b-*.png")[0], file);
        File.SetLastWriteTimeUtc(file, DateTime.UtcNow);
        return new(id, file, new(768, 512, false, false), plan, DateTime.UtcNow, TimeSpan.FromSeconds(9));
    }

    static async Task Interface()
    {
        Directory.CreateDirectory(Output);
        string wide = Sample("a-harbor.png", 768, 512, Color.FromRgb(20, 60, 120), Color.FromRgb(240, 150, 90));
        Sample("b-meadow.png", 512, 768, Color.FromRgb(20, 110, 90), Color.FromRgb(230, 230, 120));
        Sample("c-night.png", 1024, 512, Color.FromRgb(30, 10, 70), Color.FromRgb(80, 200, 255));
        Sample("d-rose.png", 512, 512, Color.FromRgb(150, 30, 80), Color.FromRgb(255, 200, 190));
        await Open(1440, 900, Pretend);
        var create = window.Create;
        await Until(() => window.Files.Count == 4);
        Check(window.Files.Count == 4, "the gallery finds four results");
        await Shot("01-create"); Inspect("create");

        // Drafts stay with their own workflow.
        create.Draft.Prompt = "a small red boat";
        create.SetMode("image-to-image");
        Check(create.Draft.Prompt == "", "each workflow has its own description");
        await Shot("02-edit-empty"); Inspect("edit");
        await create.UseAsync(wide, "image-to-image");
        Check(create.Draft.Source == wide && (create.Draft.Width, create.Draft.Height) == (768, 512), "the shape follows the source");
        create.Draft.Prompt = "a harbor at night";
        Click(create.PaintButton);
        create.Painter.Add(() => new(new Point[] {new(200, 200), new(420, 260), new(500, 340)}));
        await Shot("03-edit-paint"); Inspect("paint");
        var mask = create.Painter.Png();
        Check(mask != null && Pictures.Decode(mask) is { PixelWidth: 768, PixelHeight: 512 }, "the painted area matches the output size");
        create.Draft.Width = 512;
        Check(!create.Painter.HasPaint, "changing the shape clears paint that no longer fits");
        create.Draft.Width = 768;
        await Settle(600);

        create.SetMode("image-to-video"); Check(create.SoundBox.SelectedItem != null, "animate shows its sound choice"); await Shot("04-animate-empty"); Inspect("animate");
        await create.UseAsync(wide, "image-to-video"); create.Advanced.IsExpanded = true; await Shot("05-animate"); Inspect("animate with a picture"); create.Advanced.IsExpanded = false;
        foreach (var (menu, count, shot) in new[] { (create.StyleBox, Styles.Names.Length, ""), (create.LookBox, RenderPlan.Grades.Length, ""), (create.MoveBox, RenderPlan.Moves.Length, "moves") })
            Check(menu.Items.Count == count && menu.Items.Cast<string>().All(n => Samples.For(n).Width > 0) && new Samples().Convert("Unknown", typeof(ImageSource), "", null!) == null, "every choice has a picture " + shot);
        foreach (var (menu, name) in new[] { (create.MoveBox, "32-moves"), (create.StyleBox, "33-styles") })
        {
            if (menu == create.StyleBox) create.SetMode("text-to-image");
            menu.IsDropDownOpen = true; await Settle(500);
            var sheet = (FrameworkElement)((System.Windows.Controls.Primitives.Popup)menu.Template.FindName("PART_Popup", menu)).Child;
            var shot = new RenderTargetBitmap((int)Math.Ceiling(sheet.ActualWidth * 1.5) + 40, (int)Math.Ceiling(sheet.ActualHeight * 1.5) + 40, 144, 144, PixelFormats.Pbgra32);
            shot.Render(sheet);
            var png = new PngBitmapEncoder(); png.Frames.Add(BitmapFrame.Create(shot)); using (var file = File.Create(Path.Combine(shots, name + ".png"))) png.Save(file);
            Check(sheet.ActualHeight > 200, "the picture menu opens"); menu.IsDropDownOpen = false; await Settle(200);
        }
        create.SetMode("image-to-video");
        var lit = Glow.Soften((BitmapSource)Samples.For(Styles.None));
        Check(lit.PixelWidth == 40 && lit.IsFrozen, "the glow is a small, finished picture");
        Click(create.ProofButton);
        Check(await Until(() => create.Picture.Comparing), "a preview compares the first and last frames");
        await Settle(500); Check(create.Picture.Comparing, "a source that loads late does not cover the preview");
        await Shot("06-animate-preview");
        create.SetMode("video-to-video"); await Shot("07-color"); Inspect("color");

        // Queue
        create.SetMode("text-to-image");
        Check(create.Draft.Prompt == "a small red boat", "a description comes back with its workflow");
        create.Draft.Count = 2; create.Draft.SeedLocked = true; create.Draft.Seed = 41;
        Check(create.Start(), "a render starts");
        create.Draft.Prompt = "a second idea"; create.Draft.Count = 1;
        Check(create.Start(), "another render can be queued while one runs");
        await Settle(320);
        await Shot("08-rendering"); Inspect("rendering");
        var jobs = window.Studio.Queue.Jobs;
        Check(jobs.Count == 3 && jobs[1].Plan.Seed == 42 && jobs[2].Plan.Prompt == "a second idea", "queued renders keep their own settings and seeds");
        window.Studio.Queue.Cancel(jobs[1]);
        await window.Studio.Queue.Work; await Settle(500);
        Check(jobs[0].State == JobState.Done && jobs[1].State == JobState.Cancelled && jobs[2].State == JobState.Done, "one stopped render does not stop the others");
        Check(create.Shown == jobs[2].Result!.File, "the newest result is on the canvas");
        await Shot("09-result"); Inspect("result");
        // The batch waits in a grid, and the queue can be changed.
        create.Draft.Prompt = "four little boats"; create.Draft.Count = 4; create.Start(); await Settle(500);
        Check(create.Batch.IsVisible && create.Batch.Items.Count == 4, "a batch shows as a grid"); Check(All<UniformGrid>(create.Batch).First().Columns == 2, "four wide pictures take two columns here"); await Shot("34-batch-forming"); Inspect("batch");
        var four = jobs.TakeLast(4).ToArray();
        window.Studio.Queue.DoNext(four[3]);
        Check(jobs.First(j => j.State == JobState.Waiting) == four[3], "a waiting render can go next");
        window.ShowQueue(); await Settle(300); await Shot("35-queue"); Inspect("queue");
        var panel = All<Trinity.Pages.QueuePanel>(window).Single();
        Check(panel.List.Items.Count == jobs.Count && (Button("Do this next", panel) != null) == jobs.Any(j => j.State == JobState.Waiting) && Button("Try again", panel) != null && Button("Show it", panel) != null, "the queue offers what fits each render");
        window.Studio.Queue.Cancel(four[2]);
        await window.Studio.Queue.Work; await Settle(400);
        Check(panel.Count.Text == "Nothing is waiting", "the open queue keeps up");
        Click(Button("Try again", panel)!); await window.Studio.Queue.Work; await Settle(400);
        Check(jobs.All(j => j != four[2]) && jobs[^1].State == JobState.Done, "a stopped render can run again");
        window.CloseOverlay(); create.ShowBatch([.. four]); await Settle(300);
        Check(four.Where(j => j.State == JobState.Done).All(j => j.Picture != null), "finished pictures fill the grid"); await Shot("36-batch");
        // Start loading a source, then open the batch before it arrives.
        create.SetMode("image-to-image"); create.SetMode("text-to-image"); create.ShowBatch([.. four]); await Settle(900);
        Check(create.Batch.IsVisible && create.Picture.Visibility != Visibility.Visible, "a source that loads late does not cover the batch");
        create.Batch.SelectedItem = four[0];
        Check(await Until(() => create.Shown == four[0].Result!.File && Button("Back to the whole batch") != null), "one picture of a batch opens"); Click(Button("Back to the whole batch")!); await Settle(200);
        Check(create.Batch.IsVisible, "and the batch is one click away");
        window.ShowDescriptions(); await Settle(300); await Shot("37-descriptions"); window.CloseOverlay();
        Check(window.Studio.History.Descriptions().First().Description == "four little boats", "earlier descriptions are listed newest first");
        // More of the same, and the taskbar.
        int before = jobs.Count;
        create.Batch.SelectedItem = four[0]; await Until(() => Button("Make four more like this") != null);
        Click(Button("Make four more like this")!); await Settle(200);
        Check(jobs.Count == before + 4 && jobs.TakeLast(4).All(j => j.Plan.Prompt == "four little boats") && jobs.TakeLast(4).Select(j => j.Plan.Seed).Distinct().Count() == 4, "four more like this use the same words and new seeds");
        Check(window.Taskbar.ProgressState != System.Windows.Shell.TaskbarItemProgressState.None, "the taskbar shows progress");
        window.Studio.Queue.CancelAll(); await window.Studio.Queue.Work; await Settle();
        Check(window.Taskbar.ProgressState == System.Windows.Shell.TaskbarItemProgressState.None, "and clears when nothing is left");
        create.Draft.Count = 1;
        create.Draft.Prompt = "please fail"; create.Start(); await window.Studio.Queue.Work; await Settle();
        Check(All<TextBlock>(window.Toasts).Any(t => t.Text.Contains("model file changed")), "a failure is explained");
        await Shot("10-failure");
        window.Toasts.Children.Clear();

        // Gallery
        window.Go("Gallery"); await Settle(500);
        Check(window.Gallery.Matches == 10, "the gallery shows new results");
        await Shot("11-gallery"); Inspect("gallery");
        window.Gallery.List.SelectedItem = window.Gallery.List.Items.OfType<Trinity.Pages.Tile>().First(t => window.Studio.History.Find(t.File.Name)?.Recipe.Description == "a second idea"); await Settle(500);
        await Shot("12-gallery-item"); Inspect("gallery item");
        Check(window.Studio.History.Find(window.Gallery.Selected!.Name)?.Recipe.Description == "a second idea", "the gallery knows what made a result");
        window.Gallery.Find("second idea"); Check(window.Gallery.Matches == 1, "search finds words from a description");
        window.Gallery.Find("nothing like this"); await Shot("13-gallery-none"); Check(window.Gallery.Matches == 0, "an empty search says so");
        window.Gallery.Find("");
        await window.Star(true, window.Files.First(f => f.Name == "a-harbor.png"));
        window.Gallery.Find("", "favorites"); Check(window.Gallery.Matches == 1, "favorites are saved and filtered"); window.Gallery.Find("");
        create.Draft.Prompt = "something else";
        window.Gallery.List.SelectedIndex = 0; await Settle(); Click(window.Gallery.Again); await Settle();
        Check(create.Draft.Prompt != "something else" && window.Page == "Create", "settings can be used again");
        var opening = System.Diagnostics.Stopwatch.StartNew(); window.ShowViewer(window.Files, 0);
        Check(await Until(() => All<PictureView>(window.Overlay).Any(v => v.Image != null)), "the viewer shows the picture"); Console.WriteLine($"viewer: {opening.ElapsedMilliseconds} ms");
        await Settle(400); await Shot("14-viewer"); Inspect("viewer");
        Click(Button("Add to favorites", window.Overlay)!);
        Check(await Until(() => Button("Remove favorite", window.Overlay) != null), "a favorite can be marked in the viewer");
        Click(Button("Remove favorite", window.Overlay)!); await Until(() => Button("Add to favorites", window.Overlay) != null);
        Click(Button("Recycle  ·  Delete", window.Overlay)!); await Settle(300);
        Check(All<TextBlock>(window.Overlay).Any(t => t.Text == "Move to the Recycle Bin?"), "the viewer asks before recycling");
        Click(Button("Cancel", window.Overlay)!); await Settle(300);
        Check(window.Files.Count == 10 && All<PictureView>(window.Overlay).Any(), "saying no goes back to the viewer");
        Click(Button("Edit this picture", window.Overlay)!); await Settle();
        Check(!window.Overlay.IsVisible && create.Mode == "image-to-image", "an action from the viewer opens the right place"); create.SetMode("text-to-image");

        // Several results at once.
        window.Go("Gallery"); window.Gallery.Find(""); await Settle();
        var list = window.Gallery.List; list.SelectedItems.Clear(); foreach (object tile in list.Items.Cast<object>().Take(3).ToArray()) list.SelectedItems.Add(tile);
        await Settle(400); await Shot("38-several"); Inspect("several");
        Check(window.Gallery.ItemName.Text == "3 results", "several results can be picked");
        Click(Button("Add to favorites", window.Gallery.Actions)!);
        Check(await Until(() => window.Files.Count(f => f.Favorite) >= 3 && Button("Remove favorites", window.Gallery.Actions) != null), "they become favorites together and stay picked");
        string copies = Directory.CreateDirectory(Path.Combine(root, "copies")).FullName; var three = window.Files.Take(3).ToArray();
        await window.SaveCopies(three, copies); await window.SaveCopies(three, copies);
        Check(Directory.GetFiles(copies).Length == 6, "copies never replace each other");
        Click(Button("Remove favorites", window.Gallery.Actions)!); await Until(() => Button("Add to favorites", window.Gallery.Actions) != null);
        Click(Button("Recycle", window.Gallery.Actions)!); await Settle(300);
        Check(All<TextBlock>(window.Overlay).Any(t => t.Text.StartsWith("3 results leave")), "the question says how many"); Click(Button("Cancel", window.Overlay)!); await Settle();
        list.SelectedItems.Clear(); list.SelectedIndex = 0; await Settle(300);
        Check(window.Gallery.Several.Visibility != Visibility.Visible && window.Gallery.RenameButton.IsVisible, "one result shows its own details again");

        // Other pages
        window.Go("Enlarge"); await Shot("15-enlarge-empty"); Inspect("enlarge");
        await window.Enlarge.Open(wide); window.Enlarge.Exact.IsChecked = true; Click(window.Enlarge.Go); await window.Enlarge.Work; await Settle();
        Check(window.Enlarge.Result != null && window.Enlarge.Picture.Comparing, "enlarging works and compares");
        await Shot("16-enlarged"); Inspect("enlarged");
        window.Go("Frames"); await Shot("17-frames"); Inspect("frames");
        window.Go("Models"); await Shot("18-models"); Inspect("models");
        window.Go("Settings"); await window.Settings.CheckSetup(); await Shot("19-settings"); Inspect("settings");
        Check(window.Settings.SetupText.Text == "Everything is ready.", "the setup check passes");
        window.ShowPalette(); await Shot("20-find"); Inspect("find"); window.CloseOverlay();
        window.ShowShortcuts(); await Shot("21-shortcuts");
        int kept = strayKeys; PostMessage(new System.Windows.Interop.WindowInteropHelper(window).Handle, 0x0100, 0x1B, 0); await Settle();
        Check(strayKeys > kept && window.Overlay.IsVisible, "a real key press cannot disturb this test"); strayKeys = kept; window.CloseOverlay();
        var ask = window.Ask("Stop and close?", "Trinity is still working on 2 renders.", "Stop and close", true); await Shot("22-question");
        Click(Button("Cancel", window.Overlay)!); Check(!await ask, "a question can be declined");

        // Sizes
        window.Toasts.Children.Clear(); window.Go("Create"); create.Home();
        (window.Width, window.Height) = (980, 640); await Settle(400); await Shot("23-small"); Inspect("small window");
        create.SetMode("image-to-image"); await Shot("24-small-edit"); Check(create.PromptBox.ActualWidth > 150, $"the description keeps its room in a small window ({create.PromptBox.ActualWidth:0})"); Inspect("small edit");
        window.Go("Gallery"); await Shot("25-small-gallery"); Inspect("small gallery");
        window.Go("Settings"); await Shot("26-small-settings"); window.Go("Models"); await Shot("27-small-models"); Inspect("small models");
        (window.Width, window.Height) = (3440, 1400); window.Go("Create"); create.SetMode("text-to-image"); await Settle(400); await Shot("28-ultrawide"); Inspect("ultrawide");
        window.Go("Gallery"); await Shot("29-ultrawide-gallery");

        // One size for everything.
        var face = (FrameworkElement)window.Content; double normal = face.ActualWidth;
        window.Go("Settings"); Click(Button("Size 150%")!); await Settle();
        Check(Math.Abs(normal / face.ActualWidth - 1.5) < .01 && window.Studio.Settings.Scale == 1.5, "everything grows together"); await Shot("39-large"); Inspect("large");
        window.Studio.Settings.Step(1); Check(window.Studio.Settings.Scale == 1.5, "the largest size is the last");
        (window.Width, window.Height) = (980, 640); await Settle(300);
        Check(face.ActualWidth > 950, $"a small window keeps its layout ({face.ActualWidth:0})");
        window.Studio.Settings.Step(-1); Check(All<RadioButton>(window.Settings.Scales).Single(r => r.IsChecked == true).Content as string == "130%", "Settings shows the size chosen with the keyboard");
        (window.Width, window.Height) = (1440, 900); window.Go("Create"); await Settle(300); await Shot("39-create-large"); Inspect("large create");
        var opened = All<ComboBox>(create).First(c => c.IsVisible); opened.IsDropDownOpen = true; await Settle(400);
        var item = (FrameworkElement)opened.ItemContainerGenerator.ContainerFromIndex(0);
        double drawn = (item.PointToScreen(new(item.ActualWidth, 0)) - item.PointToScreen(new())).X / item.ActualWidth, plain = (window.PointToScreen(new(100, 0)) - window.PointToScreen(new())).X / 100;
        Check(Math.Abs(drawn / plain - 1.3) < .02, $"menus grow with everything else ({drawn / plain:0.00})"); opened.IsDropDownOpen = false;
        window.Studio.Settings.Scale = 7; Check(window.Studio.Settings.Scale == 1, "an impossible size becomes the normal one"); window.Studio.Settings.Scale = 1.15;

        // Preferences survive a restart, and a damaged file does not stop the app.
        create.Draft.Prompt = "remember me"; create.Draft.Style = "Noir?"; Check(window.SaveNow(), "preferences are saved");
        window.Hide(); await Open(1440, 900, Pretend);
        Check(window.Create.Draft.Prompt == "remember me" && window.Create.Draft.Style == Styles.None, "drafts return and bad values are repaired"); Check(window.Studio.Settings.Scale == 1.15, "the size is remembered"); window.Studio.Settings.Scale = 1;
        window.Hide();
        File.WriteAllText(Path.Combine(Data, "studio.json"), "{ broken"); File.AppendAllText(Path.Combine(Data, "history.jsonl"), "{ broken\n");
        await Open(1440, 900, Pretend);
        Check(window.Create.Draft.Prompt == "" && File.Exists(Path.Combine(Data, "studio.json.unreadable")), "a damaged preferences file is kept and replaced");
        Check(window.Studio.History.Count >= 2 && window.Studio.History.Skipped == 1, "one damaged history line is skipped");
    }

    static byte[] Pixels(string file)
    {
        var image = new FormatConvertedBitmap(Pictures.Decode(File.ReadAllBytes(file)), PixelFormats.Bgra32, null, 0);
        var data = new byte[image.PixelWidth * image.PixelHeight * 4]; image.CopyPixels(data, image.PixelWidth * 4, 0); return data;
    }

    // Real renders on this PC's graphics card, saved to the test folder.
    static async Task Render()
    {
        await Open(1440, 900);
        var create = window.Create; var queue = window.Studio.Queue;
        async Task<RenderJob> Make(string name, int seconds = 240)
        {
            Check(create.Start(), name + " starts");
            var job = queue.Jobs[^1];
            Check(await Until(() => !job.Active, seconds) && job.State == JobState.Done, $"{name} finishes ({job.State}: {job.Stage})");
            await queue.Work; await Settle(900);
            Console.WriteLine($"{name}: {job.Result?.Took.TotalSeconds:0.0} s  {job.Result?.Info}");
            return job;
        }
        create.Draft.Prompt = "a lighthouse on a rocky coast at sunset, warm light in the window"; create.Draft.Style = "Cinematic"; create.Draft.Steps = 14; create.Draft.SeedLocked = true; create.Draft.Seed = 7;
        bool preview = false; var gentle = new HashSet<RenderJob>();
        queue.Changed += () => { if (queue.Current is { } j) j.PropertyChanged += (_, _) => { preview |= j.Preview != null; if (j.Stage.StartsWith("Low graphics memory")) gentle.Add(j); }; };
        var first = await Make("picture");
        Check(preview, "a live preview arrives while rendering"); await Shot("40-real-picture");
        var again = await Make("the same picture");
        if (first.Result != null && again.Result != null) {
            byte[] one = Pixels(first.Result.File), two = Pixels(again.Result.File);
            // When another program fills the graphics card, one of the two may finish on the processor, which rounds a little differently.
            double apart = one.Zip(two, (a, b) => Math.Abs(a - b)).Average(); bool mixed = gentle.Contains(first) != gentle.Contains(again);
            if (mixed) Console.WriteLine($"graphics memory ran short once, average difference {apart:0.000}");
            Check(mixed ? apart < 3 : apart == 0, $"the same seed gives the same picture (average difference {apart:0.000}, short of memory {gentle.Contains(first)} {gentle.Contains(again)})");
        }
        string source = first.Result!.File;

        await create.UseAsync(source, "image-to-image"); create.Draft.Prompt = "a lighthouse on a rocky coast, a full moon in a starry night sky"; create.Draft.Steps = 14; create.Draft.Strength = .8;
        Click(create.PaintButton); create.Painter.Brush(170); create.Painter.Add(() => new(new Point[] {new(60, 80), new(300, 80), new(700, 80)})); await Shot("41-real-paint");
        var edited = await Make("painted edit"); await Shot("42-real-edit");
        if (edited.Result != null)
        {
            var old = Pixels(source); var now = Pixels(edited.Result.File); long inside = 0, outside = 0;
            for (int y = 0; y < 512; y++) for (int x = 0; x < 768; x++) { int i = (y * 768 + x) * 4, d = Math.Abs(old[i] - now[i]) + Math.Abs(old[i + 1] - now[i + 1]) + Math.Abs(old[i + 2] - now[i + 2]); if (y > 230) outside += d; else if (y is > 40 and < 120 && x is > 120 and < 640) inside += d; }
            Console.WriteLine($"change inside paint {inside}, outside {outside}");
            Check(inside > 100000 && outside == 0, "only the painted area changes");
        }

        await create.UseAsync(source, "image-to-video"); create.Draft.Length = 2; create.Draft.Loop = true; create.Draft.Move = "Drift"; create.Draft.Audio = "Score";
        var movie = await Make("camera move with music"); await Shot("43-real-move");
        Check(movie.Result?.Info is { Audio: "aac", Frames: 94 }, "the video has its music and exact length");
        Check(await Until(() => create.Video.Opened && create.Video.Length > 3 && create.Video.Position > .3, 15), $"the video really plays ({create.Video.Opened} {create.Video.Length} {create.Video.Position})"); await Shot("43-real-move");

        await create.UseAsync(movie.Result!.File, "video-to-video"); create.Draft.Look = "Teal and amber"; create.Draft.Amount = .7; create.Draft.Steady = true;
        var colored = await Make("color look");
        Check(colored.Result?.Info is { Audio: "aac", Frames: 94 }, "a color look keeps sound and timing");

        create.MoreLike(window.Studio.History.Find(source)!.Recipe);
        var more = queue.Jobs.TakeLast(4).ToArray();
        Check(create.Batch.IsVisible && more.All(j => j.Active), "four more like this start in a grid");
        Check(await Until(() => more[1].Preview != null && more[0].Picture != null, 240), "the grid fills while it works"); await Shot("46-real-batch-forming");
        await queue.Work; await Settle(900); await Shot("47-real-batch");
        Check(more.All(j => j.State == JobState.Done) && more.Select(j => Convert.ToHexString(System.Security.Cryptography.SHA256.HashData(File.ReadAllBytes(j.Result!.File)))).Distinct().Count() == 4, "four different pictures");
        window.Go("Frames"); Check(await window.Frames.Open(movie.Result.File) && await window.Frames.SaveAt(1.2), "a frame is saved"); await Shot("44-real-frame");
        window.Go("Enlarge"); await window.Enlarge.Open(source); Check(window.Enlarge.Ai.IsChecked == true, "AI detail is offered"); Click(window.Enlarge.Go); await window.Enlarge.Work;
        Check(window.Enlarge.Result != null, "AI enlarging works"); await Shot("45-real-enlarge");
        Check(Directory.GetDirectories(Output).Length == 0, "no temporary folders are left");

        create.SetMode("text-to-image"); create.Draft.Steps = 40; create.Start(); await Until(() => queue.Current?.Fraction > .1, 60); queue.CancelAll(); await queue.Work; await Settle(500);
        Check(queue.Jobs[^1].State == JobState.Cancelled && Directory.GetDirectories(Output).Length == 0, "stopping midway leaves nothing behind");
    }
}
