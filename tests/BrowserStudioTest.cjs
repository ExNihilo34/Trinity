"use strict";

/**
 * Optional UI regression test. Run with Node and an installed Playwright package.
 * node tests/BrowserStudioTest.cjs [--screens] [--quick]
 * All browser requests are intercepted in an isolated, offline context. No Trinity
 * server, model, saved profile, outside website, or user media participates.
 */
const assert = require("node:assert/strict");
const fs = require("node:fs");
const path = require("node:path");
const {chromium} = require("playwright");
const web = path.resolve(__dirname, "../web");
const shots = path.resolve(__dirname, ".browser-shots");
const capture = process.argv.includes("--screens");
const quick = process.argv.includes("--quick");
const origin = "http://127.0.0.1:18791";
const modes = ["text-to-image","image-to-image","image-to-video","video-to-video"];
const descriptions = [
  "Describe the subject, setting and lighting. Start with a 512 × 512 image.",
  "Keep strength low to preserve the original. Increase it to redraw more of the image.",
  "SD 1.5 redraws the still once. Java adds motion such as a slow zoom or pan left.",
  "Grade the complete video. Try Matrix blue, Noir, Amber, Cinema, Vivid or Natural."
];
function fixtureEngine(renderer, unavailable) {
  const available = !unavailable || renderer !== "local";
  const detail = available ? "Local renderer" : "Run Install Local AI v2.15.0.cmd in the Trinity folder to install or verify SD 1.5.";
  return {
    version:"2.15.0", disk_free_mb:150297,
    engine:{online:available,detail,device:"Test device",ram_free_mb:11687,vram_free_mb:6295,
      checkpoints:renderer === "comfy" ? ["test.safetensors"] : []},
    workflows:modes.map((mode,i)=> ({
      mode, ready:available, configured:available, blocked:!available, ai_restyle:i===3,
      detail:available ? descriptions[i] : detail,
      defaults:{width:512,height:i>1?320:512,cfg:7,steps:16,frames:9,fps:12,strength:.5}
    }))
  };
}
async function main() {
  if (capture) fs.mkdirSync(shots,{recursive:true});
  const channel = process.env.TRINITY_BROWSER || (process.platform === "win32" ? "chrome" : undefined);
  const browser = await chromium.launch({channel,headless:true,args:["--disable-background-networking","--disable-gpu"]});
  try {
    const context = await browser.newContext({viewport:{width:1440,height:900},deviceScaleFactor:1,
        serviceWorkers:"block",offline:true,reducedMotion:"reduce"});
    const page = await context.newPage();
    page.setDefaultTimeout(4500);
    const failures = [];
    let fixture, jobs = [], unavailable = false, offline = false, rejectJob = false, failSearch = false, nextId = 17;
    const submissions = [], searches = [], uploads = [];
    const responses = {"/":"text/html","/app.js":"application/javascript","/style.css":"text/css","/landscape.svg":"image/svg+xml"};
    const csp = "default-src 'self'; connect-src 'self'; style-src 'self' 'unsafe-inline'; img-src 'self' blob: data:; media-src 'self' blob: data:; frame-src 'self' blob:; object-src 'none'; frame-ancestors 'none'; base-uri 'none'; form-action 'self'";
    const fixedId = () => (nextId++).toString(16).padStart(32,"0");
    page.on("pageerror", err => {failures.push(err.message); console.error("Page error",err.message);});
    page.on("console",msg=>{if(msg.type()==="error" && !msg.text().includes("Failed to load resource")) failures.push(msg.text());});
    await context.route("**/*",async route => {
      const req = route.request(), url = new URL(req.url()), name=url.pathname;
      const json = (body,status=200)=>route.fulfill({json:body,status});
      if (url.origin !== origin) {failures.push("Off-site request blocked");return route.abort();}
      if (responses[name]) return route.fulfill({
        path:path.join(web,name==="/" ? "index.html":name.slice(1)),
        contentType:responses[name]+"; charset=utf-8",
        headers:{"Content-Security-Policy":csp,"Cache-Control":"no-store"}
      });
      if (offline) return route.abort();
      if (name==="/api/local" || name==="/api/java" || name==="/api/health")
        return json(fixtureEngine(name==="/api/health"?"comfy":name.slice(5),unavailable));
      if (req.method()==="POST" && req.headers()["x-trinity"]!=="1") failures.push("Missing X-Trinity");
      if (name==="/api/jobs" && req.method()==="GET") return json({jobs});
      if (/^\/api\/jobs\/[a-f0-9]{32}\/source$/.test(name)) {
        assert.equal(req.method(),"POST");
        assert.deepEqual(req.postDataJSON(),{});
        assert(jobs.some(job=>job.id===name.split("/")[3] && job.status==="completed"));
        return json({id:fixedId(),kind:"image"},201);
      }
      if (name==="/api/uploads") {
        uploads.push({type:req.headers()["content-type"],data:req.postDataBuffer()});
        return json({id:fixedId()},201);
      }
      if (name==="/api/jobs" && req.method()==="POST") {
        const spec=req.postDataJSON();
        submissions.push(spec);
        if (rejectJob) return json({error:"The test renderer could not open this image."},422);
        const id=fixedId();
        const job = {id,status:"queued",mode:spec.mode,detail:"Waiting for a free render slot.",renderer:spec.renderer,
                     prompt:spec.prompt,seed:spec.seed??54031,created_at:new Date().toISOString(),results:[]};
        jobs.unshift(job);
        return json(job,202);
      }
      if (/^\/api\/jobs\/[a-f0-9]{32}\/cancel$/.test(name)) {
        const job=jobs.find(item=>item.id===name.split("/")[3]);
        Object.assign(job,{status:"cancelled",detail:"Cancelled before rendering."});
        return json(job);
      }
      if (name==="/api/references/search") {
        searches.push(req.postDataJSON());
        return failSearch?json({error:"Search unavailable."},502):json({
          results:[{id:fixedId(),title:"<b>Example</b>",artist:"Studio test",license:"Test fixture",
          source:"https://commons.wikimedia.org/wiki/File:Example.jpg"}]});
      }
      if (name==="/api/references/preview" || /^\/api\/results\/[a-f0-9]{32}\/0$/.test(name)) {
        return route.fulfill({body:fixture,contentType:"image/png"});
      }
      failures.push("Unexpected request "+name);
      return route.abort();
    });
    const el = id => page.locator("#"+id);
    const shot = async name => {
      if (capture) await page.screenshot({path:path.join(shots,name+".png"),animations:"disabled"});
    };
    async function checkLayout(name) {
      const overflow=await page.evaluate(()=>{
        const rect=id=>document.getElementById(id).getBoundingClientRect();
        const widths=[document.documentElement.scrollWidth-innerWidth,rect("editor").right-innerWidth,rect("preview").right-innerWidth];
        return Math.max(...widths);
      });
      assert(overflow<=1,name+" horizontal overflow "+overflow);
      await shot(name);
    }
    const resize=async(width,height,name)=>{await page.setViewportSize({width,height});await checkLayout(name);};
    const render = async(status = "completed")=>{
      const job=jobs[0];
      job.status=status;
      job.detail=status==="completed"?"Saved a new picture.":status==="running"?"Checking the local renderer…":"The selected model is unavailable.";
      if (status==="completed")job.results=[{kind:"image",filename:"test.png",url:"/api/results/"+job.id+"/0"}];
      await page.evaluate(()=>poll());
      if(status==="completed") await page.locator("#output img").evaluate(img=>img.decode());
    };
    const pick = i => page.locator(".modes label").nth(i).click();
    await page.goto(origin+"/");
    await el("connection-label").filter({hasText:"installed"}).waitFor();
    await page.waitForLoadState("networkidle");
    assert.deepEqual(failures,[]);
    await checkLayout("desktop");
    await resize(1280,720,"short");
    await resize(1024,768,"small");
    await resize(390,844,"phone");
    await resize(320,640,"narrow");
    await resize(3440,1440,"ultrawide");
    await page.reload();
    await el("connection-label").filter({hasText:"installed"}).waitFor();
    assert(await el("advanced").evaluate(e=>e.open));
    assert.equal(await el("controls").evaluate(e=>e.scrollTop),0);
    await shot("wide-start");
    await page.setViewportSize({width:1536,height:864});
    await page.reload();
    await el("connection-label").filter({hasText:"installed"}).waitFor();
    await resize(1536,864,"studio");
    // Reuse our own virtual app's empty-state artwork as an in-memory synthetic PNG.
    fixture=await el("stage").screenshot({animations:"disabled",style:"#feature { display:none; }"});
    if(quick) { console.log("Layouts passed");return; }
    // Keyboard and motion controls work in a real Chromium renderer.
    assert.equal(await el("matrix").isVisible(),false);
    await el("motion").click();
    await page.waitForTimeout(450);
    assert(await el("matrix").isVisible());
    await shot("motion");
    await el("motion").click();
    await el("shortcuts").click();
    assert(await el("keys").isVisible());
    await page.keyboard.press("Escape");
    await el("keys").waitFor({state:"hidden"});
    await el("health").locator("summary").click();
    assert(await el("refresh").isVisible());
    await page.keyboard.press("Escape");
    await el("expand").click();
    assert.equal(await el("expand").getAttribute("aria-pressed"),"true");
    await page.keyboard.press("Escape");
    await page.keyboard.press("Alt+Enter");
    assert.equal(await el("expand").getAttribute("aria-pressed"),"true");
    await page.keyboard.press("Escape");
    await page.keyboard.press("Alt+p");
    assert(await el("prompt").evaluate(input=>input===document.activeElement));
    await el("feature-use").click();
    assert((await el("prompt").inputValue()).includes("triangle"));
    await el("clear").click();
    await page.locator(".idea").nth(1).click();
    assert((await el("prompt").inputValue()).includes("forest"));
    assert.equal(searches.length,0);
    await el("prompt").fill("alpine dawn");
    await el("prompt").press("Control+Enter");
    await el("ref-list").locator("button").waitFor();
    assert.deepEqual(searches,[{query:"alpine dawn"}]);
    assert.equal(await page.locator("#ref-list b").count(),0);
    await el("ref-list").locator("button").click();
    await el("ref-image").waitFor();
    await shot("web-preview");
    await el("ref-cancel").click();
    await page.locator("#generate:enabled").waitFor();
    assert.equal(submissions.length,0);
    await el("prompt").fill("riverside");
    failSearch=true;
    await el("generate").click();
    await el("ref-status").filter({hasText:"unavailable"}).waitFor();
    await el("ref-skip").click();
    await el("cancel").waitFor();
    assert.equal(submissions[0].mode,"text-to-image");
    assert.equal(submissions[0].prompt,"riverside");
    await render("running");
    await shot("rendering");
    await el("cancel").click();
    await el("edit-failed").waitFor();
    assert.equal(jobs[0].status,"cancelled");
    await el("edit-failed").click();
    await el("generate").click();
    await el("cancel").waitFor();
    assert.equal(searches.length,2);
    await render("failed");
    await shot("failed");
    await el("prompt").fill("glacier");
    failSearch=false;
    await el("generate").click();
    await el("ref-list").locator("button").click();
    await el("ref-image").waitFor();
    await el("ref-use").click();
    await el("cancel").waitFor();
    assert.equal(submissions[2].mode,"image-to-image");
    assert.equal(submissions[2].strength,.55);
    assert.deepEqual(uploads.at(-1).data,fixture);
    await render();
    await shot("completed");
    await resize(390,844,"phone-result");
    await el("refine-image").click();
    await el("refine-dimensions").locator("option").first().waitFor({state:"attached"});
    await shot("phone-refine");
    await el("refine-cancel").click();
    await page.setViewportSize({width:1440,height:900});
    const first=jobs[0].id;
    assert(await el("compare").isHidden());
    for (const level of [25,1,85]) {
      const original=jobs[0];
      await el("refine-image").click();
      await el("refine-dimensions").locator("option").first().waitFor({state:"attached"});
      assert.equal(await el("refine-level").inputValue(),"25");
      assert.equal(await el("refine-prompt").inputValue(),original.prompt);
      assert.equal(await el("refine-steps").inputValue(),"20");
      const targetSteps = level===1 ? 10 : level===85 ? 32 : 20;
      await page.locator('.refine-steps [data-steps="'+targetSteps+'"]').click();
      assert.equal(await el("refine-steps").inputValue(),String(targetSteps));
      assert.equal(await el("refine-level").inputValue(),"25");
      await el("refine-level").fill(String(level));
      assert.equal(await el("refine-value").innerText(),level+"%");
      await el("refine-prompt").fill("Refinement "+level);
      if(level===1) {
        await el("refine-renderer").selectOption("comfy");
        await el("refine-checkpoint").selectOption("test.safetensors");
        await el("refine-seed").fill("0");
        await shot("refine");
      }
      await el("refine-submit").click();
      await el("refinement").waitFor({state:"hidden"});
      assert.equal(submissions.at(-1).strength,level/100);
      assert.equal(submissions.at(-1).steps,targetSteps);
      assert.equal(submissions.at(-1).mode,"image-to-image");
      assert.equal(submissions.at(-1).prompt,"Refinement "+level);
      if(level===1) {
        assert.equal(submissions.at(-1).seed,0);
        assert.equal(submissions.at(-1).checkpoint,"test.safetensors");
      }
      assert.notEqual(original.id,jobs[0].id);
      assert.equal(jobs[1].id,original.id);
      assert(jobs.some(job=>job.id===first));
      assert.equal(searches.length,3);
      await render();
      await el("compare").click();
      await el("before").evaluate(image=>image.decode());
      assert.equal(await el("before").getAttribute("src"),original.results[0].url);
      assert.equal(await page.locator("#output img").getAttribute("src"),jobs[0].results[0].url);
      assert.equal(await el("compare-position").inputValue(),"50");
      await el("compare-position").press("ArrowLeft");
      assert.equal(await el("compare-position").inputValue(),"49");
      const box=await el("compare-position").boundingBox();
      await page.mouse.move(box.x+box.width*.49,box.y+box.height/2);
      await page.mouse.down();
      await page.mouse.move(box.x+box.width*.75,box.y+box.height/2,{steps:6});
      await page.mouse.up();
      assert(Number(await el("compare-position").inputValue())>=73);
      if (level===25) {
        await shot("compare");
        await resize(390,844,"phone-compare");
        await resize(320,640,"narrow-compare");
        await page.setViewportSize({width:1440,height:900});
      }
      await el("compare").click();
      assert(await el("comparison").isHidden());
    }
    await el("compare").click();
    await page.locator("#jobs button").nth(1).click();
    assert(await el("comparison").isHidden());
    await page.locator("#jobs button").first().click();
    await el("refine-image").click();
    await el("refine-dimensions").locator("option").first().waitFor({state:"attached"});
    rejectJob=true;
    await el("refine-submit").click();
    await el("refine-info").filter({hasText:"could not open"}).waitFor();
    await el("refine-cancel").click();
    rejectJob=false;
    await el("edit-image").click();
    await el("file-preview").locator("img").waitFor();
    assert.equal(await page.locator(".modes input:checked").inputValue(),"image-to-image");
    await el("advanced").locator("summary").click();
    await el("negative_prompt").fill("blur");
    await el("cfg").fill("5.5");
    await el("strength").fill("0.47");
    for(const value of [10,20,32]) {
      await page.locator('#step-options [data-steps="'+value+'"]').click();
      assert.equal(await el("steps").inputValue(),String(value));
      assert.equal(await el("negative_prompt").inputValue(),"blur");
      assert.equal(await el("cfg").inputValue(),"5.5");
      assert.equal(await el("strength").inputValue(),"0.47");
    }
    await shot("steps");
    await el("steps").fill("17");
    assert.equal(await page.locator('#step-options [aria-pressed=true]').count(),0);
    await el("advanced").locator("summary").click();
    await el("renderer").selectOption("comfy");
    await el("connection-label").filter({hasText:"ComfyUI online"}).waitFor();
    await el("advanced").locator("summary").click();
    await page.locator('#step-options [data-steps="20"]').click();
    assert.equal(await el("steps").inputValue(),"20");
    assert.equal(await el("negative_prompt").inputValue(),"blur");
    await el("advanced").locator("summary").click();
    await el("renderer").selectOption("local");
    await el("connection-label").filter({hasText:"installed"}).waitFor();
    await el("animate-image").click();
    await page.locator('.modes input[value="image-to-video"]:checked').waitFor({state:"attached"});
    assert(await el("step-options").evaluate(node=>node.hidden));
    await el("segments").fill("3");
    assert((await el("duration").textContent()).includes("2.1 s"));
    await el("sound").selectOption("custom");
    assert(await el("audio-block").isVisible());
    await el("sound").selectOption("silent");
    await el("prompt").fill("pan left");
    await shot("animation");
    await el("generate").click();
    await el("cancel").waitFor();
    assert.equal(submissions.at(-1).segments,3);
    assert.equal(submissions.at(-1).sound,"silent");
    assert.equal(submissions.at(-1).mode,"image-to-video");
    await el("cancel").click();
    await el("edit-failed").waitFor();
    await pick(3);
    await el("restyle").check();
    assert.equal(await el("amount").inputValue(),"0.35");
    await el("restyle").uncheck();
    await page.locator("#grades button").nth(1).click();
    assert.equal(await el("prompt").inputValue(),"Noir");
    await el("generate").click();
    assert((await el("error").textContent()).includes("source video"));
    await pick(0);
    await el("web-enabled").uncheck();
    await el("prompt").fill("new source");
    await el("generate").click();
    await el("cancel").waitFor();
    assert.equal(searches.length,3);
    await render();
    await page.locator("#jobs button").first().focus();
    await page.keyboard.press("End");
    assert.equal(await page.locator("#jobs button").last().getAttribute("aria-pressed"),"true");
    await page.keyboard.press("Home");
    assert.equal(await page.locator("#jobs button").first().getAttribute("aria-pressed"),"true");
    await el("edit-size").click();
    assert(await el("advanced").evaluate(d=>d.open));
    await el("width").fill("513");
    await el("generate").click();
    assert(await el("width").evaluate(x=>x.validity.stepMismatch));
    await el("advanced").locator("summary").click();
    await page.locator('[data-ratio="16:9"]').click();
    assert.equal(await el("width").inputValue(),"512");
    assert.equal(await el("height").inputValue(),"288");
    unavailable=true;
    await page.evaluate(()=>refreshHealth());
    await el("fallback").waitFor();
    assert(await el("generate").isDisabled());
    await shot("offline");
    await el("fallback").click();
    await el("connection-label").filter({hasText:"Java ready"}).waitFor();
    assert(await el("web-options").isHidden());
    assert(await el("step-options").evaluate(node=>node.hidden));
    await el("advanced").locator("summary").click();
    await el("filter").selectOption("emboss");
    await el("width").fill("4096");
    await el("height").fill("4096");
    await el("generate").click();
    await el("cancel").waitFor();
    assert.equal(submissions.at(-1).width,4096);
    assert.equal(submissions.at(-1).filter,"emboss");
    await render();
    offline=true;
    await page.evaluate(()=>refreshHealth());
    assert(await el("generate").isDisabled());
    assert(await el("save").isVisible());
    offline=false;
    await page.evaluate(()=>refreshHealth());
    assert(await el("generate").isEnabled());
    assert.deepEqual(failures,[]);
    assert.deepEqual(failures,[]);
    console.log("BrowserStudioTest passed.");
  } finally {await browser.close();}
}
main().catch(err=>{console.error(err);process.exitCode=1;});
