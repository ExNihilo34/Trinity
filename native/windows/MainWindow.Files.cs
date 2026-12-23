using System.IO;
using System.Windows;
using System.Windows.Automation;
using System.Windows.Controls;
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
    internal bool UseLibraryFile(MediaLibrary catalog,LibraryFile file,int target,BitmapSource? preview,Window? dialog=null,
        (int Width,int Height)? sourceSize=null){
        if(busy || closing || target is <1 or >3 || file.Video!=(target==3))return false;
        catalog.Validate(file);
        if(file.Size>(file.Video?1024L:128L)*1024*1024)
            throw new TrinityException(file.Video?"Choose a video up to 1 GiB for restyling.":"Choose an image up to 128 MiB for this workflow.");
        if (preview == null)
            throw new TrinityException("Can’t open this preview. Check the file and local media tools, or select another source.");
        StoreDraft();
        var draft=drafts[target].Fork();
        bool replacing=draft.Origin!=null || (draft.File.Length>0 && !String.Equals(draft.File,file.FullPath,StringComparison.OrdinalIgnoreCase));
        if(replacing){
            if(offscreen || MessageBox.Show(dialog??this,
                "Replace the source in "+modes[target]+"? Your prompt, settings and original file will stay in place.",
                "Change source – Trinity",MessageBoxButton.YesNo,MessageBoxImage.Question,MessageBoxResult.No)!=MessageBoxResult.Yes)return false;
        }
        draft.File=file.FullPath;
        draft.LibrarySource=file;
        draft.SourceStamp=null;
        draft.SourceSize=sourceSize;
        draft.SourcePreview=preview;
        draft.Origin=null;
        draft.Restricted=true;
        if (replacing) drafts.Replace(target,draft);
        else drafts.Update(target,draft);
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

    internal static string Ratio(int width,int height){
        int a=width,b=height;
        while(b>0)(a,b)=(b,a%b);
        if(width/a<=64 && height/a<=64)return $"{width/a}:{height/a}";
        return width>=height?$"≈ {width/(double)height:0.00}:1":$"≈ 1:{height/(double)width:0.00}";
    }
    void ShowSourceShape(){
        AspectBadge.Visibility=Visibility.Collapsed;
        if(Current.SourceSize is not {Width:>0,Height:>0} pixels)return;
        double scale=Math.Min(18d/pixels.Width,14d/pixels.Height);
        AspectOutline.Width=Math.Max(3,Math.Round(scale*pixels.Width));
        AspectOutline.Height=Math.Max(3,Math.Round(scale*pixels.Height));
        AspectText.Text=Ratio(pixels.Width,pixels.Height);
        AspectBadge.ToolTip=$"Source proportions   ·   {pixels.Width} × {pixels.Height} pixels";
        AspectBadge.Visibility=Visibility.Visible;
    }
    void ShowDraftSource(){
        ShowSourceShape();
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
        e.Effects=!busy && !closing && (e.AllowedEffects & DragDropEffects.Copy)!=0 &&
            e.Data.GetDataPresent(DataFormats.FileDrop,false)?DragDropEffects.Copy:DragDropEffects.None;
        DragHint(e.Effects==DragDropEffects.Copy);
    }
    internal void DragHint(bool show)=>DropTarget.Visibility=DropCue.Visibility=Visible(show);
    void SourceDragEnd(object sender,DragEventArgs e)=>DragHint(false);
    async void SourceDrop(object sender,DragEventArgs e){
        e.Handled=true;
        SourceDragEnd(sender,e);
        if(busy || closing || offscreen || (e.AllowedEffects & DragDropEffects.Copy)==0){
            e.Effects=DragDropEffects.None;
            return;
        }
        e.Effects=DragDropEffects.Copy;
        try{
            if(e.Data.GetData(DataFormats.FileDrop,false) is not string[] {Length:1} items)
                throw new TrinityException("Drop one local picture or video at a time.");
            await OpenSource(items[0],SourceWorkflow(items[0],mode));
        }catch(Exception ex){Message(Error(ex),true);}
    }
    internal static MediaStamp Stamp(string path){
        if(!Path.IsPathFullyQualified(path) || path[1]!=':' || path.AsSpan(2).Contains(':') ||
           new DriveInfo(Path.GetPathRoot(path)!).DriveType==DriveType.Network)
            throw new TrinityException("Choose a local file saved on this PC.");
        var info=new FileInfo(path);
        if(!info.Exists || info.Attributes.HasFlag(FileAttributes.ReparsePoint) || Protocol.Sensitive(info.Name))
            throw new TrinityException("Choose an ordinary local file without private information in the name.");
        using var held=NativeRender.LockSource(path);
        return MediaStamp.Read(held);
    }
    bool readingSource;

    void FormatSourceCard(Draft d)
    {
        bool selected = d.Origin != null || d.File.Length > 0;
        ClearSource.Visibility = Visible(selected);
        UploadArrow.Visibility = Visible(d.SourcePreview == null);
        SourceThumb.Background = d.SourcePreview == null ? ColorOf("Selected")
            : new ImageBrush(d.SourcePreview) { Stretch = Stretch.UniformToFill };
        long bytes = d.LibrarySource?.Size ?? d.SourceStamp?.Length ?? 0;
        string size = bytes >= 1048576 ? $"{bytes / 1048576d:0.#} MiB" : $"{Math.Max(1, (bytes+1023)/1024):N0} KiB";
        string format=Path.GetExtension(d.File).TrimStart('.').ToUpperInvariant();
        SourceDetail.Text = !selected ? "Browse or drop here   ·   Ctrl+O"
            : d.Origin != null ? $"{d.Origin.Width} × {d.Origin.Height}   ·   From recent jobs"
            : d.SourceSize is {} pixels ? $"{format}  ·  {pixels.Width} × {pixels.Height}  ·  {size}"
            : $"{format}   ·   {size}   ·   Replace";
        SourceDetail.ToolTip = PickSource.ToolTip = !selected ? "Choose a file or drop it here   ·   Ctrl+O" :
            $"{PickedFile.Text}\n{SourceDetail.Text}\nClick to replace   ·   Ctrl+O";
        AutomationProperties.SetName(PickSource, (selected ? "Replace " : "") + PickedFile.Text);
    }

    internal async Task OpenSource(string path,int target)
    {
        if (busy || closing) return;
        bool accepted = false;
        bool resumeCheck = false;
        Draft? draft = null;
        try
        {
            if (target is < 1 or > 3 || SourceWorkflow(path,target)!=target)
                throw new TrinityException("Choose a PNG, JPEG or WebP image, or an MP4 or WebM video.");
            bool native = drafts[target].Renderer == 3;
            string ext = Path.GetExtension(path).ToLowerInvariant();
            bool serviceFormat = ext is ".webp" or ".webm";
            if (serviceFormat && native)
                throw new TrinityException("Choose PNG, JPEG or MP4 for Native. For WebP or WebM, select a compatible 2.81 renderer first.");
            var stamp = Stamp(path);
            if (stamp.Length<1 || stamp.Length>(target==3 ? 1024L : 128L)*1024*1024)
                throw new TrinityException(target==3 ? "Choose a nonempty video up to 1 GiB." : "Choose a nonempty image up to 128 MiB.");

            StoreDraft();
            resumeCheck = checking;
            readingSource = true;
            Busy(true,true);
            PhaseText(target==3 ? "Checking video…" : "Checking picture…", "Your current draft is still in place.");
            var token = operation!.Token;
            using var held = NativeRender.LockSource(path);
            var current = drafts[target];
            var tools = new MediaTools(MediaTools.Installed);
            if ((target==3 || serviceFormat) && !tools.HasVideoTools)
                throw new TrinityException("Install Trinity’s local media tools to check this file. Your draft is unchanged.");
            bool servicePreview=serviceFormat || (!native && target==3);
            var details=servicePreview?null:await LibraryPreview.WithDetails(path,1600,token);
            var picture=servicePreview
                ? await Task.Run(async ()=>Decode(await ServicePreview.ReadAsync(tools,path,token)),token)
                : details?.Image;
            token.ThrowIfCancellationRequested();
            if (picture == null)
                throw new TrinityException(target==3
                    ? "Can’t read this video. Try an H.264 or HEVC SDR MP4. Your current draft is unchanged."
                    : "Can’t open this picture. Try exporting it as PNG or JPEG. Your current draft is unchanged.");
            if (Stamp(path)!=stamp)
                throw new TrinityException("The source changed while opening. Select it again to check the new file.");
            bool replacing = current.Origin != null || current.File.Length != 0 &&
                !string.Equals(current.File,path,StringComparison.OrdinalIgnoreCase);
            if (replacing && !Confirm("Replace this source?",
                "Change the source in "+modes[target]+"? Your prompt, settings and original file will stay in place.")) return;
            token.ThrowIfCancellationRequested();
            draft = current.Fork();
            draft.File = path;
            draft.SourceStamp = stamp;
            draft.SourceSize = details==null?null:(details.Width,details.Height);
            draft.LibrarySource = null;
            draft.Origin = null;
            draft.Restricted = true;
            draft.SourcePreview = picture;
            if (replacing) drafts.Replace(target,draft);
            else drafts.Update(target,draft);
            LoadDraft(target);
            ReturnToDraft();
            accepted = true;
        }
        catch (OperationCanceledException) { Message("Source check cancelled. Your draft is unchanged."); }
        catch (Exception ex) { Message(Error(ex),true); }
        finally
        {
            if (readingSource)
            {
                readingSource=false;
                Busy(false);
                if (!accepted && resumeCheck && !exitAfterWork && !closing)
                {
                    var status = (Status.Text, Status.Foreground);
                    int expected = epoch+1;
                    await CheckEngine(false);
                    if (!closing && epoch==expected && !busy)
                    {
                        Status.ToolTip=Status.Text=status.Text;
                        Status.Foreground=status.Foreground;
                    }
                }
            }
        }
        if (!accepted || exitAfterWork || closing || !ReferenceEquals(draft,Current)) return;
        FocusSourceEditor();
        await CheckEngine(false);
        if (!closing && !busy && Current==draft && displayed==null && !proof && connected)
            Message("Source checked. Review your settings before generating.");
    }

    readonly ComparisonControls splitControls;

    void CompareWith(BitmapSource? source,string before="Original",string after="Edit"){
        BeforeLabel.Text=before;
        AfterLabel.Text=after;
        splitControls.Describe(before,after);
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
        var dpi=VisualTreeHelper.GetDpi(CanvasHost);
        double Snap(double value,double scale)=>CanvasHost.UseLayoutRounding?Math.Round(value*scale)/scale:value;
        Rect FitImage(ImageSource picture){
            double scale=Math.Min(w/picture.Width,h/picture.Height);
            // Round size, then centering offset, in device pixels just as WPF arranges the images.
            double width=Snap(picture.Width*scale,dpi.DpiScaleX),height=Snap(picture.Height*scale,dpi.DpiScaleY);
            return new Rect(Snap(inset.Left+(w-width)/2,dpi.DpiScaleX),Snap(inset.Top+(h-height)/2,dpi.DpiScaleY),width,height);
        }
        return Rect.Union(FitImage(Output.Source),FitImage(Original.Source));
    }
    internal double SplitPercent(double x){
        var bounds=ComparisonBounds();
        return bounds.Width>0?Math.Clamp((x-bounds.Left)/bounds.Width*100,0,100):0;
    }
    void BeginSplit(object sender,MouseButtonEventArgs e){
        if(busy || !ComparisonBounds().Contains(e.GetPosition(CanvasHost)))return;
        Comparison.Focus();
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
        SplitOverlay.Visibility=SplitLine.Visibility=Visible(show && Comparison.Value<100);
        if(!show){
            ReferenceFrame.Clip=null;
            return;
        }
        double bottom=CanvasHost.ActualHeight-bounds.Bottom;
        ReferenceFrame.Margin=new Thickness(bounds.Left,bounds.Top,CanvasHost.ActualWidth-bounds.Right,bottom);
        double split=bounds.Width*Comparison.Value/100;
        ReferenceFrame.Clip=new RectangleGeometry(new Rect(0,0,split,bounds.Height));
        double x=bounds.Left+split;
        SplitLine.Margin=new Thickness(x-1,bounds.Top,0,bottom);
        if (Comparison.Value>=100) return;
        Canvas.SetLeft(Grip,Math.Clamp(x-15,0,Math.Max(0,CanvasHost.ActualWidth-30)));
        Canvas.SetTop(Grip,(CanvasHost.ActualHeight-30)/2);
        Grip.Visibility=Visible(bounds.Height>=50);
        // Portrait previews can use the gutters. Never let a label cross the divider.
        double left=Math.Max(8,Math.Min(bounds.Left+10,x-96));
        double right=Math.Max(8,Math.Min(CanvasHost.ActualWidth-bounds.Right+10,CanvasHost.ActualWidth-x-84));
        Canvas.SetLeft(BeforeBadge,left);
        Canvas.SetRight(AfterBadge,right);
        Canvas.SetTop(BeforeBadge,bounds.Top+9);
        Canvas.SetTop(AfterBadge,bounds.Top+9);
        BeforeBadge.Visibility=Visible(x-left>=86 && bounds.Height>85);
        AfterBadge.Visibility=Visible(CanvasHost.ActualWidth-right-x>=74 && bounds.Height>85);
    }
}
