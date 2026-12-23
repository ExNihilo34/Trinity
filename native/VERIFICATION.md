# Trinity Native verification

The [current record](../PROGRESS.md) and [checklist](CHECKLIST.md) track v3. The [Windows desktop check](checks/Desktop/README.md) uses the running executable. See the [changelog](CHANGELOG.md) for changes by version.

## Historical v2.0.0 baseline

Development and review ran on Windows 11 x64 with .NET 10 and an RTX 4060. Checks used synthetic inputs and isolated output folders. Five local source checkpoints cover the core renderer, integrated studio, batches and recipes, clip preview and capture, then packaging and review. Intermediate ZIPs and binaries are excluded from source control.

## Evidence

| Check | Observed |
| --- | --- |
| Native generation | Installed SD 1.5 produced a 512 × 320 image, a 360 × 248 refinement and a 1024 × 832 two-pass render. The source digest stayed unchanged. |
| Integrated studio | A two-picture batch used seeds 240 and 241. A private edit displayed the comparison. Direct animation, grading, clip preview, thumbnail controls and source change detection passed. |
| Video | Five moves and five grades passed on short fixtures. Probed frame count, duration, expected audio and image dimensions. Captured a PNG, rejected an out-of-range time, checked a rapid seek to the end and saved to a test library. |
| Cancellation | An initial cancellation left a small staged MP4 while Windows released a handle. Bounded retries were added. Repeated cancellation tests left the two earlier completed clips and no work directory. |
| Recipes | All four modes round-tripped. Unknown and duplicate fields, invalid model names, oversized input and attempts to replace an existing file were rejected. Reopened a zero-seed recipe in the desktop form. |
| Upscale | Tested 2× and 4×, transparency, 16-bit images, rotated MP4, audio, cancellation, Real-ESRGAN and a short 7680 × 4320 output. |
| Library and models | Imports, safe copying, filtering, labels, favorites, changed paths, download source restrictions, locking, selection and removal guards passed. Hard-link checks passed outside the restricted sandbox. Windows could not create the optional symbolic-link fixture. |
| Desktop | Offscreen WPF checks cover compact through ultrawide layouts, four workflow drafts, source reuse, comparison, gallery, models, safe export and rendering actions. The screenshots are controlled offscreen captures. |
| Service | The simulated client suite handled 64 local requests. A separate loopback 2.81 instance rendered all four Java workflows, reused files and exported a project. |
| Companion | Isolated loopback checks covered origin and revision handling, a real Java render and both enlargement sizes. Offline touch tests used simulated responses at four widths. |
| Setup | Copied and verified local FFmpeg and FFprobe into an isolated release folder, then repeated verification and setup. |

## Repeat the checks

Run in the native source directory in PowerShell. The standard build tests offline behavior. The remaining commands need the installed tools or services indicated in the guides. The model tests use the selected checkpoint and GPU. Use an SD 1.5 model. A standalone source build needs the installed tools discoverable from the test executable or standard local installation.

```powershell
.\windows\Build.ps1
.\mobile\Build.ps1
dotnet run --project checks/Native -c Release -- --media --ai --large
dotnet run --project windows/tests/Layout -c Release -- "$PWD\windows\.build\qa" --media --ai
dotnet run --project checks/Upscale -c Release -- --large --ai
dotnet run --project checks/Live -c Release -- --run
.\mobile\Check.ps1
node mobile/Check-Web.cjs
```

The last command needs Playwright and Chrome. The desktop does not depend on either. See the [companion guide](mobile/README.md) for its boundaries.

## Remaining limits

No physical phone or Mac session, external helper, live ComfyUI server, new public model download, clean-machine online installation, full-length production movie or screen-reader certification was exercised. Native motion applies a camera transform to a still. Native grading adjusts color. Neither synthesizes independent motion inside a scene. A saved seed does not guarantee identical results on different hardware. Use trusted local media and checkpoints.
