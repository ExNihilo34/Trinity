using System.Diagnostics;
using System.IO;
using System.Windows;

namespace Trinity;

public partial class App : Application
{
    /// <summary>Tests open their own window with their own folders, so the normal one must not appear.</summary>
    internal static bool UnderTest { get; set; }

    protected override void OnStartup(StartupEventArgs e)
    {
        base.OnStartup(e);
        if (UnderTest) return;
        // One bad click should not lose a running render or an unfinished description.
        DispatcherUnhandledException += (_, x) =>
        {
            Debug.WriteLine(x.Exception);
            if (MainWindow is not MainWindow { IsLoaded: true } window) return;
            x.Handled = true;
            window.Toast("Something unexpected went wrong. Your files are unchanged.", true);
        };
        string? Value(string name)
        {
            int at = Array.IndexOf(e.Args, name);
            return at >= 0 && at + 1 < e.Args.Length && Path.IsPathFullyQualified(e.Args[at + 1]) ? e.Args[at + 1] : null;
        }
        // Both options exist so a test never touches real preferences or results.
        MainWindow = new MainWindow(new Studio(Value("--data"), Value("--library")));
        MainWindow.Show();
    }
}
