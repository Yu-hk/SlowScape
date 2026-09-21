const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const test = require('node:test');
const vm = require('node:vm');

const window = {};
const source = fs.readFileSync(path.join(__dirname, '..', 'assets/js/ui.js'), 'utf8');
vm.runInNewContext(source, { window });

test('unknown official library tags are not labeled as generated work', () => {
  assert.equal(window.UI.assetGroup({ source: 'library', scene_tags: ['foggy_mountain'] }), 'free');
});

test('generated assets without known scene tags stay in the gradient group', () => {
  assert.equal(window.UI.assetGroup({ source: 'happyhorse', scene_tags: ['happyhorse'] }), 'gradient');
});
