# Trinity v2.80.0 · Refine an image

**Refine image** uses a finished picture and an editable prompt to make another version. It works in both the desktop app and the optional browser view. Each pass creates a new image. Trinity keeps the original in its output folder and in Recent jobs for this session.

## Make a new version

1. Select a completed picture in **Recent jobs**, or wait for your current image to finish. Choose **Refine image** by the preview. Only finished still pictures have this action.
2. Edit the original prompt. Describe the finished picture, including details to keep. For example, try “Keep the lighthouse and rocky shore, add soft golden light to the windows and a little sea mist.”
3. Move the **Refinement** slider. It starts at **25%**. The number sets how strongly the model can redraw the image. It does not measure the percentage of pixels that will change.
4. Choose **Local AI** or **ComfyUI**. ComfyUI pictures start with ComfyUI selected. Other pictures start with Local AI. Make sure the chosen renderer is available. The browser also offers installed ComfyUI checkpoints when available.
5. Choose **Steps**. **Quick** uses 10 steps, **Balanced** uses 20, and **Detail** uses 32. Extra steps increase rendering time and can change texture. They do not guarantee better results. For an initial still, these presets are under **Advanced settings**, where you can also choose an exact step count.
6. Check the output size. Leave **Seed** blank for a fresh variation, or enter a whole number from 0 to 2,147,483,647 to reuse a seed. Select **Refine image** to start. **Cancel** closes the dialog without queuing a render.

| Level | What to try |
| --- | --- |
| 1–30% | Keep the composition and adjust light, texture or smaller details. Very low values can look almost unchanged. |
| 31–55% | Make stronger color or style changes. Shapes may shift. |
| 56–85% | Redraw larger parts of the scene. Expect more variation in the subject and layout. |

The first size follows the source picture up to 1,536 pixels on the long edge. Other options use 512, 768, 1,024, 1,280 or 1,536 pixels on the long edge. Sizes follow the source proportions, rounded to multiples of eight with at least 64 pixels on each side. Large sizes need more memory. A 512-pixel version is a useful starting point for SD 1.5.

## Compare or repeat

If a desktop redraw fails or you cancel it, Trinity returns to the source preview. You can adjust the settings and try again. A connection interruption is different. Open **Recent jobs** to check whether your render finished before retrying.

In the browser, choose **Return to original** after a cancelled or failed refinement while the source is still in Recent jobs. The unsuccessful job stays available for troubleshooting.

**Use original seed** copies the source picture’s seed. Clear the field for a new variation. Recent AI stills retain their negative prompt and guidance in the same desktop session (up to 50 requests) or browser tab. You can edit both before refining. Guidance controls prompt influence. Refinement controls how much of the source is redrawn. Change one at a time to compare the effect.

After a desktop refinement, click [**Compare**](examples/compare.png) or press **Ctrl+B**. Drag the line to reveal either result. The arrow keys move it in small steps. **Home** shows the new result, **End** shows the earlier picture, and **Center** restores the split. Choose **View earlier image** to branch from the previous result. Both files stay in your Library. The direct link between them lasts while both are in this session’s Recent jobs.

[Compare real passes side by side](examples/Compare-refinement-v2.80.0.html) in your browser. The examples show the [original](examples/sd-landscape.png), [25%](examples/sd-pass-25.png), [65%](examples/sd-pass-65.png) and [25% followed by 35%](examples/sd-pass-25-then-35.png). The comparison opens offline and uses the original files from this folder.

Choose the original in Recent jobs to try another variation from the same starting point. Choose the new version to refine it again. Refining an image can change details even at low settings. Save any version you want to keep handy before closing Trinity.

Refinement runs the **Image to image** workflow directly. It does not search the web or request a new prompt from Oracle. Existing [computer sharing](COMPUTERS.md) choices still apply to Local AI jobs. If you prefer to render on this computer alone, choose local-only processing first.
