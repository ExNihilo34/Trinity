using System.Runtime.InteropServices;
using System.Windows;
using System.Windows.Interop;

[assembly:System.Runtime.CompilerServices.InternalsVisibleTo("TrinityOffscreen")]
namespace TrinityNative;

public partial class App:Application
{
    internal bool LayoutOnly {get;init;}
    protected override void OnStartup(StartupEventArgs e){
        // Asynchronous offscreen layout tests pump the dispatcher to finish previews.
        // WPF posts startup to the same queue. Skip window creation and all service calls.
        if(LayoutOnly)return;
        base.OnStartup(e);
        // Keep automated desktop checks away from the user's keyboard and monitors.
        // This changes only initial window placement, never the render or validation path.
        backgroundCheck=e.Args.Contains("--background-check");
        var window=new MainWindow {
            StartEngineOnOpen=e.Args.Contains("--start-engine"),
            SkipInitialConnection=e.Args.Contains("--no-connect")
        };
        window.SourceInitialized+=(_,_)=>{
            int dark=1;
            DwmSetWindowAttribute(new WindowInteropHelper(window).Handle,20,ref dark,sizeof(int));
        };
        window.Show();
    }
    static bool backgroundCheck;
    internal static void PlaceCheckWindow(Window window){
        if(!backgroundCheck)return;
        window.WindowStartupLocation=WindowStartupLocation.Manual;
        window.ShowActivated=false;
        window.Left=SystemParameters.VirtualScreenLeft - 4096;
        window.Top=SystemParameters.VirtualScreenTop - 4096;
        // UI Automation uses native control patterns. Do not accept foreground typing
        // or redirect keyboard focus away from another app during a background check.
        window.PreviewGotKeyboardFocus+=(_,e)=>e.Handled=true;
        window.PreviewTextInput+=(_,e)=>e.Handled=true;
    }
    [DllImport("dwmapi.dll")]
    static extern int DwmSetWindowAttribute(nint window,int attribute,ref int value,int size);
}
