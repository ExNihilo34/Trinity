"use strict";

/**
 * Optional integration check for a built Trinity release with its lib/ and bin/.
 * Usage: node tests/BrowserLiveCheck.cjs <Trinity.jar> [<Java 8u321 executable>] [--screens]
 * Requires Node 20+ and Playwright. Set TRINITY_BROWSER for a different local
 * Chromium channel. No external services, AI engines, remote machines or user media.
 * The only input to each operation is synthetic or created here by the previous
 * operation. The Java process, browser profile and all results are temporary.
 * Only --screens retains synthetic browser screenshots under tests/.browser-shots.
 */
const assert = require("node:assert/strict");
const fs = require("node:fs");
const os = require("node:os");
const path = require("node:path");
const net = require("node:net");
const {spawn, spawnSync} = require("node:child_process");
const {once} = require("node:events");
const {chromium} = require("playwright");

const capture = process.argv.includes("--screens");
const width = capture ? 1024 : 256, height = capture ? 576 : 144, fps = 12, frames = 9, segments = 2;
const frameCount = 1 + (frames - 1) * segments;
const modes = ["text-to-image", "image-to-image", "image-to-video", "video-to-video"];

async function localAddress() {
  const socket = net.createServer().listen(0, "127.0.0.1");
  await once(socket, "listening");
  const port = socket.address().port;
  await new Promise(resolve => socket.close(resolve));
  return "http://127.0.0.1:" + port;
}

function isolatedEnvironment(root) {
  const isolated = {TEMP:root, TMP:root, TMPDIR:root, HOME:root,
    USERPROFILE:root, APPDATA:root, LOCALAPPDATA:root};
  for (const key of ["PATH","SystemRoot","WINDIR","SystemDrive","LANG","LC_ALL"]) {
    if (process.env[key]) isolated[key] = process.env[key];
  }
  return isolated;
}

function startJava(root, origin, jar, java) {
  const child = spawn(java, ["-Djava.awt.headless=true", "-Dfile.encoding=UTF-8",
    "-Djava.io.tmpdir=" + root, "-Duser.home=" + root,
    "-Dtrinity.data=" + path.join(root, "data"), "-jar", jar,
    "--no-browser", "--port", new URL(origin).port], {
    windowsHide:true, cwd:root, env:isolatedEnvironment(root), stdio:["ignore","pipe","pipe"]
  });
  // Never probe a pre-existing application if another process claimed our port.
  const ready = new Promise((resolve, reject) => {
    const timeout = setTimeout(() => reject(new Error("Trinity startup timed out.")), 20000);
    let log = "";
    child.on("error", error => { clearTimeout(timeout); reject(error); });
    child.on("exit", code => {
      clearTimeout(timeout);
      reject(new Error("Trinity stopped before startup (exit " + code + "). Check the JAR and Java version."));
    });
    child.stderr.resume();
    child.stdout.setEncoding("utf8").on("data", chunk => {
      log = (log + chunk).slice(-4096);
      if (log.includes("Trinity is on " + origin + "/") && log.includes("Java 1.8.0_321 | 64-bit")) {
        clearTimeout(timeout);
        resolve();
      }
    });
  });
  return {child, ready};
}

// Check actual downloadable media independently of the job's timing and style metadata.
function verifyClips(jar, root, source, graded) {
  const tool = path.join(path.dirname(jar), "bin", process.platform === "win32" ? "ffmpeg.exe" : "ffmpeg");
  function decode(input, audio) {
    const output = audio ? ["-map","0:a:0","-ar","12000","-ac","1","-f","s16le"] :
      ["-map","0:v:0","-vf","scale=64:36:flags=area","-pix_fmt","rgb24","-f","rawvideo"];
    const result = spawnSync(tool, ["-nostdin","-v","error","-protocol_whitelist","pipe",
      "-f","mov","-i","pipe:0",...output,"pipe:1"], {
      cwd:root, env:isolatedEnvironment(root), windowsHide:true, input, timeout:15000, maxBuffer:1048576
    });
    if (result.error) throw result.error;
    assert.equal(result.status, 0, "Could not decode the downloaded MP4");
    return result.stdout;
  }
  const before = decode(source,false), after = decode(graded,false), stride = 64 * 36 * 3;
  assert.equal(before.length, frameCount * stride);
  assert.equal(after.length, before.length);
  assert.ok(!before.subarray(0,stride).equals(before.subarray(-stride)), "No motion between first and last frames");
  function colorSpread(frame) {
    let total = 0;
    for (let i = 0; i < frame.length; i += 3) {
      total += Math.abs(frame[i]-frame[i+1]) + Math.abs(frame[i+1]-frame[i+2]);
    }
    return total;
  }
  for (let start = 0; start < before.length; start += stride) {
    assert.ok(colorSpread(after.subarray(start,start+stride)) < .5 * colorSpread(before.subarray(start,start+stride)),
      "Noir should reduce color in each decoded frame");
  }

  // AAC may re-encode samples and append encoder padding. Compare the audible interval.
  const a = decode(source,true), b = decode(graded,true), count = Math.floor(12000 * frameCount / fps);
  assert.ok(Math.min(a.length,b.length) >= count * 2, "Short audio");
  let xx = 0, yy = 0, xy = 0;
  for (let i = 0; i < count * 2; i += 2) {
    const x = a.readInt16LE(i), y = b.readInt16LE(i);
    xx += x*x;
    yy += y*y;
    xy += x*y;
  }
  const similarity = xy / Math.sqrt(xx * yy);
  assert.ok(similarity > .95, "Source audio was not preserved");
  console.log("Decoded and verified all " + frameCount + " frames. Audio correlation " + similarity.toFixed(4));
}

async function exercise(context, origin, jar, root) {
  const blocked = [], errors = [], submissions = [], uploads = [];
  const previews = [];
  let subjectId, privateJobId, colorId;
  const colorLevels=[], exampleTransfers=[];
  let colorExampleIds, firstTarget, firstRevision, deleteTarget, deleteRevision;
  let polls = 0;
  // Choose Java before the deferred app script makes its first health request.
  // Fail closed if a future UI ever tries to call another service.
  await context.addInitScript(expected => {
    if (location.origin !== expected) return;
    localStorage.setItem("trinity.webSearch", "off");
    localStorage.setItem("trinity.rain", "off");
    document.addEventListener("readystatechange", () => {
      if (document.readyState === "interactive") document.getElementById("renderer").value = "java";
    });
  }, origin);
  await context.route("**/*", async route => {
    const req = route.request(), url = new URL(req.url()), name = url.pathname;
    if (url.origin === origin && !url.search) {
      if (req.method() === "GET") {
        if (name === "/api/jobs") polls++;
        if (["/","/style.css","/app.js","/landscape.svg","/api/java","/api/jobs","/api/profiles"].includes(name) ||
            /^\/api\/(results\/[a-f0-9]{32}\/0|projects\/[a-f0-9]{32}\.mnem|jobs\/[a-f0-9]{32})$/.test(name)) {
          return route.continue();
        }
      }
      if (req.method() === "POST" && req.headers()["x-trinity"] === "1") {
        if(deleteTarget && name==="/api/profiles/"+deleteTarget+"/delete" && req.headers()["content-type"]==="application/json") {
          assert.deepEqual(req.postDataJSON(),{revision:deleteRevision});
          return route.continue();
        }
        if (firstTarget && name==="/api/profiles/"+firstTarget.id+"/first" && req.headers()["content-type"]==="application/json") {
          assert.deepEqual(req.postDataJSON(),{revision:firstRevision});
          return route.continue();
        }
        if (privateJobId && name==="/api/jobs/"+privateJobId+"/example" && req.headers()["content-type"]==="application/json") {
          assert.deepEqual(req.postDataJSON(),{});
          exampleTransfers.push(privateJobId);
          return route.continue();
        }
        if (privateJobId && name==="/api/jobs/"+privateJobId+"/source" && req.headers()["content-type"]==="application/json") {
          assert.deepEqual(req.postDataJSON(),{});
          return route.continue();
        }
        if (subjectId && name === "/api/profiles/"+subjectId+"/rename" && req.headers()["content-type"] === "application/json") {
          assert.deepEqual(req.postDataJSON(),{revision:1,name:"Evening scene"});
          return route.continue();
        }
        if (subjectId && name === "/api/profiles/"+subjectId+"/settings" && req.headers()["content-type"] === "application/json") {
          assert.deepEqual(req.postDataJSON(),{revision:2,settings:{mode:modes[0],renderer:"java",width,height,seed:12346}});
          return route.continue();
        }
        if (subjectId && name === "/api/profiles/"+subjectId+"/preview" && req.headers()["content-type"] === "application/json") {
          const body = req.postDataJSON();
          assert.deepEqual(body,previews.length ? {width,height} : {width,height,seed:12345});
          previews.push(body);
          return route.continue();
        }
        if (colorId && name === "/api/profiles/"+colorId+"/variant" && req.headers()["content-type"] === "application/json") {
          const {name:label,settings}=req.postDataJSON();
          assert.equal(label,"Soft lakeside");
          assert.equal(settings.color_mix,0);
          for (const key of ["model","route","subject_redraw","source_profile","checkpoint"]) assert(!(key in settings));
          return route.continue();
        }
        if (colorId && name === "/api/profiles/"+colorId+"/preview" && req.headers()["content-type"] === "application/json") {
          const body=req.postDataJSON();
          assert.deepEqual(body,{color_mix:colorLevels.length ? 0 : 100});
          colorLevels.push(body.color_mix);
          return route.continue();
        }
        if (name === "/api/profiles" && req.headers()["content-type"] === "application/json") {
          const body = req.postDataJSON();
          if (body.settings.renderer==="java" && body.name==="Lakeside colors" && !body.training && body.examples.length===2) {
            colorExampleIds=body.examples;
            return route.continue();
          }
          if (body.settings.renderer === "java" && body.training === "subject" && body.examples.length === 2)
            return route.continue();
        }
        if (name === "/api/uploads" && /^(image\/png|video\/mp4)$/.test(req.headers()["content-type"])) {
          assert.equal(req.headers()["x-trinity-example"],uploads.length>=4 ? "1" : undefined);
          uploads.push(req.headers()["content-type"]);
          return route.continue();
        }
        if (name === "/api/jobs" && req.headers()["content-type"] === "application/json") {
          const spec = req.postDataJSON();
          if (spec.renderer === "java" && spec.mode === [...modes,modes[0],modes[1]][submissions.length] && !spec.ai_restyle) {
            submissions.push(spec);
            return route.continue();
          }
        }
      }
    }
    blocked.push(url.origin === origin ? name : "external");
    return route.abort();
  });
  const page = context.pages()[0] || await context.newPage();
  page.setDefaultTimeout(12000);
  page.on("pageerror", err => errors.push(err.message));
  const el = id => page.locator("#" + id);
  const posted = endpoint => page.waitForResponse(response =>
    response.url() === origin + "/api/" + endpoint && response.request().method() === "POST");

  async function settings() {
    if (!await el("advanced").evaluate(item => item.open)) await page.locator("#advanced summary").click();
    for (const [key,value] of Object.entries({width,height,seed:12345})) await el(key).fill(String(value));
  }

  async function screenshot(name) {
    if (!capture) return;
    const shots = path.join(__dirname, ".browser-shots");
    fs.mkdirSync(shots,{recursive:true});
    await page.mouse.move(1,1);
    await page.locator("#controls").evaluate(view => {view.scrollTop = 0;});
    await page.evaluate(() => document.fonts.ready);
    if (name === "animate") {
      await page.locator("#output video").evaluate(v => {v.currentTime = v.duration * .4;});
      await page.waitForFunction(() => {
        const v = document.querySelector("#output video");
        return !v.seeking && v.readyState >= 3;
      });
      // Allow Chromium's built-in buffering indicator to fade out.
      await page.waitForTimeout(800);
    }
    const visible = await page.locator("body").innerText();
    assert.doesNotMatch(visible, /[a-z]:[\\/]|\/Users\/|\/home\/|127\.0\.0\.1/i);
    await page.screenshot({path:path.join(shots,"live-" + name + ".png"),animations:"disabled",caret:"hide"});
  }

  async function download(button, extension) {
    const [file] = await Promise.all([page.waitForEvent("download"), el(button).click()]);
    assert.equal(path.extname(file.suggestedFilename()), "." + extension);
    assert.equal(await file.failure(), null);
    const bytes = fs.readFileSync(await file.path());
    assert.ok(bytes.length > 256, "Empty " + extension + " download");
    return bytes;
  }

  async function render(mode) {
    const [response] = await Promise.all([posted("jobs"), el("generate").click()]);
    assert.equal(response.status(), 202, mode + " submission");
    const accepted = await response.json(), id = accepted.id;
    assert.match(id, /^[0-9a-f]{32}$/);
    assert.equal(accepted.mode, mode);
    assert.match(accepted.status, /^(queued|checking|running|completed)$/);
    const row = page.locator('#jobs button[data-id="' + id + '"]');
    await row.locator(".completed,.failed,.cancelled").waitFor({state:"attached",timeout:60000});
    const job = await page.evaluate(async key => {
      const response = await fetch("/api/jobs/" + key, {cache:"no-store",credentials:"omit"});
      if (response.status !== 200) throw new Error("Job lookup failed");
      return response.json();
    }, id);
    assert.equal(job.status, "completed", mode + " failed. " + job.detail);
    assert.equal(job.id, id);
    assert.equal(job.renderer, mode === "video-to-video" ? "grade" : "java");
    assert.equal(job.results.length, 1);
    const isVideo = mode.endsWith("-video"), url = "/api/results/" + id + "/0";
    assert.equal(job.results[0].url, url);
    assert.equal(job.results[0].kind, isVideo ? "video" : "image");
    assert.equal(await row.getAttribute("aria-pressed"), "true");
    assert.equal(await el("preview").getAttribute("data-state"), "completed");
    assert.equal(await el("save").getAttribute("href"), url);
    assert.equal(await el("cancel").isVisible(), false);
    assert.equal(await el("save-project").isVisible(), !isVideo);
    const bytes = await download("save", isVideo ? "mp4" : "png");
    if (isVideo) {
      assert.equal(bytes.toString("ascii",4,8), "ftyp");
      assert.ok(bytes.includes("mp4a"), "AAC track missing");
      const v = job.video;
      assert.deepEqual([v.width,v.height,v.frames,v.fps], [width,height,frameCount,fps]);
      assert.ok(Math.abs(v.seconds - frameCount / fps) < .001);
      assert.equal(v.audio, mode === "image-to-video" ? "score" : "original");
      if (mode === "video-to-video") assert.equal(v.style, "Noir");
      const label = await el("result-meta").textContent();
      assert.ok(label.includes(v.audio) && label.includes(fps + ".0 fps") && label.includes(v.style));
      await page.waitForFunction(() => document.querySelector("#output video")?.readyState >= 1);
      const dimensions = await page.locator("#output video").evaluate(v => [v.videoWidth,v.videoHeight]);
      assert.deepEqual(dimensions,[width,height]);
    } else {
      assert.equal(bytes.subarray(0,8).toString("hex"), "89504e470d0a1a0a");
      assert.deepEqual([bytes.readUInt32BE(16),bytes.readUInt32BE(20)],[width,height]);
      await page.locator("#output img").evaluate(img => img.decode());
      const project = JSON.parse((await download("save-project", "mnem")).toString("utf8"));
      assert.equal(project.format, "mnemosyne-project");
      assert.deepEqual([project.width,project.height],[width,height]);
      const result = project.layers[project.active];
      assert.ok(result.visible && result.png.startsWith("data:image/png;base64,"));
      assert.ok(Buffer.from(result.png.split(",")[1],"base64").equals(bytes));
    }
    console.log(mode, accepted.status, "->", job.status, bytes.length, "bytes",
      isVideo ? frameCount + " frames / " + job.video.audio : "PNG + Mnemosyne");
    return {row,bytes,job};
  }

  await page.goto(origin + "/");
  await el("connection-label").filter({hasText:"Java ready"}).waitFor();
  assert.equal(await el("renderer").inputValue(), "java");
  assert.equal(await el("web-enabled").isChecked(), false);
  await el("prompt").fill("A blue whale in space");
  await el("scene-label").filter({hasText:"Whale in space"}).waitFor();
  await el("prompt").fill("City without space");
  assert.match(await el("scene-label").textContent(),/City skyline/);
  assert.equal(submissions.length,0);
  await el("prompt").fill("Moonlight on a mountain lake, pine forest and a starry blue sky");
  await settings();
  const original = await render(modes[0]);
  await el("recipe-open").click();
  assert(await el("recipe-load").isHidden());
  assert.match(await el("recipe-fields").innerText(),/12345/);
  await el("recipe-close").click();
  await screenshot("create");

  await el("edit-image").click();
  await page.locator("#file-preview img").evaluate(img => img.decode());
  await el("prompt").fill("Vivid cyan shadows and warm vintage highlights");
  await settings();
  await el("strength").fill("0.65");
  await el("filter").selectOption("emboss");
  await el("filter-amount").fill("25");
  const edit = await render(modes[1]);
  await screenshot("edit");
  assert.equal(submissions[1].filter, "emboss");
  assert.equal(submissions[1].strength, .65);
  assert.ok(!edit.bytes.equals(original.bytes), "Edit did not change picture");

  await el("animate-image").click();
  await page.locator('input[value="image-to-video"]:checked').waitFor({state:"attached"});
  await page.locator("#file-preview img").evaluate(img => img.decode());
  await el("prompt").fill("Slow zoom with drifting fireflies");
  await settings();
  await el("frames").fill(String(frames));
  await el("fps").fill(String(fps));
  await el("segments").fill(String(segments));
  await el("sound").selectOption("score");
  const movie = await render(modes[2]);
  await screenshot("animate");

  await page.locator('input[value="video-to-video"] + span').click();
  await page.locator("#grades button").filter({hasText:"Noir"}).click();
  await el("generate").click();
  assert.match(await el("error").textContent(), /Choose a source video first/i);
  await el("source").setInputFiles({name:"invalid.mp4",mimeType:"video/mp4",buffer:Buffer.alloc(64)});
  await el("error").filter({hasText:"Preview unavailable"}).waitFor();
  const [rejected] = await Promise.all([posted("uploads"),el("generate").click()]);
  assert.equal(rejected.status(), 415);
  const reason = (await rejected.json()).error;
  assert.ok(reason);
  await el("error").filter({hasText:reason}).waitFor();
  assert.equal(submissions.length, 3, "Invalid upload must not start a render");

  await el("source").setInputFiles({name:"animation.mp4",mimeType:"video/mp4",buffer:movie.bytes});
  await el("sound").selectOption("original");
  await el("amount").fill("0.85");
  const graded = await render(modes[3]);
  assert.equal(submissions[3].strength, .85);
  assert.ok(!graded.bytes.equals(movie.bytes), "Grade did not change movie");
  verifyClips(jar,root,movie.bytes,graded.bytes);
  assert.equal(await el("error").isVisible(),false);
  const playingVideo=await page.locator("#output video").elementHandle();
  await page.keyboard.press("Alt+j");
  await el("history-filter").fill("completed MOUNTAÍN java "+width+"x"+height);
  const filtered=page.locator("#jobs button:visible");
  assert.equal(await filtered.count(),1);
  assert.equal(await filtered.getAttribute("data-id"),original.job.id);
  assert(await playingVideo.evaluate(video=>video.isConnected));
  await el("history-filter").fill("outside the session");
  assert(await el("history-none").isVisible());
  assert(await playingVideo.evaluate(video=>video.isConnected));
  await el("history-filter").press("Escape");
  assert.equal(await filtered.count(),4);
  assert(await playingVideo.evaluate(video=>video.isConnected));

  // Confirm that the original result can still be retrieved from session history.
  await page.reload();
  await original.row.click();
  assert.ok(original.bytes.equals(await download("save","png")));
  assert.equal(await page.locator("#jobs button").count(), 4);
  assert.deepEqual(submissions.map(job => job.mode), modes);
  assert.deepEqual(uploads, ["image/png","image/png","video/mp4","video/mp4"]);
  assert.ok(polls >= 4);

  // Learn from the two synthetic stills, reload and sample the private profile.
  await page.locator('input[value="text-to-image"] + span').click();
  await el("connection-label").filter({hasText:"Java ready"}).waitFor();
  await settings();
  const openProfiles = async () => {
    await el("profiles-open").click();
    await el("profile-status").filter({hasText:"Using a profile"}).waitFor();
  };
  await openProfiles();
  await el("train-subject").check();
  await el("profile-name").fill("Test scene");
  const pickImage = (name, image) => el("profile-examples").setInputFiles({
    name, mimeType:"image/png", buffer:image.bytes
  });
  const selectedImages=el("example-list").locator("li");
  await pickImage("generated-0.png",original);
  await selectedImages.first().waitFor();
  await pickImage("generated-1.png",edit);
  await selectedImages.nth(1).waitFor();
  await el("training-open").click();
  await el("training-help").waitFor();
  await screenshot("training-guide");
  await el("training-back").click();
  assert.equal(await el("profile-name").inputValue(),"Test scene");
  assert.equal(await selectedImages.count(),2);
  assert(await el("train-subject").isChecked());
  assert.equal(uploads.length,4);
  await selectedImages.nth(1).getByRole("button",{name:/Make first/}).click();
  assert.match(await selectedImages.first().textContent(),/generated-1/);
  await selectedImages.nth(1).getByRole("button",{name:/Make first/}).click();
  assert.match(await selectedImages.first().textContent(),/generated-0/);
  page.once("dialog",dialog => dialog.accept());
  const [saved] = await Promise.all([posted("profiles"),el("profile-save").click()]);
  assert.ok(saved.ok(), "Subject training failed at the loopback service");
  const summary = (await saved.json()).profiles[0];
  assert.match(summary.id,/^[a-f0-9]{32}$/);
  subjectId=summary.id;
  assert.equal(summary.training,"subject");
  assert.equal(summary.guide_width,120);
  assert.ok(Number.isInteger(summary.guide_height) && summary.guide_height>=30 && summary.guide_height<120);
  assert.equal(summary.examples,2);
  assert.ok(!("subject" in summary) && !("appearance" in summary));
  await el("profile-status").filter({hasText:"Profile saved"}).waitFor();
  await page.reload();
  await el("connection-label").filter({hasText:"Java ready"}).waitFor();
  await openProfiles();
  await el("profile-filter").fill("SCÈNE "+width+" × "+height+" java subject");
  assert.equal(await el("profile-list").inputValue(),subjectId);
  assert.equal(await el("profile-list").locator("option").count(),1);
  await el("profile-rename").click();
  await el("rename-name").fill("Evening scene");
  const [renamed]=await Promise.all([posted("profiles/"+subjectId+"/rename"),el("rename-submit").click()]);
  assert.ok(renamed.ok(),"Renaming the trained subject failed");
  const updated=await renamed.json();
  assert.equal(updated.revision,2);
  assert.deepEqual(updated.profiles,[{...summary,name:"Evening scene"}]);
  await el("rename-dialog").waitFor({state:"hidden"});
  assert.equal(await el("profile-filter").inputValue(),"SCÈNE "+width+" × "+height+" java subject");
  assert.equal(await el("profile-list").inputValue(),subjectId);
  await el("profile-use").click();
  await el("profiles").waitFor({state:"hidden"});
  assert.ok(await el("prompt").isDisabled());
  assert(await el("scene-notice").isHidden());
  if (!await el("advanced").evaluate(d=>d.open)) await el("advanced").locator("summary").click();
  await el("height").fill(String(width));
  const framingCrop=Math.round(100*(1-summary.guide_height/summary.guide_width));
  assert((await el("framing-note").textContent()).includes(framingCrop+"%"));
  await el("match-framing").click();
  assert.equal(await el("width").inputValue(),String(width));
  assert.equal(await el("height").inputValue(),String(Math.round(width*summary.guide_height/120/8)*8));
  await el("height").fill(String(height));
  assert(await el("framing").isHidden());
  assert.equal(previews.length,0);
  async function previewGuide() {
    const [response]=await Promise.all([posted("profiles/"+subjectId+"/preview"),el("guide-open").click()]);
    assert.ok(response.ok(),"Preview failed at the loopback service");
    const reply=await response.json();
    assert.deepEqual([reply.width,reply.height],[width,height]);
    assert.ok(Number.isInteger(reply.seed) && reply.seed>=0 && reply.seed<=2147483647);
    const png=Buffer.from(reply.png,"base64");
    assert.equal(png.subarray(0,8).toString("hex"),"89504e470d0a1a0a");
    const pw=png.readUInt32BE(16), ph=png.readUInt32BE(20);
    assert.ok(Math.max(pw,ph)<=480 && Math.abs(pw*height-ph*width)<=Math.max(width,height));
    await el("guide-image").waitFor({state:"visible"});
    assert.deepEqual(await el("guide-image").evaluate(img=>[img.naturalWidth,img.naturalHeight]),[pw,ph]);
    assert.equal(await el("guide-use").isEnabled(),true);
    assert.equal(submissions.length,4);
    assert.equal(await page.locator("#jobs button").count(),4);
    return reply.seed;
  }
  assert.equal(await previewGuide(),12345);
  await screenshot("private-guide");
  await page.keyboard.press("Escape");
  assert.equal(await el("guide-image").getAttribute("src"),null);
  assert.equal(await el("seed").inputValue(),"12345");
  if (!await el("advanced").evaluate(d=>d.open)) await el("advanced").locator("summary").click();
  await el("seed").fill("12346");
  await openProfiles();
  await el("profile-update").click();
  await el("settings-review").waitFor();
  assert.match(await el("update-changes").innerText(),/12346/);
  await screenshot("update-settings");
  const [change] = await Promise.all([posted("profiles/"+subjectId+"/settings"),el("update-confirm").click()]);
  assert.ok(change.ok(),"Updating subject settings failed");
  const updatedSettings=await change.json();
  assert.equal(updatedSettings.revision,3);
  assert.deepEqual(updatedSettings.profiles,[{...updated.profiles[0],settings:{...summary.settings,seed:12346}}]);
  await el("profile-status").filter({hasText:"Updated settings"}).waitFor();
  await el("profiles-close").click();
  await el("seed").fill("54");
  await openProfiles();
  await el("profile-use").click();
  await el("profiles").waitFor({state:"hidden"});
  assert.equal(await el("seed").inputValue(),"12346");
  assert.equal(previews.length,1);
  if (!await el("advanced").evaluate(d=>d.open)) await el("advanced").locator("summary").click();
  await el("seed").fill("");
  const chosenSeed=await previewGuide();
  assert.equal(await el("seed").inputValue(),"");
  await el("guide-use").click();
  assert.equal(await el("seed").inputValue(),String(chosenSeed));
  assert.equal(await el("guide-image").getAttribute("src"),null);
  assert.equal(previews.length,2);
  const variation = await render(modes[0]);
  assert.equal(submissions[4].seed,chosenSeed);
  assert.equal(submissions[4].profile_id,summary.id);
  assert.ok(!("prompt" in submissions[4]));
  assert.ok(!variation.bytes.equals(original.bytes) && !variation.bytes.equals(edit.bytes));
  assert.equal(await el("result-description").textContent(), "Subject variation");
  assert.equal(variation.job.private_source,true);
  assert.equal(variation.job.profile_id,subjectId);
  assert.equal(variation.job.training,"subject");
  assert.equal(variation.job.recipe.seed,chosenSeed);
  const existingReads=[uploads.length,previews.length,submissions.length];
  await el("seed").fill(String(chosenSeed===9876 ? 1234 : 9876));
  await el("recipe-open").click();
  assert(await el("recipe-private").isVisible());
  assert.equal(await el("recipe-training").textContent(),"Subject guide");
  assert.ok((await el("recipe-fields").innerText()).includes(String(chosenSeed)));
  await screenshot("subject-settings");
  await el("recipe-load").click();
  await el("recipe-review").waitFor({state:"hidden"});
  assert.equal(await el("seed").inputValue(),String(chosenSeed));
  assert.equal(await el("profile-active").textContent(),"Evening scene");
  assert.deepEqual([uploads.length,previews.length,submissions.length],existingReads);
  privateJobId=variation.job.id;
  await el("edit-image").click();
  await el("private-note").waitFor();
  assert(await page.locator('#renderer option[value="comfy"]').evaluate(el=>el.disabled));
  await el("prompt").fill("Monochrome");
  await settings();
  const [copied,privateEdit]=await Promise.all([posted("jobs/"+privateJobId+"/source"),render(modes[1])]);
  assert(copied.ok());
  const linked=await copied.json();
  assert.equal(linked.private_source,true);
  assert.equal(submissions[5].input_id,linked.id);
  assert.equal(privateEdit.job.private_source,true);
  await el("recipe-open").click();
  assert(await el("recipe-load").isHidden());
  assert(await el("recipe-private").isVisible());
  await el("recipe-close").click();
  assert.deepEqual(uploads.slice(4),["image/png","image/png"]);
  await page.locator('input[value="text-to-image"] + span').click();
  await settings();
  await openProfiles();
  await el("profile-name").fill("Lakeside colors");
  await el("profile-examples").setInputFiles({name:"generated-color.png",mimeType:"image/png",buffer:original.bytes});
  await el("example-count").filter({hasText:"1 / 12"}).waitFor();
  await el("recent-examples").locator("summary").press("Enter");
  await el("recent-grid").locator('button[data-job="'+privateJobId+'"]').click();
  await el("example-count").filter({hasText:"2 / 12"}).waitFor();
  await selectedImages.nth(1).getByRole("button",{name:/Make first/}).click();
  assert.match(await selectedImages.first().textContent(),/Private/);
  page.once("dialog",dialog=>dialog.dismiss());
  await el("profile-save").click();
  assert.deepEqual(exampleTransfers,[]);
  assert.equal(uploads.length,6);
  await screenshot("recent-training");
  page.once("dialog",dialog=>dialog.accept());
  const [colorsSaved,transferred,imageFile]=await Promise.all([posted("profiles"),
    posted("jobs/"+privateJobId+"/example"),posted("uploads"),el("profile-save").click()]);
  assert.ok(colorsSaved.ok(),"Color training failed at the loopback service");
  assert.ok(transferred.ok() && imageFile.ok());
  assert.deepEqual(exampleTransfers,[privateJobId]);
  assert.deepEqual(colorExampleIds,[(await transferred.json()).id,(await imageFile.json()).id]);
  assert.equal(uploads.length,7);
  const colorProfile=(await colorsSaved.json()).profiles.find(row=>row.name==="Lakeside colors");
  assert.equal(colorProfile.training,"color");
  assert.equal(colorProfile.examples,2);
  colorId=colorProfile.id;
  await el("profile-status").filter({hasText:"Profile saved"}).waitFor();
  await el("profile-use").click();
  await el("profiles").waitFor({state:"hidden"});
  assert.deepEqual(colorLevels,[]);
  const renderedCount=submissions.length, uploadCount=uploads.length;
  async function verifySample(level,action) {
    const [response]=await Promise.all([posted("profiles/"+colorId+"/preview"),action()]);
    assert.ok(response.ok(),"The color preview request failed");
    const data=await response.json();
    assert.deepEqual([data.width,data.height,data.color_mix],[384,240,level]);
    await el("colors-applied").filter({hasText:"· "+level+"%"}).waitFor();
    for (const id of ["colors-before","colors-after"])
      assert.deepEqual(await el(id).evaluate(img=>[img.naturalWidth,img.naturalHeight]),[384,240]);
    const samePixels=await page.evaluate(()=>{
      const canvas=document.createElement("canvas");
      canvas.width=384;canvas.height=240;
      const ctx=canvas.getContext("2d",{willReadFrequently:true});
      const pixels=id=>{
        ctx.clearRect(0,0,384,240);
        ctx.drawImage(document.getElementById(id),0,0);
        return ctx.getImageData(0,0,384,240).data;
      };
      const a=pixels("colors-before"), b=pixels("colors-after");
      return a.every((value,index)=>value===b[index]);
    });
    assert.equal(samePixels,level===0);
  }
  await verifySample(100,()=>el("colors-open").click());
  await screenshot("color-preview");
  await verifySample(0,()=>el("colors-level").press("Home"));
  assert.equal(await el("color-mix").inputValue(),"100");
  await el("colors-use").click();
  assert.equal(await el("color-mix").inputValue(),"0");
  assert.deepEqual([submissions.length,uploads.length],[renderedCount,uploadCount]);
  assert.deepEqual(colorLevels,[100,0]);
  await openProfiles();
  await el("profile-name").fill("Soft lakeside");
  await el("profile-variant").click();
  await el("variant-review").waitFor();
  assert(await el("variant-confirm").isDisabled());
  await el("variant-consent").check();
  const [created]=await Promise.all([posted("profiles/"+colorId+"/variant"),el("variant-confirm").click()]);
  assert.ok(created.ok(),"The trained variation failed to save");
  const afterSave=await created.json(), variationProfile=afterSave.profiles.find(p=>p.name==="Soft lakeside");
  assert.deepEqual(afterSave.profiles.find(p=>p.id===colorId),colorProfile);
  assert.notEqual(variationProfile.id,colorId);
  assert.equal(variationProfile.training,"color");
  assert.equal(variationProfile.settings.color_mix,0);
  assert.equal(variationProfile.settings.model,colorProfile.settings.model);
  assert.equal(variationProfile.examples,colorProfile.examples);
  await el("profile-status").filter({hasText:"Variation saved"}).waitFor();
  assert.equal(await el("profile-active").textContent(),colorProfile.name);
  firstTarget=afterSave.profiles.slice(1).find(row=>row.id!==colorId);
  firstRevision=afterSave.revision;
  await el("profile-filter").fill(firstTarget.name);
  await el("profile-list").selectOption(firstTarget.id);
  await el("profile-name").fill("Keep this draft");
  await el("recent-examples").locator("summary").click();
  await el("recent-grid").locator('button[data-job="'+privateJobId+'"]').click();
  await el("example-count").filter({hasText:"1 / 12"}).waitFor();
  const [moved]=await Promise.all([posted("profiles/"+firstTarget.id+"/first"),el("profile-first").click()]);
  assert.ok(moved.ok(),"Moving the saved profile failed");
  const newOrder=await moved.json();
  assert.equal(newOrder.revision,firstRevision+1);
  assert.deepEqual(newOrder.profiles,[firstTarget,...afterSave.profiles.filter(row=>row.id!==firstTarget.id)]);
  await el("profile-status").filter({hasText:"to the top of all saved profiles"}).waitFor();
  assert(await el("profile-first").isDisabled());
  assert.equal(await el("profile-filter").inputValue(),firstTarget.name);
  assert.equal(await el("profile-list").inputValue(),firstTarget.id);
  assert.equal(await el("profile-active").textContent(),colorProfile.name);
  assert.equal(await el("profile-name").inputValue(),"Keep this draft");
  assert.equal(await selectedImages.count(),1);
  assert.deepEqual(exampleTransfers,[privateJobId]);
  await el("profile-clear").click();
  await el("profile-name").fill("");
  await el("profile-filter").fill("");
  await el("profile-refresh").click();
  await el("profile-status").filter({hasText:"Using a profile"}).waitFor();
  assert.deepEqual(await el("profile-list").locator("option").allTextContents(),newOrder.profiles.map(row=>row.name));
  await screenshot("profile-order");
  await el("profile-list").selectOption(variationProfile.id);
  await el("profile-use").click();
  await el("profiles").waitFor({state:"hidden"});
  assert.equal(await el("color-mix").inputValue(),"0");
  assert.deepEqual([submissions.length,uploads.length],[renderedCount,uploadCount]);
  await openProfiles();
  deleteTarget=variationProfile.id;
  deleteRevision=newOrder.revision;
  assert.equal(await el("profile-list").inputValue(),deleteTarget);
  await el("profile-name").fill("Preserved draft");
  await el("recent-examples").locator("summary").click();
  await el("recent-grid").locator('button[data-job="'+privateJobId+'"]').click();
  await el("example-count").filter({hasText:"1 / 12"}).waitFor();
  page.once("dialog",dialog=>{
    assert.match(dialog.message(),/detach the active profile/);
    return dialog.accept();
  });
  const [removed]=await Promise.all([posted("profiles/"+deleteTarget+"/delete"),el("profile-delete").click()]);
  assert.ok(removed.ok());
  assert.deepEqual((await removed.json()).profiles,newOrder.profiles.filter(row=>row.id!==deleteTarget));
  await el("profile-status").filter({hasText:"deleted and detached"}).waitFor();
  assert(await el("profile-bar").isHidden());
  assert.equal(await el("renderer").inputValue(),"java");
  assert.equal(await el("profile-name").inputValue(),"Preserved draft");
  assert.equal(await selectedImages.count(),1);
  assert.deepEqual(exampleTransfers,[privateJobId]);
  assert.deepEqual([submissions.length,uploads.length],[renderedCount,uploadCount]);
  console.log("Color previews, independent variation, profile ordering and active profile deletion passed.");
  console.log("Browser training, private summaries, reselect after reload, profile settings, guide previews and seeded subject generation passed.");
  assert.deepEqual(blocked, []);
  assert.deepEqual(errors, []);
  console.log("PASS: source validation, HTTP 415 recovery, session history, original retained, " + polls + " job polls.");
}

async function main() {
  const args = process.argv.slice(2).filter(arg => arg !== "--screens");
  if (!args[0]) throw new Error("Specify a Trinity release JAR and optionally the Java 8u321 executable.");
  const jar = path.resolve(args[0]), java = args[1] ? path.resolve(args[1]) : "java";
  assert.ok(fs.statSync(jar).isFile(), "Trinity JAR not found.");
  const origin = await localAddress();
  const tmp = path.resolve(os.tmpdir());
  const root = fs.mkdtempSync(path.join(tmp, "trinity-browser-"));
  let service, context;
  try {
    service = startJava(root,origin,jar,java);
    await service.ready;
    const channel = process.env.TRINITY_BROWSER || (process.platform === "win32" ? "chrome" : undefined);
    context = await chromium.launchPersistentContext(path.join(root,"profile"), {
      channel, headless:true, viewport:{width:1600,height:960}, reducedMotion:"reduce",
      acceptDownloads:true, downloadsPath:path.join(root,"downloads"), serviceWorkers:"block",
      args:["--disable-background-networking","--disable-component-update","--disable-gpu",
        "--disable-sync","--no-first-run","--host-resolver-rules=MAP * ~NOTFOUND, EXCLUDE 127.0.0.1",
        "--proxy-server=http://127.0.0.1:1","--proxy-bypass-list=127.0.0.1"]
    });
    await exercise(context,origin,jar,root);
  } finally {
    try {
      if (context) await context.close();
    } finally {
      const child = service?.child;
      if (child?.pid && child.exitCode === null && child.signalCode === null) {
        const exited = once(child, "exit");
        child.kill();
        await exited;
      }
      assert.equal(path.dirname(root), tmp);
      assert.match(path.basename(root), /^trinity-browser-[A-Za-z0-9]+$/);
      fs.rmSync(root, {recursive:true, force:true, maxRetries:10, retryDelay:150});
    }
  }
}

main().catch(err => { console.error(err.message); process.exitCode=1; });
