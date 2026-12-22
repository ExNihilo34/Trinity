# Trinity v2.80.0 local API

Start **Trinity** and use [http://127.0.0.1:8791](http://127.0.0.1:8791). The desktop and browser use the same local jobs and files. To launch without opening a window, run `& '.\Start Trinity v2.80.0.cmd' --no-browser` in PowerShell from this folder. Use `--browser` to open the browser interface instead of the desktop. Only one instance may use the same data folder. The optional `--port` and `--comfy-port` flags change the local ports, which default to 8791 and 8188 respectively.

## Saving a model setup

Completed jobs expose a session-only `recipe` of model, routing policy and the render controls applied to that job. `training` identifies the learned treatment. No input IDs, file paths, peer identities, media or learned coefficients belong to the recipe. The recorded route is the sharing policy, not the address of the rendering computer. A full profile can be reselected by matching `profile_id`, workflow, model, renderer, training type and route against current summaries.

For an image-to-image refinement you can send `model_profile_id` alone instead of `profile_id`. Use a still profile with the same Local AI or ComfyUI renderer. This pins the model and sharing route. The source, prompt, guidance, seed, dimensions, steps and strength come from the refinement request. No trained color or subject model is applied. Conflicting profile fields or changed routes fail before rendering. Subject-derived source restrictions still apply.

Profile summaries distinguish `training` values `none`, `color` and `subject`. For subject training explicitly set top-level `training` to `subject` and supply 2–12 images. This supports `text-to-image` at up to 1536 pixels per side on Java or Local AI with local-only routing. Check `engine.route` in `GET /api/local`. Subject profiles cannot use references, external helpers or color mixing. Java generates directly from the subject, dimensions and seed. Omit the prompt for this case. Local AI needs a prompt and accepts integer `subject_redraw` from 10 through 85 (default 40). Trinity derives a private image guide for the local model, then discards the guide. Never include the stored profile file in logs or bug reports.

For a local-only image or video source, send `X-Trinity-Local-Only: 1` with the upload. Check for `private_source` set to `true` in the response before rendering. Private files can use Java, local grading or Local AI on this computer. This header cannot be combined with a training upload.

Submit a profile with `revision`, `name`, `settings` and an optional `examples` array of PNG/JPEG upload IDs. Use fresh training uploads or stage copies of completed session pictures using the job's `/example` action. Send `X-Trinity-Example: 1` with each PNG or JPEG upload to isolate it from rendering and protect current source selections. Trinity consumes the staged examples during training and rejects byte-identical pictures within a batch, including copies from different sources. If a batch is interrupted, post the collected IDs to `/api/profiles/discard`. Unclaimed training uploads expire after ten minutes, with cleanup running once per minute. To save the present local model, set `renderer` to `local` and include the workflow `mode`, size, step count and guidance. To reuse a previous profile's model with different settings, put its ID in `settings.source_profile`. Color training requires its own examples. Training stores learned color coefficients locally. The API returns summaries only. A subject profile includes `guide_width` and `guide_height`, the shape of the learned grid with a longer side of 120 cells. These read-only fields indicate likely cropping when the output shape differs. Do not send them as job or profile settings.

To render, load the profile settings into the ordinary job form and send its ID as `profile_id` along with the usual job fields. Exclude the profile's internal `model` and `route` keys. Values in the job form control that render. A color-trained still profile also accepts an integer `color_mix` from 0 to 100, default 100. The queue takes a snapshot of the learned look. Subject jobs and in-session derivatives carry `private_source: true`. Use the job's `/source` action to preserve local-only processing across edits, refinements and animations. Only Java, local-only Local AI and the built-in video grade can process these sources. Downloaded files imported separately have no provenance metadata. Removal after submission does not affect work already queued. A stale list revision returns 409. Refresh before retrying.

## Moving from v0.2.0

**Send `renderer` explicitly.** The desktop and browser start with `"local"` for on-demand Stable Diffusion. API submissions that omit `renderer` still select `"comfy"` for ComfyUI. Choose `"java"` for built-in illustrations, photo effects and camera motion. Trinity runs independently of Oracle.

**For private work**, select **Local only** under **Computers**. Jobs submitted with `"renderer":"local"` respect this desktop sharing setting. Sending a job through the API never initiates a web reference search. In the desktop and browser, turn off the separate search checkbox before generating with private text.

## Routes

| Request | Response |
| --- | --- |
| `GET /api/java` | Built-in Java renderer and workflow defaults, including `engine.scene_terms` for offline keyword matching before submitting an illustration. |
| `GET /api/local` | Selected model and engine availability, or helper readiness in **Helpers only** mode. Rendering may still fail for memory or driver reasons. |
| `GET /api/health` or `GET /api/comfy` | ComfyUI availability, installed checkpoints and workflows |
| `POST /api/uploads` | 201 with an upload `id` and `kind` |
| `POST /api/jobs` | 202 with a queued job |
| `GET /api/profiles` | Current revision and profile summaries with saved settings |
| `POST /api/profiles` | Save a named setup, optionally learning colors from 1–12 stills or a subject from 2–12 |
| `POST /api/profiles/{id}/variant` | Create an independent private variation of an existing trained profile. Supply a unique `name`, the current `revision` and `settings` as for an update below. Retains the same model, route, learned data and example count. No images are uploaded or read. Returns the updated summary. Each saved variation retains its own training until individually deleted. |
| `POST /api/profiles/{id}/first` | Send only `revision` to move this profile to the front. Other profiles retain their relative order. Returns the updated catalog without activating any profile. A stale revision or an already-first selection returns 409. |
| `POST /api/profiles/{id}/settings` | Supply `revision` and replacement `settings` with the existing workflow and renderer. Omit `checkpoint`, `source_profile`, `model` and `route`. Model identity and training stay fixed. Optional integer `color_mix` (0–100) or Local AI `subject_redraw` (10–85) belongs only to its matching training type. Job values take precedence. |
| `POST /api/profiles/{id}/rename` | Supply `revision` and a unique `name`. The profile ID, model, settings and training stay intact. |
| `POST /api/profiles/{id}/delete` | Delete with the current revision, returning an updated list |
| `POST /api/profiles/discard` | Release up to 12 unclaimed private example IDs in `examples` after a failed upload. Does not affect ordinary media or saved profiles. |
| `POST /api/profiles/{id}/preview` | Preview a learned subject locally with `width`, `height` and optional `seed`. Returns requested dimensions, chosen seed and a Base64 PNG in `png` at up to 480 pixels on the long side. For a color profile, send only an integer `color_mix` from 0 to 100. Returns `color_mix`, `width`, `height` and two 384 × 240 Base64 PNGs. `before_png` is a fixed calibration scene and `png` shows the same scene with the learned palette at the selected strength. Keep this response private. No job or file is created. |
| `GET /api/profiles/{id}/health` | Check the Local AI model and sharing mode associated with this profile |
| `GET /api/jobs` | Session history in `jobs`, newest first |
| `GET /api/jobs/{id}` | One job with its latest `status` and `detail` |
| `POST /api/jobs/{id}/example` | Send `{}` to stage a completed session picture for local training. Returns a temporary `id` for `examples`. This copy cannot be used as a render input. Videos, unfinished jobs and missing files are rejected. Same 32 MiB and 25 megapixel training limits as file examples. |
| `POST /api/jobs/{id}/source` | Send `{}` to copy a result into a new validated source. |
| `POST /api/jobs/{id}/cancel` | Send `{}` to request cancellation. Poll for the final status. |
| `GET` or `HEAD /api/results/{id}/0` | PNG or MP4. Supports a single byte range. |
| `GET /api/projects/{id}.mnem` | Download a completed image as an editable Mnemosyne project |
| `POST /api/references/search` | Request public reference matches using a short `query` |
| `POST /api/references/preview` | Download a reference PNG using a recent search result `id` |

All health responses contain `engine`, `disk_free_mb` and `workflows`. Match the entry by `mode` and check `ready`, `detail` and `defaults`. A ComfyUI image workflow with `ready: false` and `blocked: false` may need a `checkpoint` from `engine.checkpoints`. Full-length video grading works even if ComfyUI is offline. **Check the video-to-video entry’s `ai_restyle` flag separately** before requesting a neural restyle.

## First request in PowerShell

This example needs no model download or source file. It queues a Java illustration and saves a copy in the current folder.

~~~powershell
$base = 'http://127.0.0.1:8791'
$headers = @{ 'X-Trinity' = '1' }
$json = @{
    renderer = 'java'
    mode = 'text-to-image'
    prompt = 'Blue whale in space, violet galaxy and stars'
    width = 768
    height = 432
    seed = 42
} | ConvertTo-Json -Compress
$job = Invoke-RestMethod -Uri "$base/api/jobs" -Method Post -Headers $headers -ContentType 'application/json' -Body ([Text.Encoding]::UTF8.GetBytes($json))
while ($job.status -in 'queued', 'checking', 'running') {
    Start-Sleep -Seconds 2
    $job = Invoke-RestMethod -Uri "$base/api/jobs/$($job.id)"
}
if ($job.status -ne 'completed') { throw $job.detail }
Invoke-WebRequest -UseBasicParsing -Uri "$base/api/results/$($job.id)/0" -OutFile "Trinity-$($job.id).png"
~~~

## Local Stable Diffusion

Use the same submission and polling code with this JSON object. Select a checkpoint through [Models](MODELS.md) on the desktop. A job records the selected local model, sharing mode and current approved helper list when it enters the queue. The API cannot choose a path, change sharing or start a model download.

~~~json
{"renderer":"local","mode":"text-to-image","prompt":"A lighthouse on a rocky island at sunset, detailed oil painting","width":512,"height":320,"seed":84,"steps":16,"cfg":7}
~~~

For an edit, use `image-to-image`, attach an uploaded picture via `input_id` and set `strength` (default 0.5). In `image-to-video`, the model redraws one still up to 512 pixels on its longest edge, followed by Java camera motion at the requested video size. Local animation and short video restyling accept strength 0.1–0.85, default 0.35, with 12 steps by default. For a short video, use the following after replacing the example upload ID.

~~~json
{"renderer":"local","mode":"video-to-video","input_id":"fedcba9876543210fedcba9876543210","prompt":"A coastal lighthouse, watercolor on paper","ai_restyle":true,"strength":0.35}
~~~

### Shared rendering

[Computers](COMPUTERS.md) starts in **Local only**. **Balanced** can assign individual renders or separate restyled frames to approved helpers using the same checkpoint filename. **Helpers only** chooses an eligible helper’s model when rendering starts, then requires that model for the job. This can be SDXL on the Mac helper. Missing helpers, model mismatches or changed sharing settings can cause rejection or a failed job.

One picture runs on one computer. Short local AI video restyles can process different frames on several computers. The sender handles animation, sound and final assembly. Helpers receive prompts, render settings and any required source pixels. Pair only trusted computers. The main API stays on loopback. A separate, time-limited helper listener uses Tailscale.

## Uploads and other workflows

Send one file’s raw bytes per upload. For example, from the release folder using the variables above, run

~~~powershell
$image = Invoke-RestMethod -Uri "$base/api/uploads" -Method Post -Headers $headers -ContentType 'image/png' -InFile '.\examples\text-to-image.png'
~~~

Use `$image.id` as `input_id`. Image and video jobs require a matching source except for text to image, which takes none. Upload a custom soundtrack separately and pass its ID as `audio_id`. IDs are 32 lowercase hexadecimal characters. Replace the example IDs below with the corresponding upload IDs and submit each object separately.

~~~json
{"renderer":"java","mode":"image-to-image","input_id":"0123456789abcdef0123456789abcdef","prompt":"Vintage, warm tones","strength":0.65,"curve":"contrast"}
~~~

~~~json
{"renderer":"java","mode":"image-to-video","input_id":"0123456789abcdef0123456789abcdef","prompt":"Slow zoom with fireflies","frames":33,"fps":12,"segments":2,"sound":"score","stabilize":true}
~~~

~~~json
{"renderer":"java","mode":"video-to-video","input_id":"fedcba9876543210fedcba9876543210","prompt":"Matrix blue","strength":0.8,"sound":"auto"}
~~~

~~~json
{"renderer":"comfy","mode":"video-to-video","input_id":"fedcba9876543210fedcba9876543210","prompt":"A moonlit watercolor landscape","ai_restyle":true,"strength":0.4}
~~~

| Source | Exact content types | Limits |
| --- | --- | --- |
| Still image | `image/png`, `image/jpeg`, `image/webp` | 128 MiB, 25 megapixels, single still |
| Video | `video/mp4`, `video/webm` | 1 GiB, 10 minutes, up to 1080p at 60 fps |
| Soundtrack | `audio/mpeg`, `audio/mp4`, `audio/wav`, `audio/x-wav` | 128 MiB, 10 minutes |

The server checks file signatures and probes video and audio on upload. Decoding can still fail during rendering. Reuse uploads within the session. Files become eligible for removal an hour after upload when no job is using them. Trinity stages up to 16 files totaling 4 GiB and can evict the oldest unused file early.

## Refine a finished image

[**Refine image**](REFINEMENT.md) in either interface creates a fresh `image-to-image` job from a completed PNG. The control starts at 25% and offers 1–85%. A lower value generally keeps more of the source. **Refine with Oracle** is a separate desktop action that suggests wording for a prompt.

Use the completed job to create an independent source in the studio. The response contains an upload ID you can use for image refinement. After the PowerShell illustration above, try this with a working local AI setup.

~~~powershell
$picture = Invoke-RestMethod -Uri "$base/api/jobs/$($job.id)/source" -Method Post -Headers $headers -ContentType 'application/json' -Body '{}'
$pass = @{
    renderer = 'local'
    mode = 'image-to-image'
    input_id = $picture.id
    prompt = 'A blue whale among stars, finer detail and a silver glow'
    width = 768
    height = 432
    strength = 0.25
    seed = 42
} | ConvertTo-Json -Compress
$refined = Invoke-RestMethod -Uri "$base/api/jobs" -Method Post -Headers $headers -ContentType 'application/json' -Body ([Text.Encoding]::UTF8.GetBytes($pass))
~~~

Poll `GET /api/jobs/{id}` with `$refined.id`. The original remains available. Use `"renderer":"comfy"` for a ComfyUI pass with a compatible checkpoint.

## Public image references

The two [web reference](WEB.md) calls can contact the internet. Each takes a JSON object with exactly one string field and a body of at most 2,048 bytes. Use the same POST headers as for jobs.

1. Send `{"query":"coastal lighthouse"}` to `/api/references/search`. Use up to 120 public characters, with single spaces between words. Leave out links, punctuation, private information and file paths. Trinity searches Wikimedia Commons and may check English Wikipedia. The `results` array contains `id`, `title`, `artist`, `license` and `source`. Review the linked file page before reuse.
2. Send `{"id":"0123456789abcdef0123456789abcdef"}` to `/api/references/preview`, replacing the example with a search result ID. IDs expire after 15 minutes and the oldest can be evicted when more than 128 results are retained. Trinity returns PNG bytes. Direct URLs are rejected.
3. Upload those bytes as `image/png`. For the same behavior as selecting a reference before AI generation, use the new upload ID in `image-to-image` with `strength` set to `0.55`. To skip the reference, submit a normal `text-to-image` job.

## Rendering controls

The table gives API defaults when the fields are omitted. Interfaces may send explicit values. The two numbers under sampling are `steps` and `cfg`.

| Renderer | Text to image | Image to image | Still sampling | Image to video | Video sampling |
|---|---|---|---|---|---|
| `java` | 512 × 512 | 512 × 512, strength 0.75 | 20 / 7 for illustration settings | 512 × 320 | Java motion |
| `local` | 512 × 512 | 512 × 512, strength 0.5 | 16 / 7 | 512 × 320, strength 0.35 | 12 / 7 |
| `comfy` | 1024 × 1024 | 512 × 512, strength 0.55 | 20 / 7 | 512 × 320 | 20 / 5 |

Image animations default to 33 frames, 12 fps and one segment. Video-to-video treatment defaults to full grading at strength 0.8. See [render sizes](NATIVE-SIZE.md) for examples.

- **All jobs** require `mode` and a nonblank `prompt` of at most 2,000 characters. Omit `seed` for a random value or supply an integer from 0 to 2147483647.
- **Stills** accept `width` and `height` from 64 pixels in multiples of eight. Java reaches 4096 × 4096. Local SD 1.5 and ComfyUI reach 1536 × 1536. Use `negative_prompt`, `steps` from 1 to 80 and `cfg` from 0 to 30 for AI generation. Only ComfyUI stills take an installed SD 1.5 or SDXL `checkpoint` filename. Java illustrations require a supported scene such as mountains, a city or space.
- **Java stills and image animations** can use Mnemosyne `filter`, `amount` (0–100), `black` (0–254), `white` (1–255, above `black`), `gamma` (0.1–5) and `curve`. Choose `none`, `sharpen`, `blur`, `motion`, `grain`, `pixelate`, `edges`, `emboss`, `posterize` or `threshold` for the filter. Curves are `linear`, `contrast`, `fade`, `lift` and `darken`.
- **Image to video** accepts 1–12 segments and 1–60 fps. Joined segments share one frame. The total is `1 + segments × (frames − 1)`, up to ten minutes. Use at least two frames for multiple segments.
- **Java and local AI motion** accept 1–81 frames per segment. Each dimension is 64–1920 pixels in multiples of eight. The frame area is capped at 2,073,600 pixels, including 1920 × 1080 or 1080 × 1920.
- **Wan image animation** takes 5, 9, 13 and so on through 81 frames per segment. Both dimensions must be 64–1536 in multiples of 32. Allow up to 921,600 pixels per frame and 32 million per segment.
- **Video to video** grades the entire clip by default with any renderer. The returned renderer is `grade`. With `ai_restyle: true`, local SD 1.5 redraws each of 2–24 source frames and ComfyUI runs Wan on 5–81 frames. Both require a constant rate of 1–60 fps. SD 1.5 limits the long edge to 512 pixels. Wan targets 512 pixels. Use `strength` from 0.1 to 0.85 for AI restyling or 0.01 to 1 for grading and image edits.
- **Both video modes** support `stabilize` (default true) and `sound` set to `auto`, `score`, `silent` or `original` for a video with audio. With `audio_id`, omit `sound` or use `auto`.

## Access, errors and retention

Keep the server on this computer. Other local programs can access it without signing in. Every POST requires `X-Trinity: 1`, a public request marker, and a single fixed `Content-Length`. Use UTF-8 `application/json` up to 64 KiB except for raw uploads. Use same-origin browser requests. Avoid proxies, query strings, chunked bodies and compression. Keep credentials, private chat history, local paths, external URLs and custom node graphs out of requests. ComfyUI may retain its own inputs and outputs. Local SD 1.5 passes prompts as arguments to a temporary process. Keep sensitive information out of prompts.

HTTP errors have an `error` field. A 202 response confirms queueing only. Check job history before retrying a timed-out submission. The queue accepts up to eight unfinished jobs, including the one being processed. Terminal states are `completed`, `failed` and `cancelled`. Keep at least 512 MiB free for pictures or 1.5 GiB for video.

The session lists up to 50 jobs. A completed job contains one `results` entry with `kind`, `filename` and `url`. Finished files remain in `output` after Trinity closes. Export projects while the job is listed. Each PNG layer must fit within 16 MiB. A Java image with adjustments can include a hidden copy of the render before those adjustments. Use the original PNG if project export exceeds this limit. Desktop high-resolution export operates on a finished file and has no separate API route.

### Waiting and render time

Job summaries include `wait_ms` and `render_ms`. The former measures time in the local queue. The latter starts at preflight and includes setup, processing and finalization. Both stop when the job succeeds, fails or is cancelled. A queued job also reports `ahead`, the number of unfinished jobs before it. Poll again for a fresh count. Requested `width` and `height` are available for stills and animations. Use the video result metadata for a processed clip's actual size.

### Reuse a finished result

Send `POST /api/jobs/{id}/source` with an empty JSON object and the usual Trinity headers. A 201 reply contains a new upload `id` and `kind`. Pass the ID as `input_id` for editing, animation or restyling. The server makes a validated local snapshot under the same space, retention and file limits as an upload. The original stays in output. Use a recent completed job ID. The endpoint accepts no paths or external addresses.
