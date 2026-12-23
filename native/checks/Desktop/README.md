# Windows desktop check

Run from the native folder on an interactive Windows desktop with PowerShell 7.4 or later and the .NET 10 SDK. Use an isolated test workspace. Keep the entire `.runs` folder out of Git. For a direct checkout it belongs at the repository root. For a nested `.trinity-upstream` checkout it belongs beside that checkout.

Prepare these local fixtures in `.runs` before starting.

- `Trinity-v2.81.0\bin` with verified FFmpeg and FFprobe executables
- `java-tools\trinity-ai\engine` with the verified image engine
- `java-tools\trinity-ai\models` with one supported, usable test model

Use only trusted test files. The script downloads nothing. The fixtures let Trinity recognize the native renderer without using another installation. No Java service is started.

```powershell
dotnet build .\windows\tests\Layout -c Release
& .\checks\Desktop\Smoke.ps1
```

By default the script reads the versioned assembly name from the Windows project. Use `-AppName` with the assembly name without the extension to select an existing Layout build. Alternatively, use `-Executable` with the path to a trusted framework-dependent Windows build inside this project. Its matching DLL, runtimeconfig and deps files must be beside it.

The launcher checks the build identity, stages a separate copy in `.runs\DesktopCheck-vX.Y.Z` and builds the test driver in `.runs\desktop`. Run one check at a time. The launcher passes --background-check to place the real windows beyond the monitors without activating them. The driver checks the main window location before doing anything. The driver checks the process ID, start time and executable path. It invokes controls through Windows UI Automation. The launcher allows 30 seconds for the basic check. It never forces a process to exit. If a process remains open, the script warns you and keeps its temporary files.

The basic check exercises the release badge, example previews and insertion, tool search, setup status, four workflow buttons, draft prompts, seed, video settings, duration feedback, invalid render attempts, model library and catalog tabs, upscale dialog and normal exit. It uses synthetic text and skips actual renders. Neither check opens the machine's media catalog, invokes system file pickers, downloads files, uses external services, captures screenshots or sends global input.

## Optional cancellation check

Run this once the native engine and model are verified. Allow up to 70 seconds and reserve the isolated output directory for this check.

```powershell
& .\checks\Desktop\Smoke.ps1 -RenderClose
```

After the same controls and dialogs, this starts a real local 80-step image render. It requests close, chooses Keep working and checks the render timer advances on the same job. It then requests close again and chooses Cancel and close. It requires exit code zero and checks that Trinity left no scratch directory or published file for the test job. The driver never deletes render output.
