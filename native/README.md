# Trinity Native v3.4.0

A Windows image and video studio with a native WPF interface. Write a prompt, refine a picture, animate a still or grade a clip. Everything in **Native** renders on the PC. No embedded browser, Java service, remote account or model subscription is involved in this path.

![Trinity Native on Windows](examples/Trinity-Windows-v3.4.0-native-1360.png)

[First picture](START%20HERE.md) · [Desktop guide](windows/README.md) · [Design and sources](DESIGN-RESEARCH.md) · [Checks and limitations](VERIFICATION.md)

## What changed

The rebuilt studio separates your draft from the current render and from the result on screen. You can edit your next prompt while the current image renders. Use **Back to draft** to return to your source. The [changelog](CHANGELOG.md) and [test inventory](CHECKLIST.md) explain the changes.

| Area | Native v3 |
| --- | --- |
| Canvas | Blue Matrix rain, motion controls, four prompt previews, keyboard navigation and a live summary |
| Finding your way | Search for a tool with Ctrl+K, check Native setup with F6 and find active folders through Files |
| Pictures | Direct SD 1.5 generation and refinement, one to four variations, selectable framing, explicit seeds |
| Motion | Five camera choices, adjustable duration, start and end comparison |
| Color | Five grades with a first-frame preview, source timing and optional audio |
| Reuse | Recent thumbnails, portable result recipes and full-size frame extraction |
| Storage | Searchable Files, zoomable previews, local favorites, labels and copies |
| Compatibility | Optional Trinity 2.81 routes and the separate [Companion](mobile/README.md) |

[Variations](examples/Trinity-Windows-v3.4.0-batch-1440.png) · [Compare a grade](examples/Trinity-Windows-v3.4.0-grade-proof-1360.png) · [Frame selection](examples/Trinity-Windows-v3.4.0-frame-910.png)

## Build on Windows 11 x64

For a new PC, start with a **full GitHub checkout** in a writable folder on a local drive. The source ZIP contains just the native project. The setup scripts for a fresh installation live one level above it in the full checkout.

Use PowerShell 7.4+ and the .NET 10 SDK with Windows Desktop and ASP.NET Core targeting packs. There are no third-party NuGet dependencies. Open PowerShell in the `native` folder containing this README and run

```powershell
.\Package.ps1
```

This runs the standard offline checks and builds the desktop app and Companion in `../releases/Trinity-Native-v3.4.0`. It verifies every file inside three ZIPs in `../Backups/Trinity-Native-v3.4.0` using SHA-256. These archives cover the apps and [listed native source files](SOURCE-FILES.md). Keep a separate backup of your own work.

Packaging stops if either version folder exists. To keep an earlier build, run `.\Package.ps1 -Destination D:\Builds\FreshFolder` with a new local folder of your choice. For a desktop-only development build use `.\windows\Build.ps1`. Running the desktop requires the x64 .NET 10 Desktop Runtime. The optional Companion requires the x64 ASP.NET Core 10 runtime.

## Set up rendering

### Keep an existing installation

If Trinity 2.81 already has your tools, models and library, leave them in place and skip the setup commands below. Keep the Windows app folder together. The native renderer uses the tools directly. You can keep Java closed.

Trinity chooses **one installation folder** when it starts. It looks beside the Windows app folder first, then under `%LOCALAPPDATA%\Programs\Oracle`. Either a `Trinity-v2.81.0` folder containing the matching Java archive or a pair of FFmpeg and FFprobe executables in its `bin` folder can determine that choice. If neither location qualifies, Trinity uses the folder beside the app.

Adding just the media tools beside the app can therefore hide models, earlier results and the Java service launcher from another installation. The originals stay in place. If your library looks empty after setup, close Trinity and reopen the earlier app with its original folders. **F5** checks the current location. Restart Trinity to detect a change of location.

### Prepare a fresh installation

Use a newly packaged release and an ordinary local folder without links. Close Trinity first to release its FFmpeg and FFprobe files. Set up the image engine **before downloading or importing a model**. Those actions can create `java-tools`, and the installer refuses to change an existing `java-tools` folder. If one already exists or installation was interrupted, preserve it and package to a fresh destination.

Choose how to get the media tools. If you already have both exact FFmpeg 9.1 essentials executables, supply their folder with `-MediaSource` on the preparation command below. Otherwise, run the parent project's [dependency restore](../RESTORE.md) from the `native` folder. This step downloads the media tools and the parent project's Java libraries.

```powershell
..\Restore-Dependencies.ps1
```

For **pictures and video**, review the model and engine licenses, then run the following commands. The `-InstallAI` switch starts a large download through the parent project's [installer](../Install-LocalAI.ps1), including stable-diffusion.cpp for Vulkan and an SD 1.5 checkpoint. For **video, frame extraction and Lanczos enlargement only**, omit `-InstallAI`. Preparation with local media tools and no AI switch needs no download.

```powershell
.\Prepare-Tools.ps1 -InstallAI
.\Prepare-Tools.ps1 -VerifyOnly
```

If you used a custom destination, include `-ReleaseFolder` on both commands. This example prepares media tools only, using local files in `D:\Tools\bin` and the custom destination above.

```powershell
$release = 'D:\Builds\FreshFolder\releases\Trinity-Native-v3.4.0'
.\Prepare-Tools.ps1 -ReleaseFolder $release -MediaSource 'D:\Tools\bin'
.\Prepare-Tools.ps1 -ReleaseFolder $release -VerifyOnly
```

Preparation copies missing media tools and leaves existing files in place. A different build fails the checksum check. Keep the original files safe and use the exact versions in a fresh release folder. **VerifyOnly checks just FFmpeg and FFprobe.** The desktop verifies the local image engine and selected model when you render. The optional Real-ESRGAN model must be provided separately.

The sibling folders below retain compatibility with existing file libraries. A Java runtime is optional for this layout.

```text
Trinity-Native-v3.4.0/
  Trinity-Windows-v3.4.0/Trinity-Windows-v3.4.0.exe
  Trinity-v2.81.0/bin/{ffmpeg.exe,ffprobe.exe}
  Trinity-v2.81.0/output/
  java-tools/trinity-ai/engine/sd-cli.exe   (with matching DLLs)
  java-tools/trinity-ai/models/             (SD 1.5 safetensors)
  java-tools/trinity-ai/upscalers/          (optional RealESRGAN_x4plus.pth)
```

Open the [first picture guide](START%20HERE.md) to try the packaged app. For a media-only installation, choose **Image to video** and preview a camera move on a test picture.

The legacy service choices and Companion require an existing matching Trinity **2.81.0** installation. The parent tree contains Java 2.80 source. The Companion runs separately, only when explicitly launched. The native desktop does not host its pages. Keep models, runtime binaries, personal media and live configuration outside the source tree.
