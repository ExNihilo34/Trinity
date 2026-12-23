# Trinity Native v3.0.10

A Windows image and video studio with a native WPF interface. Write a prompt, refine a picture, animate a still or grade a clip. Everything in **Native** renders on the PC. No embedded browser, Java service, remote account or model subscription is involved in this path.

![Trinity Native on Windows](examples/Trinity-Windows-v3.0.0-native-1360.png)

[First picture](START%20HERE.md) · [Desktop guide](windows/README.md) · [Design and sources](DESIGN-RESEARCH.md) · [Checks and limitations](VERIFICATION.md)

## What changed

The rebuilt studio separates your draft from the current render and from the result on screen. You can edit your next prompt while the current image renders. Use **Back to draft** to return to your source. The [changelog](CHANGELOG.md) and [test inventory](CHECKLIST.md) explain the changes.

| Area | Native v3 |
| --- | --- |
| Canvas | Blue Matrix rain, pause control, keyboard workflow switching and a live summary |
| Pictures | Direct SD 1.5 generation and refinement, one to four variations, selectable framing, explicit seeds |
| Motion | Five camera choices, adjustable duration, start and end comparison |
| Color | Five grades with a first-frame preview, source timing and optional audio |
| Reuse | Recent thumbnails, portable result recipes and full-size frame extraction |
| Storage | Checked outputs in Files, new filenames, local favorites, labels and copies |
| Compatibility | Optional Trinity 2.81 routes and the separate [Companion](mobile/README.md) |

[Variations](examples/Trinity-Windows-v2.0.0-batch-1440.png) · [Compare a grade](examples/Trinity-Windows-v2.0.0-grade-proof-1360.png) · [Frame selection](examples/Trinity-Windows-v2.0.0-frame-910.png)

## Build on Windows 11 x64

Use PowerShell 7.4+ and the .NET 10 SDK with Windows Desktop and ASP.NET Core targeting packs. There are no third-party NuGet dependencies. From the folder containing this README run

```powershell
.\Package.ps1
```

This runs the offline checks, builds the desktop app and companion, writes both to `../releases/Trinity-Native-v3.0.10`, and verifies SHA-256 for every file inside three ZIPs in `../Backups/Trinity-Native-v3.0.10`. To repeat without replacing an older build use `-Destination D:\Builds\FreshFolder`. Build just the desktop with `.\windows\Build.ps1`. The framework-dependent executables require the respective .NET 10 runtimes.

## Set up rendering

**Existing 2.81 installation** — Keep the Windows app folder together. Trinity checks beside it, then under `%LOCALAPPDATA%\Programs\Oracle`. If the tools and model are there, skip the rest of setup. The native path uses the tools directly. Closing the studio releases its verified FFmpeg and FFprobe handles.

**Fresh machine** — Use the complete GitHub checkout. From this folder run the commands below after packaging. The first command runs the parent project's [dependency restore](../RESTORE.md), which also fetches the parent Java libraries. If you already have the two exact FFmpeg 9.1 essentials executables, skip that step and use `-MediaSource` with their local folder. Newer builds have different hashes and will be rejected.

```powershell
..\Restore-Dependencies.ps1
.\Prepare-Tools.ps1 -InstallAI
.\Prepare-Tools.ps1 -VerifyOnly
```

`-InstallAI` opts into a substantial download through the parent project's pinned [installer](../Install-LocalAI.ps1), including stable-diffusion.cpp for Vulkan and the SD 1.5 checkpoint. Review upstream licenses before use. Omit the switch for media-only processing. Supply `-ReleaseFolder` if you packaged elsewhere. VerifyOnly checks the two media executables. The desktop verifies the local image runner and model at render time. The optional Real-ESRGAN model must be provided separately.

The sibling folders below retain compatibility with existing file libraries. A Java runtime is optional for this layout.

```text
Trinity-Native-v3.0.10/
  Trinity-Windows-v3.0.10/Trinity-Windows-v3.0.10.exe
  Trinity-v2.81.0/bin/{ffmpeg.exe,ffprobe.exe}
  Trinity-v2.81.0/output/
  java-tools/trinity-ai/engine/sd-cli.exe   (with matching DLLs)
  java-tools/trinity-ai/models/             (SD 1.5 safetensors)
  java-tools/trinity-ai/upscalers/          (optional RealESRGAN_x4plus.pth)
```

The legacy service choices and Companion require an existing matching Trinity **2.81.0** installation. The Java 2.80 source in the parent tree does not supply this service version. The Companion runs separately, only when explicitly launched. The native desktop does not host its pages. No models, runtime binaries, personal media or live configuration are distributed in the source.
