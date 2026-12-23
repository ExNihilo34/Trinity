// Run with a local copy of Playwright and Chrome. All endpoints are mocked.
'use strict';
const {chromium}=require('playwright');
const assert=require('node:assert/strict');
const fs=require('node:fs');
const path=require('node:path');

async function check() {
  const browser=await chromium.launch({channel:process.env.TRINITY_BROWSER || 'chrome',headless:true,
    args:['--disable-background-networking','--disable-gpu']});
  try {
    const page=await browser.newPage({offline:true,serviceWorkers:'block',hasTouch:true,
      viewport:{width:390,height:844}});
    page.setDefaultTimeout(5000);
    const errors=[],scales=[];
    page.on('pageerror',e=>errors.push(e.message));
    const origin='https://trinity.invalid';
    let current={status:'idle',revision:0},badImage=false,refine=null,local=false;
    const pngs={};
    for (const factor of [1,2,4]) {
      const base64=await page.evaluate(f=>{
        const canvas=document.createElement('canvas');
        canvas.width=512*f;
        canvas.height=768*f;
        const ctx=canvas.getContext('2d');
        ctx.fillStyle='#17507e';
        ctx.fillRect(0,0,canvas.width,canvas.height);
        return canvas.toDataURL('image/png').split(',')[1];
      },factor);
      pngs[factor]=Buffer.from(base64,'base64');
    }
    await page.route('**/*',r=>{
      const req=r.request(),url=new URL(req.url()),p=url.pathname;
      if(url.origin!==origin)return r.abort();
      if(['/','/app.css','/app.js'].includes(p))return r.fulfill({
        body:fs.readFileSync(path.join(__dirname,'wwwroot',p==='/'?'index.html':p.slice(1))),
        contentType:p==='/'?'text/html':p.endsWith('.css')?'text/css':'text/javascript',
        headers:{'Content-Security-Policy':"default-src 'none'; img-src 'self'; connect-src 'self'; style-src 'self'; script-src 'self'; frame-ancestors 'none'; base-uri 'none'; form-action 'none'"}
      });
      if(p==='/api/health')return r.fulfill({json:{local,java:true,model:local?'Studio model':''}});
      if(p==='/api/current')return r.fulfill({json:current});
      if(p==='/api/image' && url.searchParams.get('revision')===String(current.revision))
        return r.fulfill({body:pngs[1],contentType:'image/png'});
      if(req.method()!=='POST' || req.headers()['x-trinity']!=='1')return r.fulfill({status:403});
      if(req.headers()['x-trinity-revision']!==String(current.revision))return r.fulfill({status:409});
      if(p==='/api/upscale'){
        const body=req.postDataJSON();
        scales.push([body,req.headers()['x-trinity-revision']]);
        return r.fulfill({body:pngs[badImage?1:body.factor],contentType:'image/png'});
      }
      if(p==='/api/create'){
        const body=req.postDataJSON();
        if(body.source)refine=body;
        current={status:'running',seed:0,revision:current.revision?current.revision+1:1};
        return r.fulfill({json:current});
      }
      if(p==='/api/cancel'){
        current.status='cancelled';
        return r.fulfill({json:current});
      }
      return r.abort();
    });
    await page.goto(origin+'/');
    await page.waitForSelector('#link.live');
    assert.equal(await page.isEnabled('#create'),false);
    assert.equal(await page.isChecked('input[value="local"]'),true);
    assert.match(await page.textContent('#hint'),/Local AI is offline/);
    assert.equal(await page.isVisible('#enlarge'),false);
    await page.getByText('Illustration',{exact:true}).tap();
    await page.getByText('City',{exact:true}).tap();
    await page.locator('label:has(input[value="512x768"])').tap();
    await page.fill('#seed','0');
    await page.tap('#create');
    await page.waitForSelector('#cancel:enabled');
    assert.equal(await page.isVisible('#enlarge'),false);
    current.status='completed';
    local=true;
    await page.tap('#refresh');
    await page.waitForSelector('#double:enabled');
    for(const [width,height] of [[320,640],[390,844],[820,720],[1440,990]]) {
      await page.setViewportSize({width,height});
      assert.equal(await page.evaluate(()=>document.documentElement.scrollWidth),width);
      for (const button of ['#double','#fourfold'])assert.ok((await page.locator(button).boundingBox()).height>=44);
    }
    await page.setViewportSize({width:390,height:844});
    assert.equal(await page.textContent('#twice'),'1024 × 1536 px');
    assert.equal(await page.textContent('#quad'),'2048 × 3072 px');
    const saved=[];
    for(const factor of [2,4]) {
      const selector=factor===2?'#double':'#fourfold';
      await page.tap(selector);
      await page.waitForSelector(selector+'[data-selected]:enabled');
      const [download]=await Promise.all([page.waitForEvent('download'),page.tap('#copy')]);
      assert.equal(download.suggestedFilename(),'Trinity-0-'+factor+'x.png');
      assert.ok(fs.readFileSync(await download.path()).equals(pngs[factor]));
      saved.push(await page.getAttribute('#copy','href'));
      assert.equal(await page.getAttribute('#save','href'),'/api/image?revision=1');
      assert.equal(await page.locator('#picture').evaluate(img=>img.naturalWidth),512);
    }
    assert.notEqual(saved[0],saved[1]);
    badImage=true;
    await page.tap('#double');
    await page.waitForSelector('#scaleState[data-error]');
    assert.equal(await page.getAttribute('#copy','href'),saved[1]);
    assert.deepEqual(scales,[[{factor:2},'1'],[{factor:4},'1'],[{factor:2},'1']]);
    await page.tap('#refine');
    assert.match(await page.textContent('#hint'),/Studio model/);
    assert.ok(await page.isVisible('#hint'));
    await page.tap('#create');
    await page.waitForSelector('#cancel:enabled');
    assert.equal(refine.source,true);
    assert.equal(refine.renderer,'local');
    assert.equal(refine.model,'Studio model');
    assert.equal(refine.strength,.25);
    assert.equal(await page.getAttribute('#copy','href'),null);
    await page.tap('#cancel');
    await page.waitForSelector('#create:enabled');
    assert.equal(current.status,'cancelled');
    assert.deepEqual(errors,[]);
    console.log('PASS. Offline touch UI, explicit renderer selection, four widths, both PNG downloads, rejected bad dimensions, preserved original and previous copy, model-aware refinement and cancellation.');
  } finally { await browser.close(); }
}
check().catch(e=>{console.error(e.message);process.exitCode=1;});
