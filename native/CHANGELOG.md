# Trinity Native changelog

## v3.0.0

- Rebuilt the Windows workspace around four independent drafts. The running job keeps a snapshot of its inputs. You can edit the next prompt while an image is being made. Use **Back to draft** or Ctrl+D to get back to your input.
- Replaced the mountain illustration with Trinity's blue Matrix rain. Pause it with Ctrl+Shift+M or the button on the canvas. The desktop draws its own letters. They stop moving when the window is inactive, covered by a result or minimized.
- Kept the triangle, added a summary of what the next click will make and improved keyboard focus. The split view now lines up pictures of different shapes. Labels, dates and names support multi-word searches. Files shows older Java stars without changing them.
- Fixed fitting images before adding bars, leaving Save attached to the wrong result, and closing a frame export mid-save. Cleanup problems no longer hide a successfully saved result.
- Kept the direct engines, recipes, Java service adapters, model tools and separate companion. No automatic migration of earlier files. Only the rain preference is new on disk.

## v3.0.1

- Closing during a render offers **Keep working** or **Cancel and close**. A save in progress gets time to finish. If the service cannot confirm a stop, Trinity stays open and explains how to check the job.
- Cancel a preview without losing the saved file. Old Save actions are cleared. The media worker releases both output streams before removing scratch files.
