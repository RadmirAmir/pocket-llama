'use strict';
const assert = require('node:assert/strict');
const { run } = require('./ui-test.cjs');

function studio({ meeting, english, translations }) {
  const item = {
    id: 'test',
    title: 'Meeting',
    created: 1000,
    samples: 320000,
    state: 'ready',
    diarize: 1,
    expected: 0,
    turnCount: 0,
    asr_done: 0,
    speakers_done: 0,
    diarization_engine: 'nemotron-q8-v1',
    ...meeting
  };
  const emit = (type, data) => window.StudioEvents({ type, data });
  window.requests = [];
  window.Studio = {
    appearance: () => 'light',
    language: () => (english ? 'en' : 'ru'),
    translations: () => translations,
    ready() {
      queueMicrotask(() => {
        emit('boot', {});
        emit('open', { id: item.id });
      });
    },
    call(request, action, raw) {
      const args = JSON.parse(raw);
      let value = { ok: true };
      if (action === 'snapshot') value = { busy: false, recording: false, meeting: args.id ? item : null };
      if (action === 'detail') value = item;
      if (action === 'turns') value = { turns: [], total: 0 };
      if (action === 'process') window.requests.push(args);
      queueMicrotask(() => emit('reply', { request, value }));
    }
  };
}

run(async (open) => {
  async function sheet(meeting = {}, english = false) {
    const page = await open('studio', studio, { meeting, english });
    await page.waitForFunction(() => document.querySelector('#meetingTitle').textContent === 'Meeting');
    await page.click('#meetingMenu');
    await page
      .locator('#sheetContent button')
      .filter({ hasText: english ? 'Transcription settings' : 'Параметры распознавания' })
      .click();
    const engine = page.locator('#speakerEngine');
    const count = page.locator('#speakerCount');
    const submit = async (restart = false) => {
      const confirm = page.locator('#sheetContent button.primary');
      await confirm.click();
      if (restart) {
        assert.equal(await page.evaluate(() => requests.length), 0, 'No restart before confirmation');
        await confirm.click();
      }
      await page.waitForFunction(() => requests.length === 1);
      const result = await page.evaluate(() => requests[0]);
      await page.close();
      return result;
    };
    return { page, engine, count, submit };
  }

  const fresh = await sheet();
  assert.equal(await fresh.engine.inputValue(), 'nemotron-q8-v1');
  assert.equal(await fresh.count.isHidden(), true);
  assert.deepEqual(await fresh.submit(), {
    id: 'test',
    diarize: true,
    expected: 0,
    diarization_engine: 'nemotron-q8-v1',
    restart: false
  });

  const cam = await sheet();
  await cam.engine.selectOption('cam++');
  assert.equal(await cam.count.isVisible(), true);
  await cam.count.selectOption('2');
  const sent = await cam.submit();
  assert.equal(sent.diarization_engine, 'cam++');
  assert.equal(sent.expected, 2);

  const back = await sheet({ diarization_engine: 'cam++', expected: 2 });
  await back.engine.selectOption('nemotron-q8-v1');
  assert.equal((await back.submit()).expected, 0);

  const partial = await sheet({ diarization_engine: 'cam++', turnCount: 2, speakers_done: 1, expected: 2 });
  assert.equal(await partial.engine.isDisabled(), true);
  assert.equal(await partial.count.isDisabled(), true);
  assert.equal(await partial.page.locator('#sheetContent input[type=checkbox]').isDisabled(), true);
  const resumed = await partial.submit();
  assert.equal(resumed.expected, 2);
  assert.equal(resumed.diarize, true);
  assert.equal(resumed.diarization_engine, 'cam++');
  assert.equal(resumed.restart, false);

  // A saved part can consist entirely of silence and have no visible turns.
  const silent = await sheet({ hasParts: true, diarize: 0, expected: 4 });
  assert.equal(await silent.page.locator('#sheetContent input[type=checkbox]').isDisabled(), true);
  assert.deepEqual(await silent.submit(), {
    id: 'test',
    diarize: false,
    expected: 4,
    diarization_engine: 'nemotron-q8-v1',
    restart: false
  });
  const changed = await sheet({ hasParts: true, expected: 2, diarization_engine: 'cam++' });
  await changed.page
    .locator('#sheetContent button.text-button')
    .filter({ hasText: 'Распознать заново' })
    .click();
  assert.equal(await changed.count.isEnabled(), true);
  await changed.count.selectOption('3');
  const rerun = await changed.submit(true);
  assert.equal(rerun.restart, true);
  assert.equal(rerun.expected, 3);

  for (const prior of [{ asr_done: 1 }, { asr_engine: 'legacy' }]) {
    const old = await sheet({ diarization_engine: 'cam++', turnCount: 2, speakers_done: 1, ...prior });
    assert.equal(await old.engine.isEnabled(), true);
    assert.equal((await old.submit(true)).restart, true);
  }

  const translated = await sheet({}, true);
  const text = await translated.page.locator('#sheetContent').textContent();
  assert.match(text, /up to 8 voices/);
  assert.doesNotMatch(text, /[А-Яа-яЁё]/);
  await translated.page.close();
  console.log('PASS: real RU/EN speaker settings, checkpoint resume and explicit restart');
}).catch((e) => {
  console.error(e);
  process.exitCode = 1;
});
