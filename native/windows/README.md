# Trinity for Windows v3.4.0

Launch **Trinity-Windows-v3.4.0.exe**. This Windows 11 x64 app uses WPF and the .NET 10 Desktop Runtime. Keep its five release files together.

## Native studio

On the empty **Text to image** canvas, **Try an example** fills the prompt directly. To read the choices first, click either arrow beside it. You can also tab to the button and press the left and right arrow keys. **Use this prompt** puts the displayed example in the editor. If you already have a different prompt, Trinity asks before replacing it. You decide when to generate.

Click the engine status or press **F6** to check Native setup. The panel checks files for video, picture generation, the selected model and optional AI enlargement. **Found** means the files are present. Test a small render to check that they run on your PC. Use **Check again** after adding files or **Esc** to return to your draft.

In **Files**, choose **Inspect** to see a larger picture or video frame. **Page Up** and **Page Down** follow the current filters and sort order, including across gallery pages. **Done** returns to the selected file. If you started writing a label, the editor keeps it attached to the original.

Choose **Inspect** under a picture or press **Ctrl+I** to fill the window. Scroll to zoom toward the pointer, then drag or use the arrow keys. **0** fits the preview, **1** shows its pixels at 100%, and **C** switches between an edit and its original when available. Press **Esc** to return. Inspect uses the preview already on screen, which can be smaller than your saved file.

To find your saved work, open **Files → Folders**. You can select the displayed paths and paste them into the File Explorer address bar. The panel only shows paths. Trinity creates folders as needed. If two copies of Trinity show different files, check these paths in each copy before moving anything.

Press **Ctrl+K** or **F1**, or choose the magnifier in the top bar. Type a task like **animate picture** or **enlarge**. Click a result or use the arrow keys and **Enter**. **Esc** closes the search. The menu includes actions for the current draft or saved result.

If a result, variation or recipe replaces an edited draft, choose **Switch to previous draft** at the top of the editor. Press it again to switch back. Each workflow remembers one earlier draft until you close Trinity or replace another draft. A video you reused can still be played from the editor. For picture edits, the comparison slider appears only when the exact picture used for the edit is still selected.

To compare versions, drag the cyan line on the picture. The labels on the picture identify each side. Choose **Show edit** or **Show original** to see the full picture. When the slider has focus, **Home** shows the result and **End** shows the original. Use the arrow keys to move the divider or **Space** for an even split. Camera previews compare the start and end frames. Color grades and Upscale use the same controls.

If you close Trinity during a render, choose **Keep working** or **Cancel and close**. Press **Esc** in that question to keep working. After asking to stop, you can choose **Stay open** while cleanup finishes. A save in progress gets time to finish. If a service cannot confirm a stop, the window stays open so you can check Recent jobs. Files that finished before cancellation remain available.

The blue Matrix canvas has a **Pause rain** button. Press it again to resume. Windows reduced motion takes priority. Only the preference is saved in `%LOCALAPPDATA%\Trinity\code-rain.txt`.

While a native image renders you can type the next prompt. The running job keeps the settings you started with. Choose **Back to draft** to see your original source again. Renderer-specific settings return when you switch back. Files shows Java favorites separately so you can change your own local stars without editing the earlier library.

Each workflow keeps a separate draft in memory. Switching workflows restores your settings. Close the window to forget the drafts. Drop a single file on the canvas or use **Ctrl+O** in a source workflow. Images up to 128 MiB and clips up to 1 GiB are accepted for editing. Use PNG, JPEG, or H.264/HEVC SDR MP4.

The source card shows a small preview, the file type and file size. Choose the card to replace the source or use × to clear it. Trinity checks a new file before changing your draft. Choose **Cancel check** to keep your current selection. A confirmed replacement keeps the previous draft available with **Ctrl+Shift+D**. For WebP or WebM, first pick the matching workflow and a compatible 2.81 renderer. These previews need the local media tools. A video preview checks the first frame. Damage later in the clip can still interrupt a render.

| Workflow | Try this | Result |
| --- | --- | --- |
| Text to image | Describe a blue glass teapot in window light. Try 20 steps at 512 × 512. | A PNG for each variation |
| Image to image | Choose a picture and a size. Press Ctrl+P to preview framing. Try Fit whole picture to keep all the edges. Describe the result and start at 25% refinement. | A new PNG and a comparison slider |
| Image to video | Choose a camera move. Try 72 frames at 24 FPS. Preview start and end before exporting. | A silent three-second MP4 |
| Video to video | Choose a color grade and compare the first frame. Keep or mute the first audio track. | A full-length H.264 MP4 |

The regular picture size limit is 1536 per side. Motion allows up to 1920 per side and 2,073,600 pixels per frame. Enter multiples of eight. The image engine internally rounds up to 64-pixel blocks and crops the result back to your chosen size. Larger text generations use a second pass. Low graphics memory can still interrupt large renders. Use a smaller canvas and Upscale if necessary.

Filling a different aspect ratio crops the edges. **Fit whole picture** pads the initial frame instead. Camera moves zoom into that frame. AI refinement can redraw padded areas. Native still rendering flattens transparency. Use Lanczos in Upscale when alpha matters. Video exports preserve the timing of the visual track, drop extra tracks and metadata, and use AAC for audio. Choose even-sized SDR clips. Motion accepts 2–600 frames at 1–60 FPS.

### Find and repeat a result

- A batch creates up to four images sequentially. A blank seed requests a fresh random number each time. A fixed seed increments per image, starting with the number you enter. Esc stops the current job. Finished files remain available.
- Select a thumbnail or open **Recent jobs**. The window keeps the last 40 native results. **Variation** prepares the prompt with a new random seed. **Prompt + seed** copies only those fields into the current draft.
- **Save recipe** exports the displayed result's settings as a readable `.trinity.json` file. This includes prompt text and model name. Review it before sharing. **Open recipe** replaces the appropriate draft after confirmation. Choose any required source again. Opening a recipe never downloads a model, launches a job or opens a source file. Model differences, drivers and hardware can change the output.
- **Frame** opens an MP4 directly. Drag to seek or press **Ctrl+L** and enter seconds like `1.25` or a time like `0:01.250`. Press **Enter** to jump or **Esc** to undo typing. Arrows step by the average frame duration. Variable frame rates can skip or repeat pictures. **Ctrl+S** saves a full-size PNG to Files. **Ctrl+Enter** saves it and opens the image editor.
- **Files** opens your local gallery. The render folder is `Trinity-v2.81.0\output` inside the selected installation. Rendering and previews stay local in Native. Temporary files can remain after a crash or forced shutdown. Keep credentials out of prompts.

### Files guide

If a warning appears, you can keep browsing, saving copies and opening pictures or videos. Close other copies of Trinity and select **Retry**. A warning about Java favorites alone leaves Native labels and stars available.

If Retry still fails, keep `%LOCALAPPDATA%\Trinity\media-library.json` in place. In File Explorer you can paste `%LOCALAPPDATA%\Trinity` in the address bar to find it. If you last edited labels in a newer version, open them there. Otherwise check whether your Windows account can read the file. If the file is damaged, use a known good backup of the catalog for recovery and keep the damaged version separate. Do not delete it to clear the warning. Your pictures and videos are stored separately.

#### Organize and copy

While you type a label, the bar at the bottom keeps the original file and its version in view. Switching files, searching, refreshing or changing favorites leaves the draft in that bar. Select the filename in the bar to clear filters and return to that file. **Apply** always targets the original. **Cancel** discards the edit.

If someone saves a different label, press **F5**, then **Review**. Compare the saved name with yours and choose which to keep. If a picture has moved or been replaced, you can still copy your text. Saving stays disabled until you restore the original and refresh. Pending labels stay in memory. Save before leaving Files.

- Click the **star** to keep a favorite. Click **Label** or press **F2** for a friendly name and press Enter to apply. An empty label restores the filename. These changes only affect the local catalog in `%LOCALAPPDATA%\Trinity\media-library.json`. They leave the original filename and bytes alone.
- **Add a copy** brings an existing local PNG, JPEG or MP4 into the current output folder. **Save a copy** exports the selected file under a new name. **Show in folder** selects the original in File Explorer. Copies never overwrite existing files. Files has no delete command.
- Files reads PNG, JPEG and MP4 files directly under neighboring `Trinity-vX.Y.Z\output` folders. The preview shows the original display dimensions, file size and, for supported videos, duration and audio details. A label leaves the original filename visible beneath it. The gallery brings the selected tile back into view when the window changes size.
- Saving a label or star also records a local fingerprint of the Windows file identifier. This helps distinguish two different files with the same filename, size and date. Replacing, moving or changing a file can break the association. Refresh and choose the file again. A change made inside the same file that preserves its size and time can still go undetected.
- Older labels still use the original filename, version, size and date until you edit them. If multiple installations contain identical names, sizes and dates, confirm the preview before editing an older label. A drive that cannot supply a file identifier can still be browsed.
- If you return to v2, its catalog writer can remove the newer file identifiers. A label for a second file of the same name may be invisible in v2. Use the current version for edits to keep these labels separate.
- Files does not restore a previous session's prompt or seed. **Recent jobs** still handles those for the current session. The engine accepts image inputs up to 128 MiB and video inputs up to 1 GiB. Upscaling has separate limits.

## Upscale a picture or video

1. Choose **Upscale** below a completed picture or video. To enlarge a file on this PC, use **Upscale** in the top bar or press **Ctrl+U**, then **Open file**. Local files work with the rendering engine stopped. Upscaling uses the existing local media tools and never sends your file to a helper, web search or AI service.
2. Choose **2×** or **4×**. This multiplies both dimensions. For example, a 512 × 320 source at 4× produces 2,048 × 1,280 pixels. The right panel shows the exact output size and disables sizes that exceed the limits.
3. Choose **Lanczos** to keep the image close to the original, without added sharpening. **Real-ESRGAN** is optional for opaque pictures. It can invent details or alter faces, text and textures. The 2× AI option first creates a 4× image and scales it down. Both AI options require enough room for that larger image. AI outputs 8-bit color. Use Lanczos for higher bit depth or transparency.
4. Select **Upscale** or press **Ctrl+Enter**. Progress appears along the bottom. **Cancel** or **Esc** stops processing. Drag the divider to compare the result. Slide left to show more of the enlarged version. Use **+** or **−** to zoom both sides together, drag to pan and **0** to fit. Video comparisons use the first frame. Previews show at most 2,048 pixels per side.
5. Choose **Save to Files** or press **Ctrl+Shift+S** to keep the full-size PNG or MP4 in Trinity and select it when you close Upscale. Alternatively, choose **Save as** or press **Ctrl+S** to save in another folder. Choose an unused name. Changing settings leaves the previous result available until you run Upscale again. Closing without saving discards the temporary copy.

Use PNG or JPEG pictures up to 512 MiB, or SDR MP4 video with H.264 or HEVC up to 16 GiB. Picture output is limited to 16,384 pixels per side and 67,108,864 pixels total. Video output is limited to 8,192 pixels per side and 33,177,600 pixels total. MP4 export uses H.264 and keeps the first audio track, converting it to AAC when necessary. Allow room on your temporary and destination drives for the enlarged files.

The optional AI choice needs the verified Trinity Local AI engine and `java-tools\trinity-ai\upscalers\RealESRGAN_x4plus.pth`. It stays disabled when unavailable. The upscaling window does not download models. An optional 2.81 session result requires its running engine for the initial copy. If it has left Recent jobs, choose the original file from the output folder.

## Choose or download an image model

If Trinity shows **Check failed**, the file is still in place. Wait for jobs to finish. Choose **Open folder**, move the named file somewhere safe outside that folder, then choose **Refresh**. Import a fresh copy or download the model again. If Trinity cannot read the saved choice, check the folder first and use **Use** to select a model. **Verify** checks the file again, even if it already has a badge.

1. Open **Trinity Native**. Click **Models** beside **Renderer** or press **Ctrl+M**. The library works with the renderer stopped.
2. Choose **Catalog** to see the built-in choices. For other public files, open **Hugging Face**, search by name, enter an owner and repository such as `Lykon/AbsoluteReality`, or paste a public model or file link. Review the source and its terms. Search results are candidates. Trinity checks the file header before downloading the full model.
3. Click **Download** and confirm the size. **Pause** saves progress. Resume from **Library** or discard a saved download. Resume requires space for a fresh working copy. A complete saved file can finish verification offline.
   - If the saved size changes during review, refresh and check the amount again. Trinity checks the file again before resuming or discarding.
   - **Extra copy** means the library already has a model with the same expected checksum. **Discard copy** removes just the unfinished download. Verify the installed model first if you are unsure.
   - Closing Models during a download offers **Keep working** or **Pause and close**. If the task finishes before you choose, the question goes away.
4. For a file already on this PC, choose **Import file**. Select a complete Stable Diffusion 1.5 checkpoint ending in `.safetensors` between 1.5 and 5.5 GB. Trinity keeps the original and installs a verified copy. LoRA, inpainting checkpoints, SDXL and GGUF chat models need other workflows.
5. In **Library**, click **Use**. Trinity verifies the file and remembers it for Native and Local AI renders. **Verify** checks the file without changing the selection. Finish any running jobs and choose a different model before using **Remove**. Confirming permanently deletes that managed copy. Original imports and completed pictures stay in place.

Models live in `..\java-tools\trinity-ai\models`. **Open folder** shows this shared folder. The three original files keep their names. New files use their SHA-256 fingerprint in the filename and a small JSON file for display information. Use **Import file** instead of manually renaming files. A download is checked against its published SHA-256. For imports the fingerprint is calculated locally. Choose sources you trust.

Search and download use public Hugging Face endpoints. Searches send the entered query or repository name. Downloads request a specific file at a fixed revision. Neither operation sends your prompts or pictures. This version has no sign-in for private or gated repos. Import authorized local copies instead.

## Setup and compatibility

The app looks beside its own folder for Trinity-v2.81.0 and java-tools, then under %LOCALAPPDATA%\Programs\Oracle. Media tools live in Trinity-v2.81.0\bin. The native AI runner lives in java-tools\trinity-ai\engine. Use the source package setup guide to prepare a fresh folder. Press F5 to recheck. Close Trinity before replacing verified binaries.

Native is the default for all four workflows. No web page, Java process, helper, online account or paid service is required for native rendering. The Models catalog can initiate internet requests when you ask it to.

For a soundtrack, use a supported 2.81 video renderer and choose **Soundtrack → Choose a track**. Pick a WAV, MP3 or M4A file up to 128 MiB. The **×** removes it and returns to Automatic. When local media tools are present, Trinity checks for an audio stream and displays the length when available. It checks the file contents again before sending anything. If the track changed, select it again. **Keep this source on this PC** applies to both the visual source and the soundtrack. It is on by default.

The additional 2.81 renderer choices use the separate existing Java 2.81 service on 127.0.0.1 port 8791. Other local programs can access this port. Use **Start Trinity 2.81** if it is stopped. Its preset illustrations, soundtrack controls, short AI restyles and optional ComfyUI route remain available. WebP and WebM are only accepted on compatible service routes. The **Keep this source on this PC** switch starts on. Avoid external routes for private media. ComfyUI can keep input copies. Approved helpers can receive prompts and images when sharing is enabled. Ending a service session clears its recent jobs. Original output files remain on disk.

Launch with --no-connect to postpone the first setup check. Use --start-engine to explicitly opt into starting or reusing the 2.81 service. Starting the native app normally never starts the companion.

## Keyboard

| Shortcut | Action |
| --- | --- |
| Ctrl+1 through Ctrl+4 | Change workflow |
| Ctrl+L / Ctrl+O | Focus the description or effect / select a source |
| Ctrl+Enter / Esc | Render / cancel |
| Ctrl+P / Ctrl+F | Preview image framing or a video effect / extract a frame |
| Ctrl+G / Ctrl+M / Ctrl+U | Files / Models / Upscale |
| Ctrl+S / Ctrl+Shift+S / Ctrl+R | Save a copy / save a recipe / open a recipe |
| Ctrl+H / Ctrl+T | Recent jobs / toggle native thumbnails |
| Ctrl+D / Ctrl+Shift+M | Back to draft / pause or resume the blue rain on the empty canvas |
| Ctrl+Shift+D | Switch between your two latest drafts after a replacement |
| F5 | Recheck the renderer and results |
