using System.ComponentModel;
using System.Diagnostics;
using System.Globalization;
using System.IO;
using System.Windows;
using System.Windows.Controls;
using System.Windows.Input;
using System.Windows.Media;
using System.Windows.Media.Imaging;
using System.Windows.Threading;
using Microsoft.Win32;
using TrinityNative.Core;

namespace TrinityNative;

public partial class MainWindow:Window
{
    static readonly string[] modes=StudioWorkspace.Workflows;
    static readonly string[] engines=["local","java","comfy","native"];
    static readonly string[] renderers=["2.81   ·   Local AI","2.81   ·   Scenes and effects","2.81   ·   ComfyUI","Native   ·   On this PC"];
    static readonly string[] sizes=["512 × 512","512 × 320","320 × 512","768 × 512","512 × 768","1024 × 1024","1280 × 720","1536 × 1024","Custom size"];
    static readonly string[] audio=["Automatic","Instrumental score","Silent","Choose a track…","Keep original audio"];
    static readonly string[] examples=[
        "A blue whale in space, luminous stars, violet galaxy and a distant moon",
        "Cool moonlight, luminous stars and a deep blue vintage finish",
        "Slow zoom in, drifting fireflies and gentle rain",
        "Matrix blue, cool shadows, crisp contrast"
    ];
    static readonly string[] hints=[
        "Describe a subject, setting and light.","Describe the changes to make.","Describe camera movement and motion.","Try a color grade or describe a new style."
    ];
    readonly StudioWorkspace drafts = new();
    int mode => drafts.Mode;
    bool nativeBatchActive;
    readonly TrinityClient client;
    readonly CancellationTokenSource lifetime=new();
    readonly DispatcherTimer clock=new(){Interval=TimeSpan.FromSeconds(1)};
    readonly Stopwatch watch=new();
    readonly bool offscreen;
    int epoch;
    bool busy,rendering,stopping,updating,connected,checking,closing,allowClose,loadingJobs;
    string? activeId;
    Job? displayed;
    EngineInfo? reviewed;
    bool choosingCheckpoint;
    CancellationTokenSource? inspect,operation;
    IReadOnlyList<Job> jobs=[];
    Draft Current=>drafts.Current;
    string Engine=>engines[Math.Max(0,Renderer.SelectedIndex)];
    bool Direct=>Engine=="native";
    bool AI=>Engine!="java" && (!Direct || mode<2);
    bool MovieGrade=>mode==3 && !AI;
    static Visibility Visible(bool yes)=>yes?Visibility.Visible:Visibility.Collapsed;
    Brush ColorOf(string key)=>(Brush)FindResource(key);
    public MainWindow():this(new TrinityClient(),false){}
    internal MainWindow(TrinityClient api,bool forLayout,MediaLibrary? files=null)
    {
        client=api;offscreen=forLayout;
        if(files!=null)library=files;updating=true;
        InitializeComponent();
        splitControls = new ComparisonControls(Comparison,ShowAfter,ShowBefore);
        App.PlaceCheckWindow(this);
        Width=Math.Min(1660,Math.Min(SystemParameters.WorkArea.Width,Math.Max(980,SystemParameters.WorkArea.Width*.85)));
        Height=Math.Min(1130,Math.Min(SystemParameters.WorkArea.Height,Math.Max(725,SystemParameters.WorkArea.Height*.89)));
        SetRainPaused(!offscreen && MotionPreference.IsPaused());
        InitializeWorkspace();
        Fit.Checked+=(_,_)=>FramingChanged();Fit.Unchecked+=(_,_)=>FramingChanged();
        CustomWidth.TextChanged+=(_,_)=>DiscardProof();CustomHeight.TextChanged+=(_,_)=>DiscardProof();
        Pixels.ItemsSource=sizes;
        Batch.ItemsSource=new[]{"One image","Two variations","Three variations","Four variations"};
        Frames.TextChanged+=DurationChanged;
        Fps.TextChanged+=DurationChanged;
        Segments.TextChanged+=DurationChanged;
        clock.Tick+=(_,_)=>Elapsed.Text=watch.Elapsed.ToString(@"hh\:mm\:ss");
        LoadDraft(0);
        SetJobs([]);
        ((FrameworkElement)Content).SizeChanged+=(_,size)=>{
            ArrangeStrip();
            Badge.Visibility=Visible(size.NewSize.Width>=1020);
            FitWorkspace(size.NewSize);
        };
        UpdateButtons();
    }
    internal bool StartEngineOnOpen {get;init;}
    internal bool SkipInitialConnection {get;init;}
    async void OnOpen(object sender,RoutedEventArgs e){
        if(offscreen)return;
        Prompt.Focus();
        if(SkipInitialConnection){
            Link(false);
            Connection.Text="Disconnected";
            HealthText.Text="Press F5 to connect when ready.";
            Message("Files and Upscale work without a running engine.");
            UpdateButtons();
        }
        else if(StartEngineOnOpen && !client.OwnsEngine){
            Current.Renderer=0;
            LoadDraft(0);
            await ToggleEngine();
        }
        else await CheckEngine(true);
    }
    static string Error(Exception problem)=>problem switch{
        TrinityException ex=>ex.Message,
        OperationCanceledException=>"The operation stopped. Refresh recent jobs to check its status.",
        IOException or UnauthorizedAccessException=>"Check the local file, its permissions and available space.",
        _=>"This action could not finish. Refresh the studio and try again."
    };
    void Message(string text,bool warning=false){
        if(closing)return;
        if(warning)exitAfterWork=false;
        Status.Text=text;Status.ToolTip=text;Status.Foreground=ColorOf(warning?"Warn":"Soft");
    }
    bool Confirm(string question,string message)=>!offscreen && MessageBox.Show(this,message,question+" – Trinity",
        MessageBoxButton.YesNo,MessageBoxImage.Question,MessageBoxResult.No)==MessageBoxResult.Yes;
    void UpdateButtons(){
        Strip.IsEnabled=StripToggle.IsEnabled=Refresh.IsEnabled=History.IsEnabled=Commands.IsEnabled=ReloadJobs.IsEnabled=!busy;
        Form.IsEnabled=!busy || nativeBatchActive;
        Modes.IsEnabled=InputPanel.IsEnabled=OpenRecipeButton.IsEnabled=Models.IsEnabled=
            Renderer.IsEnabled=ProofButton.IsEnabled=DraftButton.IsEnabled=SwapDraftButton.IsEnabled=!busy;
        SwapDraftButton.Visibility=Visible(drafts.CanSwap);
        DraftButton.Visibility=Visible(displayed!=null || proof);
        PreviousIdea.IsEnabled=NextIdea.IsEnabled=CanvasAction.IsEnabled=ExampleButton.IsEnabled=!busy;
        SetupButton.IsEnabled=Inspect.IsEnabled=FindTools.IsEnabled=Capture.IsEnabled=!busy;
        FilesButton.IsEnabled=UpscaleFile.IsEnabled=!busy;
        Start.Visibility=Visible(!Direct && !connected || client.OwnsEngine);
        Start.Content=client.OwnsEngine?"Stop engine":"Start 2.81";
        Start.ToolTip=client.OwnsEngine?"Stop the idle engine started by this window":"Run Trinity 2.81's engine on this PC without opening its window";
        Start.IsEnabled=!busy && !checking && (client.OwnsEngine || client.CanStart);
        Save.IsEnabled=!busy && displayed?.Completed==true;
        Movie.Visibility=Visible(CanPlayVideo);
        ViewMovie.IsEnabled=!busy && CanPlayVideo;
        ViewMovie.Content=displayed==null?"Play source video":"Play in video player";
        bool ready=Direct?connected:reviewed?.CanRender(Engine,modes[mode],Current.Checkpoint)==true;
        Generate.IsEnabled=rendering?!stopping:(!busy && !checking && connected && ready);
        Generate.Background=ColorOf(rendering?"Warn":"Sky");
        Generate.ToolTip=rendering?"Cancel   ·   Esc":"Generate   ·   Ctrl+Enter";
        ActionIcon.Text=rendering?"\uE711":"\uE734";
        ActionText.Text=rendering?(stopping?"Cancelling…":readingSource?"Cancel check":finalPreview?"Stop preview":cancelAction):mode switch{
            0=>"Generate image",1=>"Apply changes",2=>"Generate video",_=>AI?"Restyle video":"Grade full video"
        };
        System.Windows.Automation.AutomationProperties.SetName(Generate,ActionText.Text);
    }
    void StoreDraft(bool includeRenderer=true){
        var d=Current;
        d.Choice=Math.Max(0,Treatment.SelectedIndex);d.Fit=Fit.IsChecked==true;
        d.Count=Batch.SelectedIndex+1;d.Keep=OriginalSound.IsChecked==true;
        d.Text=Prompt.Text;d.Avoid=Negative.Text;d.Seed=Seed.Text;d.Steps=Steps.Text;d.Cfg=Cfg.Text;
        if(includeRenderer)d.Renderer=Renderer.SelectedIndex;
        d.Advanced=Advanced.Visibility==Visibility.Visible;
        d.Size=Pixels.SelectedIndex;
        d.Strength=Strength.Value;
        d.Frames=Frames.Text;d.Fps=Fps.Text;d.Segments=Segments.Text;d.Width=CustomWidth.Text;d.Height=CustomHeight.Text;
        d.Restricted=LocalOnly.IsChecked==true;d.Stabilize=Stabilize.IsChecked==true;d.Sound=Math.Max(0,Sound.SelectedIndex);
    }
    internal void LoadDraft(int index){
        DiscardProof();updating=true;
        var d=drafts.Activate(index);
        foreach(var b in Modes.Children.OfType<Button>()){
            bool active=(string)b.Tag==mode.ToString();
            b.Background=ColorOf(active?"Selected":"Surface");
            b.BorderBrush=ColorOf(active?"Ice":"Edge");
            b.Foreground=ColorOf(active?"Ice":"Fg");
        }
        Renderer.ItemsSource=mode==3?new[]{"Local AI   ·   Restyle frames","Java   ·   Full-length color grade","ComfyUI   ·   Short AI restyle","Native   ·   Full-length grade"}:renderers;
        Renderer.SelectedIndex=d.Renderer;
        Prompt.Text=d.Text;Negative.Text=d.Avoid;Seed.Text=d.Seed;Steps.Text=d.Steps;Cfg.Text=d.Cfg;
        Pixels.SelectedIndex=d.Size;Frames.Text=d.Frames;Fps.Text=d.Fps;Segments.Text=d.Segments;
        CustomWidth.Text=d.Width;CustomHeight.Text=d.Height;
        Sound.ItemsSource=mode==3?audio:audio[..4];Sound.SelectedIndex=d.Sound;
        LocalOnly.IsChecked=d.Restricted;Stabilize.IsChecked=d.Stabilize;
        Treatment.ItemsSource=mode==3?NativePlan.Grades:NativePlan.Moves;
        Treatment.SelectedIndex=d.Choice;OriginalSound.IsChecked=d.Keep;
        Batch.SelectedIndex=d.Count-1;Fit.IsChecked=d.Fit;
        InputPanel.Visibility=Visible(mode>0);Sizing.Visibility=Visible(mode!=3);
        Motion.Visibility=Visible(mode>=2);Timing.Visibility=Visible(mode==2);
        InputHeading.Text=mode==3?"Source video":"Source image";
        ModeHint.Text=hints[mode];
        Placeholder.Text=mode switch{0=>"Describe your picture…",1=>"What would you like to change?",2=>"Try a slow pan left…",_=>"Describe a color grade or style…"};
        Scroll.ScrollToTop();
        SourceText();ControlsForRenderer();
        Strength.Value=d.Strength;Percent.Text=$"{Strength.Value:0}%";
        Advanced.Visibility=Visible(d.Advanced);
        OptionsText.Text=d.Advanced?"Advanced settings  ⌄":"Advanced settings  ›";
        RefreshSummary();
        updating=false;
        if(displayed==null)ShowDraftSource();
        UpdateButtons();
        // Announce selection only after the draft text and all controls match that workflow.
        foreach(var b in Modes.Children.OfType<Button>())
            System.Windows.Automation.AutomationProperties.SetItemStatus(b,(string)b.Tag==mode.ToString()?"Selected":"");
    }
    void ControlsForRenderer(){
        NativeControls();
        Amount.Visibility=Visible(mode==1 || mode==3 && !Direct || mode==2 && Engine=="local");
        Strength.Minimum=AI && mode>=2?10:1;Strength.Maximum=AI?85:100;
        AmountLabel.Text=mode==1?"Refinement":MovieGrade?"Grade strength":"Redraw strength";
        Redraw.Text=AI?"Redraw":"Full effect";
        Options.Visibility=Visible(!MovieGrade && (!Direct || mode<2));
        Sampling.Visibility=Visible(AI);
        Checkpoint.Visibility=Visibility.Collapsed;
        if(mode==0)ModeHint.Text=AI?hints[0]:"Preset scenes only. Try a forest, galaxy or coast.";
        if(mode==2)ModeHint.Text=Engine switch {
            "java"=>"Camera motion and effects on your still.",
            "local"=>"AI redraws one still, then adds camera motion.",
            _=>"Wan generates new frames from your picture."
        };
        if(mode==3)ModeHint.Text=MovieGrade?"Try Matrix blue, Noir or Amber.":Engine=="local"?"Use a short, constant-rate clip of 2–24 frames.":"Use a short clip of 5–81 frames.";
        DurationChanged(null,null);
    }
    void CanvasInvitation(bool selected){
        ideaIndex=-1;
        IdeaNumber.Visibility=Visibility.Collapsed;
        PreviousIdea.Visibility=NextIdea.Visibility=Visible(mode==0 && !selected);
        ExampleButton.Visibility=Visible(mode!=0);
        ModeHint.Margin=new Thickness(mode==0?0:7,0,0,0);
        if(selected){
            Welcome.Text=mode==3?"Video selected":"Picture selected";
            Invitation.Text="There’s no still preview for this source. Review your settings before generating.";
            CanvasAction.Content=mode==3?"Choose another video":"Choose another picture";
            return;
        }
        Welcome.Text=mode switch{1=>"Refine a picture",2=>"Set a scene in motion",3=>"Give a clip a new look",_=>"Start with an idea"};
        CanvasAction.Content=mode switch{0=>"Try an example",3=>"Choose a video",_=>"Choose a picture"};
        Invitation.Text=mode switch{
            1=>"Choose a source picture and describe what should change.",
            2=>Direct?"Choose a picture, then pick a camera move and duration.":"Choose a source picture and describe camera movement or motion.",
            3=>"Choose a video to grade or restyle. The original stays untouched.",
            _=>"Describe a scene to generate an image, or drop a picture or video here to edit it."
        };
    }
    void SourceText(){
        var d=Current;
        PickedFile.Text=d.LibrarySource?.Title ?? (d.Origin!=null?$"Recent result   ·   Seed {d.Origin.Seed}":d.File.Length>0?Path.GetFileName(d.File):mode==3?Direct?"Choose an MP4":"Choose an MP4 or WebM":Direct?"Choose a PNG or JPEG":"Choose a PNG, JPEG or WebP");
        PickedFile.ToolTip=d.File.Length>0?d.File:null;
        FormatSourceCard(d);
        LocalOnly.IsEnabled=d.Origin?.PrivateSource!=true;
        UpdateTrack();
    }
    async Task Switch(int i){
        if(i==mode || busy || closing)return;
        StoreDraft();
        LoadDraft(i);
        ReturnToDraft();
        FocusSourceEditor();
        if(!offscreen)await CheckEngine(false);
    }
    async void SwitchWorkflow(object sender,RoutedEventArgs e)=>await Switch(int.Parse((string)((Button)sender).Tag));
    async void EngineChanged(object sender,SelectionChangedEventArgs e){
        if(updating || Renderer.SelectedIndex<0)return;
        StoreDraft(includeRenderer:false);
        Current.ChangeRenderer(Renderer.SelectedIndex);
        LoadDraft(mode);
        ReturnToDraft();
        if (Direct != (jobs.FirstOrDefault()?.Renderer == "native")) SetJobs([]);
        if (Direct) SessionJobs("");
        if(!offscreen)await CheckEngine(false);
    }
    void PromptChanged(object sender,TextChangedEventArgs e){
        if(Placeholder==null)return;
        Placeholder.Visibility=Visible(Prompt.Text.Length==0);Count.Text=$"{Prompt.Text.Length:N0} / 2,000";
    }
    void SeedChanged(object sender,TextChangedEventArgs e){if(SeedHint!=null)SeedHint.Visibility=Visible(Seed.Text.Length==0);}
    void DurationChanged(object? sender,TextChangedEventArgs? e){
        if(Direct && mode==2){
            Duration.Text=int.TryParse(Frames.Text,out int total) && total is >=2 and <=600 &&
                int.TryParse(Fps.Text,out int rate) && rate is >=1 and <=60
                ?$"{total} frames    ·    {total/(double)rate:0.##} seconds    ·    Silent":"Use 2–600 frames and 1–60 FPS.";
        }else if(mode==3){
            Duration.Text=MovieGrade?"Preserves the original timing.":"Frame rate follows your source.";
        }else if(int.TryParse(Frames.Text,out int frames) && frames is >=1 and <=81 &&
            int.TryParse(Segments.Text,out int segments) && segments is >=1 and <=12 &&
            int.TryParse(Fps.Text,out int fps) && fps is >=1 and <=60){
            int count=1+(frames-1)*segments;
            Duration.Text=$"{count:N0} frames    ·    {count/(double)fps:0.##} seconds"+(segments>1?"    ·    Shared transitions":"");
        }else Duration.Text="Set frames, FPS and segments to estimate the duration.";
    }
    void SizeChoice(object sender,SelectionChangedEventArgs e){DiscardProof();if(CustomSize!=null)CustomSize.Visibility=Visible(Pixels.SelectedIndex==sizes.Length-1);}
    void AudioChanged(object sender,SelectionChangedEventArgs e){
        if(TrackPanel==null)return;
        UpdateTrack();
        RevealTrack();
    }
    void Adjust(object sender,RoutedPropertyChangedEventArgs<double> e){if(Percent!=null)Percent.Text=$"{e.NewValue:0}%";}
    void ShowSettings(object sender,RoutedEventArgs e){
        bool open=Advanced.Visibility!=Visibility.Visible;
        Advanced.Visibility=Visible(open);OptionsText.Text=open?"Advanced settings  ⌄":"Advanced settings  ›";
        if(open)Dispatcher.InvokeAsync(Scroll.ScrollToEnd);
    }
    void SetSteps(object sender,RoutedEventArgs e)=>Steps.Text=(string)((Button)sender).Tag;
    void ChooseSource(object? sender,RoutedEventArgs? e){
        if(busy || mode==0 || offscreen)return;
        var pick=new OpenFileDialog{Title=InputHeading.Text+" – Trinity",AddToRecent=false,
            Filter=mode==3?Direct?"MP4 video|*.mp4":"Local video|*.mp4;*.webm":Direct?"Picture|*.png;*.jpg;*.jpeg":"Local picture|*.png;*.jpg;*.jpeg;*.webp"};
        if(pick.ShowDialog(this)!=true)return;
        _=OpenSource(pick.FileName,mode);
    }
    void ClearInput(object sender,RoutedEventArgs e){
        Current.File="";Current.Origin=null;Current.LibrarySource=null;Current.SourcePreview=null;Current.SourceStamp=null;Current.SourceSize=null;
        LocalOnly.IsChecked=true;SourceText();if(displayed==null)ClearView();
    }
    async void PickAudio(object sender,RoutedEventArgs e){
        if(offscreen || busy || closing)return;
        var pick=new OpenFileDialog{Title="Choose a soundtrack – Trinity",Filter="Local audio|*.wav;*.mp3;*.m4a",AddToRecent=false};
        if(pick.ShowDialog(this)!=true)return;
        await ChooseAudio(pick.FileName);
    }
    static readonly (string Title,string Prompt)[] ideas=[
        ("Cosmic drift",examples[0]),
        ("After the rain","A city tram at dusk, cobalt reflections in rain, warm light in the windows"),
        ("First light","A white lighthouse above a sea of mist, peach sunrise, soft watercolor"),
        ("Glass garden","A tiny fern in a glass sphere, silver dew, macro photograph, deep blue shadows")
    ];
    int ideaIndex=-1;
    void BrowseIdeas(object sender,RoutedEventArgs e)=>PreviewIdea(sender==NextIdea?1:-1);
    void IdeaKeys(object sender,KeyEventArgs e){
        if(mode!=0 || Keyboard.Modifiers!=ModifierKeys.None || e.Key is not (Key.Left or Key.Right))return;
        PreviewIdea(e.Key==Key.Right?1:-1);
        e.Handled=true;
    }
    void PreviewIdea(int step){
        if(busy || closing || mode!=0 || NextIdea.Visibility!=Visibility.Visible)return;
        ideaIndex=ideaIndex<0 ? (step>0?0:ideas.Length-1) : (ideaIndex+step+ideas.Length)%ideas.Length;
        IdeaPosition.Text=$"PROMPT  {ideaIndex+1:00} / {ideas.Length:00}";
        IdeaNumber.Visibility=Visibility.Visible;
        Welcome.Text=ideas[ideaIndex].Title;
        Invitation.Text=ideas[ideaIndex].Prompt;
        CanvasAction.Content="Use this prompt";
    }
    void Example(object sender,RoutedEventArgs e){
        if(Direct && mode>=2 || ReferenceEquals(sender,CanvasAction) && mode!=0){ChooseSource(null,null);return;}
        if(busy || closing)return;
        var example=mode==0 && ideaIndex>=0 ? ideas[ideaIndex].Prompt : examples[mode];
        if(Prompt.Text!=example){
            if(Prompt.Text.Length>0 && !Confirm("Use an example?","Replace this workflow’s draft prompt with an example?"))return;
            Prompt.Text=example;
        }
        Prompt.Focus();Prompt.CaretIndex=Prompt.Text.Length;
    }
    static string Short(string value,int max){
        string plain=string.Join(' ',value.Split((char[]?)null,StringSplitOptions.RemoveEmptyEntries));
        if(plain.Length<=max)return plain;
        return plain[..(char.IsHighSurrogate(plain[max-1])?max-1:max)]+"…";
    }
    void Link(bool available){
        connected=available;Lamp.Fill=ColorOf(available?"Ice":"Soft");
        if(!available){
            reviewed=null;
            Checkpoint.Visibility=Visibility.Collapsed;
            if(jobs.Count>0){SetJobs([]);ClearView();}
        }
        Connection.Text=available?"2.81   ·   Connected":"Engine offline";
    }
    internal void ShowHealth(EngineInfo info){
        Link(true);
        reviewed=info;
        bool show=Engine=="comfy" && mode<2 && info.Checkpoints.Length>0;
        choosingCheckpoint=true;
        try{
            Checkpoint.ItemsSource=info.Checkpoints;
            if(show && Current.Checkpoint=="" && info.Checkpoints.Length==1)Current.Checkpoint=info.Checkpoints[0];
            Checkpoint.SelectedItem=Current.Checkpoint;
            Checkpoint.Visibility=Visible(show);
        }finally{choosingCheckpoint=false;}
        DescribeRenderer(info);
    }
    void PickCheckpoint(object sender,SelectionChangedEventArgs e){
        if(choosingCheckpoint || updating || Engine!="comfy" || Checkpoint.SelectedItem is not string name)return;
        Current.Checkpoint=name;
        if(reviewed!=null)DescribeRenderer(reviewed);
        UpdateButtons();
    }
    void DescribeRenderer(EngineInfo info){
        var chosen=info.Workflows.FirstOrDefault(w=>w.Mode==modes[mode]);
        string notice=Engine=="comfy"?"ComfyUI can keep copies of inputs. ":Engine=="local" && info.Route!="local"?"Sharing may send prompts and images to helpers. ":"";
        bool ready=info.CanRender(Engine,modes[mode],Current.Checkpoint);
        string detail=ready?info.Detail:chosen?.Detail??info.Detail;
        if(Engine=="comfy" && mode<2 && Checkpoint.Visibility==Visibility.Visible && Checkpoint.SelectedIndex<0)
            detail="Choose an available checkpoint below.";
        if(!ready && mode==3 && AI)detail="AI restyling is unavailable. Choose Java for a full-length grade.";
        if(ready && !offscreen && Engine=="local" && info.Detail.StartsWith("On demand · ",StringComparison.Ordinal)){
            try{
                var file=new ModelLibrary().Installed().FirstOrDefault(m=>m.FileName==info.Model);
                if(file!=null)detail="On demand · "+file.Name;
            }catch(Exception ex) when(ex is TrinityException or IOException or UnauthorizedAccessException){
                // Retain the engine's actual filename when display metadata is unavailable.
            }
        }
        HealthText.Text=notice+detail;
        HealthText.ToolTip=Engine=="local"?info.Model:null;
        HealthText.Foreground=ColorOf(ready && notice.Length==0?"Ice":"Warn");
        if(!busy)Message(ready?"Ctrl+Enter to generate   ·   Results appear in Files.":"Check the renderer settings before generating.",!ready);
        UpdateButtons();
    }
    async Task CheckEngine(bool recent){
        if(busy || closing || offscreen)return;
        inspect?.Cancel();
        using var c=CancellationTokenSource.CreateLinkedTokenSource(lifetime.Token);
        inspect=c;int generation=++epoch;
        checking=true;UpdateButtons();
        HealthText.Text="Checking renderer…";HealthText.Foreground=ColorOf("Soft");
        try{
            if(Direct){
                await CheckNative(c.Token);
                return;
            }
            if(jobs.FirstOrDefault()?.Renderer=="native" || displayed?.Renderer=="native"){SetJobs([]);ClearView();}
            if(!client.OwnsEngine && client.EnginePortFree){
                Link(false);
                HealthText.Text="The rendering engine is stopped.";
                Message(Direct?"Check the native tools and model in Models.":client.CanStart?"Start Trinity 2.81 above to enable rendering.":"Open Trinity 2.81 on this PC and refresh.");
                return;
            }
            var info=await client.HealthAsync(Engine,c.Token);
            if(generation!=epoch || closing)return;
            ShowHealth(info);
            if(recent || jobs.Count==0)await ReadJobs(c.Token);
        }catch(Exception ex){
            if(generation!=epoch || closing)return;
            Link(false);
            HealthText.Text=Error(ex);HealthText.Foreground=ColorOf("Warn");
            Message(Direct?"Check the native tools and model in Models.":client.CanStart?"Start Trinity 2.81 above to enable rendering.":"Open Trinity 2.81 on this PC and refresh.",true);
        }finally{
            if(generation==epoch){inspect=null;checking=false;UpdateButtons();}
        }
    }
    async void Check(object? sender,RoutedEventArgs? e)=>await CheckEngine(true);
    async void OpenModels(object? sender,RoutedEventArgs? e){
        if(busy || closing || offscreen)return;
        try{
            var window=new ModelsWindow(client){Owner=this};
            window.ShowDialog();
            if(window.UseLocal && !Direct && Renderer.SelectedIndex!=0)Renderer.SelectedIndex=0;
            else await CheckEngine(false);
        }catch(Exception ex){Message(Error(ex),true);}
    }
    async void Launch(object sender,RoutedEventArgs e)=>await ToggleEngine();
    async Task ToggleEngine(){
        if(busy || checking || offscreen)return;
        bool stop=client.OwnsEngine;
        if(stop && !Confirm("Stop the engine?","Recent jobs will clear in every connected window. Completed files remain in the output folder."))return;
        busy=true;UpdateButtons();Message(stop?"Stopping engine…":"Starting Trinity 2.81 on this PC…");
        try{
            if(stop){
                if(!await client.StopAsync(lifetime.Token)){Message("The engine is in use. Finish any other jobs before stopping it.",true);return;}
                if(Direct){Message("Trinity 2.81 stopped. Native rendering stays available.");return;}
                Link(false);SetJobs([]);ClearView();Message("Engine stopped. Completed files are still on disk.");
                HealthText.Text="Start the engine to render.";return;
            }
            if(!await client.StartAsync(lifetime.Token)){Message("The engine did not start. Open Trinity 2.81 and refresh.",true);return;}
        }catch(Exception ex){Message(Error(ex),true);return;}
        finally{busy=false;UpdateButtons();FinishExitRequest();}
        if(exitAfterWork)return;
        await CheckEngine(true);
    }
    static int Integer(string raw,string label,int min,int max){
        if(!int.TryParse(raw.Trim(),NumberStyles.None,CultureInfo.InvariantCulture,out int value) || value<min || value>max)
            throw new TrinityException($"Choose a whole number from {min} to {max} for {label}.");
        return value;
    }
    internal RenderRequest Request(){
        string text=Direct && mode>=2?Treatment.Text:Prompt.Text.Trim();
        if(text.Length==0 || Protocol.Sensitive(text) || (!Direct || mode<2) && Protocol.Sensitive(Negative.Text))
            throw new TrinityException("Describe what to make and keep credentials out of prompts.");
        if(mode>0 && Current.Origin==null && Current.File.Length==0)throw new TrinityException("Choose the source file first.");
        var r=new RenderRequest{Mode=modes[mode],Renderer=Engine,Prompt=text,NegativePrompt=MovieGrade?"":Negative.Text.Trim()};
        if(mode<3){
            (r.Width,r.Height)=RequestedSize();
            if((!Direct || mode<2) && !string.IsNullOrWhiteSpace(Seed.Text))r.Seed=Integer(Seed.Text,"seed",0,int.MaxValue);
            bool wan=mode==2 && Engine=="comfy";
            int step=wan?32:8;
            int limit=mode==2&&!wan?1920:AI?1536:4096;
            if(r.Width>limit || r.Height>limit || r.Width%step!=0 || r.Height%step!=0)
                throw new TrinityException($"Choose multiples of {step}, up to {limit} pixels per side.");
            if(mode==2){
                r.Frames=Integer(Frames.Text,"frames",Direct?2:wan?5:1,Direct?600:81);
                r.Fps=Integer(Fps.Text,"fps",1,60);r.Segments=Direct?1:Integer(Segments.Text,"segments",1,12);
                int area=r.Width.Value*r.Height.Value;
                if(wan && (r.Frames%4!=1 || area>921600 || area*r.Frames>32000000))
                    throw new TrinityException("For Wan use 5, 9, 13… frames and a smaller size. Try 512 × 320 and 33 frames.");
                if(!wan && area>1920*1080)throw new TrinityException("Choose at most 2,073,600 pixels per video frame.");
                if(1+(r.Frames-1)*r.Segments>600*r.Fps || r.Frames==1 && r.Segments>1)
                    throw new TrinityException("Use up to ten minutes and at least two frames for connected segments.");
            }
        }
        if(AI){
            r.Steps=Integer(Steps.Text,"steps",1,80);
            if(!double.TryParse(Cfg.Text.Replace(',','.'),NumberStyles.AllowDecimalPoint,CultureInfo.InvariantCulture,out double guidance) ||
                !double.IsFinite(guidance) || guidance<0 || guidance>30)throw new TrinityException("Use guidance from 0 to 30.");
            r.Cfg=guidance;
            if(Engine=="comfy" && mode<2)r.Checkpoint=Checkpoint.SelectedItem as string??"";
        }
        if(Amount.Visibility==Visibility.Visible)r.Strength=Strength.Value/100d;
        if(mode>=2 && !Direct){
            if(Sound.SelectedIndex==3 && Current.Track==null)throw new TrinityException("Choose a soundtrack file or another sound option.");
            r.Sound=Sound.SelectedIndex switch{1=>"score",2=>"silent",4=>"original",_=>"auto"};
            r.Stabilize=Stabilize.IsChecked==true;
            if(mode==3)r.AiRestyle=AI;
        }
        return r;
    }
    async void Run(object? sender,RoutedEventArgs? e){
        if(rendering){RequestStop();return;}
        if(checking || busy || !connected || closing || offscreen)return;
        if(Direct){await RunNative();return;}
        if(reviewed==null)return;
        if(!Generate.IsEnabled){Message("Check the renderer settings before generating.",true);return;}
        RenderRequest request;
        try{request=Request();}
        catch(Exception ex){Message(Error(ex),true);return;}
        Busy(true,true);
        var ct=operation!.Token;
        ShowSubmission(request);
        PhaseText("Checking renderer…");Message("Checking this workflow before sending media.");
        bool submissionPending=false;
        try{
            var state=await client.HealthAsync(Engine,ct);
            var previous=reviewed;
            ShowHealth(state);
            state.CheckSelection(Engine,request.Mode,request.Checkpoint,previous);
            bool external=Engine=="comfy" || Engine=="local" && state.Route!="local";
            bool restricted=mode>0 && (LocalOnly.IsChecked==true || Current.Origin?.PrivateSource==true);
            if(restricted && external)throw new TrinityException("This source is private. Use Java or set Local AI to Local only in Trinity’s Computers panel.");
            if(external && !Confirm("Review this destination",Engine=="comfy"?
                "Send the description and any source to the local ComfyUI service? It can keep copies of inputs.":
                "The selected route may send your prompt and pictures to approved helpers. Continue?")){
                Message("Kept your draft. No render submitted.");return;
            }
            ct.ThrowIfCancellationRequested();
            if(mode>0)await PrepareInputs(request,restricted,ct);
            ct.ThrowIfCancellationRequested();
            PhaseText("Submitting render…");
            submitting=true;
            submissionPending=true;
            Job job;
            try{job=await client.SubmitAsync(request,ct,state);}
            finally{submitting=false;}
            activeId=job.Id;
            submissionPending=false;
            if(stopping)operation!.CancelAfter(TimeSpan.FromSeconds(30));
            Message("Rendering in Trinity 2.81   ·   Esc to cancel");
            bool cancelSent=false;
            while(!job.Terminal){
                PhaseText(stopping?"Cancelling…":job.Status switch{"queued"=>"Waiting in queue","checking"=>"Checking assets…",_=>"Rendering…"},job.Detail);
                if(stopping && !cancelSent){
                    job=await client.CancelAsync(job.Id,ct);
                    cancelSent=true;continue;
                }
                await Task.Delay(650,ct);
                job=await client.StatusAsync(job.Id,ct);
            }
            activeId=null;
            if(stopping && job.Completed)operation!.Cancel();
            await OpenSubmittedJob(job,ct);
        }catch(Exception ex){
            if(stopping && submissionPending)
                Message("The engine did not confirm submission. Refresh Recent jobs to see whether it started.",true);
            else if(stopping && activeId!=null && ex is OperationCanceledException)
                Message("The engine did not confirm cancellation. Check Recent jobs before closing.",true);
            else if(stopping && activeId==null && ex is OperationCanceledException)Message("Stopped before rendering.");
            else Message(Error(ex)+(activeId!=null?" Refresh recent jobs to check the result.":""),true);
        }finally{Busy(false);}
    }
    bool submitting;

    internal async Task OpenSubmittedJob(Job job,CancellationToken token){
        // Drop the old Save action before selecting the new job. The engine may already
        // have published a valid file even if the user stops loading its preview.
        ClearView();
        var updated=new[]{job}.Concat(jobs.Where(j=>j.Id!=job.Id)).Take(50).ToArray();
        SetJobs(updated,job.Completed?job.Id:"");
        if(!job.Completed){
            Message(job.Status=="cancelled"?"Render cancelled. Your draft is intact.":job.Detail,job.Status!="cancelled");
            return;
        }
        try{
            PreviewSaved(true);
            token.ThrowIfCancellationRequested();
            await ShowResult(job,token,mode==1?Current.SourcePreview:null);
        }catch(OperationCanceledException) when(token.IsCancellationRequested){
            ReturnToDraft();
            Message("The result was saved. Preview stopped. Open Recent jobs to see it.");
        }catch{
            ReturnToDraft();
            throw;
        }
    }
    internal void SetJobs(IReadOnlyList<Job> list,string id=""){
        loadingJobs=true;
        try{
            jobs=list;
            ArrangeStrip(id);
            History.ItemsSource=list.Count==0?new[]{"No jobs yet"}:list.Select(JobTitle).Prepend("Current draft").ToArray();
            int idx=list.ToList().FindIndex(item=>item.Id==id);
            History.SelectedIndex=idx+1;
            History.IsHitTestVisible=list.Count>0;
            History.Visibility=Visible(list.Count>0);
            History.ToolTip=list.Count==0?"Generate your first result to start this session.":"Choose an item from this engine session.";
        }finally{loadingJobs=false;}
    }
    async Task ReadJobs(CancellationToken ct){
        try{
            var list=await client.JobsAsync(ct);
            ct.ThrowIfCancellationRequested();
            if(displayed!=null && list.All(job=>job.Id!=displayed.Id))ClearView();
            SetJobs(list,displayed?.Id??"");
        }catch(Exception ex) when(!ct.IsCancellationRequested){Message("Recent jobs unavailable. "+Error(ex),true);}
    }
    async void Recent(object? sender,RoutedEventArgs? e){
        if(busy || offscreen)return;
        await CheckEngine(true);
        if(!busy && !closing && jobs.Count>0){History.Focus();History.IsDropDownOpen=true;}
        else if(!busy && !closing && connected)Message("No recent jobs for this renderer. Generate a result to start the list.");
    }
    async void SelectJob(object sender,SelectionChangedEventArgs e){
        if (loadingJobs || busy || closing || History.SelectedIndex<0 || History.SelectedIndex>jobs.Count) return;
        if (History.SelectedIndex==0) { ReturnToDraft(); return; }
        var job=jobs[History.SelectedIndex-1];
        if (offscreen && job.Renderer!="native") return;
        Busy(true);
        try{
            PhaseText("Opening job…");
            if(job.Renderer=="native"){await ShowNative(FindNative(job),operation!.Token);return;}
            var latest=await client.StatusAsync(job.Id,operation!.Token);
            SetJobs(jobs.Select(item=>item.Id==latest.Id?latest:item).ToArray(),latest.Id);
            if(latest.Completed)await ShowResult(latest,operation.Token);
            else{
                ClearView();
                Message($"{latest.Status}   ·   {Short(latest.Detail,125)}   ·   Refresh with F5.",!latest.Terminal || latest.Status=="failed");
                loadingJobs=true;History.SelectedIndex=-1;loadingJobs=false;
            }
        }catch(Exception ex){
            ReturnToDraft();
            Message(Error(ex),true);
        }
        finally{Busy(false);}
    }
    void ReturnToDraft(){
        ClearView();
        SetJobs(jobs);
    }
    void ShowDraft(object? sender,RoutedEventArgs? e){
        if (busy || closing) return;
        ReturnToDraft();
        FocusSourceEditor();
        Message("Your draft is ready. Earlier results are in Recent jobs.");
    }
    void ClearView(){
        FramingBadge.Visibility=Visibility.Collapsed;
        CloseActions(false);
        proof=false;displayed=null;Output.Source=null;ResultActions.Visibility=Visibility.Collapsed;Movie.Visibility=Commands.Visibility=Visibility.Collapsed;
        CompareWith(null);
        ShowDraftSource();UpdateButtons();
    }
    internal static BitmapSource Decode(byte[] png){
        using var stream=new MemoryStream(png,false);
        var img=new BitmapImage();
        img.BeginInit();img.StreamSource=stream;img.CacheOption=BitmapCacheOption.OnLoad;
        img.CreateOptions=BitmapCreateOptions.IgnoreColorProfile;
        img.EndInit();img.Freeze();return img;
    }
    internal void Present(Job job,BitmapSource? picture,BitmapSource? source=null){
        AspectBadge.Visibility=Visibility.Collapsed;
        FramingBadge.Visibility=Visibility.Collapsed;
        CloseActions(false);
        proof=false;displayed=job;
        Heading.Text=job.Width>0 && job.Height>0?$"{job.Width} × {job.Height}":job.Video?"Video":"Image";
        Output.Source=picture;
        CompareWith(picture!=null && job.Mode=="image-to-image"?source:null);
        Empty.Visibility=Visibility.Collapsed;Movie.Visibility=Visible(job.Video);
        ExampleButton.Visibility=Visibility.Visible;
        Summary.Text=$"{(job.Video?"MP4":"PNG")}    ·    {job.Renderer switch{"java"=>"Java","comfy"=>"ComfyUI","native"=>"Native",_=>"Local AI"}}    ·    Seed {job.Seed}"+(job.PrivateSource?"    ·    Private source":"");
        if(job.Renderer!="java" && job.Model.Length>0)Summary.Text+="    ·    "+job.Model;
        if(job.Renderer=="native" && job.Video)Summary.Text="MP4    ·    Native"+(job.Model.Length==0?"":"    ·    "+job.Model);
        CaptureResult.Visibility=Visible(job.Renderer=="native" && job.Video);
        SaveRecipeButton.Visibility=Visible(job.Renderer=="native");
        Reuse.Visibility=Visible(job.Renderer!="native" || !job.Video);
        Restyle.Content=job.Renderer=="native"?"Grade video":"Restyle";
        Summary.ToolTip=Summary.Text;
        Caption.Text=Short(job.Prompt,220);Caption.ToolTip=Short(job.Prompt,480);
        ResultActions.Visibility=Commands.Visibility=Visibility.Visible;Restyle.Visibility=Visible(job.Video);
        Refine.Visibility=Animate.Visibility=Visible(!job.Video);
        Variation.Visibility=Visible(job.Mode=="text-to-image" && !job.PrivateSource && job.Prompt.Length>0);
        ArrangeActions();
        UpdateButtons();
    }
    async Task ShowResult(Job job,CancellationToken token,BitmapSource? source=null){
        BitmapSource? picture=null;
        if(!job.Video){
            try{
                var bytes=await client.PreviewAsync(job.Id,token);
                picture=await Task.Run(()=>Decode(bytes),token);
            }catch(Exception) when(!token.IsCancellationRequested){
                Present(job,null);Heading.Text="Preview unavailable";
                Message("The picture is saved. Use Save as to get a copy.",true);return;
            }
        }
        token.ThrowIfCancellationRequested();
        Present(job,picture,source);
        Message("Saved to Trinity’s output folder. Save as makes an additional copy.");
    }
    async void UseOutput(object sender,RoutedEventArgs e){
        if(busy || displayed==null)return;
        int target=int.Parse((string)((Button)sender).Tag);
        if((target==3)!=displayed.Video)return;
        StoreDraft();
        if(drafts[target].HasEdits && !Confirm("Use this result?",
            $"Replace the source, prompt and settings in {modes[target]}? You can switch back to the previous draft until you replace it again or close Trinity."))return;
        try{await PrepareResult(displayed,target);}catch(Exception ex){Message(Error(ex),true);}
    }
    internal async Task PrepareResult(Job job,int target){
        StoreDraft();
        var entry=job.Renderer=="native"?drafts.GetResult(job.Id):null;
        string local=entry?.Result.File??"";
        var d=drafts[target].Fork();
        d.File=local;d.Origin=local==""?job:null;d.LibrarySource=null;d.SourceStamp=entry?.Stamp;d.Restricted=true;
        d.SourceSize=(job.Width,job.Height);
        d.SourcePreview=job.Id==displayed?.Id && (local!="" || !job.Video)?Output.Source as BitmapSource:null;
        CompareWith(null);
        d.ChangeRenderer(local!=""?3:target==3?1:job.Renderer=="java"?1:job.Renderer=="comfy" && target==1?2:0);
        if(d.Renderer==2)d.Checkpoint=job.Model;
        if(target>=2 && d.Track!=null){d.Track=null;d.Sound=0;}
        d.Strength=target==1?25:target==3?80:35;
        d.Text=target==1?(d.Renderer==1?"Cool moonlight, gentle contrast":job.Prompt):target==3?"Matrix blue":"Slow zoom in";
        d.Seed="";d.Avoid="";
        if(target!=3 && job.Width>0 && job.Height>0){
            double factor=Math.Min(1,(target==2 && local==""?768d:1536d)/Math.Max(job.Width,job.Height));
            if(local!="" && target==2)factor=Math.Min(factor,Math.Sqrt(2073600d/(job.Width*job.Height)));
            int block=target==2 && local==""?32:8;
            string Round(int dim)=>Math.Max(64,(int)(local!=""?Math.Floor(dim*factor/block):Math.Round(dim*factor/block))*block).ToString();
            d.Size=sizes.Length-1;d.Width=Round(job.Width);d.Height=Round(job.Height);
        }
        drafts.Replace(target,d);
        LoadDraft(target);
        ReturnToDraft();
        if(Direct && target>=2)Treatment.Focus();else{Prompt.Focus();Prompt.SelectAll();}
        if(!offscreen)await CheckEngine(false);
        if(mode==target)Message(Direct && target>=2?"Choose an effect and preview it before rendering.":"Source ready. Review the prompt and renderer. Generating makes a new result.");
    }
    async void Vary(object sender,RoutedEventArgs e){
        CloseActions();
        if(busy || displayed is not {Mode:"text-to-image",PrivateSource:false} item)return;
        StoreDraft();
        var draft=drafts[0];
        if(draft.HasEdits && !Confirm("Prepare a variation?",
            "Use the result’s prompt and renderer with a new random seed? This replaces the text-to-image draft. Review the settings before you generate."))return;
        if (item.Renderer == "native"){
            try {
                var recipe = Recipe.From(FindNative(item).Plan);
                PrepareVariation(recipe);
                var target = Current;
                if(!offscreen)await CheckEngine(false);
                if (Current != target || closing || busy) return;
                bool changed = nativeModel?.FileName != recipe.Model;
                Message(changed ? "The model changed. Review Models before generating a variation." :
                    "Settings restored. Generate one new variation with a random seed.", changed);
            } catch (Exception ex) { Message(Error(ex),true); }
            return;
        }
        draft=draft.Fork();
        draft.ChangeRenderer(Math.Max(0,Array.IndexOf(engines,item.Renderer)));
        draft.Text=item.Prompt;draft.Avoid="";draft.Seed="";
        if(item.Renderer=="comfy")draft.Checkpoint=item.Model;
        if(item.Width>0 && item.Height>0){
            draft.Width=item.Width.ToString();draft.Height=item.Height.ToString();draft.Size=sizes.Length-1;
        }
        drafts.Replace(0,draft);
        LoadDraft(0);
        ReturnToDraft();
        if(!offscreen)await CheckEngine(false);
        if(mode==0)Message("Variation ready. Review the current model and settings, then generate a new result.");
    }
    void ReusePrompt(object sender,RoutedEventArgs e){
        CloseActions();
        if(busy || displayed==null)return;
        if(Direct && mode>=2){Message("Switch to an image workflow to reuse a prompt.");return;}
        if((Prompt.Text!="" || Seed.Text!="") && !Confirm("Reuse prompt and seed?","Replace the draft prompt and seed? This keeps the selected source and renderer."))return;
        Prompt.Text=displayed.Prompt;
        if(mode!=3)Seed.Text=displayed.Seed.ToString();
        Prompt.Focus();Message(mode==3?"Prompt copied. Video restyles use source timing.":"Prompt and seed copied to your draft.");
    }
    void OpenUpscale(object? sender,RoutedEventArgs? e){
        if(busy || closing || offscreen)return;
        try{
            var selected=ReferenceEquals(sender,UpscaleResult)?displayed:null;
            var entry=selected?.Renderer=="native"?drafts.GetResult(selected.Id):null;
            var dialog=entry!=null?new UpscaleWindow(client,file:entry.Result.File,expected:entry.Stamp):new UpscaleWindow(client,selected);
            dialog.Owner=this;
            dialog.ShowDialog();
            if(dialog.LibraryCopy is string copy)BrowseFiles(copy);
        }catch(Exception ex){Message(Error(ex),true);}
    }
    async void SaveResult(object? sender,RoutedEventArgs? e){
        if(busy || displayed==null || offscreen)return;
        var job=displayed;
        var save=new SaveFileDialog{Title="Save a copy – Trinity",AddToRecent=false,OverwritePrompt=false,
            Filter=job.Video?"MP4 video|*.mp4":job.Renderer=="native"?"PNG image|*.png":"PNG image|*.png|Mnemosyne project|*.mnem",
            AddExtension=true,FileName="Trinity-"+job.Seed};
        if(save.ShowDialog(this)!=true)return;
        Busy(true);PhaseText("Saving a copy…");
        try{
            if(File.Exists(save.FileName))throw new TrinityException("Choose an unused filename to save a separate copy.");
            if(job.Renderer=="native"){
                if(!Path.GetExtension(save.FileName).Equals(job.Video?".mp4":".png",StringComparison.OrdinalIgnoreCase))
                    throw new TrinityException("Keep the original file extension.");
                var entry=drafts.GetResult(job.Id);
                await MediaCopy.Save(entry.Result.File,save.FileName,operation!.Token,expected:entry.Stamp);
            }else await client.SaveAsync(job.Id,save.FileName,operation!.Token);
            Message("Saved a copy as "+Path.GetFileName(save.FileName));
        }catch(Exception ex){Message(Error(ex),true);}
        finally{Busy(false);}
    }
    bool CanPlayVideo => displayed is { Video:true, Completed:true } ||
        displayed==null && !proof && mode==3 &&
        (Current.Origin is { Video:true, Completed:true } && !Direct ||
         Current.File.EndsWith(".mp4",StringComparison.OrdinalIgnoreCase));

    async void Play(object sender,RoutedEventArgs e){
        if(busy || closing || !CanPlayVideo || offscreen)return;
        var video=displayed ?? Current.Origin;
        Busy(true);PhaseText("Opening your video player…");
        try{
            if(video==null || video.Renderer=="native"){
                var entry=video==null?null:drafts.GetResult(video.Id);
                string path=entry?.Result.File??Current.File;
                using var handle=NativeRender.LockSource(path,entry?.Stamp??Current.ExpectedSource);
                if(video==null){
                    if(Current.LibrarySource!=null)library.Validate(Current.LibrarySource);
                    else if(Current.SourceStamp!=Stamp(path))throw new TrinityException("The video changed. Select it again before playing.");
                }
                Process.Start(new ProcessStartInfo(path){UseShellExecute=true})?.Dispose();
            }else await client.PlayAsync(video.Id,operation!.Token);
            Message("Opened the MP4 in your default player.");}
        catch(Exception ex){Message(Error(ex),true);}
        finally{Busy(false);}
    }
    void InspectPreview(object? sender,RoutedEventArgs? e){
        if(busy || closing || Output.Source is not BitmapSource picture)return;
        CloseActions(false);
        Detail.Open(picture,Original.Source==null?Heading.Text:AfterLabel.Text,Original.Source as BitmapSource,BeforeLabel.Text);
    }
    async void Keys(object sender,KeyEventArgs e){
        if(closing)return;
        if(ShowingSetup){
            if(e.Key==Key.Escape || (e.Key==Key.F6 && !e.IsRepeat)){HideSetup(null,null);e.Handled=true;}
            return;
        }
        if(Detail.Opened){
            if(e.Key==Key.I && Keyboard.Modifiers==ModifierKeys.Control){
                if(!e.IsRepeat)Detail.Close();
                e.Handled=true;
            }else e.Handled=Detail.HandleKey(e.Key);
            return;
        }
        if((e.Key==Key.K && Keyboard.Modifiers==ModifierKeys.Control) || e.Key==Key.F1){
            if(!e.IsRepeat){
                if(Finding)CloseFinder();
                else OpenFinder(null,null);
            }
            e.Handled=true;return;
        }
        if(Finding){
            e.Handled=(e.Key==Key.Enter && e.IsRepeat) || FinderKey(e.Key);
            return;
        }
        if(ActionsOverlay.Visibility==Visibility.Visible){
            if(e.Key==Key.Escape){CloseActions();e.Handled=true;return;}
            if(Keyboard.Modifiers.HasFlag(ModifierKeys.Control) || e.Key==Key.F5)CloseActions();
            else return;
        }
        if(ClosePrompt.Visibility==Visibility.Visible){
            if(e.Key==Key.Escape){DismissExit(this,e);e.Handled=true;}
            else if(Keyboard.Modifiers.HasFlag(ModifierKeys.Control) || e.Key==Key.F5)e.Handled=true;
            return;
        }
        if(Keyboard.Modifiers==ModifierKeys.Control){
            switch(e.Key){
                case Key.I:if(!e.IsRepeat)InspectPreview(null,null);break;
                case Key.D:ShowDraft(null,null);break;
                case Key.Enter:if(!busy)Run(null,null);break;
                case Key.D1:case Key.D2:case Key.D3:case Key.D4:
                    e.Handled=true;await Switch(e.Key-Key.D1);return;
                case Key.O:ChooseSource(null,null);break;
                case Key.L:if(Direct && mode>=2)Treatment.Focus();else Prompt.Focus();break;
                case Key.P:PreviewVideo(null,null);break;
                case Key.R:OpenRecipe(null,null);break;
                case Key.S:SaveResult(null,null);break;
                case Key.T:ToggleStrip(null,null);break;
                case Key.F:OpenCapture(null,null);break;
                case Key.U:OpenUpscale(null,null);break;
                case Key.G:OpenFiles(null,null);break;
                case Key.H:Recent(null,null);break;
                case Key.M:OpenModels(null,null);break;
                default:return;
            }
        }else if(Keyboard.Modifiers==(ModifierKeys.Control|ModifierKeys.Shift) && e.Key==Key.S)SaveRecipe(null,null);
        else if(Keyboard.Modifiers==(ModifierKeys.Control|ModifierKeys.Shift) && e.Key==Key.D)SwapDraft(this,e);
        else if(Keyboard.Modifiers==(ModifierKeys.Control|ModifierKeys.Shift) && e.Key==Key.M && RainButton.IsVisible)ToggleRain(this,e);
        else if(e.Key==Key.F6){if(!e.IsRepeat)OpenSetup(null,null);}
        else if(e.Key==Key.F5)Check(null,null);
        else if(e.Key==Key.Escape && rendering){
            if(e.OriginalSource is ComboBox {IsDropDownOpen:true} ||
                Keyboard.FocusedElement is ComboBoxItem ||
                new[]{Batch,Pixels,Treatment,Sound}.Any(b=>b.IsDropDownOpen))return;
            Run(null,null);
        }
        else return;
        e.Handled=true;
    }
    async void OnClose(object? sender,CancelEventArgs e){
        if(allowClose || offscreen)return;
        e.Cancel=true;
        if(closing)return;
        if(busy){AskToClose();return;}
        closing=true;IsEnabled=false;inspect?.Cancel();
        if(client.OwnsEngine){
            bool stopped=false;
            try{stopped=await client.StopAsync();}catch{}
            if(!stopped && client.OwnsEngine && !Confirm("Keep the engine running?","Another session may be using the engine. Close this window and leave the engine running?")){
                closing=false;IsEnabled=true;return;
            }
        }
        allowClose=true;lifetime.Cancel();client.Dispose();lifetime.Dispose();
        _=Dispatcher.InvokeAsync(Close);
    }
}
