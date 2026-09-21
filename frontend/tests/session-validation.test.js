const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const test = require('node:test');
const vm = require('node:vm');

function authWithFetch(fetch) {
  const values = new Map([
    ['slowscape.token', 'stale-token'],
    ['slowscape.user', JSON.stringify({ id: 'user-1', username: 'tester', email: 'tester@example.test' })],
  ]);
  const localStorage = {
    getItem: key => values.get(key) || null,
    setItem: (key, value) => values.set(key, value),
    removeItem: key => values.delete(key),
  };
  const window = { UI: {}, Pages: {} };
  const context = { window, localStorage, fetch, document: { getElementById: () => null }, setTimeout: () => 1, clearTimeout: () => {} };
  const source = fs.readFileSync(path.join(__dirname, '..', 'assets/js/auth.js'), 'utf8');
  vm.runInNewContext(source, context);
  return { auth: window.Auth, values };
}

test('expired server session clears stale login state', async () => {
  const { auth, values } = authWithFetch(() => Promise.resolve({ json: () => Promise.resolve({ code: 4010 }) }));
  assert.equal(await auth.validateSession(), false);
  assert.equal(auth.isLoggedIn(), false);
  assert.equal(values.has('slowscape.token'), false);
});

test('temporary network errors do not log the user out', async () => {
  const { auth, values } = authWithFetch(() => Promise.reject(new Error('offline')));
  assert.equal(await auth.validateSession(), true);
  assert.equal(auth.isLoggedIn(), true);
  assert.equal(values.has('slowscape.token'), true);
});
