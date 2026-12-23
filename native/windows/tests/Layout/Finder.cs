using System.Windows;
using System.Windows.Automation;
using System.Windows.Controls;
using System.Windows.Input;
using TrinityNative;
using TrinityNative.Core;

internal static partial class Layout
{
    static void TestFinder(TrinityClient client, string? output)
    {
        var w = new MainWindow(client, true);
        var root = (FrameworkElement)w.Content;
        var workflows = w.Modes.Children.OfType<Button>().ToArray();
        bool Open() => w.FinderOverlay.Visibility == Visibility.Visible;
        Rect Bounds(FrameworkElement item) => new(item.TranslatePoint(new Point(), root), item.RenderSize);
        void DrawFinder(int width, int height, string? screen = null)
        {
            Draw(w, width, height, screen ?? "finder", screen == null ? null : output);
            var area = new Rect(0, 0, width, height);
            var buttons = new[] { w.Start, w.FindTools, w.FilesButton, w.UpscaleFile, w.Capture, w.Refresh };
            var visible = buttons.Where(b => b.Visibility == Visibility.Visible).OrderBy(b => Bounds(b).Left).ToArray();
            Check(visible.Contains(w.FindTools) && visible.Contains(w.Refresh), "finder and refresh reachable at " + width);
            double end = 0;
            foreach (var button in visible)
            {
                var box = Bounds(button);
                Check(area.Contains(box) && box.Width >= 28 && box.Height >= 24 && box.Left >= end,
                    $"header {button.Name} at {width}: {box}, previous right edge {end}");
                end = box.Right;
            }
            if (!Open()) return;
            foreach (var element in new FrameworkElement[] { w.FindQuery, w.ExitFinder, w.FindResults, w.NoTools })
            {
                if (element.Visibility != Visibility.Visible) continue;
                var box = Bounds(element);
                Check(area.Contains(box) && box.Width >= 24 && box.Height >= 12,
                    $"picker {element.Name} fits at {width}: {box}");
            }
            Check(w.FindQuery.ActualWidth >= 180 && w.FindQuery.IsEnabled && w.ExitFinder.IsEnabled,
                "room to search and close the picker at " + width);
            Check(area.Contains(Bounds(w.FinderPanel)) && Bounds(w.FinderPanel).Contains(Bounds(w.FindQuery)),
                "tool search stays inside its panel at " + width);
            if (w.FindResults.Items.Count == 0) return;
            var selected = (ListBoxItem)w.FindResults.ItemContainerGenerator.ContainerFromIndex(w.FindResults.SelectedIndex);
            var row = Bounds(selected);
            var list = Bounds(w.FindResults);
            Check(list.Height >= row.Height && row.Height >= 25 && row.Width >= 230 &&
                  row.Top >= list.Top - 1 && row.Bottom <= list.Bottom + 1,
                $"selected tool visible at {width}: {row} within {list}");
        }
        void ShowTools()
        {
            Check(w.FindTools.IsEnabled && !Open(), "tool button available");
            Click(w.FindTools);
            Check(Open() && w.FindQuery.Text.Length == 0 && w.FindResults.Items.Count >= 6 &&
                  w.FindResults.SelectedIndex == 0 && w.NoTools.Visibility != Visibility.Visible,
                "opening the picker restores its full list and first selection");
        }
        void Search(string query, string expected, string? shortcut = null)
        {
            w.FindQuery.Text = query;
            Check(w.FindResults.SelectedIndex == 0 && w.FindResults.SelectedItem is MainWindow.ToolItem choice &&
                  choice.Title.StartsWith(expected, StringComparison.OrdinalIgnoreCase) &&
                  (shortcut == null || choice.Shortcut.Equals(shortcut, StringComparison.OrdinalIgnoreCase)) &&
                  w.NoTools.Visibility != Visibility.Visible, $"first result for {query} is {expected}");
        }

        // The offline service route adds a Start button to the narrowest header. Never click it.
        w.Renderer.SelectedIndex = 0;
        foreach (var width in new[] { 877, 895, 1020, 1360 })
        {
            DrawFinder(width, 580);
            Check(w.Start.Visibility == Visibility.Visible, "offline renderer offers Start at " + width);
        }
        w.Renderer.SelectedIndex = 3;
        w.Prompt.Text = "An alpine lake";
        w.Seed.Text = "0";
        ShowTools();
        foreach (var (width, height) in new[] { (895,580), (1360,860), (3440,1440) })
            DrawFinder(width, height, "finder");
        var first = w.FindResults.SelectedItem;
        Check(!w.FindResults.Items.Cast<MainWindow.ToolItem>().Any(t => t.Shortcut is "Ctrl+O" or "Ctrl+S" or "Ctrl+D"),
            "hide source and result actions that cannot be used in a fresh text draft");
        Check(w.FinderKey(Key.Down) && w.FindResults.SelectedIndex == 1 &&
              w.FinderKey(Key.Up) && ReferenceEquals(first, w.FindResults.SelectedItem),
            "arrow keys move the highlight without running a tool");
        Check(w.FinderKey(Key.Up) && w.FindResults.SelectedIndex == w.FindResults.Items.Count - 1 &&
              w.FinderKey(Key.Down) && w.FindResults.SelectedIndex == 0, "arrows wrap at both ends of the tool list");
        Search("enlarge", "Upscale");
        Search("star", "Files");
        Search("animate picture", "Image to video", "Ctrl+3");
        DrawFinder(895, 580, "finder-search");
        Check(w.FinderPanel.ActualHeight<300 && w.ClearToolQuery.Visibility==Visibility.Visible,"short results resize the panel");
        Click(w.ClearToolQuery);
        Check(w.FindQuery.Text=="" && w.ClearToolQuery.Visibility==Visibility.Collapsed && w.FindResults.Items.Count>=6,"clear and restore tools");
        w.FindQuery.Text = "no matching tool zzz";
        Check(w.FindResults.Items.Count == 0 && w.FindResults.SelectedIndex == -1 &&
              w.NoTools.Visibility == Visibility.Visible, "no stale selection when no tool matches");
        DrawFinder(895, 580, "finder-empty");
        w.FinderKey(Key.Enter);
        Check(Open() && w.FinderKey(Key.Escape) && !Open() && w.Prompt.Text == "An alpine lake" && w.Seed.Text == "0",
            "empty Enter and Escape leave the original draft unchanged");
        ShowTools();
        Search("ctrl+4", "Video to video", "Ctrl+4");
        Click(w.ExitFinder);
        Check(!Open() && w.Seed.Text == "0", "close button dismisses without running the highlighted workflow");
        ShowTools();
        w.FinderOverlay.RaiseEvent(new MouseButtonEventArgs(Mouse.PrimaryDevice, Environment.TickCount, MouseButton.Left)
            { RoutedEvent = UIElement.MouseDownEvent, Source = w.FinderOverlay });
        Check(!Open() && w.Prompt.Text == "An alpine lake", "clicking the backdrop closes only the tool picker");

        Click(workflows[1]);
        w.Prompt.Text = "A bronze finish";
        w.Strength.Value = 47;
        Click(workflows[2]);
        w.Treatment.SelectedIndex = 2;
        w.Frames.Text = "72";
        Click(workflows[3]);
        w.Treatment.SelectedIndex = 3;
        w.OriginalSound.IsChecked = false;
        Pump(async () =>
        {
            string[] names = ["Text to image", "Image to image", "Image to video", "Video to video"];
            string[] queries = ["ctrl+1", "ctrl+2", "animate picture", "ctrl+4"];
            foreach (int index in new[] { 0, 2, 1, 3 })
            {
                ShowTools();
                Search(queries[index], names[index], "Ctrl+" + (index + 1));
                Check(w.FinderKey(Key.Enter), "Enter handles the highlighted workflow");
                await w.FinderWork;
                Check(!Open() && AutomationProperties.GetItemStatus(workflows[index]) == "Selected",
                    "picker opens the chosen workflow and closes");
                Check(index switch
                {
                    0 => w.Prompt.Text == "An alpine lake" && w.Seed.Text == "0",
                    1 => w.Prompt.Text == "A bronze finish" && w.Strength.Value == 47,
                    2 => w.Treatment.SelectedIndex == 2 && w.Frames.Text == "72",
                    3 => w.Treatment.SelectedIndex == 3 && w.OriginalSound.IsChecked == false,
                    _ => false
                }, "picker reuses the saved draft for " + names[index]);
            }
            ShowTools();
            Search("Ctrl+O", "Choose source", "Ctrl+O");
            Search("ctrl+1", names[0], "Ctrl+1");
            DrawFinder(895, 580);
            var row = (ListBoxItem)w.FindResults.ItemContainerGenerator.ContainerFromIndex(0);
            Check(AutomationProperties.GetName(row) == names[0] &&
                  AutomationProperties.GetAcceleratorKey(row) == "Ctrl+1", "result announces name and shortcut");
            row.RaiseEvent(new MouseButtonEventArgs(Mouse.PrimaryDevice, Environment.TickCount, MouseButton.Left)
                { RoutedEvent = UIElement.PreviewMouseLeftButtonUpEvent, Source = row });
            await w.FinderWork;
            Check(!Open() && w.Prompt.Text == "An alpine lake" && w.Seed.Text == "0" &&
                  !w.FinderKey(Key.Down), "mouse activation restores the draft and releases arrow keys");
        });
        Console.WriteLine("Passed tool picker layout, keyword and shortcut search, dismissal and all four workflow drafts.");
    }
}
