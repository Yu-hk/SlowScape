const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const test = require('node:test');
const vm = require('node:vm');

class Node {
  constructor(tag, attrs = {}, children = []) {
    this.tag = tag;
    this.attrs = attrs;
    this.textContent = attrs.text || '';
    this.children = [];
    (Array.isArray(children) ? children : [children]).forEach(child => this.appendChild(child));
  }
  set innerHTML(value) { this.children = []; this._html = value; }
  appendChild(child) { this.children.push(child); return child; }
}

const flush = () => new Promise(resolve => setImmediate(resolve));

test('a live watch deep link waits for its server asset instead of showing a mock clip', async () => {
  let resolveVideo;
  let roamingCalls = 0;
  const window = {
    UI: { el: (tag, attrs, children) => new Node(tag, attrs, children), mountRoaming: () => { roamingCalls++; } },
    MOCK: { library: [{ video_id: 'mock-clip' }], userKey: () => 'user.feed' },
    API: { getVideo: () => new Promise(resolve => { resolveVideo = resolve; }) },
    Pages: {},
  };
  vm.runInNewContext(fs.readFileSync(path.join(__dirname, '..', 'assets/js/pages.js'), 'utf8'), { window });
  const view = new Node('main');
  const cleanup = window.Pages.watch(view, { id: 'target-clip' });
  assert.equal(view.children[0].textContent, '正在寻找这片风景…');
  assert.equal(roamingCalls, 0);
  resolveVideo(null);
  await flush();
  assert.equal(view.children[0].children[0].textContent, '这片风景暂时走远了');
  assert.equal(roamingCalls, 0);
  cleanup();
});
