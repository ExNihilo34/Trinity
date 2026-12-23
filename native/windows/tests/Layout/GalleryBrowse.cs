using System.IO;
using System.Windows;
using System.Windows.Input;
using System.Windows.Media;
using System.Windows.Media.Imaging;
using System.Windows.Threading;
using TrinityNative;
using TrinityNative.Core;

internal static partial class Layout
{
    static void CheckGalleryBrowse(TrinityClient client, string root, string? output)
    {
        // TestFiles owns the scratch directory. No external files, viewers or engines.
        var library = new MediaLibrary(root, Path.Combine(root, "labels.json"));
        Directory.CreateDirectory(Path.GetDirectoryName(library.OutputFolder)!);
        var folder = library.EnsureOutputFolder();
        static byte[] Encode(BitmapSource picture)
        {
            using var data = new MemoryStream();
            var encoder = new PngBitmapEncoder();
            encoder.Frames.Add(BitmapFrame.Create(picture));
            encoder.Save(data);
            return data.ToArray();
        }
        static uint Sample(BitmapSource image)
        {
            var pixels = new FormatConvertedBitmap(image, PixelFormats.Bgra32, null, 0);
            byte[] sample = new byte[4];
            pixels.CopyPixels(new Int32Rect(64, 27, 1, 1), sample, 4, 0);
            return BitConverter.ToUInt32(sample);
        }
        var images = new[] { Fixture(), Fixture(true) };
        var encoded = images.Select(Encode).ToArray();
        Check(Sample(images[0]) != Sample(images[1]), "gallery fixtures have distinct pixels");
        for (int i = 0; i < 27; i++)
            File.WriteAllBytes(Path.Combine(folder, $"Valley {i + 1:D2}.png"), encoded[i % 2]);
        File.WriteAllBytes(Path.Combine(folder, "Harbor.png"), encoded[0]);
        var snapshot = library.Scan();
        var files = snapshot.Where(f => f.Name.StartsWith("Valley")).OrderBy(f => f.Name).ToArray();
        Check(files.Length == 27 && snapshot.Count == 28, "a full page, a partial page and a filtered file");
        var w = new FilesWindow(client, library);
        var viewer = w.Viewer;
        const string draft = "Keep the first picture";
        void Pinned()
        {
            Check(w.Query.Text == "valley" && w.Sort.SelectedIndex == 2 && w.Kind.SelectedIndex == 1 &&
                  w.LabelEditor.Visibility == Visibility.Visible && w.LabelText.Text == draft &&
                  Equals(w.LabelName.ToolTip, files[0].FullPath), "browsing retains the filter and original label owner");
        }
        async Task At(int index, bool available = true)
        {
            await w.BrowseWork;
            var item = files[index];
            Check(viewer.Opened && viewer.DetailTitle.Text == item.Title && viewer.IndexText.Text == $"{index + 1} / 27" &&
                  viewer.PreviousFile.IsEnabled == (index > 0) && viewer.NextFile.IsEnabled == (index < files.Length - 1),
                "correct file and navigation limits at " + item.Name);
            if (available)
                Check(viewer.ZoomBar.IsEnabled && viewer.PreviewStatus.Visibility == Visibility.Collapsed &&
                      viewer.Photo.Source is BitmapSource bitmap && bitmap.PixelWidth == images[index % 2].PixelWidth &&
                      Sample(bitmap) == Sample(images[index % 2]), "preview pixels belong to " + item.Name);
            else
                Check(viewer.Photo.Source == null && !viewer.ZoomBar.IsEnabled &&
                      viewer.PreviewStatus.Visibility == Visibility.Visible && viewer.StatusTitle.Text == "Preview unavailable" &&
                      viewer.StatusHint.Text.Contains("refresh"), "show recovery instructions instead of stale pixels for " + item.Name);
            Pinned();
        }
        static async Task Drain(Task task)
        {
            try { await task; }
            catch (OperationCanceledException) when (task.IsCanceled) { }
        }

        Pump(async () =>
        {
            w.Display(snapshot);
            w.Kind.SelectedIndex = 1;
            w.Query.Text = "valley";
            w.Sort.SelectedIndex = 2;
            Check(w.Selected == files[0] && w.Gallery.Items.Count == 24, "first result of the filtered gallery");
            await w.LoadSelectedPreview();
            Click(w.LabelButton);
            w.LabelText.Text = draft;
            Check(w.InspectFile.IsEnabled && w.InspectFile.Visibility == Visibility.Visible, "inspect the selected file");
            Click(w.InspectFile);
            await At(0);
            DrawFiles(w, "inspect", output);
            Click(viewer.NextFile);
            await At(1);
            Click(viewer.PreviousFile);
            await At(0);
            Check(viewer.HandleKey(Key.PageDown), "Page Down advances the viewer");
            var first = w.BrowseWork;
            Click(viewer.NextFile);
            var second = w.BrowseWork;
            Check(viewer.HandleKey(Key.PageUp), "Page Up reverses direction while loading");
            await Task.WhenAll(Drain(first), Drain(second));
            await At(1);
            Check(viewer.HandleKey(Key.Escape) && !viewer.Opened && viewer.Photo.Source == null &&
                  w.Selected == files[1], "Escape returns to the inspected file");
            Pinned();

            w.Gallery.SelectedIndex = 23;
            await w.LoadSelectedPreview();
            Click(w.InspectFile);
            await At(23);
            Click(viewer.NextFile);
            await At(24);
            Check(w.PageCount.Text == "Page 2 of 2" && w.Gallery.Items.Count == 3 && w.Selected == files[24],
                "next file crosses the 24-card boundary without losing the filter");
            Click(viewer.PreviousFile);
            await At(23);
            Check(w.PageCount.Text == "Page 1 of 2" && w.Gallery.SelectedIndex == 23, "back across the page boundary");
            File.Move(files[24].FullPath, Path.Combine(root, "moved.png"));
            Click(viewer.NextFile);
            await At(24, false);
            DrawFiles(w, "inspect-missing", output);
            Click(viewer.NextFile);
            await At(25);
            Click(viewer.NextFile);
            await At(26);
            string replacement = Path.Combine(root, "replacement.png");
            File.WriteAllBytes(replacement, encoded[1]);
            File.SetLastWriteTimeUtc(replacement, files[25].ModifiedUtc);
            File.Move(replacement, files[25].FullPath, true);
            Click(viewer.PreviousFile);
            await At(25, false);
            Click(viewer.NextFile);
            await At(26);
            Click(viewer.DetailClose);
            Check(!viewer.Opened && viewer.Photo.Source == null && w.Selected == files[26],
                "Done returns to the last filtered file after unavailable items");
            Pinned();

            Click(w.DiscardLabel);
            Check(w.LabelEditor.Visibility == Visibility.Collapsed && !File.Exists(Path.Combine(root, "labels.json")),
                "no automatic label writes while browsing");
            w.Display(snapshot, files[5].FullPath);
            await w.LoadSelectedPreview();
            Click(w.InspectFile);
            await w.BrowseWork;
            Click(viewer.NextFile);
            var pending = w.BrowseWork;
            Check(!pending.IsCompleted && viewer.Photo.Source == null && viewer.PreviewStatus.Visibility == Visibility.Visible,
                "dismiss during asynchronous decoding without showing the previous picture");
            Click(viewer.DetailClose);
            await Drain(pending);
            await w.Dispatcher.InvokeAsync(() => { }, DispatcherPriority.ApplicationIdle);
            Check(!viewer.Opened && viewer.Photo.Source == null && w.Selected == files[6],
                "late preview cannot reopen the viewer or change the chosen row");
            w.Close();
        });
        Console.WriteLine("Passed Files viewer filter, label, page boundaries, rapid navigation, stale files and mid-load close.");
    }
}
