using System.Diagnostics;
using System.IO;
using System.Windows;
using System.Windows.Threading;
using TrinityNative;
using TrinityNative.Core;

internal static partial class Layout
{
    static void CheckLargeGallery(TrinityClient client, MediaLibrary library, string? output)
    {
        // No media is written or opened. Layout mode supplies previews in memory.
        var date = new DateTime(2026, 11, 1, 12, 0, 0, DateTimeKind.Utc);
        var rows = Enumerable.Range(0, 25_000).Select(i =>
        {
            string series = i < 26 ? "Amber valley" : i < 50 ? "Blue hills" : "Evening";
            string path = Path.Combine(library.OutputFolder, "synthetic", $"scene-{i:D5}." + (i % 5 == 0 ? "mp4" : "png"));
            // Give the largest Amber item a different date rank from the newest and oldest.
            int minute = i switch { 24 => 25, 25 => 24, _ => i };
            return new LibraryFile(path, i % 2 == 0 ? "2.81.0" : "3.0.0", 500_000 + i * 20L,
                date.AddMinutes(minute), i % 11 == 0, $"{series} {i + 1:D2}") { JavaFavorite = i == 5 };
        }).ToArray();
        var pictures = new[] { Fixture(), Fixture(true) };
        var w = new FilesWindow(client, library);
        void Illustrate()
        {
            int index = 0;
            foreach (FilesWindow.Tile tile in w.Gallery.Items) tile.Thumbnail = pictures[index++ % pictures.Length];
            w.Picture.Source = ((FilesWindow.Tile)w.Gallery.SelectedItem).Thumbnail;
            w.PreviewHint.Text = "";
        }
        LibraryFile[] Page() => w.Gallery.Items.Cast<FilesWindow.Tile>().Select(tile => tile.File).ToArray();
        static async Task Drain(Task stale)
        {
            try { await stale; }
            catch (OperationCanceledException) when (stale.IsCanceled) { }
        }
        async Task Ready()
        {
            await w.FilterWork;
            Check(!w.Filtering && w.SearchPulse.Visibility == Visibility.Collapsed &&
                  w.Query.IsEnabled && w.Gallery.IsEnabled && w.Details.IsEnabled,
                "latest search restores interaction");
        }
        Pump(async () =>
        {
            var timer = Stopwatch.StartNew();
            w.Display(rows);
            Check(w.Filtering && !w.FilterWork.IsCompleted, "large initial sort returns control to the dispatcher");
            await Ready();
            timer.Stop();
            Console.WriteLine($"Files, 25,000 records, initial display including sort: {timer.Elapsed.TotalMilliseconds:N1} ms");
            Check(Page().SequenceEqual(rows.Reverse().Take(24)) && w.Selected == rows[^1] &&
                  w.PageCount.Text == "Page 1 of 1042" && w.Next.IsEnabled && !w.Previous.IsEnabled &&
                  w.Totals.Text.Contains($"{20_000:N0} images") && w.Totals.Text.Contains($"{5_000:N0} videos"),
                "full page order, item counts and paging on a large catalog");

            Illustrate();
            var oldPage = w.Gallery.ItemsSource;
            w.Query.Text = "Blue hills";
            var first = w.FilterWork;
            Check(w.Filtering && !first.IsCompleted && w.SearchPulse.Visibility == Visibility.Visible &&
                  w.Query.IsEnabled && !w.Gallery.IsEnabled && !w.Pager.IsEnabled &&
                  !w.Details.IsEnabled && w.Selected == rows[^1] && ReferenceEquals(oldPage, w.Gallery.ItemsSource),
                "search remains editable while the old results are read-only");
            DrawFiles(w, "searching", output);
            w.Query.Text = "a";
            var intermediate = w.FilterWork;
            w.Query.Text = "amBEr val";
            var typed = w.FilterWork;
            w.Sort.SelectedIndex = 1;
            var oldest = w.FilterWork;
            w.Sort.SelectedIndex = 3;
            await Ready();
            await Task.WhenAll(Drain(first), Drain(intermediate), Drain(typed), Drain(oldest));
            Check(w.Selected == rows[25] && Page().SequenceEqual(rows.Take(26).Reverse().Take(24)) &&
                  w.PageCount.Text == "Page 1 of 2" && w.Totals.Text.Contains("20 images") &&
                  w.Totals.Text.Contains("6 videos") && w.Totals.Text.Contains($"{rows.Length:N0} total"),
                "only the newest text and sort can publish, even after all earlier searches finish");
            Illustrate();
            DrawFiles(w, "large", output);
            Click(w.Next);
            Check(Page().SequenceEqual(new[] { rows[1], rows[0] }) && w.Selected == rows[1] &&
                  !w.Next.IsEnabled && w.Previous.IsEnabled && w.PageCount.Text == "Page 2 of 2" &&
                  w.Totals.Text.Contains("6 videos"), "partial page preserves filtered video totals");
            Click(w.Previous);
            Check(w.Selected == rows[25], "previous page restores the first result");

            w.Kind.SelectedIndex = 2;
            await Ready();
            Check(Page().SequenceEqual(rows.Take(26).Where(f => f.Video).Reverse()) &&
                  w.Totals.Text.Contains("0 images") && w.Totals.Text.Contains("6 videos"), "video filter");
            w.Favorites.IsChecked = true;
            w.Release.SelectedItem = "v3.0.0";
            await Ready();
            Check(Page().SequenceEqual(new[] { rows[5] }) && w.Totals.Text.Contains("1 video"),
                "combined version, type and favorite filters honor Java stars");
            w.Query.Text = "nothing matches";
            var discarded = w.FilterWork;
            Click(w.ClearSearch);
            await Ready();
            await Drain(discarded);
            Check(w.Query.Text == "" && w.Kind.SelectedIndex == 2 && w.Sort.SelectedIndex == 3 &&
                  w.Favorites.IsChecked == true && w.Release.SelectedIndex == 1 && Page().All(f => f.Video &&
                  f.AnyFavorite && f.Version == "3.0.0") && w.Selected != null, "clear search retains the other filters");
            w.Query.Text = "no match";
            await Ready();
            Check(w.Selected == null && w.Empty.Visibility == Visibility.Visible, "large search with no matches");
            Click(w.Reset);
            await Ready();
            Check(w.Query.Text == "" && w.Favorites.IsChecked == false && w.Kind.SelectedIndex == 0 &&
                  w.Release.SelectedIndex == 0 && w.Sort.SelectedIndex == 0 && w.Selected == rows[^1],
                "clear filters restores the full catalog");

            timer.Restart();
            for (int i = 0; i < 6; ++i)
            {
                bool amber = i % 2 == 0;
                w.Query.Text = amber ? "Amber valley" : "Blue hills";
                await Ready();
                Check(w.Selected == rows[amber ? 24 : 49] && w.Gallery.Items.Count == 24,
                    "successive completed narrow searches never reuse the wrong results");
            }
            timer.Stop();
            Console.WriteLine($"Files, six narrow searches of 25,000 rows including typing delay: {timer.Elapsed.TotalMilliseconds:N1} ms total");
            w.Query.Text = "revisited";
            var superseded = w.FilterWork;
            var revised = rows[1] with { Label = "Amber valley revisited" };
            w.Display([revised, rows[28]]);
            Check(!w.Filtering && w.FilterWork.IsCompleted && w.Selected == revised && w.Gallery.Items.Count == 1,
                "a small refreshed snapshot replaces a pending large search immediately");
            await Drain(superseded);
            Check(w.Selected == revised && !w.Filtering && w.Gallery.IsEnabled, "stale search cannot replace a refreshed snapshot");
            w.Query.Text = "Blue";
            Check(w.Selected == rows[28] && !w.Filtering && w.FilterWork.IsCompleted, "small searches stay synchronous");

            w.Display(rows, reset: true);
            await Ready();
            w.Query.Text = "Blue hills";
            var closing = w.FilterWork;
            Check(w.Filtering && !closing.IsCompleted, "close during a pending search");
            int closed = 0;
            w.Closed += (_, _) => closed++;
            w.Close();
            var lastPage = w.Gallery.ItemsSource;
            string notice = w.Notice.Text;
            await Drain(closing);
            await w.Dispatcher.InvokeAsync(() => { }, DispatcherPriority.ApplicationIdle);
            Check(closed == 1 && ReferenceEquals(lastPage, w.Gallery.ItemsSource) && w.Notice.Text == notice,
                "search completion cannot redraw a closed window");
        });
    }
}
