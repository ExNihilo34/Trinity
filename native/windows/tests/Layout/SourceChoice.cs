using System.IO;
using System.Windows;
using System.Windows.Automation;
using System.Windows.Controls;
using System.Windows.Media;
using TrinityNative;
using TrinityNative.Core;

internal static partial class Layout
{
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
            w.Prompt.Text = "A matte porcelain finish";
            w.Seed.Text = "0";
            Pump(() => w.OpenSource(image, 1));
            var original = w.Output.Source;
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
                && w.ClearSource.Visibility == Visibility.Collapsed && w.Seed.Text == "0" && w.Prompt.Text.Length != 0,
                "remove only the selected image");
            Draw(w,1360,860,"source-empty",output);
            if (media)
            {
                var tools = new MediaTools(MediaTools.Installed);
                var webp = FileAt("Web picture.webp");
                Pump(() => tools.Encode(["-i",image,"-frames:v","1",webp],default));
                w.Renderer.SelectedIndex = 1;
                Pump(() => w.OpenSource(webp,1));
                Check(w.Output.Source != null && w.SourceDetail.Text.Contains("WEBP") && w.LocalOnly.IsChecked == true,
                    "real WebP for the Java renderer");
                Draw(w,1360,860,"source-service",output);
            }
            Console.WriteLine("Passed private source cards, invalid replacements, interrupted and simultaneous selection, and removal.");
        }
        finally { root.Delete(true); }
    }
}
