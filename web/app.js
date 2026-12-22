"use strict";

const byId = id => document.getElementById(id);
const editor = byId("editor");
const mode = () => editor.elements.mode.value;
const renderer = () => byId("renderer").value;
const comfy = () => renderer() === "comfy";
const local = () => renderer() === "local";
const neural = () => local() || comfy();
const isVideo = () => mode().endsWith("-to-video");
const animation = () => mode() === "image-to-video";
const isWan = () => comfy() && animation();
const needsFile = () => mode() !== "text-to-image";
const sourceIsVideo = () => mode() === "video-to-video";
const restyling = () => sourceIsVideo() && neural() && byId("restyle").checked;
const workflow = () => health?.workflows.find(entry => entry.mode === mode());
const rendererName = key => ({local: "Local AI", comfy: "ComfyUI", java: "Java", grade: "Color grade"})[key] || "Trinity";
const reducedMotion = matchMedia("(prefers-reduced-motion: reduce)");
const compact = matchMedia("(max-width: 900px)");
const scroll = el => el.scrollIntoView({block:"nearest", inline:"nearest", behavior:reducedMotion.matches ? "instant" : "smooth"});
const numericFields = ["width", "height", "steps", "cfg", "strength", "frames", "fps"];
const javaExamples = {
  "text-to-image": "A blue whale in space, violet galaxy, planets and stars",
  "image-to-image": "Vintage, warm colors and soft film grain",
  "image-to-video": "Slow zoom in with drifting fireflies",
  "video-to-video": "Matrix blue"
};
const comfyExamples = {
  "text-to-image": "A glass observatory on a basalt cliff above midnight clouds. Electric blue stars reflected in the windows, wide cinematic composition, subtle film grain.",
  "image-to-image": "Repaint the scene as a detailed cyanotype, with luminous blue shadows, delicate ivory highlights and the texture of linen paper.",
  "image-to-video": "A slow camera glide toward the subject. Soft blue light sweeps across the scene as tiny specks of dust drift through the air.",
  "video-to-video": "Matrix blue"
};
const example = key => (neural() ? comfyExamples : javaExamples)[key];
const messages = {
  queued: "Queued", checking: "Checking resources", running: "Generating",
  completed: "Completed", failed: "Generation failed", cancelled: "Cancelled"
};
const inProgress = job => ["queued", "checking", "running"].includes(job.status);
let health, selectedFile, fileURL, selectedId;
let submitting = false;
let jobs = [];
let resultIndex = 0;

function notice(id, message = "") {
  if (byId(id).textContent === message && byId(id).hidden === !message) return;
  byId(id).textContent = message;
  byId(id).hidden = !message;
}

async function request(path, body, timeout = 20000) {
  const options = {cache: "no-store", credentials: "omit", redirect: "error"};
  if (body !== undefined) {
    const raw = body instanceof File;
    options.method = "POST";
    options.body = raw ? body : JSON.stringify(body);
    options.headers = {"Content-Type": raw ? body.type : "application/json", "X-Trinity": "1"};
  }
  const controller = new AbortController();
  const timer = setTimeout(() => controller.abort(), timeout);
  let response, data;
  try {
    response = await fetch(path, {...options, signal: controller.signal});
    data = await response.json();
  } catch {
    throw new Error("Can't reach Trinity. Check the local server and refresh. Check recent jobs before resubmitting.");
  } finally {
    clearTimeout(timer);
  }
  if (!response.ok) throw new Error(data.error || "The local server could not complete this request.");
  return data;
}

// Engine health is separate from job history. Old results remain usable during an outage.
function space(mb) {
  return mb == null ? "Unavailable" : mb >= 1024 ? (mb / 1024).toFixed(1) + " GB" : Math.round(mb) + " MB";
}

function updateAvailability() {
  const entry = workflow();
  const online = health?.engine.online || (sourceIsVideo() && entry?.configured && !health?.failed);
  const canRestyle = sourceIsVideo() && neural() && entry?.ai_restyle === true && health.engine.online;
  const interrupted = restyling() && !canRestyle;
  byId("restyle-option").hidden = !sourceIsVideo() || !neural();
  byId("restyle").disabled = !canRestyle;
  byId("grade-only").hidden = !interrupted;
  byId("restyle-note").textContent = local() ?
    (canRestyle ? "SD 1.5 redraws each frame. Use 2–24 frames at a constant rate, up to 512 px on the long edge." : health?.engine.detail || "Checking local diffusion…") :
    canRestyle ?
    "Use 5–81 frames at a constant frame rate. Trinity renders the entire shot at about 512 px on its long edge. Longer clips are rejected without trimming." :
    "Start ComfyUI with the Wan video restyle workflow. Full-length grading is available locally.";
  let message = "";
  if (!online) {
    message = health?.engine.detail || "Checking the local engine…";
    if (!health?.failed && health?.workflows.some(item => item.mode === "video-to-video" && item.ready)) {
      message += " Full-length color grading works without a model.";
    }
  }
  else if (!entry?.configured || entry.blocked) message = entry?.detail || "Workflow unavailable.";
  else if (interrupted) message = "AI restyling is unavailable. Reconnect the engine or return to full-length grading.";
  else if (entry.ready === false && (isVideo() || !byId("checkpoint").value)) message = entry.detail;
  notice("availability", message);
  byId("fallback").hidden = !health || health.failed || !neural() || !message || restyling();
  const chooseModel = comfy() && online && entry?.configured && !entry.blocked && entry.ready === false &&
    !isVideo() && !byId("checkpoint").value && health.engine.checkpoints?.length;
  byId("choose-model").hidden = !chooseModel;
  const guidance = sourceIsVideo() ? "Grade the complete movie on this computer." :
    !needsFile() && local() ? "Start with 512 × 512 for a quick first render." : entry?.detail;
  notice("workflow-detail", entry?.ready && !restyling() ? guidance : "");
  const customCheckpoint = comfy() && !isVideo() && byId("checkpoint").value;
  byId("generate").disabled = submitting || !online || !entry?.configured || entry.blocked ||
    interrupted || (!entry.ready && !customCheckpoint);
  if (!submitting) {
    byId("action").textContent = restyling() ? "Restyle shot" : sourceIsVideo() ? "Process full video" :
      (health?.demo ? "Run demo" : "Generate") + (isVideo() ? " video" : " image");
  }
  byId("preview-note").textContent = sourceIsVideo() && !restyling() ? "Local grading" : rendererName(renderer());
  byId("generate").setAttribute("aria-busy", String(submitting));
  discloseSearch();
  updateMovie();
}

let checking;
async function refreshHealth() {
  if (checking?.renderer === renderer()) return;
  const probe = checking = {renderer: renderer()};
  byId("refresh").disabled = true;
  const first = !health?.workflows.length;
  let response;
  try {
    response = await request(local() ? "/api/local" : comfy() ? "/api/health" : "/api/java");
  } catch (error) {
    response = {...health, failed: true, workflows: health?.workflows || [], engine: {online: false, detail: error.message}};
  }
  // A slow ComfyUI response must never overwrite a newer renderer selection.
  if (checking !== probe) return;
  health = response;
  const {engine, demo, version} = health;
  byId("demo").hidden = !demo;
  byId("health").dataset.state = engine.online ? "online" : "offline";
  byId("connection-label").textContent = health.failed ? "Server offline" : engine.online ? (local() ? "SD 1.5 installed" : comfy() ? "ComfyUI online" : "Java ready") : local() ? "SD 1.5 unavailable" : "ComfyUI offline";
  byId("engine-detail").textContent = engine.detail;
  byId("version").textContent = "Trinity" + (version ? " v" + version : "");
  byId("device").textContent = engine.device || "Unavailable";
  byId("ram").textContent = space(engine.ram_free_mb);
  byId("vram").textContent = space(engine.vram_free_mb);
  byId("disk").textContent = space(health.disk_free_mb);

  if (engine.online) {
    const checkpoints = byId("checkpoint");
    const files = engine.checkpoints || [];
    const current = checkpoints.value;
    if (JSON.stringify(Array.from(checkpoints.options, x => x.value).slice(1)) !== JSON.stringify(files)) {
      checkpoints.replaceChildren(new Option("Workflow default", ""), ...files.map(name => new Option(name, name)));
      if (files.includes(current)) checkpoints.value = current;
    }
  }
  if (first && workflow()) resetSettings(true);
  updateAvailability();
  byId("refresh").disabled = false;
  checking = null;
}

byId("renderer").onchange = () => {
  if (byId("restyle").checked) {
    byId("restyle").checked = false;
    changeRestyle();
  }
  const prompt = byId("prompt");
  if (prompt.value === (neural() ? javaExamples : comfyExamples)[mode()]) prompt.value = example(mode());
  health = undefined;
  byId("health").dataset.state = "checking";
  byId("connection-label").textContent = "Checking…";
  byId("engine-detail").textContent = "Checking the local renderer…";
  for (const field of ["device", "ram", "vram", "disk"]) byId(field).textContent = "—";
  resetSettings(true);
  updatePrompt();
  notice("error");
  refreshHealth();
};

byId("refresh").onclick = refreshHealth;
byId("fallback").onclick = () => {
  byId("renderer").value = "java";
  byId("renderer").onchange();
  byId("renderer").focus();
};
document.addEventListener("click", event => {
  if (!byId("health").contains(event.target)) byId("health").open = false;
});
function expandPreview(expand) {
  const toggle = byId("expand");
  document.body.classList.toggle("expanded", expand);
  toggle.setAttribute("aria-pressed", String(expand));
  toggle.title = expand ? "Restore preview" : "Expand preview";
  toggle.setAttribute("aria-label", toggle.title);
  toggle.querySelector("use").setAttribute("href", expand ? "#shrink-icon" : "#expand-icon");
  // Keep the playing media in the same element and make the covered controls unreachable.
  for (const el of [document.querySelector("header"), byId("recent"), editor, ...document.querySelectorAll(".skip")]) {
    el.inert = expand;
  }
  if (expand) byId("health").open = false;
  toggle.focus({preventScroll:true});
}
const expanded = () => document.body.classList.contains("expanded");
byId("expand").onclick = () => { if (!submitting) expandPreview(!expanded()); };
byId("shortcuts").onclick = () => byId("keys").showModal();
byId("keys-close").onclick = () => byId("keys").close();
document.addEventListener("keydown", event => {
  if (document.querySelector("dialog[open]") || event.isComposing || event.defaultPrevented) return;
  if (event.key === "Escape") {
    if (expanded()) expandPreview(false);
    if (byId("health").open) {
      byId("health").open = false;
      byId("health").querySelector("summary").focus();
    }
    return;
  }
  if (submitting) return;
  if (event.altKey && !event.ctrlKey && !event.metaKey && !event.shiftKey) {
    if (event.key === "Enter") {
      event.preventDefault();
      expandPreview(!expanded());
    } else if (event.code === "KeyP") {
      event.preventDefault();
      focusPrompt();
    }
  }
  if (event.key === "?" && !event.altKey && !event.ctrlKey && !event.metaKey && !event.target.matches("input,textarea,select")) {
    event.preventDefault();
    byId("keys").showModal();
  }
});

// Aspect buttons use exact ratios and honor the selected model's resolution step.
const ratioButtons = document.querySelectorAll("[data-ratio]");
function updateSize() {
  const width = byId("width").valueAsNumber;
  const height = byId("height").valueAsNumber;
  for (const button of ratioButtons) {
    const [x, y] = button.dataset.ratio.split(":").map(Number);
    button.setAttribute("aria-pressed", width * y === height * x);
  }
  byId("size").textContent = width && height ? width + " × " + height + " px" : "Set a size";
  if (animation()) byId("size").textContent += " · " + byId("frames").value + " frames";
  updateMovie();
}

for (const button of ratioButtons) {
  button.onclick = () => {
    const [x, y] = button.dataset.ratio.split(":").map(Number);
    const unit = Number(byId("width").step);
    const defaults = workflow()?.defaults;
    const extent = Math.max(defaults?.width || 512, defaults?.height || 512);
    const scale = Math.max(Math.ceil(64 / (unit * Math.min(x, y))),
      Math.round(extent / (unit * Math.max(x, y)))) * unit;
    byId("width").value = x * scale;
    byId("height").value = y * scale;
    updateSize();
  };
}
for (const key of ["width", "height", "frames", "fps", "segments"]) byId(key).oninput = updateSize;

function updateMovie() {
  const full = sourceIsVideo();
  byId("movie").hidden = !isVideo();
  byId("segments-block").hidden = byId("segments").disabled = !animation();
  byId("amount-block").hidden = byId("amount").disabled = !full;
  const original = byId("sound").querySelector('option[value="original"]');
  original.hidden = original.disabled = !full;
  byId("audio-block").hidden = byId("audio").disabled = !isVideo() || byId("sound").value !== "custom";
  if (!isVideo()) return;
  if (full && !selectedFile) {
    byId("file-types").textContent = restyling() ? (local() ? "MP4 or WebM · 2–24 frames · Up to 1 GiB" : "MP4 or WebM · 5–81 frames · Up to 1 GiB") : "MP4 or WebM · Up to 10 minutes and 1 GiB";
  }
  const seconds = (1 + Number(byId("segments").value) * (Number(byId("frames").value) - 1)) / Number(byId("fps").value);
  const sourceDuration = byId("file-preview").querySelector("video")?.duration;
  byId("duration").textContent = restyling() ? "Trinity checks the frame count and timing before rendering." : full ?
    (Number.isFinite(sourceDuration) ? sourceDuration.toFixed(1) + " s · " : "") + "Keeps the full clip at its source size and frame rate." :
    health?.demo ? "Demo uses a two-second sample with your sound settings." :
    Number.isFinite(seconds) && seconds > 0 ? "About " + seconds.toFixed(1) + " s. Segments join into one continuous clip." : "";
  const sounds = {
    auto: full ? "Automatic keeps source audio or supplies a synth score if the clip is silent." : "Automatic adds a locally generated synth score.",
    original: "Use sound from the uploaded video.",
    score: "Create an instrumental track on this computer.",
    silent: "Export without sound.",
    custom: "Use your audio file as the soundtrack."
  };
  byId("audio-help").textContent = sounds[byId("sound").value];
}

byId("sound").onchange = updateMovie;
let gradeStrength;
function changeRestyle() {
  const active = restyling();
  const prompt = byId("prompt");
  drafts.set(active ? "video-to-video" : "ai-restyle", prompt.value);
  prompt.value = drafts.get(active ? "ai-restyle" : "video-to-video") ?? "";
  const amount = byId("amount");
  if (active) gradeStrength = amount.value;
  amount.min = active ? "0.1" : "0.01";
  amount.max = active ? "0.85" : "1";
  amount.value = active ? (local() ? "0.35" : "0.4") : gradeStrength;
  updatePromptFields();
  updatePrompt();
  updateIdeas();
  updateAvailability();
  notice("error");
}
byId("restyle").onchange = changeRestyle;
byId("grade-only").onclick = () => {
  byId("restyle").checked = false;
  changeRestyle();
};

function updatePromptFields() {
  const grade = sourceIsVideo() && !restyling();
  byId("grades").hidden = !grade;
  byId("prompt-label").textContent = grade ? "Color grade" : restyling() ? "Scene description" : "Prompt";
  byId("prompt").placeholder = grade ? "Choose a grade or describe the color treatment…" :
    neural() ? "Describe the subject, setting, lighting and style you want…" : example(mode());
  byId("amount").min = restyling() ? "0.1" : "0.01";
  byId("amount").max = restyling() ? "0.85" : "1";
}

for (const chip of byId("grades").querySelectorAll("button")) {
  chip.title = "Set the color prompt to " + chip.textContent;
  chip.onclick = () => {
    byId("prompt").value = chip.textContent;
    updatePrompt();
  };
}

// A preset changes only the step count in its own form. Manual edits remain available.
function markStepPreset(group) {
  const count = byId(group.dataset.stepTarget).valueAsNumber;
  for (const button of group.querySelectorAll("button")) {
    button.setAttribute("aria-pressed", String(Number(button.dataset.steps) === count));
  }
}
for (const group of document.querySelectorAll(".step-options")) {
  const field = byId(group.dataset.stepTarget);
  field.addEventListener("input", () => markStepPreset(group));
  for (const button of group.querySelectorAll("button")) {
    button.title = "Use " + button.dataset.steps + " sampling steps";
    button.onclick = () => {
      field.value = button.dataset.steps;
      markStepPreset(group);
    };
  }
}

function resetSettings(keepMovie = false) {
  const defaults = workflow()?.defaults || {};
  const unit = isWan() ? 32 : 8;
  const edge = comfy() ? 1536 : animation() ? 1920 : local() ? 1536 : 4096;
  byId("width").step = byId("height").step = unit;
  byId("width").max = byId("height").max = edge;
  byId("strength").min = local() && animation() ? "0.1" : "0.01";
  byId("strength").max = local() && animation() ? "0.85" : "1";
  byId("frames").step = isWan() ? 4 : 1;
  byId("frames").min = isWan() ? 5 : 1;
  for (const key of numericFields) {
    const field = byId(key);
    const enabled = !sourceIsVideo() && (neural() || !["steps", "cfg"].includes(key)) &&
      (!["frames", "fps", "strength"].includes(key) || (key === "strength" ? mode() === "image-to-image" || (local() && animation()) : animation()));
    field.disabled = field.parentElement.hidden = !enabled;
    if (defaults[key] !== undefined) field.value = defaults[key];
  }
  byId("checkpoint-block").hidden = byId("checkpoint").disabled = !comfy() || isVideo();
  byId("negative-block").hidden = byId("negative_prompt").disabled = !neural() || sourceIsVideo();
  byId("step-options").hidden = !neural() || isVideo();
  markStepPreset(byId("step-options"));
  byId("adjustments").hidden = byId("adjustments").disabled = neural() || sourceIsVideo();
  byId("seed").disabled = sourceIsVideo();
  byId("movie").hidden = !isVideo();
  if (!keepMovie) {
    byId("amount").value = 0.8;
    byId("segments").value = defaults.segments ?? 1;
    byId("stabilize").checked = true;
    byId("sound").value = "auto";
    byId("audio").value = "";
    for (const field of byId("adjustments").querySelectorAll("input")) field.value = field.defaultValue;
    for (const select of byId("adjustments").querySelectorAll("select")) select.selectedIndex = 0;
  }
  byId("canvas-size").hidden = byId("advanced").hidden = sourceIsVideo();
  updatePromptFields();
  byId("checkpoint").value = "";
  byId("seed").value = "";
  byId("limits").textContent = "Use 64–" + edge + " pixels in multiples of " + unit + "." +
    (isWan() ? " Set 5–81 frames in steps of four. Wan supports 921,600 pixels per frame and 32 million per segment." :
      animation() ? " Try 1920 × 1080 or 1080 × 1920. Maximum 2,073,600 pixels per frame." :
      local() ? " For SD 1.5, try 512 × 512. Larger stills take longer." :
      !comfy() ? " Try 3840 × 2160 for a 4K landscape or 4096 × 4096 for a square." : "");
  const ratios = isVideo() ? ["8:5", "5:8"] : ["3:2", "2:3"];
  ratios.forEach((value, index) => {
    const button = ratioButtons[index + 1];
    button.dataset.ratio = value;
    button.lastChild.textContent = value;
  });
  updateSize();
  updateAvailability();
}

byId("defaults").onclick = () => resetSettings();
byId("checkpoint").onchange = updateAvailability;
byId("choose-model").onclick = () => {
  byId("advanced").open = true;
  byId("checkpoint").focus();
};
byId("edit-size").onclick = () => {
  byId("advanced").open = true;
  byId("width").focus();
  byId("width").select();
};
byId("advanced").addEventListener("invalid", () => { byId("advanced").open = true; }, true);
byId("advanced").addEventListener("toggle", () => {
  if (byId("advanced").dataset.initial) { delete byId("advanced").dataset.initial; return; }
  if (byId("advanced").open && !compact.matches && !document.activeElement.matches("#advanced .settings *")) {
    byId("advanced").querySelector("summary").scrollIntoView({block:"start", behavior:"instant"});
  }
});
byId("example").onclick = () => fillPrompt(example(mode()));
byId("clear").onclick = () => fillPrompt("");
function focusPrompt() {
  if (expanded()) expandPreview(false);
  byId("prompt").focus({preventScroll:true});
  scroll(byId("prompt"));
}
function fillPrompt(text) {
  byId("prompt").value = text;
  updatePrompt();
  focusPrompt();
}
function updatePrompt() {
  const text = byId("prompt").value;
  byId("clear").hidden = !text;
  byId("char-count").textContent = text.length.toLocaleString("en-US") + " / 2,000";
  byId("example").hidden = Boolean(text.trim()) || sourceIsVideo();
  for (const chip of byId("grades").querySelectorAll("button")) {
    chip.setAttribute("aria-pressed", text.trim().toLowerCase() === chip.textContent.toLowerCase());
  }
  byId("prompt").setCustomValidity(text.length && !text.trim() ? "Enter a description." : "");
  discloseSearch();
}
byId("prompt").oninput = updatePrompt;

// Mirror WebReferences.query locally. Typing never sends a prompt or a search request.
function publicTerms(text) {
  if (!text || text.length > 2000) return "";
  const value = text.normalize("NFKC").replace(/[\r\n\t\p{Z}]+/gu, " ").trim();
  if (/[\p{Cc}\p{Cf}\\\/|@=]/u.test(value) ||
      /\b(?:https?|ftp|mailto|file|data):|\blocalhost\b|www\.|[\p{L}0-9_-]+\.[\p{L}]{2,}\b|(?:[0-9]{1,3}\.){3}[0-9]+|:[0-9a-f:]*:/iu.test(value) ||
      /\b(?:password|passphrase|passcode|api[ _-]?key|private[ _-]?key|credential[s]?|bearer|authorization|secret|token|access[ _-]?token|phone|e-?mail|private|confidential)\b|(?:sk-|ghp_|github_pat_)[a-z0-9_-]{8,}|[a-z0-9_-]{32,}/i.test(value) ||
      /(?:[0-9][ .()+-]*){7,}/.test(value)) return "";
  const words = value.replace(/[^\p{L}\p{M}\p{N} -]+/gu, " ").replace(/ +/g, " ").trim();
  if (!/[\p{L}\p{N}]/u.test(words)) return "";
  if (words.length <= 120) return words;
  const end = words.lastIndexOf(" ", 120);
  return end > 0 ? words.slice(0, end).trim() : "";
}
let reviewedTerms = "";
function pendingTerms() {
  return neural() && !needsFile() && byId("web-enabled").checked ? publicTerms(byId("prompt").value) : "";
}
function discloseSearch() {
  const opted = byId("web-enabled").checked;
  const terms = pendingTerms();
  byId("web-options").hidden = !neural() || needsFile();
  byId("web-disclosure").textContent = !opted ? "Off. No search terms will be sent." :
    !byId("prompt").value.trim() ? "Review public image references before rendering. Turn off for private prompts." :
    !terms ? "Search skipped. This prompt stays out of web search." :
    terms === reviewedTerms ? "Already reviewed. Toggle search off and on to review again." :
    "Search & review sends “" + terms + "” to Wikimedia.";
  if (!submitting && neural() && !needsFile()) {
    byId("action").textContent = terms && terms !== reviewedTerms ? "Search & review" : "Generate image";
  }
}
try { byId("web-enabled").checked = localStorage.getItem("trinity.webSearch") !== "off"; } catch {}
byId("web-enabled").onchange = () => {
  try { localStorage.setItem("trinity.webSearch", byId("web-enabled").checked ? "on" : "off"); } catch {}
  reviewedTerms = "";
  discloseSearch();
};

// Only the two POSTs below can request public content. The selected image is a local PNG.
function reviewReferences(terms) {
  return new Promise(resolve => {
    const dialog = byId("references"), words = byId("ref-text"), list = byId("ref-list");
    const image = byId("ref-image"), use = byId("ref-use"), link = byId("ref-source");
    const status = text => { byId("ref-status").textContent = text; };
    let epoch = 0, blobURL, file, chosen, controller;
    function clearPreview(text) {
      ++epoch;
      controller?.abort();
      if (blobURL) URL.revokeObjectURL(blobURL);
      image.removeAttribute("src");
      image.hidden = link.hidden = use.disabled = true;
      link.removeAttribute("href");
      file = blobURL = undefined;
      byId("ref-credit").textContent = "";
      notice("ref-note", text);
    }
    async function preview(row, button) {
      clearPreview("Loading preview…");
      for (const item of list.children) item.setAttribute("aria-pressed", item === button);
      byId("ref-credit").textContent = row.artist + " · " + row.license;
      if (/^https:\/\/commons\.wikimedia\.org\/wiki\/File:[A-Za-z0-9%._*+-]+$/.test(row.source)) {
        link.href = row.source;
        link.hidden = false;
      }
      const stamp = epoch;
      controller = new AbortController();
      const requestController = controller;
      const timeout = setTimeout(() => requestController.abort(), 22000);
      status("Checking the selected image…");
      try {
        const response = await fetch("/api/references/preview", {
          method: "POST", headers: {"Content-Type": "application/json", "X-Trinity": "1"},
          cache: "no-store", credentials: "omit", redirect: "error",
          body: JSON.stringify({id: row.id}), signal: requestController.signal
        });
        if (!response.ok || response.headers.get("Content-Type") !== "image/png") throw new Error();
        const blob = await response.blob();
        if (stamp !== epoch) return;
        image.src = blobURL = URL.createObjectURL(blob);
        await image.decode();
        if (stamp !== epoch) return;
        image.alt = row.title;
        file = new File([blob], "Trinity-reference.png", {type: "image/png"});
        image.hidden = use.disabled = false;
        notice("ref-note");
        status("Check the source and license before reuse. With a reference, Trinity uses Image to image at 55% strength.");
      } catch {
        if (stamp !== epoch) return;
        status("Try another image or generate without a reference.");
        notice("ref-note", "Preview unavailable");
      } finally { clearTimeout(timeout); }
    }
    async function search() {
      const query = publicTerms(words.value);
      if (!query) { status("Enter public search words without links or private details."); return; }
      words.value = query;
      clearPreview("Looking for images…");
      list.replaceChildren();
      const stamp = epoch;
      status("Searching Wikimedia…");
      byId("ref-search").disabled = words.disabled = true;
      try {
        const data = await request("/api/references/search", {query}, 40000);
        if (stamp !== epoch) return;
        for (const row of data.results) {
          const button = document.createElement("button");
          const credit = document.createElement("small");
          button.type = "button";
          button.textContent = row.title;
          credit.textContent = row.license;
          button.append(credit);
          button.setAttribute("aria-pressed", "false");
          button.onclick = () => preview(row, button);
          list.append(button);
        }
        status(list.childElementCount ? "Choose an image to see its preview and credit." :
          "No matching images. Try a shorter subject or generate without a reference.");
        notice("ref-note", list.childElementCount ? "Select an image to preview" : "No matches");
      } catch (error) {
        if (stamp !== epoch) return;
        status(error.message);
        notice("ref-note", "Search unavailable");
      } finally {
        if (stamp === epoch) byId("ref-search").disabled = words.disabled = false;
      }
    }
    dialog.onclose = () => {
      clearPreview("");
      list.replaceChildren();
      words.value = "";
      resolve(chosen);
    };
    byId("ref-cancel").onclick = () => dialog.close();
    byId("ref-skip").onclick = () => { chosen = {}; dialog.close(); };
    use.onclick = () => { if (file) { chosen = {file}; dialog.close(); } };
    byId("ref-lookup").onsubmit = event => { event.preventDefault(); search(); };
    words.value = terms;
    dialog.showModal();
    search();
  });
}

function chooseSource(file) {
  notice("error");
  if (file && !byId("source").accept.split(",").includes(file.type)) {
    notice("error", sourceIsVideo() ? "Choose an MP4 or WebM video." : "Choose a PNG, JPEG or WebP image.");
    return;
  }
  if (file && (!file.size || file.size > (sourceIsVideo() ? 1024 : 128) * 1024 * 1024)) {
    notice("error", sourceIsVideo() ? "Choose a nonempty video up to 1 GiB." : "Choose a nonempty image up to 128 MiB.");
    return;
  }
  if (fileURL) URL.revokeObjectURL(fileURL);
  fileURL = undefined;
  byId("source").value = "";
  byId("file-preview").replaceChildren();
  byId("remove").hidden = !file;
  byId("upload-icon").toggleAttribute("hidden", Boolean(file));
  selectedFile = file;
  byId("file-label").textContent = sourceIsVideo() ? "Choose or drop a video" : "Choose or drop an image";
  if (!sourceIsVideo()) byId("file-types").textContent = "PNG, JPEG or WebP · Up to 25 MP and 128 MiB";
  if (file) {
    const preview = document.createElement(sourceIsVideo() ? "video" : "img");
    preview.src = fileURL = URL.createObjectURL(file);
    if (sourceIsVideo()) {
      preview.muted = true;
      preview.preload = "metadata";
      preview.onloadedmetadata = updateMovie;
    }
    else preview.alt = "Source image";
    preview.onerror = () => {
      if (preview.isConnected) notice("error", "Preview unavailable. Check that the file is in a supported format.");
    };
    byId("file-preview").append(preview);
    byId("file-label").textContent = file.name;
    byId("file-types").textContent = (file.size / (1024 * 1024)).toFixed(2) + " MiB · Click to replace";
  }
  updateMovie();
}
byId("remove").onclick = () => chooseSource();
byId("source").onchange = event => {
  if (event.target.files.length) chooseSource(event.target.files[0]);
};
byId("drop").ondragover = event => {
  event.preventDefault();
  byId("drop").classList.add("dragging");
};
byId("drop").ondragleave = () => byId("drop").classList.remove("dragging");
byId("drop").ondrop = event => {
  event.preventDefault();
  byId("drop").classList.remove("dragging");
  if (event.dataTransfer.files.length === 1) chooseSource(event.dataTransfer.files[0]);
  else notice("error", "Drop one file at a time.");
};
let previousMode;
const drafts = new Map();
function changeMode() {
  byId("upload-block").hidden = !needsFile();
  byId("input-label").textContent = sourceIsVideo() ? "Source video" : "Source image";
  byId("source").accept = sourceIsVideo() ? "video/mp4,video/webm" : "image/png,image/jpeg,image/webp";
  if (!needsFile() || !selectedFile || !byId("source").accept.split(",").includes(selectedFile.type)) chooseSource();
  const prompt = byId("prompt");
  if (previousMode === "video-to-video" && byId("restyle").checked) previousMode = "ai-restyle";
  byId("restyle").checked = false;
  if (previousMode) drafts.set(previousMode, prompt.value);
  const exampleUsed = previousMode && prompt.value === example(previousMode);
  prompt.value = drafts.get(mode()) ?? (exampleUsed || sourceIsVideo() ? example(mode()) : "");
  previousMode = mode();
  updateSeedVisibility();
  updatePrompt();
  resetSettings();
  updateIdeas();
  byId("controls").scrollTop = 0;
  notice("error");
}
for (const input of editor.elements.mode) input.onchange = changeMode;

// The illustrated starters only fill the editor. Choosing one never sends a request.
const suggestions = {
  "text-to-image": [
    ["Neon dusk", "City", "A neon city skyline at sunset, amber sun behind skyscrapers, pink clouds reflected in the river, cinematic panorama"],
    ["Forest mist", "Landscape", "A misty emerald forest surrounding a mountain lake, pale dawn light through pine trees, layers of distant peaks"],
    ["Violet orbit", "Space", "A ringed planet above a rocky moon, violet galaxy, luminous dust and stars, cinematic space illustration"]
  ],
  "image-to-image": [
    ["Neon lights", "Color", "Neon pink and warm highlights, deep indigo shadows and subtle film grain"],
    ["Soft morning", "Light", "Soft pastel colors, cool green shadows and subtle warm mist in the morning light"],
    ["Night ink", "Texture", "An ink sketch with fine crosshatching, violet shadows and bold outlines"]
  ],
  "image-to-video": [
    ["Slow drift", "Motion", "Pan left slowly with gentle rain and neon lights"],
    ["Fireflies", "Atmosphere", "Slow zoom in with drifting fireflies and a soft glow"],
    ["Stardust", "Motion", "A still camera with tiny sparkling stars floating across the foreground"]
  ],
  "video-to-video": [
    ["Amber", "Warm grade", "Amber"],
    ["Natural", "Soft grade", "Natural"],
    ["Matrix blue", "Cool grade", "Matrix blue"]
  ]
};
function updateIdeas() {
  const ideaMode = restyling() ? "image-to-image" : mode();
  document.querySelectorAll(".idea").forEach((button, i) => {
    const [name, hint, prompt] = suggestions[ideaMode][i];
    button.querySelector("strong").textContent = name;
    button.querySelector("small").textContent = hint;
    button.title = prompt;
    button.onclick = () => { if (!submitting) fillPrompt(prompt); };
  });
  byId("feature-use").textContent = needsFile() ? (sourceIsVideo() ? "Choose video" : "Choose image") : "Use prompt";
  byId("feature-use").append(byId("example").querySelector("svg").cloneNode(true));
  byId("feature-use").querySelector("use").setAttribute("href", needsFile() ? "#upload" : "#move-icon");
}
byId("feature-use").onclick = () => {
  if (submitting) return;
  if (expanded()) expandPreview(false);
  if (needsFile()) {
    byId("source").click();
    scroll(byId("drop"));
  } else {
    fillPrompt("A luminous blue glass triangle above a mountain lake, moonlit pines, crystal peaks and an icy aurora reflected in water");
  }
};

// Only the local result route is usable as a download or media source.
function safeResult(result) {
  return ["image","video"].includes(result?.kind) && /^\/api\/results\/[a-f0-9]{32}\/\d+$/.test(result?.url || "");
}

// Keep only the adjacent result IDs in this tab. Never guess a relationship from
// job order, since one session may contain unrelated jobs or several branches.
const refinements = new Map();
function resetComparison() {
  byId("compare").setAttribute("aria-pressed", "false");
  byId("comparison").hidden = true;
  byId("before").removeAttribute("src");
}
function positionComparison() {
  const split = byId("compare-position").valueAsNumber;
  byId("comparison").style.setProperty("--split", split + "%");
  byId("compare-position").setAttribute("aria-valuetext", split + "% before, " + (100 - split) + "% after");
  byId("before-label").hidden = split < 20;
  byId("after-label").hidden = split > 80;
}
byId("compare-position").oninput = positionComparison;
byId("compare").onclick = () => {
  if (!byId("comparison").hidden) { resetComparison(); return; }
  const prior = refinements.get(selectedId);
  if (prior?.kind !== "image" || !safeResult(prior)) return;
  const image = byId("before");
  image.onerror = () => {
    if (image.getAttribute("src") !== prior.url) return;
    resetComparison();
    notice("preview-error", "The previous image is unavailable. Your new version is unchanged.");
  };
  image.src = prior.url;
  byId("compare").setAttribute("aria-pressed","true");
  byId("compare-position").value = "50";
  positionComparison();
  byId("comparison").hidden = false;
  byId("compare-position").focus({preventScroll:true});
};

async function localPicture(result, controller) {
  if (!safeResult(result) || result.kind !== "image") throw new Error("Missing picture");
  const limit = 128 * 1024 * 1024;
  const timeout = setTimeout(() => controller.abort(), 30000);
  try {
    const response = await fetch(result.url, {credentials:"omit", cache:"no-store", redirect:"error", signal:controller.signal});
    if (!response.ok || response.headers.get("Content-Type") !== "image/png" ||
        Number(response.headers.get("Content-Length")) > limit) throw new Error("Invalid picture");
    const blob = await response.blob();
    if (!blob.size || blob.size > limit) throw new Error("Invalid picture");
    return new File([blob], "Trinity-original.png", {type:"image/png"});
  } finally {
    clearTimeout(timeout);
  }
}
function switchMode(target) {
  if (expanded()) expandPreview(false);
  if (mode() === target) return;
  editor.elements.mode.value = target;
  changeMode();
}
function reopenPrompt(job) {
  if (submitting) return;
  switchMode(job.mode);
  fillPrompt(job.prompt);
}
async function reusePicture(job, result, target) {
  if (submitting) return;
  const startingMode = mode(), startingFile = selectedFile, draft = byId("prompt").value;
  const action = byId(target === "image-to-video" ? "animate-image" : "edit-image");
  action.disabled = true;
  try {
    const file = await localPicture(result, new AbortController());
    // A slow result request must never replace a newer source or a prompt being edited.
    if (selectedId !== job.id || mode() !== startingMode || startingFile !== selectedFile ||
        byId("prompt").value !== draft || submitting) return;
    switchMode(target);
    chooseSource(file);
    if (target === "image-to-image" && !byId("prompt").value.trim()) fillPrompt(job.prompt);
    else focusPrompt();
  } catch {
    if (selectedId === job.id) notice("preview-error", "Could not reopen this picture. Check that the original is still available.");
  } finally {
    action.disabled = false;
  }
}
// Refinement has its own form. It leaves the editor, web-search setting and original job untouched.
function refinementSizes(width, height) {
  const longest = Math.max(width, height);
  const edge = Math.min(1536, longest);
  const sizes = new Set();
  for (const length of [edge, 512, 768, 1024, 1280, 1536]) {
    const fit = n => Math.max(64, Math.round(n * length / longest / 8) * 8);
    sizes.add(fit(width) + "x" + fit(height));
  }
  return [...sizes];
}
function showRefinementLevel() {
  const level = byId("refine-level").valueAsNumber;
  byId("refine-level").style.setProperty("--position", ((level - 1) / 84 * 100) + "%");
  byId("refine-value").textContent = level + "%";
  byId("refine-level").setAttribute("aria-valuetext", level + "%");
  byId("refine-hint").textContent = level <= 30 ? "Preserve the composition and adjust fine details." :
    level <= 55 ? "Allow more changes to textures, colors and shapes." :
    "Redraw more of the picture. The subject and layout may change.";
}
byId("refine-level").oninput = showRefinementLevel;

function openRefinement(job, result) {
  if (submitting || job?.status !== "completed" || result?.kind !== "image" || !safeResult(result)) return;
  const dialog = byId("refinement"), form = byId("refine-form");
  if (dialog.open) return;
  const engine = byId("refine-renderer"), prompt = byId("refine-prompt"), image = byId("refine-preview");
  const size = byId("refine-dimensions"), submit = byId("refine-submit"), cancel = byId("refine-cancel");
  const checkpoint = byId("refine-checkpoint"), seed = byId("refine-seed");
  const controller = new AbortController();
  let epoch = 0, busy = false, closed = false, source, objectURL, workflow, engineError = "", sourceError = "";
  engine.value = job.renderer === "comfy" ? "comfy" : "local";
  prompt.value = job.prompt || "";
  seed.value = "";
  byId("refine-steps").value = "20";
  markStepPreset(byId("refine-presets"));
  size.replaceChildren();
  byId("refine-level").value = "25";
  showRefinementLevel();
  byId("refine-size").textContent = "Loading picture…";

  function ready() {
    const reason = sourceError || engineError || (!source ? "Loading the original picture…" :
      !workflow ? "Checking the renderer…" : !workflow.ready && !checkpoint.value ? "Choose an installed checkpoint." : "");
    notice("refine-info", reason);
    submit.disabled = busy || Boolean(reason);
  }
  async function checkRenderer() {
    const stamp = ++epoch;
    workflow = undefined;
    engineError = "";
    checkpoint.replaceChildren(new Option("Workflow default", ""));
    byId("refine-checkpoint-block").hidden = true;
    ready();
    try {
      const info = await request(engine.value === "local" ? "/api/local" : "/api/health");
      if (epoch !== stamp || !dialog.open) return;
      workflow = info.workflows.find(item => item.mode === "image-to-image");
      const files = engine.value === "comfy" ? info.engine.checkpoints || [] : [];
      if (files.length) {
        checkpoint.append(...files.map(name => new Option(name, name)));
        if (comfy() && files.includes(byId("checkpoint").value)) checkpoint.value = byId("checkpoint").value;
        byId("refine-checkpoint-block").hidden = false;
      }
      if (!info.engine.online || !workflow?.configured || workflow.blocked || (!workflow.ready && !files.length))
        engineError = workflow?.detail || info.engine.detail || "Choose an available image renderer.";
    } catch (error) {
      if (epoch !== stamp || !dialog.open) return;
      engineError = error.message;
    }
    ready();
  }
  async function loadOriginal() {
    try {
      const blob = await localPicture(result, controller);
      if (closed || !dialog.open) return;
      image.src = objectURL = URL.createObjectURL(blob);
      await image.decode();
      if (closed || !dialog.open) return;
      const w = image.naturalWidth, h = image.naturalHeight;
      if (!w || !h || w * h > 25000000) throw new Error();
      byId("refine-size").textContent = "Original · " + w + " × " + h + " px";
      size.replaceChildren(...refinementSizes(w, h).map(pair => new Option(pair.replace("x", " × "), pair)));
      source = blob;
    } catch {
      if (closed || !dialog.open) return;
      byId("refine-size").textContent = "Picture unavailable";
      sourceError = "Could not load the original. Check that the result still exists and try again.";
    } finally {
      if (!closed && dialog.open) ready();
    }
  }

  engine.onchange = checkRenderer;
  checkpoint.onchange = ready;
  cancel.onclick = () => dialog.close();
  dialog.oncancel = event => { if (busy) event.preventDefault(); };
  dialog.onclose = () => {
    closed = true;
    ++epoch;
    controller.abort();
    image.removeAttribute("src");
    if (objectURL) URL.revokeObjectURL(objectURL);
    source = undefined;
    prompt.value = "";
    form.onsubmit = engine.onchange = checkpoint.onchange = null;
  };
  form.onsubmit = async event => {
    event.preventDefault();
    if (submitting || !source || submit.disabled) return;
    if (!prompt.value.trim()) { notice("refine-info", "Describe the picture you want."); prompt.focus(); return; }
    const [width, height] = size.value.split("x").map(Number);
    const params = {mode: "image-to-image", renderer: engine.value, width, height,
      prompt: prompt.value.trim(), strength: byId("refine-level").valueAsNumber / 100};
    if (seed.value) params.seed = seed.valueAsNumber;
    if (byId("refine-steps").value) params.steps = byId("refine-steps").valueAsNumber;
    if (engine.value === "comfy" && checkpoint.value) params.checkpoint = checkpoint.value;
    busy = submitting = submit.disabled = cancel.disabled = byId("refine-fields").inert = true;
    notice("refine-info", "Preparing a new version…");
    try {
      if (!/^[a-f0-9]{32}$/.test(job.id)) throw new Error("Choose a completed result.");
      params.input_id = (await request("/api/jobs/" + job.id + "/source", {}, 120000)).id;
      await queueJob(params, result);
      dialog.close();
    } catch (error) {
      notice("refine-info", error.message);
    } finally {
      busy = submitting = submit.disabled = cancel.disabled = byId("refine-fields").inert = false;
      updateAvailability();
    }
  };
  form.onkeydown = event => {
    if ((event.ctrlKey || event.metaKey) && event.key === "Enter" && !event.isComposing) {
      event.preventDefault();
      if (!submit.disabled) form.requestSubmit();
    }
  };
  dialog.showModal();
  checkRenderer();
  loadOriginal();
  prompt.focus();
}

function updateSeedVisibility() {
  const selected = jobs.find(job => job.id === selectedId);
  byId("reuse-seed").hidden = selected?.mode === "video-to-video" || sourceIsVideo() || !Number.isInteger(selected?.seed);
}
function jobButton(job) {
  const button = document.createElement("button");
  button.type = "button";
  button.dataset.id = job.id;
  button.setAttribute("aria-pressed", job.id === selectedId);
  button.title = job.mode + " · " + new Date(job.created_at).toLocaleString();
  const first = job.results[0];
  let thumb;
  if (first?.kind === "image" && safeResult(first)) {
    thumb = document.createElement("img");
    thumb.loading = "lazy";
    thumb.alt = "";
    thumb.src = first.url;
  } else {
    thumb = document.createElement("span");
    const icon = document.createElementNS("http://www.w3.org/2000/svg", "svg");
    const ref = document.createElementNS(icon.namespaceURI, "use");
    ref.setAttribute("href", job.mode.endsWith("-to-video") ? "#film" : "#photo");
    icon.setAttribute("class", "icon");
    icon.append(ref);
    thumb.append(icon);
  }
  thumb.className = "thumb";
  const name = document.createElement("span");
  name.className = "job-title";
  name.textContent = job.prompt;
  const meta = document.createElement("small");
  const shortStatus = {failed:"Failed", cancelled:"Cancelled", running:"Rendering", checking:"Checking"};
  meta.textContent = (shortStatus[job.status] || messages[job.status]) + " · " + new Date(job.created_at).toLocaleTimeString([], {hour: "2-digit",minute:"2-digit",hourCycle:"h23"});
  meta.className = job.status;
  name.append(meta);
  button.append(thumb, name);
  button.onclick = () => selectJob(job.id);
  return button;
}

function updateClock() {
  const clock = byId("job-clock");
  if (clock.hidden || document.hidden) return;
  const start = Date.parse(jobs.find(item => item.id === selectedId)?.created_at);
  if (!Number.isFinite(start)) { clock.hidden = true; return; }
  const seconds = Math.max(0, Math.floor((Date.now() - start) / 1000));
  clock.textContent = String(Math.floor(seconds / 60)).padStart(2,"0") + ":" + String(seconds % 60).padStart(2,"0") + " elapsed";
}
setInterval(updateClock, 1000);
function selectJob(id, index = 0) {
  const job = jobs.find(item => item.id === id);
  selectedId = job?.id;
  resultIndex = index;
  for (const button of byId("jobs").children) button.setAttribute("aria-pressed", button.dataset.id === selectedId);
  const result = job?.results[index];
  const show = job?.status === "completed" && safeResult(result);
  const pending = Boolean(job && inProgress(job));
  resetComparison();
  byId("compare").hidden = !show || result.kind !== "image" || !refinements.has(id);
  byId("preview").dataset.state = !job ? "empty" : show ? "completed" : pending ? "working" : "stopped";
  byId("job-clock").hidden = !pending;
  updateClock();
  byId("output").replaceChildren();
  byId("result-tools").hidden = !show;
  document.querySelector(".result-caption").hidden = !show;
  byId("preview-note").hidden = show;
  byId("standby").hidden = Boolean(show || !job);
  byId("cancel").hidden = byId("progress").hidden = !pending;
  byId("cancel").disabled = job?.detail === "Stopping…";
  byId("edit-failed").hidden = byId("outcome").hidden = !job || pending || show;
  byId("edit-failed").onclick = job ? () => reopenPrompt(job) : null;
  byId("status").textContent = !job ? "" : job.status === "completed" && !show ? "Result unavailable" : messages[job.status];
  byId("status-detail").textContent = job?.detail || "";
  notice("status-live", job ? byId("status").textContent : "");
  const project = byId("save-project");
  project.hidden = !show || result.kind !== "image" || !/^[a-f0-9]{32}$/.test(job.id);
  const refine = byId("refine-image");
  refine.hidden = byId("image-actions").hidden = !show || result.kind !== "image";
  refine.onclick = refine.hidden ? null : () => openRefinement(job, result);
  byId("edit-image").onclick = refine.hidden ? null : () => reusePicture(job, result, "image-to-image");
  byId("animate-image").onclick = refine.hidden ? null : () => reusePicture(job, result, "image-to-video");
  if (project.hidden) project.removeAttribute("href");
  else {
    project.href = "/api/projects/" + job.id + ".mnem";
    project.download = "Trinity-" + job.id + ".mnem";
  }
  notice("preview-error");
  if (!show) return;
  const media = document.createElement(result.kind === "image" ? "img" : "video");
  if (result.kind === "image") {
    media.alt = job.prompt;
    media.onload = () => {
      if (media.isConnected) byId("result-meta").textContent = rendererName(job.renderer) + " · " + media.naturalWidth + " × " + media.naturalHeight;
    };
  }
  else {
    media.controls = true;
    media.playsInline = true;
    media.preload = "metadata";
  }
  media.onerror = () => {
    if (media.isConnected) notice("preview-error", "This result can't be previewed. Try saving it to open locally.");
  };
  media.src = result.url;
  byId("output").append(media);
  const multiple = job.results.length > 1;
  for (const id of ["previous", "page", "next"]) byId(id).hidden = !multiple;
  byId("previous").disabled = index === 0;
  byId("next").disabled = index === job.results.length - 1;
  byId("page").textContent = (index + 1) + " / " + job.results.length;
  byId("save").href = result.url;
  byId("save").download = result.filename;
  const v = job.video;
  const info = v ? [
    v.style, v.width && v.height ? v.width + " × " + v.height : "",
    v.seconds ? Number(v.seconds).toFixed(1) + " s" : "", v.fps ? Number(v.fps).toFixed(1) + " fps" : "",
    typeof v.audio === "string" ? v.audio : ""
  ].filter(Boolean).join(" · ") : "";
  byId("result-meta").textContent = info || rendererName(job.renderer);
  byId("result-meta").title = info || job.detail;
  byId("result-description").textContent = job.prompt;
  byId("result-description").title = "Reopen prompt · " + job.prompt;
  byId("result-description").onclick = () => reopenPrompt(job);
  updateSeedVisibility();
  byId("reuse-seed").textContent = "Seed " + job.seed;
  byId("reuse-seed").onclick = () => {
    if (expanded()) expandPreview(false);
    byId("advanced").open = true;
    byId("seed").value = job.seed;
    byId("seed").focus();
  };
}
byId("previous").onclick = () => selectJob(selectedId, resultIndex - 1);
byId("next").onclick = () => selectJob(selectedId, resultIndex + 1);

const historyRail = byId("jobs");
function moveHistory(direction) {
  historyRail.scrollBy({left:direction * Math.max(180, historyRail.clientWidth * .8), behavior:reducedMotion.matches ? "instant" : "smooth"});
}
function updateHistoryNav() {
  const end = historyRail.scrollWidth - historyRail.clientWidth;
  byId("history-nav").hidden = end <= 1;
  byId("older").disabled = historyRail.scrollLeft < 1;
  byId("newer").disabled = historyRail.scrollLeft >= end - 1;
}
byId("older").onclick = () => moveHistory(-1);
byId("newer").onclick = () => moveHistory(1);
historyRail.onscroll = updateHistoryNav;
new ResizeObserver(updateHistoryNav).observe(historyRail);
historyRail.onkeydown = event => {
  const keys = ["ArrowLeft","ArrowRight","Home","End"];
  if (!keys.includes(event.key) || event.altKey || event.ctrlKey || event.metaKey) return;
  const index = Array.from(historyRail.children).indexOf(event.target.closest("button"));
  if (index < 0) return;
  event.preventDefault();
  const next = [Math.max(0,index-1),Math.min(jobs.length-1,index+1),0,jobs.length-1][keys.indexOf(event.key)];
  const item = historyRail.children[next];
  item.focus({preventScroll:true});
  scroll(item);
  item.click();
};

// Don't reload the current video or move the user's selection on every poll.
function updateJobs(list, preferred = selectedId) {
  const last = jobs.find(item => item.id === selectedId);
  const current = list.find(item => item.id === preferred) || list[0];
  const changed = list.length !== jobs.length ||
    list.some((item, i) => item.id !== jobs[i].id || item.status !== jobs[i].status);
  jobs = list;
  for (const id of refinements.keys()) if (!jobs.some(item => item.id === id)) refinements.delete(id);
  const active = list.filter(inProgress).length;
  byId("count").textContent = list.length ? (active ? active + " active · " : "") + list.length + " in session" : "Choose one to fill your prompt";
  byId("recent-label").textContent = list.length ? "Recent jobs" : "Prompt ideas";
  byId("ideas").hidden = Boolean(list.length);
  byId("jobs").hidden = !list.length;
  notice("empty");
  if (changed) {
    const scroll = byId("jobs").scrollLeft;
    const focused = document.activeElement?.dataset.id;
    byId("jobs").replaceChildren(...list.map(jobButton));
    byId("jobs").scrollLeft = preferred !== selectedId ? 0 : scroll;
    if (focused) Array.from(byId("jobs").children).find(el => el.dataset.id === focused)?.focus({preventScroll: true});
    updateHistoryNav();
  }
  if (last?.id !== current?.id || last?.status !== current?.status || last?.detail !== current?.detail) {
    selectJob(current?.id);
  }
}

let changes = 0;
let timer;
async function poll() {
  clearTimeout(timer);
  const before = changes;
  try {
    const result = await request("/api/jobs");
    if (before === changes) {
      updateJobs(result.jobs);
    }
  } catch (error) {
    notice("empty", jobs.length ? "Job updates paused. Retrying the local connection…" : "Waiting for the local server…");
  }
  if (before === changes) timer = setTimeout(poll, jobs.some(inProgress) ? 1200 : 5500);
}

byId("cancel").onclick = async () => {
  const id = selectedId;
  if (!id) return;
  byId("cancel").disabled = true;
  try {
    const job = await request("/api/jobs/" + encodeURIComponent(id) + "/cancel", {});
    changes++;
    updateJobs(jobs.map(item => item.id === id ? job : item));
    poll();
  } catch (error) {
    if (id === selectedId) {
      byId("cancel").disabled = false;
      notice("preview-error", error.message);
    }
  }
};

async function queueJob(params, previous) {
  const job = await request("/api/jobs", params);
  if (previous?.kind === "image" && safeResult(previous)) {
    refinements.set(job.id, {kind:"image", url:previous.url});
  }
  changes++;
  updateJobs([job, ...jobs.filter(item => item.id !== job.id)], job.id);
  if (compact.matches && !expanded()) byId("preview").scrollIntoView({block: "start"});
  poll();
}

editor.onsubmit = async event => {
  event.preventDefault();
  if (submitting || byId("generate").disabled) return;
  if (needsFile() && !selectedFile) {
    notice("error", sourceIsVideo() ? "Choose a source video first." : "Choose a source image first.");
    byId("source").focus();
    return;
  }
  const params = {mode: mode(), renderer: renderer(), prompt: byId("prompt").value.trim()};
  let audio;
  if (neural() && !sourceIsVideo()) params.negative_prompt = byId("negative_prompt").value.trim();
  if (!neural() && !sourceIsVideo()) {
    params.filter = byId("filter").value;
    params.amount = byId("filter-amount").valueAsNumber;
    params.curve = byId("curve").value;
    for (const key of ["black", "white", "gamma"]) params[key] = byId(key).valueAsNumber;
    if (params.black >= params.white) {
      notice("error", "Set the black point lower than the white point.");
      byId("advanced").open = true;
      byId("black").focus();
      return;
    }
  }
  if (isVideo()) {
    if (sourceIsVideo()) {
      const duration = byId("file-preview").querySelector("video")?.duration;
      if (duration > 600 && Number.isFinite(duration)) {
        notice("error", "Choose a video of 10 minutes or less.");
        return;
      }
      params.strength = byId("amount").valueAsNumber;
      if (restyling()) params.ai_restyle = true;
    } else {
      params.segments = byId("segments").valueAsNumber;
      if (params.segments > 1 && byId("frames").valueAsNumber < 2) {
        notice("error", "Set at least two frames per segment to join multiple segments.");
        byId("advanced").open = true;
        return;
      }
      if ((1 + params.segments * (byId("frames").valueAsNumber - 1)) / byId("fps").valueAsNumber > 600) {
        notice("error", "Reduce the segment count or frames for a clip of 10 minutes or less.");
        return;
      }
    }
    params.stabilize = byId("stabilize").checked;
    if (byId("sound").value === "custom") {
      audio = byId("audio").files[0];
      if (!audio || !audio.size || audio.size > 128 * 1024 * 1024) {
        notice("error", "Choose a nonempty audio file up to 128 MiB.");
        return;
      }
      // Normalize platform-specific WAV and M4A MIME labels.
      const mime = {m4a: "audio/mp4", mp3: "audio/mpeg", wav: "audio/wav"}[audio.name.split(".").pop().toLowerCase()];
      if (!mime) {
        notice("error", "Choose an MP3, M4A or WAV soundtrack.");
        return;
      }
      audio = new File([audio], "soundtrack", {type: mime});
    } else params.sound = byId("sound").value;
  }
  for (const field of numericFields) if (!byId(field).disabled) params[field] = byId(field).valueAsNumber;
  if (!sourceIsVideo() && byId("seed").value) params.seed = byId("seed").valueAsNumber;
  if (comfy() && !isVideo() && byId("checkpoint").value) params.checkpoint = byId("checkpoint").value;
  const pixels = params.width * params.height;
  if (animation() && (isWan() ? pixels > 921600 || pixels * params.frames > 32000000 : pixels > 2073600)) {
    notice("error", isWan() ? "Reduce the size or frame count. Wan supports 921,600 pixels per frame and 32 million pixels per segment." :
      "Use up to 2,073,600 pixels per frame. Try 1920 × 1080 or 1080 × 1920.");
    byId("advanced").open = true;
    return;
  }
  submitting = true;
  editor.inert = byId("workflows").inert = true;
  notice("error");
  updateAvailability();
  try {
    let source = needsFile() ? selectedFile : null;
    const terms = pendingTerms();
    if (terms && terms !== reviewedTerms) {
      byId("action").textContent = "Reviewing references…";
      const decision = await reviewReferences(terms);
      if (!decision) return;
      reviewedTerms = terms;
      if (decision.file) {
        source = decision.file;
        params.mode = "image-to-image";
        params.strength = 0.55;
      }
    }
    if (audio) {
      byId("action").textContent = "Checking audio…";
      params.audio_id = (await request("/api/uploads", audio, 120000)).id;
    }
    if (source) {
      byId("action").textContent = "Checking file…";
      params.input_id = (await request("/api/uploads", source, 300000)).id;
    }
    byId("action").textContent = "Queuing…";
    await queueJob(params);
  } catch (error) {
    notice("error", error.message);
  } finally {
    editor.inert = byId("workflows").inert = false;
    submitting = false;
    updateAvailability();
  }
};
document.addEventListener("keydown", event => {
  if ((event.ctrlKey || event.metaKey) && event.key === "Enter" && !event.isComposing &&
      !event.defaultPrevented && !document.querySelector("dialog[open]") && !expanded() && !submitting) {
    event.preventDefault();
    if (!byId("generate").disabled) editor.requestSubmit();
  }
});

// On tall displays the common advanced fields fit without hiding the prompt.
if (matchMedia("(min-width: 1600px) and (min-height: 1230px)").matches) {
  byId("advanced").dataset.initial = "true";
  byId("advanced").open = true;
}
changeMode();
refreshHealth();
setInterval(refreshHealth, 12000);
poll();

// Draw the glyphs once. Animation only moves the cached strips, capped at 12 fps.
function codeRain() {
  const reduced = matchMedia("(prefers-reduced-motion: reduce)");
  const motion = byId("motion");
  const glyphs = "ﾊﾐﾋｰｳｼﾅﾓﾆｻﾜﾂｵﾘｱﾎﾃﾏｹﾒｴｶｷﾑﾕﾗｾﾈｽﾀﾇﾍﾚﾁﾄﾔﾉﾌｲ0123456789<>+-";
  const scale = Math.min(devicePixelRatio || 1, innerWidth * innerHeight > 3000000 ? 1 : 1.5);
  const streams = Array.from({length: 25}, () => {
    const strip = document.createElement("canvas");
    const count = 12 + Math.floor(Math.random() * 20);
    strip.width = Math.round(22 * scale);
    strip.height = Math.round((count * 17 + 6) * scale);
    const ctx = strip.getContext("2d");
    ctx.scale(scale, scale);
    ctx.font = '14px Consolas, "Yu Gothic", "Hiragino Sans", monospace';
    ctx.textAlign = "center";
    for (let n = 1; n <= count; n++) {
      ctx.globalAlpha = Math.pow(n / count, 1.25);
      ctx.fillStyle = n === count ? "#c5f6ff" : n > count - 4 ? "#43baff" : "#1483ff";
      if (n >= count - 2) {
        ctx.shadowColor = "#0095ff";
        ctx.shadowBlur = 7;
      }
      ctx.fillText(glyphs[Math.floor(Math.random() * glyphs.length)], 11, n * 17 - 1);
    }
    return strip;
  });
  const background = byId("matrix");
  const layers = [background, byId("fall")].map(canvas => ({
    canvas, ctx: canvas.getContext("2d"), columns: []
  }));
  function resize() {
    for (const layer of layers) {
      const {canvas} = layer;
      const w = canvas.clientWidth;
      const h = canvas.clientHeight;
      canvas.width = Math.round(w * scale);
      canvas.height = Math.round(h * scale);
      layer.ctx.scale(scale, scale);
      layer.columns = [];
      const spacing = canvas === background ? 22 : 15;
      for (let x = 0; x < w; x += spacing) {
        const strip = streams[Math.floor(Math.random() * streams.length)];
        const height = strip.height / scale;
        const cycle = h + height + 60;
        const opacity = (.4 + Math.random() * .6) * Math.min(1, .09 + 3.6 * Math.abs(x / w - .5));
        layer.columns.push({strip, x, height, cycle, offset: Math.random() * cycle, speed: 22 + Math.random() * 58, opacity});
      }
    }
    draw();
  }
  let elapsed = 0;
  function draw() {
    for (const {canvas, ctx, columns} of layers) {
      if (canvas !== background && byId("preview").dataset.state === "completed") continue;
      ctx.clearRect(0, 0, canvas.width, canvas.height);
      for (const col of columns) {
        ctx.globalAlpha = col.opacity;
        const y = (col.offset + elapsed * col.speed) % col.cycle - col.height;
        ctx.drawImage(col.strip, col.x, Math.floor(y), 22, col.height);
      }
    }
  }
  let running = !reduced.matches;
  try { if (localStorage.getItem("trinity.rain") === "off") running = false; } catch {}
  let interval;
  function schedule() {
    clearInterval(interval);
    if (running && !document.hidden) {
      interval = setInterval(() => {
        elapsed += 1 / 12;
        draw();
      }, 1000 / 12);
    }
    motion.title = running ? "Pause code rain" : "Resume code rain";
    motion.setAttribute("aria-label", motion.title);
    motion.querySelector("use").setAttribute("href", running ? "#pause" : "#play");
    for (const layer of layers) layer.canvas.hidden = !running;
  }
  motion.onclick = () => {
    running = !running;
    try { localStorage.setItem("trinity.rain", running ? "on" : "off"); } catch {}
    schedule();
  };
  document.addEventListener("visibilitychange", schedule);
  reduced.addEventListener("change", () => { running = !reduced.matches; schedule(); });
  const observer = new ResizeObserver(resize);
  for (const {canvas} of layers) observer.observe(canvas);
  resize();
  schedule();
}

codeRain();

