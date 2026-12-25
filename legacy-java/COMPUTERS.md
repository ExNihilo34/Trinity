# Sharing work in Trinity v2.80.0

Open **Computers** in Trinity's top bar. The first row chooses where to render your jobs. **Help another computer** controls whether this machine accepts jobs from other people. These settings are independent.

## Choose where to render

| Mode | What happens | When to choose it |
| --- | --- | --- |
| **Local only** | Render on this computer. Turn off web search too for private prompts. | Work privately or with no helper available. |
| **Balanced** | Trinity can distribute eligible frames across this computer and available helpers. A single picture runs on one computer. | Keep several machines working on a sequence. |
| **Helpers only** | Send eligible picture or frame rendering to approved helpers. This computer still prepares inputs, receives results and finishes the video. | Reduce the memory needed for AI rendering here. |

**Local only** is the default. These controls apply to supported **Local AI** work. The sender handles sound and final video assembly. Each computer needs enough memory to run its own model. Several computers cannot combine their RAM or GPU memory for a single picture. Sharing frames can take longer when copying the pictures across the network costs more time than rendering them.

### Choose compatible models

Windows helpers use their selected SD 1.5 checkpoint. **Balanced** needs an exact match with the sender's selected checkpoint. **Helpers only** chooses the ready helper with the most free system RAM and keeps that model for the whole job. Trinity looks for at least 3 GiB of free system RAM on SD 1.5 helpers and 6 GiB on SDXL helpers. These minimums do not guarantee that a model will fit. A long video can use several helpers with the same model.

The Mac Java helper uses the local ComfyUI service at `127.0.0.1:8188` with `sd_xl_base_1.0.safetensors`. To use the Mac mini's SDXL model from a Windows computer running SD 1.5, choose **Helpers only**. Make the Mac mini the only available helper if you want that particular model.

## Connect your computers

1. Open Trinity on both machines with Tailscale connected to the same private network. Keep the helper awake and check that it has the model you want. Trinity uses TCP port 18487 on the Tailscale address. Keep the port private.
2. On the helper, open **Computers** and choose **Start sharing**. Note the displayed Tailscale IPv4 address and remaining time.
3. On the computer where you create the job, enter the helper's address under **Add a helper** and choose **Request**. Enter the four numbers separated by dots. Leave out the web address, port and any sign-in details.
4. On the helper, compare the incoming request's **Sender** IP to the address of your sending computer in Tailscale. Choose **Approve** only if you recognize both the device and the request. Otherwise choose **Decline**.
5. Back on the sender, wait for **Ready** or choose **Refresh**. Select **Balanced** or **Helpers only**. Start with a small picture to check the connection and model before rendering a sequence.

## Read the status

- **This computer** shows available system RAM and whether Trinity is rendering. The blue bar shows the fraction of RAM available. This is system memory, separate from dedicated video memory.
- **Helper** rows identify machines you can request work from. Available helpers report their free and total RAM and model when known. **Rendering** means the computer is busy.
- **Sender** rows identify computers asking to use this machine. **Approval needed** requires a decision here. **Awaiting approval** means the decision belongs on the other machine.
- **Offline** can mean that the helper stopped sharing, went to sleep or lost its Tailscale connection. Check the other machine and select **Refresh**. If necessary, remove the old entry and pair it again.
- **Helpers only** needs an available, compatible helper. If one is unavailable, choose **Local only** to continue here.

## Stop or revoke access

Sharing lasts one hour. Closing the Computers window leaves the session active. On the helper, **Revoke** withdraws a sender's permission. **Stop sharing** stops accepting incoming work. On the sender, **Remove** forgets a helper and **Local only** keeps subsequent rendering here.

Use only trusted machines. The helper's ComfyUI may retain input and output files. Rendering on another computer can share prompts, source images and generated frames with that computer. Check the address on both machines before approving. The Computers window does not ask for passwords or provide remote desktop or command access.
