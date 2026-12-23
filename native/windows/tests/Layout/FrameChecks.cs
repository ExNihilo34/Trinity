using System.IO;
using System.Windows;
using TrinityNative;
using TrinityNative.Core;

internal static partial class Layout
{
    static void CheckFrameTimes()
    {
        foreach (var (entry, expected) in new[] {
            ("0", 0d), ("1.25", 1.25), ("2:03.456", 123.456), ("1:02:03.004", 3723.004),
            ("24:00:00.000", 86400d)
        })
            Check(FrameWindow.TryTime(entry, out double seconds) && Math.Abs(seconds - expected) < .000001,
                "frame time parses " + entry);
        Check(FrameWindow.Clock(86400) == "24:00:00.000", "the clock does not wrap at midnight");
        foreach (string entry in new[] { "", "abc", "-0.25", "NaN", "Infinity", "1:60", "1:60:00", "1:2:3:4" })
            Check(!FrameWindow.TryTime(entry, out _), "invalid frame time rejected: " + entry);
    }

    static void DrawFrame(FrameWindow window, int width, int height, string name, string? output)
    {
        var content = (FrameworkElement)window.Content;
        content.Measure(new Size(width, height));
        content.Arrange(new Rect(0, 0, width, height));
        content.UpdateLayout();
        foreach(var control in new FrameworkElement[]{window.StepBack,window.StepNext,window.TimeEntry,window.JumpButton,
            window.Position,window.SaveButton,window.EditButton,window.Details,window.CancelButton})
        {
            var start=control.TranslatePoint(new Point(),content);
            Check(start.X>=0 && start.Y>=0 && start.X+control.ActualWidth<=width+1 && start.Y+control.ActualHeight<=height+1 &&
                control.ActualWidth>26 && control.ActualHeight>12,control.Name+" fits frame dialog "+width);
        }
        Check(window.Preview.ActualHeight>=110,"preview remains usable at "+width);
        SaveScreen(content, width, height, name, output);
    }

    static async Task CheckFrameNavigation(FrameWindow w, string? output)
    {
        Check(!w.StepBack.IsEnabled && w.StepNext.IsEnabled, "cannot step before the first frame");
        w.TimeEntry.Text = "1.25";
        Click(w.JumpButton);
        await w.LastSeek;
        Check(Math.Abs(w.Timeline.Value - 1.25) < .001 && w.Preview.Source != null && w.SaveButton.IsEnabled &&
            w.StepBack.IsEnabled && w.StepNext.IsEnabled, "jump to 1.25 seconds. " + w.Details.Text);
        DrawFrame(w, 628, 415, "frame-time", output);
        DrawFrame(w, 1430, 880, "frame-time", output);

        // The studio fixture is rendered at 12 frames per second.
        Click(w.StepNext);
        await w.LastSeek;
        Check(Math.Abs(w.Timeline.Value - (1.25 + 1d / 12)) < .002 && w.SaveButton.IsEnabled,
            "next advances one frame at the clip's frame rate");
        double exact=w.Timeline.Value;
        var same=w.Preview.Source;
        Click(w.JumpButton);
        await w.LastSeek;
        Check(w.Timeline.Value==exact && same==w.Preview.Source,"Go preserves the exact submillisecond instant");
        Click(w.StepBack);
        await w.LastSeek;
        Check(Math.Abs(w.Timeline.Value - 1.25) < .002 && w.SaveButton.IsEnabled,
            "previous returns to the selected frame");

        var selected = w.Preview.Source;
        double position = w.Timeline.Value;
        foreach (string entry in new[] { "not a time", "0:04" })
        {
            w.TimeEntry.Text = entry;
            Click(w.JumpButton);
            await w.LastSeek;
            Check(w.Timeline.Value == position && selected != null && w.Preview.Source == selected &&
                !w.SaveButton.IsEnabled && !w.EditButton.IsEnabled,
                "invalid time preserves the preview and blocks both save actions: " + entry);
        }
        DrawFrame(w, 628, 415, "frame-error", output);
        w.TimeEntry.Text = "0:01.500";
        Click(w.JumpButton);
        await w.LastSeek;
        Check(Math.Abs(w.Timeline.Value - 1.5) < .001 && w.SaveButton.IsEnabled && w.EditButton.IsEnabled,
            "a corrected time restores both save actions");
        w.TimeEntry.Text = "-1";
        Click(w.JumpButton);
        Check(!w.SaveButton.IsEnabled, "negative time cannot be saved");
        w.Timeline.Value = .75;
        await w.LastSeek;
        Check(w.SaveButton.IsEnabled && w.EditButton.IsEnabled &&
            FrameWindow.TryTime(w.TimeEntry.Text, out double current) && Math.Abs(current - .75) < .001,
            "a new slider selection replaces invalid input and restores saving");
    }

    static async Task CheckFrameLifetime(string clip, MediaLibrary library, string? firstSave)
    {
        var second = new FrameWindow(clip, library);
        try
        {
            await second.LoadClip();
            var save=second.Commit(false);
            await second.Commit(true);
            await save;
            Check(!second.Edit && File.Exists(second.Saved) && second.Saved != firstSave && File.Exists(firstSave),
                "save without refining keeps both captures");
        }
        finally { second.ReleaseFrame(); }

        var missing = new FrameWindow(Path.Combine(library.OutputFolder, "missing.mp4"), library);
        try
        {
            await missing.LoadClip();
            Check(missing.Preview.Source == null && !missing.SaveButton.IsEnabled && !missing.EditButton.IsEnabled &&
                !string.IsNullOrWhiteSpace(missing.Details.Text), "missing clip explains the error and prevents saving");
        }
        finally { missing.ReleaseFrame(); }

        var closing = new FrameWindow(clip, library);
        Task pending;
        try
        {
            await closing.LoadClip();
            closing.Timeline.Value = 1;
            pending = closing.LastSeek;
            Check(!pending.IsCompleted, "frame seek is in flight before closing");
        }
        finally { closing.ReleaseFrame(); }
        await pending;
        Check(closing.Saved == null && !closing.SaveButton.IsEnabled && !closing.EditButton.IsEnabled,
            "closing during a seek prevents late updates from enabling save");
    }
}
