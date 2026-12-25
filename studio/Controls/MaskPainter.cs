using System.IO;
using System.Windows;
using System.Windows.Controls;
using System.Windows.Ink;
using System.Windows.Media;
using System.Windows.Media.Imaging;

namespace Trinity;

/// <summary>A brush for marking the part of a picture to change.</summary>
public sealed class MaskPainter : Viewbox
{
    readonly InkCanvas ink = new() { Background = Brushes.Transparent, UseCustomCursor = false };
    double size = 56;
    internal event Action? Changed;

    public MaskPainter()
    {
        Stretch = Stretch.Uniform;
        Child = ink;
        Opacity = .62;
        ink.Strokes.StrokesChanged += (_, _) => Changed?.Invoke();
        Brush(size);
    }

    internal bool HasPaint => ink.Strokes.Count > 0;
    internal double Size => size;

    internal void Frame(int width, int height)
    {
        if (ink.Width == width && ink.Height == height) return;
        // Paint belongs to one exact framing. Clear it when the framing changes.
        ink.Strokes.Clear();
        (ink.Width, ink.Height) = (width, height);
    }

    internal void Brush(double value)
    {
        size = value;
        ink.DefaultDrawingAttributes = new DrawingAttributes { Color = Color.FromRgb(97, 217, 255), Width = value, Height = value, FitToCurve = true, IgnorePressure = true };
    }

    internal void Undo() { if (HasPaint) ink.Strokes.RemoveAt(ink.Strokes.Count - 1); }
    internal void Clear() => ink.Strokes.Clear();
    internal void Add(StylusPointCollectionSource points) => ink.Strokes.Add(new Stroke(points(), ink.DefaultDrawingAttributes.Clone()));
    internal delegate System.Windows.Input.StylusPointCollection StylusPointCollectionSource();

    /// <summary>White where the picture should change, black where it must stay the same.</summary>
    internal byte[]? Png()
    {
        if (!HasPaint) return null;
        int width = (int)ink.Width, height = (int)ink.Height;
        var drawing = new DrawingVisual();
        using (var dc = drawing.RenderOpen())
        {
            dc.DrawRectangle(Brushes.Black, null, new Rect(0, 0, width, height));
            foreach (var stroke in ink.Strokes)
            {
                var copy = stroke.Clone();
                copy.DrawingAttributes.Color = Colors.White;
                copy.Draw(dc);
            }
        }
        var bitmap = new RenderTargetBitmap(width, height, 96, 96, PixelFormats.Pbgra32);
        bitmap.Render(drawing);
        var encoder = new PngBitmapEncoder();
        encoder.Frames.Add(BitmapFrame.Create(bitmap));
        using var stream = new MemoryStream();
        encoder.Save(stream);
        return stream.ToArray();
    }
}
