using System.IO;
using System.Windows;
using TrinityNative.Core;

namespace TrinityNative;

public partial class FrameWindow : Window
{
    readonly NativeRender engine=new();
    readonly string path;
    readonly MediaLibrary library;
    readonly CancellationTokenSource lifetime=new();
    CancellationTokenSource? seek;
    FileStream? locked;
    string? staged;
    MediaInfo? info;
    internal string? Saved { get; private set; }
    internal bool Edit { get; private set; }
    internal FrameWindow(string source,MediaLibrary catalog){
        path=source;library=catalog;
        InitializeComponent();
        App.PlaceCheckWindow(this);
        SourceName.Text=Path.GetFileName(path);
    }
    async void Opened(object sender,RoutedEventArgs e)=>await LoadClip();
    internal async Task LoadClip(){
        try{
            locked=NativeRender.LockSource(path);
            var ct=lifetime.Token;
            var clip=await Task.Run(()=>Upscaler.InspectAsync(path,ct),ct);
            ct.ThrowIfCancellationRequested();
            if(!clip.Video || clip.Seconds<=0 || clip.Seconds>86400)
                throw new TrinityException("Choose a timed MP4 up to 24 hours.");
            double step=clip.Frames>0?clip.Seconds/clip.Frames:1d/30;
            Timeline.Maximum=Math.Max(0,clip.Seconds-step-.000001);
            Timeline.SmallChange=step;Timeline.LargeChange=Math.Max(step,1);
            Timeline.IsEnabled=true;
            info=clip;
            await UpdateFrame(false);
        }catch(Exception ex){Report(ex);}
    }
    void Report(Exception ex){
        if(lifetime.IsCancellationRequested)return;
        Loading.Text="No frame";
        Details.Text=ex is TrinityException?ex.Message:"Couldn’t load this frame. Try another time or file.";
    }
    internal Task LastSeek {get;private set;}=Task.CompletedTask;
    void Seek(object sender,RoutedPropertyChangedEventArgs<double> e)=>LastSeek=UpdateFrame(true);
    async Task UpdateFrame(bool delay){
        if(info==null || lifetime.IsCancellationRequested)return;
        seek?.Cancel();
        using var request=CancellationTokenSource.CreateLinkedTokenSource(lifetime.Token);
        seek=request;
        var ct=request.Token;
        var time=Timeline.Value;
        static string Clock(double t)=>TimeSpan.FromSeconds(t).ToString(@"hh\:mm\:ss\.fff");
        Position.Text=Clock(time)+" / "+Clock(info.Seconds);
        Loading.Text="Reading frame…";
        Details.Text="Left and right arrows step by one average frame.";
        Preview.Opacity=.35;
        EditButton.IsEnabled=SaveButton.IsEnabled=false;
        Delete(staged);staged=null;
        string file=Path.Combine(Path.GetTempPath(),"Trinity-frame-"+Guid.NewGuid().ToString("N")+".png");
        try{
            if(delay)await Task.Delay(300,ct);
            await Task.Run(()=>engine.FrameAt(path,time,file,ct),ct);
            var image=await LibraryPreview.LoadAsync(file,1600,ct);
            ct.ThrowIfCancellationRequested();
            if(image==null)throw new TrinityException("No preview at this time. Move the slider slightly left.");
            Preview.Source=image;Preview.Opacity=1;
            Details.Text=$"{info.Width} × {info.Height} PNG   ·   Use the arrow keys for small steps.";
            Loading.Text="";
            staged=file;
            EditButton.IsEnabled=SaveButton.IsEnabled=true;
        }catch(Exception ex){if(!ct.IsCancellationRequested)Report(ex);}
        finally{
            if(seek==request)seek=null;
            if(staged!=file)Delete(file);
        }
    }
    async void Save(object sender,RoutedEventArgs e)=>await Commit(ReferenceEquals(sender,EditButton));
    internal async Task Commit(bool refine){
        if(staged==null || lifetime.IsCancellationRequested)return;
        // The copy owns the temporary PNG until its file handle closes, even if the dialog closes first.
        string frame=staged;
        staged=null;
        Timeline.IsEnabled=SaveButton.IsEnabled=EditButton.IsEnabled=false;
        try{
            var target=Path.Combine(library.EnsureOutputFolder(),"Frame-"+Guid.NewGuid().ToString("N")+".png");
            await UpscaleWindow.SaveNew(frame,target,lifetime.Token);
            if(lifetime.IsCancellationRequested)return;
            Saved=target;Edit=refine;
            if(IsVisible)DialogResult=true;
        }catch(Exception ex){
            if(lifetime.IsCancellationRequested)return;
            staged=frame; // Keep the selection available for another save attempt.
            Report(ex);
            Timeline.IsEnabled=SaveButton.IsEnabled=EditButton.IsEnabled=true;
        }finally{
            if(staged!=frame)Delete(frame);
        }
    }
    static void Delete(string? file){
        if(file==null)return;
        try{File.Delete(file);}catch(IOException){}catch(UnauthorizedAccessException){}
    }
    void Dismissed(object? sender,EventArgs e)=>ReleaseFrame();
    internal void ReleaseFrame(){
        if(lifetime.IsCancellationRequested)return;
        lifetime.Cancel();locked?.Dispose();Delete(staged);staged=null;lifetime.Dispose();
    }
}
