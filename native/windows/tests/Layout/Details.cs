using System.Windows;
using System.Windows.Input;
using System.Windows.Media;
using TrinityNative;
using TrinityNative.Core;

internal static partial class Layout
{
    static void TestDetailView(TrinityClient client, string? output)
    {
        var w = new MainWindow(client, true);
        var root = (FrameworkElement)w.Content;
        var view = w.Detail;
        var original = Fixture();
        var edit = Fixture(true);
        var job = new Job(new string('e', 32), "image-to-image", "native", "completed", "Done",
            "Study the blue valley", 912, 576, 137, true);
        bool Open() => view.Visibility == Visibility.Visible;
        static bool Near(double a, double b) => Math.Abs(a - b) < 1.5;
        void Unchanged()
        {
            Check(w.Output.Source == edit && w.Original.Source == original && w.Comparison.Value == 37 &&
                  w.Prompt.Text == "Keep these changes" && w.Seed.Text == "0" && w.Strength.Value == 42,
                "inspecting a preview preserves the draft, original, result and comparison position");
        }
        void CheckBounds(string reason)
        {
            root.UpdateLayout();
            var frame = view.Bounds;
            var size = view.Stage.RenderSize;
            var drawn = view.Photo.TransformToVisual(view.Stage).TransformBounds(new Rect(view.Photo.RenderSize));
            Check(Near(drawn.Left, frame.Left) && Near(drawn.Top, frame.Top) && Near(drawn.Width, frame.Width) &&
                  Near(drawn.Height, frame.Height), "rendered photograph agrees with the reported bounds " + reason);
            double scale = view.Scale / VisualTreeHelper.GetDpi(view.Stage).DpiScaleX;
            Check(scale > 0 && double.IsFinite(scale) && Near(frame.Width, edit.PixelWidth * scale) &&
                  Near(frame.Height, edit.PixelHeight * scale), "preview dimensions and zoom agree " + reason);
            Check(frame.Width > size.Width
                    ? frame.Left <= 1 && frame.Right >= size.Width - 1
                    : Near(frame.Left, (size.Width - frame.Width) / 2),
                "horizontal pan clamps or centers " + reason);
            Check(frame.Height > size.Height
                    ? frame.Top <= 1 && frame.Bottom >= size.Height - 1
                    : Near(frame.Top, (size.Height - frame.Height) / 2),
                "vertical pan clamps or centers " + reason);
            if (view.Fitting)
                Check(frame.Width <= size.Width + 1 && frame.Height <= size.Height + 1 &&
                      (Near(frame.Width, size.Width) || Near(frame.Height, size.Height)), "fit fills one axis " + reason);
        }
        void InspectLayout(int width, int height, string name)
        {
            Draw(w, width, height, name, output);
            var area = new Rect(0, 0, width, height);
            Check(Open() && view.Stage.ClipToBounds && view.Stage.ActualWidth > width * .75 &&
                  view.Stage.ActualHeight > height * .5, "detail view uses the available space at " + width);
            foreach (var part in new FrameworkElement[] { view.Stage, view.FitView, view.ZoomIn, view.ZoomOut,
                         view.Other, view.ActualPixels, view.DetailClose })
            {
                var rect = new Rect(part.TranslatePoint(new Point(), root), part.RenderSize);
                Check(part.Visibility == Visibility.Visible && rect.Width >= 24 && rect.Height >= 22 && area.Contains(rect),
                    $"detail control {part.Name} fits at {width}: {rect}");
            }
            CheckBounds("at " + width);
        }
        void KeyPress(Key key)
        {
            Check(view.HandleKey(key), "detail view handles " + key);
            CheckBounds("after " + key);
        }

        w.LoadDraft(1);
        w.Prompt.Text = "Keep these changes";
        w.Seed.Text = "0";
        w.Strength.Value = 42;
        Click(w.Inspect);
        Check(!Open() && view.Photo.Source == null, "no viewer without an image");
        w.Present(job, edit, original);
        w.Comparison.Value = 37;
        Draw(w, 895, 580, "inspect-entry", null);
        Check(w.Inspect.IsEnabled && w.Inspect.Visibility == Visibility.Visible && w.Inspect.ActualWidth >= 24,
            "detail button available on a result");
        Click(w.Inspect);
        Check(Open() && view.Fitting && view.Photo.Source == w.Output.Source, "detail opens the displayed edit in fit mode");
        foreach (var (width, height) in new[] { (895, 580), (1360, 860), (3440, 1440) })
        {
            InspectLayout(width, height, "inspect");
            Check(view.Fitting, "resizing retains fit mode");
            Unchanged();
        }

        Draw(w, 895, 580, "inspect", null);
        Click(view.ActualPixels);
        Check(!view.Fitting && view.Scale == 1, "100 percent shows original preview pixels");
        CheckBounds("at 100 percent");
        // At higher Windows display scaling, enlarge further until both axes have room to pan.
        for (int i = 0; i < 5 && (i == 0 || view.Bounds.Width < view.Stage.ActualWidth + 100 ||
                                  view.Bounds.Height < view.Stage.ActualHeight + 100); i++) Click(view.ZoomIn);
        double enlarged = view.Scale;
        Check(enlarged > 1 && !view.Fitting, "zoom in enlarges the preview");
        InspectLayout(895, 580, "inspect-zoom");
        var center = view.Bounds;
        var pivot = new Point(view.Stage.ActualWidth*.56,view.Stage.ActualHeight*.54);
        double u=(pivot.X-center.X)/center.Width,v=(pivot.Y-center.Y)/center.Height;
        view.Zoom(enlarged*1.25,pivot);
        Check(Near(view.Bounds.X+u*view.Bounds.Width,pivot.X) && Near(view.Bounds.Y+v*view.Bounds.Height,pivot.Y),
            "wheel zoom keeps the pointed pixel in place");
        view.Zoom(enlarged,pivot);
        CheckBounds("pointer zoom restored");
        KeyPress(Key.Left);
        Check(!Near(view.Bounds.Left, center.Left), "left arrow pans a zoomed preview");
        KeyPress(Key.Right);
        Check(Near(view.Bounds.Left, center.Left), "right arrow reverses horizontal pan");
        KeyPress(Key.Up);
        Check(!Near(view.Bounds.Top, center.Top), "up arrow pans vertically");
        KeyPress(Key.Down);
        Check(Near(view.Bounds.Top, center.Top), "down arrow reverses vertical pan");
        view.Pan(1_000_000, 1_000_000);
        CheckBounds("at one extreme");
        var extreme = view.Bounds;
        view.Pan(-1_000_000, -1_000_000);
        CheckBounds("at the other extreme");
        Check(Near(Math.Abs(view.Bounds.Left - extreme.Left), extreme.Width - view.Stage.ActualWidth) &&
              Near(Math.Abs(view.Bounds.Top - extreme.Top), extreme.Height - view.Stage.ActualHeight),
            "pan reaches both edges without exposing a gap");
        Click(view.ZoomOut);
        Check(view.Scale < enlarged, "zoom out reduces the displayed scale");
        Click(view.FitView);
        Check(view.Fitting, "fit button restores the whole picture");
        KeyPress(Key.D1);
        Check(!view.Fitting && view.Scale == 1, "1 selects actual pixels");
        KeyPress(Key.OemPlus);
        double plus = view.Scale;
        KeyPress(Key.OemMinus);
        Check(plus > 1 && view.Scale < plus, "keyboard zoom works in both directions");
        KeyPress(Key.D0);
        Check(view.Fitting, "0 restores fit");

        var originalLabel = view.Other.Content;
        string editTitle = view.DetailTitle.Text;
        Check(originalLabel is string label && label.Contains("original", StringComparison.OrdinalIgnoreCase) &&
              view.DetailSize.Text.Contains("912 × 576"), "the comparison button and preview dimensions are labeled");
        Click(view.Other);
        Check(view.Photo.Source == original && view.DetailTitle.Text.Contains("original", StringComparison.OrdinalIgnoreCase) &&
              !Equals(view.Other.Content, originalLabel),
            "switch to the original and update the return label");
        InspectLayout(895, 580, "inspect-original");
        Unchanged();
        Click(view.Other);
        Check(view.Photo.Source == edit && view.DetailTitle.Text == editTitle && Equals(view.Other.Content, originalLabel),
            "return to the edited preview");
        KeyPress(Key.C);
        Check(view.Photo.Source == original, "C reveals the original");
        KeyPress(Key.C);
        Check(view.Photo.Source == edit, "C restores the result");
        Check(view.HandleKey(Key.Escape) && !Open() && view.Photo.Source == null,
            "Escape closes the detail view and releases its bitmap");
        Unchanged();
        w.Present(job, edit);
        Click(w.Inspect);
        Check(Open() && view.Photo.Source == edit && (!view.Other.IsEnabled || view.Other.Visibility != Visibility.Visible),
            "a single picture never inherits a previous comparison");
        Click(view.DetailClose);
        Check(!Open() && view.Photo.Source == null, "close button also releases the preview");
        w.Present(job, null);
        Click(w.Inspect);
        Check(!Open() && view.Photo.Source == null, "no stale preview for a result with no bitmap");
        Console.WriteLine("Passed detail fit, pan limits, actual pixels, keyboard zoom, comparison and preview cleanup.");
    }
}
