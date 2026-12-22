# Trinity v2.80.0 · Web references

## Browser workspace

Choose **Browser** in the desktop’s top bar to open the local companion. It adapts to narrow windows and wide screens. Use the aspect-ratio buttons to switch between square, landscape and portrait. The sample scene is labeled and only fills out the form when you click **Use prompt**. Open **Advanced settings** to choose a sampling preset or set an exact number of steps. A completed refinement offers **Compare**. Drag the divider to check it against the source result. Comparisons in the browser belong to the current tab and do not persist through a reload.

## Before you generate

For **Text to image** with Local AI or ComfyUI, web search starts **on**. The form shows the public words Trinity will send. Review them before choosing **Generate** in the desktop app or **Search & review** in the browser. Typing does not send a search. If you want to keep a prompt private, clear the search checkbox first. The desktop app and browser remember this preference separately when storage is available.

Only the displayed search words go to Wikimedia, up to 120 characters. A short prompt can appear in full. Trinity skips searches that look like links, file paths, email addresses, phone numbers or credentials. This check can miss personal details, including names and locations. Keep private details out of public searches.

## Pick an image or skip

1. Select a result to load its preview. Read the creator and license, then open the source page to check any credit or reuse requirements. If the results look unrelated, try a short subject like **lighthouse** and click **Find images**.
2. **Use reference** on desktop or **Generate with reference** in the browser starts an Image to image job at 55% strength with your original prompt and the selected image.
3. **Generate without reference** runs your text prompt alone, even when Wikimedia is offline. **Cancel** or Escape returns to editing without generating. An online lookup may already have reached Wikimedia.
4. Repeating a reviewed set of words skips the lookup. Toggle search off and back on to review another reference.

The desktop **Web references** tool also opens a blank manual search. Importing there places a picture into Image to image so you can set strength yourself. **Search the web** opens DuckDuckGo in your usual browser with the words in the search field. That browser has its own history and privacy settings.

## Data and limits

- Image search uses the [Wikimedia Commons search API](https://www.mediawiki.org/wiki/API:Search). When needed Trinity tries images from a matching English Wikipedia article. Only Commons JPEG or PNG images qualify. The [image information API](https://www.mediawiki.org/wiki/API:Imageinfo) supplies thumbnail links, creator and license details when available.
- Search and preview requests use HTTPS with fixed Wikimedia hosts, timeouts and no HTTP redirects. The search service receives your query and normal connection information. Trinity does not send local images, negative prompts, audio, model files or credentials to the search service.
- The last search result can be reused for five minutes in memory. The browser sends POST requests with `X-Trinity: 1` to `/api/references/search` with a public query and `/api/references/preview` with a recent result ID. Preview handles expire after 15 minutes or eviction from a 128-item list. The browser cannot supply a download URL.
- Metadata is limited to 2 MiB per request. Image downloads are limited to 6 MiB, 12 megapixels and 8,192 pixels per edge. Trinity decodes the selected image and creates a fresh PNG up to 1,280 pixels on its long edge. Desktop imports use temporary files scheduled for removal at normal exit. Browser imports use the regular local upload flow. Neither stores a license record with the rendered file. Keep the source link and credit if you need them.
- Web references do not add internet access to a model or change the computer selected to run a job. If you share rendering with another computer, the normal [Computers](COMPUTERS.md) rules still apply.

## Checks

`WebReferencesTest` exercises privacy checks, safe URLs, image size limits, attribution, desktop controls and loopback request validation using synthetic data. The optional `WebLiveCheck` queries only the public subject “lighthouse,” checks one PNG import and deletes it. On 64-bit Java 8 Update 321 the live check returned 18 references and validated a 715 × 1,280 PNG. Results and service availability vary. Neither check runs generation.
