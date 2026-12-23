using System.Diagnostics;
using System.Globalization;
using System.Windows;
using System.Windows.Media;
using System.Windows.Media.Imaging;
using System.Windows.Threading;

namespace TrinityNative;

/// <summary>Trinity's blue code rain. Only the blank canvas animates. The header uses a still.</summary>
public sealed class MatrixRain : FrameworkElement
{
    static readonly Lazy<BitmapSource[]> Streams = new(CreateStreams);
    readonly DispatcherTimer timer = new(DispatcherPriority.Background)
    {
        Interval = TimeSpan.FromMilliseconds(1000d / 12)
    };
    readonly Stopwatch clock = new();
    Window? host;
    bool paused;
    public bool Animate { get; set; }
    internal bool Running => timer.IsEnabled;
    internal bool Paused
    {
        get => paused;
        set { paused = value; UpdateMotion(); }
    }

    public MatrixRain()
    {
        IsHitTestVisible = false;
        Focusable = false;
        ClipToBounds = true;
        timer.Tick += (_, _) => InvalidateVisual();
        IsVisibleChanged += (_, _) => UpdateMotion();
        Loaded += (_, _) =>
        {
            if (!Animate) return;
            host = Window.GetWindow(this);
            if (host == null) return;
            host.Activated += HostChanged;
            host.Deactivated += HostChanged;
            host.StateChanged += HostChanged;
            SystemParameters.StaticPropertyChanged += SettingsChanged;
            UpdateMotion();
        };
        Unloaded += (_, _) =>
        {
            if (host == null) return;
            SystemParameters.StaticPropertyChanged -= SettingsChanged;
            host.Activated -= HostChanged;
            host.Deactivated -= HostChanged;
            host.StateChanged -= HostChanged;
            host = null;
            UpdateMotion();
        };
    }

    void HostChanged(object? sender, EventArgs e) => UpdateMotion();
    void SettingsChanged(object? sender, System.ComponentModel.PropertyChangedEventArgs e)
    {
        if (e.PropertyName is nameof(SystemParameters.ClientAreaAnimation) or nameof(SystemParameters.HighContrast))
            UpdateMotion();
    }

    void UpdateMotion()
    {
        bool run = Animate && !paused && IsVisible && host is { IsActive: true, WindowState: not WindowState.Minimized }
            && SystemParameters.ClientAreaAnimation && !SystemParameters.HighContrast;
        if (run)
        {
            clock.Start();
            timer.Start();
        }
        else
        {
            timer.Stop();
            clock.Stop();
        }
    }

    protected override void OnRender(DrawingContext dc)
    {
        double width = ActualWidth, height = ActualHeight;
        if (width < 1 || height < 1 || SystemParameters.HighContrast) return;
        // A stable seed gives each column the same trajectory when the window changes size.
        var rng = new Random(281);
        var strips = Streams.Value;
        double time = clock.Elapsed.TotalSeconds;
        int step = Math.Max(Animate ? 16 : 19, (int)Math.Ceiling(width / 240));
        for (int x = -3; x < width; x += step)
        {
            var strip = strips[rng.Next(strips.Length)];
            double speed = 22 + rng.NextDouble() * 58;
            double cycle = height + strip.Height + 40;
            double y = ((rng.NextDouble() * cycle + time * speed) % cycle) - strip.Height;
            double edge = Math.Min(1, Math.Abs(x / width - .5) * 3.2);
            double density = .45 + rng.NextDouble() * .55;
            double alpha = density * (Animate ? .10 + .90 * edge * edge : .26);
            if (y >= height || y + strip.Height < 0) continue;
            dc.PushOpacity(alpha);
            dc.DrawImage(strip, new Rect(x, Math.Floor(y), strip.Width, strip.Height));
            dc.Pop();
        }
    }

    // Rasterize once at 150% for sharp lettering without rebuilding a page of text on each tick.
    static BitmapSource[] CreateStreams()
    {
        const string digits = "0123456789<>+-=/ABCDEFGHIJKLMNOPQRSTUVWXYZ";
        const string kana = "ﾊﾐﾋｰｳｼﾅﾓﾆｻﾜﾂｵﾘｱﾎﾃﾏｹﾒｴｶｷﾑﾕﾗｾﾈｽﾀﾇﾍﾚﾁﾄﾔﾉﾌｲ";
        string alphabet = digits;
        var face = new Typeface("Consolas");
        foreach (string name in new[] { "Yu Gothic", "MS Gothic", "Meiryo" })
        {
            if (!new Typeface(name).TryGetGlyphTypeface(out var font) || !font.CharacterToGlyphMap.ContainsKey('ﾊ')) continue;
            alphabet = kana + kana + digits;
            face = new Typeface("Consolas, " + name);
            break;
        }
        var stream = new SolidColorBrush(Color.FromRgb(20, 131, 255));
        var spark = new SolidColorBrush(Color.FromRgb(67, 186, 255));
        var head = new SolidColorBrush(Color.FromRgb(197, 246, 255));
        var aura = new RadialGradientBrush(Color.FromArgb(160, 0, 149, 255), Color.FromArgb(0, 0, 125, 255));
        var random = new Random(397);
        var strips = new BitmapSource[25];
        for (int i = 0; i < strips.Length; ++i)
        {
            int rows = random.Next(12, 32);
            var visual = new DrawingVisual();
            using (var dc = visual.RenderOpen())
            {
                for (int row = 1; row <= rows; row++)
                {
                    var color = row == rows ? head : row > rows - 4 ? spark : stream;
                    string letter = alphabet[random.Next(alphabet.Length)].ToString();
                    var glyph = new FormattedText(letter, CultureInfo.InvariantCulture, FlowDirection.LeftToRight,
                        face, 14, color, 1.5);
                    dc.PushOpacity(Math.Pow((double)row / rows, 1.25));
                    if (row >= rows - 2) dc.DrawEllipse(aura, null, new Point(11, row * 17 - 6), 11, 12);
                    dc.DrawText(glyph, new Point(11 - glyph.Width / 2, row * 17 - 6 - glyph.Height / 2));
                    dc.Pop();
                }
            }
            var bitmap = new RenderTargetBitmap(33, (rows * 17 + 8) * 3 / 2, 144, 144, PixelFormats.Pbgra32);
            bitmap.Render(visual);
            bitmap.Freeze();
            strips[i] = bitmap;
        }
        return strips;
    }
}
