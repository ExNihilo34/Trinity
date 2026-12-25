using System.Globalization;
using System.Windows;
using System.Windows.Data;
using System.Windows.Media;
using System.Windows.Media.Imaging;
using Trinity.Engine;

namespace Trinity;

/// <summary>The small picture beside each style, color look and camera move. Trinity made them all.</summary>
public sealed class Samples : IValueConverter
{
    static readonly Dictionary<string, ImageSource> known = [];
    static readonly Dictionary<string, string> arrows = new()
    {
        ["Push in"] = "\uE8A3", ["Pull back"] = "\uE71F", ["Pan left"] = "\uE72B", ["Pan right"] = "\uE72A",
        ["Tilt up"] = "\uE74A", ["Tilt down"] = "\uE74B", ["Drift"] = "\uE759", ["Hold"] = "\uE769"
    };

    public object? Convert(object value, Type target, object parameter, CultureInfo culture) => value is string name && (arrows.ContainsKey(name) || Styles.Names.Contains(name) || RenderPlan.Grades.Contains(name)) ? For(name) : null;
    public object ConvertBack(object value, Type target, object parameter, CultureInfo culture) => throw new NotSupportedException();

    internal static ImageSource For(string name)
    {
        if (known.TryGetValue(name, out var made)) return made;
        return known[name] = arrows.TryGetValue(name, out var arrow) ? Move(arrow) : Load(name);
    }

    static BitmapImage Load(string name)
    {
        var image = new BitmapImage(new Uri($"pack://application:,,,/Trinity;component/Samples/{name.Replace(" ", "-")}.jpg"));
        image.Freeze();
        return image;
    }

    static DrawingImage Move(string arrow)
    {
        var words = new FormattedText(arrow, CultureInfo.InvariantCulture, FlowDirection.LeftToRight, new Typeface((FontFamily)Application.Current.FindResource("Symbols"), FontStyles.Normal, FontWeights.Normal, FontStretches.Normal), 52, Brushes.White, 1);
        var group = new DrawingGroup();
        using (var dc = group.Open())
        {
            dc.DrawImage(For(Styles.None), new Rect(0, 0, 192, 192));
            dc.DrawRectangle(new SolidColorBrush(Color.FromArgb(120, 4, 10, 21)), null, new Rect(0, 0, 192, 192));
            dc.DrawText(words, new Point(96 - words.Width / 2, 96 - words.Height / 2));
        }
        group.Freeze();
        var image = new DrawingImage(group);
        image.Freeze();
        return image;
    }
}
