# Model profiles and training in Trinity v2.80.0

Start with **Profiles** in Studio. On the desktop you can press **Ctrl+Shift+P**. The desktop and browser share the same profiles on this computer. Choose **Training guide** in Profiles for an offline reference, or press **F1** in the desktop profile editor.

## What do you want to keep?

| Goal | Pictures to supply | What Trinity saves |
| --- | --- | --- |
| Reuse a favorite model, size and settings | None | The model choice, workflow, sharing mode and render settings |
| Recreate a color palette | 1–12 stills with similar colors | The setup plus a learned adjustment for shadows, midtones, highlights and saturation |
| Keep a subject in a similar composition | 2–12 different views with similar framing and pose | The setup plus a small model of shared shapes, colors and their variations |

A setup alone does no training. Color training changes the finished picture on this computer. Subject training makes a guide that can be sampled directly or redrawn by Local AI. Neither training method modifies the base image generator.

## Try a subject

Imagine you want a red sailboat in several paintings. Start with three different pictures of the boat seen from the same side, all with the mast near the center. Keep the horizon and size of the boat similar. Small changes in light and position help Trinity learn variations.

1. Choose **Text to image** and a size up to 1536 pixels per side. For a quick offline guide choose **Java**. To draw the scene from a prompt as well, select **Local AI** and set **Computers** to use this computer only. Check [Models](MODELS.md) if you need a local image model.
2. Open **Profiles**. Choose **Subject and composition** on the desktop or **Learn a subject guide** in the browser. Give the profile a name such as *Red sailboat, side view*.
3. Add PNG or JPEG pictures from your computer or choose **Add from Recent jobs** for finished stills in this session. Use pictures you have permission to train with. You can mix both sources.
4. Review the numbered list. The first picture sets the shape of the learning area. **Make first** changes it. Remove duplicates and photos where the subject is cut off. The controls leave your original files alone.
5. Choose **Train and save** on the desktop or **Train subject and save** in the browser and confirm. When training finishes, select the saved profile and choose **Use profile**.
6. If Trinity warns that the output size will crop your guide, choose **Match framing**. This keeps the longer edge and rounds the other to the nearest supported size. Check **Preview subject** on the desktop or **Preview guide** in the browser.
7. Try another seed until you like the arrangement, then use the preview seed. Keep the same dimensions. With Java, generate the guide as it appears. With Local AI, try the prompt *A small red sailboat on calm blue water, soft afternoon light, watercolor on textured paper*. Start at **40% redraw**.

With Local AI, lower the redraw to hold on to the shape or raise it to give your prompt more influence. A new seed can change the guide. For an existing result, use [Refine image](REFINEMENT.md) to experiment without replacing your first picture.

The guide has up to 120 cells along its longer side. Enlarging it cannot recover fine details such as letters on a hull. Very different viewpoints may blur together. Trinity cannot guarantee a likeness or reliably invent the reverse side of a subject. The Java guide ignores the prompt. Use Local AI for a new scene based on the prompt.

## Try a color palette

1. Start a still-image workflow. Open **Profiles**, give it a name such as *Warm sunset* and add a few pictures with the lighting you like. Choose the color training option and confirm **Train and save**.
2. Choose **Use profile**, then **Preview colors**. Compare the original lighthouse with the changed picture. Look at the swatches and the black-to-white strip. If shadows lose detail, move the mix closer to zero.
3. Choose **Use mix** on the desktop or **Use this mix** in the browser. This changes your current draft. At 0% Trinity skips the color treatment. At 100% it applies the entire learned adjustment.
4. Generate a picture to see the effect on your scene. To compare two mixes, keep the size, prompt, renderer and seed the same.

A color model captures a palette. It cannot add the sailboat to another scene. Use subject training or a model that can draw from a prompt for that.

## Reopen, change or copy a model setup

Open **Profiles**, press **Ctrl+F** and search by name, model, renderer, training type or image size. Combine words in any order, such as **sunset 768x512 color**. Accents and filename separators are optional. Choose **Use profile**. Check the prompt, media, web search and sharing settings before you generate. A profile never starts a job, downloads a model or switches on sharing. **Detach** keeps the visible settings and stops applying the profile. Press **F2** to rename a selected profile. For a setup you use often, choose **Move to top**. In the saved list you can also press **Ctrl+Home** on the desktop or **Alt+Up** in the browser. This changes the shared order and leaves the current Studio selection and any draft examples alone.

| I want to… | Action |
| --- | --- |
| Keep a reusable setup without training | Save with the example list empty using **Save profile** or **Save as new**. |
| Change the active profile's settings | Adjust Studio, open Profiles and select the active profile. Review **Update saved settings** and confirm. |
| Keep two color mixes or redraw strengths | Enter a new name, leave the example list empty and choose **Save trained variation**. Confirm, then choose **Use profile** to switch. |
| Learn from different examples | Choose the new pictures and enter a different name. Choose **Train and save as new** on the desktop. In the browser use **Train subject and save** or **Train and save**, depending on the training type. |
| Revisit settings used by a recent result | Open **Recent jobs → Job settings** on the desktop or **Settings** beneath the browser preview. Load from a compatible profile. Review your current media separately. |
| Refine with a saved base model | In **Refine image**, select a compatible renderer and still profile. The base model runs without reapplying the profile's training. |

Updates keep the model, sharing mode and learned data. Variations have independent copies of the learning. Deleting the original leaves its variations intact. Blank seeds mean random. Zero is a valid repeatable seed.

## Common problems

- **An example failed.** Check the item number. Each picture must be a readable PNG or JPEG up to 25 megapixels and 32 MiB. Training reads supported phone rotation metadata. Transparent centers, duplicate pictures and nearly identical subject examples can prevent learning.
- **Recent picture missing.** Recent jobs belong to the open session. If you have a saved image, add it from disk. A video cannot be used directly.
- **Wrong crop.** Choose a first example shaped like the output you want. A portrait photo mixed with landscapes loses part of the scene. The crop estimate compares shapes. Inspect the preview for exact placement.
- **Model unavailable.** Check [Models](MODELS.md) and [Computers](COMPUTERS.md). The profile remembers the requested model and route. A helper needs the same model. Subject training and subject rendering run on this computer only.
- **Another window saved changes.** Refresh the profile list and reopen the current version before editing again.

## Keep your examples private

Trinity keeps profiles under `.trinity/profiles` inside your home folder by default. A separate data directory uses its own `profiles` subfolder unless configured otherwise. Keep this folder private. It can hold 64 profiles or 4 MiB, whichever comes first. Earlier color profiles load automatically. Saving a trained mix or redraw setting upgrades the profile format to version 3, which older versions cannot read.

Training copies stay local. The editor releases staged copies after training or a failed batch. Unclaimed training images expire after ten minutes, with cleanup running once a minute. The profile omits original files, prompts, filenames, camera metadata and pairing details. A subject model can still reproduce recognizable subjects and backgrounds. Delete each saved variation separately to remove its learning. Your source pictures, queued renders and saved output remain.

Web references and helper rendering are unavailable for trained subjects. In the same session, edits, refinements and animations made directly from those results stay on this computer. In the desktop Library, **Keep this file on this computer** starts checked for each file. Selecting another file turns protection back on. Leave it checked for private images and videos. Clearing it allows the selected file to be sent to configured helpers or ComfyUI. A picture exported and opened again through the file picker is treated as a new source. Check sharing before importing a private picture.

[Back to Trinity](README.md) · [Local API](API.md)
