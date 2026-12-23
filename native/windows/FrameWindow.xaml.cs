using System.IO;
using System.ComponentModel;
using System.Globalization;
using System.Windows.Input;
using System.Windows.Media;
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
    readonly MediaStamp? expected;
    internal FrameWindow(string source,MediaLibrary catalog,MediaStamp? expected=null){
        this.expected=expected;
        path=source;library=catalog;
        InitializeComponent();
        App.PlaceCheckWindow(this);
        SourceName.Text=Path.GetFileName(path);
        SourceName.ToolTip=SourceName.Text;
        Width=Math.Min(Width,SystemParameters.WorkArea.Width*.94);
        Height=Math.Min(Height,SystemParameters.WorkArea.Height*.92);
    }
    bool settingTime, dirty, saving;
    FileStream? exactFrame;
    const string Hint="Type seconds or hh:mm:ss.fff. Arrows step by one average frame.";

    internal static string Clock(double seconds)
    {
        var tick=TimeSpan.FromMilliseconds(Math.Round(seconds*1000));
        return FormattableString.Invariant($"{(int)tick.TotalHours:00}:{tick.Minutes:00}:{tick.Seconds:00}.{tick.Milliseconds:000}");
    }

    internal static bool TryTime(string text,out double seconds)
    {
        seconds=0;
        var fields=text.Trim().Split(':');
        if(fields.Length>3 || fields.Any(string.IsNullOrEmpty))return false;
        for(int i=0;i<fields.Length;i++)
        {
            bool last=i==fields.Length-1;
            var style=last?NumberStyles.AllowDecimalPoint:NumberStyles.None;
            var field=fields[i];
            if(field.EndsWith('.') || !double.TryParse(field,style,CultureInfo.InvariantCulture,out double part) ||
                !double.IsFinite(part) || part<0 || i!=0 && part>=60)return false;
            seconds=60*seconds+part;
        }
        return seconds<=86400;
    }

    void Status(string text,bool warn=false)
    {
        Details.Text=text;
        Details.Foreground=(Brush)FindResource(warn?"Warn":"Soft");
    }

    void Overlay(string text)
    {
        Loading.Text=text;
        Notice.Visibility=text.Length==0?Visibility.Collapsed:Visibility.Visible;
    }

    void Controls()
    {
        bool ready=info!=null && !saving && Saved==null && !lifetime.IsCancellationRequested;
        Timeline.IsEnabled=TimeEntry.IsEnabled=JumpButton.IsEnabled=ready;
        StepBack.IsEnabled=ready && Timeline.Value>Timeline.Minimum;
        StepNext.IsEnabled=ready && Timeline.Value<Timeline.Maximum;
        EditButton.IsEnabled=SaveButton.IsEnabled=ready && staged!=null && !dirty;
        CancelButton.IsEnabled=!saving;
    }

    async void Opened(object sender,RoutedEventArgs e)
    {
        await LoadClip();
        if(Timeline.IsEnabled)Timeline.Focus();
    }
    internal async Task LoadClip()
    {
        if(locked!=null || lifetime.IsCancellationRequested)return;
        try
        {
            locked=NativeRender.LockSource(path,expected);
            var ct=lifetime.Token;
            var clip=await Task.Run(()=>Upscaler.InspectAsync(path,ct),ct);
            ct.ThrowIfCancellationRequested();
            if(!clip.Video || !double.IsFinite(clip.Seconds) || clip.Seconds<=0 || clip.Seconds>86400)
                throw new TrinityException("Choose a timed MP4 up to 24 hours.");
            double step=clip.Frames>0?clip.Seconds/clip.Frames:1d/30;
            Timeline.Maximum=Math.Max(0,clip.Seconds-step);
            Timeline.SmallChange=step;
            Timeline.LargeChange=Math.Max(step,1);
            Resolution.Text=$"{clip.Width} × {clip.Height}   ·   PNG";
            info=clip;
            await (LastSeek=UpdateFrame(false));
        }
        catch(Exception ex)
        {
            if(lifetime.IsCancellationRequested)return;
            locked?.Dispose();
            Overlay("No frame");
            Status(ex is TrinityException?ex.Message:"Could not open this video. Choose a readable MP4 on this PC.",true);
        }
    }

    void SetTime()
    {
        settingTime=true;
        TimeEntry.Text=Clock(Timeline.Value);
        settingTime=false;
        dirty=false;
    }
    void TimeChanged(object sender,System.Windows.Controls.TextChangedEventArgs e)
    {
        if(settingTime || info==null)return;
        dirty=true;
        Controls();
        Status("Press Enter to jump or Esc to keep the selected time.");
    }
    void Jump(object sender,RoutedEventArgs e)
    {
        if(!JumpButton.IsEnabled || info==null)return;
        // A displayed millisecond is rounded. Submitting it again must not
        // advance a frame when the selected instant has finer precision.
        if(TimeEntry.Text==Clock(Timeline.Value) && staged!=null)
        {
            SetTime();
            Controls();
            Status(Hint);
            return;
        }
        if(!TryTime(TimeEntry.Text,out double seconds) || seconds>=info.Seconds)
        {
            dirty=true;
            Controls();
            Status($"Enter seconds or a time before {Clock(info.Seconds)}. Press Esc to undo.",true);
            return;
        }
        double target=Math.Min(seconds,Timeline.Maximum);
        if(target!=Timeline.Value)Timeline.Value=target;
        else if(staged==null)LastSeek=UpdateFrame(false);
        else{SetTime();Controls();Status(Hint);}
    }
    void Step(object sender,RoutedEventArgs e)
    {
        if(!Timeline.IsEnabled)return;
        double direction=ReferenceEquals(sender,StepBack)?-1:1;
        Timeline.Value=Math.Clamp(Timeline.Value+direction*Timeline.SmallChange,0,Timeline.Maximum);
    }
    void Keys(object sender,KeyEventArgs e)
    {
        if(Keyboard.Modifiers==ModifierKeys.Control)
        {
            if(e.Key==Key.L){TimeEntry.Focus();TimeEntry.SelectAll();}
            else if(e.Key==Key.S && SaveButton.IsEnabled)Save(SaveButton,e);
            else if(e.Key==Key.Enter && EditButton.IsEnabled)Save(EditButton,e);
            else return;
        }
        else if(e.Key==Key.Escape && dirty){SetTime();Controls();Status(Hint);}
        else if(e.Key==Key.Enter && TimeEntry.IsKeyboardFocusWithin)Jump(TimeEntry,e);
        else return;
        e.Handled=true;
    }

    internal Task LastSeek {get;private set;}=Task.CompletedTask;
    void Seek(object sender,RoutedPropertyChangedEventArgs<double> e)=>LastSeek=UpdateFrame(true);
    async Task UpdateFrame(bool delay)
    {
        if(info==null || saving || lifetime.IsCancellationRequested)return;
        seek?.Cancel();
        using var request=CancellationTokenSource.CreateLinkedTokenSource(lifetime.Token);
        seek=request;
        var ct=request.Token;
        var time=Timeline.Value;
        SetTime();
        Position.Text=Clock(time)+" / "+Clock(info.Seconds);
        Overlay("Reading frame…");
        Status(Hint);
        Preview.Opacity=.3;
        ClearStage();
        Controls();
        string file=Path.Combine(Path.GetTempPath(),"Trinity-frame-"+Guid.NewGuid().ToString("N")+".png");
        try
        {
            if(delay)await Task.Delay(180,ct);
            await Task.Run(()=>engine.FrameAt(path,time,file,ct),ct);
            ct.ThrowIfCancellationRequested();
            // Keep the exact PNG shown to the user read-locked through publication.
            var held=NativeRender.LockSource(file);
            try
            {
                var image=await LibraryPreview.LoadAsync(file,1600,ct);
                ct.ThrowIfCancellationRequested();
                if(image==null)throw new TrinityException("No preview at this time. Move the slider slightly left.");
                Preview.Source=image;
                Preview.Opacity=1;
                Overlay("");
                exactFrame=held;
                staged=file;
                Controls();
            }
            finally{if(staged!=file)held.Dispose();}
        }
        catch(Exception ex)
        {
            if(ct.IsCancellationRequested)return;
            Preview.Source=null;
            Overlay("No frame");
            Status(ex is TrinityException?ex.Message:"Try another time or choose a different video.",true);
        }
        finally
        {
            if(seek==request)seek=null;
            if(staged!=file)Delete(file);
        }
    }

    async void Save(object sender,RoutedEventArgs e)=>await Commit(ReferenceEquals(sender,EditButton));
    internal async Task Commit(bool refine)
    {
        if(!SaveButton.IsEnabled || exactFrame==null || staged==null || saving || dirty || lifetime.IsCancellationRequested)return;
        saving=true;
        Controls();
        Overlay("Saving frame…");
        try
        {
            var target=Path.Combine(library.EnsureOutputFolder(),"Frame-"+Guid.NewGuid().ToString("N")+".png");
            await UpscaleWindow.SaveNew(staged,target,lifetime.Token);
            Saved=target;
            Edit=refine;
            ClearStage();
        }
        catch(Exception ex)
        {
            Status(ex is TrinityException?ex.Message:"Could not save. Check disk space and folder access, then retry.",true);
        }
        finally
        {
            saving=false;
            Overlay("");
            Controls();
        }
        if(Saved!=null && IsVisible)DialogResult=true;
    }
    void ClosingFrame(object? sender,CancelEventArgs e)
    {
        if(!saving)return;
        e.Cancel=true;
        Status("Trinity will close this window after saving your frame.");
    }
    static void Delete(string? file)
    {
        if(file==null)return;
        try{File.Delete(file);}catch(IOException){}catch(UnauthorizedAccessException){}
    }
    void ClearStage()
    {
        exactFrame?.Dispose();
        exactFrame=null;
        Delete(staged);
        staged=null;
    }
    void Dismissed(object? sender,EventArgs e)=>ReleaseFrame();
    internal void ReleaseFrame()
    {
        if(lifetime.IsCancellationRequested)return;
        lifetime.Cancel();
        locked?.Dispose();
        ClearStage();
        Controls();
        lifetime.Dispose();
    }
}
