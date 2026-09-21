const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const test = require('node:test');
const vm = require('node:vm');

test('local favorites and generated history are isolated by account', () => {
  const values = new Map([
    ['slowscape.user', JSON.stringify({ id: 'alice' })],
    ['slowscape.favorites', JSON.stringify(['legacy-favorite'])],
    ['slowscape.feed', JSON.stringify([{ video_id: 'legacy-video' }])],
  ]);
  const localStorage = {
    getItem: key => values.get(key) || null,
    setItem: (key, value) => values.set(key, value),
  };
  const window = {};
  const context = { window, localStorage, setTimeout, Date };
  vm.runInNewContext(fs.readFileSync(path.join(__dirname, '..', 'assets/js/data.js'), 'utf8'), context);

  assert.equal(window.MOCK.feedAssets().length, 0, 'unowned legacy history must not be assigned to Alice');
  assert.equal(window.MOCK.isFavorite('legacy-favorite'), false);
  window.MOCK.pushGenerated({ video_id: 'alice-video' });
  window.MOCK.toggleFavorite({ video_id: 'alice-video' });

  window.MOCK.setAccount({ id: 'bob' });
  assert.equal(window.MOCK.feedAssets().length, 0);
  assert.equal(window.MOCK.isFavorite('alice-video'), false);
  window.MOCK.pushGenerated({ video_id: 'bob-video' });

  window.MOCK.setAccount(null);
  assert.equal(window.MOCK.feedAssets().length, 0);
  window.MOCK.setAccount({ id: 'alice' });
  assert.deepEqual(Array.from(window.MOCK.feedAssets(), a => a.video_id), ['alice-video']);
  assert.equal(window.MOCK.isFavorite('alice-video'), true);
  assert.deepEqual(JSON.parse(values.get('slowscape.user.bob.feed')).map(a => a.video_id), ['bob-video']);
  assert.ok(values.has('slowscape.feed'), 'legacy data is preserved for manual recovery');
});

test('logging out switches the local data layer away from the previous user', () => {
  const values = new Map([
    ['slowscape.user', JSON.stringify({ id: 'alice', username: 'Alice' })],
    ['slowscape.token', 'alice-token'],
  ]);
  const localStorage = {
    getItem: key => values.get(key) || null,
    setItem: (key, value) => values.set(key, value),
    removeItem: key => values.delete(key),
  };
  const window = { UI: {}, Pages: {}, App: { navigate() {} } };
  const context = {
    window, localStorage, Date,
    document: { getElementById: () => null },
    setTimeout: () => 1,
  };
  vm.runInNewContext(fs.readFileSync(path.join(__dirname, '..', 'assets/js/data.js'), 'utf8'), context);
  vm.runInNewContext(fs.readFileSync(path.join(__dirname, '..', 'assets/js/auth.js'), 'utf8'), context);
  window.MOCK.pushGenerated({ video_id: 'alice-video' });
  window.Auth.logout();
  assert.equal(window.MOCK.feedAssets().length, 0);
  assert.equal(window.MOCK.userKey('feed'), null);
  assert.equal(values.has('slowscape.user.alice.feed'), true);
});
