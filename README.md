# Trinity

## Trinity Native v3.4.0 for Windows

The [native studio](native/README.md) runs generation, editing, camera moves and color grades directly on Windows. Its WPF desktop uses the local GPU and media tools without an embedded browser. Preview a prompt, generate variations, compare edits and keep a reusable recipe. **Ctrl+K** finds a tool. **F6** checks your setup.

[Build and setup](native/README.md#build-on-windows-11-x64) · [First picture](native/START%20HERE.md) · [Controls](native/windows/README.md) · [Verification](native/VERIFICATION.md)

![Native studio with blue Matrix rain](native/examples/Trinity-Windows-v3.4.0-native-1360.png)

Native and Java have independent version numbers. The existing Java project remains at the repository root. The optional service routes in Native require an existing Java 2.81 installation. Native rendering works independently.

## Trinity Java v2.80.0

Trinity is a local image and video studio for Windows. Build a picture from a description, refine details with a second pass, animate a still or restyle a short clip. The native desktop and browser workspace use the same render queue.

![Trinity workspace](examples/desktop.png)

[Browser studio](examples/browser.png) · [Smaller screens](examples/browser-narrow.png) · [Animation workspace](examples/browser-motion.png) · [Compare refinements](examples/compare.png)

The screenshots show the 2.8 and 2.9 design previews. Recent builds add a Library, workflow drafts and [training with your own pictures](TRAINING.md).

## Open a built copy

Press **F1** in the desktop studio for a keyboard guide. If you close Trinity while the browser is rendering, the desktop asks before stopping queued jobs. Finish or cancel an active high-resolution export in its export window before quitting.

Double-click [Start Trinity v2.80.0.cmd](Start%20Trinity%20v2.80.0.cmd). Close earlier versions using port 8791 first. The Windows app uses 64-bit Java 8 Update 321. Oracle is optional.

## Build a GitHub checkout

The source distribution excludes executables, JARs, the Java runtime, AI engines and model weights. Install a JDK with Java 8 target support and point `JAVA_HOME` to it. For tests and normal use, provide the separate 64-bit Java 8u321 runtime in a folder named `jre1.8.0_321` under this project, under the adjacent `java-tools` folder or under `%ProgramFiles%\Java`. Open PowerShell in this folder.

~~~powershell
.\Restore-Dependencies.ps1
.\Build.ps1 -Test
& '.\Start Trinity v2.80.0.cmd' --doctor
~~~

[Dependency restoration](RESTORE.md) supports offline copies. The build checks all five pinned files. For a different JDK or runtime location, see [Testing](TESTING.md). To enable local AI, run [Install Local AI v2.80.0.cmd](Install%20Local%20AI%20v2.80.0.cmd) and review the downloads. For a first test without model weights, choose Java and one of its built-in example prompts.

[Desktop preview](examples/desktop.png) · [Example scenes](examples/scenes.png) · [Setup and tests](TESTING.md) · [Local API](API.md)

## Move around the studio

The desktop keeps steps, guidance and redraw strength separately for each workflow and renderer. Switch back to resume those choices during the session. Invalid guidance resets to the default on switching.

The browser keeps each workflow’s prompt, source, soundtrack and seed in the current tab. Switching workflows does not send a file or run a search. The dimensions follow your renderer choice. Use **Swap** to rotate the canvas dimensions. **Prompt + seed** copies settings from a previous result and asks before replacing a draft. Close the tab to discard these temporary choices.

The desktop remembers a separate prompt, negative prompt and seed for each workflow until you close Trinity. Use **Ctrl+Z** to undo a prompt edit or **Ctrl+Y** to redo it. A workflow switch starts a new undo history.

Each workflow also remembers its own source and soundtrack during this session. Switch between **Image to image**, **Image to video** and **Video to video** without choosing the files again. The **×** beside **Browse** or **Choose song** removes that attachment from the current workflow and leaves the original file on disk. If you move a file or its result leaves **Recent jobs**, choose the file again before generating.

The desktop remembers your pixel dimensions separately for each workflow and renderer, including custom sizes. Use **Swap** beside **Pixels** to switch between portrait and landscape. If more Wan frames require a smaller size, reducing the frame count restores your previous choice unless you selected another size.

Choose a workflow with **Ctrl+1** through **Ctrl+4**, focus the prompt with **Ctrl+L** and start with **Ctrl+Enter**. Press **F5** to check the renderer. For a still, choose **100%** and drag to inspect details. Double-click to fit the image. **Ctrl+S** saves a copy. Closing a preview leaves the file in the output folder.

## Find a previous result

**Recent jobs** covers the current session. Search by prompt, seed, model, workflow, image size or status. In the desktop app press **Ctrl+H** to open it, type to filter and use **Down** and **Enter** to choose a result. In the browser, press **Alt+J** to find jobs, **Enter** to focus the first match and **Esc** to clear your search. Search stays on this computer. **Reuse prompt + seed** brings just those two values back into your draft. Choose **Job settings** to inspect a completed render. Use **Library** to find outputs from earlier sessions.

In the browser studio, double-click a point in a still or press **Alt+0** to see it at 100%. Drag, swipe or use the arrows to move around the picture. Shift with an arrow moves farther. Choose **Fit** or press **Esc** to see the whole picture.

In the browser, choose **Add a missing subject** in **Refine image** to try a 65% redraw. Type a subject, review the full prompt and choose your preferred strength before you submit. Turn the guide off to restore your earlier strength and prompt.

With two or more finished stills in Recent jobs, choose **Compare** or press **Alt+C**. Choose a **Left image** and move the divider to see how it differs from your current image. A refinement starts with its previous version on the left. Your draft and saved files stay unchanged.

Press **Alt+0** while comparing to inspect both pictures together. Adjust magnification with **+** or **−** up to 400%. Pan with a drag, swipe or the arrow keys. **Home** centers the pictures and **Escape** returns to your previous split.

Choose **Library → Versions** to open a sibling Trinity release with saved results. Browse its pictures and movies, then choose Edit, Animate or Restyle to start a new draft here. The earlier library is read-only. Choose **Current version** to return. Trinity searches only neighboring version folders with a matching output file when you use this command.

## Model profiles and training

**[Train with your pictures and save model profiles](TRAINING.md)** includes a sailboat walkthrough, color comparison, privacy and troubleshooting.

Open **Profiles** in Studio. On Windows press **Ctrl+Shift+P**. After saving, choose **Use profile**. Selecting a profile never starts a render.

| To keep… | Supply | Result |
| --- | --- | --- |
| A model and settings | No pictures | A reusable setup with the model, workflow, size, sharing mode and other settings |
| A palette | 1–12 pictures | A learned color treatment for finished stills. Compare it using **Preview colors**. |
| A subject and composition | 2–12 pictures with similar framing | A local guide. Use **Java** to sample a variation, or **Local AI** on this computer to redraw it with your prompt. |

Combine PNG or JPEG files with stills from **Recent jobs**. Training leaves the base generator unchanged. The guide learns a rough shape, so expect changes in fine details and pose. Try **Match framing** and preview the guide before generating.

To keep a second version, select the active profile, type a new name and choose **Save trained variation**. Confirm to keep an independent copy of the learning. Regular **Save as new** without examples saves settings only. Keep the private profile folder out of shared files.

## Browse, compare and refine results

In the desktop Library, combine a file type, date and partial name, such as **MP4 2026-12**. Sort by age or file size. Press **Ctrl+F** to search, **Down** to reach the results, **Space** to toggle a favorite or **F5** to refresh. Changing sort order keeps your selection.

The desktop **Steps** menu in Refine image accepts 1 through 80. It remembers the source job’s sampling count when available in this session. Start at 10 for a quick test, 20 for a balanced pass or 32 for more sampling time. Higher counts can take longer without improving the image. The slider sets how much of the scene may change.

In **Refine image**, start with **Polish** for small changes, **Restyle** for a different look or **Missing subject** when an important detail was omitted. The last choice sets 65%. Name the missing subject and choose **Put first** to insert it at the start of the prompt. Review the result or use **Ctrl+Z** to undo the insertion. A stronger pass may change other details too. **Undo** restores your previous slider level. Only **Refine image** starts the new pass.

Select a movie to check its dimensions, duration, average frame rate and whether it has an audio track. Hover over these details for file size and ID. Drag the timeline to inspect a moment, use the arrows for small steps or press Home and End to jump to the edges. Times use the average frame rate. Only the selected video is inspected.

Short Java videos with **Play here** have a silent preview. Click or drag its timeline to pause on a moment. With the preview focused, press **Space** to play or pause, **Left** and **Right** to move one frame, or **Home** and **End** to jump to either end. Choose **Open player** for sound.

To check individual pixels on the desktop, double-click the area you want to inspect and use **+** and **−** to switch between 100%, 200% and 400%. Drag or use the arrow keys to pan. **Home** resets to the center at 100%. The preview uses exact pixel blocks at high zoom. Your saved picture stays unchanged.

Select a still and choose **Pin as A**. Pick another image, even from a different version, and choose **Compare A / B**. Use **P** and **C** while focused on the list. The divider compares scaled previews. The pinned snapshot is forgotten when you clear it or close the Library.

In the desktop comparison, scroll over a detail to magnify both sides together. Hold **Shift** as you drag or use the arrow keys to pan. Press **1**, **2** or **4** to magnify and **0** to fit. Library comparisons use the pixels of the scaled previews. Compare a new refinement directly to its original to inspect full-resolution pixels.

Press **Ctrl+G** or select [Library](examples/library.png). Filter images, videos and favorites. Search by the date on the card, a file name or its short ID. Pick a saved picture and choose **Edit image** or **Animate**. For video, choose **Restyle**. The library reads this version’s output folder. **Ctrl+Shift+O** opens it directly. To edit a file from an older version, choose its output file as a source.

The library works across restarts. Only the IDs you star are saved in `library-stars.json`. Prompts remain in **Recent jobs** during the current session. Closing the app clears that session, while your completed images and movies stay on disk.

## Improve an image in multiple passes

1. Select a finished picture and choose [**Refine image**](REFINEMENT.md) under its preview. Adjust the description and leave the slider at **25%** for a first try. Choose **Refine image** in the dialog.
2. Compare the new version and the original in **Recent jobs**. You can refine either. Try **15–30%** to preserve most of the picture or **45–65%** to change larger features. Increasing the slider gives the model more freedom. It can also change the identity of a face.
3. For finer details, try increasing the output size one step with the slider low. Use [**High-res export**](EXPORT.md) for a larger copy of a finished result. **Refine with Oracle** on the main screen helps with the words of a prompt.

[See the slider](examples/refinement.png) · [Native sizes](NATIVE-SIZE.md) · [Model downloads](MODELS.md) · [Web search](WEB.md) · [Computers](COMPUTERS.md) · [Mac helper](MAC-HELPER.md)

## Create with the local AI

**For a private prompt, turn off Search web before generating.** When you choose Generate with Search web enabled, the displayed words are sent as the search window opens. You can then choose a reference, continue without a reference or cancel. None of those choices retracts the search. Search is on by default for text to image with AI. The desktop remembers the setting separately from your prompt. To create entirely on this PC, keep computer sharing off too.

1. Under **Text to image**, keep **Local AI · Selected model** selected in **Renderer**. Try *A red lighthouse above waves on a rocky island at sunset, dramatic clouds, detailed oil painting*. Start with 512 × 320 and **Generate image**. Trinity checks the model on first use. The renderer closes when it finishes.
2. Select **Edit**. Describe the new picture. Lower **Strength** to preserve more of the source, or raise it for a stronger redraw. **Animate** restyles one still first. Include a camera direction such as *slow zoom in* or *pan left* so Java can add motion.
3. To process a short clip, open **Video to video** and select **SD 1.5 · Restyle 2–24 frames** under **Treatment**. It redraws each frame independently, so fine details can flicker. Use a constant frame rate. Longer movies can use **Full-length color grade**.

These examples came from Trinity on this PC with the SD 1.5 base model. Compare the [lighthouse](examples/sd-landscape.png) with its [moonlit edit](examples/sd-edit.png), then watch the [49-frame animation with music](examples/sd-motion.mp4) or a [four-frame redraw](examples/sd-frames.mp4). A separate [1536 × 1536 coast scene](examples/sd-large.png) demonstrates the larger image setting.

The SD 1.5 engine and base model are installed separately. When restoring from a backup, run [Install Local AI v2.80.0.cmd](Install%20Local%20AI%20v2.80.0.cmd) once to download missing files. See [setup](TESTING.md#local-stable-diffusion) for requirements. [**Models**](MODELS.md) lets you select a compatible checkpoint.

## Make a picture and turn it into a movie with Java

1. Choose **Text to image**, then switch the renderer from SD 1.5 to **Java · Scenes and effects**. Try *Blue whale in space, purple galaxy and stars*. Select **Generate image** or press **Ctrl+Enter**.
2. Select **Edit** under the picture. Try *Warm vintage film print*. Open **Mnemosyne adjustments** to change filters, levels and curves. Generate the edited image.
3. Select **Animate**. Try *Slow zoom in with fireflies and sparkles*. Start at 512 × 320. Choose **Generate video**. For a longer shot, increase **Segments**. Adjacent segments share a frame.
4. Choose **Open player** to watch the MP4 with sound. For supported single-segment Java animations, selecting **Silent** with flicker reduction off also enables **Play here**. The **Browser** button opens the local companion.
5. Select **Restyle** or choose **Video to video** and browse for a clip. Choose **Full-length color grade**, try **Matrix blue**, then select **Grade full video**. Automatic sound keeps an audible source track and creates an instrumental score when the source is silent. You can select silence or pick a local song.

See the finished [illustration](examples/text-to-image.png), [edit](examples/image-to-image.png), [animation](examples/image-to-video.mp4), [graded movie](examples/video-to-video.mp4) and [Mnemosyne project](examples/whale-edit.mnem). These examples use Java rendering.

## Choose how to create

For a specific subject described in words, start with **Local AI**. Java's text-to-image tool matches keywords to illustrated scenes. Watch the preset name as you type. For example, *blue whale in space* draws a whale against a star field. Other objects you mention may be missing. If no scene matches, Trinity stops so you can change the renderer or choose an example. [Subject training](TRAINING.md) gives Java a separate way to work from your pictures.

| Option | Where it helps |
| --- | --- |
| Java | Works offline. Combines supported scene keywords, illustrated backgrounds, filters, camera moves and particles. Use **Try an example** to learn its vocabulary. It cannot draw arbitrary people or objects from a description. |
| SD 1.5 | Runs a local diffusion model on demand for pictures and edits. Combines a redrawn still with a Java camera move or redraws individual source frames. No running server is needed. |
| ComfyUI | Uses separate local AI models for open-ended image generation, image edits, image animation and short-shot video restyling. Start ComfyUI on this PC and press **Check**. See [model setup](TESTING.md#optional-local-ai). |
| Full-length color grade | Changes colors throughout a movie and optionally reduces flicker. This works even if ComfyUI is closed. |

If you open [Oracle Java](https://github.com/ExNihilo34/Oracle) 1.x or 2.x, you can select **Refine with Oracle** in Trinity’s desktop window. Trinity sends the written idea and workflow instructions to Oracle on this PC. It sends no attached files or chat history. Compare both versions, then select **Use suggestion** or **Keep mine**. Generating the result is a separate step. This option uses Oracle’s default port 18484 and is hidden for full-length grading.

## Your files

- **Library → Output folder** or **Ctrl+Shift+O** opens the `output` folder beside Trinity's JAR. Each completed job saves a new PNG or MP4 there. **Save as** makes a separate copy. Keep the originals you import.
- **Recent jobs** (**Ctrl+H**) lists up to 50 jobs in the open session. Review the full prompt and seed, then choose **Open job** or **Reuse prompt + seed**. Reuse fills the current image or animation draft without changing the source or starting a render. Save an editable **.mnem** file using **Save project** while the image is still listed. For Java images with active adjustments, a hidden layer preserves the picture before those adjustments.
- Use PNG, JPEG or single-frame WebP up to 25 megapixels, MP4 or WebM video, and WAV, MP3 or M4A audio. Keep videos under 1 GiB, other files under 128 MiB and clips within ten minutes. Try 720p or smaller first. The upper input limit is 1080p at 60 fps. Use 2–24 constant-rate frames with SD 1.5 or 5–81 with ComfyUI and Wan.
- Trinity's working folder is `scratch`. Keep personal files elsewhere. Closing Trinity stops rendering and clears the temporary uploads. Finished files remain in `output`. ComfyUI can retain its own copies.
- The desktop and local browser share a private-to-this-PC service on port 8791. Other software on this computer can access it without signing in. Keep the port local and keep credentials out of prompts and media. SD 1.5 sends prompts as local process arguments. Other diagnostic tools on this PC may be able to read them.

## If something goes wrong

If Trinity is already running, switch to its window. If an older Trinity or Oracle Media is on port 8791, close it first. For a missing video tool, restore the release's `bin` folder. If ComfyUI reports a missing model, **Java** remains available. For more space, move finished media you want to keep to another drive. Allow at least 1.5 GiB free for video and 512 MiB for images.
