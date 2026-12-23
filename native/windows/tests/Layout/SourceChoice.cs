using System.IO;
using System.Windows;
using System.Windows.Automation;
using System.Windows.Controls;
using System.Windows.Media;
using System.Windows.Media.Imaging;
using TrinityNative;
using TrinityNative.Core;

internal static partial class Layout
{
    static void CheckSourceIdentity(TrinityClient client, string folder)
    {
        // Wider than the studio thumbnail limit, so using preview dimensions here would be wrong.
        string path = Path.Combine(folder, "Panorama.png");
        var image = new TransformedBitmap(Fixture(), new ScaleTransform(2, 2));
        var encoder = new PngBitmapEncoder();
        encoder.Frames.Add(BitmapFrame.Create(image));
        using (var stream = File.Create(path)) encoder.Save(stream);
        var w = new MainWindow(client, true);
        Pump(() => w.OpenSource(path, 1));
        w.Prompt.Text = "Twilight over the valley";
        w.Seed.Text = "13";
        var preview = w.Output.Source;
        var detail = w.SourceDetail.Text;
        Check(w.AspectBadge.Visibility==Visibility.Visible && w.AspectText.Text=="19:12" &&
              w.AspectOutline.Width > w.AspectOutline.Height && MainWindow.Ratio(512,512)=="1:1" &&
              MainWindow.Ratio(1080,1920)=="9:16" && MainWindow.Ratio(3440,1440)=="43:18" &&
              MainWindow.Ratio(1999,2000).Contains("≈"), "source proportions and portrait, square, ultrawide and uncommon ratios");
        Check(preview is BitmapSource { PixelWidth: > 0 and < 1824 } && detail.Contains("1824 × 1152") &&
              detail.Contains("PNG"), "source card reports original pixels, not the reduced preview: " + detail);
        var request = w.NativeRequest();
        Check(request.Source == path && request.Mode == "image-to-image", "reviewed source can be submitted");

        // A portable recipe does not include the picture. Swapping drafts must restore both
        // the original measurements and the identity used to guard future submissions.
        w.ApplyRecipe(Recipe.From(request with { Model = "test.safetensors" }));
        Check(w.Output.Source == null && !w.SourceDetail.Text.Contains("1824") &&
              w.SwapDraftButton.Visibility == Visibility.Visible, "recipe clears the source dimensions");
        Click(w.SwapDraftButton);
        Check(w.Output.Source == preview && w.SourceDetail.Text == detail && w.NativeRequest().Source == path,
            "undo restores the original picture, dimensions and source selection");

        var history = new StudioWorkspace();
        var job = new Job(new string('b', 32), "text-to-image", "native", "completed",
            "Done", "Evening hills", 1824, 1152, 13, false);
        var result = new NativeResult(job, path, new MediaInfo(1824, 1152, false, false),
            new NativePlan("text-to-image", job.Prompt, Seed: 13));
        MediaStamp ReadStamp()
        {
            using var held = NativeRender.LockSource(path);
            return MediaStamp.Read(held);
        }
        var before = ReadStamp();
        history.AddResult(result, before, null);
        Check(history.GetResult(job.Id).Result == result, "reviewed history entry can be retrieved");
        string replacement = Path.Combine(folder, "Replacement.png");
        var bytes = File.ReadAllBytes(path);
        File.WriteAllBytes(replacement, bytes);
        File.SetLastWriteTimeUtc(replacement, before.Modified);
        File.Move(replacement, path, true);
        var after = ReadStamp();
        Check(before.Length == after.Length && before.Modified == after.Modified && before.Identity != after.Identity &&
              File.ReadAllBytes(path).SequenceEqual(bytes), "only the underlying file identity changed");
        static void Rejected(Action submit, string label)
        {
            try { submit(); throw new Exception("Accepted a replaced file in " + label); }
            catch (TrinityException ex) { Check(ex.Message.Contains("changed", StringComparison.OrdinalIgnoreCase),
                label + " explains that the file changed"); }
        }
        Rejected(() => w.NativeRequest(), "native submission");
        Check(request.ExpectedSource==before,"render snapshot preserves the reviewed file");
        Rejected(() => { using var read=NativeRender.LockSource(path,request.ExpectedSource); }, "render worker");
        var export=Path.Combine(folder,"Refused.png");
        Rejected(() => MediaCopy.Save(path,export,default,expected:before).GetAwaiter().GetResult(),"history export");
        Check(!File.Exists(export),"no file published from a stale result");
        Rejected(() => history.GetResult(job.Id), "recent results");
        Check(w.Output.Source == preview && w.SourceDetail.Text == detail && w.Seed.Text == "13" &&
              w.Prompt.Text == request.Prompt, "rejecting a changed source preserves the draft");
        Pump(() => w.OpenSource(path, 1));
        Check(w.NativeRequest().Source == path && w.SourceDetail.Text == detail, "reviewing the replacement permits submission");
        Rejected(() => history.GetResult(job.Id), "history after manual review");
        Click(w.ClearSource);
        Check(w.AspectBadge.Visibility==Visibility.Collapsed,"clearing the source hides its aspect ratio");
        Check(w.Output.Source == null && !w.SourceDetail.Text.Contains("1824") &&
              !w.SourceDetail.Text.Contains("PNG"), "clear removes the source dimensions and format");
    }

    static void CheckSourceChoice(TrinityClient client, string? output, bool media)
    {
        var root = Directory.CreateTempSubdirectory("Trinity-source-");
        try
        {
            string FileAt(string name) => Path.Combine(root.FullName, name);
            string image = FileAt("Blue teapot on an amber background.png");
            File.Copy(Path.Combine(AppContext.BaseDirectory,"fixtures/Trinity-PC-v1.0.0-preview.1-create.png"), image);
            string second = FileAt("Second image.png");
            File.Copy(image, second);
            var w = new MainWindow(client, true);
            var modes = w.Modes.Children.OfType<Button>().ToArray();
            Click(modes[1]);
            string emptyDetail = w.SourceDetail.Text;
            w.Prompt.Text = "A matte porcelain finish";
            w.Seed.Text = "0";
            Pump(() => w.OpenSource(image, 1));
            var original = w.Output.Source;
            var originalDetail = w.SourceDetail.Text;
            using (var stream = File.OpenRead(image))
            {
                var dimensions = BitmapFrame.Create(stream, BitmapCreateOptions.None, BitmapCacheOption.None);
                Check(originalDetail.Contains($"{dimensions.PixelWidth} × {dimensions.PixelHeight}"),
                    "native PNG shows original dimensions");
            }
            w.DragHint(true);
            Draw(w,895,580,"drop",output);
            Check(w.DropTarget.Visibility==Visibility.Visible && w.DropCue.Visibility==Visibility.Visible,
                "both file targets visible on drag");
            w.DragHint(false);
            Check(w.DropTarget.Visibility==Visibility.Collapsed && w.DropCue.Visibility==Visibility.Collapsed,
                "dismiss both drop hints");
            Check(original != null && w.SourceThumb.Background is ImageBrush brush && brush.ImageSource == original
                && w.SourceDetail.Text.Contains("PNG") && w.ClearSource.Visibility == Visibility.Visible
                && AutomationProperties.GetName(w.PickSource).Contains(Path.GetFileName(image))
                && w.LocalOnly.IsChecked == true, "recognizable private source with matching thumbnail");
            foreach (var (width, height) in new[]{(895,580),(1360,860),(3440,1440)})
            {
                Draw(w, width, height, "source", output);
                var right = w.SourceDetail.TranslatePoint(new Point(w.SourceDetail.ActualWidth,0), w.ClearSource);
                Check(right.X <= 0 && w.SourceDetail.ActualWidth > 130 && w.ClearSource.ActualWidth >= 28,
                    "file metadata stays clear of remove button at " + width);
            }
            void Unchanged(string reason) => Check(w.Prompt.Text == "A matte porcelain finish" && w.Seed.Text == "0"
                && w.Output.Source == original && w.PickedFile.Text == Path.GetFileName(image) && w.Modes.IsEnabled
                && w.SourceDetail.Text == originalDetail
                && w.BusyScreen.Visibility == Visibility.Collapsed, reason + " kept the draft intact");
            foreach (string name in new[]{"corrupt.png","corrupt.jpg","empty.png","missing.png","fake.webp","fake.webm","document.txt"})
            {
                if (name.StartsWith("corrupt")) File.WriteAllBytes(FileAt(name),new byte[96]);
                if (name.StartsWith("empty")) File.WriteAllBytes(FileAt(name),[]);
                Pump(() => w.OpenSource(FileAt(name), MainWindow.SourceWorkflow(name,1)));
                Unchanged(name);
                if (name.StartsWith("fake")) Check(w.Status.Text.Contains("2.81"),"offer a compatible renderer");
            }
            Draw(w,895,580,"rejected",output);
            Pump(() => w.OpenSource(second,1));
            Unchanged("declining replacement");
            Pump(async () =>
            {
                var pending = w.OpenSource(second,2);
                Check(!w.Modes.IsEnabled && w.ActionText.Text == "Cancel check", "prevent navigation during validation");
                await w.OpenSource(image,2);
                Click(modes[3]);
                Click(w.Generate);
                await pending;
            });
            Unchanged("interrupted file check");
            Check(w.Status.Text.Contains("cancelled"), "report cancellation");
            using (File.Open(second,FileMode.Open,FileAccess.ReadWrite,FileShare.None)) {}
            Click(w.ClearSource);
            Check(w.Output.Source == null && w.SourceThumb.Background is not ImageBrush
                && w.SourceDetail.Text == emptyDetail
                && w.ClearSource.Visibility == Visibility.Collapsed && w.Seed.Text == "0" && w.Prompt.Text.Length != 0,
                "remove only the selected image");
            Draw(w,1360,860,"source-empty",output);
            CheckSourceIdentity(client, root.FullName);
            if (media)
            {
                var tools = new MediaTools(MediaTools.Installed);
                var webp = FileAt("Web picture.webp");
                Pump(() => tools.Encode(["-i",image,"-frames:v","1",webp],default));
                w.Renderer.SelectedIndex = 1;
                Pump(() => w.OpenSource(webp,1));
                Check(w.Output.Source != null && w.SourceDetail.Text.Contains("WEBP") && w.LocalOnly.IsChecked == true,
                    "real WebP for the Java renderer");
                Check(!w.SourceDetail.Text.Contains('×'), "the service preview does not inherit native source dimensions");
                Draw(w,1360,860,"source-service",output);
            }
            Console.WriteLine("Passed private source cards, invalid replacements, interrupted and simultaneous selection, and removal.");
        }
        finally { root.Delete(true); }
    }
}
