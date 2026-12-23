using System.Windows;
using System.Windows.Controls;
using System.Windows.Input;
using TrinityNative.Core;

namespace TrinityNative;

public partial class MainWindow
{
    internal sealed record SetupReport(bool Media,bool Ai,bool Model,bool Upscaler);
    internal Func<CancellationToken,Task<SetupReport>> ProbeSetup { get; set; }=ReadSetup;
    internal Task SetupWork {get;private set;}=Task.CompletedTask;
    CancellationTokenSource? setupCheck;
    IInputElement? beforeSetup;
    bool ShowingSetup=>SetupOverlay.Visibility==Visibility.Visible;

    static Task<SetupReport> ReadSetup(CancellationToken ct)=>Task.Run(()=>{
        var tools=new MediaTools(MediaTools.Installed);
        ct.ThrowIfCancellationRequested();
        var model=new NativeRender().Selected();
        ct.ThrowIfCancellationRequested();
        return new SetupReport(tools.HasVideoTools,tools.HasDiffusion,model!=null,tools.AiInstalled);
    },ct);

    void OpenSetup(object? sender,RoutedEventArgs? e){
        if(busy || closing || ShowingSetup)return;
        CloseActions(false);
        beforeSetup=Keyboard.FocusedElement;
        SetupOverlay.Visibility=Visibility.Visible;
        ExitSetup.Focus();
        CheckSetup(null,null);
    }
    void SetupOutside(object sender,MouseButtonEventArgs e){
        if(e.OriginalSource==SetupOverlay){HideSetup(null,null);e.Handled=true;}
    }
    void HideSetup(object? sender,RoutedEventArgs? e){
        if(!ShowingSetup)return;
        setupCheck?.Cancel();
        setupCheck=null;
        SetupOverlay.Visibility=Visibility.Collapsed;
        if(beforeSetup is UIElement {IsVisible:true,IsEnabled:true} prior)prior.Focus();
        else SetupButton.Focus();
        beforeSetup=null;
    }
    void SetupOpenModels(object sender,RoutedEventArgs e){
        HideSetup(null,null);
        OpenModels(null,null);
    }

    void CheckSetup(object? sender,RoutedEventArgs? e){
        if(ShowingSetup && setupCheck==null)SetupWork=ReadComponentStatus();
    }
    void SetState(TextBlock field,bool found,string yes="Found",string no="Missing"){
        field.Text=found?yes:no;
        field.Foreground=ColorOf(found?"Ice":"Warn");
    }
    async Task ReadComponentStatus(){
        using var owner=CancellationTokenSource.CreateLinkedTokenSource(lifetime.Token);
        setupCheck=owner;
        RecheckSetup.IsEnabled=false;
        SetupTitle.Text="Checking this installation…";
        SetupAdvice.Text="Looking for local media tools, the image engine and a selected model.";
        foreach(var field in new[]{MediaState,AiState,ModelState,UpscaleState}){
            field.Text="…";field.Foreground=ColorOf("Soft");
        }
        try{
            var state=await ProbeSetup(owner.Token);
            if(setupCheck!=owner || owner.IsCancellationRequested)return;
            SetState(MediaState,state.Media);
            SetState(AiState,state.Ai);
            SetState(ModelState,state.Model,"Selected","Choose");
            SetState(UpscaleState,state.Upscaler);
            (SetupTitle.Text,SetupAdvice.Text)=state switch{
                {Media:false}=>("Video tools needed","Follow Set up rendering in the source guide to prepare FFmpeg and FFprobe. Restart Trinity after moving tools."),
                {Ai:false}=>("Video tools found","You can use camera moves and color grades. Follow the setup guide to install the local image engine before adding models."),
                {Model:false}=>("Choose an image model","Open Models to select an installed SD 1.5 checkpoint. Video tools work without an image model."),
                _=>("Picture and video tools found","Try a 512 × 512 picture first. Trinity checks the files it uses when rendering.")
            };
        }catch(OperationCanceledException) when(owner.IsCancellationRequested){}
        catch(Exception){
            if(setupCheck!=owner || owner.IsCancellationRequested)return;
            SetupTitle.Text="Could not check local files";
            SetupAdvice.Text="Close any editor using the models folder, then check again. Files → Folders shows which installation is active.";
            foreach(var field in new[]{MediaState,AiState,ModelState,UpscaleState})field.Text="Unknown";
        }finally{
            if(setupCheck==owner){
                setupCheck=null;
                RecheckSetup.IsEnabled=true;
            }
        }
    }
}
