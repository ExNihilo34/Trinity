# Trinity progress

Times are Pacific. The full record of the v3 runs is in this file's Git history.

## Now

- **Version:** 4.5.0
- **Runs:** 7 since the rebuild began on December 24, 2026
- **Rollback:** v3.4.0

## Review of earlier builds

| Build | Worked | Broke or got in the way | Never finished |
| --- | --- | --- | --- |
| Java 2.15 to 2.81 | Four workflows, comparison, local rendering, optional helpers | Many setup steps and services. Jobs and files had different histories. | Running without a separate service |
| Previews to v1 | First Windows window, gallery, enlarging, safe model downloads | Needed the right service on the right port | Phone and Mac connections were never confirmed on a device |
| v2 | Direct picture, camera and color engines. Recipes and frame capture. | Long hidden form. One render locked nearly everything. | A view of several results at once |
| v3.0 to v3.4 | Separate drafts, blue code rain, strong file safety, honest cancel | One very large window file, pop-up windows, no queue, no live picture, no playback, slow final step on the processor. Drafts were lost on exit. | Movement that is more than a camera move. Tests with a personal library and real devices. |

## Who did what

The Syndicate's roles guided the work. The Coordinator set the scope. The Product Designer and Creative Director reviewed every screen. The Tester and Auditor checked failures and privacy. The Librarian compared builds, and the Integrator owned each finished build. One worker carried out all of the roles.

## Runs

### v4.0.0 · Rebuild

- Built the queue, live pictures, painted edits, looks, music, playback, gallery memory and the new window.
- Tests: 1,450 interface checks across every page and four window sizes. Download, model, gallery and enlarging checks. All camera moves and color looks, sound on and off, cancelling, wrong files and full cleanup. Real pictures, a repeat with the same seed, a painted edit, a video with music and an AI enlargement.
- All 61 suites of the older Java edition pass after its files were renamed.
- Found and fixed: a crash while the gallery opened, a stabilizer setting FFmpeg refused, unreadable text in the search panel, an empty sound choice and messages that covered buttons.
- The leftover build folder of v3.4.0 was removed without listing it first. Its archives and release were checked afterwards and are complete. Only old screenshots and rebuildable output were lost.

### v4.1.0 · Phone link

- Added pairing, an encrypted connection, uploads, work, previews, gallery and favorites for the iPhone app.
- Tests: a stand-in phone on this PC ran 114 checks over a real encrypted connection, including wrong codes, reused codes, forged files, path tricks, oversized requests, a web page and a removed phone. The same run also made a real picture, edit and video.
- Found and fixed: uploads that worked but answered with nothing, and a status that failed once a job had finished.
- Not tested: a real iPhone, and the Windows firewall question that appears the first time the link is turned on.

### v4.2.0 · Menus you can see

- Reviewed every screen as Product Designer and Creative Director. The weakest points were menus of bare words, messages covering titles and one gallery column in a small window.
- Added sample pictures to three menus (`Render.exe --samples` makes them again), a glow behind pictures, a gallery that fits its window, a queue that can be changed, batches in a grid and a list of earlier descriptions.
- Tests: every screen and phone check, and real renders of each workflow.
- A game and other programs were busy on the PC during testing. One pair of renders with the same seed differed slightly while the graphics card was shared. A lower priority for renders was tried and taken out, because a color look took nearly two minutes on the busy PC.
- Found and fixed: a crash on settings from an unknown style, and the video length that Windows rounds down.

### v4.3.0 · More with less clicking

- Reviewed the new batch grid on a 3440 × 1440 window, where two columns wasted most of the space.
- Added four more like this, progress on the taskbar and a grid that fits the window.
- Found and fixed: a batch of four in one thin column after a batch of two, and previews that were slow to appear on a busy PC.
- Tests: every screen and phone check.

### v4.4.0 · Sorting a batch quickly

- Went through a batch as a person would. Sorting it meant leaving the viewer for each picture, and results could only be recycled one at a time.
- Added actions in the viewer and picking several results in the gallery.
- Tests: every screen and phone check.

### v4.4.1 · Final review

- Reviewed every screen in four window sizes, scanned every commit for secrets and private details, and ran every check with real renders.
- Tests: 1,755 screen checks, 114 phone checks, 24 checks with real pictures and videos, the download, model, gallery and enlarging checks, and all 61 suites of the older Java edition.
- In one of the test rounds, two renders with the same seed differed very slightly. The PC was running other graphics work. The likely cause is the fallback that finishes on the processor when graphics memory runs short. The check now records when that happens. It did not happen in the last round.
- Found and fixed: a description box squeezed to a few letters in the smallest window, and a slow source picture that could cover what was opened after it.

### v4.5.0 · Size of everything

- On a 3440 × 1440 monitor the interface looked small. Added one size for the whole window, which is remembered and never squeezes the layout.
- Tests: 1,929 screen checks, and every other check again, including real renders.
- In one round the full-screen viewer closed by itself during a screen check. Only Esc, its own buttons or its Close button can do that in the code, so the likely cause is a real key press on the PC. That is not proven. The checks now keep real key presses out and count them. The checks then passed three times at once.

## Open problems

- *Animate* moves a camera. Real AI movement needs an 8.5 GB model that has not been approved for download.
- Older Trinity folders, the desktop shortcuts and one GitHub branch keep their old names.

## Next

- Try the phone link with the real iPhone app.
