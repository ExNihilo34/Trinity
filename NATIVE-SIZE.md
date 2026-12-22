# Trinity v2.80.0 · Render sizes

The render size sets the pixel dimensions of the original result. A later export can resize a finished file separately.

In the desktop app, choose **Size in pixels** or **Custom size…**. In the browser, choose **Edit size** and enter the width and height. Change the renderer first so Trinity shows the right limits.

| Workflow | Renderer | Largest supported size |
|---|---|---|
| Text to image or image to image | Java illustrations and effects | 4096 × 4096 |
| Text to image or image to image | Local SD 1.5 or ComfyUI | 1536 × 1536 |
| Image to video | Java motion or local SD 1.5 with Java motion | 1920 × 1080 landscape, 1080 × 1920 portrait or 1440 × 1440 square |
| Image to video | ComfyUI with Wan | 1536 per side, 921,600 pixels per frame and 32 million pixels per segment |

Each side must be at least 64 pixels. Use multiples of 8, or multiples of 32 for Wan. Video to video keeps its own source and treatment limits.

## Choosing a size

- For a widescreen Java illustration, try **3840 × 2160**. For a large square image, choose **4096 × 4096**. Higher settings take longer, especially with filters.
- For a local AI still, start at **512 × 512**. With image to video, local SD 1.5 paints one frame with a maximum long edge of 512 pixels. Java then animates it on your chosen canvas. Increasing the video size does not increase the amount of detail painted by SD 1.5.
- Java motion accepts any shape up to **1920 pixels per side** and **2,073,600 pixels per frame**. Each segment can have up to **81 frames**. At 24 fps a single 81-frame segment lasts about 3.38 seconds. Consecutive segments share one frame. The existing limits of 12 segments and 10 minutes still apply.
- Wan accepts 5, 9, 13 and so on through 81 frames. At 81 frames, **768 × 512** is a suitable size.

## Saving and previewing

Save large images as **PNG**. Each layer in a Mnemosyne project must be at most 16 MiB. A detailed 4096 × 4096 image can exceed that limit, so open the PNG directly in Mnemosyne if the project export is unavailable.

For a short Java preview, choose one segment, silent audio and no flicker reduction. Trinity keeps up to 24 MiB of reduced preview frames in memory. If the preview is unavailable, choose **Open player** or save the MP4. The downloaded file retains the full output size.

## Verification

The Java renderer handles one frame at a time in a separate process. The worker’s heap limit is 512 MiB, increasing to 1 GiB for stills over 4,194,304 pixels. Large motion segments have a ten-minute processing timeout.

The offline `NativeSizeTest` checks renderer-specific limits and desktop validation. Its optional `--render` run exercises a 4096 × 4096 illustration, a full-size filtered edit, a 1920 × 1080 MP4 with 81 frames, and bounded preview decoding. It uses a generated test frame in place of GPU inference, then runs the normal Java animation and encoding steps.
