# Trinity v2.80.0 setup and verification

[Start here](README.md) · [API reference](API.md) · [Models](MODELS.md) · [Web references](WEB.md) · [Computers](COMPUTERS.md)

## Restore or move this installation

1. Close any open Trinity window. Extract the entire `Trinity-v2.80.0` folder into a writable folder. Keep the launcher, JAR, `lib` and `bin` together. Keep an existing `output` folder safe when changing versions.
2. The launcher looks for the 64-bit Java 8 Update 321 runtime in `..\java-tools\jre1.8.0_321`, then `.\jre1.8.0_321`, then `%ProgramFiles%\Java\jre1.8.0_321`. This PC uses the first location. The program backup excludes Java, model weights, ComfyUI, personal output and temporary files.
3. Double-click **Start Trinity v2.80.0.cmd**. For optional prompt help, start Oracle Java 1.x or 2.x on port 18484 separately.

The Windows application and its built-in rendering options run without Python. Video and audio processing use the supplied Windows FFmpeg tools. Keep the main API on loopback. The separate [Mac helper](MAC-HELPER.md) needs its own local ComfyUI installation and manual pairing. Java 8u321 is an archived release. See [Oracle’s archive notice](https://www.oracle.com/java/technologies/javase/javase8u211-later-archive-downloads.html).

## Read-only startup check

From PowerShell in the release folder, run `& '.\Start Trinity v2.80.0.cmd' --doctor`. This checks the runtime, packaged web assets, video tool availability and disk space. It reports whether the selected AI files appear present. Model verification still runs when rendering. No media is generated and no sharing port opens.

## First checks

1. **For a private test**, turn off web search and choose **Computers → Local only**. The desktop starts with **Local AI · Selected model** and the browser labels that renderer **Local AI · Stable Diffusion 1.5**. The API defaults to ComfyUI if you omit `renderer`.
2. For a test without any AI models, select **Java · Scenes and effects**, choose **Text to image** and enter *Blue whale in space with stars*. Try 512 × 512 first. Check the preview and the saved PNG in **Library → Output folder**.
3. Select **Animate** and try *slow zoom in*. Start with 512 × 320, 33 frames, 12 fps and one segment. **Automatic** sound can add music. For a short in-app Java preview, choose **Silent** and turn off flicker reduction. Open the MP4 in a player to check audio.
4. Choose **Browser** and look for the same completed jobs. The desktop and browser share this session through `127.0.0.1:8791`. Closing the desktop stops the server. The PNG and MP4 files remain in `output`.

### Render sizes and export

Java stills can reach **4096 × 4096**. SD 1.5 and ComfyUI stills can reach **1536 × 1536**. Java and local AI motion support **1920 × 1080 at up to 60 fps**, with up to 81 frames per segment. Local AI paints a single still at up to 512 pixels on the long edge before Java adds motion. Wan has separate frame and resolution limits. See [render sizes](NATIVE-SIZE.md) for custom settings.

**High-res export…** on desktop scales a finished result into a separate file. It supports a long edge of up to 15,360 pixels for PNG or 7,680 pixels for MP4. Videos also have a 33,177,600-pixel frame limit. Upscaling cannot recover missing subject detail. The [export guide](EXPORT.md) explains quality choices and large-file limits. Save the original PNG if a layer exceeds the 16 MiB Mnemosyne project limit.

## Local Stable Diffusion

The blue **SD 1.5** option uses a Windows x64 Vulkan renderer. The engine and weights live in `..\java-tools\trinity-ai` outside the release folder. For a clean installation, allow 3 GiB free beyond your rendering workspace and run **Install Local AI v2.80.0.cmd**. It uses Windows curl and checks the downloaded files against pinned SHA-256 values before installing. There is no service or startup task. No installer runs when you generate a picture. If verification fails, close Trinity, move the affected package to a safe place and run the installer again.

| Download | SHA-256 |
| --- | --- |
| [stable-diffusion.cpp Windows x64 Vulkan, build 96eeca1](https://github.com/leejet/stable-diffusion.cpp/releases/tag/master-1282-96eeca1), with license notices under `engine` | `d485f1439d70c6f2d7a768e2e69206281e591fc448da7da2cca22a8b23ac1550` |
| [Comfy-Org SD 1.5 FP16](https://huggingface.co/Comfy-Org/stable-diffusion-1.5/blob/88ab1c3fe1ac966875589a4539aecafcdd3ede59/v1-5-pruned-emaonly-fp16.safetensors), [model terms](https://huggingface.co/Comfy-Org/stable-diffusion-1.5) | `e9476a13728cd75d8279f6ec8bad753a66a1957ca375a1464dc63b37db6e3916` |

Begin at **512 × 512** with **Local only** selected. Trinity verifies the checkpoint before the first render and again when the selected file changes. On Windows each locally rendered still launches its own process on the first Vulkan device. Cancellation stops that worker. The command line can be visible to local diagnostic tools. Image metadata from the generator is disabled.

The desktop [Models](MODELS.md) window offers Stable Diffusion 1.5, DreamShaper 8 and Interior Design SuperM v2. Review the source and terms, then select **Download** for an additional model. Allow about 2.13 GB per file plus 256 MiB free space. Installation checks the byte count and SHA-256. Select **Use** to change the model for new jobs. If the selected file is missing, restore it or explicitly choose a different model.

SD 1.5 accepts stills up to 1536 × 1536 and 1–80 requested steps. Source frames are padded to the engine’s 64-pixel grid and trimmed back to the exact requested size. For standard stills from 512 × 512 through 1024 × 768, the GPU handles diffusion while the CPU handles text encoding and final decoding. This avoided a GPU decoding stall during testing. Above 786,432 pixels, Trinity tiles the image decoder and separates the two guidance passes to reduce peak memory use. Larger text-only pictures start at a smaller size and receive a second diffusion pass to refine details. Source pictures are center-cropped to the output ratio. The 8-minute timeout applies to each still or restyled frame. Short clips can take several minutes. This feature does not model motion across frames. A video model is available through ComfyUI.

On this PC, the live SD 1.5 test rendered a landscape, edited it, added Java motion and a score over 49 frames, and redrew all four frames of a short 384 × 240 clip. Cancelling during sampling stopped the renderer with no result left behind. The full run took about 83 seconds. A separate 1536 × 1536 render at 12 steps completed in 138 seconds on the RTX 4060. A renderer with cold shader caches or other applications using the GPU can be slower. These tests used the Java pipeline directly and did not send a public search.

### Refinement and search

- **[Refine image](REFINEMENT.md)** starts an image-to-image pass on a completed still. Try the default 25% refinement with the original prompt, then compare a higher value using the same source and seed. Look for a new job and file each time. The slider runs from 1% to 85% and controls the redraw strength. This pass does not trigger public search or contact Oracle.
- **Refine with Oracle** on desktop offers a revised text prompt. Open Oracle Java separately on its default port 18484 for this check. Trinity sends the written idea and workflow instructions. You can keep the original wording. A render requires a separate action.
- **[Public web search](WEB.md)** starts enabled for AI text-to-image work. The desktop and browser remember their preferences separately. Typing alone does not initiate search. Review the displayed words before choosing **Generate** or **Search & review**. A short prompt may be sent in full. Use a public subject like *lighthouse*. Check the source and license before using a result. A selected reference starts an image-to-image job at 55% strength. Skipping the reference runs text-to-image instead. Cancelling a review cannot undo a search already sent to Wikimedia.

### Distributed rendering

[Computers](COMPUTERS.md) starts in **Local only**. To test sharing, use trusted devices on the same Tailscale network. On the helper choose **Start sharing**. On the sender, enter the helper’s Tailscale IPv4 address in **Computers** and choose **Request**. Check the sender’s address on the helper before approving. The separate sharing listener uses TCP 18487 for up to one hour.

Test one small still before a multi-frame job. **Balanced** can distribute separate restyled frames among computers with matching checkpoint names. **Helpers only** requires an available helper and uses its model, which can be the [Mac helper’s](MAC-HELPER.md) SDXL checkpoint. Prompts, settings and source pixels can reach the helper. The sender handles sound and video assembly. Multiple computers do not pool their memory for one picture. Use **Stop sharing** on the helper and return the sender to **Local only** when finished.

## Optional local AI

The ComfyUI option uses an independent service at `127.0.0.1:8188`. Start it and choose **Check**. Trinity checks the available nodes and model names, builds its own workflows and can ask ComfyUI to cancel a submitted job. The AI service may keep copies of its input and output files.

The following are model locations relative to ComfyUI's `models` folder.

| Use | Location |
| --- | --- |
| SD 1.5 or SDXL images | Under `checkpoints`, use `v1-5-pruned-emaonly-fp16.safetensors`, `v1-5-pruned-emaonly.safetensors`, `v1-5-pruned.safetensors`, `sd_xl_base_1.0.safetensors`, `sd_xl_base_1.0_0.9vae.safetensors` or explicitly select another compatible checkpoint |
| Wan 2.2 video | `diffusion_models/wan2.2_ti2v_5B_fp16.safetensors` |
| Wan text encoder | `text_encoders/umt5_xxl_fp16.safetensors` or `text_encoders/umt5_xxl_fp8_e4m3fn_scaled.safetensors` |
| Wan decoder | `vae/wan2.2_vae.safetensors` |

For a first test with the RTX 4060, choose a small image and unload Oracle's model if graphics memory is tight. The Wan workflow also needs the video nodes used in `src/trinity/ComfyWorkflow.java`. A successful model check does not guarantee enough memory to render a shot. The separate ComfyUI workflow has not been tested with live Wan weights.

## Build and test

From PowerShell in the release folder, with the app closed, run the following commands.

~~~powershell
& '.\Start Trinity v2.80.0.cmd' --check-runtime
.\Build.ps1 -Test
~~~

`Build.ps1` replaces `Trinity-v2.80.0.jar`. It needs a JDK 8 compiler or a newer JDK that supports `--release 8`. Use `-Jdk` for the JDK home and `-Runtime` for a different Java 8u321 home, each containing a `bin` folder. The build checks dependency hashes and Java class version 52. With `-Test` it checks the 64-bit Java 8u321 runtime, then runs the `*Test.java` suites without optional flags. These checks use temporary data, bundled media tools, simulated models and local test servers. They do not require a GPU, public web access or a second computer.

| Test group | Checks |
| --- | --- |
| NativeDesktop, NativeClip | Window layout, controls, editing options and short silent clip playback |
| NativeRefine, NativeSize | Image-to-image settings, strength, seed, renderer-specific limits and desktop size checks |
| HighResolution | Scaling, short video with audio and frame count, protection against overwriting an existing file |
| ModelLibrary | Catalog restrictions, incomplete or corrupt downloads, cancellation, progress and safe installation with small synthetic files |
| WebReferences | Search terms, reference metadata, preview limits, source addresses and local request validation |
| WorkerPool, WorkerWindow | Simulated device identities, pairing decisions, frame transfers, model matching, revocation and desktop controls |
| StudioArt, Studio | Illustration, editing, animation, color grading, file checks, downloads, byte ranges, cancellation and cleanup |
| Connected, Video | Three joined segments, continuous motion, all-frame color grading, soundtrack preservation, generated score, variable frame timing, flicker reduction and replacement protection |
| MnemosyneFilters, MnemosyneTone, MnemosyneProject | 45 filter fixtures, 12 tone tables, layer order, pixel data, size and metadata |
| OraclePrompt | Explicit text request, response handling, loopback service identity and redirect rejection |
| Diffusion, DiffusionVideo | Local renderer settings, file boundaries, six guided frames with a stand-in painter, audio, Java motion and cleanup |
| Comfy | Simulated ComfyUI workflows for all four modes, validation, targeted cancellation and offline handling |

### Additional checks and limits

These are separate from the standard build tests.

- **Large native renders.** `NativeSizeTest --render` produced a 4096 × 4096 illustration and filtered edit, then encoded and previewed an 81-frame 1920 × 1080 clip at 24 fps. The motion test substituted a generated keyframe for GPU inference. It used the regular Java animation, encoding and preview paths.
- **Downloads.** The live model-library check downloaded and verified DreamShaper 8. A temporary selection test left the installed default unchanged. This verifies installation and selection. It does not establish the quality or speed of every model.
- **External checks.** `WebLiveCheck` uses the public subject *lighthouse* and checks a PNG import. `RefinementLiveCheck` uses the local GPU and compares two image-to-image strengths on the included lighthouse. These optional checks are excluded from `Build.ps1 -Test`. See the [web](WEB.md) and [export](EXPORT.md) guides for the separately recorded live search and maximum-size export results.
- **Oracle and Trinity.** A separate two-process check ran both on temporary loopback ports. Trinity graded 181 frames of a 15.08-second sample and kept the original audio. Oracle stayed available after Trinity closed. A live prompt test sent a short example to a local Gemma model through Oracle Java and received a suggestion about the requested subject.

The video checks used short clips. The ten-minute and 1 GiB limits have not been exercised at full capacity. The simulated helper checks do not establish throughput across a real Windows-to-Mac connection. The desktop preview was rendered from the Swing controls with test data.

## Components

- [Gson 2.11.0](LICENSE-Gson.txt) for JSON and [JCodec 0.2.5](LICENSE-JCodec.txt) for Java clip encoding and playback. The build verifies the three library files against pinned SHA-256 hashes.
- [Mnemosyne](LICENSE-Mnemosyne.txt) code adapted to Java for filters, tone adjustments and editable project export.
- [FFmpeg and FFprobe 9.1 Windows essentials](bin/README-FFmpeg.txt) are separate programs under [GPL v3](bin/LICENSE-FFmpeg.txt). The build notes include [source information](https://github.com/FFmpeg/FFmpeg/commit/74e4393595). The [downloaded archive](https://www.gyan.dev/ffmpeg/builds/ffmpeg-release-essentials.zip) matched SHA-256 `b9bbbb3acece000cbeec994f856649354e52c773807841e78908374b24d658fd` at installation. That download address may serve a newer version in the future.

## Browser tests

With Node.js, Playwright and a locally installed Chrome browser, run these optional checks from the release folder. If Node cannot find Playwright, make it available in your development environment first.

~~~powershell
node tests/BrowserStudioTest.cjs
node tests/BrowserLiveCheck.cjs .\Trinity-v2.80.0.jar ..\java-tools\jre1.8.0_321\bin\java.exe
~~~

The first uses synthetic responses to test the UI. The second launches the JAR with a temporary profile and checks all four Java workflows, downloads, project layers, history and recovery. Supply your own runtime path as the second argument. Neither test requires model weights.

