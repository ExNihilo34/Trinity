# Trinity Native acceptance checklist

This is the baseline inventory from the v2 application, source and guides. Evidence and limitations are recorded in the [run record](../PROGRESS.md). An item listed here is a requirement, not a test result.

## Desktop

- **Prompt examples** on the Text to image canvas. Check both arrows, keyboard wraparound, exact prompt insertion, declining a replacement and leaving the workflow. Confirm that previewing an idea never changes the prompt or starts a render.

- **Native setup** via F6, engine status and tool search. Check missing tools, video only, missing selection, full setup, failed probes, late replies, recovery and closing without losing edits.

- **Gallery inspection** includes filtered order, crossing page boundaries, rapid changes, missing files, pinned labels, closing while loading and returning to the selected picture.

- **Inspect** a preview. Check pointer zoom, 100%, fit, keyboard movement, pan limits, resize, comparison and dismissal. Confirm the studio draft and divider remain unchanged.

- **Find a tool** with Ctrl+K, F1 or the magnifier. Search by words or shortcut. Check arrows, Enter, mouse selection, clearing, no matches, Escape and clicking outside. Confirm every workflow restores its own draft and resizing keeps the menu in view.

- **Preview framing** before entering a prompt or installing an image model. Check fit, crop, a size requiring internal padding, cancellation, changed files, return to draft, and no output or history changes. Compare the camera start and end after fitting.

- **Model checks** cover a damaged choice, locked neighbors, malformed descriptions, stale and replaced files, recovery from an interrupted install and a selectable repair filename. For the full offline exercise, run `dotnet run --project checks/ModelLibrary -c Release -- --synthetic` and `dotnet run --project windows/tests/Layout -c Release -- windows/.build/qa --large` from this folder after building. Allow 5 GB free for the temporary checkpoints.

- **Model confirmations** include paused progress, changed or duplicate copies, unsafe links, discard, decline, cancellation, stale close requests and tasks ending before a decision.

- **Pending labels** stay tied to the original across search, favorites, F2, refresh and file changes. Check returning to the file, cancel, apply, close confirmation and conflict review including a change during that review.

- **File identity** includes separate installations, equal-size replacements, old labels, clearing a star, filtering, returning to the older reader and selecting the same name twice. Check both preview and original dimensions, rotated pictures, video time and audio presence.

- **Library recovery** keeps media browsable when notes cannot be read, distinguishes Java and Native problems and retries in place. Verify damaged and newer entries, simultaneous saves, locked files and recovery without overwriting stored notes.

- **Compare** includes image edits, camera start and end, color grades and enlargements. Check both full views, keyboard and pointer positioning, portrait gutters, unequal shapes and the visible pixels on both sides.

- **Source checks** include private previews, draft recovery, unsupported formats, damaged and missing files, cancelling and dropping one file at a time. Check both native formats and the additional service types.

- **Custom sound** for compatible service video routes with WAV, MP3 and M4A, selection, removal, changed files, audio duration, private upload confirmation and synthetic sound through animation and grading.

- **Replaced drafts** with separate previous settings per workflow, zero seed, negative-only prompt, recipe and variation swaps, Ctrl+Shift+D, source playback and exact original for comparison.

- **Close during work** with Keep working, Cancel and close, Stay open and Finish and close. Confirm cleanup, exit and the state of completed jobs.
- **Blue Matrix canvas** with a pause and resume control, Ctrl+Shift+M, saved motion preference, reduced motion, static headers and no animation over media. Ctrl+D returns to the draft.

- **Launch** from Explorer, cold start with or without tools or models, disconnected launch, explicit service start, check status, refresh, identify selected model, open and close all windows, stop only owned idle services.
- **Workflows** named Text to image, Image to image, Image to video, Video to video. Keep independent drafts across changes. Keyboard and mouse selectors, examples, prompt count, optional negative text, multiline entry, visible defaults, advanced controls, clear and replace source, browse Files, picker and file drop.
- **Native images** with the installed SD 1.5 checkpoint. Random or fixed seed including zero. One through four sequential results. Preset, custom and large two-pass sizes. Steps and guidance. Strength, crop or fit when editing. Original stays available. Validate dimensions, memory failures, missing or changed files and model changes.
- **Native video** with PNG and JPEG inputs for Push in, Pull back, Pan left, Pan right or Hold. Check the two endpoints. FPS, total frames, time and fitting. Grade the first frame and export an SDR MP4 with Cool shadows, Warm film, Monochrome, High contrast or Soft fade. Preserve or mute audio. Keep visual duration, orientation and size.
- **Service choices** for a matching local 2.81 installation. Preset Java illustration, local model and ComfyUI. Checkpoint choice, route checks, private source flag and confirmation before sending, available and unavailable workflows, browser-free start and stop. WebP and WebM only where supported. Camera prompts, sound options, soundtrack, segments, flicker reduction, restyle and grade strength. Queue, cancel, status, history, preview, PNG, MP4 and compatible project export.
- **During work** check elapsed time, progress when known, stopping, mid-task close, source replacement, no internet, offline startup, invalid input, clean cancellation and retry. Confirm no stale output action after a failure.
- **Result** view dimensions, type, model or effect, seed, audio and duration when applicable. Open recent jobs, switch thumbnails, hide and show strip, compare with slider and drag, reuse prompt and seed, variation, refine, animate, restyle, play, upscale, extract frame, save separate copy. Never replace an original.
- **Recipes** save settings to a new .trinity.json file, review and open each workflow, handle model differences, forget source paths and require explicit generation. Reject invalid documents before changing a draft.
- **Keyboard** Ctrl+1–4, Ctrl+O, Ctrl+L, Ctrl+Enter, Esc, Ctrl+P, Ctrl+F, Ctrl+G, Ctrl+M, Ctrl+U, Ctrl+S, Ctrl+Shift+S, Ctrl+R, Ctrl+H, Ctrl+T and F5. Focus and tab order. Small laptop, normal desktop and 3440 × 1440 layouts.

## Other windows

- **Files** read prior version folders, empty state, paging, selection, thumbnail errors, search by name, label, date and version, filters, favorite and label changes, refresh, add and save a copy, show in folder, play, edit, animate, grade and upscale. Missing, changed, linked and conflicting names, corrupt catalog, no write permission.
- **Frame** browse and result access, first and last frame, quick scrub, keyboard steps, seek failure, cancel, save full-size PNG, save and refine. No implicit overwrite.
- **Upscale** local and session source, 2× and 4×, Lanczos and compatible Real-ESRGAN, alpha, 16-bit, rotation, video audio, limits, split, zoom, pan, fit, cancel, save to Files or separate copy, close with pending work.
- **Models** inventory, selection and removal guard, verify, import, catalog, public search by name, repository and link, file selection, license link, download, pause, resume, discard, refresh and folder access. Fail closed on verification, server, path or space error. Use disposable fixtures for changes.
- **Separate Companion compatibility** one authorized device session, local-only control, start and end, Java or AI create, refine, cancel, refresh, save, enlarge and save a copy. Reject stale actions and other origins. No embedded interface in the desktop. No changes to networking or the user's devices.

## Data to preserve

- Prior Trinity-vX.Y.Z output folders and external originals. PNG, JPEG, MP4, existing Mnemosyne projects, service inputs, audio and optional reference media.
- Local library labels and stars in media-library.json. Recipe format 1 files, model selection, checkpoints, model metadata, paused downloads and optional upscaler model.
- Older Java profiles, training examples, favorite indexes, jobs and sharing configuration remain in their owning installation. Do not change these to make a test pass.
- Drafts, previews and recent native jobs were session-only in v2. No automatic prompt logging or transmission. Never copy private media for testing.
