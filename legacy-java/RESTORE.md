# Restore Trinity's Windows dependencies

Use this after cloning the source. Work in a writable folder on a local Windows drive. Open Windows PowerShell 5.1 or PowerShell 7 in the project folder.

~~~powershell
.\Restore-Dependencies.ps1
.\Restore-Dependencies.ps1 -VerifyOnly
~~~

The first command checks existing files and downloads only what is missing. The second checks all five files without downloading or writing anything. No account, administrator access or system installation is required. See [TESTING.md](TESTING.md) for Java and build instructions. The script does not download Java, AI models or the Trinity application JAR.

| Destination | Source |
| --- | --- |
| `lib\gson-2.11.0.jar`, `lib\jcodec-0.2.5.jar`, `lib\jcodec-javase-0.2.5.jar` | [Maven Central](https://repo.maven.apache.org/maven2/) |
| `bin\ffmpeg.exe`, `bin\ffprobe.exe` | [Gyan FFmpeg Windows essentials](https://www.gyan.dev/ffmpeg/builds/ffmpeg-release-essentials.zip), version 9.1 |

## Restore offline

Point **SourceDirectory** at a trusted local copy. Files may sit directly in that folder or under its `lib` and `bin` subfolders. Only missing files are needed. This option disables all downloads.

~~~powershell
.\Restore-Dependencies.ps1 -SourceDirectory 'D:\Trinity dependencies'
~~~

If you have the original Windows essentials ZIP instead of the two programs, add **FFmpegArchive**. With the JARs already present, use the second command alone.

~~~powershell
.\Restore-Dependencies.ps1 -SourceDirectory 'D:\Trinity dependencies' -FFmpegArchive 'D:\FFmpeg-9.1.zip'
.\Restore-Dependencies.ps1 -Offline -FFmpegArchive 'D:\FFmpeg-9.1.zip'
~~~

Without **Offline** or **SourceDirectory**, specifying **FFmpegArchive** still permits missing JAR downloads. Use local folders without network shares, symbolic links or junctions.

## If verification fails

The archive address may now serve a newer build. Trinity accepts only the original ZIP with SHA-256 `b9bbbb3acece000cbeec994f856649354e52c773807841e78908374b24d658fd`. It checks this before reading the archive, then checks each file's size and SHA-256 against the values in [Restore-Dependencies.ps1](Restore-Dependencies.ps1).

Existing files are never overwritten. If a file differs, review it and move it aside yourself before retrying with a trusted copy. Keep the pinned hashes unchanged.
