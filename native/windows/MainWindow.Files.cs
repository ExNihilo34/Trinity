using System.IO;
using System.Windows;
using System.Windows.Media.Imaging;
using System.Windows.Input;
using System.Windows.Media;
using TrinityNative.Core;

namespace TrinityNative;

public partial class MainWindow
{
    readonly MediaLibrary library=new();

    void OpenFiles(object? sender,RoutedEventArgs? e){
        if(busy || closing || offscreen)return;
        try{
            bool source=ReferenceEquals(sender,SourceFiles);
            BrowseFiles(source?Current.LibrarySource?.FullPath:null,source?mode:0);
        }catch(Exception ex){Message(Error(ex),true);}
    }

    void BrowseFiles(string? select,int target=0){
        var manager=new FilesWindow(client,library,select,target){Owner=this};
        if(manager.ShowDialog()==true)FocusLibraryDraft();
    }

    // The Files window stays open if replacing an existing source is declined.
    internal bool UseLibraryFile(MediaLibrary catalog,LibraryFile file,int target,BitmapSource? preview,Window? dialog=null){
        if(busy || closing || target is <1 or >3 || file.Video!=(target==3))return false;
        catalog.Validate(file);
        if(file.Size>(file.Video?1024L:128L)*1024*1024)
            throw new TrinityException(file.Video?"Choose a video up to 1 GiB for restyling.":"Choose an image up to 128 MiB for this workflow.");
        StoreDraft();
        var draft=drafts[target];
        if(draft.Origin!=null || (draft.File.Length>0 && !String.Equals(draft.File,file.FullPath,StringComparison.OrdinalIgnoreCase))){
            if(offscreen || MessageBox.Show(dialog??this,
                "Replace the source in "+modes[target]+"? Your prompt, settings and original file will stay in place.",
                "Change source – Trinity",MessageBoxButton.YesNo,MessageBoxImage.Question,MessageBoxResult.No)!=MessageBoxResult.Yes)return false;
        }
        draft.File=file.FullPath;
        draft.LibrarySource=file;
        draft.SourceStamp=null;
        draft.SourcePreview=preview;
        draft.Origin=null;
        draft.Restricted=true;
        LoadDraft(target);
        ClearView();
        SetJobs(jobs);
        return true;
    }

    internal FrameworkElement SourceEditor=>Direct && mode>=2?Treatment:Prompt;
    void FocusSourceEditor(){
        var editor=SourceEditor;
        if(editor==Prompt)Prompt.CaretIndex=Prompt.Text.Length;
        editor.Focus();
    }
    async void FocusLibraryDraft(){
        var draft=Current;
        FocusSourceEditor();
        await CheckEngine(false);
        if(!closing && !busy && Current==draft && Current.LibrarySource!=null)
            Message(Direct?"Review your source and native settings before generating.":connected?"Source ready. Review the prompt and settings before you generate.":"Source ready. Start Trinity 2.81 to render.");
    }

    void ShowDraftSource(){
        var file=Current.LibrarySource;
        bool selected=Current.File.Length>0 || Current.Origin!=null;
        CanvasInvitation(selected);
        Heading.Text=!selected?"Canvas":mode==3?"Source video":"Source image";
        Output.Source=Current.SourcePreview;
        Empty.Visibility=Visible(!selected || Current.SourcePreview==null);
        Summary.Text=selected?file?.Title??PickedFile.Text:"Trinity Studio";
        Summary.ToolTip=Summary.Text;
        Caption.Text=!selected?"Results are saved on this PC. Find them in Files.":
            (Current.SourcePreview==null?"Preview unavailable. ":mode==3?"First frame. ":"")+"Generating creates a new file and keeps this source.";
        Caption.ToolTip=Current.File.Length>0?Current.File:null;
    }

    internal static int SourceWorkflow(string path,int active)=>Path.GetExtension(path).ToLowerInvariant() switch{
        ".png" or ".jpg" or ".jpeg" or ".webp"=>active==2?2:1,
        ".mp4" or ".webm"=>3,
        _=>-1
    };
    void SourceDrag(object sender,DragEventArgs e){
        e.Handled=true;
        e.Effects=!busy && e.Data.GetDataPresent(DataFormats.FileDrop,false)?DragDropEffects.Copy:DragDropEffects.None;
    }
    async void SourceDrop(object sender,DragEventArgs e){
        e.Handled=true;
        if(busy || closing || offscreen)return;
        try{
            if(e.Data.GetData(DataFormats.FileDrop,false) is not string[] {Length:1} items)
                throw new TrinityException("Drop one local picture or video at a time.");
            await OpenSource(items[0],SourceWorkflow(items[0],mode));
        }catch(Exception ex){Message(Error(ex),true);}
    }
    internal static (long Length,DateTime Modified) Stamp(string path){
        if(!Path.IsPathFullyQualified(path) || path[1]!=':' || path.AsSpan(2).Contains(':') ||
           new DriveInfo(Path.GetPathRoot(path)!).DriveType==DriveType.Network)
            throw new TrinityException("Choose a local file saved on this PC.");
        var info=new FileInfo(path);
        if(!info.Exists || info.Attributes.HasFlag(FileAttributes.ReparsePoint) || Protocol.Sensitive(info.Name))
            throw new TrinityException("Choose an ordinary local file without private information in the name.");
        return (info.Length,info.LastWriteTimeUtc);
    }
    internal async Task OpenSource(string path,int target){
        if(busy || closing)return;
        try{
            if(target is <1 or >3 || SourceWorkflow(path,target)!=target)
                throw new TrinityException("Choose a PNG, JPEG or WebP image, or an MP4 or WebM video.");
            var stamp=Stamp(path);
            if(stamp.Length<1 || stamp.Length>(target==3?1024L:128L)*1024*1024)
                throw new TrinityException(target==3?"Choose a video up to 1 GiB.":"Choose an image up to 128 MiB.");
            var d=drafts[target];
            if((d.Origin!=null || d.File.Length!=0 && !string.Equals(d.File,path,StringComparison.OrdinalIgnoreCase)) &&
                !Confirm("Replace this source?","Change the source in "+modes[target]+"? Your prompt, settings and original file will stay in place."))return;
            StoreDraft();
            d.File=path;d.SourceStamp=stamp;d.LibrarySource=null;d.Origin=null;d.Restricted=true;d.SourcePreview=null;
            LoadDraft(target);ClearView();SetJobs(jobs);
            // Set focus before decoding. A slow preview must not steal it back from another field.
            FocusSourceEditor();
            var health=CheckEngine(false);
            var picture=await LibraryPreview.LoadAsync(path,1600,lifetime.Token);
            if(closing || d.File!=path || d.SourceStamp!=stamp)return;
            d.SourcePreview=picture;
            if(Current==d && displayed==null)ShowDraftSource();
            await health;
            if(!closing && !busy && Current==d && d.File==path && displayed==null){
                Message(Direct?"Review your source and native settings before generating.":connected?"Source selected. Review your prompt before generating.":"Source selected. Start Trinity 2.81 to render.");
            }
        }catch(Exception ex){if(!closing)Message(Error(ex),true);}
    }

    void CompareWith(BitmapSource? source){
        BeforeLabel.Text="Original";AfterLabel.Text="Edit";
        if(CanvasHost.IsMouseCaptured)CanvasHost.ReleaseMouseCapture();
        CanvasHost.SizeChanged-=ComparisonResized;
        if(source!=null){
            CanvasHost.SizeChanged+=ComparisonResized;
            // Let a drag begin over either picture, including where only the original is visible.
            CanvasHost.Background??=Brushes.Transparent;
            Original.Margin=new Thickness(0);
        }
        CanvasHost.Cursor=source==null?null:Cursors.SizeWE;
        Original.Source=source;
        CompareBar.Visibility=Visible(source!=null);
        Comparison.Value=0;
        UpdateComparison();
    }

    // Both images use Stretch.Uniform. Fit them independently, then compare over their
    // common bounding box. This skips empty gutters without stretching a mismatched source.
    Rect ComparisonBounds(){
        var inset=Output.Margin;
        double w=CanvasHost.ActualWidth-inset.Left-inset.Right;
        double h=CanvasHost.ActualHeight-inset.Top-inset.Bottom;
        if(w<=0 || h<=0 || Original.Source==null || Output.Source==null)return Rect.Empty;
        Rect FitImage(ImageSource picture){
            double scale=Math.Min(w/picture.Width,h/picture.Height);
            double width=picture.Width*scale,height=picture.Height*scale;
            return new Rect(inset.Left+(w-width)/2,inset.Top+(h-height)/2,width,height);
        }
        return Rect.Union(FitImage(Output.Source),FitImage(Original.Source));
    }
    internal double SplitPercent(double x){
        var bounds=ComparisonBounds();
        return bounds.Width>0?Math.Clamp((x-bounds.Left)/bounds.Width*100,0,100):0;
    }
    void BeginSplit(object sender,MouseButtonEventArgs e){
        if(busy || !ComparisonBounds().Contains(e.GetPosition(CanvasHost)))return;
        if(CanvasHost.CaptureMouse())MoveSplit(sender,e);
    }
    void MoveSplit(object sender,MouseEventArgs e){
        if(!CanvasHost.IsMouseCaptured)return;
        if(busy || e.LeftButton!=MouseButtonState.Pressed || Original.Source==null){CanvasHost.ReleaseMouseCapture();return;}
        Comparison.Value=SplitPercent(e.GetPosition(CanvasHost).X);
    }
    void EndSplit(object sender,MouseButtonEventArgs e){
        if(CanvasHost.IsMouseCaptured)CanvasHost.ReleaseMouseCapture();
    }
    void ComparisonMoved(object sender,RoutedPropertyChangedEventArgs<double> e)=>UpdateComparison();
    void ComparisonResized(object sender,SizeChangedEventArgs e)=>UpdateComparison();
    void UpdateComparison(){
        if(Original==null || Comparison==null || SplitLine==null)return;
        var bounds=ComparisonBounds();
        bool show=!bounds.IsEmpty && Comparison.Value>0;
        ReferenceFrame.Visibility=Visible(show);
        SplitLine.Visibility=Visible(show && Comparison.Value<100);
        if(!show){
            ReferenceFrame.Clip=null;
            return;
        }
        double bottom=CanvasHost.ActualHeight-bounds.Bottom;
        ReferenceFrame.Margin=new Thickness(bounds.Left,bounds.Top,CanvasHost.ActualWidth-bounds.Right,bottom);
        double split=ReferenceFrame.ActualWidth*Comparison.Value/100;
        ReferenceFrame.Clip=new RectangleGeometry(new Rect(0,0,split,ReferenceFrame.ActualHeight));
        SplitLine.Margin=new Thickness(bounds.Left+split,bounds.Top,0,bottom);
    }
}
