# Local render check

Run this optional check from `checks/Live` on Windows with a .NET 10 targeting pack and a compatible SDK. The test uses the same Trinity 2.81.0 installation as the desktop client, including the standard location under `%LOCALAPPDATA%\Programs\Oracle`. It verifies the Java runtime, renderer, libraries, FFmpeg and FFprobe against the release checksums before starting. It accepts no custom executable or installation path.

For the built-in Java renderer, run

```powershell
dotnet run --project Live.csproj -c Release -- --run
```

To include a real GPU test with the selected, installed Stable Diffusion 1.5 checkpoint, run

```powershell
dotnet run --project Live.csproj -c Release -- --run --ai
```

Both commands start a separate, headless Java 8u321 renderer on `127.0.0.1:18791`. An occupied test port stops the check before it connects. Test output, profiles and scratch files live in a disposable directory under the Windows temporary folder. The test leaves the studio on port 8791 alone. It uses synthetic inputs and makes no helper, Oracle, ComfyUI or public web requests.

The Java checks cover picture creation, private source reuse, unchanged original bytes and Mnemosyne export. With enough space, the test also enlarges the picture, creates a nine-frame scored MP4, grades it with original sound selected and verifies dimensions, frame count and audio presence. The check requires at least 608 MiB free to start and 1,616 MiB to include video. Watch for an explicit video skip on small disks.

Two more video jobs check custom soundtracks. Trinity creates a short WAV with two distinct notes inside the temporary folder. The test requires the service to confirm a private upload, reuses the private picture to make a 0.75-second MP4, then reuses that MP4 for a color grade with the original sound. Both results must stay private. FFmpeg decodes the audio in memory without playing it. The test checks that both notes repeat in the right order, that the track ends with the video and that the built-in score fails the same sound check.

The optional `--ai` check reads and verifies the selected checkpoint without changing the selection or downloading anything. The 2.81.0 renderer verifies the native AI engine and model before inference. The test requires **Local only** and checks the route and model before each submission and in each completed job. It renders a 320 × 192 sailboat scene with seed 84, then reuses that image privately for a sunset edit with seed 85. It decodes both saved PNGs, checks their dimensions, confirms that the edit changed the picture and verifies the original remains intact. Image quality is outside the scope of these six-step renders.

The test removes its temporary outputs when it finishes. A missing or changed model, a remote route or an unavailable GPU fails the optional AI check.
