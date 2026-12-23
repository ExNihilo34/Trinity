using System.IO;
using System.Windows;
using System.Windows.Media.Imaging;
using System.Windows.Threading;
using TrinityNative;
using TrinityNative.Core;

internal static partial class Layout
{
    // --media uses the verified local probe and preview tools on this generated picture only.
    static void CheckUpscaleActivity(TrinityClient client, string? output)
    {
        var root = Directory.CreateTempSubdirectory("trinity-upscale-activity-");
        string source = Path.Combine(root.FullName, "Valley.png");
        string replacement = Path.Combine(root.FullName, "Another.png");
        try
        {
            var encoder = new PngBitmapEncoder();
            encoder.Frames.Add(BitmapFrame.Create(Fixture()));
            using (var file = File.Create(source)) encoder.Save(file);
            byte[] original = File.ReadAllBytes(source);

            var library = new MediaLibrary(root.FullName, Path.Combine(root.FullName, "notes.json"));
            Directory.CreateDirectory(Path.GetDirectoryName(library.OutputFolder)!);
            async Task<UpscaleWindow> Open()
            {
                var w = new UpscaleWindow(client) { SaveLibrary = library };
                w.AvailabilityChanged(false, "Lanczos is available offline.");
                await w.ReadSource(source, null);
                Check(!w.Busy && w.ProcessButton.IsEnabled && w.Before.Source != null && w.After.Source == null &&
                      w.OutputSize.Text == "1824 × 1152", "probe and preview the source before processing: " + w.Notice.Text);
                return w;
            }

            async Task Cancel(bool close)
            {
                var w = await Open();
                var preview = w.Before.Source;
                int uiThread = Environment.CurrentManagedThreadId, closed = 0;
                bool releasedAtClose = false;
                string? finalNotice = null;
                w.Closed += (_, _) =>
                {
                    closed++;
                    finalNotice = w.Notice.Text;
                    try
                    {
                        using var exclusive = File.Open(source, FileMode.Open, FileAccess.Read, FileShare.None);
                        releasedAtClose = !w.Busy;
                    }
                    catch (IOException) { }
                };
                using var release = new ManualResetEventSlim();
                var started = new TaskCompletionSource<int>(TaskCreationOptions.RunContinuationsAsynchronously);
                w.ProcessingCheckpoint = () =>
                {
                    int worker = Environment.CurrentManagedThreadId;
                    started.TrySetResult(worker);
                    if (worker == uiThread || !release.Wait(TimeSpan.FromSeconds(30)))
                        throw new InvalidOperationException("Upscale blocked the dispatcher or failed to resume.");
                };
                Click(w.ProcessButton);
                var work = w.ProcessWork;
                try
                {
                    await Task.WhenAny(started.Task, work).WaitAsync(TimeSpan.FromSeconds(10));
                    Check(started.Task.IsCompletedSuccessfully && await started.Task != uiThread && !work.IsCompleted &&
                          w.Busy && !w.ProcessButton.IsEnabled && !w.Choose.IsEnabled && !w.Settings.IsEnabled &&
                          !w.SaveCopy.IsEnabled && !w.SaveFiles.IsEnabled && w.Meter.Visibility == Visibility.Visible &&
                          w.Dismiss.IsEnabled && Equals(w.Dismiss.Content, "Cancel"), "processing on a worker: " + w.Notice.Text);
                    try
                    {
                        using var writer = File.Open(source, FileMode.Open, FileAccess.Write, FileShare.ReadWrite | FileShare.Delete);
                        throw new Exception("The source allowed edits during processing.");
                    }
                    catch (IOException) { }
                    if (close) w.Close();
                    else
                    {
                        DrawUpscale(w, "working", output);
                        Click(w.Dismiss);
                    }
                    Check(w.Busy && !work.IsCompleted && !w.Dismiss.IsEnabled && closed == 0,
                        "request cancellation and wait for worker cleanup");
                }
                finally
                {
                    if (w.Busy && w.Dismiss.IsEnabled) Click(w.Dismiss);
                    release.Set();
                    await work.WaitAsync(TimeSpan.FromSeconds(20));
                }
                string notice = w.Notice.Text;
                await w.Dispatcher.InvokeAsync(() => { }, DispatcherPriority.ApplicationIdle);
                Check(!w.Busy && w.After.Source == null && !w.SaveCopy.IsEnabled && !w.SaveFiles.IsEnabled &&
                      notice == w.Notice.Text && File.ReadAllBytes(source).SequenceEqual(original),
                    "no stale result or late progress, original intact");
                if (close)
                    Check(closed == 1 && releasedAtClose && finalNotice == w.Notice.Text && w.Before.Source == null,
                        "close once after processing releases the source and preview");
                else
                {
                    Check(closed == 0 && w.ProcessButton.IsEnabled && w.Choose.IsEnabled && w.Settings.IsEnabled &&
                          w.Dismiss.IsEnabled && Equals(w.Dismiss.Content, "Close") && w.Meter.Visibility == Visibility.Collapsed &&
                          ReferenceEquals(preview, w.Before.Source) && notice.Contains("cancel", StringComparison.OrdinalIgnoreCase),
                        "cancel retains the reviewed picture and permits retry");
                    w.Close();
                    Check(closed == 1 && releasedAtClose, "cancelled session can be closed normally");
                }
            }

            Pump(async () =>
            {
                await Cancel(false);
                await Cancel(true);
                var completed = await Open();
                Click(completed.ProcessButton);
                await completed.ProcessWork;
                Check(completed.SaveFiles.IsEnabled && completed.After.Source != null &&
                      completed.Compare.Visibility == Visibility.Visible, "real enlargement from the Upscale controls");
                Click(completed.SaveFiles);
                await completed.SaveWork;
                var saved = library.Scan().Single();
                Check(completed.LibraryCopy == saved.FullPath && !completed.SaveFiles.IsEnabled &&
                      File.ReadAllBytes(source).SequenceEqual(original), "publish to an isolated library exactly once");
                var details = await Upscaler.InspectAsync(saved.FullPath);
                Check(details.Width == 1824 && details.Height == 1152 && details.Alpha, "saved transparent 2x copy");
                DrawUpscale(completed, "saved", output);
                completed.Close();
                File.Delete(saved.FullPath);
                Directory.Delete(library.OutputFolder);
                Directory.Delete(Path.GetDirectoryName(library.OutputFolder)!);
                var w = await Open();
                // A replacement with the same bytes, size and time is still a different file.
                var time = File.GetLastWriteTimeUtc(source);
                File.WriteAllBytes(replacement, original);
                File.SetLastWriteTimeUtc(replacement, time);
                File.Move(replacement, source, true);
                Check(new FileInfo(source).Length == original.Length && File.GetLastWriteTimeUtc(source) == time,
                    "the swapped source has the same visible file stamp");
                bool accepted = false;
                w.ProcessingCheckpoint = () =>
                {
                    accepted = true;
                    throw new InvalidOperationException("Replacement reached the processor.");
                };
                Click(w.ProcessButton);
                await w.ProcessWork;
                Check(!accepted && !w.Busy && w.Notice.Text.Contains("changed", StringComparison.OrdinalIgnoreCase) &&
                      !w.SaveCopy.IsEnabled && !w.SaveFiles.IsEnabled && w.After.Source == null && w.Choose.IsEnabled,
                    "detect a same-stamp replacement before enlargement: " + w.Notice.Text);
                w.Close();
            });
            Console.WriteLine("Passed Upscale PNG preview, source lock, cancellation, deferred close and replacement checks.");
        }
        finally
        {
            File.Delete(replacement);
            File.Delete(source);
            root.Delete();
        }
    }
}
