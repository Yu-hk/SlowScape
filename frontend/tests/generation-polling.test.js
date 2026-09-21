const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const test = require('node:test');
const vm = require('node:vm');

class FakeNode {
  constructor(tag, attrs = {}, children = []) {
    this.tag = tag;
    this.attrs = attrs;
    this.children = [];
    this.listeners = {};
    this.style = {};
    this.value = '';
    this.textContent = attrs.text || '';
    this.onclick = attrs.onclick;
    const classes = new Set((attrs.class || '').split(' ').filter(Boolean));
    this.classList = {
      add: name => classes.add(name),
      remove: name => classes.delete(name),
      contains: name => classes.has(name),
    };
    this.classes = classes;
    this.innerHTML = '';
    (Array.isArray(children) ? children : [children]).forEach(child => this.appendChild(child));
  }

  set innerHTML(value) { this.children = []; this._html = value; }
  get innerHTML() { return this._html; }
  appendChild(child) { if (child != null) this.children.push(child); return child; }
  addEventListener(name, handler) { this.listeners[name] = handler; }
  querySelector(selector) { return this.querySelectorAll(selector)[0] || null; }
  querySelectorAll(selector) {
    const result = [];
    const name = selector.slice(1);
    function visit(node) {
      if (node instanceof FakeNode) {
        if ((selector.startsWith('.') && node.classes.has(name)) || node.tag === selector) result.push(node);
        node.children.forEach(visit);
      }
    }
    this.children.forEach(visit);
    return result;
  }
}

async function mount(taskResponses, createError, capability = { available: true }) {
  const timers = new Map();
  let nextTimer = 1;
  let createCalls = 0;
  let pollCalls = 0;
  let pushed = 0;
  let lastPayload;
  let referenceLibrary = [];
  const window = {
    UI: {
      el: (tag, attrs, children) => new FakeNode(tag, attrs, children),
      icon: () => new FakeNode('icon'),
      refPicker: () => ({
        el: new FakeNode('div'), get: () => [], set: () => {},
        setLibrary: items => { referenceLibrary = items; },
        fallback: () => referenceLibrary.slice(0, 2).map(item => item.poster),
      }),
      statusToStage: () => null,
    },
    MOCK: { pushGenerated: () => { pushed++; } },
    API: {
      getPresets: () => Promise.resolve({ presets: [] }),
      generationCapability: () => Promise.resolve(capability),
      library: () => Promise.resolve([{ poster: 'server-poster' }]),
      createGeneration: payload => {
        createCalls++;
        lastPayload = payload;
        return createError ? Promise.reject(createError) : Promise.resolve({ backend: true, task_id: 'task-1' });
      },
      getTask: () => {
        const response = taskResponses[pollCalls++];
        return response instanceof Error ? Promise.reject(response) : Promise.resolve(response);
      },
    },
    Pages: {},
  };
  const context = {
    window,
    document: { createTextNode: text => ({ textContent: text }), getElementById: () => null },
    setTimeout: callback => { const id = nextTimer++; timers.set(id, callback); return id; },
    clearTimeout: id => timers.delete(id),
  };
  const source = fs.readFileSync(path.join(__dirname, '..', 'assets/js/pages.js'), 'utf8');
  vm.runInNewContext(source, context);
  const view = new FakeNode('main');
  const cleanup = window.Pages.generate(view);
  await new Promise(resolve => setImmediate(resolve));
  const textarea = view.querySelector('.field');
  textarea.value = '山间晨雾';
  view.querySelector('.form').listeners.submit({ preventDefault() {} });
  return {
    view, cleanup,
    get createCalls() { return createCalls; },
    get pollCalls() { return pollCalls; },
    get pushed() { return pushed; },
    get lastPayload() { return lastPayload; },
    async nextTimer() {
      const [id, callback] = timers.entries().next().value || [];
      assert.ok(callback, 'expected a scheduled poll');
      timers.delete(id);
      callback();
      await new Promise(resolve => setImmediate(resolve));
    },
  };
}

const flush = () => new Promise(resolve => setImmediate(resolve));

test('cancelled task stops polling and shows a terminal message', async () => {
  const page = await mount([{ status: 'cancelled' }]);
  await flush();
  assert.equal(page.pollCalls, 1);
  assert.equal(page.view.querySelector('.breathe-label').textContent, '本次生成已取消');
  page.cleanup();
});

test('poll errors offer a retry of the same task without another submission', async () => {
  const asset = { video_id: 'asset-1' };
  const page = await mount([
    new Error('offline'), new Error('offline'), new Error('offline'),
    new Error('offline'), new Error('offline'),
    { status: 'succeeded', asset },
  ]);
  await flush();
  for (let i = 0; i < 4; i++) await page.nextTimer();
  assert.equal(page.pollCalls, 5);
  assert.equal(page.view.querySelector('.breathe-label').textContent, '暂时无法确认生成进度');
  page.view.querySelector('.generate-done').querySelector('button').onclick();
  await flush();
  assert.equal(page.createCalls, 1);
  assert.equal(page.pollCalls, 6);
  assert.equal(page.pushed, 1);
  page.cleanup();
});

test('submission rejection keeps the prompt and reference form available', async () => {
  const page = await mount([], new Error('当前未配置视频生成服务，请联系管理员后再试'));
  await flush();
  assert.equal(page.createCalls, 1);
  assert.equal(page.lastPayload.references[0], 'server-poster');
  assert.equal(page.view.querySelector('.form').style.display, undefined);
  assert.equal(page.view.querySelector('.field').value, '山间晨雾');
  assert.equal(page.view.querySelector('.form-error').textContent, '当前未配置视频生成服务，请联系管理员后再试');
  assert.equal(page.view.querySelector('.submit-zone').querySelector('button').disabled, false);
  assert.equal(page.view.querySelector('.breathe-label'), null);
  page.cleanup();
});

test('unavailable generation service is shown before submitting and keeps submit disabled', async () => {
  const page = await mount([], null, { available: false });
  await flush();
  assert.equal(page.view.querySelector('.capability-status').textContent, '当前未配置视频生成服务，暂时无法提交。');
  assert.equal(page.view.querySelector('.submit-zone').querySelector('button').disabled, true);
  assert.equal(page.createCalls, 0);
  page.cleanup();
});
