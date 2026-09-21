const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const test = require('node:test');
const vm = require('node:vm');

class FakeNode {
  constructor(tag, attrs = {}, children = []) {
    this.tag = tag;
    this.children = [];
    this.listeners = {};
    this.style = {};
    this.textContent = attrs.text || '';
    this.value = '';
    const classes = new Set((attrs.class || '').split(' ').filter(Boolean));
    this.classes = classes;
    this.classList = {
      add: name => classes.add(name),
      remove: name => classes.delete(name),
      contains: name => classes.has(name),
      toggle: (name, force) => {
        const enabled = force === undefined ? !classes.has(name) : force;
        if (enabled) classes.add(name); else classes.delete(name);
        return enabled;
      },
    };
    if (attrs.onclick) this.listeners.click = attrs.onclick;
    (Array.isArray(children) ? children : [children]).forEach(child => this.appendChild(child));
  }
  set innerHTML(value) { this.children = []; this._html = value; }
  appendChild(child) { if (child != null) this.children.push(child); return child; }
  setAttribute(name, value) { this[name] = value; }
  addEventListener(name, handler) { this.listeners[name] = handler; }
  querySelector(selector) { return this.querySelectorAll(selector)[0] || null; }
  querySelectorAll(selector) {
    const found = [];
    const name = selector.slice(1);
    function visit(node) {
      if (!(node instanceof FakeNode)) return;
      if ((selector.startsWith('.') && node.classes.has(name)) || node.tag === selector) found.push(node);
      node.children.forEach(visit);
    }
    this.children.forEach(visit);
    return found;
  }
}

function mount() {
  const pending = [];
  const posts = [];
  const values = new Map();
  const localStorage = {
    getItem: key => values.get(key) || null,
    setItem: (key, value) => values.set(key, value),
  };
  const first = { video_id: 'first', title: '第一片', scene_tags: ['free'], source: 'library' };
  const second = { video_id: 'second', title: '第二片', scene_tags: ['free'], source: 'library' };
  let active = first;
  let onActive;
  const window = {
    SLOWSCAPE_DEMO_MODE: true,
    Pages: {},
    Auth: { isLoggedIn: () => true, currentUser: () => ({ username: 'tester' }) },
    MOCK: {
      library: [first, second], feedAssets: () => [], isFavorite: () => false,
      userKey: suffix => 'user.test.' + suffix,
    },
    API: {
      comments: id => new Promise(resolve => pending.push({ id, resolve })),
      postComment: (id, content) => new Promise(resolve => posts.push({ id, content, resolve })),
    },
    UI: {
      el: (tag, attrs, children) => new FakeNode(tag, attrs, children),
      icon: () => new FakeNode('icon'),
      assetGroup: () => 'free', sceneLabel: () => '自在风景', describe: () => '描述',
      makePacer: () => ({ start() {}, stop() {} }),
      ctrlButton: () => new FakeNode('button'),
      mountRoaming: (stage, items, index, opts) => {
        active = items[index];
        onActive = opts.onActive;
        onActive(active);
        return { getActiveAsset: () => active, getActive: () => ({ paused: false }), destroy() {} };
      },
      toast() {},
    },
  };
  const context = {
    window, localStorage,
    document: { createTextNode: text => ({ textContent: text }) },
    setTimeout: () => 1, clearTimeout: () => {},
  };
  vm.runInNewContext(fs.readFileSync(path.join(__dirname, '..', 'assets/js/pages.js'), 'utf8'), context);
  const view = new FakeNode('main');
  const cleanup = window.Pages.watch(view, { id: 'first' });
  return {
    view, cleanup, pending, posts,
    activate(asset) { active = asset; onActive(asset); },
    first, second,
  };
}

const flush = () => new Promise(resolve => setImmediate(resolve));

test('older comment responses cannot overwrite the current video comments', async () => {
  const page = mount();
  page.activate(page.second);
  page.pending.filter(request => request.id === 'second').forEach(request =>
    request.resolve([{ username: 'B', content: '第二片评论' }]));
  await flush();
  page.pending.filter(request => request.id === 'first').forEach(request =>
    request.resolve([{ username: 'A', content: '第一片评论' }]));
  await flush();
  assert.deepEqual(Array.from(page.view.querySelectorAll('.cd-text'), node => node.textContent), ['第二片评论']);
  page.cleanup();
});

test('comment submission stays attached to the video selected at click time', async () => {
  const page = mount();
  page.pending.forEach(request => request.resolve([]));
  await flush();
  const foot = page.view.querySelector('.cd-foot');
  foot.querySelector('.cd-input').value = '第一片的新评论';
  foot.querySelector('.cd-send').listeners.click();
  assert.equal(page.posts[0].id, 'first');
  page.activate(page.second);
  const before = page.pending.length;
  page.posts[0].resolve({ code: 0 });
  await flush();
  assert.equal(page.pending.length, before, 'completion must not refresh a different video');
  page.cleanup();
});
