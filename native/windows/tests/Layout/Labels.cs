using System.ComponentModel;
using System.IO;
using System.Windows;
using TrinityNative;
using TrinityNative.Core;

internal static partial class Layout
{
    static void CheckPendingLabel(TrinityClient client,MediaLibrary library,string target,string other,string? output)
    {
        var w=new FilesWindow(client,library);
        LibraryFile Read(string path)=>library.Scan().Single(x=>x.FullPath==path);
        void Refresh(string path)=>w.DisplayScan(library.ScanWithStatus(),path,true);
        void Pending(string draft,string reason)
        {
            Check(w.LabelEditor.Visibility==Visibility.Visible && w.LabelName.ToolTip.ToString()==target &&
                w.LabelText.Text==draft && w.LabelLength.Text.StartsWith(draft.Length+" /"),
                "kept the pending label after "+reason);
        }
        Check(Path.GetFileName(target)==Path.GetFileName(other),"two releases share a filename");
        Refresh(target);
        ClickNote(w,w.Star);
        w.Favorites.IsChecked=true;
        Click(w.LabelButton);
        string title="Evening lights";
        w.LabelText.Text=title;
        Click(w.LabelButton);
        Pending(title,"opening Label again");
        ClickNote(w,w.Star);
        Check(w.Selected?.FullPath!=target && !Read(target).Favorite,"favorite filter hides the target");
        Pending(title,"removing a favorite");
        w.Query.Text="No such picture";
        Pending(title,"an empty search");
        DrawFiles(w,"label-hidden",output);
        Click(w.LabelTarget);
        Check(w.Selected?.FullPath==target && w.Query.Text=="" && w.Favorites.IsChecked==false,
            "find the exact file and clear filters");
        Refresh(other);
        Click(w.LabelButton);
        Pending(title,"selecting another file with the same name");
        Check(w.Selected?.FullPath==other,"keep the new gallery selection");
        Pump(w.LoadSelectedPreview);
        var closing=new CancelEventArgs();
        w.ClosingFiles(w,closing);
        Check(closing.Cancel && Read(target).Label=="","reject accidental close without auto-saving");
        Check(w.LabelDecision.Visibility==Visibility.Visible && w.SavedBox.Visibility==Visibility.Collapsed &&
            !w.LibraryView.IsEnabled && w.ProposedValue.Text==title,"explicit close confirmation");
        DrawFiles(w,"label-close",output);
        Click(w.DismissDecision);
        Check(w.LibraryView.IsEnabled && w.LabelDecision.Visibility==Visibility.Collapsed,"return to label");
        ClickNote(w,w.ApplyLabel);
        Check(Read(target).Label==title && Read(other).Label=="" && w.Selected?.FullPath==other &&
            w.LabelEditor.Visibility==Visibility.Collapsed,"apply to the original only");

        Refresh(target);
        Click(w.LabelButton);
        w.LabelText.Text="Window one";
        library.Update(Read(target),true,"Window two");
        ClickNote(w,w.ApplyLabel);
        Pending("Window one","refusing a stale write");
        Check(Read(target).Label=="Window two" && w.Notice.Text.Contains("Refresh"),"stale writes request refresh");
        Refresh(target);
        Check(w.ApplyLabel.Content.ToString()=="Review…" && w.ApplyLabel.IsEnabled,"changed label requires review");
        ClickNote(w,w.ApplyLabel);
        Check(w.LabelDecision.Visibility==Visibility.Visible && w.SavedValue.Text=="Window two" &&
            w.ProposedValue.Text=="Window one" && w.KeepSaved.Visibility==Visibility.Visible,"review both exact names");
        Pump(w.LoadSelectedPreview);
        DrawFiles(w,"label-review",output);
        Click(w.DismissDecision);
        Check(Read(target) is {Label:"Window two",Favorite:true},"declining review protects the other window");
        Pending("Window one","declining to overwrite");
        Pump(w.LoadSelectedPreview);
        ((FilesWindow.Tile)w.Gallery.SelectedItem).Thumbnail=(System.Windows.Media.Imaging.BitmapSource)w.Picture.Source!;
        DrawFiles(w,"label-conflict",output);

        w.DisplayScan(library.ScanWithStatus() with {SkippedNativeCatalog=true},target,true);
        Check(!w.ApplyLabel.IsEnabled && w.LabelText.IsEnabled,"a warning leaves text available for copying");
        Pending("Window one","losing catalog access");
        string held=target+".held";
        File.Move(target,held);
        try
        {
            File.Copy(held,target);
            File.SetLastWriteTimeUtc(target,File.GetLastWriteTimeUtc(held));
            Refresh(target);
            Check(!w.ApplyLabel.IsEnabled && !w.LabelTarget.IsEnabled && Read(target).Label=="",
                "an equally sized replacement never receives the old file's label");
            Pending("Window one","replacement of the target");
        }
        finally
        {
            File.Delete(target);
            File.Move(held,target);
        }
        Refresh(target);
        Pending("Window one","restoring the original");
        ClickNote(w,w.ApplyLabel);
        Click(w.KeepSaved);
        Check(w.LabelText.Text=="" && w.LabelEditor.Visibility==Visibility.Collapsed && Read(target).Label=="Window two",
            "cancel forgets only this window's draft");
        Click(w.LabelButton);
        w.LabelText.Text="Keep my title";
        library.Update(Read(target),true,"New from another window");
        Refresh(target);
        ClickNote(w,w.ApplyLabel);
        library.Update(Read(target),true,"Changed during review");
        ClickNote(w,w.ConfirmDecision);
        Pending("Keep my title","another change during review");
        Check(Read(target).Label=="Changed during review","apply cannot bypass the stale note check");
        Refresh(target);
        ClickNote(w,w.ApplyLabel);
        ClickNote(w,w.ConfirmDecision);
        Check(Read(target).Label=="Keep my title" && w.LabelEditor.Visibility==Visibility.Collapsed,
            "explicit choice applies the edited label");
        Click(w.LabelButton);
        w.LabelText.Text="";
        ClickNote(w,w.ApplyLabel);
        Check(Read(target) is {Label:"",Favorite:true},"clearing a label keeps the saved star");
        closing=new CancelEventArgs();
        w.ClosingFiles(w,closing);
        Check(!closing.Cancel,"allow closing after applying");
        Console.WriteLine("Passed pinned label, hidden favorites, conflicts, replacement and close protection.");
    }
}
