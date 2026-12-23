using System.IO;
using System.Windows;
using System.Windows.Input;
using System.Windows.Threading;
using TrinityNative;
using TrinityNative.Core;

internal static partial class Layout
{
    static void TestSetup(TrinityClient client, string? output)
    {
        var w = new MainWindow(client, true);
        var root = (FrameworkElement)w.Content;
        var missing = new MainWindow.SetupReport(false, false, false, false);
        var video = new MainWindow.SetupReport(true, false, false, false);
        var ready = new MainWindow.SetupReport(true, true, true, true);
        w.ProbeSetup = _ => Task.FromResult(missing);
        bool Open() => w.SetupOverlay.Visibility == Visibility.Visible;
        Rect Bounds(FrameworkElement part) => new(part.TranslatePoint(new Point(), root), part.RenderSize);
        void Header(int width)
        {
            Draw(w, width, 580, "setup-header", null);
            var area = new Rect(0, 0, width, 580);
            var buttons = new[] { w.SetupButton, w.Start, w.FindTools, w.FilesButton, w.UpscaleFile, w.Capture, w.Refresh };
            double last = 0;
            foreach (var button in buttons.Where(b => b.Visibility == Visibility.Visible).OrderBy(b => Bounds(b).Left))
            {
                var box = Bounds(button);
                Check(area.Contains(box) && box.Width >= 24 && box.Height >= 20 && box.Left >= last,
                    $"header at {width}, {button.Name}: {box}, previous button ends at {last}");
                last = box.Right;
            }
        }
        void DraftIntact()
        {
            Check(w.Renderer.SelectedIndex == 3 && w.Prompt.Text == "Quiet light over the bay" &&
                  w.Negative.Text == "Fog" && w.Seed.Text == "0" && w.Output.Source == null,
                "setup never replaces the active workflow or draft");
        }
        void LayoutSetup(int width, int height, string state)
        {
            Draw(w, width, height, "setup-" + state, output);
            var area = new Rect(0, 0, width, height);
            foreach (var control in new FrameworkElement[] { w.SetupTitle, w.SetupAdvice, w.ExitSetup, w.RecheckSetup,
                         w.MediaState, w.AiState, w.ModelState, w.UpscaleState })
            {
                var box = Bounds(control);
                Check(control.Visibility == Visibility.Visible && area.Contains(box) && box.Width >= 24 && box.Height >= 10,
                    $"setup {state} {control.Name} fits at {width}: {box}");
            }
            Check(Open() && w.ExitSetup.IsEnabled && w.RecheckSetup.IsEnabled && w.SetupTitle.Text.Length > 0,
                "completed check leaves close and retry available");
            DraftIntact();
        }
        void Status(MainWindow.SetupReport report)
        {
            Check(Open() && w.MediaState.Text == (report.Media ? "Found" : "Missing") &&
                  w.AiState.Text == (report.Ai ? "Found" : "Missing") &&
                  w.ModelState.Text == (report.Model ? "Selected" : "Choose") &&
                  w.UpscaleState.Text == (report.Upscaler ? "Found" : "Missing"),
                "setup reflects each independent local capability");
        }
        async Task Recheck(MainWindow.SetupReport report)
        {
            w.ProbeSetup = _ => Task.FromResult(report);
            Click(w.RecheckSetup);
            await w.SetupWork;
            Status(report);
        }
        // Check the offline renderer's wider header without starting any service.
        foreach (int renderer in new[] { 0, 3 })
        {
            w.Renderer.SelectedIndex = renderer;
            foreach (int width in new[] { 877, 895, 1020, 1160, 1360, 3440 }) Header(width);
        }
        Check(!Open() && w.SetupButton.Visibility == Visibility.Visible && w.SetupButton.IsEnabled,
            "open setup from the native header");
        w.Prompt.Text = "Quiet light over the bay";
        w.Negative.Text = "Fog";
        w.Seed.Text = "0";
        Pump(async () =>
        {
            Click(w.SetupButton);
            await w.SetupWork;
            Status(missing);
            LayoutSetup(895, 580, "missing");
            await Recheck(video);
            LayoutSetup(895, 580, "video");
            await Recheck(new MainWindow.SetupReport(true, true, false, true));
            await Recheck(ready);
            LayoutSetup(1360, 860, "ready");

            const string marker = "synthetic-private-directory";
            w.ProbeSetup = _ => throw new IOException("Cannot open " + marker + "/example.png");
            Click(w.RecheckSetup);
            await w.SetupWork;
            LayoutSetup(895, 580, "error");
            Check(w.SetupTitle.Text.Contains("check", StringComparison.OrdinalIgnoreCase) &&
                  !ShowsText(w.SetupOverlay, marker) && !w.SetupTitle.Text.Contains(marker) && !w.Status.Text.Contains(marker),
                "a failed probe explains how to check again without displaying the local path");
            Check(new[] { w.MediaState, w.AiState, w.ModelState, w.UpscaleState }.All(state => state.Text == "Unknown"),
                "a failed probe never leaves stale success indicators");
            await Recheck(video);

            // Ignore cancellation in the old probe so it really does return after a newer check.
            var entered = new TaskCompletionSource<CancellationToken>(TaskCreationOptions.RunContinuationsAsynchronously);
            var oldResult = new TaskCompletionSource<MainWindow.SetupReport>(TaskCreationOptions.RunContinuationsAsynchronously);
            w.ProbeSetup = token =>
            {
                entered.TrySetResult(token);
                return oldResult.Task;
            };
            Click(w.RecheckSetup);
            var earlier = w.SetupWork;
            string newestTitle;
            try
            {
                var token = await entered.Task.WaitAsync(TimeSpan.FromSeconds(10));
                await w.Dispatcher.InvokeAsync(() => { }, DispatcherPriority.ApplicationIdle);
                Check(Open() && !earlier.IsCompleted && !w.RecheckSetup.IsEnabled && w.ExitSetup.IsEnabled,
                    "a pending check leaves the dispatcher responsive and prevents duplicate retries");
                Click(w.ExitSetup);
                Check(!Open() && token.IsCancellationRequested, "closing setup cancels the pending probe without waiting");
                DraftIntact();

                w.ProbeSetup = _ => Task.FromResult(ready);
                Click(w.FindTools);
                w.FindQuery.Text = "setup";
                Check(w.FindResults.SelectedItem is MainWindow.ToolItem { Shortcut: "F6" } && w.FinderKey(Key.Enter),
                    "setup is searchable and announces F6");
                await w.FinderWork;
                await w.SetupWork;
                Check(w.FinderOverlay.Visibility == Visibility.Collapsed && !ReferenceEquals(earlier, w.SetupWork),
                    "the finder starts a fresh setup check");
                Status(ready);
                newestTitle = w.SetupTitle.Text;
            }
            finally
            {
                oldResult.TrySetResult(missing);
                try { await earlier.WaitAsync(TimeSpan.FromSeconds(10)); }
                catch (OperationCanceledException) when (earlier.IsCanceled) { }
            }
            await w.Dispatcher.InvokeAsync(() => { }, DispatcherPriority.ApplicationIdle);
            Status(ready);
            Check(w.SetupTitle.Text == newestTitle && w.RecheckSetup.IsEnabled,
                "late results cannot overwrite a newer setup check");
            Click(w.ExitSetup);
            Check(!Open(), "return from setup");
            var shortcut = new KeyEventArgs(Keyboard.PrimaryDevice, new LayoutInput(), 0, Key.F6)
                { RoutedEvent = Keyboard.PreviewKeyDownEvent };
            w.RaiseEvent(shortcut);
            await w.SetupWork;
            Status(ready);
            w.SetupOverlay.RaiseEvent(new MouseButtonEventArgs(Mouse.PrimaryDevice, Environment.TickCount, MouseButton.Left)
                { RoutedEvent = UIElement.MouseDownEvent, Source = w.SetupOverlay });
            Check(!Open(), "setup opens with F6 and closes on the backdrop");
            DraftIntact();
        });
        Console.WriteLine("Passed synthetic setup checks, responsive header, retry, privacy, cancellation and stale result protection.");
    }
}
