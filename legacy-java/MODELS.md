# Trinity v2.80.0 · Local models

Use **Models** in Trinity to choose how the **Local AI · Selected model** renderer draws an image. The library shows free space and installed models. Opening it works offline.

1. If this is your first setup, run **Install Local AI v2.80.0.cmd** in the Trinity folder to install the rendering engine and the standard model.
2. Open **Models**. Select **Source** or the terms button to review a model in your browser. Check that its terms suit your intended use.
3. Select **Download** and confirm the size. Keep Trinity open until the verification finishes. **Pause** keeps the partial download. See [Pause, resume and verify](MODEL-CHANGES.md).
4. Select **Use**. Trinity checks the file and remembers your choice for future local renders. The **In use** label shows your selection. Jobs already submitted keep their original model.

Try a 512 × 512 image first. To compare two models, use the same prompt, seed, settings and size for both renders. Java illustrations and ComfyUI use their own settings.

## Included choices

| Model | Try it for | Download | Published file and terms |
|---|---|---:|---|
| Stable Diffusion 1.5 | General images, the default | 2.13 GB | [Comfy Org](https://huggingface.co/Comfy-Org/stable-diffusion-1.5/blob/88ab1c3fe1ac966875589a4539aecafcdd3ede59/v1-5-pruned-emaonly-fp16.safetensors) · [OpenRAIL-M](https://huggingface.co/spaces/CompVis/stable-diffusion-license) |
| DreamShaper 8 | Fantasy landscapes and illustrations | 2.13 GB | [Lykon](https://huggingface.co/Lykon/DreamShaper/blob/228d79cb20811466f5c5710aa91f05dabd0b8a14/DreamShaper_8_pruned.safetensors) · [Creator’s terms](https://civitai.com/models/4384/dreamshaper) |
| Interior Design SuperM v2 | Rooms and furnishings | 2.13 GB | [Comfy Org](https://huggingface.co/Comfy-Org/stable-diffusion-1.5/blob/9cfd069101959ca3828bf9c04a4419870832b74f/interiordesignsuperm_v2.safetensors) · [OpenRAIL-M](https://huggingface.co/spaces/CompVis/stable-diffusion-license) |

The library accepts only these specific full SD 1.5 Safetensors files. Their exact versions, byte counts and SHA-256 checksums are pinned in [ModelLibrary.java](src/trinity/ModelLibrary.java). DreamShaper’s repository labels its terms as “other”. Check the creator’s page for the version you plan to use.

## Files and privacy

Trinity saves models beside the app in `..\java-tools\trinity-ai\models`. It saves just the chosen filename in `trinity-selection.txt` there. Keep the model files in place while jobs are running.

Downloads use Windows curl over HTTPS to fetch public files from Hugging Face and its download hosts. No login is needed. Trinity sends no prompts, images or account details with this request. After downloading, Trinity checks the size and SHA-256 of the temporary file before moving it into place. The local renderer also verifies the model before its first use.

## If something goes wrong

- **Low space** means the drive needs room for the download plus 256 MiB. Allow additional space for your finished media.
- **Interrupted download** means you can check the connection and retry. Choose **Resume** to continue where you left off. If the server refuses to resume, use **Discard** to remove only the saved partial download.
- **Check file** or **SHA-256 mismatch** means the file needs attention. Close Trinity, move the affected file out of the models folder and try downloading it again. The library leaves existing files intact.
- **Selected · Missing** means Trinity still remembers your choice. Download that model again or choose **Use** on a different one. Trinity only defaults to the standard model when it has no readable, recognized preference.
