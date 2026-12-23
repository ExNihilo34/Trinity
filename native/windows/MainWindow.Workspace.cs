using System.Windows;
using System.Windows.Controls;
using System.Windows.Media;

namespace TrinityNative;

public partial class MainWindow
{
    public static readonly DependencyProperty ShowWorkflowKeyProperty =
        DependencyProperty.RegisterAttached("ShowWorkflowKey",typeof(bool),typeof(MainWindow),new PropertyMetadata(false));

    public static bool GetShowWorkflowKey(DependencyObject button) => (bool)button.GetValue(ShowWorkflowKeyProperty);
    public static void SetShowWorkflowKey(DependencyObject button,bool value) => button.SetValue(ShowWorkflowKeyProperty,value);

    async void SwapDraft(object sender, RoutedEventArgs e)
    {
        if (busy || closing || !drafts.CanSwap) return;
        StoreDraft();
        if (!drafts.Swap()) return;
        var restored = Current;
        LoadDraft(mode);
        ReturnToDraft();
        if (Direct) SessionJobs("");
        else if (jobs.Any(job => job.Renderer == "native")) SetJobs([]);
        FocusSourceEditor();
        if (!offscreen) await CheckEngine(false);
        if (!closing && !busy && Current == restored && connected)
            Message("Previous draft restored. Switch again to go back. Review your settings before generating.");
    }

    void InitializeWorkspace()
    {
        Modes.SizeChanged += (_,e) =>
        {
            // Key hints are useful only when the full workflow labels fit beside them.
            foreach(var button in Modes.Children.OfType<Button>())
            {
                SetShowWorkflowKey(button,e.NewSize.Width>=928);
                button.FontSize=e.NewSize.Width>=800 ? 15 : 14;
            }
        };
        LocalOnly.Checked += (_, _) => UpdateTrack();
        LocalOnly.Unchecked += (_, _) => UpdateTrack();
        foreach (TextBox field in new[] { CustomWidth, CustomHeight, Frames, Fps, Segments, Steps })
            field.TextChanged += (_, _) => RefreshSummary();
        foreach (ComboBox option in new[] { Pixels, Sound, Batch, Treatment })
            option.SelectionChanged += (_, _) => RefreshSummary();
        foreach (CheckBox option in new[] { OriginalSound, Fit })
        {
            option.Checked += (_, _) => RefreshSummary();
            option.Unchecked += (_, _) => RefreshSummary();
        }
        CanvasHost.SizeChanged += (_, e) =>
        {
            FitProgress();
            bool shortView = e.NewSize.Height < 365;
            bool tallView = e.NewSize.Height >= 720 && e.NewSize.Width >= 800;
            WelcomeMark.Visibility = Visible(e.NewSize.Height >= 270);
            WelcomeMark.Height = WelcomeMark.Width = tallView ? 158 : shortView ? 76 : e.NewSize.Height < 470 ? 90 : 124;
            WelcomePanel.Padding = shortView ? new Thickness(18, 8, 18, 11) : new Thickness(26, 20, 26, 22);
            Welcome.FontSize = shortView ? 20 : tallView ? 34 : 28;
            Invitation.FontSize = tallView ? 16 : 14;
            Invitation.LineHeight = tallView ? 24 : 20;
            Invitation.Visibility = Visible(e.NewSize.Height > 204);
            RainButton.Margin = new Thickness(shortView ? 7 : 14);
            MotionText.Visibility = Visible(!shortView && e.NewSize.Width > 545);
            MotionIcon.Margin = new Thickness(0, 0, MotionText.Visibility == Visibility.Visible ? 6 : 0, 0);
        };
    }

    void SetRainPaused(bool paused)
    {
        Rain.Paused = paused;
        bool available = SystemParameters.ClientAreaAnimation && !SystemParameters.HighContrast;
        RainButton.Visibility = Visible(available);
        MotionIcon.Text = paused ? "\uE768" : "\uE769";
        MotionText.Text = paused ? "Resume rain" : "Pause rain";
        RainButton.ToolTip = MotionText.Text + "   ·   Ctrl+Shift+M";
        System.Windows.Automation.AutomationProperties.SetName(RainButton, MotionText.Text);
    }

    void ToggleRain(object sender, RoutedEventArgs e)
    {
        SetRainPaused(!Rain.Paused);
        if (!offscreen && !MotionPreference.Save(Rain.Paused))
            Message("The rain setting changed for this session. Check access to your Trinity settings folder to keep it.", true);
    }

    void FitWorkspace(Size size)
    {
        CloseActions(false);
        bool compact = size.Height < 710;
        bool narrow = size.Width < 1000;
        EditorPanel.Padding = CanvasPanel.Padding = new Thickness(compact ? 10 : 15);
        Navigation.Margin = new Thickness(0, compact ? 8 : 13, 0, compact ? 8 : 13);
        Modes.Height = compact ? 35 : 42;
        Prompt.Height = compact ? 78 : Math.Clamp(106+(size.Height-900)*.23,106,176);
        Prompt.FontSize = size.Height >= 960 ? 16 : 15;
        Caption.MaxHeight = compact ? 19 : 38;
        CaptureLabel.Visibility = Visibility.Visible;
        FinderLabel.Visibility = Visible(size.Width>=1160);
        FinderPanel.Margin = new Thickness(24,Math.Max(24,(size.Height-520)/2),24,24);
        DraftButton.Content = narrow ? "Draft" : "Back to draft";
        History.MaxWidth = narrow ? 136 : size.Width < 1200 ? 178 : 282;
        ReloadJobs.Content = narrow ? "Recent" : "Recent jobs";
        StripToggle.Content = narrow ? "Show" : "Previews";
        Status.MaxHeight = compact ? 54 : 91;
        Status.TextTrimming = TextTrimming.CharacterEllipsis;
        Status.ToolTip = new ToolTip { Content = Status.Text };
    }

    void RefreshSummary()
    {
        if (OutputNote == null || Pixels.SelectedIndex < 0) return;
        PromptHeader.Margin = new Thickness(0, mode == 0 ? 0 : 12, 0, 0);
        string dimensions = Pixels.SelectedIndex == sizes.Length - 1
            ? $"{CustomWidth.Text} × {CustomHeight.Text}" : sizes[Pixels.SelectedIndex];
        string sound = Sound.SelectedItem as string ?? "";
        if (Sound.SelectedIndex == 3) sound = Current.Track == null ? "Choose audio" : "Custom audio";
        string text;
        if (mode < 2)
        {
            int count = Direct ? Math.Max(1, Batch.SelectedIndex + 1) : 1;
            text = $"{count} {(count == 1 ? "image" : "images")}   ·   {dimensions}";
            if (AI) text += $"   ·   {Steps.Text} steps";
        }
        else if (mode == 2)
        {
            int segments = Direct ? 1 : int.TryParse(Segments.Text, out int n) ? n : 0;
            int limit = Direct ? 600 : 81;
            string duration = int.TryParse(Frames.Text, out var frames) && frames > 0 && frames <= limit &&
                segments is >= 1 and <= 12 && int.TryParse(Fps.Text, out int fps) && fps is >= 1 and <= 60
                ? $"{(1 + (frames - 1) * segments) / (double)fps:0.##} s" : "Check timing";
            text = $"{dimensions}   ·   {duration}   ·   {(Direct ? "Silent" : sound)}";
        }
        else text = Direct
            ? $"MP4   ·   {(OriginalSound.IsChecked == true ? "Keep available audio" : "Muted")}"
            : $"{(MovieGrade ? "Full length" : "AI restyle")}   ·   {sound}";
        OutputNote.Text = text;
        OutputNote.ToolTip = text;
    }
}
