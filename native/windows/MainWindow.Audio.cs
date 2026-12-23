using System.IO;
using System.Windows;
using TrinityNative.Core;

namespace TrinityNative;

public partial class MainWindow
{
    void RevealTrack()
    {
        if (updating || Direct || Sound.SelectedIndex != 3) return;
        _ = Dispatcher.InvokeAsync(() =>
        {
            if (!closing && !Direct && Sound.SelectedIndex == 3) TrackPanel.BringIntoView();
        }, System.Windows.Threading.DispatcherPriority.Loaded);
    }

    void UpdateTrack()
    {
        TrackPanel.Visibility = Visible(Sound.SelectedIndex == 3);
        var track = Current.Track;
        ClearTrack.Visibility = Visible(track != null);
        ChooseTrack.Content = track == null ? "Choose audio" : Short(Path.GetFileName(track.FileName), 30);
        ChooseTrack.ToolTip = track == null ? "Choose a WAV, MP3 or M4A file up to 128 MiB" : Path.GetFileName(track.FileName);
        string length = track?.Seconds is double seconds ? $"{seconds:0.##} seconds   ·   " : "";
        TrackNote.Text = track == null ? "WAV, MP3 or M4A up to 128 MiB." : length +
            (LocalOnly.IsChecked == true || Current.Origin?.PrivateSource == true
                ? "Picture or video and sound stay on this PC."
                : "The source is allowed to use the selected route.");
        RefreshSummary();
    }

    void RemoveTrack(object sender, RoutedEventArgs e)
    {
        if (busy || closing) return;
        Current.Track = null;
        Sound.SelectedIndex = 0;
        UpdateTrack();
        Sound.Focus();
        Message("Soundtrack removed. Sound is back to Automatic.");
    }

    internal async Task ChooseAudio(string file)
    {
        if (busy || closing || mode < 2 || Direct || Sound.SelectedIndex != 3) return;
        Busy(true);
        PhaseText("Checking soundtrack…");
        try
        {
            var token = operation!.Token;
            var track = await Task.Run(() => Soundtrack.SelectAsync(file, new MediaTools(MediaTools.Installed), token), token);
            Current.Track = track;
            UpdateTrack();
            RevealTrack();
            Message("Audio selected. Nothing has been sent.");
        }
        catch (Exception ex)
        {
            Message(Error(ex) + (Current.Track == null ? "" : " Kept your previous track."), true);
        }
        finally { Busy(false); }
    }

    internal async Task PrepareInputs(RenderRequest request, bool restricted, CancellationToken ct)
    {
        var draft = Current;
        var track = mode >= 2 && Sound.SelectedIndex == 3
            ? draft.Track ?? throw new TrinityException("Choose your soundtrack again.")
            : null;
        // Verify both selections before uploading either one. The locks deny writes and
        // replacements until the service has consumed both inputs, even during retries.
        PhaseText(track == null ? "Checking source…" : "Checking source and soundtrack…");
        using var soundLock = track == null ? null : await Task.Run(() => track.OpenVerifiedAsync(ct), ct);
        using var mediaLock = draft.Origin == null ? NativeRender.LockSource(draft.File) : null;
        if (draft.LibrarySource != null) library.Validate(draft.LibrarySource);
        if (draft.SourceStamp is { } stamp && Stamp(draft.File) != stamp)
            throw new TrinityException("The source changed on disk. Select it again to review the new version.");
        ct.ThrowIfCancellationRequested();
        PhaseText("Preparing source…");
        request.InputId = draft.Origin != null ? await client.ReuseAsync(draft.Origin.Id, restricted, ct)
            : await client.UploadAsync(draft.File, restricted, ct);
        if (track != null)
        {
            PhaseText("Preparing soundtrack…");
            request.AudioId = await client.UploadAsync(track.FileName, restricted, ct);
        }
    }
}
