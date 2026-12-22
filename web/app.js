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
const privateInput = () => needsFile() && Boolean(selectedFile?.privateJob);
const privateRouteBlocked = () => privateInput() && (!sourceIsVideo() || restyling()) &&
  (comfy() || (local() && health?.engine.route!=="local"));
let submitting = false;
let jobs = [];
let resultIndex = 0;
let activeProfile = null, profileMissing = false;
const hasSubject = () => activeProfile?.training === "subject";
const directSubject = () => hasSubject() && activeProfile.settings.renderer === "java";
const compatibleSubject = s => s.mode === "text-to-image" &&
  ((s.renderer === "java" && s.route === "java") || (s.renderer === "local" && s.route === "local"));
function profileIssue() {
  if (!activeProfile) return "";
  const s = activeProfile.settings;
  if (profileMissing) return "This profile was removed. Choose another or detach it.";
  if (s.mode !== mode() || s.renderer !== renderer() || Boolean(s.ai_restyle) !== restyling())
    return "The workflow changed. Choose the profile again or detach it.";
  if (hasSubject() && (!compatibleSubject(s) || (local() && health?.engine.route !== "local")))
    return "Subject guides require Local only in Computers. Choose it and refresh the renderer.";
  if (comfy() && !isVideo() && byId("checkpoint").value !== s.model)
    return "This profile’s checkpoint is unavailable. Check ComfyUI or detach the profile.";
  return "";
}

function notice(id, message = "") {
  if (byId(id).textContent === message && byId(id).hidden === !message) return;
  byId(id).textContent = message;
  byId(id).hidden = !message;
}

async function request(path, body, timeout = 20000, controller = new AbortController(), example = false) {
  const options = {cache: "no-store", credentials: "omit", redirect: "error"};
  if (body !== undefined) {
    const raw = body instanceof File;
    options.method = "POST";
    options.body = raw ? body : JSON.stringify(body);
    options.headers = {"Content-Type": raw ? body.type : "application/json", "X-Trinity": "1"};
    if (example) options.headers["X-Trinity-Example"] = "1";
  }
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
  updateSceneNotice();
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
  const unavailableProfile = profileIssue();
  const blockedSource = privateRouteBlocked();
  byId("renderer").querySelector('[value="comfy"]').disabled = privateInput() && (!sourceIsVideo() || restyling());
  notice("private-note", !privateInput() ? "" : sourceIsVideo() && !restyling() ?
    "Private result · Full-length grading stays on this PC. AI restyling requires Local AI and Local only in Computers." :
    "Private result · Choose Java or Local AI with Computers set to Local only. ComfyUI and helpers are unavailable.");
  if (blockedSource) message = "Use a local renderer for this private result.";
  byId("guide-open").disabled = submitting || !hasSubject() || Boolean(unavailableProfile);
  updateFraming();
  if (guideDialog.open && unavailableProfile) discardGuide();
  byId("colors-open").disabled = submitting || !hasColors() || Boolean(unavailableProfile);
  if (colorsDialog.open && unavailableProfile) discardColors();
  if (unavailableProfile && (profileMissing || online)) message = unavailableProfile;
  notice("availability", message);
  byId("fallback").hidden = !health || health.failed || !neural() || !message || restyling();
  const chooseModel = comfy() && online && entry?.configured && !entry.blocked && entry.ready === false &&
    !isVideo() && !byId("checkpoint").value && health.engine.checkpoints?.length;
  byId("choose-model").hidden = !chooseModel;
  const guidance = sourceIsVideo() ? "Grade the complete movie on this computer." :
    !needsFile() && local() ? "Start with 512 × 512 for a quick first render." : entry?.detail;
  notice("workflow-detail", entry?.ready && !restyling() && !hasSubject() ? guidance : "");
  const customCheckpoint = comfy() && !isVideo() && byId("checkpoint").value;
  byId("generate").disabled = submitting || blockedSource || unavailableProfile || !online || !entry?.configured || entry.blocked ||
    interrupted || (!entry.ready && !customCheckpoint);
  if (!submitting) {
    byId("action").textContent = directSubject() ? "Generate variation" : restyling() ? "Restyle shot" : sourceIsVideo() ? "Process full video" :
      (health?.demo ? "Run demo" : "Generate") + (isVideo() ? " video" : " image");
  }
  byId("preview-note").textContent = sourceIsVideo() && !restyling() ? "Local grading" : rendererName(renderer());
  byId("generate").setAttribute("aria-busy", String(submitting));
  discloseSearch();
  updateMovie();
}

let checking;
async function refreshHealth(keepDraft=false) {
  if (checking?.renderer === renderer() && checking.profile === activeProfile) return;
  const probe = checking = {renderer: renderer(),profile:activeProfile};
  byId("refresh").disabled = true;
  const first = keepDraft!==true && !health?.workflows.length;
  let response;
  try {
    response = await request(local() ? activeProfile ? "/api/profiles/"+activeProfile.id+"/health" : "/api/local" :
      comfy() ? "/api/health" : "/api/java");
  } catch (error) {
    response = {...health, failed: true, workflows: health?.workflows || [], engine: {online: false, detail: error.message}};
  }
  // A slow ComfyUI response must never overwrite a newer renderer selection.
  if (checking !== probe || probe.profile !== activeProfile || probe.renderer !== renderer()) return;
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
  if (first && workflow() && !activeProfile) resetSettings(true);
  if (activeProfile && local()) byId("connection-label").textContent = engine.online ? "Profile ready" : "Profile unavailable";
  if (activeProfile && comfy() && !isVideo()) {
    byId("checkpoint").value = activeProfile.settings.model;
    byId("checkpoint").disabled = true;
  }
  updateAvailability();
  byId("refresh").disabled = false;
  checking = null;
  if (profilesDialog.open && !profileBusy) profileControls();
}

byId("renderer").onchange = () => {
  detachProfile(false);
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
    if (byId("health").open) {
      byId("health").open = false;
      byId("health").querySelector("summary").focus();
    } else if (actualSize() && !event.target.matches("input,textarea,select")) {
      toggleSize();
    } else if (!pairPan.hidden && (byId("compare-tools").contains(event.target) || !event.target.matches("input,textarea,select"))) {
      setPairView(0);
    } else if (!byId("comparison").hidden && (event.target === byId("compare-position") ||
               event.target === comparisonSource || !event.target.matches("input,textarea,select"))) {
      resetComparison();
      byId("compare").focus({preventScroll:true});
    } else if (expanded()) {
      expandPreview(false);
    }
    return;
  }
  if (submitting) return;
  if (event.altKey && !event.ctrlKey && !event.metaKey && !event.shiftKey) {
    if (event.key === "Enter") {
      event.preventDefault();
      expandPreview(!expanded());
    } else if (event.key === "0" && !byId("comparison").hidden) {
      event.preventDefault();
      if (!event.repeat) setPairView(pairPan.hidden ? 1 : 0);
    } else if (event.key === "0" && !sizeButton.hidden) {
      event.preventDefault();
      if (!event.repeat) toggleSize();
    } else if (event.code === "KeyC" && !byId("compare").hidden) {
      event.preventDefault();
      if (!event.repeat) byId("compare").click();
    } else if (event.code === "KeyJ" && jobs.length) {
      event.preventDefault();
      if (expanded()) expandPreview(false);
      historyFilter.focus();
      historyFilter.select();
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
// Store only explicit edits. A late renderer check can supply its defaults without erasing them.
const numericDrafts = new Map();
const settingsKey = () => mode() + ":" + renderer();
function rememberNumber(key) {
  if (!numericFields.includes(key) || byId(key).disabled) return;
  const draft = numericDrafts.get(settingsKey()) || {};
  if (key === "width" || key === "height") {
    draft.width = byId("width").value;
    draft.height = byId("height").value;
    notice("size-notice");
  } else draft[key] = byId(key).value;
  numericDrafts.set(settingsKey(),draft);
}
function fitFrames() {
  notice("size-notice");
  const draft = numericDrafts.get(settingsKey());
  if (!isWan() || !draft?.width || !draft.height || !byId("frames").validity.valid) return;
  const pixels = Number(draft.width) * Number(draft.height);
  if (pixels > 921600 || pixels * byId("frames").valueAsNumber > 32000000) {
    byId("width").value = "512";
    byId("height").value = "320";
    notice("size-notice", "Wan’s frame limit requires a smaller canvas. Using 512 × 320 until your size fits again.");
  } else {
    byId("width").value = draft.width;
    byId("height").value = draft.height;
  }
}
// Framing is a property of the learned guide, independent of saved render sizes.
function framingChoice() {
  if (!hasSubject() || profileIssue()) return;
  const {guide_width:x,guide_height:y}=activeProfile;
  if (![x,y].every(Number.isInteger) || Math.max(x,y)!==120 || Math.min(x,y)<30) return;
  const w=byId("width").valueAsNumber, h=byId("height").valueAsNumber;
  if (![w,h].every(n=>Number.isInteger(n) && n>=64 && n<=1536 && n%8===0)) return;
  const ratio=x/y, output=w/h;
  const crop=Math.round(100*(1-Math.min(ratio/output,output/ratio)));
  if (crop<5) return;
  const longest=Math.max(w,h);
  const short=Math.max(64,Math.round(longest*Math.min(x,y)/120/8)*8);
  const [width,height]=x>=y ? [longest,short] : [short,longest];
  return {crop,width,height,matched:width===w && height===h};
}
function updateFraming() {
  const choice=framingChoice(), button=byId("match-framing");
  byId("framing").hidden=!choice;
  button.disabled=submitting || !choice || choice.matched;
  button.hidden=!choice || choice.matched;
  const note=choice ? "This size crops about "+choice.crop+"% of the subject guide. "+
    (choice.matched ? "Use a larger size for a closer match." : "Closest fit · "+choice.width+" × "+choice.height+" px.") : "";
  if (byId("framing-note").textContent!==note) byId("framing-note").textContent=note;
}
byId("match-framing").onclick=()=>{
  const choice=framingChoice();
  if (!choice || submitting || choice.matched) return;
  byId("width").value=choice.width;
  byId("height").value=choice.height;
  rememberNumber("width");
  updateSize();
  byId("edit-size").focus({preventScroll:true});
  notice("status-live","Output set to "+choice.width+" × "+choice.height+" pixels. Your saved profile is unchanged.");
};
function updateSize() {
  const width = byId("width").valueAsNumber;
  const height = byId("height").valueAsNumber;
  byId("swap-size").disabled = width === height || !byId("width").validity.valid || !byId("height").validity.valid;
  for (const button of ratioButtons) {
    const [x, y] = button.dataset.ratio.split(":").map(Number);
    button.setAttribute("aria-pressed", width * y === height * x);
  }
  byId("size").textContent = width && height ? width + " × " + height + " px" : "Set a size";
  if (animation()) byId("size").textContent += " · " + byId("frames").value + " frames";
  updateFraming();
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
    rememberNumber("width");
    fitFrames();
    updateSize();
  };
}
byId("swap-size").onclick = () => {
  const w = byId("width"), h = byId("height");
  [w.value,h.value] = [h.value,w.value];
  rememberNumber("width");
  updateSize();
};
for (const key of [...numericFields,"segments"]) byId(key).addEventListener("input", () => {
  rememberNumber(key);
  if (key === "frames") fitFrames();
  updateSize();
});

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
byId("audio").onchange = () => { byId("remove-audio").hidden = !byId("audio").files.length; };
byId("remove-audio").onclick = () => {
  byId("audio").value = "";
  byId("audio").onchange();
  byId("audio").focus();
};
let gradeStrength;
function changeRestyle() {
  detachProfile();
  const active = restyling();
  const prompt = byId("prompt");
  drafts.set(active ? "video-to-video" : "ai-restyle", draftText(prompt.value));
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
      if (field.id === "steps") rememberNumber("steps");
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
    field.value = numericDrafts.get(settingsKey())?.[key] ?? defaults[key] ?? field.defaultValue;
  }
  byId("checkpoint-block").hidden = byId("checkpoint").disabled = !comfy() || isVideo();
  byId("negative-block").hidden = byId("negative_prompt").disabled = sourceIsVideo() || (!neural() && !javaScene());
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
    byId("audio").onchange();
    for (const field of byId("adjustments").querySelectorAll("input")) field.value = field.defaultValue;
    for (const select of byId("adjustments").querySelectorAll("select")) select.selectedIndex = 0;
  }
  byId("canvas-size").hidden = byId("advanced").hidden = sourceIsVideo();
  updatePromptFields();
  byId("checkpoint").value = "";
  if (!keepMovie) byId("seed").value = "";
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
  fitFrames();
  updateSize();
  updateAvailability();
}

byId("defaults").onclick = () => {
  detachProfile();
  numericDrafts.delete(settingsKey());
  resetSettings();
};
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
function javaScene() {
  return renderer()==="java" && mode()==="text-to-image" && !hasSubject();
}
// Match StudioArt.has locally, including whole words, multi-word terms and exclusions.
function sceneName(prompt,negative,terms) {
  if (!["space","whale","city","ocean","forest","mountain"].every(key=>
    Array.isArray(terms?.[key]) && terms[key].every(term=>typeof term==="string" && term.length))) return null;
  const normalize=text=>" "+text.toLowerCase().replace(/[^\p{L}\p{N}]+/gu," ").trim()+" ";
  const words=normalize(prompt), excluded=normalize(negative);
  const has=key=>terms[key].some(term=>{
    const needle=" "+term+" ";
    return words.includes(needle) && !excluded.includes(needle) &&
      !words.includes(" no"+needle) && !words.includes(" without"+needle);
  });
  if (has("space")) return has("whale") ? "Whale in space" : "Outer space";
  if (has("city")) return "City skyline";
  if (has("whale")) return "Whale at sea";
  if (has("ocean")) return "Coastal scene";
  if (has("forest")) return "Forest";
  if (has("mountain")) return "Mountain lake";
  return "";
}
function updateSceneNotice() {
  const panel=byId("scene-notice"), label=byId("scene-label");
  panel.hidden=!javaScene();
  const field=byId("prompt"), help=panel.hidden ? "char-count" : "char-count scene-notice";
  if (field.getAttribute("aria-describedby")!==help) field.setAttribute("aria-describedby",help);
  if (panel.hidden) return;
  const prompt=field.value.trim();
  const match=prompt ? sceneName(prompt,byId("negative_prompt").value,health?.engine?.scene_terms) : null;
  const text=match===null ? "Try a mountain lake, forest, city or whale in space." :
    match ? "Java preset · "+match : "No scene matched. Try a forest, city or mountain lake.";
  panel.classList.toggle("unmatched",match==="");
  if (label.textContent!==text) label.textContent=text;
}
byId("negative_prompt").addEventListener("input",updateSceneNotice);
function updatePrompt() {
  updateSceneNotice();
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
  return !hasSubject() && neural() && !needsFile() && byId("web-enabled").checked ? publicTerms(byId("prompt").value) : "";
}
function discloseSearch() {
  const opted = byId("web-enabled").checked;
  const terms = pendingTerms();
  byId("web-enabled").disabled = hasSubject();
  byId("web-options").hidden = hasSubject() || !neural() || needsFile();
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
  if (hasSubject()) return Promise.resolve(null);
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
  const linked = Boolean(file?.privateJob);
  if (linked && (!safeResult(file) || file.url!=="/api/results/"+file.privateJob+"/0" ||
      file.kind!==(sourceIsVideo() ? "video" : "image"))) {
    notice("error","Choose a saved result that is still available.");
    return;
  }
  if (file && !byId("source").accept.split(",").includes(file.type)) {
    notice("error", sourceIsVideo() ? "Choose an MP4 or WebM video." : "Choose a PNG, JPEG or WebP image.");
    return;
  }
  if (file && !linked && (!file.size || file.size > (sourceIsVideo() ? 1024 : 128) * 1024 * 1024)) {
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
    preview.src = linked ? file.url : (fileURL = URL.createObjectURL(file));
    preview.draggable = false;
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
    byId("file-types").textContent = linked ? "Private result · Click to replace" : (file.size / (1024 * 1024)).toFixed(2) + " MiB · Click to replace";
  }
  updateAvailability();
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
const workflowDrafts = new Map();
// Session-only. File references never enter persistent browser storage or request bodies on a switch.
function draftText(text) {
  return typeof text === "string" && text.length <= 2000 &&
    !/(?:\bbearer\s+\S{8,}|(?:password|api[_ -]?key|token|secret)\s*[:=])/i.test(text) ? text : "";
}
function saveWorkflow(key) {
  const draft = {seed:byId("seed").value, negative:draftText(byId("negative_prompt").value), file:selectedFile};
  if (key.endsWith("-to-video")) {
    draft.sound = byId("sound").value;
    draft.audio = byId("audio").files[0];
    draft.stabilize = byId("stabilize").checked;
    draft.segments = byId("segments").value;
  }
  workflowDrafts.set(key, draft);
}
function restoreWorkflow() {
  const draft = workflowDrafts.get(mode());
  // The active editor owns these references until the next switch. Removing a file releases it.
  workflowDrafts.delete(mode());
  byId("seed").value = draft?.seed ?? "";
  byId("negative_prompt").value = draft?.negative ?? "";
  chooseSource(draft?.file);
  if (isVideo() && draft) {
    byId("sound").value = draft.sound;
    byId("stabilize").checked = draft.stabilize;
    if (animation()) byId("segments").value = draft.segments;
    if (draft.audio) {
      try {
        const transfer = new DataTransfer();
        transfer.items.add(draft.audio);
        byId("audio").files = transfer.files;
      } catch { notice("error","Choose the soundtrack again in this browser."); }
      byId("audio").onchange();
    }
    updateMovie();
  }
}
function changeMode() {
  detachProfile();
  if (previousMode) saveWorkflow(previousMode);
  byId("upload-block").hidden = !needsFile();
  byId("input-label").textContent = sourceIsVideo() ? "Source video" : "Source image";
  byId("source").accept = sourceIsVideo() ? "video/mp4,video/webm" : "image/png,image/jpeg,image/webp";
  const prompt = byId("prompt");
  if (previousMode === "video-to-video" && byId("restyle").checked) previousMode = "ai-restyle";
  byId("restyle").checked = false;
  if (previousMode) drafts.set(previousMode, draftText(prompt.value));
  const exampleUsed = previousMode && prompt.value === example(previousMode);
  prompt.value = drafts.get(mode()) ?? (exampleUsed || sourceIsVideo() ? example(mode()) : "");
  previousMode = mode();
  updateSeedVisibility();
  updatePrompt();
  resetSettings();
  restoreWorkflow();
  updateIdeas();
  byId("controls").scrollTop = 0;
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
// Remember only visible refinement controls for this tab's recent AI images.
const tuningByJob = new Map();
// Inspect the same decoded still without a second canvas, download or resample.
const viewport = byId("output");
const sizeButton = byId("actual-size");
const actualSize = () => viewport.classList.contains("actual");
let pan = null;
function finishPan() {
  if (pan && viewport.hasPointerCapture(pan.id)) viewport.releasePointerCapture(pan.id);
  pan = null;
  viewport.classList.remove("dragging");
}
function fitStill() {
  finishPan();
  viewport.classList.remove("actual");
  viewport.removeAttribute("tabindex");
  viewport.removeAttribute("role");
  viewport.removeAttribute("aria-label");
  viewport.scrollTo(0,0);
  sizeButton.classList.remove("fit");
  sizeButton.textContent = "100%";
  sizeButton.title = "View actual size (Alt+0)";
  sizeButton.setAttribute("aria-label", "View at 100% actual size");
}
function toggleSize(focusX = 0.5, focusY = 0.5) {
  if (sizeButton.hidden) return;
  if (actualSize()) {
    fitStill();
    sizeButton.focus({preventScroll:true});
    notice("status-live", "Image fits the preview.");
    return;
  }
  viewport.classList.add("actual");
  viewport.tabIndex = 0;
  viewport.setAttribute("role", "region");
  viewport.setAttribute("aria-label", "Actual size. Drag or use arrow keys to pan. Escape fits the image.");
  sizeButton.classList.add("fit");
  sizeButton.textContent = "Fit";
  sizeButton.title = "Fit image to preview (Esc)";
  sizeButton.setAttribute("aria-label", "Fit image to preview");
  viewport.scrollTo(viewport.scrollWidth * focusX - viewport.clientWidth/2,
    viewport.scrollHeight * focusY - viewport.clientHeight/2);
  viewport.focus({preventScroll:true});
  viewport.scrollIntoView({block:"nearest"});
}
sizeButton.onclick = () => toggleSize();
// Resolve the clicked point against the picture itself, excluding letterboxing.
viewport.ondblclick = event => {
  if (sizeButton.hidden) return;
  if (actualSize()) { toggleSize(); return; }
  const image = viewport.querySelector("img");
  const rect = image.getBoundingClientRect();
  const scale = Math.min(rect.width/image.naturalWidth, rect.height/image.naturalHeight);
  const x = 0.5 + (event.clientX - rect.left - rect.width/2) / (scale * image.naturalWidth);
  const y = 0.5 + (event.clientY - rect.top - rect.height/2) / (scale * image.naturalHeight);
  if (x >= 0 && x <= 1 && y >= 0 && y <= 1) toggleSize(x, y);
};
viewport.onkeydown = event => {
  if (!actualSize() || event.altKey || event.ctrlKey || event.metaKey) return;
  const steps = {ArrowLeft:[-1,0], ArrowRight:[1,0], ArrowUp:[0,-1], ArrowDown:[0,1]};
  if (!Object.hasOwn(steps,event.key)) return;
  event.preventDefault();
  const step = event.shiftKey ? 160 : 48;
  const [dx,dy] = steps[event.key];
  viewport.scrollBy(dx*step,dy*step);
};
// Touch devices use native scrolling, including inertia and pinch zoom.
viewport.onpointerdown = event => {
  if (!actualSize() || event.target.tagName !== "IMG" || event.pointerType === "touch" || event.button !== 0) return;
  viewport.setPointerCapture(event.pointerId);
  pan = {id:event.pointerId, x:event.clientX + viewport.scrollLeft, y:event.clientY + viewport.scrollTop};
  viewport.classList.add("dragging");
};
viewport.onpointermove = event => {
  if (pan?.id === event.pointerId) viewport.scrollTo(pan.x - event.clientX, pan.y - event.clientY);
};
viewport.onpointerup = viewport.onpointercancel = viewport.onlostpointercapture = finishPan;
const comparisonSource = byId("compare-source");
// Reuse both decoded images. Each half clips its own natural-size result.
// Keep the same relative subject centered through zoom and resize. Each image
// stops at its own edges, so different dimensions never reveal empty margins.
const pairPan = byId("pair-pan"), pairZoom = byId("pair-zoom");
let pairX = 0.5, pairY = 0.5, pairDrag = null;
function pairCenter(point, size, available) {
  const margin = size > available ? available/(2*size) : 0.5;
  return Math.max(margin, Math.min(1-margin,point));
}
function drawPair() {
  if (pairPan.hidden) return;
  const scale = Number(pairZoom.value);
  for (const image of [byId("before"), viewport.querySelector("img")]) {
    if (!image?.naturalWidth) continue;
    const frame = image.parentElement;
    // Discard any scroll left by the single-image actual-size viewer.
    if (frame.scrollLeft || frame.scrollTop) frame.scrollTo(0,0);
    const width = image.naturalWidth * scale, height = image.naturalHeight * scale;
    const x = frame.clientWidth/2 - width*pairCenter(pairX,width,frame.clientWidth);
    const y = frame.clientHeight/2 - height*pairCenter(pairY,height,frame.clientHeight);
    image.style.setProperty("--pair-x", Math.round(x) + "px");
    image.style.setProperty("--pair-y", Math.round(y) + "px");
  }
}
function movePair(x,y) {
  pairX = Math.min(1, Math.max(0,x));
  pairY = Math.min(1, Math.max(0,y));
  drawPair();
}
function releasePair() {
  if (pairDrag && pairPan.hasPointerCapture(pairDrag.id)) pairPan.releasePointerCapture(pairDrag.id);
  pairDrag = null;
}
function setPairView(scale, focus = true) {
  releasePair();
  const stage = byId("stage");
  const split = byId("compare-position");
  pairZoom.value = String(scale);
  stage.classList.toggle("paired", !!scale);
  stage.style.setProperty("--pair-scale", String(scale));
  pairPan.hidden = !scale;
  split.hidden = !!scale;
  if (scale) {
    byId("before-label").hidden = byId("after-label").hidden = false;
    drawPair();
    notice("status-live", "Paired details at " + scale*100 + "%. Drag or use arrow keys to move both images.");
  } else {
    pairX = pairY = 0.5;
    positionComparison();
  }
  if (focus) (scale ? pairPan : split).focus({preventScroll:true});
}
function pairOrigin(left) {
  const before = byId("before"), after = viewport.querySelector("img");
  const scale = Number(pairZoom.value);
  const primary = left ? before : after, other = left ? after : before;
  function extent(dimension, available) {
    const size = primary[dimension]*scale;
    return size > available ? size : Math.max(1,other[dimension]*scale);
  }
  const width = extent("naturalWidth",viewport.clientWidth);
  const height = extent("naturalHeight",viewport.clientHeight);
  return {width,height, pairX,pairY, startX:pairCenter(pairX,width,viewport.clientWidth), startY:pairCenter(pairY,height,viewport.clientHeight)};
}
function panPair(origin, dx, dy) {
  movePair(dx ? pairCenter(origin.startX + dx/origin.width,origin.width,viewport.clientWidth) : origin.pairX,
    dy ? pairCenter(origin.startY + dy/origin.height,origin.height,viewport.clientHeight) : origin.pairY);
}
pairZoom.onchange = () => setPairView(Number(pairZoom.value));
new ResizeObserver(drawPair).observe(byId("stage"));
pairPan.onpointerdown = event => {
  if (pairDrag || event.button !== 0) return;
  pairPan.setPointerCapture(event.pointerId);
  pairPan.focus({preventScroll:true});
  pairDrag = {id:event.pointerId, x:event.clientX, y:event.clientY, ...pairOrigin(event.offsetX < pairPan.clientWidth/2)};
};
pairPan.onpointermove = event => {
  if (event.pointerId !== pairDrag?.id) return;
  panPair(pairDrag, pairDrag.x - event.clientX, pairDrag.y - event.clientY);
};
pairPan.onpointerup = pairPan.onpointercancel = pairPan.onlostpointercapture = releasePair;
pairPan.ondblclick = () => movePair(0.5,0.5);
pairPan.onkeydown = event => {
  if (event.ctrlKey || event.metaKey || event.altKey) return;
  const origin = pairOrigin(false);
  const step = event.shiftKey ? 160 : 40;
  switch (event.key) {
    case "ArrowLeft": panPair(origin,-step,0); break;
    case "ArrowRight": panPair(origin,step,0); break;
    case "ArrowUp": panPair(origin,0,-step); break;
    case "ArrowDown": panPair(origin,0,step); break;
    case "Home": movePair(0.5,0.5); break;
    case "=": case "+": setPairView(Math.min(4,Number(pairZoom.value)*2)); break;
    case "-": setPairView(Math.max(1,Number(pairZoom.value)/2)); break;
    default: return;
  }
  event.preventDefault();
};
function resetComparison() {
  if (!pairPan.hidden) setPairView(0,false);
  byId("compare").setAttribute("aria-pressed", "false");
  byId("comparison").hidden = byId("compare-tools").hidden = true;
  byId("before").removeAttribute("src");
  sizeButton.hidden = !viewport.querySelector("img")?.naturalWidth;
}
function closeUnavailableComparison() {
  // A background poll or failed image request must not interrupt typing.
  const restoreFocus = byId("comparison").contains(document.activeElement) || byId("compare-tools").contains(document.activeElement);
  resetComparison();
  byId("compare").hidden = !comparisonSource.options.length;
  if (restoreFocus) (byId("compare").hidden ? sizeButton : byId("compare")).focus({preventScroll:true});
}
// Comparison is a viewing choice only. Keep the actual refinement parent intact.
function updateComparisonSources() {
  const current = viewport.querySelector("img:not([data-unavailable])")?.getAttribute("src");
  const parent = refinements.get(selectedId)?.url;
  const active = !byId("comparison").hidden;
  const previous = comparisonSource.value;
  const choices = new Map();
  if (current) {
    for (const job of jobs) {
      if (job.status !== "completed") continue;
      job.results.forEach((item,index) => {
        if (!safeResult(item) || item.kind !== "image" || item.url === current || choices.has(item.url)) return;
        const prefix = item.url === parent ? "Previous version · " : (choices.size + 1) + ". ";
        const suffix = job.results.length > 1 ? " · Image " + (index+1) : "";
        const prompt = (job.prompt || "Subject variation").replace(/\s+/g," ").slice(0,80);
        const seed = job.seed == null ? "" : " · Seed " + job.seed;
        choices.set(item.url, new Option(prefix + prompt + suffix + seed + " · " + rendererName(job.renderer), item.url));
      });
    }
  }
  byId("compare").hidden = !choices.size;
  comparisonSource.replaceChildren(...choices.values());
  if (active && choices.has(previous)) {
    comparisonSource.value = previous;
  } else {
    if (active) {
      closeUnavailableComparison();
      notice("status-live", "Comparison closed. The left image is no longer in recent jobs.");
    }
    if (choices.has(parent)) comparisonSource.value = parent;
  }
}
function positionComparison() {
  const split = byId("compare-position").valueAsNumber;
  byId("comparison").style.setProperty("--split", split + "%");
  byId("compare-position").setAttribute("aria-valuetext", split + "% left, " + (100 - split) + "% right");
  byId("before-label").hidden = split < 20;
  byId("after-label").hidden = split > 80;
}
byId("compare-position").oninput = positionComparison;
function showComparisonSource() {
  const url = comparisonSource.value;
  if (!safeResult({kind:"image",url})) { resetComparison(); return; }
  const parent = refinements.get(selectedId)?.url === url;
  byId("before-label").textContent = parent ? "Before" : "Other";
  byId("after-label").textContent = parent ? "After" : "Current";
  const image = byId("before");
  image.alt = comparisonSource.selectedOptions[0].text;
  image.onload = drawPair;
  notice("status-live", "Comparing " + image.alt + " on the left with the current image on the right.");
  notice("preview-error");
  image.onerror = () => {
    if (image.getAttribute("src") !== url) return;
    // An unavailable default must not prevent choosing another finished image.
    comparisonSource.selectedOptions[0]?.remove();
    closeUnavailableComparison();
    notice("preview-error", "The left image is unavailable. Your current image is unchanged.");
  };
  image.src = url;
}
comparisonSource.onchange = showComparisonSource;
byId("compare").onclick = () => {
  if (!byId("comparison").hidden) {
    resetComparison();
    byId("compare").focus({preventScroll:true});
    return;
  }
  if (!comparisonSource.value) return;
  fitStill();
  sizeButton.hidden = true;
  byId("compare").setAttribute("aria-pressed","true");
  byId("compare-position").value = "50";
  positionComparison();
  byId("comparison").hidden = byId("compare-tools").hidden = false;
  showComparisonSource();
  byId("compare-position").focus({preventScroll:true});
  byId("compare-tools").scrollIntoView({block:"nearest"});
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
  const video = job.mode === "video-to-video";
  const ai = video && job.renderer !== "grade";
  const destination = ai ? "ai-restyle" : job.mode;
  const current = destination === (restyling() ? "ai-restyle" : mode()) ? byId("prompt").value : drafts.get(destination);
  if (ai && (!neural() || !health?.engine.online || !health.workflows.find(row=>row.mode===job.mode)?.ai_restyle)) {
    notice("preview-error", "Choose an available AI video renderer before reopening this restyle prompt.");
    return;
  }
  if (current?.trim() && current !== job.prompt && !confirm("Replace the prompt in this workflow? Your other settings stay the same.")) return;
  switchMode(job.mode);
  if (video && restyling() !== ai) {
    byId("restyle").checked = ai;
    changeRestyle();
  }
  fillPrompt(job.prompt);
}
// Keep private files as job references in workflow drafts. Never fall back to uploading a copy.
async function resultInput(id,privateSource) {
  if (!/^[a-f0-9]{32}$/.test(id)) throw new Error("Choose a completed result.");
  const data = await request("/api/jobs/"+id+"/source",{},120000);
  if (privateSource && data?.private_source!==true) throw new Error("Could not confirm the privacy of this source. Choose another result.");
  if (!/^[a-f0-9]{32}$/.test(data?.id)) throw new Error("This result is unavailable. Choose another source.");
  return data.id;
}
async function reusePicture(job, result, target) {
  if (submitting) return;
  const startingMode = mode(), startingFile = selectedFile, draft = byId("prompt").value;
  const existing = target === startingMode ? selectedFile : workflowDrafts.get(target)?.file;
  if (existing && !confirm("Replace the source already selected for " +
      (target === "image-to-video" ? "animation" : "editing") + "? Your file stays unchanged.")) return;
  const video = target==="video-to-video";
  const action = byId(video ? "edit-video" : target === "image-to-video" ? "animate-image" : "edit-image");
  action.disabled = true;
  try {
    const linked = job.private_source===true;
    if (linked && (!safeResult(result) || result.url!=="/api/results/"+job.id+"/0")) throw new Error();
    const file = linked ? {privateJob:job.id,url:result.url,kind:result.kind,
      type:video ? "video/mp4" : "image/png",name:result.filename || (video ? "Private video" : "Private picture")} :
      await localPicture(result, new AbortController());
    // A slow result request must never replace a newer source or a prompt being edited.
    if (selectedId !== job.id || mode() !== startingMode || startingFile !== selectedFile ||
        byId("prompt").value !== draft || submitting) return;
    switchMode(target);
    chooseSource(file);
    if (target === "image-to-image" && job.prompt && !byId("prompt").value.trim()) fillPrompt(job.prompt);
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

function refinementPrompt(original, subject) {
  const base = original.trim(), focus = subject.trim();
  if (!focus || base === focus || base.startsWith(focus + ",")) return base;
  return base ? focus + ", " + base : focus;
}

function openRefinement(job, result) {
  if (submitting || job?.status !== "completed" || result?.kind !== "image" || !safeResult(result)) return;
  const dialog = byId("refinement"), form = byId("refine-form");
  if (dialog.open) return;
  const engine = byId("refine-renderer"), prompt = byId("refine-prompt"), image = byId("refine-preview");
  const size = byId("refine-dimensions"), submit = byId("refine-submit"), cancel = byId("refine-cancel");
  const checkpoint = byId("refine-checkpoint"), seed = byId("refine-seed");
  const tuning = tuningByJob.get(job.id);
  const negative = byId("refine-negative"), cfg = byId("refine-cfg"), useSeed = byId("refine-use-seed");
  const guide = byId("refine-guided"), subject = byId("refine-subject"), level = byId("refine-level");
  const prior = byId("subject-prior"), redraw = byId("subject-redraw");
  const help = byId("subject-help");
  const defaultHelp = help.textContent;
  let originalLevel = "25", guidedLevel = "65";
  guide.checked = false;
  subject.value = "";
  subject.disabled = byId("subject-options").hidden = byId("subject-strength").hidden = true;
  negative.value = tuning?.negative || "";
  cfg.value = tuning?.cfg ?? 7;
  useSeed.hidden = !Number.isInteger(job.seed) || job.seed < 0 || job.seed > 2147483647;
  useSeed.onclick = () => { seed.value = job.seed; seed.focus(); };
  const controller = new AbortController();
  let epoch = 0, busy = false, closed = false, source, objectURL, workflow, engineError = "", sourceError = "";
  const privateResult=job.private_source===true;
  const savedModel=byId("refine-profile"), savedBlock=byId("refine-profile-block");
  const modelCheck=byId("refine-check-model"), modelDetail=byId("refine-model-detail");
  let manualCheckpoint;
  let savedRows=[];
  const matchesEngine=row=>profileIdOK(row.id) && row.settings?.renderer===engine.value &&
    ["text-to-image","image-to-image"].includes(row.settings.mode) && typeof row.settings.model==="string" &&
    row.settings.model.length>0 && (engine.value==="local" ? ["local","auto","remote"].includes(row.settings.route) :
      engine.value==="comfy" && row.settings.route==="comfy") &&
    (!privateResult || (row.settings.renderer==="local" && row.settings.route==="local"));
  function listModels() {
    const rows=savedRows.filter(matchesEngine);
    savedModel.replaceChildren(new Option("Use renderer default",""), ...rows.map(row=>
      new Option(row.name+" · "+modelRoute(row),row.id)));
    savedBlock.hidden=!rows.length;
    modelCheck.hidden=true;
    notice("refine-model-detail");
  }
  function modelRoute(row) {
    return ({local:"This PC",auto:"Balanced",remote:"Helpers only",comfy:"ComfyUI"})[row.settings.route];
  }
  function describeModel(row,error) {
    modelDetail.classList.toggle("problem",!!error);
    notice("refine-model-detail",error || (row ? modelRoute(row)+" · "+row.settings.model : ""));
  }
  async function loadModels() {
    try {
      const info=await request("/api/profiles");
      if (closed || !dialog.open || !Array.isArray(info.profiles)) return;
      savedRows=info.profiles;
      listModels();
    } catch { /* Profiles are optional. Default refinement remains available. */ }
  }
  function checkModel(row,info) {
    if (!row || !matchesEngine(row)) throw new Error("Choose an available saved model.");
    if (engine.value==="local" && row.settings.route!==info.engine.route)
      throw new Error("Set the sharing mode to "+modelRoute(row)+" in Computers or choose another model.");
    if (engine.value==="comfy" && !info.engine.checkpoints?.includes(row.settings.model))
      throw new Error("This saved checkpoint is unavailable. Choose another model.");
    const work=info.workflows?.find(entry=>entry.mode==="image-to-image");
    if (!info.engine.online || !work?.configured || work.blocked || (engine.value==="local" && !work.ready))
      throw new Error("The saved model is unavailable for image editing. Check the renderer and try again.");
  }
  const refineHealth=id=>request(engine.value==="comfy" ? "/api/health" :
    id ? "/api/profiles/"+id+"/health" : "/api/local");
  engine.querySelector('[value="comfy"]').disabled=privateResult;
  byId("private-refine").hidden=!privateResult;
  engine.value = !privateResult && job.renderer === "comfy" ? "comfy" : "local";
  prompt.value = job.prompt || "";
  seed.value = "";
  byId("refine-steps").value = "20";
  markStepPreset(byId("refine-presets"));
  size.replaceChildren();
  level.value = originalLevel;
  showRefinementLevel();
  byId("refine-size").textContent = "Loading picture…";

  function combinedPrompt() {
    return refinementPrompt(prompt.value, guide.checked ? subject.value : "");
  }
  function promptIssue(text) {
    if (text.length > 2000) return "Shorten the full prompt to 2,000 characters or fewer.";
    return text && !draftText(text) ? "Remove credentials from the prompt and subject." : "";
  }
  function ready() {
    const text = combinedPrompt(), problem = promptIssue(text);
    byId("subject-count").textContent = text.length + " / 2,000";
    byId("subject-preview").textContent = guide.checked && !problem ? text : "";
    notice("subject-warning", guide.checked ? problem : "");
    const reason = sourceError || engineError || (!source ? "Loading the original picture…" :
      !workflow ? "Checking the renderer…" : !workflow.ready && !checkpoint.value &&
        !(engine.value==="comfy" && savedModel.value) ? "Choose an installed checkpoint." : "");
    notice("refine-info", reason || problem);
    submit.disabled = busy || Boolean(reason || problem);
  }
  // Keep independent slider values while switching the guide on and off.
  // The original prompt stays editable. Only the displayed full prompt is sent.
  function applyLevel(value) {
    level.value = value;
    showRefinementLevel();
  }
  guide.onchange = () => {
    subject.disabled = byId("subject-options").hidden = byId("subject-strength").hidden = !guide.checked;
    help.textContent = guide.checked ? "Include size and position, or leave blank to use just the refinement prompt." : defaultHelp;
    if (guide.checked) {
      originalLevel = level.value;
      prior.textContent = "Restore " + originalLevel + "%";
      prior.hidden = originalLevel === "65";
      applyLevel(guidedLevel);
      subject.focus();
    } else {
      guidedLevel = level.value;
      applyLevel(originalLevel);
    }
    ready();
  };
  prior.onclick = () => applyLevel(originalLevel);
  redraw.onclick = () => applyLevel("65");
  prompt.oninput = subject.oninput = ready;
  async function checkRenderer() {
    if (privateResult) engine.value="local";
    const modelId=savedModel.value;
    const row=savedRows.find(item=>item.id===modelId);
    modelCheck.hidden=!modelId;
    modelCheck.disabled=true;
    describeModel(row);
    const stamp = ++epoch;
    workflow = undefined;
    engineError = "";
    checkpoint.replaceChildren(new Option("Workflow default", ""));
    byId("refine-checkpoint-block").hidden = true;
    ready();
    try {
      const info = await refineHealth(modelId);
      if (epoch !== stamp || !dialog.open) return;
      workflow = info.workflows.find(item => item.mode === "image-to-image");
      const files = engine.value === "comfy" ? info.engine.checkpoints || [] : [];
      if (modelId) checkModel(row,info);
      if (files.length && !modelId) {
        checkpoint.append(...files.map(name => new Option(name, name)));
        if (manualCheckpoint!==undefined && files.includes(manualCheckpoint)) checkpoint.value=manualCheckpoint;
        else if (manualCheckpoint===undefined && comfy() && files.includes(byId("checkpoint").value)) checkpoint.value = byId("checkpoint").value;
        byId("refine-checkpoint-block").hidden = false;
      }
      if (!info.engine.online || !workflow?.configured || workflow.blocked || (!workflow.ready && !files.length))
        engineError = workflow?.detail || info.engine.detail || "Choose an available image renderer.";
      if (privateResult && info.engine.route!=="local") engineError="Choose Local only in Computers before refining this private image.";
    } catch (error) {
      if (epoch !== stamp || !dialog.open) return;
      engineError = error.message;
    }
    modelCheck.disabled=false;
    if (modelId) describeModel(row,engineError);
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

  engine.onchange = ()=>{listModels();checkRenderer();};
  savedModel.onchange = checkRenderer;
  modelCheck.onclick=checkRenderer;
  checkpoint.onchange = ()=>{manualCheckpoint=checkpoint.value;ready();};
  cancel.onclick = () => dialog.close();
  dialog.oncancel = event => { if (busy) event.preventDefault(); };
  dialog.onclose = () => {
    closed = true;
    ++epoch;
    controller.abort();
    image.removeAttribute("src");
    if (objectURL) URL.revokeObjectURL(objectURL);
    source = undefined;
    prompt.value = ""; negative.value = ""; useSeed.onclick = null;
    help.textContent = defaultHelp;
    subject.value = byId("subject-preview").textContent = "";
    subject.oninput = prompt.oninput = guide.onchange = prior.onclick = redraw.onclick = null;
    form.onsubmit = form.onkeydown = engine.onchange = checkpoint.onchange = savedModel.onchange = modelCheck.onclick = null;
    savedModel.replaceChildren();
    savedBlock.hidden=true;
  };
  form.onsubmit = async event => {
    event.preventDefault();
    if (submitting || !source || submit.disabled || (privateResult && engine.value!=="local")) return;
    if (!prompt.value.trim()) { notice("refine-info", "Describe the picture you want."); prompt.focus(); return; }
    const text = combinedPrompt();
    if (promptIssue(text)) { ready(); return; }
    if (negative.value && !draftText(negative.value)) {
      notice("refine-info", "Remove credentials and keep the negative prompt within 2,000 characters.");
      negative.focus(); return;
    }
    const [width, height] = size.value.split("x").map(Number);
    const params = {mode: "image-to-image", renderer: engine.value, width, height,
      prompt: text, strength: level.valueAsNumber / 100};
    if (seed.value) params.seed = seed.valueAsNumber;
    if (negative.value.trim()) params.negative_prompt = negative.value.trim();
    params.cfg = cfg.valueAsNumber;
    if (byId("refine-steps").value) params.steps = byId("refine-steps").valueAsNumber;
    if (savedModel.value) params.model_profile_id=savedModel.value;
    else if (engine.value === "comfy" && checkpoint.value) params.checkpoint = checkpoint.value;
    busy = submitting = submit.disabled = cancel.disabled = byId("refine-fields").inert = true;
    notice("refine-info", "Preparing a new version…");
    try {
      if (params.model_profile_id) {
        const id=params.model_profile_id;
        const prior=savedRows.find(row=>row.id===id);
        const latest=(await request("/api/profiles")).profiles.find(row=>row.id===id);
        if (!prior || !latest || !matchesEngine(latest) || latest.settings.model!==prior.settings.model ||
            latest.settings.route!==prior.settings.route) throw new Error("This saved model changed or was removed. Choose another model.");
        const info=await refineHealth(id);
        checkModel(latest,info);
      }
      params.input_id = await resultInput(job.id,privateResult);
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
    if (event.altKey && !event.ctrlKey && !event.metaKey && !event.isComposing &&
        event.code==="KeyM" && !savedBlock.hidden && !busy) {
      event.preventDefault();savedModel.focus();scroll(savedBlock);
    }
    if ((event.ctrlKey || event.metaKey) && event.key === "Enter" && !event.isComposing) {
      event.preventDefault();
      if (!submit.disabled) form.requestSubmit();
    }
  };
  dialog.showModal();
  listModels();
  loadModels();
  checkRenderer();
  loadOriginal();
  (compact.matches ? guide : prompt).focus({preventScroll:true});
  dialog.scrollTop = 0;
}

function updateSeedVisibility() {
  const selected = jobs.find(job => job.id === selectedId);
  const usable = selected?.mode !== "video-to-video" && !sourceIsVideo() && Number.isInteger(selected?.seed) &&
    selected.seed >= 0 && selected.seed <= 2147483647;
  byId("reuse-seed").hidden = !usable;
  byId("reuse-draft").hidden = directSubject() || !usable || !draftText(selected.prompt).trim();
  byId("edit-failed").disabled = byId("result-description").disabled = directSubject() || !selected?.prompt;
}
function reuseDraft(job, includePrompt) {
  if (submitting || sourceIsVideo() || selectedId !== job.id || byId(includePrompt ? "reuse-draft" : "reuse-seed").hidden) return;
  const seed = byId("seed"), old = byId("prompt").value;
  const replace = (includePrompt && old.trim() && old !== job.prompt) || (seed.value && seed.value !== String(job.seed));
  if (replace && !confirm(includePrompt ? "Replace your current prompt and seed? Your source and other settings stay the same." :
    "Replace your current seed?")) return;
  if (expanded()) expandPreview(false);
  seed.value = job.seed;
  updateGuideSeed();
  if (includePrompt) {
    fillPrompt(job.prompt);
    notice("status-live", "Loaded prompt and seed " + job.seed + ". Review your settings before generating.");
  } else {
    byId("advanced").open = true;
    seed.focus();
  }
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
  name.textContent = job.prompt || "Subject variation";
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
  fitStill();
  viewport.replaceChildren();
  resetComparison();
  byId("compare").hidden = true;
  comparisonSource.replaceChildren();
  byId("preview").dataset.state = !job ? "empty" : show ? "completed" : pending ? "working" : "stopped";
  byId("job-clock").hidden = !pending;
  updateClock();
  byId("result-tools").hidden = !show;
  document.querySelector(".result-caption").hidden = !show;
  byId("preview-note").hidden = show;
  byId("standby").hidden = Boolean(show || !job);
  byId("cancel").hidden = byId("progress").hidden = !pending;
  byId("cancel").disabled = job?.detail === "Stopping…";
  byId("edit-failed").hidden = byId("outcome").hidden = !job || pending || show;
  if (!job?.prompt) byId("edit-failed").hidden=true;
  byId("edit-failed").disabled=directSubject();
  byId("edit-failed").onclick = job ? () => reopenPrompt(job) : null;
  const earlier = !job || pending || show ? null : refinements.get(job.id);
  const parent = earlier && jobs.find(row => row.status === "completed" &&
    row.results?.some(item => item.kind === "image" && item.url === earlier.url));
  byId("return-source").hidden = !parent;
  byId("return-source").onclick = parent ? () => {
    selectJob(parent.id,parent.results.findIndex(item => item.url === earlier.url));
  } : null;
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
  const editVideo=byId("edit-video");
  editVideo.hidden=!show || result.kind!=="video" || job.private_source!==true;
  editVideo.onclick=editVideo.hidden ? null : ()=>reusePicture(job,result,"video-to-video");
  if (project.hidden) project.removeAttribute("href");
  else {
    project.href = "/api/projects/" + job.id + ".mnem";
    project.download = "Trinity-" + job.id + ".mnem";
  }
  notice("preview-error");
  if (!show) return;
  const media = document.createElement(result.kind === "image" ? "img" : "video");
  if (result.kind === "image") {
    media.alt = job.prompt || "Subject variation";
    media.draggable = false;
    media.onload = () => {
      if (!media.isConnected) return;
      drawPair();
      sizeButton.hidden = !byId("comparison").hidden;
      byId("result-meta").textContent = rendererName(job.renderer) + " · " + media.naturalWidth + " × " + media.naturalHeight;
    };
  }
  else {
    media.controls = true;
    media.playsInline = true;
    media.preload = "metadata";
  }
  media.onerror = () => {
    if (!media.isConnected) return;
    media.dataset.unavailable = "true";
    resetComparison();
    byId("compare").hidden = true;
    notice("preview-error", "This result can't be previewed. Try saving it to open locally.");
  };
  media.src = result.url;
  byId("output").append(media);
  updateComparisonSources();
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
  byId("result-description").textContent = job.prompt || "Subject variation";
  byId("result-description").title = job.prompt ? "Reopen prompt · " + job.prompt : "Generated directly from a subject guide";
  byId("result-description").onclick = () => reopenPrompt(job);
  updateSeedVisibility();
  byId("reuse-seed").textContent = "Seed " + job.seed;
  byId("reuse-seed").onclick = () => reuseDraft(job, false);
  byId("reuse-draft").onclick = () => reuseDraft(job, true);
}
byId("previous").onclick = () => selectJob(selectedId, resultIndex - 1);
byId("next").onclick = () => selectJob(selectedId, resultIndex + 1);

const historyRail = byId("jobs");
const historyFilter=byId("history-filter");
const historyButtons=()=>Array.from(historyRail.querySelectorAll("button:not([hidden])"));
function jobMatches(job,terms) {
  if (!terms) return false;
  if (!terms.length) return true;
  const recipe=job.recipe || {}, video=job.video || {};
  const metadata={...recipe,renderer:job.renderer || recipe.renderer,mode:job.mode,
    model:recipe.model || job.model,width:video.width || recipe.width || job.width,
    height:video.height || recipe.height || job.height};
  const label=[job.prompt || "Subject variation",job.seed ?? recipe.seed,job.status,messages[job.status],
    job.status==="running" ? "rendering" : "",job.private_source ? "private" : ""].join(" ");
  const words=profileWords(label)+" "+settingsWords(metadata,job.training,true);
  return terms.every(term=>words.includes(term));
}
// Filter the rail only. The playing video, edited draft and comparison remain independent.
function filterJobs(reset=false) {
  const terms=searchTerms(historyFilter.value);
  const typing=Boolean(historyFilter.value.trim());
  const before=historyRail.scrollLeft;
  let visible=0;
  jobs.forEach((job,index)=>{
    const button=historyRail.children[index];
    button.hidden=!jobMatches(job,terms);
    if (!button.hidden) visible++;
  });
  byId("history-search").hidden=!jobs.length;
  byId("history-clear").hidden=!historyFilter.value;
  byId("history-none").hidden=!jobs.length || visible>0;
  const active=jobs.filter(inProgress).length;
  const count=typing ? visible+" / "+jobs.length+" jobs" :
    (active ? active+" active · " : "")+jobs.length+" in session";
  const text=jobs.length ? count : "Choose one to fill your prompt";
  if (byId("count").textContent!==text) byId("count").textContent=text;
  historyRail.scrollLeft=reset ? 0 : before;
  updateHistoryNav();
}
historyFilter.oninput=()=>filterJobs(true);
byId("history-clear").onclick=()=>{
  historyFilter.value="";
  filterJobs(true);
  historyFilter.focus({preventScroll:true});
};
historyFilter.onkeydown=event=>{
  if (event.isComposing) return;
  if (event.key==="Escape" && historyFilter.value) {
    event.preventDefault();
    byId("history-clear").click();
  } else if (event.key==="Enter" || event.key==="ArrowDown") {
    event.preventDefault();
    historyButtons()[0]?.focus();
  }
};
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
  const visible=historyButtons(), index=visible.indexOf(event.target.closest("button"));
  if (index < 0) return;
  event.preventDefault();
  const last=visible.length-1;
  const next = [Math.max(0,index-1),Math.min(last,index+1),0,last][keys.indexOf(event.key)];
  const item = visible[next];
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
  for (const [id, source] of refinements) {
    if (!jobs.some(row => row.id === id) || !jobs.some(row => row.results?.some(item => item.url === source.url))) refinements.delete(id);
  }
  for (const id of tuningByJob.keys()) if (!jobs.some(item => item.id === id)) tuningByJob.delete(id);
  byId("recent-label").textContent = list.length ? "Recent jobs" : "Prompt ideas";
  byId("ideas").hidden = directSubject() || Boolean(list.length);
  byId("jobs").hidden = !list.length;
  notice("empty");
  if (changed) {
    const scroll = byId("jobs").scrollLeft;
    const focused = document.activeElement?.dataset.id;
    byId("jobs").replaceChildren(...list.map(jobButton));
    filterJobs();
    historyRail.scrollLeft = preferred !== selectedId ? 0 : scroll;
    if (focused && list.length) (historyButtons().find(el=>el.dataset.id===focused) || historyFilter).focus({preventScroll:true});
    if (profilesDialog.open && !isVideo()) {
      recentChoices();
      profileControls();
    }
  } else if (historyFilter.value) filterJobs();
  if (last?.id !== current?.id || last?.status !== current?.status || last?.detail !== current?.detail) {
    selectJob(current?.id);
  } else if (changed) {
    updateComparisonSources();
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

// Profiles store only the visible render controls. Prompt, file and search drafts stay in Studio.
const profilesDialog = byId("profiles"), profileList = byId("profile-list");
const trainingHelp=byId("training-help");
byId("training-open").onclick=()=>{
  trainingHelp.showModal();
  byId("training-content").scrollTop=0;
};
byId("training-back").onclick=()=>trainingHelp.close();
trainingHelp.onclose=()=>{
  if (profilesDialog.open && !trainingHelp.open) byId("training-open").focus({preventScroll:true});
};
const profileName = byId("profile-name"), examples = byId("profile-examples");
const trainSubject = byId("train-subject"), redrawLevel = byId("subject-redraw-level");
const guideDialog = byId("guide-dialog"), guideUse = byId("guide-use"), guideImage = byId("guide-image");
let guideRequest;
function updateGuideSeed() {
  const seed = byId("seed");
  byId("guide-seed").textContent = !seed.validity.valid ? "Check seed" : seed.value ? "Seed "+seed.value : "Random seed";
}
byId("seed").addEventListener("input",updateGuideSeed);
function discardGuide() {
  guideRequest?.controller.abort();
  guideRequest = undefined;
  guideUse.disabled = guideImage.hidden = true;
  guideImage.removeAttribute("src");
  byId("guide-status").textContent = byId("guide-name").textContent = "";
  if (guideDialog.open) guideDialog.close();
}
byId("guide-close").onclick = discardGuide;
guideDialog.oncancel = event => { event.preventDefault(); discardGuide(); };
guideDialog.onclose = () => { if (!guideDialog.open && guideRequest) discardGuide(); };
window.addEventListener("pagehide",discardGuide);
function currentGuide(ticket) {
  if (!ticket || !guideDialog.open || guideRequest !== ticket) return false;
  if (ticket.profile !== activeProfile || profileIssue() || ticket.inputs.some(([field,value])=>field.value!==value)) {
    discardGuide();
    return false;
  }
  return true;
}
// Check the image size before handing the private in-memory response to the decoder.
function previewSize(png) {
  if (typeof png!=="string" || !png.startsWith("iVBORw0KGgoAAAANSUhEUg") || png.length<44 || png.length>1600000) return [0,0];
  const header = new DataView(Uint8Array.from(atob(png.slice(0,32)),c=>c.charCodeAt(0)).buffer);
  return [header.getUint32(16),header.getUint32(20)];
}
function validGuide(data,params) {
  if (data?.width!==params.width || data.height!==params.height || !Number.isInteger(data.seed) ||
      data.seed<0 || data.seed>2147483647 || (params.seed!=null && data.seed!==params.seed)) return false;
  const [w,h]=previewSize(data.png);
  return w>0 && h>0 && Math.max(w,h)<=480 &&
    Math.abs(w*params.height-h*params.width)<=Math.max(params.width,params.height);
}
byId("guide-open").onclick = async () => {
  if (!hasSubject() || submitting || guideDialog.open || profileIssue()) return;
  const inputs=["width","height","seed"].map(id=>[byId(id),byId(id).value]);
  const params={};
  for (const [field,value] of inputs) {
    if (!field.validity.valid) {
      byId("advanced").open = true;
      field.focus();
      field.reportValidity();
      return;
    }
    if (value) params[field.id]=field.valueAsNumber;
  }
  const ticket = guideRequest = {profile:activeProfile, inputs, controller:new AbortController()};
  const status = byId("guide-status"), stage = byId("guide-stage");
  stage.style.aspectRatio = params.width+" / "+params.height;
  byId("guide-name").textContent = activeProfile.name;
  byId("guide-explanation").textContent = directSubject() ?
    "Java uses the guide directly. Keep this seed and size to generate the same composition." :
    "This is the guide before diffusion. Keep this seed and size to start here. Local AI redraws it using your prompt.";
  stage.setAttribute("aria-busy","true");
  stage.hidden = byId("guide-wait").hidden = false;
  status.classList.remove("problem");
  status.textContent = params.width+" × "+params.height+" px";
  guideDialog.showModal();
  guideDialog.scrollTop=0;
  try {
    const data = await request("/api/profiles/"+activeProfile.id+"/preview",params,20000,ticket.controller);
    if (!currentGuide(ticket)) return;
    if (!validGuide(data,params)) throw new Error("Trinity returned an invalid preview. Close and try again.");
    guideImage.src = "data:image/png;base64,"+data.png;
    await guideImage.decode();
    if (!currentGuide(ticket)) return;
    ticket.seed = data.seed;
    status.textContent += " · Seed "+data.seed;
    byId("guide-wait").hidden = true;
    guideImage.hidden = guideUse.disabled = false;
  } catch (error) {
    if (!currentGuide(ticket)) return;
    stage.hidden = true;
    guideImage.removeAttribute("src");
    status.classList.add("problem");
    status.textContent = error instanceof DOMException ? "The guide could not be displayed. Close and try again." : error.message;
  } finally {
    if (guideRequest===ticket) stage.setAttribute("aria-busy","false");
  }
};
guideUse.onclick = () => {
  if (guideUse.disabled || !currentGuide(guideRequest)) return;
  byId("seed").value = guideRequest.seed;
  updateGuideSeed();
  notice("status-live","Using seed "+guideRequest.seed+". Generate when you are ready.");
  discardGuide();
};
// Color previews use only the active profile ID and a temporary mix. Keep the
// Studio controls unchanged until both matching images have been decoded.
const colorsDialog=byId("colors-dialog"), colorMix=byId("color-mix"), colorsLevel=byId("colors-level");
const colorsPair=byId("colors-pair"), colorsState=byId("colors-state"), colorsUse=byId("colors-use");
const colorsRetry=byId("colors-retry"), colorImages=[byId("colors-before"),byId("colors-after")];
const hasColors=()=>activeProfile?.trained && !hasSubject();
let colorSession;
function discardColors() {
  if (colorSession) {
    clearTimeout(colorSession.timer);
    colorSession.controller?.abort();
    colorSession=undefined;
  }
  for (const image of colorImages) {image.hidden=true;image.removeAttribute("src");}
  byId("colors-applied").textContent=byId("colors-name").textContent="";
  colorsUse.disabled=true;
  if (colorsDialog.open) colorsDialog.close();
}
function currentColors(view,controller) {
  if (!view || colorSession!==view || controller!==view.controller || !colorsDialog.open) return false;
  if (!hasColors() || profileIssue() || view.profile!==activeProfile || view.start!==colorMix.value) {
    discardColors();
    return false;
  }
  return true;
}
async function loadColors(view,controller,mix) {
  try {
    const data=await request("/api/profiles/"+view.profile.id+"/preview",{color_mix:mix},20000,controller);
    if (!currentColors(view,controller)) return;
    const pair=[data?.before_png,data?.png];
    if (data?.width!==384 || data.height!==240 || data.color_mix!==mix ||
        pair.some(png=>{const [w,h]=previewSize(png);return w!==384 || h!==240;}))
      throw new Error("The color preview did not match this mix. Try again.");
    for (let i=0;i<2;i++) colorImages[i].src="data:image/png;base64,"+pair[i];
    await Promise.all(colorImages.map(image=>image.decode()));
    if (!currentColors(view,controller)) return;
    for (const image of colorImages) image.hidden=false;
    view.ready=mix;
    byId("colors-applied").textContent="· "+mix+"%";
    colorsState.textContent="Use this mix to change the Studio draft only.";
    colorsUse.disabled=false;
  } catch (error) {
    if (!currentColors(view,controller)) return;
    for (const image of colorImages) {image.hidden=true;image.removeAttribute("src");}
    byId("colors-applied").textContent="";
    colorsState.textContent=error instanceof DOMException ? "The sample could not be displayed." : error.message;
    colorsState.classList.add("problem");
    colorsRetry.hidden=false;
  } finally {
    if (currentColors(view,controller)) colorsPair.setAttribute("aria-busy","false");
  }
}
function requestColors(delay) {
  const view=colorSession;
  if (!view || !currentColors(view,view.controller)) return;
  clearTimeout(view.timer);
  view.controller?.abort();
  const controller=view.controller=new AbortController(), mix=colorsLevel.valueAsNumber;
  view.ready=undefined;
  byId("colors-value").textContent=mix+"%";
  colorsLevel.setAttribute("aria-valuetext",mix+"%");
  colorsPair.setAttribute("aria-busy","true");
  colorsState.classList.remove("problem");
  colorsState.textContent="Preparing the color sample…";
  colorsUse.disabled=colorsRetry.hidden=true;
  view.timer=setTimeout(()=>loadColors(view,controller,mix),delay);
}
byId("colors-open").onclick=()=>{
  if (submitting || colorsDialog.open || !hasColors() || profileIssue()) return;
  colorSession={profile:activeProfile,start:colorMix.value};
  colorsLevel.value=colorMix.value;
  byId("colors-name").textContent=activeProfile.name;
  colorsDialog.showModal();
  colorsDialog.scrollTop=0;
  requestColors(0);
};
colorsLevel.oninput=()=>requestColors(175);
colorsRetry.onclick=()=>{colorsLevel.focus();requestColors(0);};
byId("colors-close").onclick=discardColors;
colorsDialog.oncancel=e=>{e.preventDefault();discardColors();};
colorsDialog.onclose=()=>{if(!colorsDialog.open && colorSession)discardColors();};
window.addEventListener("pagehide",discardColors);
colorsUse.onclick=()=>{
  if (colorsUse.disabled || !colorSession || !currentColors(colorSession,colorSession.controller) ||
      colorSession.ready!==colorsLevel.valueAsNumber) return;
  colorMix.value=colorsLevel.value;
  colorMix.oninput();
  notice("status-live","Studio color mix set to "+colorMix.value+"%.");
  discardColors();
};
let previousLimits;
function subjectControls() {
  updateGuideSeed();
  const direct = directSubject();
  byId("profile-subject").hidden = !hasSubject();
  byId("profile-redraw").hidden = !hasSubject() || direct;
  byId("profile-method").textContent = direct ?
    "Local subject variation. Only size and seed apply. Java skips diffusion and ignores your prompt. Web search is off." :
    "Subject guide · This PC only. Web search and helpers are off. Results may reproduce details from your examples.";
  byId("prompt").required = !direct;
  byId("prompt").disabled = document.querySelector(".prompt-group").hidden = direct;
  byId("negative-block").hidden = byId("negative_prompt").disabled = sourceIsVideo() || (!neural() && !javaScene());
  byId("adjustments").hidden = byId("adjustments").disabled = direct || neural() || sourceIsVideo();
  if (hasSubject()) {
    previousLimits={max:byId("width").max, hint:byId("limits").textContent};
    byId("width").max=byId("height").max="1536";
    byId("limits").textContent="Subject guides use 64–1536 pixels per side in multiples of 8.";
  } else if (previousLimits) {
    byId("width").max=byId("height").max=previousLimits.max;
    byId("limits").textContent=previousLimits.hint;
    previousLimits=null;
  }
  byId("ideas").hidden = direct || jobs.length>0;
  byId("feature-use").hidden = direct;
  updateSeedVisibility();
  discloseSearch();
}
redrawLevel.oninput = () => {
  const value=redrawLevel.value+"%";
  byId("subject-redraw-value").textContent=value;
  redrawLevel.setAttribute("aria-valuetext",value);
};
let profileRows = [], revision = -1, profileBusy = false;
const chosenProfile = () => profileRows.find(p=>p.id===profileList.value);
const profileIdOK = id => typeof id==="string" && /^[a-f0-9]{32}$/.test(id);
function renderSettings() {
  const settings = {renderer:renderer(),mode:mode()};
  function read(id,key=id) {
    const field = byId(id);
    if (field.disabled) return;
    if (!field.validity.valid || !Number.isFinite(field.valueAsNumber)) throw new Error("Check the "+key+" value in Studio.");
    settings[key] = field.valueAsNumber;
  }
  for (const id of numericFields) read(id);
  if (!sourceIsVideo() && (byId("seed").value || !byId("seed").validity.valid)) read("seed");
  if (animation()) read("segments");
  if (sourceIsVideo()) {
    read("amount","strength");
    if (restyling()) settings.ai_restyle = true;
  }
  if (isVideo()) settings.stabilize = byId("stabilize").checked;
  if (activeProfile) settings.source_profile = activeProfile.id;
  else if (comfy() && !isVideo() && byId("checkpoint").value) settings.checkpoint = byId("checkpoint").value;
  return settings;
}
function describeSettings(s) {
  const model = s.source_profile ? "Same model as active profile" : s.renderer==="java" ? "" : s.model || s.checkpoint || "Current model";
  const details = [s.mode.replace("-to-"," → "), rendererName(s.renderer),
    ({remote:"Helpers only",auto:"Balanced",local:"This PC"})[s.route], model];
  const values = [s.width && !s.mode.startsWith("video-") && s.width+" × "+s.height,
    s.renderer!=="java" && s.steps && s.steps+" steps",s.renderer!=="java" && s.cfg!=null && "CFG "+s.cfg,s.seed!=null && "Seed "+s.seed,
    s.strength!=null && "Strength "+s.strength,s.frames && s.frames+" frames",s.fps && s.fps+" fps",
    s.color_mix!=null && "Color mix "+s.color_mix+"%",s.subject_redraw!=null && "Subject redraw "+s.subject_redraw+"%"];
  return details.filter(Boolean).join(" · ")+"\n"+values.filter(Boolean).join(" · ");
}
function detachProfile(refresh=true) {
  if (!activeProfile) return;
  if (guideRequest) discardGuide();
  if (colorSession) discardColors();
  activeProfile = null;
  profileMissing = false;
  checking = health = undefined;
  byId("profile-bar").hidden = true;
  subjectControls();
  byId("checkpoint").disabled = !comfy() || isVideo();
  if (refresh) { updateAvailability(); refreshHealth(true); }
}
function activateProfile(p,s=p.settings) {
  detachProfile(false);
  checking = health = undefined;
  byId("renderer").value = s.renderer;
  switchMode(s.mode);
  resetSettings(true);
  if (sourceIsVideo() && restyling() !== Boolean(s.ai_restyle)) {
    byId("restyle").checked = Boolean(s.ai_restyle);
    changeRestyle();
  }
  for (const key of numericFields) {
    if (s[key]==null || byId(key).disabled) continue;
    byId(key).value = s[key];
    rememberNumber(key);
  }
  byId("seed").value = s.seed ?? "";
  if (animation()) byId("segments").value = s.segments ?? 1;
  if (sourceIsVideo()) byId("amount").value = s.strength ?? 0.8;
  if (isVideo()) byId("stabilize").checked = s.stabilize ?? true;
  byId("checkpoint").disabled = true;
  activeProfile = p;
  byId("profile-active").textContent = p.name;
  byId("profile-model").textContent = describeSettings(s).split("\n")[0];
  byId("profile-bar").hidden = false;
  byId("profile-blend").hidden = !p.trained || hasSubject();
  redrawLevel.value = hasSubject() && local() ? s.subject_redraw ?? 40 : 40;
  redrawLevel.oninput();
  subjectControls();
  byId("color-mix").value = p.trained && !hasSubject() ? s.color_mix ?? 100 : 100;
  byId("color-mix").oninput();
  markStepPreset(byId("step-options"));
  updateSize(); updatePrompt(); updateIdeas(); updateAvailability(); refreshHealth();
  byId("controls").scrollTop = 0;
}
byId("color-mix").oninput = () => byId("color-value").textContent = byId("color-mix").value+"%";
byId("profile-detach").onclick = () => {detachProfile();byId("profiles-open").focus();};
// Keep the chosen identity even if a filter temporarily hides its row. Never retarget
// destructive actions to the first remaining result after a refresh or removal.
const profileFilter=byId("profile-filter");
let preferredProfile;
// Keep the original names and checkpoint identities intact. Only fold search text.
function profileWords(value) {
  return value.normalize("NFKD").toLowerCase().replace(/\p{M}+/gu,"")
    .replace(/ß/g,"ss").replace(/ς/g,"σ")
    .replace(/(\d)\s*[x×]\s*(?=\d)/gu,"$1x")
    .replace(/[^\p{L}\p{N}]+/gu," ").trim();
}
const modelSearchNames=new Map([
  ["v1-5-pruned-emaonly-fp16.safetensors","Stable Diffusion 1.5 SD 1.5 SD15"],
  ["dreamshaper_8_pruned.safetensors","DreamShaper 8"],
  ["interiordesignsuperm_v2.safetensors","Interior Design SuperM v2"],
  ["java","Built in renderer"],
  ["wan","Wan"]
]);
function searchTerms(input) {
  const query=input.trim();
  if (!query) return [];
  const folded=profileWords(query);
  return folded ? folded.split(" ") : null;
}
function settingsWords(s,kind,job=false) {
  const training=kind==="subject" ? "subject guide composition" :
    kind==="color" ? "color colour tone palette" : "none settings only";
  const size=s.width && s.height && (job || s.mode!=="video-to-video") ? s.width+"x"+s.height : "";
  const route=({remote:"Helpers only",auto:"Balanced",local:"This PC"})[s.route];
  const model=String(s.model || "");
  const readable=s.model_name || modelSearchNames.get(model.toLowerCase());
  const filename=profileWords(model);
  return profileWords([s.renderer,rendererName(s.renderer),s.mode,s.route,route,
    training,size,readable,filename,filename.replaceAll(" ","")].join(" "));
}
function profileMatches(row,terms=searchTerms(profileFilter.value)) {
  if (!terms) return false;
  if (!terms.length) return true;
  const words=profileWords(row.name)+" "+settingsWords(row.settings,row.training || (row.trained ? "color":"none"));
  return terms.every(term=>words.includes(term));
}
function listProfiles() {
  const terms=searchTerms(profileFilter.value), visible=profileRows.filter(row=>profileMatches(row,terms));
  profileList.replaceChildren(...visible.map(p=>new Option(p.name,p.id)));
  profileList.value=preferredProfile || "";
  byId("profile-total").textContent=visible.length+" / "+profileRows.length;
}
profileFilter.oninput=()=>{listProfiles();profileControls();};
profileFilter.onkeydown=event=>{
  if (event.isComposing) return;
  if (event.key==="Escape" && profileFilter.value) {
    event.preventDefault();
    profileFilter.value="";
    profileFilter.oninput();
  } else if (event.key==="ArrowDown" || event.key==="Enter") {
    event.preventDefault();
    if (!profileList.options.length) return;
    if (!profileList.value) {profileList.selectedIndex=0;profileList.onchange();}
    profileList.focus();
  }
};
profilesDialog.addEventListener("keydown",event=>{
  if ((event.ctrlKey || event.metaKey) && event.key.toLowerCase()==="f" && !event.isComposing) {
    event.preventDefault();profileFilter.focus();profileFilter.select();
  }
});
const exampleList=byId("example-list");
let pickedImages=[];
const recentExamples=byId("recent-examples"), recentGrid=byId("recent-grid");
function sessionStill(job) {
  const result=job.results?.[0];
  return job.status==="completed" && result?.kind==="image" && safeResult(result) &&
    result.url==="/api/results/"+job.id+"/0";
}
function missingExample() {
  return pickedImages.findIndex(item=>item.jobId && !jobs.some(job=>job.id===item.jobId && sessionStill(job)));
}
function markRecent() {
  for (const button of recentGrid.children) {
    const index=pickedImages.findIndex(item=>item.jobId===button.dataset.job);
    button.disabled=profileBusy || (index<0 && pickedImages.length>=12);
    button.setAttribute("aria-pressed",index>=0);
    button.lastChild.textContent=(index<0 ? "+ " : "✓ "+(index+1)+" · ")+button.title;
  }
}
function recentChoices() {
  const stills=jobs.filter(sessionStill);
  const focused=document.activeElement?.dataset.job, top=recentGrid.scrollTop;
  recentExamples.hidden=!stills.length;
  byId("recent-total").textContent="("+stills.length+")";
  recentGrid.replaceChildren();
  if (!recentExamples.open) return;
  for (const job of stills) {
    const button=document.createElement("button"), img=document.createElement("img");
    button.type="button";
    button.dataset.job=job.id;
    button.title=(job.private_source ? "Private · " : "")+(job.prompt || "Subject variation").trim().slice(0,64)+
      (job.seed==null ? "" : " · Seed "+job.seed);
    button.setAttribute("aria-label",button.title);
    img.alt="";
    img.loading="lazy";
    img.src=job.results[0].url;
    button.append(img,document.createElement("span"));
    button.onclick=()=>{
      if (profileBusy || !jobs.some(current=>current.id===job.id && sessionStill(current))) return;
      const index=pickedImages.findIndex(item=>item.jobId===job.id);
      if (index>=0) pickedImages.splice(index,1);
      else if (pickedImages.length<12) pickedImages.push({jobId:job.id,name:"Recent · "+button.title});
      showExamples();
      profileControls();
    };
    recentGrid.append(button);
  }
  markRecent();
  recentGrid.scrollTop=top;
  if (focused) (Array.from(recentGrid.children).find(b=>b.dataset.job===focused) || recentExamples.querySelector("summary")).focus();
}
recentExamples.ontoggle=recentChoices;
function showExamples(message="") {
  exampleList.replaceChildren();
  exampleList.hidden=!pickedImages.length;
  notice("example-notice",message);
  if (revision>=0 && !profileMissing && profilesDialog.open) {
    const count=pickedImages.length;
    profileMessage(count ? count+(count===1 ? " image selected." : " images selected. Review the order before training.") : "No training images selected.");
  }
  // Keep the native file input in sync where supported. The ordered array is
  // authoritative, even in browsers without a writable FileList.
  try {
    const files=new DataTransfer();
    for (const {file} of pickedImages) if (file) files.items.add(file);
    examples.files=files.files;
  } catch { examples.value=""; }
  pickedImages.forEach(({file,name=file?.name},index)=>{
    const row=document.createElement("li"), number=document.createElement("strong");
    const title=document.createElement("bdi"), actions=document.createElement("div");
    number.textContent=index+1+".";
    title.textContent=name;
    function action(label,move) {
      const button=document.createElement("button");
      button.type="button";
      button.className="small-action";
      button.textContent=label;
      button.setAttribute("aria-label",label+" · Image "+(index+1)+" · "+name);
      button.onclick=()=>{
        if (profileBusy) return;
        const [item]=pickedImages.splice(index,1);
        if (move) pickedImages.unshift(item);
        showExamples();
        profileControls();
        const target=exampleList.children[move ? 0 : Math.min(index,pickedImages.length-1)];
        if (!target) examples.focus();
        else if (move) {target.tabIndex=-1;target.focus();}
        else target.querySelector("button:last-child").focus();
      };
      actions.append(button);
    }
    if (index) action("Make first",true);
    action("Remove",false);
    row.append(number,title,actions);
    exampleList.append(row);
  });
}
function clearExamples() {
  pickedImages=[];
  examples.value="";
  showExamples();
}
async function addExamples() {
  if (profileBusy) return;
  const files=Array.from(examples.files);
  profileBusy=true;
  profileControls();
  let duplicates=0, invalid=0, excess=0;
  try {
    for (const file of files) {
      if (!["image/png","image/jpeg"].includes(file.type) || !file.size || file.size>33554432) {invalid++;continue;}
      if (pickedImages.length>=12) {excess++;continue;}
      try {
        // Hash one file at a time, in memory. No image leaves the tab before confirmation.
        const digest=await crypto.subtle.digest("SHA-256",await file.arrayBuffer());
        const key=Array.from(new Uint8Array(digest)).join(".");
        if (pickedImages.some(item=>item.key===key)) duplicates++;
        else pickedImages.push({file,key});
      } catch {invalid++;}
    }
  } finally {
    const warnings=[duplicates && duplicates+" duplicate images skipped.",invalid && invalid+" unreadable, unsupported or oversized images skipped.",
      excess && "Only 12 images fit. Remove an image before adding more."].filter(Boolean);
    showExamples(warnings.join(" "));
    profileBusy=false;
    profileControls();
  }
}
function profileControls() {
  const chosen = chosenProfile(), count = pickedImages.length;
  const eligible = mode()==="text-to-image" && (!neural() || (local() && health?.engine.route==="local" &&
    (!activeProfile || activeProfile.settings.route==="local")));
  // A route change must not silently turn a subject draft into color training.
  const subject = trainSubject.checked;
  exampleList.classList.toggle("subject",subject);
  byId("example-count").textContent=count+" / 12 images";
  byId("subject-training-help").textContent = !eligible ?
    "Use Text to image with Java or Local AI. Set Computers to Local only for Local AI." :
    "Learns a low-rank guide for similar compositions. It does not fine-tune a diffusion model. Results may reproduce details. Runs only on this PC with no web search or helpers.";
  byId("profile-examples-label").textContent = subject ? "Subject examples · 2–12 images" : "Train colors (optional)";
  byId("profile-training-method").textContent = subject ?
    "The first image sets the framing. Use similar pictures you have permission to use. Output is limited to 1536 px per side. "+(local() ?
      "Local AI redraws the guide using your prompt." : "Java uses only size and seed. It ignores the prompt and runs without diffusion.") :
    "Learn color and tone locally from 1–12 images. This cannot teach new objects.";
  byId("profile-inheritance").hidden = !activeProfile;
  byId("profile-detail").textContent = chosen ? describeSettings(chosen.settings)+"\n"+
    (chosen.training==="subject" ? "Subject guide · "+chosen.examples+" examples · This PC only" :
    chosen.trained ? "Colors learned from "+chosen.examples+(chosen.examples===1 ? " image" : " images") : "Settings only") :
    !profileRows.length ? "Save a profile to reuse its model and settings." :
    !profileList.options.length ? "No matches. Try fewer words or clear the filter." : "Choose a profile to see its settings.";
  for (const element of profilesDialog.querySelectorAll("button,select,input")) element.disabled = profileBusy;
  trainSubject.disabled = profileBusy || !eligible;
  byId("profile-use").disabled = byId("profile-rename").disabled = byId("profile-delete").disabled = profileBusy || !chosen || revision<0;
  byId("profile-first").disabled = !canMoveFirst(chosen);
  if (chosen?.training==="subject" && !compatibleSubject(chosen.settings)) byId("profile-use").disabled = true;
  markRecent();
  const missing=missingExample();
  notice("example-missing",missing<0 ? "" : "Image "+(missing+1)+" is no longer in Recent jobs. Remove it before training.");
  byId("profile-save").disabled = profileBusy || revision<0 || profileMissing || missing>=0;
  byId("profile-save").textContent = subject ? "Train subject and save" : count ? "Train and save" : activeProfile ? "Save as new" : "Save profile";
  byId("profile-update-box").hidden=!activeProfile;
  byId("variant-box").hidden=!activeProfile?.trained;
  if (activeProfile?.trained) {
    const variant=variantDraft();
    byId("profile-variant").disabled=profileBusy || !!variant.problem;
    byId("variant-help").textContent=variant.problem ||
      "Keep the "+(hasSubject() ? "subject guide" : "learned colors")+" from “"+activeProfile.name+"” with a new name and your current settings.";
  }
  if (activeProfile) {
    const draft=profileUpdateDraft();
    byId("profile-update").disabled=profileBusy || !!draft.problem;
    byId("update-help").textContent=draft.problem || "Review changes to “"+activeProfile.name+"”. Training stays the same.";
  }
  byId("profile-clear").hidden = !count;
}
// The active copy is the version used to populate Studio. Compare it to the
// latest list by key, so a reordered JSON object cannot mask a changed value.
const settingLabels={
  width:"Width",height:"Height",seed:"Seed",steps:"Steps",cfg:"Guidance",strength:"Strength",
  frames:"Frames",fps:"Frames/s",segments:"Segments",stabilize:"Stabilize",color_mix:"Color mix",subject_redraw:"Subject redraw"
};
const settingDefaults={color_mix:100,subject_redraw:40,segments:1,stabilize:true};
// History is read directly from the completed job. A catalog lookup is needed
// only when the user chooses to load the exact profile behind this result.
const recipeDialog=byId("recipe-review"), recipeLoad=byId("recipe-load");
let recipeView;
function closeRecipe() {
  recipeView?.controller.abort();
  recipeView=undefined;
  if (recipeDialog.open) recipeDialog.close();
}
byId("recipe-close").onclick=closeRecipe;
recipeDialog.oncancel=event=>{ event.preventDefault();closeRecipe(); };
recipeDialog.onclose=()=>{if (!recipeDialog.open) closeRecipe();};
function canLoadRecipe(job) {
  const s=job.recipe;
  if (!s || !profileIdOK(job.profile_id) || job.model_profile_id || !Object.hasOwn(suggestions,s.mode) ||
      s.mode!==job.mode || !["local","comfy","java"].includes(s.renderer) ||
      !["none","subject","color"].includes(job.training)) return false;
  if (job.training==="subject" && !compatibleSubject(s)) return false;
  return !job.private_source || s.renderer==="java" || (s.renderer==="local" && s.route==="local") ||
    (s.mode==="video-to-video" && !s.ai_restyle);
}
function recipeField(key,value) {
  const pair=document.createElement("div"), title=document.createElement("dt"), detail=document.createElement("dd");
  title.textContent=key;
  detail.textContent=value;
  pair.append(title,detail);
  byId("recipe-fields").append(pair);
}
byId("recipe-open").onclick=()=>{
  const job=jobs.find(row=>row.id===selectedId);
  if (submitting || recipeDialog.open || job?.status!=="completed") return;
  recipeView={job,controller:new AbortController()};
  const s=job.recipe || {}, route={local:"This PC",auto:"Balanced",remote:"Helpers only",comfy:"ComfyUI",java:"This PC"};
  const engine=s.renderer || job.renderer, engineLabel=rendererName(engine);
  byId("recipe-mode").textContent=({ "text-to-image":"Text to image","image-to-image":"Image to image",
    "image-to-video":"Image to video","video-to-video":"Video to video" })[s.mode || job.mode] || "Result";
  const routeLabel=route[s.route] || s.route;
  byId("recipe-engine").textContent=engineLabel+(routeLabel && routeLabel!==engineLabel ? " · "+routeLabel : "");
  notice("recipe-model",typeof s.model==="string" ? s.model : "");
  notice("recipe-training",job.model_profile_id ? "Model only · Training was not applied" :
    job.training==="subject" ? "Subject guide" : job.training==="color" ? "Learned colors" :
    job.profile_id ? "Saved profile · Settings only" : "");
  byId("recipe-fields").replaceChildren();
  if (s.width && s.height) recipeField("Size",s.width+" × "+s.height);
  if (s.mode==="video-to-video") recipeField("Processing",s.ai_restyle ? "AI restyle" : "Full grade");
  for (const [key,label] of Object.entries(settingLabels)) {
    if (key==="width" || key==="height") continue;
    const value=key==="seed" ? s.seed ?? job.seed : s[key];
    if (typeof value==="boolean") recipeField(label,value ? "On" : "Off");
    else if (Number.isFinite(value)) recipeField(label,String(value)+(["color_mix","subject_redraw"].includes(key) ? "%" : ""));
  }
  byId("recipe-fields").hidden=!byId("recipe-fields").childElementCount;
  byId("recipe-private").hidden=!job.private_source;
  recipeLoad.hidden=!canLoadRecipe(job);
  recipeLoad.disabled=false;
  notice("recipe-status");
  byId("recipe-note").textContent=!job.recipe ? "The full settings for this earlier result are unavailable." :
    recipeLoad.hidden ? "View only. Loading requires a saved profile for this exact workflow." :
    "Loading switches to the original profile and replaces the render controls in Studio. It does not restore prompts, source files or audio, change the saved profile, or start a render.";
  recipeDialog.showModal();
  recipeDialog.scrollTop=0;
};
recipeLoad.onclick=async()=>{
  const view=recipeView;
  if (!view || submitting || recipeLoad.disabled || !canLoadRecipe(view.job)) return;
  const {job}=view, recipe=job.recipe;
  recipeLoad.disabled=true;
  byId("recipe-status").classList.remove("problem");
  notice("recipe-status","Checking the saved profile…");
  try {
    const catalog=await request("/api/profiles",undefined,20000,view.controller);
    if (recipeView!==view || !recipeDialog.open) return;
    const latest=jobs.find(row=>row.id===job.id);
    if (submitting || selectedId!==job.id || latest?.status!=="completed" || !latest.recipe ||
        latest.profile_id!==job.profile_id || latest.training!==job.training || !sameSettings(recipe,latest.recipe))
      throw new Error("This result changed or is no longer available. Choose it again.");
    const p=catalog.profiles?.find(row=>row.id===job.profile_id);
    if (!p) throw new Error("The saved profile is no longer available. The recorded settings are still shown here.");
    const s=p.settings;
    if (!s || p.training!==job.training || Boolean(p.trained)!==(job.training!=="none") ||
        ["mode","renderer","model","route"].some(key=>s[key]!==recipe[key]) || !!s.ai_restyle!==!!recipe.ai_restyle)
      throw new Error("The saved profile no longer matches this result. Your Studio settings are unchanged.");
    // Keep the saved settings as the comparison point for Update saved settings.
    // Only copy known controls, never text, file handles or arbitrary job fields.
    const controls={...s};
    for (const key of Object.keys(settingLabels)) {
      if (recipe[key]==null) continue;
      if (key==="stabilize" ? typeof recipe[key]!=="boolean" : !Number.isFinite(recipe[key]))
        throw new Error("The saved controls could not be read. Your Studio settings are unchanged.");
      controls[key]=recipe[key];
    }
    if (recipe.seed==null && Number.isInteger(job.seed) && !s.mode.startsWith("video-")) controls.seed=job.seed;
    closeRecipe();
    if (expanded()) expandPreview(false);
    activateProfile(p,controls);
    byId("profiles-open").focus();
    notice("status-live","Loaded settings for "+p.name+". Review the draft before generating.");
  } catch (error) {
    if (recipeView!==view) return;
    byId("recipe-status").classList.add("problem");
    notice("recipe-status",error.message);
    recipeLoad.disabled=false;
  }
};
function sameSettings(a,b) {
  return Object.keys(a).length===Object.keys(b).length && Object.keys(a).every(k=>Object.hasOwn(b,k) && a[k]===b[k]);
}
function profileUpdateDraft(allowUnchanged=false) {
  const row=chosenProfile();
  if (revision<0) return {problem:"Refresh profiles before updating."};
  if (profileMissing) return {problem:"The active profile was removed."};
  if (!row || row.id!==activeProfile?.id) return {problem:"Select the active profile “"+activeProfile?.name+"” to update it."};
  if (!sameSettings(row.settings,activeProfile.settings) || row.training!==activeProfile.training ||
      row.trained!==activeProfile.trained || row.examples!==activeProfile.examples)
    return {problem:"Saved settings changed elsewhere. Use profile to reload them, or save this draft as new."};
  if (row.settings.mode!==mode() || row.settings.renderer!==renderer() || !!row.settings.ai_restyle!==restyling())
    return {problem:"Use the saved workflow to update this profile."};
  let settings;
  try {settings=renderSettings();} catch (e) {return {problem:e.message};}
  for (const key of ["source_profile","model","route","checkpoint"]) delete settings[key];
  if (row.trained && !hasSubject()) settings.color_mix=byId("color-mix").valueAsNumber;
  if (hasSubject() && local()) settings.subject_redraw=redrawLevel.valueAsNumber;
  const changes=[];
  for (const [key,label] of Object.entries(settingLabels)) {
    if (!Object.hasOwn(settings,key) && key!=="seed") continue;
    const saved=row.settings[key] ?? settingDefaults[key], edited=settings[key];
    if (saved===edited) continue;
    const display=value=>value==null ? (key==="seed" ? "Random" : "Default") :
      typeof value==="boolean" ? (value ? "On" : "Off") :
      String(value)+(["color_mix","subject_redraw"].includes(key) ? "%" : "");
    changes.push([label,display(saved),display(edited)]);
  }
  if (!allowUnchanged && !changes.length) return {problem:"These settings are already saved. Adjust them in Studio to update this profile."};
  return {settings,changes};
}
function variantDraft() {
  if (!activeProfile?.trained || !["color","subject"].includes(activeProfile.training))
    return {problem:"Choose a trained profile first."};
  if (pickedImages.length || trainSubject.checked)
    return {problem:"To copy existing training, clear new images and turn off Learn a subject guide."};
  if (profileIssue()) return {problem:profileIssue()};
  return profileUpdateDraft(true);
}
const variantReview=byId("variant-review"), variantConsent=byId("variant-consent"), variantConfirm=byId("variant-confirm");
let variantTicket;
byId("profile-variant").onclick=async()=>{
  if (profileBusy || variantReview.open || variantDraft().problem) return;
  const name=profileName.value.trim();
  const reason=profileNameIssue(name);
  if (reason) {profileMessage(reason,true);profileName.focus();return;}
  if (!await profileAction(()=>request("/api/profiles"))) return;
  const draft=variantDraft(), problem=draft.problem || profileNameIssue(name);
  if (problem) {profileMessage(problem,true);return;}
  variantTicket={id:activeProfile.id,revision,name,settings:draft.settings};
  byId("variant-name").textContent=name;
  byId("variant-source").textContent=(hasSubject() ? "Subject guide" : "Learned colors")+" from “"+activeProfile.name+"” · "+
    activeProfile.examples+(activeProfile.examples===1 ? " example" : " examples");
  byId("variant-summary").textContent=describeSettings({...draft.settings,
    model:activeProfile.settings.model,route:activeProfile.settings.route});
  variantConsent.checked=variantConsent.disabled=byId("variant-cancel").disabled=false;
  variantConfirm.disabled=true;
  variantReview.showModal();
  variantReview.scrollTop=0;
};
variantConsent.onchange=()=>{variantConfirm.disabled=profileBusy || !variantConsent.checked;};
byId("variant-cancel").onclick=()=>variantReview.close();
variantReview.oncancel=event=>{if(profileBusy)event.preventDefault();};
variantReview.onclose=()=>{
  if (variantReview.open) return;
  variantTicket=null;
  variantConsent.checked=false;
  variantConfirm.disabled=true;
  if (profilesDialog.open) (revision<0 ? byId("profile-refresh") :
    byId("profile-variant").disabled ? profileList : byId("profile-variant")).focus();
};
variantConfirm.onclick=async()=>{
  if (profileBusy || !variantTicket || !variantReview.open || !variantConsent.checked || variantConfirm.disabled) return;
  const {id,revision:expected,name,settings}=variantTicket;
  const latest=variantDraft();
  if (id!==activeProfile?.id || expected!==revision || name!==profileName.value.trim() ||
      latest.problem || !sameSettings(settings,latest.settings)) {
    variantReview.close();
    profileMessage("The variation changed. Review the current settings again.",true);
    return;
  }
  variantConfirm.disabled=variantConsent.disabled=byId("variant-cancel").disabled=true;
  const success=await profileAction(()=>request("/api/profiles/"+id+"/variant",
    {name,revision:expected,settings}),{name,training:activeProfile.training,examples:activeProfile.examples,
      source:activeProfile.settings});
  variantReview.close();
  if (success) profileMessage("Variation saved. Choose Use profile to switch to it.");
};
const settingsReview=byId("settings-review"), updateConfirm=byId("update-confirm"), updateCancel=byId("update-cancel");
let reviewDraft;
byId("profile-update").onclick=async()=>{
  if (profileBusy || !activeProfile || settingsReview.open || profileUpdateDraft().problem) return;
  // Refresh before review. The revision checked by the server covers any changes during review.
  if (!await profileAction(()=>request("/api/profiles"))) return;
  const draft=profileUpdateDraft();
  if (draft.problem) {profileMessage(draft.problem,true);return;}
  reviewDraft={id:activeProfile.id,revision,settings:draft.settings};
  byId("update-name").textContent=activeProfile.name;
  byId("update-model").textContent=describeSettings(activeProfile.settings).split("\n")[0];
  byId("update-changes").replaceChildren(...draft.changes.map(values=>{
    const row=document.createElement("tr");
    values.forEach((text,i)=>{
      const cell=document.createElement(i===0 ? "th" : "td");
      if (!i) cell.scope="row";
      cell.textContent=text;
      row.append(cell);
    });
    return row;
  }));
  updateConfirm.disabled=updateCancel.disabled=false;
  settingsReview.showModal();
  settingsReview.scrollTop=0;
};
updateCancel.onclick=()=>settingsReview.close();
settingsReview.oncancel=e=>{if(profileBusy)e.preventDefault();};
settingsReview.onclose=()=>{
  if (settingsReview.open) return;
  reviewDraft=null;
  byId("update-changes").replaceChildren();
  if (profilesDialog.open) (revision<0 ? byId("profile-refresh") :
    byId("profile-update").disabled ? profileList : byId("profile-update")).focus();
};
updateConfirm.onclick=async()=>{
  if (profileBusy || !reviewDraft || !settingsReview.open) return;
  const draft=profileUpdateDraft();
  const {id,revision:expected,settings}=reviewDraft;
  if (activeProfile?.id!==id || expected!==revision || draft.problem || !sameSettings(settings,draft.settings)) {
    settingsReview.close();
    profileMessage("The draft changed. Review your settings again.",true);
    return;
  }
  updateConfirm.disabled=updateCancel.disabled=true;
  const saved=await profileAction(()=>request("/api/profiles/"+id+"/settings",{revision:expected,settings}));
  settingsReview.close();
  if (!saved) return;
  const updated=profileRows.find(row=>row.id===id);
  if (!updated || activeProfile?.id!==id || updated.settings.model!==activeProfile.settings.model ||
      updated.settings.route!==activeProfile.settings.route || updated.training!==activeProfile.training)
    return profileMessage("Check the latest profile before continuing.",true);
  activeProfile.settings=updated.settings;
  profileControls();
  profileMessage("Updated settings for “"+updated.name+"”.");
};
function profileMessage(text,problem=false) {
  byId("profile-status").classList.toggle("problem",problem);
  byId("profile-status").textContent = text;
}
function sameProfile(before,after) {
  return after?.id===before.id && after.name===before.name && after.settings &&
    sameSettings(after.settings,before.settings) && after.training===before.training &&
    after.trained===before.trained && after.examples===before.examples &&
    after.guide_width===before.guide_width && after.guide_height===before.guide_height;
}
// Confirm the complete change before clearing a draft or detaching a profile.
function verifyProfileChange(data,change) {
  const rows=new Map(data.profiles.map(row=>[row.id,row]));
  const problem=new Error("Could not verify the profile change. Your draft is still here.");
  if (revision<0 || data.revision<=revision) throw problem;
  for (const before of profileRows) {
    if (change.remove===before.id) {
      if (rows.has(before.id)) throw problem;
    } else {
      if (!sameProfile(before,rows.get(before.id))) throw problem;
      rows.delete(before.id);
    }
  }
  if (change.remove) {
    if (rows.size || data.profiles.length!==profileRows.length-1) throw problem;
    return;
  }
  const [created]=rows.values();
  if (rows.size!==1 || created.name!==change.name || created.training!==change.training ||
      created.trained!==(change.training!=="none") || created.examples!==change.examples ||
      created.settings.mode!==mode() || created.settings.renderer!==renderer() ||
      typeof created.settings.model!=="string" || !created.settings.model.trim() ||
      (local() ? !["local","auto","remote"].includes(created.settings.route) :
        created.settings.route!==renderer()) ||
      (change.training==="subject" && !compatibleSubject(created.settings)) ||
      (change.source && (created.settings.model!==change.source.model || created.settings.route!==change.source.route)))
    throw problem;
  return created;
}
async function profileAction(task, change=null) {
  if (profileBusy) return;
  profileBusy=true; profileControls(); profileMessage("Checking profiles…");
  try {
    const data = await task();
    if (!Number.isSafeInteger(data?.revision) || data.revision<0 || !Array.isArray(data.profiles) ||
        !data.profiles.every(p=>p && profileIdOK(p.id) && p.settings && Object.hasOwn(suggestions,p.settings.mode) &&
          ["color","none","subject"].includes(p.training ?? (p.trained ? "color" : "none")) &&
          typeof p.name==="string" && (p.training!=="subject" || p.trained===true) &&
          ["local","comfy","java"].includes(p.settings.renderer)) ||
        new Set(data.profiles.map(p=>p.id)).size!==data.profiles.length) throw new Error("Invalid profile list.");
    const saved=change && verifyProfileChange(data,change);
    profileRows = data.profiles; revision = data.revision;
    if (saved) {
      preferredProfile=saved.id;
      if (!profileMatches(saved)) profileFilter.value="";
    } else if (!preferredProfile) preferredProfile=activeProfile?.id || profileRows[0]?.id;
    listProfiles();
    const active = activeProfile && profileRows.find(p=>p.id===activeProfile.id);
    profileMissing = Boolean(activeProfile && !active);
    if (active) {
      // A name change does not reapply the saved preset over the current Studio draft.
      activeProfile.name=active.name;
      byId("profile-active").textContent=active.name;
    }
    if (saved) {profileName.value="";clearExamples();trainSubject.checked=false;}
    profileMessage(profileMissing ? "Active profile removed. Detach it or choose another." :
      saved ? "Profile saved. Choose Use profile to select it." : "Using a profile does not start a render.",profileMissing);
    updateAvailability();
    return true;
  } catch (error) {
    revision=-1;
    profileMessage(error.message+" Refresh before retrying.",true);
    return false;
  }
  finally {profileBusy=false;profileControls();}
}
profileList.onchange = ()=>{preferredProfile=profileList.value;profileControls();};
// Order belongs to the entire saved list, even when the filter shows just one match.
function canMoveFirst(row) {
  return profilesDialog.open && !profileBusy && !renameDialog.open && revision>=0 &&
    !!row && row.id!==profileRows[0]?.id;
}
byId("profile-first").onclick=async()=>{
  const row=chosenProfile();
  if (!canMoveFirst(row)) return;
  const expected=revision, order=[row,...profileRows.filter(item=>item.id!==row.id)];
  const moved=await profileAction(async()=>{
    const data=await request("/api/profiles/"+row.id+"/first",{revision:expected});
    // A stale or partial response must never retarget the next Use or Delete.
    const matches=data?.revision===expected+1 && Array.isArray(data.profiles) &&
      data.profiles.length===order.length && order.every((before,index)=>sameProfile(before,data.profiles[index]));
    if (!matches) throw new Error("Could not verify the new profile order.");
    return data;
  });
  if (!moved) {byId("profile-refresh").focus();return;}
  profileList.scrollTop=0;
  profileList.focus({preventScroll:true});
  profileList.scrollIntoView({block:"start"});
  if (!profileMissing) profileMessage("Moved “"+row.name+"” to the top of all saved profiles.");
};
examples.onchange = addExamples;
trainSubject.onchange = profileControls;
byId("profile-clear").onclick = () => {clearExamples();profileControls();examples.focus();};
byId("profile-refresh").onclick = () => profileAction(()=>request("/api/profiles"));
byId("profiles-open").onclick = () => {
  if (submitting) return;
  preferredProfile=activeProfile?.id;
  profileFilter.value="";
  byId("profile-training").hidden = isVideo();
  recentExamples.open=false;
  recentChoices();
  trainSubject.checked=false;
  try {byId("profile-summary").textContent = describeSettings(renderSettings());}
  catch (error) {byId("profile-summary").textContent=error.message;}
  profilesDialog.showModal();profilesDialog.scrollTop=0;
  byId("profile-refresh").click();
};
const discardProfileDraft = () => (!profileName.value && !pickedImages.length) || confirm("Discard this unsaved profile name and image selection?");
profilesDialog.oncancel = e=>{if(profileBusy || !discardProfileDraft())e.preventDefault();};
profilesDialog.onclose = ()=>{
  if (profilesDialog.open) return;
  profileName.value="";
  recentExamples.open=false;
  recentGrid.replaceChildren();
  clearExamples();
  trainSubject.checked=false;
};
byId("profiles-close").onclick = ()=>{if(discardProfileDraft())profilesDialog.close();};
byId("profile-use").onclick = async ()=>{
  const chosen=chosenProfile();
  if (!chosen || !discardProfileDraft()) return;
  if (!await profileAction(()=>request("/api/profiles"))) return;
  const current=profileRows.find(p=>p.id===chosen.id);
  if (!current || (current.training==="subject" && !compatibleSubject(current.settings)))
    return profileMessage("That profile is unavailable. Choose another profile.",true);
  activateProfile(current);
  profilesDialog.close();
};
byId("profile-delete").onclick = async()=>{
  const p=chosenProfile();
  if (!p || profileBusy || revision<0 || renameDialog.open) return;
  const active=activeProfile?.id===p.id;
  const routing=local() ? " Local AI will use the current Models and Computers settings." : "";
  const warning=active ? " This will detach the active profile."+routing : "";
  if (!confirm("Delete “"+p.name+"”?"+warning+" Original images and model files stay in place.")) return;
  if (!await profileAction(()=>request("/api/profiles/"+p.id+"/delete",{revision}),{remove:p.id})) {
    byId("profile-refresh").focus();
    return;
  }
  const detach=active && activeProfile?.id===p.id;
  if (detach) {
    detachProfile(false);
    updateAvailability();
    refreshHealth(true);
    try {byId("profile-summary").textContent=describeSettings(renderSettings());}
    catch (error) {byId("profile-summary").textContent=error.message;}
    profileControls();
  }
  if (!profileMissing) profileMessage(detach ? "Profile deleted and detached."+routing : "Profile deleted.");
  (profileList.options.length ? profileList : profileName).focus();
};
function profileNameIssue(name, exceptId) {
  if (!name || name.length>64) return "Enter a name with 1–64 characters.";
  if (!draftText(name) || /[\p{Cc}\p{Cf}:\/\\=]|\b(?:password|api[_ -]?key|secret|token|bearer)\s+/iu.test(name))
    return "Choose a plain name without private information.";
  if (profileRows.some(row=>row.id!==exceptId && row.name.toLowerCase()===name.toLowerCase()))
    return "A profile already uses this name. Choose a different name.";
  return "";
}
const renameDialog=byId("rename-dialog"), renameName=byId("rename-name"), renameNote=byId("rename-note");
const renameRefresh=byId("rename-refresh"), renameSubmit=byId("rename-submit");
let renameTarget;
function renameStatus(text,problem=false) {
  renameNote.textContent=text;
  renameNote.classList.toggle("problem",problem);
  renameRefresh.hidden=revision>=0;
  renameSubmit.hidden=!renameRefresh.hidden;
  for (const field of byId("rename-form").elements) field.disabled=profileBusy;
}
function showRenameTarget(row) {
  renameTarget={id:row.id,name:row.name,revision};
  byId("rename-original").textContent="Current name · "+row.name;
}
byId("profile-rename").onclick=()=>{
  const row=chosenProfile();
  if (!row || profileBusy || revision<0 || renameDialog.open) return;
  showRenameTarget(row);
  renameName.value=row.name;
  renameStatus("Only the name changes. Your settings and examples stay the same.");
  renameDialog.showModal();
  byId("profile-first").disabled=true;
  renameName.select();
};
profileList.onkeydown=event=>{
  if (event.altKey && event.key==="ArrowUp" && !event.shiftKey && !event.ctrlKey && !event.metaKey && !event.isComposing) {
    event.preventDefault();
    if (!event.repeat) byId("profile-first").click();
    return;
  }
  if (event.key==="F2" && !event.isComposing && !event.repeat) {
    event.preventDefault();
    byId("profile-rename").click();
  }
};
byId("rename-cancel").onclick=()=>renameDialog.close();
renameDialog.oncancel=event=>{if(profileBusy)event.preventDefault();};
renameDialog.onclose=()=>{
  if (renameDialog.open) return;
  renameTarget=null;
  renameName.value="";
  byId("profile-first").disabled=!canMoveFirst(chosenProfile());
  if (profilesDialog.open) (revision<0 ? byId("profile-refresh") : profileList).focus();
};
async function renameAction(refresh) {
  if (profileBusy || !renameTarget || !renameDialog.open) return;
  const {id,name:original,revision:expected}=renameTarget;
  const name=renameName.value.trim();
  if (!refresh) {
    if (revision<0) return;
    const reason=profileNameIssue(name,id);
    if (reason || name===original) {
      renameStatus(reason || "Enter a different name, or cancel to keep this one.",true);
      renameName.select();
      return;
    }
  }
  const action=profileAction(()=>refresh ? request("/api/profiles") :
    request("/api/profiles/"+id+"/rename",{revision:expected,name}));
  renameStatus(refresh ? "Refreshing profiles…" : "Renaming profile…");
  if (!await action) {
    renameStatus(byId("profile-status").textContent,true);
    renameRefresh.focus();
    return;
  }
  const updated=profileRows.find(row=>row.id===id);
  if (!updated) {
    renameDialog.close();
    profileMessage("That profile was removed. Select another one.",true);
    return;
  }
  preferredProfile=id;
  if (!profileMatches(updated)) profileFilter.value="";
  listProfiles();
  profileControls();
  if (refresh || updated.name!==name) {
    showRenameTarget(updated);
    renameStatus("Review the current name before trying again.");
    renameName.focus();
    return;
  }
  renameDialog.close();
  if (!profileMissing) profileMessage("Profile renamed to “"+updated.name+"”.");
}
byId("rename-form").onsubmit=event=>{event.preventDefault();renameAction(false);};
renameRefresh.onclick=()=>renameAction(true);
byId("profile-save").onclick = ()=>{
  const name=profileName.value.trim(), files=pickedImages.slice(), subject=trainSubject.checked;
  if (profileBusy) return;
  if (missingExample()>=0) { profileControls(); return; }
  if (profileNameIssue(name))
    return profileMessage("Choose a unique profile name without private information.",true);
  if (subject && (trainSubject.disabled || files.length<2))
    return profileMessage("Subject learning needs 2–12 similarly framed pictures.",true);
  if (subject && Math.max(byId("width").valueAsNumber,byId("height").valueAsNumber)>1536)
    return profileMessage("Set both dimensions to 1536 pixels or fewer in Studio before training.",true);
  if (files.length>12 || (isVideo() && files.length) || files.some(({file,jobId})=>!jobId &&
      (!["image/png","image/jpeg"].includes(file.type) || !file.size || file.size>33554432)))
    return profileMessage("Choose up to 12 PNG or JPEG images, each up to 32 MiB.",true);
  const question=subject ? "Learn a subject guide from "+files.length+" images on this PC? Results may reproduce details from the examples." :
    "Learn colors from "+files.length+(files.length===1 ? " local image" : " local images")+" and save a new profile?";
  if (files.length && !confirm(question)) return;
  profileAction(async()=>{
    const settings=renderSettings(), ids=[];
    if (files.length && (await request("/api/profiles")).revision !== revision)
      throw new Error("The profile list changed. No images were uploaded.");
    if (subject && local() && (await request("/api/local")).engine.route!=="local")
      throw new Error("Choose Local only in Computers before training. No images were uploaded.");
    try {
      for (const {file,jobId} of files) {
        profileMessage("Preparing image "+(ids.length+1)+" of "+files.length+"…");
        const {id}=jobId ? await request("/api/jobs/"+jobId+"/example",{},120000) :
          await request("/api/uploads",file,120000,undefined,true);
        if (!profileIdOK(id)) throw new Error("The local server could not prepare that image.");
        ids.push(id);
      }
      profileMessage(subject ? "Learning the subject guide on this computer…" : files.length ? "Learning colors on this computer…" : "Saving profile…");
      const body={name,revision,settings,examples:ids};
      if (subject) body.training="subject";
      return await request("/api/profiles",body,120000);
    } catch (error) {
      if (ids.length) await request("/api/profiles/discard",{examples:ids},4000).catch(()=>{});
      if (ids.length<files.length) throw new Error("Could not prepare image "+(ids.length+1)+". "+error.message);
      throw error;
    }
  }, {name,training:subject ? "subject" : files.length ? "color" : "none",examples:files.length,source:activeProfile?.settings});
};

async function queueJob(params, previous) {
  const job = await request("/api/jobs", params);
  if (params.mode.endsWith("-to-image") && ["local","comfy"].includes(params.renderer)) {
    tuningByJob.set(job.id, {negative:draftText(params.negative_prompt), cfg:params.cfg});
  }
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
  if (submitting || byId("generate").disabled || privateRouteBlocked()) return;
  if (needsFile() && !selectedFile) {
    notice("error", sourceIsVideo() ? "Choose a source video first." : "Choose a source image first.");
    byId("source").focus();
    return;
  }
  const issue = profileIssue();
  if (issue) {notice("error",issue);return;}
  const params = {mode: mode(), renderer: renderer(), prompt: byId("prompt").value.trim()};
  if (activeProfile) {
    params.profile_id = activeProfile.id;
    if (directSubject()) delete params.prompt;
    else if (hasSubject()) params.subject_redraw = redrawLevel.valueAsNumber;
    else if (activeProfile.trained) params.color_mix = byId("color-mix").valueAsNumber;
  }
  let audio;
  if (!sourceIsVideo() && (neural() || (javaScene() && byId("negative_prompt").value.trim())))
    params.negative_prompt = byId("negative_prompt").value.trim();
  if (!neural() && !sourceIsVideo() && !directSubject()) {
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
    if (activeProfile) {
      const data = await request("/api/profiles");
      if (!data.profiles.some(row=>row.id===params.profile_id)) {
        profileMissing=true;
        throw new Error("The active profile was removed. Refresh Profiles before generating.");
      }
      if (hasSubject() && local()) {
        const state=await request("/api/profiles/"+params.profile_id+"/health");
        if (!state.engine.online || state.engine.route!=="local")
          throw new Error("Subject guides require a ready model and Local only in Computers.");
      }
    }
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
      params.input_id = source.privateJob ? await resultInput(source.privateJob,true) :
        (await request("/api/uploads", source, 300000)).id;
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

