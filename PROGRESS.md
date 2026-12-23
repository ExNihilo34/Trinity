# Trinity overnight rebuild

## Current state

The current tested candidate is v3.4.0 after 27 runs. The rollback release remains v2.0.0 at 0726600. Times are Pacific. Stop feature work at 4:15 AM on December 23, 2026. Review every candidate commit before the 4:50 AM publication deadline. The complete private brief is in the local project record only.

## Review before the first design

I checked both Java commits and their release notes, the archived native preview and v1 source, the five v2 checkpoints, and v2's working source, guides and test reports. The 77 working files matched the repository. The earlier Mac preview and 2.81 service are separate products or dependencies. Only the Windows project and its repository are in scope. I found the 28-role Syndicate v2.9.0 roster in the earlier build. The Coordinator sets scope. The Product Designer and Creative Director review screens. The Librarian and Continuity Editor compare builds. The Tester and Auditor check failures and release risks independently. The Integrator owns the final build and tests.

| Build | Worked | Broke or caused friction | Unfinished or unverified |
| --- | --- | --- | --- |
| Java 2.15 | Four workflows, comparison, model selection, local rendering and optional helpers | Many separate setup and service steps | Native Windows integration and independent desktop rendering |
| Java 2.80 | Library privacy defaults, reusable profiles, subject guides, audio and recovery | Jobs and saved files use different histories. Some workflows depend on local services. | Guide training has limits with fine detail and changing viewpoints. The native editor does not expose those Java features. |
| Native previews through v1 | WPF drafts, gallery, upscaling, download checks and separate companion | Rendering required the right 2.81 service and port. A previously started service could be busy. | Mac hardware and device connections were unverified |
| v2 checkpoints 1–2 | Direct image, animation and grade engines. Real GPU edits and sequential variations. | Cancel could leave a partial MP4. Retrying the specific locked files fixed the observed problem. | No visual overview of variants at first |
| v2 checkpoints 3–5 and release | Small thumbnails, explicit recipes, frame capture, grade and camera previews, verified releases | The form can hide important controls below a long scroll. Session results can remain on the wrong workflow. A running render disables almost the entire workspace. | Scripted layout tests skip some real interaction paths. Model downloads, full movie tests, physical devices, external helpers and accessibility still need separate evidence. |

## Review constraints

Preserve existing workflows and file formats, local labels, favorites, models and user media. Previous builds are read-only. Use isolated tools and synthetic inputs, leaving personal data where it is. The actual repository is the checkout that contains this file. The companion and Java source must stay compatible and separate from the desktop. The desktop may never open or embed a browser. Never put backups, test output, credentials or personal media into a commit.

## Next ideas

Complete clean installation, archive, regression and privacy checks. Keep v2 available for rollback until personal library and device compatibility are confirmed.

## Preflight and short plan

The v2 backup contained 368 files, including the original working tree, release and uncommitted notes. Extraction and per-file SHA-256 comparison passed. The restored v2 desktop responded and closed cleanly. The [feature and data inventory](native/CHECKLIST.md) defines regression scope. External read-only notes include Trinity v0.2, all five desktop previews, four companion previews and the 2.80 and 2.81 guides. They confirm the full workflow names, triangle, blue palette, visible renderer status, privacy and keyboard shortcuts are part of the product.

1. Rebuild the workspace around a single editor state for each workflow, a separate result selection and immutable native render requests. Keep proven codecs, model checks, file catalog and service adapters. Use .NET 10 WPF and native Windows controls throughout.
2. Protect originals first. Exercise switching during work, cancelling, missing output, invalid input and offline startup, using isolated sample files. Review the real executable and compact and ultrawide views before accepting a build.
3. Grow from verified releases only. The largest risks are displaying a different result than the one saved, losing a draft, changing a private route and abandoning an unfinished file. Keep each rollback independent of the installed app.

The design follows Microsoft's [WPF dispatcher model](https://learn.microsoft.com/en-us/dotnet/desktop/wpf/advanced/threading-model) for short UI updates, [data binding](https://learn.microsoft.com/en-us/dotnet/desktop/wpf/data/) for a single view of each draft, [progress guidance](https://learn.microsoft.com/en-us/windows/apps/design/controls/progress-controls) for unknown versus measurable work, and [cooperative cancellation](https://learn.microsoft.com/en-us/dotnet/standard/threading/cancellation-in-managed-threads) for stopping owned tasks. Web sources were read as reference material only.


## v3.0.0 · Workspace rebuild

- The [changelog](native/CHANGELOG.md) describes the new studio, isolated settings, blue Matrix design, file library and rendering fixes. The native code draws cached strips based on the original Trinity glyphs and colors. Microsoft documents [drawing performance](https://learn.microsoft.com/en-us/dotnet/desktop/wpf/advanced/optimizing-performance-2d-graphics-and-imaging) and the [Windows animation preference](https://learn.microsoft.com/en-us/windows/win32/api/winuser/nf-winuser-systemparametersinfow). The [pause guidance](https://www.w3.org/WAI/WCAG22/Understanding/pause-stop-hide.html) informed the button and shortcut. The extra upscaler test used the [official Real-ESRGAN release](https://github.com/xinntao/Real-ESRGAN/releases/tag/v0.1.0) verified against Trinity's existing digest. No new runtime dependencies.
- Passed the Release build, 64 local client requests, model, path, download, recipe and file checks. The running Windows app passed workflow, setting, example, invalid input, Models, Upscale and exit tests. Reviewed WPF screenshots from compact views through 3440 × 1370 content. Offline layout tests use simulated engine status. Rendering tests use the actual tools.
- Direct tests passed a two-pass 1024 × 832 image, batch seeds 240 and 241, prompt editing mid-render, private refinement, broken history selection, all five camera movements, five grades, frame extraction, cancellation and 2× and 4× real AI enlargement. Tested a two-frame 8K upscale, rotation, transparency and 16-bit images. The first new history assertion mistakenly expected an empty view on return. The regression test now requires the exact original source, hidden result controls and disabled Save.
- Passed all 61 original headless Java suites under an isolated [Corretto 8](https://docs.aws.amazon.com/corretto/latest/corretto-8-ug/downloads-list.html) 8u514, Java 2.81 loopback generation, private edit, project export, audio animation and grade. The companion's local service rejected stale and unauthorized actions and completed a 512px render and both enlargement sizes. No real remote device was paired.
- Passed in-place checks of earlier public sample media and both types of favorites. The originals and test catalogs were unchanged. Personal files are outside the approved test boundary. Actual saved library, physical devices, external ComfyUI, assistive hardware, full service combinations and some OS link fixtures remain unverified. Treat as a candidate and keep the previous release available.

## v3.0.1 · Safe shutdown

Repeated checks exposed an interrupted input check, ambiguous dialog detection, one prompt or seed mismatch and a failed cancellation exit. The driver now verifies a dedicated background window and selects dialogs by their controls. Selection is announced after restoring the form. The worker no longer relies on blocked pipe reads observing cancellation. Exact causes of individual intermittent failures remain uncertain. One cancelled check left an empty test directory outside the release.

After fixes, 20 consecutive Windows process checks passed, alternating normal shutdown with cancellation of an active 80-step render after first declining to close. All ten cancellations verified normal exit and no remaining output or work folder for that job. Real encoder cancellation, five camera moves and five grades passed three rounds. Four layout and video passes included 1,280 rapid workflow selections with edits. Reviewed compact and laptop screenshots. Release, client, local service, companion and previous sample checks passed. Existing OS link gaps remain. Unresponsive external servers during shutdown are unverified.

Reviewed Microsoft guidance on [window closing](https://learn.microsoft.com/en-us/dotnet/api/system.windows.window.closing?view=windowsdesktop-10.0), [focus](https://learn.microsoft.com/en-us/dotnet/desktop/wpf/advanced/focus-overview), [non-activating windows](https://learn.microsoft.com/en-us/dotnet/api/system.windows.window.showactivated?view=windowsdesktop-10.0), [process termination](https://learn.microsoft.com/en-us/dotnet/api/system.diagnostics.process.kill?view=net-10.0) and [redirected output](https://learn.microsoft.com/en-us/dotnet/api/system.diagnostics.processstartinfo.redirectstandarderror?view=net-10.0).

## v3.0.2 · Reversible drafts and accurate originals

An existing grade test caught the loss of playback when clearing old result actions. Restored source playback separately and kept the assertion. Confirmed a still proof hides playback. External player launch remains untested. Checked exact source identity, same-name reselection, zero seed, silent draft replacement prevention, swapping across workflows, variation and recipe recovery. Inspected the compact recipe screen, edit and grade views. Passed both running Windows checks, rapid navigation, all offline checks, GPU batch and private edit, native video and cancellation, companion and Java loopback checks. No external library or format changes.

## v3.0.3 · Private soundtrack checks

The isolated Java 2.81 service confirmed a private WAV upload. Checked the actual tone sequence after looping, trimming, and grading including a generated-score control. Six Java jobs, local AI creation and refinement, companion API checks and 68 client requests passed. WAV, MP3 and M4A tests caught deleted files and same-size replacements with unchanged timestamps. Rejected video disguised as audio. Examined compact and standard layouts, fixed the scroll test to check the top first and the audio controls after scrolling. Both real Windows runs passed. Only WAV was verified through a full custom soundtrack render. Remote helpers and hardware audio playback were not used.

Used [FFprobe](https://ffmpeg.org/ffprobe.html) and [format options](https://ffmpeg.org/ffmpeg-formats.html) to validate local streams, and Microsoft guidance on [sharing files for reading](https://learn.microsoft.com/en-us/dotnet/api/system.io.fileshare?view=net-10.0) and [asynchronous file checks](https://learn.microsoft.com/en-us/dotnet/api/system.security.cryptography.sha256.hashdataasync?view=net-10.0).

## v3.0.4 · Check the source before changing a draft

Tested private file previews, missing and damaged inputs, removal, simultaneous selection, duplicate and declined replacement, cancellation and a real WebP preview in the editor. Core checks covered static and animated WebP, WebM, H.264 and MPEG-4 MP4, first-frame color, scaling, audio-only streams, mislabeled files, cancellation and cleanup. Inspected file cards, a simulated drop highlight, compact views, all four dialogs and 3440 × 1440 content. Both Windows process checks passed, including active render cancellation. Passed the studio GPU batch and edit, native video, companion session and six Java jobs. The hard-link fixture was skipped by Windows. A physical file drag, an interrupted real renderer health check and end-to-end service renders for WebP and WebM are unverified.

Used Microsoft guidance on [Windows type](https://learn.microsoft.com/en-us/windows/apps/design/signature-experiences/typography), [Fluent spacing](https://fluent2.microsoft.design/layout), the [WebP container](https://developers.google.com/speed/webp/docs/riff_container), [WebM](https://www.webmproject.org/docs/container/), [EBML](https://www.rfc-editor.org/rfc/rfc8794.html), [FFprobe streams](https://ffmpeg.org/ffprobe.html) and [FFmpeg format options](https://ffmpeg.org/ffmpeg-formats.html).

## v3.0.5 · Compare edits with clear controls

The first test used the wrong WPF command names. The next measured a collapsed original at zero. Fixed the test to use the documented commands and keep the full pointer path constant. Verified 101 positions, both buttons, Space, arrow and endpoint commands, real displayed colors at 0%, 50% and 100%, and labels over portrait and mismatched images. Inspected both endpoints, compact and ultrawide comparisons, AI edits, camera and grade previews, plus both enlargement layouts. No physical mouse drag or assistive device was used. Passed offline tests, desktop launch and cancellation, GPU render and edit, video, companion and Java jobs. Windows link fixtures remain limited.

Consulted Microsoft's [slider guidelines](https://learn.microsoft.com/en-us/windows/apps/design/controls/slider), [WPF control and commands](https://learn.microsoft.com/en-us/dotnet/api/system.windows.controls.slider?view=windowsdesktop-10.0) and the W3C [slider keyboard conventions](https://www.w3.org/WAI/ARIA/apg/patterns/slider/).

## v3.0.6 · Keep the gallery usable when notes cannot be read

Verified bad and duplicate fields, missing and unknown data, invalid text, locked writers, blocked publication, stale windows, clean retry, a read-only catalog and an older v2 note with Unicode. Windows sometimes reports a sharing failure as access denied, so the message covers both. The offscreen recovery test first measured an empty preview after Retry. It now calls the same decoder as a real selection and verifies a frozen picture from disk while the catalog remains invalid. Checked persistent warnings, Retry after restoration with preserved selection and search, and inspected gallery, video, label, no results and recovery screenshots. Checked both older public media examples and both synthetic catalogs for byte-level preservation. Client, desktop, native media, Java and companion checks passed. The OS link fixtures remain unavailable. Same-name files with identical size and timestamps in separate installations need stronger identity checks.

Used Microsoft guidance on [duplicate properties](https://learn.microsoft.com/en-us/dotnet/api/system.text.json.jsonserializeroptions.allowduplicateproperties?view=net-10.0), [unknown fields](https://learn.microsoft.com/en-us/dotnet/standard/serialization/system-text-json/missing-members), [required parameters](https://learn.microsoft.com/en-us/dotnet/standard/serialization/system-text-json/required-properties) and [nullable values](https://learn.microsoft.com/en-us/dotnet/standard/serialization/system-text-json/nullable-annotations).

## v3.0.7 · Keep labels and previews attached to the right file

Tested root collisions, same-size and same-time replacements, restoration, old-format edits, clearing each item's notes, two simulated v2 rewrites, unsupported notes, stale previews, a rotated JPEG, a silent and an AAC three-second MP4, and both original and thumbnail dimensions. The compact screenshot showed the selected thumbnail had moved offscreen. Fixed selection after the gallery reflows and checked all selected tiles at three sizes. Reviewed gallery, video, label and recovery views. Both earlier samples and test catalogs stayed unchanged. Verified 2× and 4× GPU enlargements, a two-frame 8K upscale, 16-bit color, alpha, audio, rotation, direct studio GPU work, native video, both desktop launches, client, companion and Java jobs.

Windows [file information](https://learn.microsoft.com/en-us/windows/win32/api/fileapi/ns-fileapi-by_handle_file_information) and [128-bit identifiers](https://learn.microsoft.com/en-us/windows/win32/api/winbase/ns-winbase-file_id_info) informed the change. Older unbound rows rely on file size and date until edited. A v2 save can drop the new field. Editing a file in place without changing its identity, size or date remains undetectable. Older disk identifiers and ReFS were not separately tested. Drives without a usable ID allow browsing but refuse new note writes. OS link fixtures remain limited.

## v3.0.8 · Keep label drafts through navigation and conflicts

Preserved the original Apply and star checks. Added a pair of same-name images, empty search, filtered favorite removal, repeated Label, refresh, hidden target, restoration, replacement, clearing and a change introduced while the side-by-side review was open. Checked both review choices, returning to editing and the close guard. The first close screenshot lacked its offline preview. Corrected the setup to use a real decoded picture. Inspected both dialogs and pinned bars at laptop and larger sizes. Passed release, running Windows cancel and normal close, video, offline companion, Java service and media tests. A physical desktop handoff with an unsaved label was not exercised. Synthetic gallery tests called the WPF handlers. Extremely large catalogs still warrant responsiveness checks.

## v3.0.9 · Review saved downloads before resuming or discarding

The first UI run caught a progress bar attempting to write a read-only value. Set an explicit one-way binding. A screenshot caught a clipped catalog shortcut, now covered by a layout check. Reviewed Library, Catalog, empty, lookup, results, paused, extra copy, stale discard, pause and close. Passed synthetic partial transfers, resumed HTTP 206 responses, cancellation, progress added during a discard decision, same-size substitutions, damaged metadata and completion while a decision was open. Hard-link checks passed for media, models and partial downloads in approved runs with disposable files. Windows still did not create the symbolic link fixture. Passed both Windows launches, client, studio video, companion and Java checks. No live model download or permanent installed-model removal was performed.

Used [Windows handle-based file operations](https://learn.microsoft.com/en-us/windows/win32/api/fileapi/nf-fileapi-setfileinformationbyhandle), [disposition flags](https://learn.microsoft.com/en-us/windows/win32/api/winbase/ns-winbase-file_disposition_info), [WPF binding direction](https://learn.microsoft.com/en-us/dotnet/desktop/wpf/data/binding-declarations-overview) and [asynchronous decisions](https://learn.microsoft.com/en-us/dotnet/api/system.threading.tasks.taskcompletionsource-1?view=net-10.0).

## v3.0.10 · Show model check results that match the actual file

In a temporary library, selected and verified a generated 1.5 GB zero-filled test file in the native interface. Replaced it while keeping size, filename and modification time. The Verified badge cleared. Checked damaged headers, invalid selection, another file held open, missing and damaged descriptions, stale removal, retry, cancellation and interrupted publication. Inspected warnings, checked, selected and repair cards. The first repair design repeated the name, so it now appears once in a selectable field. Hard-link test passed on an approved rerun. Release, native studio, video, client, desktop startup and active cancellation, companion and Java tests passed. No real installed models were changed. Same-file edits that also preserve size and time still require another Verify.

Used [Microsoft's inline warning guidance](https://learn.microsoft.com/en-us/windows/apps/develop/ui/controls/infobar), [Windows file identity](https://learn.microsoft.com/en-us/windows/win32/api/fileapi/nf-fileapi-getfileinformationbyhandleex) and [non-overwriting moves](https://learn.microsoft.com/en-us/dotnet/api/system.io.file.move?view=net-10.0).

## v3.1.0 · A responsive blue Matrix studio

The compact comparison test detected a two-pixel divider error after the layout changed. Fixed the rounding in the program and preserved the test tolerance. Checked the four workflow indicators and shortcuts, labels, examples, action bounds, prompt height and navigation width through 13 resizes from 877 × 578 to 3440 × 1440. Inspected laptop, mid-size and ultrawide canvas, source, camera and comparison views. Passed 320 rapid switches, video, local GPU, normal launch and close during an active render, client, Java and companion tests. WPF screenshot tests used 96 dpi. Other physical display scaling and a screen reader were not tested.

Used Microsoft's [responsive design guidance](https://learn.microsoft.com/en-us/windows/apps/design/layout/screen-sizes-and-breakpoints-for-responsive-design), [Windows typography](https://learn.microsoft.com/en-us/windows/apps/design/signature-experiences/typography), [WPF keyboard focus](https://learn.microsoft.com/en-us/dotnet/desktop/wpf/advanced/focus-overview), [layout rounding](https://learn.microsoft.com/en-us/dotnet/api/system.windows.frameworkelement.uselayoutrounding?view=windowsdesktop-10.0) and [DPI lookup](https://learn.microsoft.com/en-us/dotnet/api/system.windows.media.visualtreehelper.getdpi?view=windowsdesktop-10.0).

## v3.1.1 · Separate the active render from your next draft

Fixed the initial build's padding arguments. Ran local GPU creation and refinement, editing the prompt, step count, batch size and seed during a two-image job. Verified the originals rendered, both files survived and the new draft stayed editable. Tested real video, cancel, cancel on close, retained previews, application launch, companion and Java checks. Inspected the running desktop interface in offscreen WPF captures, including an intentionally long queue message, laptop overlay and saved-preview close dialog. Queue and published-preview UI tests used known inputs. Actual screen readers, physical Escape with a dropdown open and remote engines remain untested.

Used [Windows progress controls](https://learn.microsoft.com/en-us/windows/apps/design/controls/progress-controls) and [WPF live settings](https://learn.microsoft.com/en-us/dotnet/api/system.windows.automation.automationproperties.livesettingproperty?view=windowsdesktop-10.0).

## v3.1.2 · Give laptop previews more room

Tested 17 width changes, the open menu, Escape, dismiss button, reuse, resize while open, private result protection and video actions for three renderers. Inspected the compact, menu, full-width, image and video states. A real two-image GPU batch showed about 40 more vertical pixels of the result at 895 × 580. Checked layout and width of the history list template. Did not interact with the physical popup. Passed AI editing, video, desktop launch and cancel, service, companion and client tests.

Used [Windows command bar guidance](https://learn.microsoft.com/en-us/windows/apps/design/controls/command-bar) and [WPF keyboard navigation](https://learn.microsoft.com/en-us/dotnet/api/system.windows.input.keyboardnavigationmode?view=windowsdesktop-10.0).

## v3.1.3 · Check the crop before an AI edit

The FFmpeg tests compared a square image at 912 × 576 against the actual preparation filter with model padding followed by cropping. Fit and Crop matched pixel for pixel. Verified source preservation, cancellation, invalid size, missing and changed input, no metadata carryover and no new gallery items. Inspected 512 × 320 and custom size behavior, both laptop and wide layouts, camera and grade proofs. Native and service video, AI, client, companion and both packaged desktop launches passed. AI edits can change the framed content.

Consulted FFmpeg's [scaling](https://ffmpeg.org/ffmpeg-filters.html#scale) and [camera filters](https://ffmpeg.org/ffmpeg-filters.html#zoompan) for sizing and motion.

## v3.1.4 · Seek a video by time and save the frame you reviewed

Tested a three-second MP4 at 12 frames per second, first and last frames, 1.25-second jump, average frame steps, rapid changes, invalid time, exact submillisecond selection, missing input, saving with and without refinement, duplicate submit, and closing while seeking. Checked 24-hour clock formatting without a 24-hour clip. Inspected 628 × 415, 910 × 650 and 1430 × 880 plus the error screen. Passed native studio, both packaged desktop launches, video and audio, client, Java and companion tests. Variable frame rate sources and actual OS file picker use remain unverified.

Used [FFmpeg seeking behavior](https://ffmpeg.org/ffmpeg.html#Main-options) and [Windows icon mapping](https://learn.microsoft.com/en-us/windows/apps/design/style/segoe-ui-symbol-font). Adjacent steps represent the average frame interval. Variable-rate sources can repeat or skip pictures.

## v3.1.5 · Keep gallery edits responsive and finish a save before closing

A controlled delay let the test exercise Enter, refresh, repeat clicks and close while a real note writer was paused. Tested successful deferred close, retry after a failed write, saving a star with a draft, withdrawing a close request and existing conflict paths. A broad busy guard initially suppressed automatic preview loading. Removed it from the preview path. The small-window test also caught the selected card partially outside the gallery. Adjusting scroll offsets before the new tile width was measured failed. Waiting for the card's own size change passed. Inspected the progress strip, deferred close, selected image and unsaved review. Passed the full desktop build, startup and active cancellation, client, native media, Java service and companion checks.

Used [WPF threading guidance](https://learn.microsoft.com/en-us/dotnet/desktop/wpf/advanced/threading-model) and [cancelable window close](https://learn.microsoft.com/en-us/dotnet/api/system.windows.window.closing?view=windowsdesktop-10.0). Tests covered a stalled worker with a small synthetic catalog. A real 8 MB personal catalog was not used.

## v3.1.6 · See real copy progress and protect the selected file

Tested byte-for-byte imports and export with a non-aligned final chunk. A paused transfer at 131,072 of 307,200 bytes showed 42% and refused a competing writer. Verified Cancel copy, deferred close, cleanup, duplicate names, existing destinations and replacement by a different file of equal length and date. Inspected both 840 and 1220 pixel gallery captures. Tested the actions below the Windows pickers. Did not automate those dialogs or simulate power failure. Passed desktop release and launch, active cancellation, service, companion, media and WPF checks.

Used Microsoft's [file sharing rules](https://learn.microsoft.com/en-us/dotnet/api/system.io.fileshare?view=net-10.0) and [non-overwriting move](https://learn.microsoft.com/en-us/dotnet/api/system.io.file.move?view=net-10.0). Reran the disposable media and model tests with hard links available. Symbolic links were unavailable.

## v3.1.7 · Keep large galleries responsive while searching

In a targeted run, 25,000 synthetic records already in memory took 33.4 ms for initial sort and display. Six narrow searches took 810.9 ms total including the 110 ms typing delay per search. These measurements exclude disk scanning and real thumbnail loading. Verified partial pages, combined filters, rapid edits and sorts, clearing, relabeled snapshots, small lists and closing during work. Inspected pending and completed layouts, then tightened the activity strip to reduce vertical movement. Checked the public sample PNG and MP4 with two synthetic catalogs. All four remained byte-identical. Passed desktop release, launch and active cancellation, service, companion, media and layout checks.

Consulted [.NET cancellation guidance](https://learn.microsoft.com/en-us/dotnet/standard/threading/cancellation-in-managed-threads) and [WPF worker threads](https://learn.microsoft.com/en-us/dotnet/desktop/wpf/advanced/threading-model).

## v3.2.0 · A clearer Upscale window and safer enlargement

The first integration build started before all the new controls existed. Completed the layout and rebuilt. Inspected empty, working, comparison, saved and video views at compact and normal sizes. Measured both method buttons within the scroll viewport. Exercised the real Upscale controls with a generated transparent PNG, processed it, saved to an isolated library and checked the output dimensions and transparency. A stalled worker refused writes to the previewed file. Verified Cancel, deferred close and rejection of a byte-identical replacement with the same timestamp. The separate engine tests passed for real local AI at 2× and 4×, transparency, rotation, 16-bit PNG, AAC, silent video and a two-frame 7680 × 4320 clip. Desktop build, launch, active cancellation, service, companion, media and layout checks passed.

Used the Windows [responsive layout guidance](https://learn.microsoft.com/en-us/windows/apps/design/layout/responsive-design) for compact actions and the existing file identification checks. Native file dialogs and visual quality of long 8K films remain untested.

## v3.2.1 · Check the original file before rendering and show its real size

Used a generated 1824 × 1152 PNG larger than the preview limit. Verified original dimensions, undo, clear, recipe reuse, exact and approximate ratio displays and manual reopening. Replacing the PNG with another file of identical bytes and date blocked submission, worker access, history and export. Confirmed a new review did not invalidate the earlier refusal for the history entry. Inspected source cards across compact and wide layouts plus framing and video views. Passed packaged launches, active cancellation, desktop, service, companion, native media, GPU batch and image edit checks. The identity check protects against file replacement. It is not a content hash of a file edited in place.

Continued using the Windows [file identity API](https://learn.microsoft.com/en-us/windows/win32/api/winbase/nf-winbase-getfileinformationbyhandleex).

## v3.3.0 · Find a tool by name, task or shortcut

Exercised all four workflow routes and draft restoration, prompt and seed retention, filtered, empty and cleared searches, arrow, Enter, Escape, close control, backdrop and routed mouse selection. Checked the compact header including offline Start, plus normal and ultrawide panels. The first short-list review showed excess empty space. Reduced the panel height and inspected again. The packaged desktop check used Windows UI Automation to search and clear the field. Desktop build, active render cancellation, service, companion, media and layout suites passed. Windows file pickers and hardware keystrokes were not automated.

Used Microsoft's [keyboard interaction guidance](https://learn.microsoft.com/en-us/windows/apps/design/input/keyboard-interactions) and [search suggestions](https://learn.microsoft.com/en-us/windows/apps/design/controls/auto-suggest-box). Verified this release's 121 source archive inputs match the tracked list. Packaging by extension alone could include a future untracked file.

## v3.3.1 · Protect source backups and locate the active library

Compared earlier source ZIP entries with their Git file lists. No extra files were seen. On synthetic fixtures, five unlisted files stayed out and all 13 invalid file lists were rejected. The initial lazy line reader held a test manifest open on failure. Switched to reading the small list at once, cleaned the fixture and repeated the check. Matched 124 expected files. Confirmed both displayed paths on a synthetic installation and that checking them created nothing. Inspected the compact and regular locations panels. Verified safe setup behavior without opening Explorer. Passed both executable launches, cancellation, offline tests, native media, companion and local Java service. A fresh online download and external file-manager handoff were not exercised.

## v3.3.2 · Inspect a preview up close without changing the draft

Checked the entry control, fit, 100%, keyboard steps, pixel bounds, pan limits, zoom anchor arithmetic, comparison sides, repeated open and close, release of the bitmap, unchanged prompt and divider, and resizing. Reviewed fit, original and zoomed screens at compact size plus standard and ultrawide fits. Automated tests used routed input and control functions. Physical pointer and cross-monitor DPI changes were not tested. Passed Windows build, real executable launch and cancellation, media, companion, client and service checks.

Used [WPF transforms](https://learn.microsoft.com/en-us/dotnet/desktop/wpf/graphics-multimedia/transforms-overview) and [display scale](https://learn.microsoft.com/en-us/dotnet/api/system.windows.media.visualtreehelper.getdpi?view=windowsdesktop-10.0) to move a single image without repeatedly decoding it.

## v3.3.3 · Browse filtered Files at a larger size

Created 28 PNG files and filtered to 27. Checked sampled pixels, sorted order, rapid reversals, last and first positions, crossing the 24-card page boundary in both directions, unsaved labels, moved files and same-date replacements. The first missing-file layout check found a zero-sized image still marked visible. Collapsed the empty image and verified recovery text, missing picture, inactive zoom, moving on to another file and dismissal during decoding. Reviewed both states at 840 and 1220 pixels. Desktop launch and active cancellation, service, media, layout, client and companion checks passed. This view uses the existing decoded preview and does not change playback or rendering.

## v3.3.4 · Check local tools from the studio

Tested missing components, video only, no selected model, a full setup, a failed read, retry, F6, search, dismissal during a check and late responses. The initial 877-pixel check caught the Refresh button crossing the right edge. Shortened the start label independently of engine ownership and passed at six widths. Inspected four setup states. Two packaged desktop launches found the isolated media tools and kept the draft. Normal close, active cancellation, offline tests, real video processing, Java, Companion and layout checks passed. Standard sandbox runs skip optional hard-link fixtures.

## v3.4.0 · Preview four prompts on the blue Matrix canvas

Read every preview at five sizes and checked the full navigation at thirteen sizes including 3440 × 1440. Verified backward and forward wraparound, the keyboard route, exact text, declined replacement and changing workflow. The packaged desktop browsed both ways, loaded the fern example, tested search, setup, invalid requests and two exit paths. The GPU generated two lighthouse images and an edit. The media suite produced camera and color results. Offline, Java, companion and desktop suites passed with optional hard-link cases skipped in the sandbox. Inspected the new canvas, compact controls and four illustrations. Checked the source packaging list against all 134 native files.
