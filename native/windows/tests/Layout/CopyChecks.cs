using System.IO;
using System.Windows;
using System.Windows.Media.Imaging;
using System.Windows.Threading;
using TrinityNative;
using TrinityNative.Core;

internal static partial class Layout
{
    // TestFiles owns this scratch tree. Never open a picker or the user's library.
    static void CheckFileCopies(TrinityClient client, string root, string? output)
    {
        Directory.CreateDirectory(root);
        var library = new MediaLibrary(root, Path.Combine(root, "notes.json"));
        Directory.CreateDirectory(Path.GetDirectoryName(library.OutputFolder)!);
        string source = Path.Combine(root, "Evening lights.png");
        var encoder = new PngBitmapEncoder();
        encoder.Frames.Add(BitmapFrame.Create(LibraryPreview.Thumbnail(Fixture(), 320, default)));
        using (var stream = File.Create(source))
        {
            encoder.Save(stream);
            // Additional trailing bytes test a partial last block without changing the rendered picture.
            Check(stream.Length < 300 * 1024, "copy fixture fits the requested size");
            stream.SetLength(300 * 1024);
        }
        byte[] original = File.ReadAllBytes(source);
        bool Exact(string path) => File.ReadAllBytes(path).SequenceEqual(original);
        string[] Paths() => Directory.GetFiles(root, "*", SearchOption.AllDirectories).Order(StringComparer.Ordinal).ToArray();
        async Task RejectCopy(Func<Task<string>> start)
        {
            string[] before = Paths();
            try { await start(); throw new Exception("Unexpected copy success."); }
            catch (TrinityException) { }
            Check(Paths().SequenceEqual(before), "rejected copy created no output or temporary file");
        }

        async Task CancelCopy(LibraryFile item, bool close)
        {
            var w = new FilesWindow(client, library);
            w.DisplayScan(library.ScanWithStatus(), item.FullPath);
            await w.LoadSelectedPreview();
            Check(w.Selected == item && w.Picture.Source != null, "copying the selected synthetic source");
            foreach (FilesWindow.Tile tile in w.Gallery.Items) tile.Thumbnail = (BitmapSource)w.Picture.Source!;
            string destination = Path.Combine(root, close ? "closed.png" : "cancelled.png");
            string[] before = Paths();
            int uiThread = Environment.CurrentManagedThreadId, closed = 0;
            bool cleanOnClose = false;
            string? finalNotice = null;
            w.Closed += (_, _) =>
            {
                closed++;
                cleanOnClose = Paths().SequenceEqual(before);
                finalNotice = w.Notice.Text;
            };
            using var release = new ManualResetEventSlim();
            var started = new TaskCompletionSource<(int Worker, long Written, long Total)>(
                TaskCreationOptions.RunContinuationsAsynchronously);
            w.CopyCheckpoint = (written, total) =>
            {
                int worker = Environment.CurrentManagedThreadId;
                if (!started.TrySetResult((worker, written, total))) return;
                if (worker == uiThread || !release.Wait(TimeSpan.FromSeconds(30)))
                    throw new InvalidOperationException("The file copy blocked the dispatcher or failed to resume.");
            };
            bool cancelled = false;
            var pending = w.CopyLocal(item.FullPath, destination, item);
            try
            {
                var first = await started.Task.WaitAsync(TimeSpan.FromSeconds(10));
                Check(first.Worker != uiThread && first.Written == 131072 && first.Total == original.Length,
                    "the first chunk was written on a worker");
                await w.Dispatcher.InvokeAsync(() => { }, DispatcherPriority.ApplicationIdle);
                double percent = 100d * first.Written / first.Total;
                Check(!pending.IsCompleted && !File.Exists(destination) && !w.Refresh.IsEnabled &&
                      w.SaveIndicator.Visibility == Visibility.Visible && !w.SaveActivity.IsIndeterminate &&
                      Math.Abs(w.SaveActivity.Value - percent) < 1 &&
                      (w.CopyPercent.Text.Contains("42") || w.CopyPercent.Text.Contains("43")) &&
                      w.DoneButton.IsEnabled && Equals(w.DoneButton.Content, "Cancel copy"),
                    "visible byte progress before publication, with cancellation available");
                try
                {
                    using var writer = File.Open(item.FullPath, FileMode.Open, FileAccess.Write, FileShare.ReadWrite | FileShare.Delete);
                    throw new Exception("A source could be edited during its copy.");
                }
                catch (IOException) { }
                if (!close) DrawFiles(w, "copy", output);
                if (close) w.Close();
                else Click(w.DoneButton);
                Check(closed == 0 && !pending.IsCompleted, "window waits for the worker to clean up");
            }
            finally
            {
                release.Set();
                try { await pending.WaitAsync(TimeSpan.FromSeconds(20)); }
                catch (OperationCanceledException) { cancelled = true; }
            }
            await w.Dispatcher.InvokeAsync(() => { }, DispatcherPriority.ApplicationIdle);
            Check(cancelled && Paths().SequenceEqual(before) && Exact(item.FullPath) && Exact(source),
                "cancelled copy leaves the originals intact and no temporary or final files");
            if (close)
                Check(closed == 1 && cleanOnClose && finalNotice == w.Notice.Text, "close once after cleanup without late progress");
            else
            {
                Check(closed == 0 && w.Refresh.IsEnabled && w.SaveIndicator.Visibility == Visibility.Collapsed &&
                      Equals(w.DoneButton.Content, "Done"), "cancel keeps Files open and usable");
                w.Close();
            }
        }

        Pump(async () =>
        {
            var w = new FilesWindow(client, library);
            string imported = await w.CopyLocal(source, null);
            string second = await w.CopyLocal(source, null);
            Check(imported != second && Exact(imported) && Exact(second) && Exact(source), "imports keep both copies");
            var item = library.Scan().Single(f => f.FullPath == imported);
            w.DisplayScan(library.ScanWithStatus(), imported);
            string export = Path.Combine(root, "Export.png");
            Check(await w.CopyLocal(imported, export, item) == export && Exact(export), "byte-exact export");
            string existing = Path.Combine(root, "Existing.png");
            File.WriteAllBytes(existing, [5, 4, 3]);
            await RejectCopy(() => w.CopyLocal(imported, existing, item));
            Check(File.ReadAllBytes(existing).SequenceEqual(new byte[] { 5, 4, 3 }), "never overwrite an unrelated file");
            await CancelCopy(item, false);
            await CancelCopy(item, true);

            var changed = original.ToArray();
            changed[^1] ^= 1;
            string replacement = Path.Combine(root, "Replacement.png");
            File.WriteAllBytes(replacement, changed);
            File.SetLastWriteTimeUtc(replacement, item.ModifiedUtc);
            File.Move(replacement, imported, true);
            Check(new FileInfo(imported).Length == item.Size && File.GetLastWriteTimeUtc(imported) == item.ModifiedUtc,
                "replacement has the reviewed size and timestamp");
            await RejectCopy(() => w.CopyLocal(imported, Path.Combine(root, "Stale.png"), item));
            Check(File.ReadAllBytes(imported).SequenceEqual(changed) && Exact(export) && Exact(source) &&
                  !Directory.EnumerateFiles(root, "*.tmp", SearchOption.AllDirectories).Any(),
                "refuse the replacement without touching the source, earlier export or scratch folder");
            w.Close();
        });
        Console.WriteLine("Passed exact imports and export, collisions, progress, cancel, deferred close and replacement protection.");
    }
}
