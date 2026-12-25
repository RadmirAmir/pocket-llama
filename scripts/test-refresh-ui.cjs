'use strict';
const assert = require('node:assert/strict');
const { run } = require('./ui-test.cjs');

function init({ scanner, legacyWebView }) {
  if (legacyWebView) {
    // Several Android 10 system images ship a WebView predating Chromium 86.
    delete Element.prototype.replaceChildren;
  }
  const item = {
    id: 'fixture',
    title: 'A',
    created: 1000,
    samples: 160000,
    state: 'done',
    turnCount: 1,
    asr_done: 1,
    names: ['?', 'Anne'],
    summary: 'Summary',
    summaryTag: '1'
  };
  const doc = { id: 'doc', title: 'Page', created: 1000, engine: 'paddle', state: 'done' };
  const leaf = {
    id: 'leaf',
    updated: 1,
    state: 'done',
    renderWidth: 500,
    renderHeight: 800,
    text: 'Text',
    lines: [{ text: 'Text', box: [0, 0, 400, 0, 400, 100, 0, 100], score: 1 }],
    analysis: { blocks: [] }
  };
  const emit = (type, data = {}) => (scanner ? window.PhotoEvents : window.StudioEvents)({ type, data });
  const probe = (window.probe = {
    item,
    doc,
    leaf,
    emit,
    calls: [],
    hold: '',
    pending: [],
    busy: false,
    maxPending: 0
  });
  const bridge = {
    language: () => 'ru',
    appearance: () => 'light',
    ready() {
      queueMicrotask(() => emit('boot', { token: 'fixture' }));
    },
    call(request, action, json) {
      const args = JSON.parse(json);
      probe.calls.push(action);
      let value = { ok: true };
      if (action === 'snapshot') {
        value = { busy: probe.busy, recording: false };
        if (args.library) value.library = { items: [item], more: false };
        if (args.id) value.meeting = { ...item, summary: undefined, names: undefined };
      }
      if (action === 'config')
        value = {
          config: { modelName: '', projectorName: '', backend: 'cpu', contextPerSlot: 2048 },
          models: [],
          projectors: [],
          backends: ['cpu'],
          totalBytes: 10000,
          availableBytes: 3000,
          status: 'OK',
          active: false,
          busy: false
        };
      if (action === 'detail')
        value = scanner ? { document: doc, pages: [leaf], model: { ready: true } } : item;
      if (action === 'turns')
        value = { turns: [{ index: 1, start: 1, end: 2, text: 'Hey', speaker: 1, name: 'Anne' }], total: 1 };
      if (action === 'page') value = leaf;
      if (action === 'list') value = { items: [{ ...doc, pageCount: 1 }], more: false };
      const data = JSON.parse(JSON.stringify({ request, value }));
      const reply = () => emit('reply', data);
      if (action === probe.hold) {
        probe.pending.push(reply);
        probe.maxPending = Math.max(probe.maxPending, probe.pending.length);
      } else queueMicrotask(reply);
    }
  };
  window[scanner ? 'Photos' : 'Studio'] = bridge;
}
const click = (page, selector) => page.evaluate((s) => document.querySelector(s).click(), selector);
const minute = async (page) => {
  await page.clock.runFor(1000);
  await page.evaluate(() => (probe.calls = []));
  await page.clock.runFor(60000);
  return page.evaluate(() =>
    probe.calls.reduce((counts, action) => {
      counts[action] = (counts[action] || 0) + 1;
      return counts;
    }, {})
  );
};

run(async (open) => {
  const legacy = await open('studio', init, { legacyWebView: true });
  await click(legacy, '#openSpeech');
  assert.equal(await legacy.locator('#speechInput').isVisible(), true, 'older WebView opens the reader');
  assert.equal(await legacy.evaluate(() => window.StudioBack()), true);
  assert.equal(await legacy.locator('#librarySearch').isVisible(), true);
  await legacy.close();
  const studio = await open('studio', init, { clock: true, scanner: false });
  const result = {};
  result.library = await minute(studio);
  await click(studio, '#openSpeech');
  result.reader = await minute(studio);
  await click(studio, '#speechBack');
  await click(studio, '.meeting-row');
  result.meeting = await minute(studio);
  await click(studio, '#navSettings');
  result.settings = await minute(studio);
  await click(studio, '#navLibrary');
  const photos = await open('photos', init, { clock: true, scanner: true });
  result.gallery = await minute(photos);
  await click(photos, '.photo-card');
  result.document = await minute(photos);
  const images = await photos.evaluate(
    () => document.querySelectorAll('#image[src],#layoutImage[src]').length
  );
  console.log('Idle RPCs per 60s', JSON.stringify(result), 'full previews on text tab', images);
  for (const [name, counts] of Object.entries(result)) assert.deepEqual(counts, {}, name);
  assert.equal(images, 0);

  // A resume can race a slow response from the old screen. Exactly one request
  // should observe the new state, with no missed invalidation and no overlap.
  await studio.evaluate(() => {
    probe.hold = 'snapshot';
    probe.emit('resume');
    probe.emit('visibility', { visible: false });
    probe.item.title = 'Updated';
    probe.emit('resume');
    probe.emit('resume');
  });
  assert.equal(await studio.evaluate(() => probe.pending.length), 1);
  await studio.evaluate(() => {
    probe.hold = '';
    probe.pending.shift()();
  });
  await studio.clock.runFor(100);
  assert.equal(await studio.locator('.meeting-name').textContent(), 'Updated');
  assert.equal(await studio.evaluate(() => probe.maxPending), 1);

  await studio.evaluate(() => {
    probe.busy = true;
    probe.emit('resume');
  });
  await studio.clock.runFor(500);
  await studio.evaluate(() => {
    probe.item.title = 'Task finished';
    probe.busy = false;
  });
  await studio.clock.runFor(4000);
  assert.equal(await studio.locator('.meeting-name').textContent(), 'Task finished');
  await studio.evaluate(() => {
    probe.emit('visibility', { visible: false });
    probe.calls = [];
  });
  await studio.clock.runFor(12000);
  assert.deepEqual(await studio.evaluate(() => probe.calls), []);

  await photos.evaluate(() => {
    probe.hold = 'detail';
    probe.emit('resume');
    document.querySelector('#detailBack').click();
    probe.doc.title = 'Back in gallery';
    probe.hold = '';
    probe.pending.shift()();
  });
  await photos.clock.runFor(100);
  assert.equal(await photos.locator('.photo-card strong').textContent(), 'Back in gallery');
  await photos.evaluate(() => {
    probe.doc.state = 'processing';
    probe.emit('resume');
  });
  await photos.clock.runFor(100);
  await photos.evaluate(() => {
    probe.doc.state = 'done';
    probe.doc.title = 'Recognized';
  });
  await photos.clock.runFor(4000);
  assert.equal(await photos.locator('.photo-card strong').textContent(), 'Recognized');
  assert.deepEqual(await minute(photos), {});
  // A reply dropped at lock must not hold a foreground refresh until its timeout.
  for (const [view, action, selector] of [
    [studio, 'snapshot', '.meeting-name'],
    [photos, 'list', '.photo-card strong']
  ]) {
    await view.evaluate((action) => {
      probe.hold = action;
      probe.emit('resume');
      probe.emit('lock');
      probe.item.title = probe.doc.title = 'New after quick unlock';
      probe.hold = '';
      probe.emit('resume');
    }, action);
    await view.clock.runFor(100);
    assert.equal(await view.locator(selector).textContent(), 'New after quick unlock');
    await view.evaluate(() => probe.pending.shift()());
    await view.clock.runFor(100);
    assert.equal(await view.locator(selector).textContent(), 'New after quick unlock');
    assert.deepEqual(await minute(view), {});
  }
  await click(photos, '.photo-card');
  await click(photos, '.line');
  assert.match(await photos.locator('#image').getAttribute('src'), /photo\.jpg/);
  assert.equal(await photos.locator('#layoutImage').getAttribute('src'), null);
  console.log('PASS: idle, progress, resume, stale replies, single flight and on-demand document previews');
}).catch((error) => {
  console.error(error);
  process.exitCode = 1;
});
