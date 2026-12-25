using System.Windows;
using System.Windows.Media;
using System.Windows.Media.Imaging;

namespace Trinity;

/// <summary>The colors of a picture, spread softly behind it like light on a wall.</summary>
public sealed class Glow : FrameworkElement
{
    const int Side = 40;
    ImageSource? light;

    public Glow()
    {
        IsHitTestVisible = false;
        Opacity = .5;
        OpacityMask = new RadialGradientBrush(new GradientStopCollection { new(Colors.Black, 0), new(Color.FromArgb(190, 0, 0, 0), .55), new(Colors.Transparent, 1) }) { RadiusX = .62, RadiusY = .66 };
        RenderOptions.SetBitmapScalingMode(this, BitmapScalingMode.Linear);
    }

    /// <summary>How far the light spreads. At .5 it fades out exactly at the edges.</summary>
    public double Reach { set => (((RadialGradientBrush)OpacityMask).RadiusX, ((RadialGradientBrush)OpacityMask).RadiusY) = (value, value); }

    internal void Follow(ImageSource? picture)
    {
        light = picture is BitmapSource bitmap ? Soften(bitmap) : null;
        InvalidateVisual();
    }

    protected override void OnRender(DrawingContext dc) { if (light != null) dc.DrawImage(light, new Rect(RenderSize)); }

    // Blurring a tiny copy once costs nothing. A live blur of the whole window would keep the graphics card busy.
    internal static BitmapSource Soften(BitmapSource picture)
    {
        var small = new FormatConvertedBitmap(new TransformedBitmap(picture, new ScaleTransform((double)Side / picture.PixelWidth, (double)Side / picture.PixelHeight)), PixelFormats.Bgr32, null, 0);
        int width = small.PixelWidth, height = small.PixelHeight;
        var pixels = new byte[width * height * 4];
        small.CopyPixels(pixels, width * 4, 0);
        for (int pass = 0; pass < 3; pass++)
        {
            pixels = Spread(pixels, width, height, 1, 0);
            pixels = Spread(pixels, width, height, 0, 1);
        }
        var result = BitmapSource.Create(width, height, 96, 96, PixelFormats.Bgr32, null, pixels, width * 4);
        result.Freeze();
        return result;
    }

    static byte[] Spread(byte[] from, int width, int height, int dx, int dy)
    {
        const int reach = 4;
        var to = new byte[from.Length];
        for (int y = 0; y < height; y++)
            for (int x = 0; x < width; x++)
                for (int c = 0; c < 3; c++)
                {
                    int sum = 0;
                    for (int k = -reach; k <= reach; k++) sum += from[(Math.Clamp(y + k * dy, 0, height - 1) * width + Math.Clamp(x + k * dx, 0, width - 1)) * 4 + c];
                    to[(y * width + x) * 4 + c] = (byte)(sum / (reach * 2 + 1));
                }
        return to;
    }
}
