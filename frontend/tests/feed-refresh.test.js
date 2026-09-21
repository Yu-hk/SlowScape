const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const test = require('node:test');
const vm = require('node:vm');

test('backend feed refresh replaces an expired signed media URL without duplicating the asset', () => {
  const values = new Map();
  values.set('slowscape.user', JSON.stringify({ id: 'user-1' }));
  const context = {
    window: {},
    localStorage: {
      getItem: key => values.get(key) || null,
      setItem: (key, value) => values.set(key, value),
    },
    setTimeout,
    Date,
  };
  const source = fs.readFileSync(path.join(__dirname, '..', 'assets/js/data.js'), 'utf8');
  vm.runInNewContext(source, context);
  context.window.MOCK.pushGenerated({ video_id: 'generated-1', master: 'https://signed/old' });
  context.window.MOCK.pushGenerated({ video_id: 'generated-1', master: 'https://signed/new' });

  const feed = JSON.parse(values.get('slowscape.user.user-1.feed'));
  assert.equal(feed.length, 1);
  assert.equal(feed[0].master, 'https://signed/new');
});
