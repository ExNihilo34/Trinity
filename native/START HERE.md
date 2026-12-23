# Trinity Native v3.4.0

You need Windows 11 and the **.NET 10 Desktop Runtime for x64**. If you have a ZIP, extract it to a new local folder first. Keep the old version and its files in place.

**Already using Trinity 2.81 on this PC?** Leave the tools and models where they are. Native rendering runs on this PC with the Java engine closed.

**New PC?** Follow **Set up rendering** in `native/README.md` in the full GitHub checkout before opening **Models**. The app and source ZIPs leave out the rendering tools and models. The full checkout contains the setup scripts. You can start with video and basic enlargement using just the media tools.

**To open Trinity**, open the **Trinity-Windows-v3.4.0** folder and double-click **Trinity-Windows-v3.4.0.exe**. Keep its files together.

## First picture

Choose **Files → Folders** to see which installation this window uses. Press **Ctrl+K** to find a tool by name or task.

The falling blue letters stop when a picture is on the canvas. Press **Pause rain** for a still background.

1. Choose **Text to image**. Leave **Native** selected. Look for **Native · Ready** and your model name.
2. Describe a picture or choose **Try an example**. The arrows beside that button let you read four ideas without changing your own words. Pick **Use this prompt** to put one in the editor. Start with 512 × 512 and one image.
3. Click **Generate image** or press **Ctrl+Enter**. The finished picture is automatically saved in **Files**. **Save as** makes a second copy.
4. To explore the same idea, choose two or more images per run. Click the small previews to switch between them. **Save recipe** remembers the displayed result's settings and prompt for another day. Review the prompt before sharing a recipe.

## Work with a picture or video

- Drop a PNG or JPEG on the canvas. Describe a change and start with 25% refinement. After rendering, drag across the picture to compare.
- Select **Image to video** and choose a picture. Choose a camera move and preview the two ends. Try 72 frames at 24 FPS for three seconds.
- Drop an SDR MP4 onto the canvas. Select a color grade, compare it on the first frame and choose whether to keep the audio.
- **Frame** extracts a picture from an MP4. **Upscale** makes a larger copy. **Esc** cancels a render and leaves finished results in Files.

## Find an earlier picture

Press **Ctrl+G** to open Files. Search by filename or label. Choose **Inspect** or press **Ctrl+I** to look closer. Scroll to zoom, drag to move, or press **0** to fit the whole preview. **Page Up** and **Page Down** browse the filtered list. Select **Done** to return to that file.

## If setup is needed

Click the engine status at the top or press **F6**. The panel shows which tools Trinity can find. If the image engine is present, use **Models** to choose a model for pictures. **Check again** repeats the file check. It does not download anything or run a test render.

Trinity chooses one location at startup for tools, models and **Files**. It first checks beside the Windows app folder, then in `%LOCALAPPDATA%\Programs\Oracle`. A second set of media tools beside the app can hide your usual library. If that happens, close Trinity and reopen your earlier copy. Leave both sets of files intact.

For pictures, check that the local image engine is installed, then choose an SD 1.5 model in **Models**. Press **F5** to recheck the current location. Restart Trinity after changing installation folders. The Windows folder's **README.md** has controls, file locations and setup details.

The optional **Trinity-Companion-v3.4.0** shares with one selected device through Tailscale. It needs the separate Trinity 2.81 engine and the x64 ASP.NET Core 10 runtime. Read its **README.md** before starting a remote session. Anyone using that device during the session can operate it.
