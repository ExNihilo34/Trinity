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

The launcher checks the build identity, stages a separate copy in `.runs\DesktopApp-vX.Y.Z` and builds the test driver in `.runs\desktop`. Run one check at a time. Windows may briefly show Trinity. The driver checks the process ID, start time and executable path. It invokes controls through Windows UI Automation. The launcher sets a 30-second deadline for the interaction and closes only the two processes it launched.

The check exercises the release badge, example, four workflow buttons, draft prompts, seed, video settings, duration feedback, invalid render attempts, model library and catalog tabs, upscale dialog and normal exit. It uses synthetic text. It skips the machine's media catalog, system file pickers, downloads, actual renders, external services, screenshots and global input.
