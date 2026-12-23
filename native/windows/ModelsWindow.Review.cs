using System.ComponentModel;
using System.Windows;
using System.Windows.Automation;
using System.Windows.Controls;
using System.Windows.Input;

namespace TrinityNative;

public partial class ModelsWindow
{
    TaskCompletionSource<bool>? review;
    CancellationTokenSource? reviewFor;
    IInputElement? previousFocus;

    Task<bool> Confirm(string title,string text,string accept,bool warning=false,CancellationTokenSource? operation=null)
    {
        if(review!=null)return Task.FromResult(false);
        review=new(TaskCreationOptions.RunContinuationsAsynchronously);
        reviewFor=operation;
        previousFocus=Keyboard.FocusedElement;
        ModelView.IsEnabled=false;
        ReviewTitle.Text=title;
        ReviewText.Text=text;
        ReviewScroll.ScrollToTop();
        Proceed.Content=accept;
        Proceed.SetResourceReference(Control.BackgroundProperty,warning?"Warn":"Sky");
        GoBack.Content=operation==null?"Go back":"Keep working";
        Review.Visibility=Visibility.Visible;
        AutomationProperties.SetName(Review,title);
        GoBack.Focus();
        return review.Task;
    }

    void FinishReview(bool proceed)
    {
        if(review is not { } pending)return;
        Review.Visibility=Visibility.Collapsed;
        ModelView.IsEnabled=true;
        ReviewText.Text="";
        reviewFor=null;
        review=null;
        previousFocus?.Focus();
        previousFocus=null;
        pending.TrySetResult(proceed);
    }

    void Decline(object sender,RoutedEventArgs e)=>FinishReview(false);
    void Accept(object sender,RoutedEventArgs e)=>FinishReview(true);

    internal async void OnClose(object? sender,CancelEventArgs e)
    {
        if(review!=null){
            e.Cancel=true;
            FinishReview(false);
            return;
        }
        if(active is not { } op)return;
        e.Cancel=true;
        bool cancellable=CancelButton.Visibility==Visibility.Visible && CancelButton.IsEnabled;
        if(cancellable)
        {
            bool accepted=await Confirm(downloading?"Pause download?":"Cancel operation?",downloading?
                "Pause this download and close Models? Saved progress will be available in the library.":
                "Cancel the current operation and close Models?",
                downloading?"Pause and close":"Cancel and close",true,op);
            // The task can complete while the question is visible. A decision on
            // this operation must never stop another task, or close a later session.
            if(!accepted || !ReferenceEquals(active,op))return;
        }
        closeFor=op;
        if(cancellable)Cancel(this,new RoutedEventArgs());
        else Message("Models will close when the current operation finishes.");
    }
}
