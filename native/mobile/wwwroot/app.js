'use strict';
const el = id => document.getElementById(id);
const form = el('editor');
const renderer = form.elements.namedItem('renderer');
const size = form.elements.namedItem('size');
const busyStates = new Set(['queued','checking','running']);
const knownStates = new Set([...busyStates,'idle','completed','failed','cancelled']);
let available = {local:false,java:false,model:''};
let current = {status:'idle'};
let pending = false, connected = false, refining = false, haveImage = false;
let timer, lastRenderer = 'local', previousKey = '', alarm = '';
const factors = [el('double'),el('fourfold')];
let enlargedUrl = '', enlargedFactor = 0;

function dimensions(factor) {
  const picture = el('picture');
  return (picture.naturalWidth * factor)+' × '+(picture.naturalHeight * factor)+' px';
}
function clearEnlargement() {
  if (enlargedUrl) URL.revokeObjectURL(enlargedUrl);
  enlargedUrl = '';
  enlargedFactor = 0;
  el('copy').hidden = true;
  el('copy').removeAttribute('href');
  el('scaleState').textContent = '';
  el('scaleState').removeAttribute('data-error');
}
async function enlarge(factor) {
  if (pending || !haveImage || !connected || ![2,4].includes(factor)) return;
  if (factor === enlargedFactor && enlargedUrl) { el('copy').focus(); return; }
  pending = true;
  draw();
  const status = el('scaleState');
  status.removeAttribute('data-error');
  status.textContent = 'Preparing '+factor+'× on your PC…';
  const controller = new AbortController();
  const stop = setTimeout(() => controller.abort(),150000);
  try {
    const headers = actionHeaders();
    const response = await fetch('/api/upscale',{
      method:'POST', cache:'no-store', credentials:'same-origin', mode:'same-origin', redirect:'error',
      signal:controller.signal, headers, body:JSON.stringify({factor})
    });
    const mime = (response.headers.get('content-type') || '').split(';')[0];
    if (!response.ok) {
      const result = mime === 'application/json' ? await response.json() : null;
      throw new Error(result?.error || 'Check the connection to your PC, then try again.');
    }
    const length = Number(response.headers.get('content-length'));
    if (mime !== 'image/png' || length > 48*1024*1024) throw new Error('The PC did not return the expected PNG.');
    const blob = await response.blob();
    if (blob.size < 33 || (length && blob.size !== length)) throw new Error('The PNG was incomplete. Please retry.');
    const header = new DataView(await blob.slice(0,24).arrayBuffer());
    if (header.getUint32(0) !== 0x89504e47 || header.getUint32(4) !== 0x0d0a1a0a ||
        header.getUint32(12) !== 0x49484452 || header.getUint32(16) !== el('picture').naturalWidth*factor ||
        header.getUint32(20) !== el('picture').naturalHeight*factor)
      throw new Error('Unexpected image dimensions. Refresh and try again.');
    const url = URL.createObjectURL(blob);
    clearEnlargement();
    enlargedUrl = url;
    enlargedFactor = factor;
    const link = el('copy');
    link.href = url;
    link.download = el('save').download.replace(/\.png$/, '-'+factor+'x.png');
    link.textContent = 'Save '+factor+'× PNG';
    link.hidden = false;
    status.textContent = dimensions(factor)+' ready. Save this copy before preparing another.';
    link.focus();
  } catch (e) {
    status.setAttribute('data-error','');
    status.textContent = e.name === 'AbortError' || e instanceof TypeError
      ? 'The transfer stopped. Retry or save the original PNG.' : e.message;
  } finally {
    clearTimeout(stop);
    pending = false;
    draw();
  }
}
for (const button of factors) button.onclick = () => enlarge(Number(button.dataset.factor));
window.addEventListener('pagehide', event => { if (!event.persisted) clearEnlargement(); });

function error(message) {
  el('error').hidden = !message;
  el('error').textContent = message || '';
}
function actionHeaders() {
  return {'Content-Type':'application/json','X-Trinity':'1','X-Trinity-Revision':String(current.revision)};
}
async function request(path,body) {
  const controller = new AbortController();
  const stop = setTimeout(() => controller.abort(),20000);
  try {
    const options = {cache:'no-store',credentials:'same-origin',mode:'same-origin',redirect:'error',signal:controller.signal};
    if (body) Object.assign(options,{method:'POST',headers:actionHeaders(),body:JSON.stringify(body)});
    const response = await fetch('/api/'+path,options);
    if (!(response.headers.get('content-type') || '').startsWith('application/json'))
      throw new Error('Check the connection to your PC and refresh.');
    const result = await response.json();
    if (!response.ok) throw new Error(result?.error || 'Trinity could not complete that request.');
    if (!result || typeof result !== 'object') throw new Error('Refresh to check Trinity on your PC.');
    return result;
  } finally { clearTimeout(stop); }
}
function draw() {
  const busy = busyStates.has(current.status);
  const local = renderer.value === 'local';
  el('link').textContent = connected ? 'PC connected' : pending ? 'Connecting…' : 'Disconnected';
  el('link').classList.toggle('live',connected);
  el('refresh').disabled = pending;
  el('engine').hidden = refining;
  for (const radio of renderer) radio.disabled = !available[radio.value] || pending || busy;
  el('hint').textContent = !connected ? 'Connect to Trinity on your PC to create an image.'
    : !available.local && !available.java ? 'No renderer is ready. Check Trinity on your PC.'
    : local && !available.local ? refining ? 'To refine, enable Local AI on your PC and refresh.' :
      'Local AI is offline. Check the model and Local only on your PC, or choose Illustration for a preset.'
    : local ? available.model ? 'PC model · '+available.model : 'Use the model selected on your PC.'
    : !available.java ? 'Illustration is offline. Choose Local AI to use the PC model.'
    : 'Choose a preset scene. Try mountains, a city or space.';
  el('title').textContent = refining ? 'Refine image' : 'Create an image';
  el('action').textContent = refining ? 'Create variation' : 'Create image';
  el('guide').hidden = el('reset').hidden = !refining;
  el('examples').hidden = refining;
  el('create').hidden = busy;
  el('create').disabled = pending || !connected || !available[renderer.value] || (refining && !haveImage);
  el('cancel').hidden = !busy;
  el('cancel').disabled = pending || !connected;
  el('waiting').hidden = !busy;
  el('phase').textContent = ({queued:'Waiting in the queue…',checking:'Preparing image…',running:'Rendering on your PC…'})[current.status] || '';
  el('empty').hidden = busy || haveImage;
  el('picture').hidden = !haveImage;
  el('tools').hidden = !haveImage;
  el('enlarge').hidden = !haveImage;
  for (const button of factors) {
    button.disabled = pending || !connected;
    button.toggleAttribute('data-selected', Number(button.dataset.factor) === enlargedFactor);
  }
  el('refine').disabled = !available.local || pending || !connected || refining;
  el('seedInfo').textContent = Number.isInteger(current.seed) ? 'Seed '+current.seed : '';
  let status = alarm || (typeof current.detail === 'string' ? current.detail : '');
  if (haveImage && !available.local) status = 'To refine this picture, enable Local AI on your PC.';
  if (haveImage && refining && available.local) status = 'Using this image as a guide. Save it before creating another version.';
  if (el('status').textContent !== status) el('status').textContent = status;
}
function apply(job,forceImage=false) {
  if (!knownStates.has(job.status) || !Number.isSafeInteger(job.revision))
    throw new Error('Unexpected render status. Refresh to check the PC.');
  const key = job.status+'-'+job.seed+'-'+job.revision;
  const changedGuide = refining && job.revision !== current.revision;
  if (changedGuide) refining = false;
  if (key !== previousKey) clearEnlargement();
  if (job.status !== 'completed') {
    haveImage = false;
    refining = false;
    el('picture').removeAttribute('src');
    el('save').removeAttribute('href');
  } else if (forceImage || !haveImage || key !== previousKey) {
    haveImage = false;
    const url = '/api/image?revision='+job.revision;
    el('save').setAttribute('href',url);
    el('picture').src = url;
  }
  previousKey = key;
  current = job;
  alarm = '';
  if (changedGuide) error('The picture changed in another tab. Review it and choose Refine image again.');
}
el('picture').onload = () => {
  haveImage = current.status === 'completed';
  if (haveImage) {
    el('save').download = Number.isInteger(current.seed) ? 'Trinity-'+current.seed+'.png' : 'Trinity.png';
    el('originalSize').textContent = dimensions(1);
    el('twice').textContent = dimensions(2);
    el('quad').textContent = dimensions(4);
    el('save').setAttribute('aria-label','Save original PNG, '+dimensions(1));
    alarm = '';
  }
  draw();
};
el('picture').onerror = () => {
  if (current.status !== 'completed') return;
  haveImage = false;
  alarm = 'The image could not be loaded. Tap Refresh to try again.';
  draw();
};
function schedule() {
  clearTimeout(timer);
  if (!document.hidden && busyStates.has(current.status)) timer = setTimeout(()=>sync(!connected),connected ? 1800 : 4800);
}
function explain(e) {
  return e.name === 'AbortError' || e instanceof TypeError ? 'Connection interrupted. Refresh before submitting another render.' : e.message;
}
async function sync(check=true) {
  if (pending || document.hidden) return;
  pending = true;
  clearTimeout(timer);
  draw();
  try {
    if (check) {
      const info = await request('health');
      available = {local:info.local===true,java:info.java===true,model:typeof info.model==='string'?info.model:''};
    }
    error('');
    apply(await request('current'),check && !refining);
    connected = true;
  } catch(e) {
    connected = false;
    error(explain(e));
  } finally { pending = false; draw(); schedule(); }
}
async function action(path,body) {
  if (pending || !connected) return;
  clearTimeout(timer);
  pending = true;
  draw();
  error('');
  try {
    const result = await request(path,body);
    refining = false;
    apply(result,true);
    if (path === 'create') el('output').focus({preventScroll:false});
  } catch(e) {
    if (e.name === 'AbortError' || e instanceof TypeError) connected = false;
    error(explain(e));
  } finally { pending = false; draw(); schedule(); }
}
function count() {
  el('count').textContent = el('prompt').value.length.toLocaleString('en-US')+' / 2,000';
}
form.addEventListener('submit',event => {
  event.preventDefault();
  if (busyStates.has(current.status) || !available[renderer.value] || (refining && !haveImage)) return;
  const [width,height] = size.value.split('x').map(Number);
  const prompt = el('prompt').value.trim();
  const seed = el('seed').value.trim();
  if (!prompt) { el('prompt').focus(); error('Describe the picture you want to create.'); return; }
  if (seed && (!/^\d+$/.test(seed) || Number(seed)>2147483647)) {
    el('seed').focus(); error('Use a seed between 0 and 2147483647, or leave it blank.'); return;
  }
  const body = {prompt,renderer:renderer.value,width,height};
  if (seed) body.seed = Number(seed);
  if (refining) Object.assign(body,{source:true,renderer:'local',strength:Number(el('strength').value)/100});
  if (body.renderer === 'local') body.model = available.model;
  action('create',body);
});
el('strength').oninput = () => { el('amount').value = el('strength').value+'%'; };
el('prompt').oninput = count;
for (const radio of renderer) radio.onchange = draw;
el('examples').onclick = e => {
  const sample = e.target.dataset.text;
  if (sample) { el('prompt').value=sample; count(); el('prompt').focus(); }
};
el('refine').onclick = () => {
  if (!haveImage || !available.local) return;
  refining=true;
  lastRenderer=renderer.value;
  renderer.value='local';
  el('strength').value='25';
  el('strength').oninput();
  const image=el('picture');
  size.value=image.naturalWidth===image.naturalHeight?'512x512':image.naturalWidth>image.naturalHeight?'768x512':'512x768';
  draw();
  el('prompt').focus();
};
el('reset').onclick = () => {
  refining=false;
  if (available[lastRenderer]) renderer.value=lastRenderer;
  draw();
  el('prompt').focus();
};
el('cancel').onclick = () => action('cancel',{});
el('refresh').onclick = () => sync();
document.addEventListener('visibilitychange',() => {
  if (document.hidden) clearTimeout(timer); else sync();
});
sync();
