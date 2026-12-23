using System.Diagnostics;
using System.IO;
using System.Runtime.InteropServices;
using System.Windows.Automation;

// A separate MTA process keeps UI Automation calls off the studio's dispatcher.
// Smoke.ps1 launches both programs and enforces a timeout even if a UI provider hangs.
internal sealed partial class DesktopChecks(Process app)
{
    const int TimeoutMs = 6000;
    sealed class CheckFailure(string message) : Exception(message);

    static void Require(bool condition, string message)
    {
        if (!condition) throw new CheckFailure(message);
    }

    [MTAThread]
    static int Main(string[] args)
    {
        try
        {
            if (args.Length is not (3 or 4) || args.Length == 4 && args[3] != "--render-close" ||
                !int.TryParse(args[0], out int pid) ||
                !long.TryParse(args[1], out long start) || !Version.TryParse(args[2], out var version))
                throw new CheckFailure("Run this test through Smoke.ps1.");
            using var app = Process.GetProcessById(pid);
            // Hold the process handle so ExitCode is still available after a fast close.
            _ = app.SafeHandle;
            string expected = Path.GetFullPath(Path.Combine(".runs", $"DesktopCheck-v{version}", $"Trinity-Windows-v{version}.exe"));
            Require(app.StartTime.ToUniversalTime().Ticks == start &&
                expected.Equals(app.MainModule?.FileName, StringComparison.OrdinalIgnoreCase),
                "The test process or its dedicated application folder changed.");
            new DesktopChecks(app).Test(version, args.Length == 4);
            return 0;
        }
        catch (CheckFailure e)
        {
            Console.Error.WriteLine("FAIL " + e.Message);
        }
        catch (Exception e)
        {
            // Do not serialize desktop text, file paths or UI Automation error details.
            var site = new StackTrace(e).GetFrames().Select(f => f.GetMethod())
                .FirstOrDefault(m => m?.DeclaringType == typeof(DesktopChecks));
            Console.Error.WriteLine($"FAIL Unexpected {e.GetType().Name} at {site?.Name} in the desktop test.");
        }
        return 1;
    }

    void Wait(Func<bool> ready, string description, int timeoutMs = TimeoutMs)
    {
        var timer = Stopwatch.StartNew();
        do
        {
            Require(!app.HasExited, "Studio closed while waiting for " + description);
            try { if (ready()) return; }
            catch (ElementNotAvailableException) { } // The window might still be appearing.
            Thread.Sleep(40);
        } while (timer.ElapsedMilliseconds < timeoutMs);
        throw new CheckFailure("Timed out waiting for " + description);
    }

    AutomationElement? Find(AutomationElement window, string id)
    {
        var condition = new PropertyCondition(AutomationElement.AutomationIdProperty, id);
        var control = window.FindFirst(TreeScope.Descendants, condition);
        if (control != null) Require(control.Current.ProcessId == app.Id, "Unexpected owner of " + id);
        return control;
    }

    AutomationElement Element(AutomationElement window, string id)
    {
        AutomationElement? control = null;
        Wait(() => (control = Find(window, id)) != null, id);
        return control!;
    }

    static T Pattern<T>(AutomationElement control, AutomationPattern pattern) where T : class
    {
        if (control.TryGetCurrentPattern(pattern, out object instance) && instance is T result) return result;
        throw new CheckFailure("Expected " + pattern.ProgrammaticName + " on the test control.");
    }

    void Click(AutomationElement window, string id)
    {
        var button = Element(window, id);
        Wait(() => button.Current.IsEnabled, id + " enabled");
        Pattern<InvokePattern>(button, InvokePattern.Pattern).Invoke();
    }

    ValuePattern Editor(AutomationElement window, string id) =>
        Pattern<ValuePattern>(Element(window, id), ValuePattern.Pattern);

    void Enter(AutomationElement window, string id, string value)
    {
        var editor = Editor(window, id);
        editor.SetValue(value);
        Wait(() => editor.Current.Value == value, id + " value");
    }

    void SelectMode(AutomationElement window, int index)
    {
        string id = "Mode" + index;
        Click(window, id);
        Wait(() => Element(window, id).Current.ItemStatus == "Selected", id + " selection");
        Wait(() => Element(window, "Generate").Current.IsEnabled, id + " native renderer");
    }

    ToggleState Toggle(AutomationElement window, string id)
    {
        var check = Pattern<TogglePattern>(Element(window, id), TogglePattern.Pattern);
        var expected = check.Current.ToggleState == ToggleState.On ? ToggleState.Off : ToggleState.On;
        check.Toggle();
        Wait(() => check.Current.ToggleState == expected, id + " change");
        return expected;
    }

    void VerifyToggle(AutomationElement window, string id, ToggleState expected)
    {
        var check = Pattern<TogglePattern>(Element(window, id), TogglePattern.Pattern);
        Require(check.Current.ToggleState == expected, id + " setting was lost.");
    }

    void Reject(AutomationElement window, string message)
    {
        Require(Element(window, "Connection").Current.Name.StartsWith("Native", StringComparison.Ordinal),
            "Expected an isolated native renderer.");
        bool blank = Element(window, "Mode0").Current.ItemStatus == "Selected"
            ? Editor(window, "Prompt").Current.Value.Length == 0
            : Element(window, "PickedFile").Current.Name.StartsWith("Choose ", StringComparison.Ordinal);
        Require(blank, "The draft is populated. Skipping Generate.");
        string before = Element(window, "Status").Current.Name;
        Click(window, "Generate");
        Wait(() =>
        {
            string text = Element(window, "Status").Current.Name;
            return text != before && text.Contains(message, StringComparison.OrdinalIgnoreCase);
        }, "validation of " + message);
        Require(Element(window, "Generate").Current.IsEnabled, "Studio remained busy after invalid input.");
    }

    void Test(Version version, bool renderClose)
    {
        Wait(() => { app.Refresh(); return app.MainWindowHandle != 0; }, "Trinity main window");
        nint handle = app.MainWindowHandle;
        uint thread = GetWindowThreadProcessId(handle, out uint pid);
        Require(thread != 0 && pid == app.Id, "Unexpected window owner.");
        var window = AutomationElement.FromHandle(handle);
        Require(window.Current.ProcessId == app.Id, "Unexpected studio process.");
        Require(window.Current.BoundingRectangle.Right < System.Windows.SystemParameters.VirtualScreenLeft &&
                window.Current.BoundingRectangle.Bottom < System.Windows.SystemParameters.VirtualScreenTop,
                "The test window is on a live display. No controls were used.");
        Wait(() => Element(window, "Generate").Current.IsEnabled, "native renderer startup");
        Require(Element(window, "ReleaseBadge").Current.Name == $"v{version}", "Incorrect release badge.");
        Require(Editor(window, "Prompt").Current.Value == "", "Expected a fresh, empty prompt.");
        Reject(window, "describe");
        Click(window, "NextIdea");
        Wait(() => Element(window, "Welcome").Current.Name == "Cosmic drift", "first example preview");
        Click(window, "PreviousIdea");
        Wait(() => Element(window, "Welcome").Current.Name == "Glass garden", "last example preview");
        Require(Editor(window, "Prompt").Current.Value == "", "Preview changed the draft.");
        Click(window, "CanvasAction");
        Wait(() => Editor(window, "Prompt").Current.Value.Length > 0, "example prompt");
        Require(Editor(window, "Prompt").Current.Value.Contains("fern"), "Expected the previewed prompt.");
        Enter(window, "Prompt", "A lighthouse at sunrise");
        Enter(window, "Seed", "1234");

        Click(window, "FindTools");
        Enter(window, "FindQuery", "animate picture");
        Wait(() => Element(window, "ToolCount").Current.Name == "1 tool", "single matching tool");
        Click(window, "ClearToolQuery");
        Wait(() => Editor(window, "FindQuery").Current.Value.Length == 0, "cleared tool search");
        Click(window, "ExitFinder");
        Click(window, "SetupButton");
        Wait(() => Element(window, "RecheckSetup").Current.IsEnabled, "local setup check");
        Require(Element(window, "MediaState").Current.Name == "Found", "Expected isolated media tools.");
        Click(window, "ExitSetup");
        Require(Editor(window, "Prompt").Current.Value == "A lighthouse at sunrise", "Search modified the draft.");

        SelectMode(window, 1);
        Require(Editor(window, "Prompt").Current.Value == "", "Image editing inherited the creation prompt.");
        Enter(window, "Prompt", "Turn the sky blue");
        Reject(window, "source");
        SelectMode(window, 2);
        var fit = Toggle(window, "Fit");
        Enter(window, "Frames", "48");
        Enter(window, "Fps", "0");
        Wait(() => Element(window, "Duration").Current.Name.Contains("FPS"), "invalid frame rate guidance");
        Enter(window, "Fps", "24");
        Wait(() => Element(window, "Duration").Current.Name.Contains("2 seconds"), "two-second animation");
        Reject(window, "source");
        SelectMode(window, 3);
        var sound = Toggle(window, "OriginalSound");
        Reject(window, "source");
        SelectMode(window, 2);
        VerifyToggle(window, "Fit", fit);
        Require(Editor(window, "Frames").Current.Value == "48" && Editor(window, "Fps").Current.Value == "24",
            "Animation timing was lost.");
        SelectMode(window, 3);
        VerifyToggle(window, "OriginalSound", sound);
        SelectMode(window, 1);
        Require(Editor(window, "Prompt").Current.Value == "Turn the sky blue", "Edit prompt was lost.");
        SelectMode(window, 0);
        Require(Editor(window, "Prompt").Current.Value == "A lighthouse at sunrise", "Creation prompt was lost.");
        Require(Editor(window, "Seed").Current.Value == "1234", "Creation seed was lost.");
        Console.WriteLine("PASS Version, four workflows, example, draft recovery, video options, timing and invalid renders.");

        Dialog(window, thread, "Models", "DoneButton", models =>
        {
            var hint = Element(models, "Hint");
            var original = hint.Current.Name;
            Click(models, "CatalogTab");
            Wait(() => hint.Current.Name != original, "local model catalog");
            Click(models, "LibraryTab");
            Wait(() => hint.Current.Name == original, "local model library");
        });
        Dialog(window, thread, "UpscaleFile", "Dismiss", upscale =>
        {
            Require(Element(upscale, "Browse").Current.IsEnabled && !Element(upscale, "ProcessButton").Current.IsEnabled,
                "Upscale must request a source first.");
        });
        Require(Editor(window, "Prompt").Current.Value == "A lighthouse at sunrise", "A dialog changed the draft.");
        if (renderClose)
        {
            RenderClose(window);
            return;
        }
        Pattern<WindowPattern>(window, WindowPattern.Pattern).Close();
        Require(app.WaitForExit(6000) && app.ExitCode == 0, "Studio did not exit normally.");
        Console.WriteLine("PASS Normal close with zero exit code.");
    }

    void Dialog(AutomationElement main, uint thread, string opener, string dismiss, Action<AutomationElement> exercise)
    {
        // A modal Invoke may synchronously wait for dismissal. Only enumerate this studio's UI thread.
        var show = Task.Run(() => Click(main, opener));
        var owner = (nint)main.Current.NativeWindowHandle;
        AutomationElement? child = null;
        try
        {
            Wait(() =>
            {
                if (show.IsFaulted) show.GetAwaiter().GetResult();
                // Tooltips and WPF popup windows can have the same owner. Resolve the
                // requested, enabled dismissal button before accepting any window.
                var candidates = new List<nint>();
                EnumThreadWindows(thread, (hwnd, _) =>
                {
                    if (GetWindowThreadProcessId(hwnd, out uint pid) == thread && pid == app.Id &&
                        GetWindow(hwnd, 4 /* GW_OWNER */) == owner && IsWindowVisible(hwnd))
                        candidates.Add(hwnd);
                    return true;
                }, 0);
                foreach (var hwnd in candidates)
                {
                    var test = AutomationElement.FromHandle(hwnd);
                    if (test.Current.ProcessId != app.Id || test.Current.ControlType != ControlType.Window) continue;
                    if (Find(test, dismiss) is not { Current.IsEnabled: true }) continue;
                    child = test;
                    return true;
                }
                return false;
            }, opener + " dialog with " + dismiss, 10000);
            exercise(child!);
        }
        finally
        {
            if (!app.HasExited && Find(child ?? main, dismiss) is { Current.IsEnabled: true } close)
                Pattern<InvokePattern>(close, InvokePattern.Pattern).Invoke();
        }
        Wait(() => show.IsCompleted && main.Current.IsEnabled, opener + " dismissal");
        show.GetAwaiter().GetResult();
        Console.WriteLine("PASS " + opener + " dialog and return to studio.");
    }

    delegate bool WindowVisitor(nint hwnd, nint data);
    [DllImport("user32.dll")] static extern uint GetWindowThreadProcessId(nint hwnd, out uint pid);
    [DllImport("user32.dll")] static extern bool EnumThreadWindows(uint thread, WindowVisitor visitor, nint data);
    [DllImport("user32.dll")] static extern nint GetWindow(nint hwnd, uint operation);
    [DllImport("user32.dll")] static extern bool IsWindowVisible(nint hwnd);
}
