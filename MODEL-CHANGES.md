# Installing and switching local models

Open **Models** in the Trinity desktop app. You can keep working while this window is open. **Refresh** checks the selected model, available space and engine files locally. If Trinity reports a missing engine, run the versioned **Install Local AI** command shown in the window.

- **Download** asks for confirmation before contacting Hugging Face. The three catalog entries retain their pinned revisions, expected sizes and SHA-256 fingerprints. Use **Source** and the terms links to review them in your browser.
- **Pause** or close the library to keep your progress. **Resume** requests the remaining bytes. After an interruption, open the library again to see how much was saved. A complete download offers **Finish** for offline verification.
- **Discard** removes a saved download after confirmation. Use it if a server cannot resume. Trinity leaves installed models alone.
- **On disk** means the file has the expected size. **Verify** checks the selected file against its full fingerprint offline. **Use** performs the same check before switching new renders to a different model. Cancelling a check leaves your selection unchanged.
- If the selected model is missing, download it again or choose another model. If a file fails verification, open **Folder**, move the damaged file aside, and refresh before downloading again.

## Storage and recovery

Each model takes about 2.13 GB. Trinity reserves another 256 MiB during a download. When resuming, it first copies the saved bytes into a new file so it never appends to an existing file. It may temporarily need as much space as the larger of the saved portion and the remaining download, plus that reserve. It verifies the complete file before installation.

Trinity keeps temporary downloads beside the models under names beginning with `.trinity-` and ending in `.part`. An empty `.trinity-models.lock` file lets cooperating windows coordinate writes. Closing a transfer releases the lock. The empty file can remain.

## Offline checks

`ModelLibraryTest`, `ModelLibraryResumeTest` and `ModelLibraryWindowTest` run without network access by default. They use small synthetic files and test transfer limits, recovery, corruption, cancellation, concurrent writers and the desktop layout. Live hosting and real model downloads were outside this offline test pass.
