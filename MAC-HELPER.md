# Trinity Helper v2.80.0 for Mac

Use the Mac as an optional rendering helper for Trinity on Windows. **Sharing starts off.** The Mac handles one still or source frame at a time using its own ComfyUI and SDXL. The Windows computer assembles the video and handles sound. Each computer uses its own memory.

## What you need

- A Mac with an existing 64-bit Java installation. The launcher checks for Java 8 first, including 8 Update 321. Native Apple Silicon JDK 21 or 17 also works with the Java 8 class files. Use a JDK with desktop support.
- Tailscale running on both computers. The Mac needs the Tailscale command-line tool. Your private network must allow the Windows computer to reach the Mac on TCP port 18487. Leave the public internet and router settings alone.
- ComfyUI running on the Mac at `127.0.0.1:8188`, with `sd_xl_base_1.0.safetensors` listed in its checkpoint selector. The helper uses the standard image nodes. Keep ComfyUI local.

The helper does not install software, move models, launch ComfyUI or start the Windows studio.

## Connect the computers

1. On the Mac, keep **Start Trinity Helper v2.80.0.command**, **Trinity-v2.80.0.jar** and the **lib** folder together. Open the command file. If it lost its executable permission during extraction, open Terminal in that folder and run `/bin/sh "./Start Trinity Helper v2.80.0.command"`.
2. Look for **ComfyUI and SDXL detected**. If needed, start your existing ComfyUI and select **Check again**.
3. Open **Computers** and select **Start sharing**. Sharing lasts one hour. Use the Tailscale IPv4 address shown on the Mac.
4. On Windows, open Trinity’s **Computers**, enter the Mac’s address and select **Request**. On the Mac, compare the sender’s address with the Windows computer’s own Tailscale address. Select **Approve** only for a computer you recognize.
5. On Windows, select **Refresh** and choose **Helpers only** to send local AI rendering to the approved Mac. Try a small still first. If you have several helpers, check which model each one offers. The Mac uses SDXL, so its pictures may look different from the Windows SD 1.5 models.

## Privacy and stopping

The helper can receive prompt text, negative prompts, render settings and resized source pixels. **ComfyUI may keep input images, output pictures, job history and prompt metadata on the Mac.** Use this only with a trusted computer and media you are willing to share with it.

Closing **Computers** leaves sharing active. Use **Revoke** to remove one sender, **Stop sharing** to end incoming access, or close **Trinity Helper** to quit. The helper requests cancellation of active work and leaves ComfyUI running. Check the ComfyUI queue if a request was interrupted. On Windows, choose **Local only** to keep future jobs on that computer.

## Check without sharing

In Terminal, from the helper folder, use either command below. Neither starts a helper server or submits a render.

~~~sh
/bin/sh "./Start Trinity Helper v2.80.0.command" --check-runtime
/bin/sh "./Start Trinity Helper v2.80.0.command" --check-comfy
~~~

To choose an existing Java installation for one launch, set `TRINITY_JAVA_HOME` to its home directory. For example, if Java 21 is already installed, use the following command.

~~~sh
TRINITY_JAVA_HOME="$(/usr/libexec/java_home -F -v 21)" /bin/sh "./Start Trinity Helper v2.80.0.command"
~~~
