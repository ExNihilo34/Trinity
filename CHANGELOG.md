# Trinity changelog

## v4.5.0

- **Size of everything.** Make the whole window larger or smaller, from 90% to 150%, in Settings or with Ctrl and + or −. It is remembered. This makes text easier to read on a wide or high-resolution monitor.

## v4.4.1

- Fixed: in the smallest window, the description box in Edit was squeezed to a few letters. The source now shows as a small picture there, and its name appears when you point at it.
- Fixed: a source picture that was slow to load could cover a preview, a result or a batch opened right after it.

## v4.4.0

- **Pick several results.** Hold Ctrl or Shift in the gallery to pick more than one. Then favorite, copy, save or recycle them together.
- **Work from the full-screen viewer.** Every action is on a bar under the picture, so you can go through a batch with the arrow keys. Delete recycles the one you see and moves on to the next.
- The gallery's Recycle Bin question says how many results it is about.

## v4.3.0

- **Make four more like this.** One button on a picture makes four new ones from the same words and settings.
- **Progress on the taskbar.** Trinity's taskbar button fills while something renders. It flashes once when everything is finished and you are in another window.
- Batches use the width of your window. On a wide screen the pictures sit side by side and show much larger.
- Pictures open almost at once in the gallery, the viewer and on the canvas. Trinity reads its own PNG files directly instead of starting a helper program for each one.
- Trying a stopped render again puts it back in its place in the batch.

## v4.2.0

- **Menus you can see.** Styles, color looks and camera moves now show a sample picture of each choice. Trinity made every sample itself, with the same scene each time so they are easy to compare.
- **Light around your picture.** The canvas, the viewer, Enlarge and the gallery glow softly with the colors of what you are looking at. It is worked out once per picture and uses no power while you look.
- **A queue you can change.** A Queue button on the left shows what is rendering, waiting and finished, including work from a phone. Move something to the front, stop it, or run it again. Ctrl+J opens it anywhere.
- **Batches in a grid.** Ask for several pictures and they form side by side. Open one, then go back to the rest with one click.
- **Earlier descriptions.** Find and reuse words from before, with their style. Ctrl+H.
- A new *Classic* shape, 640 × 480, and tidier rows of shapes.
- Messages no longer cover titles or the buttons above a new picture. They clear when you change pages, except problems, which stay until you have had time to read them.
- The gallery keeps two columns in a small window and gives the preview more room in a wide one.
- Enlarge and the source chip show a result's name instead of its file name.
- Fixed: the player cut the last part off the scrubber on videos that don't last a whole number of seconds.

## v4.1.0

- **Phone link.** Trinity can now answer the Trinity iPhone app directly. A paired phone can ask for pictures, edits and videos, watch them form, stop them and see the gallery. The PC does the work and keeps the files.
- It is off until you turn it on in **Settings**. Each phone pairs with a code that works once, everything is encrypted, and connections from the open internet are dropped. [How it works](docs/PHONE.md).
- This replaces the separate Companion from v3, which needed the Trinity 2.81 service, a browser and a new session every hour.

## v4.0.0

Rebuilt from the ground up. The engine rules that kept files safe in v3 stay. The window, the way work is run and most of the picture code are new.

- **One window.** Create, Gallery, Enlarge, Frames, Models and Settings are pages. Nothing opens in a separate window any more, and every page scales from a small laptop to an ultrawide screen.
- **Keep working while it renders.** Work goes into a queue. The picture appears step by step, with the time left, and you can stop one item or all of them.
- **Paint an edit.** Brush over the part that should change. Everything outside the paint is copied from your original, pixel for pixel.
- **Faster.** The whole picture pipeline runs on the graphics card and a checked model stays ready. A test picture took 18.8 seconds instead of 35.4. If the card runs out of memory, Trinity repeats that step on the processor.
- **Ten looks, more shapes and seamless patterns** for pictures. **Eight eased camera moves, loops and composed ambient music** for videos. **Nine color looks with an amount, and steadying** for video color.
- **Videos play inside Trinity**, and MOV, MKV and WebM files are accepted.
- **Nothing is forgotten.** Drafts, window size and the settings behind each result come back after a restart. **Use these settings** in the gallery repeats a result.
- The gallery deletes to the Windows Recycle Bin, never permanently.

Replaced or removed:

- The routes through the Trinity 2.81 service, ComfyUI and helper computers are gone from the window. They needed a second program to be running and could send a file somewhere unexpected. Every task they did now runs inside Trinity. Trinity 2.81 itself is untouched.
- The separate phone Companion is not part of this version, because it depended on that service. A direct phone connection replaces it in v4.1.0. The v3.4.0 release still contains the old one.
- The word that used to follow the name Trinity is gone from the app, its files and its documents.

## v3.4.0

- Read four starting ideas with the arrow buttons on Text to image. Use the keyboard's left and right arrows while focused there. Use this prompt puts the previewed words in the editor. A different existing prompt still requires confirmation.
- Refined the canvas controls, prompt position indicator and first-picture guide. Replaced the old illustration links with four reviewed Windows screenshots from the test studio.

## v3.3.4

- Click the engine status, press F6 or search for setup to see which tools are present. Check again after adding files. This check does not download tools, load weights or start a render.
- The status panel explains missing components and leads to Models. The compact Start 2.81 button keeps Refresh in reach on narrow screens.

## v3.3.3

- Open Inspect on a gallery preview or press Ctrl+I. The arrows and Page Up or Page Down follow the filtered list, even between pages. Done returns to the file in view.
- The viewer clears the last image before trying the next file. If a picture has moved or changed, it offers recovery instructions and leaves the navigation available. Draft labels remain attached to the original item.

## v3.3.2

- Choose Inspect under a picture or use Ctrl+I for a window-filling view. The wheel zooms around the pointer. Drag or use arrows to pan. Press 0 to fit or 1 for one screen pixel per preview pixel.
- Press C to switch comparison sides and Esc to return. The header identifies the preview and its actual pixel size. Inspect uses only the displayed bitmap, which may be smaller than the saved file.

## v3.3.1

- Files → Folders shows the result and model locations used by this session. Selecting paths does not create folders or change installations.
- Opening a missing models folder no longer creates an empty tools installation that would block first-time setup. The guides distinguish new setup, existing installations and the optional service.
- Source backups use an explicit file list. Packaging rejects links and invalid paths before creating a release.

## v3.3.0

- Use the magnifier, Ctrl+K or F1 for a searchable menu. Try “animate picture”, “enlarge” or “star”. Results include keyboard shortcuts and actions for the current selection.
- Type to narrow the list. Choose with arrows and Enter, click a row or dismiss with Escape. Short lists shrink under the search box, which stays put. Clearing the search leaves the draft alone.

## v3.2.1

- Studio shows the original pixel dimensions and byte size for a locally decoded source. The canvas shows its shape and aspect ratio. Unknown dimensions stay hidden.
- A draft, render batch, history entry, frame extraction and export check which file you reviewed. Replacing the file with another of identical size and timestamp now requires reviewing it again.
- A saved recipe still carries no file identity or local path. File checks stay in memory.

## v3.2.0

- Upscale keeps both methods in view at the smallest supported size. A blue Matrix header, check marks, larger dimensions and a separate status row make the source, selected options and next action easier to see.
- Upscale ties processing to the file you previewed. The window close button waits for cancellation and cleanup. Cancel alone returns you to the same picture.
- Save to Files still creates a separate result. The comparison view and the original stay available after saving.

## v3.1.7

- Files indexes search text in memory, sorts and counts large selections off the interface thread, and reuses video totals when paging. Closing, refreshing or typing a new query retires the old results.
- A blue search indicator shows when results are updating. The old gallery stays visible with file actions disabled while you keep typing.
- Suppress the final copy-cancelled message after a deferred close.

## v3.1.6

- Files shows the actual percentage and size transferred. Escape cancels. Closing during a copy waits for cleanup and still protects unsaved labels.
- Copies keep the source open through validation and final publication. No existing file gets overwritten. Upscale and frame exports share this background writer.
- Recheck a thumbnail's file identity after decoding before adding it to the cache.

## v3.1.5

- Files saves labels and stars in the background. A blue saving indicator appears while the catalog is locked. Repeated actions cannot submit another save.
- Closing during a save waits for the result. Stay open or Esc withdraws that close request. If the write fails, the draft remains editable. Saving a favorite still protects an unsaved label.
- The gallery keeps the selected thumbnail fully visible as rows change. Its disabled state now retains the dark Matrix background.

## v3.1.4

- The blue Matrix frame tool now has a resolution indicator, Previous and Next controls, an editable clock and keyboard shortcuts. Enter seconds or a time, then press Enter. Press Esc to undo typing.
- A pending or invalid time blocks both save buttons. The selected PNG stays locked through saving. An unfinished seek cannot restore buttons after closing and the save controls prevent double submissions.

## v3.1.3

- Image to image has a Preview framing button and Ctrl+P shortcut. Check the exact source area, fit, and bars at the requested size before writing a prompt or installing an AI model. A fine frame and size badge identify the preview. Nothing is saved to your gallery.
- Camera controls explain that zoom and pan can trim a fitted picture. Changing fit or dimensions returns to the source.

## v3.1.2

- Result actions fit on one row. On narrower windows, More keeps the original variation, recipe and prompt controls together. The menu closes on Escape, resize or a change of result.
- Recent jobs show the seed or video size first. The expanded list has more room for the description.

## v3.1.1

- A live status card replaces the welcome prompt while Trinity works. It shows the current task, elapsed time, and submitted settings. A smaller card appears over pictures.
- Batches now distinguish the running image and seed from edits for the next draft. The progress indicator uses reported stages and real counts. The time display stays separate from screen reader alerts.
- Once the last result has been saved, stopping its preview leaves the file intact. Cancelling a camera preview and dismissing an open dropdown are distinct from stopping a render.

## v3.1.0

- The four workflows stay together on an ultrawide display. The active workflow has a blue underline, keyboard focus gets a separate outline and shortcut hints appear only with room to spare.
- The prompt expands on tall displays. The opening canvas has a scalable Trinity mark with a fine blue ring, one example action and a direct file choice in source workflows. You can refresh recent jobs before you have any.
- Adjusted the comparison divider to follow how Windows rounds image sizes on the display.

## v3.0.10

- A blocked model, damaged selection or unreadable description no longer hides other readable models. The manager warns you if the saved choice is missing and asks you to choose a model.
- The Verified badge follows the file that passed. A failed integrity check shows the exact filename and steps to replace it safely. The original stays in place.
- An interrupted installation can finish without overwriting its existing description.

## v3.0.9

- Model downloads now check the size and identity of the partial file and its saved details again under the library lock. Discard targets the exact reviewed file. A second window can no longer silently discard later progress.
- Paused downloads have a progress bar. If the same model is already installed, the extra copy stays visible and can be discarded separately.
- The blue Matrix model manager has a new header, clear prompts and compact layouts. Finishing while a close question is open dismisses the stale question. The next operation stays independent.

## v3.0.8

- A pinned bar identifies the file being labeled. It keeps the draft while searching, refreshing, editing favorites or selecting another picture. Choose the filename to find it again. Only one label draft is open at a time.
- If the stored label changed in another window, compare both versions before replacing it. Closing Files or continuing into the studio with an unsaved label asks before discarding. The initial keyboard focus is on Keep editing.

## v3.0.7

- Newly saved favorites and labels use the Windows file identifier, recorded as a local fingerprint. Two installations can keep different notes for the same filename. The original pictures, earlier catalogs and Java stars are never moved for this.
- Files shows original display dimensions, file size, original filename under a label, video duration and audio presence when available. It reuses the preview read and rechecks the selection before showing it.
- A selected tile stays in view when the window changes size. The gallery no longer reuses previews from an equally sized replacement with the same date.

## v3.0.6

- Files now keeps a visible warning and Retry button when the catalog cannot be opened. Browsing and safe copies stay available. Problems reading older Java stars leave the app labels and stars editable.
- Damaged, ambiguous or newer notes block edits before any rewrite. A save keeps the selected file open while publishing. Separate messages cover busy files and write permissions. The v2 note format is unchanged.
- Rounded image tiles show a clear selection mark. The full-width blue Matrix empty view offers Add a copy or Clear filters as appropriate. The Files guide explains recovery.

## v3.0.5

- The canvas labels identify the visible halves. Buttons at the ends of the slider now show the full result or original. The labels also follow the start and end of a camera move or a color grade.
- Studio and Upscale share a cyan divider handle, keyboard controls and a clear full view without a divider. Move the slider with the arrow keys. Home and End show the two pictures and Space restores a fifty-fifty split.

## v3.0.4

- The blue Matrix interface now has clearer text, deeper blue panels, brighter active controls and a thumbnail with file type, size and an explicit remove button. Both the card and canvas light up for a file drop.
- Trinity checks a preview before changing a draft. Cancel a slow check, reject a broken source or decline a replacement without losing the old selection. A confirmed replacement is reversible with Ctrl+Shift+D.
- Direct and service formats now have separate checks. WebP and WebM need a compatible 2.81 renderer and local media tools. A missing preview no longer silently replaces the source. A video preview checks the first frame only.

## v3.0.3

- The local-only choice now covers the selected soundtrack as well as the picture or video. Check the contents before upload, hold both files still while sending and require confirmation from the renderer for private uploads.
- See the audio duration when available, remove a track without losing the rest of the draft and keep the first track if a replacement fails.

## v3.0.2

- A replacement result, variation or recipe can now be undone with **Switch to previous draft** or Ctrl+Shift+D. Switch again to return to your edits. The two drafts stay in memory only until the next replacement or exit.
- Protect drafts containing just a seed or negative prompt. Keep tuning separate by renderer and discard a prior soundtrack when preparing a new video source from a result.
- Compare only against the same original picture. Reusing a result hides its Save action and keeps video playback available.

## v3.0.1

- Closing during a render offers **Keep working** or **Cancel and close**. A save in progress gets time to finish. If the service cannot confirm a stop, Trinity stays open and explains how to check the job.
- Cancel a preview without losing the saved file. Old Save actions are cleared. The media worker releases both output streams before removing scratch files.

## v3.0.0

- Rebuilt the Windows workspace around four independent drafts. The running job keeps a snapshot of its inputs. You can edit the next prompt while an image is being made. Use **Back to draft** or Ctrl+D to get back to your input.
- Replaced the mountain illustration with Trinity's blue Matrix rain. Pause it with Ctrl+Shift+M or the button on the canvas. The desktop draws its own letters. They stop moving when the window is inactive, covered by a result or minimized.
- Kept the triangle, added a summary of what the next click will make and improved keyboard focus. The split view now lines up pictures of different shapes. Labels, dates and names support multi-word searches. Files shows older Java stars without changing them.
- Fixed fitting images before adding bars, leaving Save attached to the wrong result, and closing a frame export mid-save. Cleanup problems no longer hide a successfully saved result.
- Kept the direct engines, recipes, Java service adapters, model tools and separate companion. No automatic migration of earlier files. Only the rain preference is new on disk.
