using System.Globalization;
using System.Windows;
using System.Windows.Automation;
using System.Windows.Input;
using System.Windows.Media;

namespace Trinity;

/// <summary>Shows one picture, or two with a divider to drag. The wheel zooms and dragging moves.</summary>
public sealed class PictureView : FrameworkElement
{
    ImageSource? image, before;
    double split = .5, zoom = 1;
    Vector pan;
    Point last;
    bool dragging, dividing;
    string beforeName = "Before", afterName = "After";

    public PictureView()
    {
        Focusable = true;
        ClipToBounds = true;
        FocusVisualStyle = null;
        IsVisibleChanged += (_, _) => { if (Light != null) Light.Visibility = Visibility; };
        RenderOptions.SetBitmapScalingMode(this, BitmapScalingMode.HighQuality);
    }

    public static readonly DependencyProperty LightProperty = DependencyProperty.Register(nameof(Light), typeof(Glow), typeof(PictureView));
    /// <summary>Glows with the colors of whatever is shown here.</summary>
    public Glow? Light { get => (Glow?)GetValue(LightProperty); set => SetValue(LightProperty, value); }

    internal event Action? Clicked;
    internal double Zoom => zoom;
    internal double Split { get => split; set { split = Math.Clamp(value, 0, 1); InvalidateVisual(); } }
    internal ImageSource? Image => image;
    internal bool Comparing => before != null;

    internal void Show(ImageSource? picture, ImageSource? original = null, string first = "Before", string second = "After", bool keepView = false)
    {
        (image, before, beforeName, afterName) = (picture, original, first, second);
        Light?.Follow(picture);
        if (!keepView) (zoom, pan, split) = (1, default, .5);
        AutomationProperties.SetHelpText(this, before == null ? "Use plus and minus to zoom." : "Use the left and right arrows to compare.");
        InvalidateVisual();
    }

    internal static Rect Fit(double width, double height, double boxWidth, double boxHeight, double inset = 0)
    {
        if (width <= 0 || height <= 0) return default;
        double scale = Math.Min(Math.Max(1, boxWidth - inset * 2) / width, Math.Max(1, boxHeight - inset * 2) / height);
        return new((boxWidth - width * scale) / 2, (boxHeight - height * scale) / 2, width * scale, height * scale);
    }

    Rect Place()
    {
        var fit = Fit(image!.Width, image.Height, ActualWidth, ActualHeight);
        double w = fit.Width * zoom, h = fit.Height * zoom;
        // Never let the picture leave the frame completely.
        pan.X = Math.Clamp(pan.X, -Math.Max(0, (w - ActualWidth) / 2), Math.Max(0, (w - ActualWidth) / 2));
        pan.Y = Math.Clamp(pan.Y, -Math.Max(0, (h - ActualHeight) / 2), Math.Max(0, (h - ActualHeight) / 2));
        return new((ActualWidth - w) / 2 + pan.X, (ActualHeight - h) / 2 + pan.Y, w, h);
    }

    double Divider(Rect box)
    {
        double left = Math.Max(0, box.Left), right = Math.Min(ActualWidth, box.Right);
        return left + (right - left) * split;
    }

    protected override void OnRender(DrawingContext dc)
    {
        dc.DrawRectangle(Brushes.Transparent, null, new Rect(RenderSize));
        if (image == null || ActualWidth < 2 || ActualHeight < 2) return;
        var box = Place();
        double round = zoom > 1 ? 0 : 10;
        dc.PushClip(new RectangleGeometry(box, round, round));
        dc.DrawImage(image, box);
        if (before != null)
        {
            double x = Divider(box);
            dc.PushClip(new RectangleGeometry(new Rect(0, 0, Math.Max(0, x), ActualHeight)));
            dc.DrawImage(before, box);
            dc.Pop();
            dc.DrawRectangle(Ui.Brush("Ice"), null, new Rect(x - 1, 0, 2, ActualHeight));
        }
        dc.Pop();
        if (before == null) return;
        double at = Divider(box), top = Math.Max(0, box.Top), middle = (top + Math.Min(ActualHeight, box.Bottom)) / 2;
        dc.DrawEllipse(Ui.Brush("Fg"), new Pen(Ui.Brush("Bg"), 2), new Point(at, middle), 17, 17);
        var arrow = Label("\uE76B  \uE76C", 9, Ui.Brush("Ink"), "Symbols");
        dc.DrawText(arrow, new Point(at - arrow.Width / 2, middle - arrow.Height / 2));
        if (split > .16) Caption(dc, beforeName, Math.Max(0, box.Left) + 12, top + 12, false);
        if (split < .84) Caption(dc, afterName, Math.Min(ActualWidth, box.Right) - 12, top + 12, true);
    }

    FormattedText Label(string text, double size, Brush color, string font = "Body") => new(text, CultureInfo.CurrentUICulture, FlowDirection.LeftToRight,
        new Typeface((FontFamily)FindResource(font), FontStyles.Normal, FontWeights.SemiBold, FontStretches.Normal), size, color, VisualTreeHelper.GetDpi(this).PixelsPerDip);

    void Caption(DrawingContext dc, string text, double x, double y, bool right)
    {
        var words = Label(text, 12, Ui.Brush("Fg"));
        var box = new Rect(right ? x - words.Width - 20 : x, y, words.Width + 20, 26);
        dc.DrawRoundedRectangle(Ui.Brush("Glass"), null, box, 13, 13);
        dc.DrawText(words, new Point(box.X + 10, box.Y + (26 - words.Height) / 2));
    }

    internal void ZoomBy(double factor, Point? center = null)
    {
        if (image == null) return;
        var c = center ?? new Point(ActualWidth / 2, ActualHeight / 2);
        double next = Math.Clamp(zoom * factor, 1, 12);
        var middle = new Point(ActualWidth / 2, ActualHeight / 2);
        pan = (c - middle) - ((c - middle) - pan) * (next / zoom);
        zoom = next;
        InvalidateVisual();
    }

    protected override void OnMouseWheel(MouseWheelEventArgs e)
    {
        ZoomBy(Math.Pow(1.2, e.Delta / 120d), e.GetPosition(this));
        e.Handled = image != null;
    }

    protected override void OnMouseLeftButtonDown(MouseButtonEventArgs e)
    {
        Focus();
        if (image == null) return;
        if (e.ClickCount == 2) { if (zoom > 1) (zoom, pan) = (1, default); else ZoomBy(3, e.GetPosition(this)); InvalidateVisual(); return; }
        last = e.GetPosition(this);
        dividing = before != null && (zoom <= 1 || Math.Abs(last.X - Divider(Place())) < 24);
        dragging = false;
        CaptureMouse();
        if (dividing) MoveDivider(last.X);
    }

    void MoveDivider(double x)
    {
        var box = Place();
        double left = Math.Max(0, box.Left), right = Math.Min(ActualWidth, box.Right);
        Split = (x - left) / Math.Max(1, right - left);
    }

    protected override void OnMouseMove(MouseEventArgs e)
    {
        if (image == null) return;
        var now = e.GetPosition(this);
        if (!IsMouseCaptured) { Cursor = before != null ? Cursors.SizeWE : zoom > 1 ? Cursors.Hand : null; return; }
        if ((now - last).Length > 3) dragging = true;
        if (dividing) MoveDivider(now.X);
        else if (zoom > 1) { pan += now - last; last = now; InvalidateVisual(); }
    }

    protected override void OnMouseLeftButtonUp(MouseButtonEventArgs e)
    {
        if (!IsMouseCaptured) return;
        ReleaseMouseCapture();
        if (!dragging && !dividing && zoom <= 1) Clicked?.Invoke();
        dividing = false;
    }

    protected override void OnKeyDown(KeyEventArgs e)
    {
        e.Handled = true;
        if (e.Key is Key.OemPlus or Key.Add) ZoomBy(1.4);
        else if (e.Key is Key.OemMinus or Key.Subtract) ZoomBy(1 / 1.4);
        else if (before != null && e.Key is Key.Left or Key.Right) Split += e.Key == Key.Left ? -.05 : .05;
        else if (before != null && e.Key == Key.Space) Split = .5;
        else e.Handled = false;
    }

    protected override System.Windows.Automation.Peers.AutomationPeer OnCreateAutomationPeer() => new System.Windows.Automation.Peers.FrameworkElementAutomationPeer(this);
}
