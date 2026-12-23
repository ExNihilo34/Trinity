using System.Windows;
using System.Windows.Input;
using System.Windows.Threading;

namespace TrinityNative;

public partial class MainWindow
{
    IInputElement? focusBeforeExit;
    bool exitAfterWork;

    void RequestStop()
    {
        if (!rendering || stopping) return;
        stopping = true;
        UpdateButtons();
        PhaseText("Cancelling…");
        // A submitted service job must be cancelled by id. Never abandon the response
        // just because the window received a close request during submission.
        if (!submitting && activeId == null) operation?.Cancel();
        else if (activeId != null) operation?.CancelAfter(TimeSpan.FromSeconds(30));
    }

    internal void AskToClose()
    {
        if (!busy || ClosePrompt.Visibility == Visibility.Visible) return;
        focusBeforeExit = Keyboard.FocusedElement;
        bool cancel = rendering && !stopping;
        CloseQuestion.Text = cancel && finalPreview ? "Stop preview and close Trinity?" :
            cancel ? "Cancel and close Trinity?" : "Close when finished?";
        CloseExplanation.Text = cancel && finalPreview
            ? "The result is already saved. Closing stops its preview and clears your drafts."
            : readingSource
            ? "Stop checking this file and close Trinity? Files on disk stay unchanged. Closing clears your drafts."
            : cancel
            ? "Trinity will ask the renderer to stop. Completed files stay in Files. Closing clears your drafts."
            : "Trinity will finish the current operation before closing. Saved files stay on disk. Closing clears your drafts.";
        ContinueWork.Content = cancel ? "Keep working" : "Stay open";
        CancelAndClose.Content = cancel && finalPreview ? "Stop preview and close" : cancel ? "Cancel and close" : "Finish and close";
        CancelAndClose.Visibility = Visibility.Visible;
        ClosePrompt.Visibility = Visibility.Visible;
        StudioRoot.IsEnabled = false;
        ContinueWork.Focus();
    }

    void DismissExit(object sender, RoutedEventArgs e)
    {
        exitAfterWork = false;
        HideExitPrompt();
    }

    void HideExitPrompt()
    {
        ClosePrompt.Visibility = Visibility.Collapsed;
        StudioRoot.IsEnabled = true;
        if (focusBeforeExit is UIElement { IsVisible: true, IsEnabled: true } element) element.Focus();
        focusBeforeExit = null;
    }

    void ConfirmExit(object sender, RoutedEventArgs e)
    {
        if (!busy || ClosePrompt.Visibility != Visibility.Visible || exitAfterWork) return;
        exitAfterWork = true;
        CloseQuestion.Text = rendering ? "Stopping safely…" : "Finishing your task…";
        CloseExplanation.Text = rendering
            ? "Trinity will close after your task stops and temporary files are released."
            : "Trinity will close after the current operation finishes.";
        CancelAndClose.Visibility = Visibility.Collapsed;
        ContinueWork.Content = "Stay open";
        ContinueWork.Focus();
        RequestStop();
    }

    void FinishExitRequest()
    {
        if (ClosePrompt.Visibility != Visibility.Visible) return;
        if (!exitAfterWork || offscreen)
        {
            exitAfterWork = false;
            HideExitPrompt();
            return;
        }
        // Complete the job's finally block and dispose its file handles before starting shutdown.
        _ = Dispatcher.InvokeAsync(() =>
        {
            bool exit = exitAfterWork;
            exitAfterWork = false;
            HideExitPrompt();
            if (exit && !closing && !busy) Close();
        }, DispatcherPriority.Normal);
    }
}
