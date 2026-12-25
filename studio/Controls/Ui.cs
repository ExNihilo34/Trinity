using System.Windows;
using System.Windows.Controls;
using System.Windows.Media;
using System.Windows.Media.Animation;

namespace Trinity;

/// <summary>Small additions to standard controls: a symbol, a hint and a corner size.</summary>
public static class Ui
{
    public static readonly DependencyProperty IconProperty = DependencyProperty.RegisterAttached("Icon", typeof(string), typeof(Ui), new PropertyMetadata(""));
    public static string GetIcon(DependencyObject d) => (string)d.GetValue(IconProperty);
    public static void SetIcon(DependencyObject d, string value) => d.SetValue(IconProperty, value);

    public static readonly DependencyProperty HintProperty = DependencyProperty.RegisterAttached("Hint", typeof(string), typeof(Ui), new PropertyMetadata(""));
    public static string GetHint(DependencyObject d) => (string)d.GetValue(HintProperty);
    public static void SetHint(DependencyObject d, string value) => d.SetValue(HintProperty, value);

    public static readonly DependencyProperty RoundProperty = DependencyProperty.RegisterAttached("Round", typeof(CornerRadius), typeof(Ui), new PropertyMetadata(new CornerRadius(10)));
    public static CornerRadius GetRound(DependencyObject d) => (CornerRadius)d.GetValue(RoundProperty);
    public static void SetRound(DependencyObject d, CornerRadius value) => d.SetValue(RoundProperty, value);

    internal static Brush Brush(string key) => (Brush)Application.Current.FindResource(key);
    internal static Style Style(string key) => (Style)Application.Current.FindResource(key);

    internal static Button Button(string? text, string icon, Action click, string style = "", string? tip = null)
    {
        var button = new Button { Content = text, ToolTip = tip };
        if (style != "") button.Style = Style(style);
        SetIcon(button, icon);
        System.Windows.Automation.AutomationProperties.SetName(button, text ?? tip ?? "");
        button.Click += (_, _) => click();
        return button;
    }

    /// <summary>Eases something into place, unless Windows animations are off.</summary>
    internal static void Rise(UIElement part, double from)
    {
        if (!SystemParameters.ClientAreaAnimation) return;
        var time = TimeSpan.FromMilliseconds(220);
        var move = new TranslateTransform();
        part.RenderTransform = move;
        part.BeginAnimation(UIElement.OpacityProperty, new DoubleAnimation(0, 1, time) { FillBehavior = FillBehavior.Stop });
        move.BeginAnimation(TranslateTransform.YProperty, new DoubleAnimation(from, 0, time) { EasingFunction = new CubicEase { EasingMode = EasingMode.EaseOut }, FillBehavior = FillBehavior.Stop });
    }

    internal static TextBlock Words(string text, string style = "Note") => new() { Text = text, Style = Style(style) };
    internal static Visibility Show(bool value) => value ? Visibility.Visible : Visibility.Collapsed;
}
