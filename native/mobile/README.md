# Trinity Companion v3.0.10

Use an iPhone, MacBook Air or Mac mini to create still pictures with your Windows PC. The Windows app shares with one device for an hour. It starts only when you open it and leaves your firewall settings alone.

Keep the entire **Trinity-Companion-v3.0.10** folder together. Windows needs the x64 ASP.NET Core 10 runtime, Tailscale and the existing Trinity 2.81 engine. Companion checks for Trinity beside the app folder, then in `%LOCALAPPDATA%\Programs\Oracle`. It can start or reuse that renderer. It leaves other services alone.

## Start a session

1. Connect the PC and your phone or Mac to the same Tailscale account. On the PC check **Computers → Local only** in Trinity 2.81 before using Local AI. Keep the PC awake. Close the full studio first if you prefer using the companion on its own.
2. Open **Trinity-Companion-v3.0.10.exe** on the PC. The console lists online Macs and iPhones belonging to the same account. Compare the device address with its Tailscale app. Enter the matching number. Press Enter with no choice to quit.
3. On the selected device open the displayed private address in Safari, including the port number. You may bookmark it for the next time you select this device. If already open, use Refresh.
4. Check the model under **Local AI** for a general prompt. If it is offline, check **Models** and **Local only** on your PC, then refresh. For a preset scene such as mountains, a city or space, choose **Illustration**. Set a size, write a prompt and tap **Create image**. **Save PNG** downloads the original. **Refine image** uses Local AI and starts at 25% redraw.
5. Stop sharing from the PC with Ctrl+C. If work is still running, the renderer may stay open to finish. Check the output on the PC. Restarting the companion creates a new session.

## Save a larger copy

Under the finished picture, find **Enlarge a copy**. Tap **2×** or **4×** and wait for the PC to prepare the file. Then tap **Save 2× PNG** or **Save 4× PNG**. In Safari, check Downloads if the picture does not appear in Photos.

| Original size | 2× PNG | 4× PNG |
| --- | --- | --- |
| 512 × 512 | 1,024 × 1,024 | 2,048 × 2,048 |
| 768 × 512 | 1,536 × 1,024 | 3,072 × 2,048 |
| 512 × 768 | 1,024 × 1,536 | 2,048 × 3,072 |

Each factor multiplies the width and height. The PC uses Lanczos resampling to interpolate pixels without an AI redraw. Enlarging a copy leaves the original preview, saved render and refinement source unchanged. Save your copy before selecting another size, starting another render or closing the tab. Only one prepared copy stays in browser memory at a time.

## Boundaries

The companion serves its own three interface files and a narrow set of still-image operations. It allows one device, one current job and one current image. It has no route for the PC’s settings, past library, file system, uploads, training or video. Completed files also remain in the Trinity output folder on the PC. The session itself is held in memory.

It binds to the PC’s Tailscale IPv4 address on port 8792. The HTTP address works inside that private connection. Do not forward the port, publish the URL, or connect over a public proxy. Device membership and IP are rechecked before writes and periodically during viewing. This is device access. Anyone using the selected device during the hour can operate the session. The Windows app can still change shared engine settings. Keep Local only selected until the session ends.

If another tab changed the picture, tap **Refresh** and review the new picture before continuing. Each action and PNG download checks which version of the picture you saw. A different model selection on the PC also requires a refresh before the next Local AI job. The companion shows the active model filename when available.

## Build and check

Use the .NET 10 SDK or a newer SDK with .NET 10 targeting packs, the ASP.NET Core 10 runtime and PowerShell 7.4 or newer. Run `./Build.ps1` in this source folder. The result is `dist/Trinity-Companion-v3.0.10`. Run `./Check.ps1` to exercise the Java renderer with an isolated profile on loopback ports 18792 and 18793. Add `-LocalAI` for the optional installed-model test. Synthetic output stays under `.build/tests`. The checks skip Tailscale and device selection.

For a separate test copy, run `./Build.ps1 -QA` and `./Check.ps1 -QA`. The checks cover request headers, stale actions, enlargement limits, PNG dimensions and byte-for-byte preservation. With a local Playwright installation and Chrome, run `node Check-Web.cjs` for offline touch controls, downloads and narrow screens. This browser test uses simulated responses. Verify real devices separately.
