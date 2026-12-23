using System.ComponentModel;
using System.IO;
using System.Windows;
using System.Windows.Automation;
using System.Windows.Controls;
using System.Windows.Input;
using System.Windows.Media;
using System.Windows.Media.Imaging;
using Microsoft.Win32;
using TrinityNative.Core;

namespace TrinityNative;

/// <summary>Local, non-destructive enlargement. Only a selected session result uses the loopback engine.</summary>
public partial class UpscaleWindow : Window
{
    readonly TrinityClient client;
    readonly Job? initial;
    readonly string? initialFile;
    readonly HashSet<string> owned=new(StringComparer.OrdinalIgnoreCase);
    string? scratch, input, result;
    string title="",aiHint="Checking local availability…";
    long sourceLength, sourceTime;
    MediaInfo? info;
    int scale=2,resultScale;
    bool neural,resultNeural,available,saved,inFiles,leave;
    CancellationTokenSource? active;
    double zoom=1,panX,panY,drawLeft,drawRight;
    bool dragging,panning;
    Point dragStart;
    string Ext=>info?.Video==true?".mp4":".png";
    bool Busy=>active!=null;
    internal string? LibraryCopy {get;private set;}

    internal UpscaleWindow(TrinityClient client, Job? job=null, string? file=null)
    {
        this.client=client;initial=job;initialFile=file;
        InitializeComponent();
        new ComparisonControls(Split,ShowAfter,ShowBefore).Describe("Original","Result");
        App.PlaceCheckWindow(this);
        Width=Math.Min(Width,SystemParameters.WorkArea.Width*.95);
        Height=Math.Min(Height,SystemParameters.WorkArea.Height*.93);
        UpdateChoices();
    }

    static Visibility ShowIf(bool show)=>show?Visibility.Visible:Visibility.Collapsed;
    Brush BrushFor(string name)=>(Brush)FindResource(name);
    static string Algorithm(bool ai)=>ai?"Real-ESRGAN":"Lanczos";
    static string Describe(Exception ex)=>ex switch {
        TrinityException t=>t.Message,
        OperationCanceledException=>"Cancelled. Your original stays unchanged.",
        UnauthorizedAccessException=>"Access denied. Choose a local file or a folder you can write to.",
        IOException=>"Check the file, available storage and permissions. Save using a new name.",
        _=>"Could not complete this action. Check the local tools and try another file."
    };
    void Message(string text,bool warning=false){
        Notice.Text=text;
        Notice.ToolTip=text;
        Notice.Foreground=BrushFor(warning?"Warn":"Soft");
    }
    void Select(Button b,bool chosen){
        b.Background=BrushFor(chosen?"Selected":"Surface");
        b.BorderBrush=BrushFor(chosen?"Ice":"Edge");
        b.Foreground=BrushFor(chosen?"Ice":"Fg");
        AutomationProperties.SetItemStatus(b,chosen?"Selected":"");
    }
    void UpdateChoices(){
        if(!available || info!=null && Upscaler.MaxScale(info,true)<2)neural=false;
        int limit=info==null?4:Upscaler.MaxScale(info,neural);
        if(limit<4)scale=2;
        DoubleSize.IsEnabled=limit>=2;FourSize.IsEnabled=limit>=4;
        Select(DoubleSize,scale==2 && limit>=2);Select(FourSize,scale==4);
        Neural.IsEnabled=available && (info==null || !info.Video && !info.Alpha && Upscaler.MaxScale(info,true)>=2);
        Select(Classic,!neural);Select(Neural,neural);
        Availability.Text=info switch{
            {Video:true}=>"Videos use Lanczos. Preview compares the first frame.",
            {Alpha:true}=>"Use Lanczos to keep the transparency of this PNG.",
            _ when !available=>aiHint,
            _ when !Neural.IsEnabled=>"This picture exceeds the AI size limit.",
            {Deep:true} when neural=>"AI produces 8-bit color. Use Lanczos to retain higher bit depth.",
            _ when neural && scale==2=>"Real-ESRGAN runs at 4× and resizes the result to 2×.",
            _=>"The Real-ESRGAN model is available on this PC."
        };
        LimitHint.Visibility=ShowIf(limit<4);
        LimitHint.Text=limit<2?"Even 2× exceeds the output limit. Choose a smaller file.":"4× is too large for this source. Use 2×.";
        if(info!=null){
            SourceSize.Text=$"Original   {info.Width} × {info.Height}";
            OutputSize.Text=limit<2?"Too large":$"{info.Width*scale} × {info.Height*scale}";
            FormatText.Text=info.Video?"MP4 video":info.Alpha?"PNG with transparency":"PNG picture";
        }
        Choose.IsEnabled=Browse.IsEnabled=Settings.IsEnabled=!Busy;
        SaveCopy.IsEnabled=!Busy && result!=null;
        SaveFiles.IsEnabled=SaveCopy.IsEnabled && !inFiles;
        SaveFiles.Content=inFiles?"In Files":"Save to Files";
        bool changed=scale!=resultScale || neural!=resultNeural;
        ProcessButton.Style=(Style)FindResource(changed?"Primary":typeof(Button));
        SaveFiles.Style=(Style)FindResource(!changed && !inFiles?"Primary":typeof(Button));
        ProcessButton.IsEnabled=!Busy && info!=null && limit>=2;
        ProcessButton.Content=Busy?"Working…":$"Upscale {scale}×";
        Dismiss.Content=Busy?"Cancel":"Close";
        Dismiss.IsEnabled=active?.IsCancellationRequested!=true;
        Meter.Visibility=ShowIf(Busy);
        Footnote.Text=result==null?"Local processing. Saving creates a new file.":
            $"Preview   ·   {resultScale}× {Algorithm(resultNeural)}\n{info!.Width*resultScale} × {info.Height*resultScale}   ·   {(saved?"Saved":"Temporary")}";
    }
    void Changed(){
        UpdateChoices();
        if(result!=null && (scale!=resultScale || neural!=resultNeural))
            Message($"Saving keeps the current {resultScale}× {Algorithm(resultNeural)} result. Choose Upscale to apply new settings.");
        else if(result!=null)Message(saved?"A copy has been saved.":"Compare the result, then save a new copy.");
        else if(info!=null)Message("Choose Upscale to create a temporary result on this PC.");
    }
    void PickScale(object sender,RoutedEventArgs e){
        if(Busy)return;
        scale=ReferenceEquals(sender,FourSize)?4:2;Changed();
    }
    void ChooseMethod(object sender,RoutedEventArgs e){
        if(Busy)return;
        neural=ReferenceEquals(sender,Neural);Changed();
    }
    internal void AvailabilityChanged(bool ready,string hint){
        available=ready;aiHint=string.IsNullOrWhiteSpace(hint)?"Real-ESRGAN isn’t installed. Lanczos works offline.":hint;
        UpdateChoices();
    }

    async void OnOpen(object sender,RoutedEventArgs e){
        if(((App)Application.Current).LayoutOnly)return;
        var check=Task.Run(()=>{
            try{return (Upscaler.AiAvailable,Upscaler.AiHint);}
            catch{return (false,"Could not verify the local AI model. Lanczos is still available.");}
        });
        if(initial!=null || initialFile!=null)await ReadSource(initialFile,initial);
        var status=await check;
        if(!leave)AvailabilityChanged(status.Item1,status.Item2);
    }
    bool MayDiscard(string reason)=>result==null || saved ||
        MessageBox.Show(this,reason+" The unsaved enlargement will be discarded. Your original stays unchanged.",
            "Discard unsaved result? – Trinity",MessageBoxButton.YesNo,MessageBoxImage.Question,MessageBoxResult.No)==MessageBoxResult.Yes;
    async void OpenFile(object? sender,RoutedEventArgs? e){
        if(Busy || leave)return;
        var dialog=new OpenFileDialog{
            Title="Choose a picture or video – Trinity",AddToRecent=false,DereferenceLinks=false,CheckFileExists=true,
            Filter="Pictures and videos|*.png;*.jpg;*.jpeg;*.mp4|PNG or JPEG|*.png;*.jpg;*.jpeg|MP4 video|*.mp4"
        };
        if(dialog.ShowDialog(this)!=true || !MayDiscard("Open a different file?"))return;
        await ReadSource(dialog.FileName,null);
    }
    string NewTemporary(string suffix){
        scratch??=Directory.CreateTempSubdirectory("trinity-upscale-").FullName;
        string path=Path.Combine(scratch,Guid.NewGuid().ToString("N")+suffix);
        owned.Add(path);return path;
    }
    void RemoveTemporary(string? path){
        if(path==null || scratch==null || !owned.Contains(path) ||
            !String.Equals(Path.GetDirectoryName(path),scratch,StringComparison.OrdinalIgnoreCase))return;
        try{File.Delete(path);owned.Remove(path);}catch(IOException){}catch(UnauthorizedAccessException){}
    }
    CancellationTokenSource Begin(string detail){
        active=new CancellationTokenSource();
        Meter.Value=0;Meter.IsIndeterminate=true;
        Message(detail);
        UpdateChoices();
        return active;
    }
    void Finish(){
        active?.Dispose();active=null;
        Meter.IsIndeterminate=false;
        UpdateChoices();
    }
    static async Task<BitmapSource?> Thumbnail(string source,CancellationToken token){
        try{
            var png=await Upscaler.PreviewAsync(source,token).ConfigureAwait(false);
            token.ThrowIfCancellationRequested();
            return MainWindow.Decode(png);
        }catch(Exception) when(!token.IsCancellationRequested){
            // A preview is optional. A supported file should still be exportable.
            return null;
        }
    }
    async Task ReadSource(string? file,Job? job){
        var current=Begin(job==null?"Reading local media…":"Copying the result from this session…");
        string? copy=null;
        try{
            if(job!=null){
                copy=NewTemporary(job.Video?".mp4":".png");
                await client.SaveAsync(job.Id,copy,current.Token);
                file=copy;
            }
            if(file==null)return;
            var metadata=await Upscaler.InspectAsync(file,current.Token);
            var stamp=new FileInfo(file);
            long length=stamp.Length,time=stamp.LastWriteTimeUtc.Ticks;
            var thumb=await Task.Run(()=>Thumbnail(file,current.Token),current.Token);
            current.Token.ThrowIfCancellationRequested();
            RemoveTemporary(input);RemoveTemporary(result);
            input=file;copy=null;sourceLength=length;sourceTime=time;
            title=job==null?Path.GetFileNameWithoutExtension(file):"Trinity-"+job.Seed;
            SetInput(metadata,thumb,job==null?Path.GetFileName(file):$"Recent {(job.Video?"video":"image")}   ·   Seed {job.Seed}");
            Message(thumb==null?"Preview unavailable. You can still try upscaling this file.":
                "Choose a scale and method, then select Upscale.",thumb==null);
        }catch(Exception ex){Message(Describe(ex),ex is not OperationCanceledException);}
        finally{RemoveTemporary(copy);Finish();}
    }
    internal void SetInput(MediaInfo metadata,BitmapSource? preview,string label){
        info=metadata;result=null;saved=inFiles=false;
        FileTitle.Text=label;FileTitle.ToolTip=label;
        Before.Source=preview;After.Source=null;
        Welcome.Visibility=ShowIf(preview==null);
        if(preview==null){
            WelcomeTitle.Text="Preview unavailable";
            WelcomeHint.Text="Your file is selected. Review its dimensions on the right.";
            Browse.Visibility=Visibility.Collapsed;
        }
        Compare.Visibility=AfterBadge.Visibility=Visibility.Collapsed;
        BeforeBadge.Visibility=ZoomPanel.Visibility=ShowIf(preview!=null);
        Split.Value=50;zoom=1;panX=panY=0;
        UpdateChoices();DrawPictures();
    }
    void Report(CancellationTokenSource owner,double fraction,string label){
        if(active!=owner || owner.IsCancellationRequested)return;
        bool known=double.IsFinite(fraction) && fraction>=0;
        Meter.IsIndeterminate=!known;
        if(known)Meter.Value=Math.Clamp(fraction,0,1);
        Message(known?$"{Meter.Value:P0}    ·    {label}":label);
    }
    async void Process(object? sender,RoutedEventArgs? e){
        if(input==null || info==null || Busy || !ProcessButton.IsEnabled || !MayDiscard("Compute another version?"))return;
        var current=Begin($"Preparing {scale}× {Algorithm(neural)}…");
        string? target=null;
        try{
            var stamp=new FileInfo(input);
            if(!stamp.Exists || stamp.Length!=sourceLength || stamp.LastWriteTimeUtc.Ticks!=sourceTime)
                throw new TrinityException("This source changed or moved. Open it again before upscaling.");
            target=NewTemporary(Ext);
            var progress=new Progress<(double Fraction,string Detail)>(value=>Report(current,value.Fraction,value.Detail));
            string source=input;
            await Task.Run(()=>Upscaler.RunAsync(source,target,scale,neural,progress,current.Token),current.Token);
            current.Token.ThrowIfCancellationRequested();
            Report(current,-1,"Preparing comparison…");
            var preview=await Task.Run(()=>Thumbnail(target,current.Token),current.Token);
            current.Token.ThrowIfCancellationRequested();
            RemoveTemporary(result);
            SetResult(target,preview);
            target=null;
        }catch(Exception ex){Message(Describe(ex),ex is not OperationCanceledException);}
        finally{RemoveTemporary(target);Finish();}
    }
    internal void SetResult(string file,BitmapSource? preview){
        result=file;resultScale=scale;resultNeural=neural;saved=inFiles=false;
        After.Source=preview;
        bool both=preview!=null && Before.Source!=null;
        Compare.Visibility=ShowIf(both);
        AfterBadge.Visibility=ShowIf(preview!=null);
        BeforeBadge.Visibility=ShowIf(Before.Source!=null);
        Welcome.Visibility=ShowIf(preview==null && Before.Source==null);
        ZoomPanel.Visibility=ShowIf(preview!=null || Before.Source!=null);
        AfterLabel.Text=$"{resultScale}×   ·   {Algorithm(neural)}";
        Split.Value=50;
        UpdateChoices();DrawPictures();
        string size=$"{info!.Width*resultScale} × {info.Height*resultScale}";
        Message(!both?$"Preview unavailable. You can still save the full {size} result.":
            $"Save the full {size} result to Files to use it in another workflow.",!both);
    }

    async void Save(object? sender,RoutedEventArgs? e){
        if(result==null || info==null || Busy || leave)return;
        bool toFiles=ReferenceEquals(sender,SaveFiles);
        if(toFiles && inFiles)return;
        string? destination=null;
        if(!toFiles){
            var dialog=new SaveFileDialog{
                Title="Save a new copy – Trinity",AddToRecent=false,AddExtension=true,DefaultExt=Ext,
                Filter=info.Video?"MP4 video|*.mp4":"PNG picture|*.png",
                FileName=$"{title}-{resultScale}x",OverwritePrompt=false
            };
            if(dialog.ShowDialog(this)!=true)return;
            destination=dialog.FileName;
        }
        var current=Begin("Saving a new copy…");
        try{
            if(destination==null){
                LibraryCopy=await SaveToFiles(result,resultScale,new MediaLibrary(),current.Token);
                inFiles=true;
                Message("Saved to Files as "+Path.GetFileName(LibraryCopy)+".");
            }else{
                if(!string.Equals(Path.GetExtension(destination),Ext,StringComparison.OrdinalIgnoreCase))
                    throw new TrinityException("Choose a new file ending in "+Ext+".");
                await SaveNew(result,destination,current.Token);
                Message("Saved a new copy as "+Path.GetFileName(destination)+".");
            }
            saved=true;
        }catch(Exception ex){Message(Describe(ex),ex is not OperationCanceledException);}
        finally{Finish();}
    }
    internal static async Task<string> SaveToFiles(string source,int scale,MediaLibrary library,CancellationToken token){
        token.ThrowIfCancellationRequested();
        string ext=Path.GetExtension(source).ToLowerInvariant();
        if(ext is not (".png" or ".mp4"))throw new TrinityException("Only PNG and MP4 results can be saved to Files.");
        var id=Guid.NewGuid().ToString("N")[..8];
        var name=$"Upscale-{scale}x-{DateTime.Now:yyyyMMdd-HHmmss}-{id}{ext}";
        var path=Path.Combine(library.EnsureOutputFolder(),name);
        await SaveNew(source,path,token).ConfigureAwait(false);
        return path;
    }
    internal static async Task SaveNew(string source,string destination,CancellationToken token){
        if(!Path.IsPathFullyQualified(destination) || destination.StartsWith(@"\\",StringComparison.Ordinal) ||
            destination.StartsWith("//",StringComparison.Ordinal) || destination.AsSpan(2).Contains(':') ||
            new DriveInfo(Path.GetPathRoot(destination)!).DriveType==DriveType.Network)
            throw new TrinityException("Save to a local folder on this computer.");
        if(File.Exists(destination) || Directory.Exists(destination))
            throw new TrinityException("That name is already in use. Choose another name to keep both files.");
        var stage=Path.Combine(Path.GetDirectoryName(destination)!,".trinity-upscale-"+Guid.NewGuid().ToString("N")+".tmp");
        bool owned=false;
        try{
            await using(var inputStream=new FileStream(source,FileMode.Open,FileAccess.Read,FileShare.Read,131072,true))
            await using(var outputStream=new FileStream(stage,FileMode.CreateNew,FileAccess.Write,FileShare.None,131072,true)){
                owned=true;
                await inputStream.CopyToAsync(outputStream,131072,token).ConfigureAwait(false);
            }
            token.ThrowIfCancellationRequested();
            File.Move(stage,destination,overwrite:false);
            owned=false;
        }finally{
            if(owned){
                try{File.Delete(stage);}catch(IOException){}catch(UnauthorizedAccessException){}
            }
        }
    }

    void DrawPictures(){
        if(info==null || View.ActualWidth<=0 || View.ActualHeight<=0)return;
        double w=View.ActualWidth,h=View.ActualHeight;
        double fit=Math.Min(w/info.Width,h/info.Height);
        double width=info.Width*fit*zoom,height=info.Height*fit*zoom;
        double limitX=Math.Max(0,(width-w)/2),limitY=Math.Max(0,(height-h)/2);
        panX=Math.Clamp(panX,-limitX,limitX);panY=Math.Clamp(panY,-limitY,limitY);
        double x=(w-width)*.5+panX,y=(h-height)*.5+panY;
        foreach(var photo in new[]{Before,After}){
            photo.Width=width;photo.Height=height;
            Canvas.SetLeft(photo,x);Canvas.SetTop(photo,y);
        }
        bool compare=Before.Source!=null && After.Source!=null;
        drawLeft=Math.Max(0,x);drawRight=Math.Min(w,x+width);
        double line=drawLeft+(drawRight-drawLeft)*Split.Value/100;
        bool divided=compare && Split.Value is >0 and <100;
        BeforeBadge.Visibility=ShowIf(Before.Source!=null && (!compare || divided && line>102));
        AfterBadge.Visibility=ShowIf(After.Source!=null && (!compare || divided && w-line>166));
        double cut=Math.Clamp(line-x,0,width);
        Before.Clip=compare?new RectangleGeometry(new Rect(0,0,cut,height)):null;
        After.Clip=compare?new RectangleGeometry(new Rect(cut,0,width-cut,height)):null;
        Divider.Visibility=Handle.Visibility=ShowIf(divided);
        Divider.Height=Math.Min(h,height);
        Canvas.SetLeft(Divider,line-1);Canvas.SetTop(Divider,Math.Max(0,y));
        Canvas.SetLeft(Handle,Math.Clamp(line-15,0,Math.Max(0,w-30)));Canvas.SetTop(Handle,(h-30)*.5);
        Less.IsEnabled=Fit.IsEnabled=zoom>1;More.IsEnabled=zoom<8;
        ZoomHint.Text=(info.Video?"First frame":"Preview")+(zoom>1?$"  ·  {zoom:0.#}×  ·  Drag to pan":"  ·  Fit  ·  2,048 px max");
        ZoomHint.ToolTip="Previews use at most 2,048 pixels per side. The saved file keeps its full output dimensions.";
        View.Cursor=zoom>1?Cursors.Hand:compare?Cursors.SizeWE:Cursors.Arrow;
    }
    void SetZoom(double factor){
        double next=Math.Clamp(factor,1,8);
        panX*=next/zoom;panY*=next/zoom;zoom=next;
        DrawPictures();
    }
    void FitPreview(object sender,RoutedEventArgs e)=>SetZoom(1);
    void ZoomIn(object sender,RoutedEventArgs e)=>SetZoom(zoom*2);
    void ZoomOut(object sender,RoutedEventArgs e)=>SetZoom(zoom/2);
    void Wheel(object sender,MouseWheelEventArgs e){
        if(info==null)return;
        SetZoom(e.Delta>0?zoom*2:zoom/2);
        e.Handled=true;
    }
    void SplitChanged(object sender,RoutedPropertyChangedEventArgs<double> e)=>DrawPictures();
    void ViewSizeChanged(object sender,SizeChangedEventArgs e)=>DrawPictures();
    void StartDrag(object sender,MouseButtonEventArgs e){
        if(info==null || (Before.Source==null && After.Source==null) || drawRight<=drawLeft)return;
        View.Focus();e.Handled=true;
        if(e.ClickCount>1){SetZoom(zoom==1?2:1);return;}
        dragStart=e.GetPosition(View);
        panning=zoom>1 && (Handle.Visibility!=Visibility.Visible || Math.Abs(Canvas.GetLeft(Handle)+15-dragStart.X)>17);
        if(!panning && Compare.Visibility!=Visibility.Visible)return;
        dragging=View.CaptureMouse();
        Dragged(sender,e);
    }
    void EndDrag(object sender,MouseButtonEventArgs e){if(dragging)View.ReleaseMouseCapture();}
    void LostDrag(object sender,MouseEventArgs e)=>dragging=false;
    void Dragged(object sender,MouseEventArgs e){
        var cursor=e.GetPosition(View);
        if(!dragging){
            if(zoom>1)View.Cursor=Handle.Visibility==Visibility.Visible &&
                Math.Abs(Canvas.GetLeft(Handle)+15-cursor.X)<=17?Cursors.SizeWE:Cursors.Hand;
            return;
        }
        if(panning){
            panX+=cursor.X-dragStart.X;panY+=cursor.Y-dragStart.Y;
            dragStart=cursor;DrawPictures();
        }else if(drawRight>drawLeft){
            Split.Value=Math.Clamp(100*(cursor.X-drawLeft)/(drawRight-drawLeft),0,100);
        }
    }
    void Keys(object sender,KeyEventArgs e){
        if(Keyboard.Modifiers==ModifierKeys.Control){
            if(e.Key==Key.O)OpenFile(null,null);
            else if(e.Key==Key.S)Save(null,null);
            else if(e.Key==Key.Enter)Process(null,null);
            else return;
        }else if(Keyboard.Modifiers==(ModifierKeys.Control|ModifierKeys.Shift) && e.Key==Key.S)Save(SaveFiles,null);
        else if(e.Key==Key.Escape)Done(null,null);
        else if(info!=null){
            switch(e.Key){
                case Key.OemPlus:case Key.Add:SetZoom(zoom*2);break;
                case Key.OemMinus:case Key.Subtract:SetZoom(zoom/2);break;
                case Key.D0:case Key.NumPad0:SetZoom(1);break;
                case Key.Left when View.IsKeyboardFocused && zoom>1:panX+=35;DrawPictures();break;
                case Key.Right when View.IsKeyboardFocused && zoom>1:panX-=35;DrawPictures();break;
                case Key.Up when View.IsKeyboardFocused && zoom>1:panY+=35;DrawPictures();break;
                case Key.Down when View.IsKeyboardFocused && zoom>1:panY-=35;DrawPictures();break;
                default:return;
            }
        }else return;
        e.Handled=true;
    }
    void Cancel(){
        active?.Cancel();
        Message("Cancelling…");
        UpdateChoices();
    }
    void Done(object? sender,RoutedEventArgs? e){
        if(Busy)Cancel();else Close();
    }
    void OnClose(object? sender,CancelEventArgs e){
        if(Busy){e.Cancel=true;Cancel();return;}
        if(!MayDiscard("Close Upscale?")){e.Cancel=true;return;}
        leave=true;
        Before.Source=After.Source=null;
        foreach(var path in owned.ToArray())RemoveTemporary(path);
        if(scratch!=null){
            // Non-recursive. Never delete files the dialog did not create.
            try{Directory.Delete(scratch);}catch(IOException){}catch(UnauthorizedAccessException){}
        }
    }
}
