using System.Windows;
using System.Windows.Controls;
using System.Windows.Input;
using System.Windows.Threading;
using TrinityNative;
using TrinityNative.Core;

internal static partial class Layout
{
    static void ClickNote(FilesWindow window, Button button) => Pump(async () =>
    {
        Click(button);
        await window.NoteWrite.WaitAsync(TimeSpan.FromSeconds(20));
        Check(!window.SavingNote, "note controls restored after " + button.Name);
    });

    // Hold the real save at the worker boundary. All inputs are routed to the offscreen
    // window. Nothing is posted to the keyboard or to the user's desktop.
    static void CheckNoteSaving(TrinityClient client, MediaLibrary library, string target, string? output)
    {
        LibraryFile Read() => library.Scan().Single(item => item.FullPath == target);

        async Task Exercise(string draft, bool star, bool fail, bool stay = false)
        {
            var before = Read();
            var w = new FilesWindow(client, library);
            w.DisplayScan(library.ScanWithStatus(), target, true);
            Click(w.LabelButton);
            w.LabelText.Text = draft;
            Check(w.ApplyLabel.IsEnabled && w.Star.IsEnabled, "ready to edit the synthetic file");
            if (!star && !fail && !stay)
            {
                await w.LoadSelectedPreview();
                ((FilesWindow.Tile)w.Gallery.SelectedItem).Thumbnail =
                    (System.Windows.Media.Imaging.BitmapSource)w.Picture.Source!;
            }

            int started = 0, closed = 0, uiThread = Environment.CurrentManagedThreadId;
            string? noticeOnClose = null;
            w.Closed += (_, _) => { closed++; noticeOnClose = w.Notice.Text; };
            var entered = new TaskCompletionSource<int>(TaskCreationOptions.RunContinuationsAsynchronously);
            using var release = new ManualResetEventSlim();
            const string failure = "Could not save this test label. Try again.";
            w.WriteNote = (item, favorite, label) =>
            {
                Interlocked.Increment(ref started);
                int worker = Environment.CurrentManagedThreadId;
                entered.TrySetResult(worker);
                if (worker == uiThread || !release.Wait(TimeSpan.FromSeconds(30)))
                    throw new InvalidOperationException("Note writer blocked the dispatcher or did not resume.");
                if (fail) throw new TrinityException(failure);
                return library.Update(item, favorite, label);
            };

            var submit = star ? w.Star : w.ApplyLabel;
            Click(submit);
            var pending = w.NoteWrite;
            try
            {
                Check(await entered.Task.WaitAsync(TimeSpan.FromSeconds(10)) != uiThread, "writing on a worker");
                Check(w.SavingNote && w.SaveIndicator.Visibility == Visibility.Visible &&
                      !pending.IsCompleted && !w.Star.IsEnabled && !w.ApplyLabel.IsEnabled &&
                      !w.Refresh.IsEnabled, "disable competing writes and scans during a save");
                // Bypass the disabled button to exercise the event handler's own reentry guard.
                Click(submit);
                Click(star ? w.ApplyLabel : w.Star);
                await w.Dispatcher.InvokeAsync(() =>
                {
                    foreach (var key in new[] { Key.Enter, Key.F5 })
                    {
                        var input = new KeyEventArgs(Keyboard.PrimaryDevice, new LayoutInput(), 0, key)
                            { RoutedEvent = Keyboard.PreviewKeyDownEvent };
                        w.RaiseEvent(input);
                        Check(input.Handled, "consume " + key + " during a note save");
                    }
                }, DispatcherPriority.Input);
                Check(ReferenceEquals(w.NoteWrite, pending) && !pending.IsCompleted && Volatile.Read(ref started) == 1,
                    "keyboard remains responsive without replacing the in-flight write");
                if (!star && !fail && !stay) DrawFiles(w, "label-saving", output);
                for (int i = 0; i < 2; i++)
                {
                    var closing = new System.ComponentModel.CancelEventArgs();
                    w.ClosingFiles(w, closing);
                    Check(closing.Cancel && closed == 0 && w.LabelDecision.Visibility != Visibility.Visible,
                        "close waits for the save without discarding the draft");
                }
                Check(w.DoneButton.IsEnabled && Equals(w.DoneButton.Content, "Stay open"),
                    "can withdraw the close request without interrupting a write");
                if (!star && !fail && !stay) DrawFiles(w, "label-wait-close", output);
                if (stay)
                {
                    var escape = new KeyEventArgs(Keyboard.PrimaryDevice, new LayoutInput(), 0, Key.Escape)
                        { RoutedEvent = Keyboard.PreviewKeyDownEvent };
                    w.RaiseEvent(escape);
                    Check(escape.Handled && Equals(w.DoneButton.Content, "Done") && w.SavingNote,
                        "Escape withdraws the pending close while the write continues");
                }
                Check(Read() == before, "nothing written before the worker resumes");
            }
            finally
            {
                release.Set();
                await pending.WaitAsync(TimeSpan.FromSeconds(20));
            }
            await w.Dispatcher.InvokeAsync(() => { }, DispatcherPriority.ApplicationIdle);
            Check(!w.SavingNote && started == 1 && w.SaveIndicator.Visibility == Visibility.Collapsed,
                "one completed write per submission and no lingering progress");
            var saved = Read();
            if (stay)
            {
                Check(closed == 0 && saved.Label == draft && w.LabelEditor.Visibility == Visibility.Collapsed &&
                      w.Refresh.IsEnabled, "withdrawing a close request keeps the completed edit and window");
                w.Close();
                return;
            }
            if (fail)
            {
                Check(closed == 0 && saved == before && w.LabelText.Text == draft && w.ApplyLabel.IsEnabled &&
                      w.LabelText.IsEnabled && w.Notice.Text.Contains(failure), "failed save retains an editable draft");
            }
            else if (star)
            {
                Check(closed == 0 && saved.Favorite != before.Favorite && saved.Label == before.Label &&
                      w.LabelDecision.Visibility == Visibility.Visible && w.ProposedValue.Text == draft,
                    "a saved star still requires explicit consent to discard an unrelated pending label");
                Click(w.DismissDecision);
                Check(w.LabelText.Text == draft && w.ApplyLabel.IsEnabled, "return to the unsaved label");
            }
            else
            {
                Check(closed == 1 && saved.Label == draft && saved.Favorite == before.Favorite &&
                      w.Notice.Text == noticeOnClose, "successful save closes once without late feedback");
                return;
            }

            // Neither a failed save nor a dismissed close decision should close the next save.
            w.WriteNote = library.Update;
            Click(w.ApplyLabel);
            await w.NoteWrite.WaitAsync(TimeSpan.FromSeconds(20));
            await w.Dispatcher.InvokeAsync(() => { }, DispatcherPriority.ApplicationIdle);
            Check(closed == 0 && !w.SavingNote && Read() == (saved with { Label = draft }) &&
                  w.LabelEditor.Visibility == Visibility.Collapsed, "retry saves exactly this label and stays open");
            w.Close();
            Check(closed == 1, "normal close after retry");
        }

        Pump(() => Exercise("Evening harbor", false, false));
        Pump(() => Exercise("Harbor at sunset", false, false, true));
        Pump(() => Exercise("Warm evening light", false, true));
        Pump(() => Exercise("Lights on the water", true, false));
        Console.WriteLine("Passed background note writes, keyboard input, repeated submits, deferred close, failure and retry.");
    }
}
