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
        if (["/","/style.css","/app.js","/landscape.svg","/api/java","/api/jobs"].includes(name) ||
            /^\/api\/(results\/[a-f0-9]{32}\/0|projects\/[a-f0-9]{32}\.mnem|jobs\/[a-f0-9]{32})$/.test(name)) {
          return route.continue();
        }
      }
      if (req.method() === "POST" && req.headers()["x-trinity"] === "1") {
        if (name === "/api/uploads" && /^(image\/png|video\/mp4)$/.test(req.headers()["content-type"])) {
          uploads.push(req.headers()["content-type"]);
          return route.continue();
        }
        if (name === "/api/jobs" && req.headers()["content-type"] === "application/json") {
          const spec = req.postDataJSON();
          if (spec.renderer === "java" && spec.mode === modes[submissions.length] && !spec.ai_restyle) {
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
    return {row,bytes};
  }

  await page.goto(origin + "/");
  await el("connection-label").filter({hasText:"Java ready"}).waitFor();
  assert.equal(await el("renderer").inputValue(), "java");
  assert.equal(await el("web-enabled").isChecked(), false);
  await el("prompt").fill("Moonlight on a mountain lake, pine forest and a starry blue sky");
  await settings();
  const original = await render(modes[0]);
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

  // Confirm that the original result can still be retrieved from session history.
  await page.reload();
  await original.row.click();
  assert.ok(original.bytes.equals(await download("save","png")));
  assert.equal(await page.locator("#jobs button").count(), 4);
  assert.deepEqual(submissions.map(job => job.mode), modes);
  assert.deepEqual(uploads, ["image/png","image/png","video/mp4","video/mp4"]);
  assert.ok(polls >= 4);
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
