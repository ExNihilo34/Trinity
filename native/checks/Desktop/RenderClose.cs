using System.IO;
using System.Windows.Automation;

internal sealed partial class DesktopChecks
{
    // Only observe job names in the isolated fixture. Never remove output or visit other jobs.
    static readonly string Output = Path.GetFullPath(Path.Combine(".runs", "Trinity-v2.81.0", "output"));

    static HashSet<string> WorkFolders()
    {
        if (!Directory.Exists(Output)) return [];
        Require(!File.GetAttributes(Output).HasFlag(FileAttributes.ReparsePoint), "Unexpected output link.");
        return Directory.EnumerateDirectories(Output, ".work-*").ToHashSet(StringComparer.OrdinalIgnoreCase);
    }

    bool Shown(AutomationElement window, string id) =>
        Find(window, id) is { } button && !button.Current.IsOffscreen && button.Current.IsEnabled;

    void AskToClose(AutomationElement window)
    {
        Pattern<WindowPattern>(window, WindowPattern.Pattern).Close();
        Wait(() => Shown(window, "ContinueWork") && Shown(window, "CancelAndClose"), "both close choices");
        Require(Element(window, "ContinueWork").Current.Name == "Keep working" &&
            Element(window, "CancelAndClose").Current.Name == "Cancel and close" &&
            !Element(window, "Generate").Current.IsEnabled, "Unexpected close actions or unlocked editor.");
    }

    void CheckActive(AutomationElement window, string folder)
    {
        Require(Directory.Exists(folder) && !Element(window, "Mode0").Current.IsEnabled &&
            Element(window, "Generate").Current.IsEnabled &&
            Element(window, "PhaseDetail").Current.Name.Contains("80 steps"),
            "The 80-step render ended unexpectedly.");
        string time = Element(window, "Elapsed").Current.Name;
        Wait(() => Element(window, "Elapsed").Current.Name != time, "an active render clock");
        Require(Directory.Exists(folder) && Element(window, "PhaseDetail").Current.Name.Contains("80 steps"),
            "The job changed while the render clock was running.");
    }

    void RenderClose(AutomationElement window)
    {
        Require(Element(window, "Connection").Current.Name.StartsWith("Native", StringComparison.Ordinal) &&
            Element(window, "Mode0").Current.ItemStatus == "Selected",
            "Use the native text-to-image renderer for this check.");
        Click(window, "AdvancedToggle");
        Enter(window, "Steps", "80");
        var baseline = WorkFolders();
        Click(window, "Generate");
        try
        {
            Wait(() => Find(window, "PhaseDetail")?.Current.Name.Contains("80 steps") == true,
                "the local image rendering phase", 30000);
            var jobs = WorkFolders();
            jobs.ExceptWith(baseline);
            Require(jobs.Count == 1, "Expected one new test job. Run this test alone.");
            string folder = jobs.Single();
            string id = Path.GetFileName(folder)[".work-".Length..];
            Require(Guid.TryParseExact(id, "N", out _), "Unexpected scratch folder name.");
            CheckActive(window, folder);
            AskToClose(window);
            Click(window, "ContinueWork");
            Wait(() => !Shown(window, "ContinueWork") && !Shown(window, "CancelAndClose") &&
                Element(window, "Generate").Current.IsEnabled, "close prompt dismissal");
            CheckActive(window, folder);
            Console.WriteLine("PASS Declining close kept the same local render active.");
            AskToClose(window);
            Click(window, "CancelAndClose");
            Require(app.WaitForExit(15000), "Trinity did not finish cancelling within 15 seconds.");
            Require(app.ExitCode == 0, $"Trinity exited with status {app.ExitCode} after cancellation.");
            Require(!WorkFolders().Contains(folder) &&
                !Directory.EnumerateFileSystemEntries(Output, $"Trinity-{id}-*").Any(),
                "Cancelled job left work or published output. Preserved for inspection.");
            Console.WriteLine("PASS Confirmed cancellation, normal exit and no remaining output from this job.");
        }
        catch
        {
            // A failed assertion never licenses killing a process or deleting a job.
            // Use only this test window's close confirmation if it is still available.
            try
            {
                if (!app.HasExited && !Shown(window, "CancelAndClose"))
                    Pattern<WindowPattern>(window, WindowPattern.Pattern).Close();
                if (!app.HasExited && Shown(window, "CancelAndClose")) Click(window, "CancelAndClose");
                app.WaitForExit(5000);
            }
            catch (Exception) { Console.Error.WriteLine("The test window could not be closed through its controls."); }
            throw;
        }
    }
}
