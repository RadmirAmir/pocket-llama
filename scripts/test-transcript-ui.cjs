'use strict';
const { run } = require('./ui-test.cjs');
const assert = require('node:assert/strict');

function init({ translations, language, deep }) {
  const make = (id) => ({
    id,
    title: id,
    created: 1,
    samples: 16000000,
    state: 'done',
    turnCount: 1207,
    asr_done: 1,
    names: ['?', 'Anne'],
    summary: '## Overview\n- One [#201]\n- Two [#1001]',
    summaryTag: '1'
  });
  const item = make('fixture');
  const emit = (type, data = {}) => window.StudioEvents({ type, data });
  const probe = (window.probe = { item, emit, calls: [], hold: '', pending: [], longText: false });
  function turn(index) {
    return {
      index,
      start: (index - 1) * 1000,
      end: index * 1000,
      speaker: 1,
      name: 'Anne',
      text:
        probe.longText && index === 3
          ? '[.]X'.repeat(2000)
          : 'Some words in turn ' + index + ' · Тестовая строка ' + index
    };
  }
  window.Studio = {
    language: () => language,
    translations: () => translations,
    appearance: () => 'light',
    ready() {
      queueMicrotask(() =>
        emit('boot', deep ? { selection: item.id, knowledgeSource: true, sourceStart: 200000 } : {})
      );
    },
    call(request, action, raw) {
      const args = JSON.parse(raw);
      probe.calls.push([action, args]);
      const m = args.id && args.id !== item.id ? make(args.id) : item;
      let value = { ok: true };
      if (action === 'snapshot') {
        value = { busy: false, recording: false };
        if (args.library) value.library = { items: [item], more: false };
        if (args.id)
          value.meeting =
            args.summaryTag === m.summaryTag || !('summaryTag' in args)
              ? { ...m, summary: undefined, names: undefined }
              : m;
      }
      if (action === 'detail') value = m;
      if (action === 'source') value = turn(args.index);
      if (action === 'sourceTurns' || action === 'turns') {
        const query = (args.query || '').toLowerCase();
        let offset = args.offset || 0;
        if (action === 'sourceTurns')
          offset = Math.floor((args.index ? args.index - 1 : args.start / 1000) / 100) * 100;
        const all = Array.from({ length: m.turnCount }, (_, i) => turn(i + 1)).filter(
          (t) => !query || t.text.toLowerCase().includes(query)
        );
        value = { id: m.id, offset, query, total: all.length, turns: all.slice(offset, offset + 100) };
      }
      const data = JSON.parse(JSON.stringify({ request, value }));
      const reply = () => emit('reply', data);
      if (probe.reject === action) {
        probe.reject = '';
        data.error = 'Transient';
        delete data.value;
      }
      if (probe.hold === action) probe.pending.push(reply);
      else queueMicrotask(reply);
    }
  };
}

async function exercise(page) {
  const wait = () => page.clock.runFor(30);
  const click = async (selector) => {
    await page.evaluate((s) => document.querySelector(s).click(), selector);
    await wait();
  };
  const count = () => page.locator('.turn').count();
  await page.evaluate(() => {
    probe.calls = [];
  });
  await click('.meeting-row');
  const initial = await page.evaluate(() => ({
    calls: probe.calls.map((c) => c[0]),
    hiddenRows: document.querySelectorAll('.turn').length,
    nodes: document.querySelectorAll('#transcriptContent *').length
  }));
  await page.evaluate(() => {
    probe.calls = [];
    const first = document.querySelector('.source-ref');
    first.focus();
    probe.first = first;
    probe.emit('resume');
  });
  await wait();
  const resume = await page.evaluate(() => ({
    calls: probe.calls.map((c) => c[0]),
    focus: document.activeElement === probe.first,
    same: document.querySelector('.source-ref') === probe.first
  }));
  await page.evaluate(() => (probe.calls = []));
  await click('.source-ref');
  const citation = await page.evaluate(() => ({
    calls: probe.calls.map((c) => c[0]),
    focused: document.activeElement.dataset.index,
    first: document.querySelector('.turn')?.dataset.index
  }));
  await page.evaluate(() => {
    probe.keep = document.querySelector('.turn');
    probe.calls = [];
  });
  await click('#moreTurns');
  const previous = await page.evaluate(() => probe.keep === document.querySelector('.turn'));
  const seen = new Set();
  let peak = await count(),
    anchor = 0;
  for (let i = 0; i < 13; i++) {
    const data = await page.evaluate(() =>
      Array.from(document.querySelectorAll('.turn'), (row) => +row.dataset.index)
    );
    data.forEach((n) => seen.add(n));
    peak = Math.max(peak, data.length);
    if (await page.locator('#moreTurns').isHidden()) break;
    const before = await page.evaluate(() => {
      const rows = document.querySelectorAll('.turn'),
        last = rows[rows.length - 1];
      last.scrollIntoView({ block: 'center' });
      const top = last.getBoundingClientRect().top;
      const next = document.querySelector('#moreTurns');
      next.focus({ preventScroll: true });
      next.click();
      return { top, index: last.dataset.index };
    });
    await wait();
    const movement = await page.evaluate(({ top, index }) => {
      const preserved = document.querySelector('.turn[data-index="' + index + '"]');
      return preserved ? Math.abs(top - preserved.getBoundingClientRect().top) : 99999;
    }, before);
    anchor = Math.max(anchor, movement);
  }
  const result = { initial, resume, citation, previous, peak, seen: seen.size, anchor };
  console.log('Transcript', JSON.stringify(result));
  if (process.argv.includes('--measure')) return;
  assert.deepEqual(initial, { calls: ['snapshot'], hiddenRows: 0, nodes: 0 });
  assert.deepEqual(resume, { calls: ['snapshot'], focus: true, same: true });
  assert.deepEqual(citation, { calls: ['sourceTurns'], focused: '201', first: '201' });
  assert.equal(previous, true);
  assert.equal(peak, 200);
  assert.equal(seen.size, 1007);
  assert.ok(anchor < 1, 'pagination preserves reading position');
  for (let i = 0; i < 15 && (await page.locator('#previousTurns').isVisible()); i++) {
    await click('#previousTurns');
    const data = await page.evaluate(() =>
      Array.from(document.querySelectorAll('.turn'), (row) => +row.dataset.index)
    );
    data.forEach((n) => seen.add(n));
    assert.ok(data.length <= 200);
  }
  assert.equal(seen.size, 1207);
  assert.equal(await page.locator('.turn').first().getAttribute('data-index'), '1');
  assert.equal(await page.locator('#previousTurns').isHidden(), true);
}

async function races(open, language) {
  const page = await open('studio', init, { language, clock: true, deep: true });
  const wait = (ms = 300) => page.clock.runFor(ms);
  await wait();
  assert.deepEqual(await page.evaluate(() => probe.calls.map((c) => c[0])), ['snapshot', 'sourceTurns']);
  assert.equal(
    await page.evaluate(() => document.activeElement.dataset.index),
    '201',
    'half-open time intervals'
  );
  await page.evaluate(() => {
    probe.hold = 'turns';
    document.querySelector('#moreTurns').click();
    document.querySelector('#moreTurns').click();
  });
  assert.equal(await page.evaluate(() => probe.pending.length), 1);
  await page.evaluate(() => {
    document.querySelector('#summaryTab').click();
    document.querySelectorAll('.source-ref')[1].click();
  });
  await wait();
  await page.evaluate(() => {
    probe.hold = '';
    probe.pending.shift()();
  });
  await wait();
  const first = () => page.locator('.turn').first().getAttribute('data-index');
  assert.equal(await first(), '1001', 'a slow append cannot replace a more recent citation');
  assert.equal(await page.evaluate(() => document.activeElement.dataset.index), '1001');
  await page.evaluate(() => {
    probe.hold = 'turns';
    probe.calls = [];
    const box = document.querySelector('#transcriptSearch');
    box.value = 'строка 3';
    box.oninput();
  });
  await wait();
  await page.evaluate(() => {
    const box = document.querySelector('#transcriptSearch');
    box.value = 'строка 9';
    box.oninput();
  });
  await wait();
  await page.evaluate(() => {
    const box = document.querySelector('#transcriptSearch');
    box.value = 'строка 1207';
    box.oninput();
  });
  await wait();
  assert.equal(await page.evaluate(() => probe.pending.length), 1);
  await page.evaluate(() => {
    probe.hold = '';
    probe.pending.shift()();
  });
  await wait();
  assert.equal(await first(), '1207');
  assert.equal(await page.locator('.turn').count(), 1);
  assert.equal(await page.locator('.turn mark').innerText(), 'строка 1207');
  assert.deepEqual(await page.evaluate(() => probe.calls.map((c) => c[1].query)), [
    'строка 3',
    'строка 1207'
  ]);
  await page.evaluate(() => {
    document.querySelector('#summaryTab').click();
    probe.hold = 'sourceTurns';
    document.querySelector('.source-ref').click();
    document.querySelectorAll('.source-ref')[1].click();
  });
  await wait();
  await page.evaluate(() => {
    probe.hold = '';
    while (probe.pending.length) probe.pending.pop()();
  });
  await wait();
  assert.equal(await first(), '1001', 'the latest citation wins');
  assert.equal(await page.locator('#transcriptSearch').inputValue(), '');
  await page.evaluate(() => {
    document.querySelector('#summaryTab').click();
    probe.hold = 'sourceTurns';
    document.querySelector('.source-ref').click();
    document.querySelector('#detailBack').click();
    probe.hold = '';
    probe.pending.shift()();
  });
  await wait();
  assert.equal(await page.locator('#libraryScreen').isVisible(), true);
  assert.equal(await page.locator('.turn').count(), 0);
  // Ignore late snapshots after selecting a different recording.
  await page.evaluate(() => {
    probe.hold = 'snapshot';
    probe.emit('open', { id: 'first' });
    probe.emit('open', { id: 'second' });
    probe.hold = '';
    probe.pending.shift()();
  });
  await wait();
  assert.equal(await page.locator('#meetingTitle').innerText(), 'second');
  await page.evaluate(() => {
    probe.hold = 'turns';
    document.querySelector('#transcriptTab').click();
    probe.emit('lock');
    probe.hold = '';
    probe.emit('resume');
  });
  await wait();
  await page.evaluate(() => probe.pending.shift()());
  await wait();
  assert.equal(await first(), '1');
  assert.equal(await page.locator('.turn').count(), 100);
  await page.evaluate(() => {
    document.querySelector('#summaryTab').click();
    probe.reject = 'sourceTurns';
    document.querySelector('.source-ref').click();
  });
  await wait();
  assert.equal(await page.locator('#summaryPanel').isVisible(), true);
  await page.evaluate(() => document.querySelector('.source-ref').click());
  await wait();
  assert.equal(await first(), '201', 'retry a failed jump without leaving the recording');
  await page.evaluate(() => {
    document.querySelector('#summaryTab').click();
    probe.hold = 'sourceTurns';
    document.querySelectorAll('.source-ref')[1].click();
    // Switching to the transcript ourselves supersedes the jump.
    document.querySelector('#transcriptTab').click();
    probe.hold = '';
    probe.pending.shift()();
  });
  await wait();
  assert.equal(await first(), '201', 'manual navigation supersedes a delayed jump');
  await page.evaluate(() => {
    const box = document.querySelector('#transcriptSearch');
    box.value = 'absent';
    box.oninput();
  });
  await wait();
  assert.equal(await page.locator('.turn').count(), 0);
  assert.equal(await page.locator('.search-count').isVisible(), true);
  await page.evaluate(() => {
    probe.longText = true;
    const box = document.querySelector('#transcriptSearch');
    box.value = '[.]';
    box.oninput();
  });
  await wait();
  assert.equal(await page.locator('.turn').count(), 1);
  assert.equal(await page.locator('.turn-text').textContent(), '[.]X'.repeat(2000));
  const marks = await page.locator('.turn mark').count();
  assert.ok(marks > 0 && marks <= 64, 'bound match nodes in a pathological long edit');
  await page.close();
  console.log('PASS: transcript search, direct links, reordered replies, lock, Back and retries', language);
}
run(
  async (open) => {
    for (const language of ['ru', 'en']) {
      const p = await open('studio', init, { language, clock: true });
      await exercise(p);
      await p.close();
      if (!process.argv.includes('--measure')) await races(open, language);
    }
  },
  process.argv.find((a) => a.startsWith('--reference='))?.slice(12)
).catch((error) => {
  console.error(error);
  process.exitCode = 1;
});
