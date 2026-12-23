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
    [DllImport("dwmapi.dll")]
    static extern int DwmSetWindowAttribute(nint window,int attribute,ref int value,int size);
}
