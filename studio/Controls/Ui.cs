using System.Windows;
using System.Windows.Controls;
using System.Windows.Media;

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

    internal static TextBlock Words(string text, string style = "Note") => new() { Text = text, Style = Style(style) };
    internal static Visibility Show(bool value) => value ? Visibility.Visible : Visibility.Collapsed;
}
