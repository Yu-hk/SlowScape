const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const test = require('node:test');
const vm = require('node:vm');

class FakeNode {
  constructor(tag) {
    this.tag = tag;
    this.children = [];
    this.listeners = {};
    this.attributes = {};
    this.style = {};
    this._src = '';
    this.paused = true;
    this.classList = { add() {}, remove() {} };
  }
  get src() { return this._src; }
  set src(value) { this._src = String(value); this.attributes.src = this._src; }
  setAttribute(name, value) {
    this.attributes[name] = String(value);
    if (name === 'src') this.src = String(value);
  }
  getAttribute(name) { return this.attributes[name] || null; }
  removeAttribute(name) {
    delete this.attributes[name];
    if (name === 'src') this._src = '';
  }
  appendChild(child) { this.children.push(child); child.parentNode = this; return child; }
  removeChild(child) { this.children = this.children.filter(item => item !== child); child.parentNode = null; }
  addEventListener(name, fn) { (this.listeners[name] ||= []).push(fn); }
  emit(name) { (this.listeners[name] || []).forEach(fn => fn()); }
  play() { this.paused = false; return Promise.resolve(); }
  pause() { this.paused = true; }
  load() {}
}

function signedUrl(issuedAt) {
  const date = new Date(issuedAt).toISOString().replace(/[-:]/g, '').replace(/\.\d{3}Z$/, 'Z');
  return `http://127.0.0.1:9000/bucket/video.mp4?X-Amz-Date=${date}&X-Amz-Expires=1800&X-Amz-Signature=abc`;
}

function mount(getVideo) {
  const pushed = [];
  const window = { API: { getVideo }, MOCK: { pushGenerated: asset => pushed.push(asset) } };
  const document = { createElement: tag => new FakeNode(tag), createTextNode: text => ({ text }) };
  const source = fs.readFileSync(path.join(__dirname, '..', 'assets/js/ui.js'), 'utf8');
  vm.runInNewContext(source, { window, document, URL, Date, Promise, setTimeout, clearTimeout });
  return { UI: window.UI, pushed };
}

test('single-video refresh bypasses the HTTP cache', async () => {
  let request;
  const window = { Auth: { token: () => 'test-token' } };
  const source = fs.readFileSync(path.join(__dirname, '..', 'assets/js/api.js'), 'utf8');
  vm.runInNewContext(source, {
    window, setTimeout, clearTimeout, AbortController,
    fetch: (url, options) => {
      request = { url, options };
      return Promise.resolve({ ok: true, status: 200,
        json: () => Promise.resolve({ code: 0, data: { video_id: 'video-1' } }) });
    },
  });

  await window.API.getVideo('video-1');
  assert.equal(request.url, '/api/v1/videos/video-1');
  assert.equal(request.options.cache, 'no-store');
});

test('expired signed URLs refresh once for concurrent consumers', async () => {
  const old = signedUrl(Date.now() - 31 * 60_000);
  const fresh = signedUrl(Date.now());
  let calls = 0;
  const { UI, pushed } = mount(() => {
    calls++;
    return Promise.resolve({ video_id: 'video-1', preview: fresh, master: fresh });
  });
  const a = { video_id: 'video-1', preview: old, master: old };
  const b = { video_id: 'video-1', preview: old, master: old };

  assert.equal(UI.signedMediaNeedsRefresh(a), true);
  await Promise.all([UI.ensureFreshMedia(a), UI.ensureFreshMedia(b)]);
  assert.equal(calls, 1);
  assert.equal(a.preview, fresh);
  assert.equal(b.master, fresh);
  assert.equal(pushed.length, 1);
  assert.equal(UI.signedMediaNeedsRefresh(a), false);
});

test('progressive player refreshes an expired URL before loading', async () => {
  const old = signedUrl(Date.now() - 31 * 60_000);
  const fresh = signedUrl(Date.now());
  let resolveVideo;
  const { UI } = mount(() => new Promise(resolve => { resolveVideo = resolve; }));
  const parent = new FakeNode('div');
  const player = UI.mountProgressiveVideo(parent,
    { video_id: 'video-2', poster: '/poster.jpg', preview: old, master: old }, { upgrade: false });

  assert.equal(player.video.src, '');
  resolveVideo({ video_id: 'video-2', preview: fresh, master: fresh });
  await new Promise(resolve => setImmediate(resolve));
  assert.equal(player.video.src, fresh);
  player.destroy();
});

test('playback error retries with a new URL only once until playback resumes', async () => {
  const current = signedUrl(Date.now());
  const fresh = signedUrl(Date.now() + 1000);
  let calls = 0;
  const { UI } = mount(() => {
    calls++;
    return Promise.resolve({ video_id: 'video-3', preview: fresh, master: fresh });
  });
  const player = UI.mountProgressiveVideo(new FakeNode('div'),
    { video_id: 'video-3', poster: '/poster.jpg', preview: current, master: current }, { upgrade: false });

  player.video.emit('error');
  await new Promise(resolve => setImmediate(resolve));
  assert.equal(player.video.src, fresh);
  player.video.emit('playing');
  player.video.emit('error');
  await new Promise(resolve => setImmediate(resolve));
  assert.equal(calls, 1);
  player.destroy();
});

test('destroyed player ignores an in-flight URL refresh', async () => {
  const old = signedUrl(Date.now() - 31 * 60_000);
  const fresh = signedUrl(Date.now());
  let resolveVideo;
  const { UI } = mount(() => new Promise(resolve => { resolveVideo = resolve; }));
  const player = UI.mountProgressiveVideo(new FakeNode('div'),
    { video_id: 'video-4', poster: '/poster.jpg', preview: old, master: old }, { upgrade: false });

  player.destroy();
  resolveVideo({ video_id: 'video-4', preview: fresh, master: fresh });
  await new Promise(resolve => setImmediate(resolve));
  assert.equal(player.video.src, '');
});

test('roaming player refreshes an expired URL before starting the next scene', async () => {
  const old = signedUrl(Date.now() - 31 * 60_000);
  const fresh = signedUrl(Date.now());
  let resolveVideo;
  const { UI } = mount(() => new Promise(resolve => { resolveVideo = resolve; }));
  const stage = new FakeNode('div');
  const roam = UI.mountRoaming(stage,
    [{ video_id: 'video-5', poster: '/poster.jpg', preview: old, master: old }],
    0, { noAuto: true });
  const video = stage.children[0].children[1];

  assert.equal(video.src, '');
  resolveVideo({ video_id: 'video-5', preview: fresh, master: fresh });
  await new Promise(resolve => setImmediate(resolve));
  assert.equal(video.src, fresh);
  roam.destroy();
});

test('roaming playback error refreshes only the active scene', async () => {
  const current = signedUrl(Date.now());
  const fresh = signedUrl(Date.now() + 1000);
  let calls = 0;
  const { UI } = mount(() => {
    calls++;
    return Promise.resolve({ video_id: 'video-6', preview: fresh, master: fresh });
  });
  const stage = new FakeNode('div');
  const roam = UI.mountRoaming(stage,
    [{ video_id: 'video-6', poster: '/poster.jpg', preview: current, master: current }],
    0, { noAuto: true });
  const video = roam.getActive();

  video.emit('error');
  await new Promise(resolve => setImmediate(resolve));
  assert.equal(video.src, fresh);
  video.emit('playing');
  video.emit('error');
  await new Promise(resolve => setImmediate(resolve));
  assert.equal(calls, 1);
  roam.destroy();
});


test('roaming pauses the old video and releases all sources on destruction', () => {
 const {UI}=mount(()=>Promise.reject(new Error('unused')));
 const stage=new FakeNode('div');
 const player=UI.mountRoaming(stage,[{video_id:'a',preview:'a.mp4',master:'a.mp4'},{video_id:'b',preview:'b.mp4',master:'b.mp4'}],0,{noAuto:true});
 const previous=player.getActive();player.next();const active=player.getActive();assert.equal(previous.paused,true);assert.equal(active.paused,false);
 player.destroy();assert.equal(previous.src,'');assert.equal(active.src,'');assert.equal(active.paused,true);
});

test('staying mode never schedules automatic movement and pausing survives manual change', () => {
 const {UI}=mount(()=>Promise.reject(new Error('unused')));
 const stage=new FakeNode('div');const player=UI.mountRoaming(stage,[{video_id:'a',preview:'a.mp4',master:'a.mp4'},{video_id:'b',preview:'b.mp4',master:'b.mp4'}],0,{noAuto:true});
 player.getActive().pause();player.pauseRoam();player.next();assert.equal(player.getActive().paused,true);
 player.setInterval(30000);player.setInterval(0);player.destroy();
});
