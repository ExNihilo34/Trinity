using System.Windows;
using System.Windows.Automation;
using System.Windows.Controls;
using System.Windows.Input;

namespace TrinityNative;

// The label over each picture identifies it. The button at each end of the slider
// describes the opposite picture because dragging left hides the left-hand side.
internal sealed class ComparisonControls
{
    readonly Slider slider;
    readonly Button left;
    readonly Button right;
    public ComparisonControls(Slider slider, Button left, Button right)
    {
        this.slider = slider;
        this.left = left;
        this.right = right;
        left.Click += (_,_) => slider.Value = slider.Minimum;
        right.Click += (_,_) => slider.Value = slider.Maximum;
        slider.PreviewKeyDown += (_,e) =>
        {
            if (e.Key == Key.Space && Keyboard.Modifiers == ModifierKeys.None)
            {
                slider.Value = 50;
                e.Handled = true;
            }
        };
        slider.ValueChanged += (_,_) => Highlight();
        Highlight();
    }

    public void Describe(string before, string after)
    {
        left.Content = "Show " + after.ToLowerInvariant();
        right.Content = "Show " + before.ToLowerInvariant();
        string hint = $"Slide left for the {after.ToLowerInvariant()}, right for the {before.ToLowerInvariant()}. Press Space for an even split.";
        slider.ToolTip = hint;
        AutomationProperties.SetName(slider, before + " percentage");
        AutomationProperties.SetHelpText(slider, hint);
        left.ToolTip = $"{left.Content}   ·   Home on the slider";
        right.ToolTip = $"{right.Content}   ·   End on the slider";
    }

    void Highlight()
    {
        Mark(left, slider.Value == slider.Minimum);
        Mark(right, slider.Value == slider.Maximum);
    }

    static void Mark(Button button, bool active)
    {
        if ((AutomationProperties.GetItemStatus(button) == "Full view") == active) return;
        if (active)
        {
            button.SetResourceReference(Control.BackgroundProperty,"Selected");
            button.SetResourceReference(Control.ForegroundProperty,"Ice");
        }
        else
        {
            button.ClearValue(Control.BackgroundProperty);
            button.ClearValue(Control.ForegroundProperty);
        }
        AutomationProperties.SetItemStatus(button, active ? "Full view" : "");
    }
}
