# Trinity Native verification

For v3, see the [current record in the full checkout](../PROGRESS.md), [checklist](CHECKLIST.md) and [changelog](CHANGELOG.md). The source ZIP contains the native project only. The [Windows desktop check](checks/Desktop/README.md) uses the running executable.

## Current v3.4.0 candidate

- The packaged Windows check opened a separate studio with local test tools. It browsed examples in both directions, inserted the previewed prompt, searched for tools, checked setup and exercised all four workflow forms. It also checked Models, Upscale, normal exit and closing during local generation.
- The offscreen suite uses actual WPF controls. It checks the four example texts at five sizes, wraps in both directions, preserves a draft after a declined replacement and removes example controls from source workflows. The main navigation suite covers thirteen resizes up to 3440 × 1440.
- File and rendering checks use controlled material. The personal library was left in place. Compatibility with every existing personal project, physical device and external service remains unverified. Keep the previous release until your own projects open correctly.
- Screenshots show test sessions. The controls are native Windows controls. A setup check reports files it finds. A successful render is a separate check.

## Historical v2.0.0 baseline

Development and review ran on Windows 11 x64 with .NET 10 and an RTX 4060. Checks used synthetic inputs and isolated output folders. Five local source checkpoints cover the core renderer, integrated studio, batches and recipes, clip preview and capture, then packaging and review. Intermediate ZIPs and binaries are excluded from source control.

### Historical observations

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

Use PowerShell 7.4 or later in the `native` source folder with the [build prerequisites](README.md#build-on-windows-11-x64) already installed. Use a separate test workspace with synthetic media. Keep private files, credentials and personal prompts out of it. Run one check at a time. Record any skipped checks separately.

### Standard offline build

The Windows script runs the client, library, model, download, native logic and offscreen desktop checks. The Companion script builds its app. These steps require no model downloads or running Java service.

```powershell
.\windows\Build.ps1
.\mobile\Build.ps1
```

### Optional model checks without downloads

Allow 5 GB of free temporary space. These commands use generated files for model transfer, verification and recovery.

```powershell
dotnet run --project checks/ModelLibrary -c Release --no-restore -- --synthetic
dotnet run --project windows/tests/Layout -c Release --no-restore -- "$PWD\windows\.build\qa" --large
```

### Optional rendering checks

Run these only with the required tools already installed. A test program checks beside its **own** executable folder, then under `%LOCALAPPDATA%\Programs\Oracle`. It will not find tools in an unrelated packaged release folder.

If you prepared the media tools inside the packaged release, close the app and run `.\Prepare-Tools.ps1 -VerifyOnly` from the source folder. For a custom destination, use the [example with a release path](README.md#prepare-a-fresh-installation). This checks only FFmpeg and FFprobe. For a release using an existing 2.81 installation, skip this script. Open the packaged app to try the [first picture or video](START%20HERE.md) with synthetic inputs.

The commands below exercise the full rendering options. Native and Layout use the selected SD 1.5 checkpoint and GPU for `--ai`. Upscale uses the separate Real-ESRGAN model for `--ai`. For media tools alone, omit `--ai` on all three commands. On the Native command, also omit `--large` for media alone. On Upscale, `--large` tests a short 8K export and a 16-bit image. The tests can leave generated files in the Windows temporary folder and screenshots in `windows\.build\qa`.

```powershell
dotnet run --project checks/Native -c Release -- --media --ai --large
dotnet run --project windows/tests/Layout -c Release --no-restore -- "$PWD\windows\.build\qa" --media --ai
dotnet run --project checks/Upscale -c Release -- --large --ai
```

### Optional desktop and service checks

For a running desktop test, follow the [Windows desktop guide](checks/Desktop/README.md). It requires an isolated workspace with its own test tools and model.

The next two commands start separate local test processes and require an existing matching Trinity **2.81.0** installation. See the [Java test guide](checks/Live/README.md) for disk space, test ports and the optional GPU check. The Companion check uses a local connection and skips Tailscale device selection.

```powershell
dotnet run --project checks/Live -c Release -- --run
.\mobile\Check.ps1
```

The separate Companion interface check uses simulated responses. Run it only if Node.js, Playwright and Chrome are already installed.

```powershell
node mobile/Check-Web.cjs
```

The native desktop works independently of these optional tools. See the [Companion guide](mobile/README.md) for its boundaries.

## Limits of the historical checks

No physical phone or Mac session, external helper, live ComfyUI server, new public model download, clean-machine online installation, full-length production movie or screen-reader certification was exercised. Native motion applies a camera transform to a still. Native grading adjusts color. Neither synthesizes independent motion inside a scene. A saved seed does not guarantee identical results on different hardware. Use trusted local media and checkpoints.
