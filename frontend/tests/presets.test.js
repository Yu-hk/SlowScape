const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const test = require('node:test');
const vm = require('node:vm');

function apiWithResponse(response, demoMode = false) {
  const window = {
    SLOWSCAPE_DEMO_MODE: demoMode,
    MOCK: { presets: [{ id: 'demo' }] },
  };
  const context = { window, fetch: () => Promise.resolve(response) };
  const source = fs.readFileSync(path.join(__dirname, '..', 'assets/js/api.js'), 'utf8');
  vm.runInNewContext(source, context);
  return window.API;
}

test('live preset API errors are not disguised as demo presets', async () => {
  const api = apiWithResponse({
    ok: false,
    status: 404,
    json: () => Promise.resolve({ code: 4040, message: '接口不存在' }),
  });
  await assert.rejects(api.getPresets(), /接口不存在/);
});

test('an empty live preset list stays empty', async () => {
  const api = apiWithResponse({
    ok: true,
    status: 200,
    json: () => Promise.resolve({ code: 0, data: { presets: [] } }),
  });
  const data = await api.getPresets();
  assert.equal(data.presets.length, 0);
});
