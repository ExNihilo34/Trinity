# Design notes

## Shape

`Engine` turns an immutable `RenderPlan` into one finished file. It knows nothing about the screen. `Shell` holds the queue, drafts, history and preferences. `Pages` and `Controls` draw them. A page never starts a tool by itself.

## Rules

- **Originals are read-only.** A source is locked while it is used, and a file that changed since it was chosen is refused.
- **A result gets its name last.** Work happens in a hidden folder. A file moves to the gallery only after its size, length and sound have been checked.
- **Only known tools run.** FFmpeg, FFprobe, the picture engine and Real-ESRGAN are compared with fixed SHA-256 fingerprints. A model is compared once, then held open so it cannot change.
- **The GPU does one job at a time.** If it runs out of memory, Trinity repeats the slow step on the processor.
- **An edit outside the painted area is copied from the source.** It is not left to the model.
- **Names stay private.** Recipes and history never contain source file names or folders.

- **The phone link asks, it does not reach in.** A phone's request becomes the same `RenderPlan` a click would make and passes the same checks. It can name a file only by an identifier Trinity gave it.

## Decisions and sources

- WPF on .NET 10, with its own dark theme. See [WPF in .NET 10](https://learn.microsoft.com/en-us/dotnet/desktop/wpf/whats-new/net100) and [WindowChrome](https://learn.microsoft.com/en-us/dotnet/api/system.windows.shell.windowchrome).
- The whole picture pipeline now runs on the GPU. On an RTX 4060, a 512 × 512 picture with 20 steps took 18.8 seconds instead of 35.4. See [stable-diffusion.cpp](https://github.com/leejet/stable-diffusion.cpp) and its [memory notes](https://github.com/leejet/stable-diffusion.cpp/issues/942).
- DPM++ 2M with the Karras schedule is the default because it settles in fewer steps than Euler.
- The phone link uses [Kestrel](https://learn.microsoft.com/en-us/aspnet/core/fundamentals/servers/kestrel) inside the app, and [DPAPI](https://learn.microsoft.com/en-us/dotnet/standard/security/how-to-use-data-protection) to encrypt the pairing file.
- The queue follows the [task-based asynchronous pattern](https://learn.microsoft.com/en-us/dotnet/standard/asynchronous-programming-patterns/task-based-asynchronous-pattern-tap) with cancellation and progress.
