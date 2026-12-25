# Trinity

Trinity makes and edits pictures and short videos on your own Windows PC. Nothing you type or make leaves it, unless you pair your own phone.

![Trinity showing a finished picture edit](docs/edit.png)

| | |
| --- | --- |
| **Create** | Describe a picture, pick a look and a shape, and watch it appear step by step. Make up to eight at once and compare them side by side. |
| **Edit** | Change a whole picture with words, or paint the part that should change. Everything outside the paint stays exactly as it was. |
| **Animate** | Glide a camera across a picture, loop it and add music. |
| **Color** | Give a video a new look, steady it and keep or replace its sound. |
| **Gallery** | Find, compare, name, reuse and recycle everything you made, one at a time or several together. |
| **Enlarge and Frames** | Make a file 2 or 4 times bigger, or save one moment of a video as a picture. |

New here? Read [Start here](docs/START-HERE.md). What changed is in the [changelog](CHANGELOG.md). To use Trinity from an iPhone, see [Phone link](docs/PHONE.md).

## What it needs

- Windows 11 on a 64-bit PC with the .NET 10 [desktop and ASP.NET Core runtimes](https://dotnet.microsoft.com/download/dotnet/10.0) or newer
- FFmpeg 9.1, the stable-diffusion.cpp picture engine and at least one Stable Diffusion 1.5 model. Trinity finds the copies that Trinity 2.81 installed in `%LOCALAPPDATA%\Programs\Oracle`. They are not in this repository.
- A graphics card with 4 GB of memory or more is best. Without one, pictures take much longer.

**Settings → Check now** shows what was found and what is missing. Trinity compares each tool with a known fingerprint before running it.

## Build it

```powershell
pwsh ./Build.ps1 -Test
```

`-Test` runs every offline check. Add `-Render` to also make real pictures and videos. The project has no package dependencies. [Design notes](docs/DESIGN.md) explain how the parts fit together.

## Folders

- `studio` is the app. `Engine` holds everything that touches files and tools, and never touches the screen.
- `checks` are the tests.
- `legacy-java` is the earlier Java edition with its Mac helper and web workspace, kept for reference.
