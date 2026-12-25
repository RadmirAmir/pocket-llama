'use strict';
// Use a real Studio document. This measures Chromium layout plus bridge handling,
// with synthetic snapshots and no inference, SQL or network traffic.
const assert = require('node:assert/strict');
const { run } = require('../../scripts/ui-test.cjs');

function init({ size, language, translations }) {
  const stamp = Date.UTC(2026, 10, 8, 13);
  const items = Array.from({ length: size }, (_, i) => ({
    id: 'id-' + i,
    title: 'Встреча · Call ' + i,
    state: i === 0 ? 'processing' : 'done',
    progress: i === 0 ? 0 : 1,
    samples: 16000 * (123 + i),
    speakers: i % 4,
    video: i % 3 === 2,
    has_summary: i % 5 === 1,
    asr_done: i > 0 ? 1 : 0,
    created: stamp - i * 1800000
  }));
  const emit = (type, data = {}) => window.StudioEvents({ type, data });
  window.sample = { items, emit, snapshots: 0, more: false };
  window.Studio = {
    language: () => language,
    translations: () => translations,
    appearance: () => 'light',
    ready: () => queueMicrotask(() => emit('boot')),
    call(request, action, payload) {
      const args = JSON.parse(payload);
      let value = {};
      if (action === 'snapshot') {
        sample.snapshots++;
        sample.limit = args.limit;
        if (args.library) value.library = { items: sample.items, more: sample.more, query: args.query || '' };
      }
      if (action === 'detail') {
        sample.detail = args.id;
        value = { ...sample.items.find((item) => item.id === args.id), names: [], turnCount: 0, summary: '' };
      }
      if (action === 'turns') value = { turns: [], total: 0 };
      const wire = JSON.parse(JSON.stringify({ request, value }));
      queueMicrotask(() => emit('reply', wire));
    }
  };
}

run(async (open) => {
  for (const language of ['ru', 'en']) {
    const size = 100;
    const page = await open('studio', init, { size, language });
    await page.waitForSelector('.meeting-row');
    await page.evaluate(() => document.fonts.ready);
    const result = await page.evaluate(async () => {
      const list = document.getElementById('libraryList');
      const screen = document.getElementById('libraryScreen');
      const rows = () => Array.from(list.querySelectorAll('.meeting-row'));
      const start = rows();
      const target = start[47];
      target.focus();
      target.scrollIntoView({ block: 'center' });
      const scroll = screen.scrollTop;
      const elapsed = [];
      let replaced = 0;
      const tick = async () => {
        sample.emit('resume');
        // Allow the bridge promise and its continuations to settle.
        for (let i = 0; i < 6; i++) await Promise.resolve();
        return list.offsetHeight;
      };
      const initial = sample.snapshots;
      for (let i = 0; i < 21; i++) {
        const before = rows();
        sample.items[0].progress = (i + 1) / 100;
        const t = performance.now();
        await tick();
        elapsed.push(performance.now() - t);
        replaced += before.filter((row) => !row.isConnected).length;
      }
      const active = rows()[0],
        unchanged = rows()[47];
      const stats = {
        calls: sample.snapshots - initial,
        replaced,
        focus: document.activeElement === target,
        retained: unchanged === target,
        scroll: scroll > 0 && Math.abs(screen.scrollTop - scroll) < 1,
        status: active.querySelector('.meeting-status').textContent,
        medianMs: elapsed.slice(2).sort((a, b) => a - b)[9]
      };
      sample.items[0].state = 'done';
      sample.items[0].title = 'Обновлено · Ready';
      sample.items[0].has_summary = true;
      sample.items[0].speakers = 4;
      sample.items[0].video = true;
      await tick();
      stats.updated =
        rows()[0].textContent.includes('Обновлено · Ready') &&
        !rows()[0].querySelector('.working') &&
        rows()[0].textContent.includes('4 ');
      sample.items[0].speakers = 1;
      sample.items[0].samples = 16_000 * 57;
      await tick();
      const spans = rows()[0].querySelector('.meeting-subtitle').children;
      stats.speakersCleared = spans.length === 5 && spans[2].textContent.startsWith('57 ');
      sample.items.shift();
      sample.more = true;
      await tick();
      stats.removed =
        rows()[0].dataset.id === 'id-1' && rows().length === 99 && !!list.querySelector('.secondary');
      sample.items.unshift({
        ...sample.items[0],
        id: 'new',
        title: 'New day',
        created: sample.items[0].created + 172800000
      });
      sample.more = false;
      await tick();
      stats.keptAfterAdd = document.activeElement === rows()[47];
      stats.inserted =
        rows().length === 100 && rows()[0].dataset.id === 'new' && !list.querySelector('.secondary');
      sample.more = true;
      await tick();
      const more = list.querySelector('.secondary');
      more.focus();
      sample.items.push({ ...sample.items[99], id: 'last', created: sample.items[99].created - 1000 });
      sample.more = false;
      more.click();
      for (let i = 0; i < 6; i++) await Promise.resolve();
      stats.paged = sample.limit === 200 && !list.querySelector('.secondary') && rows().length === 101;
      stats.pageFocus = document.activeElement === rows()[100];
      rows()[0].click();
      stats.opened = sample.detail;
      return stats;
    });
    console.log(language, JSON.stringify(result));
    assert.equal(result.calls, 21);
    assert.match(result.status, /21%/);
    assert(result.updated && result.removed && result.inserted && result.paged && result.speakersCleared);
    assert.equal(result.opened, 'new');
    if (!process.argv.includes('--reference')) {
      assert(result.retained && result.focus && result.scroll);
      assert(result.keptAfterAdd && result.pageFocus);
      assert.equal(result.replaced, 0);
    }
    await page.close();
  }
}).catch((e) => {
  console.error(e);
  process.exitCode = 1;
});
