using System.Windows;
using System.Windows.Automation;
using System.Windows.Controls;
using TrinityNative.Core;

namespace TrinityNative;

public partial class FilesWindow
{
    // The gallery selection can disappear under a filter or a refresh. Only the
    // original file and its latest matching scan may receive this edit.
    LibraryFile? labelOwner, latestOwner;
    bool HasDraft => labelOwner != null && LabelText.Text != labelOwner.Label;
    bool ConflictingLabel => latestOwner != null && labelOwner?.Label != latestOwner.Label;

    void ToggleStar(object? sender,RoutedEventArgs? e)
    {
        if (SavingNote || Filtering || notesPaused || Selected is not { } item) return;
        UpdateNote(item,!item.Favorite,item.Label,false);
    }

    void EditLabel(object? sender,RoutedEventArgs? e)
    {
        if (SavingNote || Filtering || notesPaused || Selected is not { } item) return;
        if (HasDraft)
        {
            if (ImageKey(item) != ImageKey(labelOwner!))
                Message("Apply or cancel the current label before starting another. Choose the name beside the label to find its file.");
            LabelText.Focus();
            return;
        }
        labelOwner=latestOwner=item;
        LabelEditor.Visibility=Visibility.Visible;
        LabelName.Text=item.Name;
        LabelName.ToolTip=item.FullPath;
        AutomationProperties.SetName(LabelTarget,"Find the file being labeled, "+item.Name);
        LabelText.Text=item.Label;
        RefreshLabel();
        LabelText.Focus();
        LabelText.SelectAll();
        Message("A label changes the name here only. Clear it to show the original filename.");
    }

    void RecheckLabel()
    {
        if (labelOwner==null) return;
        var key=ImageKey(labelOwner);
        latestOwner=files.FirstOrDefault(item=>ImageKey(item)==key);
        if (latestOwner!=null && !HasDraft && !notesPaused)
        {
            labelOwner=latestOwner;
            LabelText.Text=latestOwner.Label;
        }
        RefreshLabel();
    }

    void LabelChanged(object sender,TextChangedEventArgs e)=>RefreshLabel();

    void RefreshLabel()
    {
        if (labelOwner==null) return;
        LabelLength.Text=$"{LabelText.Text.Length} / 120";
        string state=notesPaused?"Saving paused":latestOwner==null?"File unavailable":
            ConflictingLabel?"Changed elsewhere":HasDraft?"Unsaved label":"Display label";
        LabelState.Text=state+"   ·   v"+labelOwner.Version;
        LabelState.SetResourceReference(TextBlock.ForegroundProperty,
            notesPaused || latestOwner==null || ConflictingLabel?"Warn":"Ice");
        ApplyLabel.Content=ConflictingLabel?"Review…":"Apply";
        ApplyLabel.IsEnabled=!notesPaused && latestOwner!=null && HasDraft;
        LabelTarget.IsEnabled=latestOwner!=null;
        ApplyLabel.ToolTip=ConflictingLabel?"Compare the two labels before replacing the saved one.":
            latestOwner==null?"Refresh Files to find the original. You can still copy your text.":
            "Save this label   ·   Enter";
    }

    async void LocateLabel(object sender,RoutedEventArgs e)
    {
        if (latestOwner is not { } target) return;
        updating=true;
        ClearFilters();
        updating=false;
        Filter(target.FullPath);
        await FilterWork;
        if(!lifetime.IsCancellationRequested && Editing)LabelText.Focus();
    }

    enum Decision { Replace, Cancel, Close, Send }
    Decision deciding;
    bool Deciding => LabelDecision.Visibility==Visibility.Visible;
    Button? sendAfterDiscard;

    void AskAboutLabel(Decision action,Button? send=null)
    {
        if (labelOwner==null || Deciding) return;
        deciding=action;
        sendAfterDiscard=send;
        bool replace=action==Decision.Replace;
        DecisionFile.Text=labelOwner.Name+"   ·   v"+labelOwner.Version;
        DecisionTitle.Text=replace?"Which label should Files keep?":"Discard your label edit?";
        DecisionHint.Text=replace?"Another window saved a different label. Only the display name will change.":
            "Your edit has not been saved. The file and its saved label will stay unchanged.";
        SavedBox.Visibility=KeepSaved.Visibility=Show(replace);
        SavedValue.Text=latestOwner?.Label is {Length:>0} saved?saved:"(No label)";
        ProposedValue.Text=LabelText.Text.Trim() is {Length:>0} text?text:"(Remove label)";
        ConfirmDecision.Content=action switch
        {
            Decision.Replace=>"Use my edit",
            Decision.Close=>"Discard and close",
            Decision.Send=>"Discard and continue",
            _=>"Discard edit"
        };
        ConfirmDecision.Style=(Style)FindResource("Primary");
        ConfirmDecision.SetResourceReference(Control.BackgroundProperty,replace?"Sky":"Warn");
        LibraryView.IsEnabled=false;
        LabelDecision.Visibility=Visibility.Visible;
        DismissDecision.Focus();
    }

    void DismissLabelDecision()
    {
        LabelDecision.Visibility=Visibility.Collapsed;
        LibraryView.IsEnabled=true;
        DecisionFile.Text=SavedValue.Text=ProposedValue.Text="";
        sendAfterDiscard=null;
    }

    void ResumeLabel(object? sender,RoutedEventArgs? e)
    {
        DismissLabelDecision();
        LabelText.Focus();
        Message("Saved label unchanged. Your edit is still open.");
    }

    void UseSaved(object sender,RoutedEventArgs e)
    {
        DismissLabelDecision();
        CancelLabel(null,null);
    }

    void ResolveLabel(object sender,RoutedEventArgs e)
    {
        if (!Deciding) return;
        var send=sendAfterDiscard;
        DismissLabelDecision();
        if (deciding==Decision.Replace)
        {
            // Update still checks the saved note under lock, including changes during review.
            if (latestOwner is { } item) UpdateNote(item,item.Favorite,LabelText.Text,true);
            return;
        }
        CancelLabel(null,null);
        if (deciding==Decision.Close) Close();
        else if (deciding==Decision.Send && send!=null) Send(send,new RoutedEventArgs());
    }

    void EndLabel()
    {
        labelOwner=latestOwner=null;
        LabelEditor.Visibility=Visibility.Collapsed;
        LabelText.Clear();
        LabelName.Text="";
        LabelName.ToolTip=null;
        AutomationProperties.SetName(LabelTarget,"");
    }

    void CancelLabel(object? sender,RoutedEventArgs? e)
    {
        if(SavingNote)return;
        EndLabel();
        Gallery.Focus();
        Message("Label unchanged.");
    }

    void SaveLabel(object? sender,RoutedEventArgs? e)
    {
        if (SavingNote || notesPaused || latestOwner is not { } item || !HasDraft) return;
        if (ConflictingLabel) AskAboutLabel(Decision.Replace);
        else UpdateNote(item,item.Favorite,LabelText.Text,true);
    }

    // Capture the edit on the UI thread. The worker sees only immutable data and
    // holds the catalog lock through publication. Never cancel a write on close.
    internal Func<LibraryFile,bool,string,LibraryFile> WriteNote { get; set; }
    internal Task NoteWrite { get; private set; }=Task.CompletedTask;
    internal bool SavingNote { get; private set; }
    bool closeAfterNote;

    void UpdateNote(LibraryFile item,bool favorite,string label,bool edit)
    {
        if (SavingNote || Filtering || Deciding || notesPaused || scanning || copy!=null) return;
        NoteWrite=SaveNoteAsync(item,favorite,label,edit);
    }

    void DeferClose(bool requested)
    {
        closeAfterNote=requested;
        DoneButton.Content=requested?"Stay open":"Done";
        DoneButton.ToolTip=requested?"Keep Files open after saving":"Return to the studio   ·   Esc";
        if(SavingNote)Message(requested?"Files will close after saving. Choose Stay open to continue here.":
            "Saving on this PC. Files will stay open.");
    }

    async Task SaveNoteAsync(LibraryFile item,bool favorite,string label,bool edit)
    {
        var write=WriteNote;
        var selected=Selected?.FullPath;
        SavingNote=true;
        Interactive(false);
        if(Editing && edit)LabelState.Text="Saving label";
        Message(edit?"Saving label on this PC…":"Saving favorite on this PC…");
        SaveIndicator.Visibility=Visibility.Visible;
        SaveActivity.IsIndeterminate=SystemParameters.ClientAreaAnimation && !SystemParameters.HighContrast;
        bool success=false;
        try
        {
            var updated=await Task.Run(()=>write(item,favorite,label));
            files=files.Select(f=>f==item?updated:f).ToArray();
            if (edit) EndLabel();
            else RecheckLabel();
            Filter(selected);
            await FilterWork;
            if(edit)Message(updated.Label.Length==0?"Label cleared.":"Label saved. The filename on disk is unchanged.");
            else Message(favorite?"Added to Native favorites.":item.JavaFavorite
                ?"Removed the Native star. The Java favorite is still visible.":"Removed from Native favorites.");
            success=true;
        }
        catch(Exception ex){Failure(ex);}
        finally
        {
            SavingNote=false;
            SaveActivity.IsIndeterminate=false;
            SaveIndicator.Visibility=Visibility.Collapsed;
            Interactive(true);
            if(Editing)RefreshLabel();
        }

        bool close=closeAfterNote && success;
        DeferClose(false);
        if(close)Close(); // Existing unsaved-label review still applies after a star change.
        else if(Editing)LabelText.Focus();
        else Gallery.Focus();
    }
}
